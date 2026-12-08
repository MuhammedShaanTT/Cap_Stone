package com.capstone.platform.runner;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.ExecutionRequest;
import com.capstone.platform.runner.execution.ExecutionResult;
import com.capstone.platform.runner.execution.RunLog;
import com.capstone.platform.runner.execution.TestExecutor;
import com.capstone.platform.runner.healing.HealingRecorder;
import com.capstone.platform.service.HealingAgentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Executes one claimed (RUNNING) test run end to end: load its test case and app version,
 * hand it to the configured {@link TestExecutor}, store the log and failure screenshot as
 * artifacts, write the final status, and update the linked pipeline run.
 */
@Component
public class TestRunProcessor {

    private static final Logger log = LoggerFactory.getLogger(TestRunProcessor.class);

    private final TestCaseRepository testCaseRepository;
    private final AppVersionRepository appVersionRepository;
    private final TestRunQueue queue;
    private final RunArtifactStore artifactStore;
    private final PipelineRunAggregator pipelineAggregator;
    private final TestExecutor executor;
    private final HealingRecorder healingRecorder;
    private HealingAgentService healingAgent;

    public TestRunProcessor(TestCaseRepository testCaseRepository,
                            AppVersionRepository appVersionRepository,
                            TestRunQueue queue,
                            RunArtifactStore artifactStore,
                            PipelineRunAggregator pipelineAggregator,
                            TestExecutor executor,
                            HealingRecorder healingRecorder) {
        this.testCaseRepository = testCaseRepository;
        this.appVersionRepository = appVersionRepository;
        this.queue = queue;
        this.artifactStore = artifactStore;
        this.pipelineAggregator = pipelineAggregator;
        this.executor = executor;
        this.healingRecorder = healingRecorder;
    }

    /** The AI healing agent, when present: told about every finished run (auto suggestions, verdicts). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setHealingAgent(HealingAgentService healingAgent) {
        this.healingAgent = healingAgent;
    }

    public TestRun process(TestRun run, String workerId) {
        RunLog runLog = new RunLog();
        runLog.info("Run " + run.getId() + " claimed by " + workerId + " using executor " + executor.name());
        pipelineAggregator.refresh(run.getPipelineRunId());

        ExecutionResult result;
        String projectId = null;
        try {
            TestCase testCase = testCaseRepository.findById(run.getTestCaseId()).orElse(null);
            AppVersion appVersion = appVersionRepository.findById(run.getAppVersionId()).orElse(null);
            if (testCase == null) {
                result = setupError(runLog, "Test case " + run.getTestCaseId() + " no longer exists");
            } else if (appVersion == null) {
                projectId = testCase.getProjectId();
                result = setupError(runLog, "App version " + run.getAppVersionId() + " no longer exists");
            } else {
                projectId = appVersion.getProjectId();
                String apkPath = artifactStore.resolveLocalPath(appVersion.getArtifactRef()).orElse(null);
                if (apkPath == null && blank(appVersion.getPackageName())) {
                    result = setupError(runLog, "App version " + appVersion.getVersion()
                            + " has no uploaded APK and no package name to launch");
                } else {
                    runLog.info("Test case '" + testCase.getName() + "' (" + testCase.getSteps().size()
                            + " steps) on app version " + appVersion.getVersion());
                    boolean verificationRun = run.isVerificationRun();
                    if (run.getVerifiesAgentAttemptId() != null) {
                        runLog.info("Verification run for the AI agent's fix (attempt " + run.getVerifiesAgentAttemptId()
                                + "): self-healing is off");
                    } else if (verificationRun) {
                        runLog.info("Verification run for healing proposal(s) " + run.getVerifiesProposalIds()
                                + ": self-healing is off");
                    }
                    result = executor.execute(new ExecutionRequest(run, testCase, appVersion, apkPath, runLog,
                            !verificationRun));
                }
            }
        } catch (RuntimeException e) {
            log.error("Unexpected error executing test run {}", run.getId(), e);
            result = setupError(runLog, "Runner error: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        Instant completedAt = Instant.now();
        Instant startedAt = run.getStartedAt() != null ? run.getStartedAt() : completedAt;
        runLog.info("Finished with status " + result.status()
                + (result.errorType() != null ? " (" + result.errorType() + ")" : ""));

        HealingRecorder.Recorded healing = HealingRecorder.Recorded.NONE;
        try {
            healing = healingRecorder.record(run, projectId, result, workerId, runLog);
        } catch (RuntimeException e) {
            log.warn("Could not record self-healing for test run {}: {}", run.getId(), e.getMessage());
        }
        if (!healing.proposals().isEmpty()) {
            runLog.info("Self-healing: " + healing.proposals().size() + " proposal(s) recorded "
                    + healing.proposalIds());
        }

        List<String> artifacts = new ArrayList<>(run.getArtifactRefs() != null ? run.getArtifactRefs() : List.of());
        if (result.screenshot() != null) {
            storeArtifact(artifacts, projectId, run.getId(), "SCREENSHOT", "failure.png", result.screenshot(), "image/png");
        }
        storeArtifact(artifacts, projectId, run.getId(), "LOG", "run.log",
                runLog.toString().getBytes(StandardCharsets.UTF_8), "text/plain");

        run.setStatus(result.status());
        run.setErrorType(result.errorType());
        run.setErrorMessage(result.errorMessage());
        run.setStepResults(result.stepResults());
        run.setCompletedAt(completedAt);
        run.setDurationMs(Duration.between(startedAt, completedAt).toMillis());
        run.setArtifactRefs(artifacts);
        if (result.environment() != null) {
            run.setEnvironment(result.environment());
        }
        boolean healedStep = result.stepResults().stream().anyMatch(s -> "HEALED".equals(s.getStatus()));
        run.setHealed(healedStep ? Boolean.TRUE : null);
        run.setHealingProposalIds(healing.proposalIds());

        if (!queue.complete(run, workerId)) {
            log.warn("Test run {} changed while executing (reaped or cancelled); result {} discarded",
                    run.getId(), result.status());
        } else {
            try {
                healingRecorder.afterRunCompleted(run, healing);
                healingRecorder.onVerificationRunFinished(run);
            } catch (RuntimeException e) {
                log.warn("Could not update self-healing records for test run {}: {}", run.getId(), e.getMessage());
            }
            if (healingAgent != null) {
                healingAgent.onRunFinished(run, projectId, result, healing.proposals());
            }
        }
        pipelineAggregator.refresh(run.getPipelineRunId());
        log.info("Test run {} finished: {}{}", run.getId(), result.status(),
                result.errorType() != null ? " (" + result.errorType() + ")" : "");
        return run;
    }

    private void storeArtifact(List<String> refs, String projectId, String runId, String type,
                               String filename, byte[] content, String mime) {
        try {
            refs.add(artifactStore.save(projectId, runId, type, filename, content, mime));
        } catch (Exception e) {
            log.warn("Could not store {} for test run {}: {}", type, runId, e.getMessage());
        }
    }

    private static ExecutionResult setupError(RunLog runLog, String message) {
        runLog.error(message);
        return new ExecutionResult("ERROR", ErrorTypes.ENVIRONMENT, message, List.of(), null, null);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
