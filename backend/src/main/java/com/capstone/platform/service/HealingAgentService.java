package com.capstone.platform.service;

import com.capstone.platform.ai.LlmProvider;
import com.capstone.platform.ai.LlmRouter;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.model.Artifact;
import com.capstone.platform.model.HealingAgentAttempt;
import com.capstone.platform.model.HealingMemory;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.HealingProposal.AuditEntry;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.ArtifactRepository;
import com.capstone.platform.repository.HealingAgentAttemptRepository;
import com.capstone.platform.repository.HealingProposalRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.TestRunQueue;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.ExecutionResult;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.StepFailure;
import com.capstone.platform.runner.healing.UiHierarchy;
import com.capstone.platform.runner.healing.agent.AgentContext;
import com.capstone.platform.runner.healing.agent.AgentFix;
import com.capstone.platform.runner.healing.agent.AgentProperties;
import com.capstone.platform.runner.healing.agent.FixApplier;
import com.capstone.platform.runner.healing.agent.HealingAgent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs the AI healing agent on healing proposals, one at a time in the background (a local 12B
 * model needs the whole CPU), checks each fix with a clean re-run, and records the person's final
 * Accept / Reject / Redo. Every decision is kept by {@link HealingMemoryService} so later attempts
 * learn from it.
 */
@Service
@EnableConfigurationProperties(AgentProperties.class)
public class HealingAgentService {

    private static final Logger log = LoggerFactory.getLogger(HealingAgentService.class);
    static final Set<String> FAILURE_TYPES = Set.of(ErrorTypes.ASSERTION_FAILED, ErrorTypes.TIMEOUT, ErrorTypes.CRASH,
            ErrorTypes.LOCATOR_NOT_FOUND);

    private final HealingProposalRepository proposals;
    private final HealingAgentAttemptRepository attempts;
    private final HealingService healingService;
    private final HealingMemoryService memory;
    private final TestCaseRepository testCases;
    private final TestRunRepository testRuns;
    private final ArtifactRepository artifacts;
    private final RunArtifactStore artifactStore;
    private final LlmRouter router;
    private final AgentProperties props;
    private final TestRunQueue queue;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "healing-agent");
        t.setDaemon(true);
        return t;
    });

    public HealingAgentService(HealingProposalRepository proposals, HealingAgentAttemptRepository attempts,
                               HealingService healingService, HealingMemoryService memory,
                               TestCaseRepository testCases, TestRunRepository testRuns, ArtifactRepository artifacts,
                               RunArtifactStore artifactStore, LlmRouter router, AgentProperties props,
                               TestRunQueue queue) {
        this.queue = queue;
        this.proposals = proposals;
        this.attempts = attempts;
        this.healingService = healingService;
        this.memory = memory;
        this.testCases = testCases;
        this.testRuns = testRuns;
        this.artifacts = artifacts;
        this.artifactStore = artifactStore;
        this.router = router;
        this.props = props;
    }

    /** Attempts that were mid-way when the backend stopped can never finish: say so. */
    @PostConstruct
    void recoverInterrupted() {
        try {
            for (HealingAgentAttempt a : attempts.findByStatus("RUNNING")) {
                a.setStatus("FAILED");
                a.setError("The backend restarted while the agent was working. Press Redo to try again.");
                a.setFinishedAt(Instant.now());
                attempts.save(a);
            }
        } catch (RuntimeException e) {
            log.warn("Could not check for interrupted healing agent attempts: {}", e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    public AgentProperties properties() {
        return props;
    }

    // ------------------------------------------------------------------ hooks from the runner

    /**
     * Called by the runner after every run. Records the verdict of runs that checked an agent fix,
     * opens a proposal for runs that failed in a way the agent can look at, and starts the agent
     * on new proposals (auto suggestions).
     */
    public void onRunFinished(TestRun run, String projectId, ExecutionResult result, List<HealingProposal> created) {
        try {
            recordVerification(run);
        } catch (RuntimeException e) {
            log.warn("Could not record agent verification for run {}: {}", run.getId(), e.getMessage());
        }
        if (!props.isEnabled() || run.isVerificationRun()) {
            return;
        }
        List<HealingProposal> fresh = new ArrayList<>(created);
        try {
            HealingProposal failure = openFailureCase(run, projectId, result, created);
            if (failure != null) fresh.add(failure);
        } catch (RuntimeException e) {
            log.warn("Could not open a failure case for run {}: {}", run.getId(), e.getMessage());
        }
        if (props.isAutoRun()) {
            for (HealingProposal p : fresh) {
                try {
                    start(p.getId(), null, null, "system");
                } catch (RuntimeException e) {
                    log.warn("Could not start the healing agent on proposal {}: {}", p.getId(), e.getMessage());
                }
            }
        }
    }

    void recordVerification(TestRun run) {
        for (HealingAgentAttempt a : attempts.findByVerificationRunId(run.getId())) {
            if (!"VERIFYING".equals(a.getStatus())) continue;
            boolean passed = "PASSED".equals(run.getStatus());
            a.setVerification(passed ? "PASSED" : "FAILED");
            a.setVerificationMessage(passed ? "The test passed end to end with this fix and self-healing off"
                    : "The re-run " + run.getStatus() + (run.getErrorMessage() != null ? ": " + run.getErrorMessage() : ""));
            a.setStatus("READY");
            a.setFinishedAt(Instant.now());
            attempts.save(a);
        }
    }

    /** A FAILURE proposal for a run that failed for a reason the locator ranker does not handle. */
    HealingProposal openFailureCase(TestRun run, String projectId, ExecutionResult result, List<HealingProposal> created) {
        if (!props.isFailureCases() || !"FAILED".equals(run.getStatus()) || !FAILURE_TYPES.contains(run.getErrorType())) {
            return null;
        }
        TestRun.StepResult failed = run.getStepResults() == null ? null : run.getStepResults().stream()
                .filter(s -> "FAILED".equals(s.getStatus())).findFirst().orElse(null);
        if (failed == null) return null;
        int order = failed.getOrder();
        boolean covered = created.stream().anyMatch(p -> p.getStepOrder() == order
                || p.getAdditionalStepOrders().contains(order));
        if (covered) return null; // the locator ranker's proposal already covers this step
        boolean open = proposals.findByTestCaseId(run.getTestCaseId()).stream()
                .anyMatch(p -> "FAILURE".equals(p.getKind()) && p.getStepOrder() == order
                        && run.getErrorType().equals(p.getErrorType()) && !HealingService.isFinal(p.getStatus()));
        if (open) return null; // one open case per step and failure type, not one per run

        String screenRef = null;
        if (result != null && result.failurePageSource() != null) {
            try {
                screenRef = artifactStore.save(projectId, run.getId(), "UI_HIERARCHY", "failure.xml",
                        result.failurePageSource().getBytes(StandardCharsets.UTF_8), "application/xml");
            } catch (Exception e) {
                log.warn("Could not store the failure screen of run {}: {}", run.getId(), e.getMessage());
            }
        }
        String screenshotRef = run.getArtifactRefs() == null ? null : run.getArtifactRefs().stream()
                .map(id -> artifacts.findById(id).orElse(null))
                .filter(a -> a != null && "SCREENSHOT".equals(a.getType()) && "failure.png".equals(a.getOriginalFilename()))
                .map(Artifact::getId).findFirst().orElse(null);
        Instant now = Instant.now();
        HealingProposal p = HealingProposal.builder()
                .projectId(projectId)
                .appVersionId(run.getAppVersionId())
                .testRunId(run.getId())
                .testCaseId(run.getTestCaseId())
                .kind("FAILURE")
                .errorType(run.getErrorType())
                .errorMessage(run.getErrorMessage())
                .screenRef(screenRef)
                .screenshotRef(screenshotRef)
                .stepOrder(order)
                .action(failed.getAction())
                .oldLocator(failed.getTarget())
                .status("NEEDS_REVIEW")
                .note(run.getErrorMessage())
                .createdAt(now)
                .updatedAt(now)
                .build();
        p.getAuditTrail().add(AuditEntry.builder().at(now).actor("system").event("PROPOSED")
                .detail("Run " + run.getId() + " failed at step " + order + " (" + run.getErrorType() + "); waiting for the AI agent")
                .build());
        return proposals.save(p);
    }

    // ------------------------------------------------------------------ starting the agent

    public HealingAgentAttempt start(String proposalId, String provider, String feedback, String userId) {
        if (!props.isEnabled()) {
            throw new ApiException("The AI healing agent is turned off (AGENT_ENABLED=false)", HttpStatus.CONFLICT);
        }
        HealingProposal p = healingService.get(proposalId);
        if (HealingService.isFinal(p.getStatus())) {
            throw new ApiException("This proposal is already " + p.getStatus(), HttpStatus.CONFLICT);
        }
        if (provider != null && !provider.isBlank() && router.get(provider) == null) {
            throw new ApiException("Unknown AI provider '" + provider + "'; use gemini or gemma", HttpStatus.BAD_REQUEST);
        }
        List<HealingAgentAttempt> earlier = attempts.findByProposalIdOrderByNumberAsc(proposalId);
        if (earlier.stream().anyMatch(a -> "RUNNING".equals(a.getStatus()))) {
            throw new ApiException("The agent is already working on this proposal", HttpStatus.CONFLICT);
        }
        HealingAgentAttempt attempt = attempts.save(HealingAgentAttempt.builder()
                .proposalId(proposalId)
                .projectId(p.getProjectId())
                .number(earlier.size() + 1)
                .requestedProvider(provider == null || provider.isBlank() ? null : provider.toLowerCase(Locale.ROOT))
                .status("RUNNING")
                .feedback(feedback == null || feedback.isBlank() ? null : feedback.trim())
                .startedAt(Instant.now())
                .build());
        String id = attempt.getId();
        worker.submit(() -> work(id));
        return attempt;
    }

    void work(String attemptId) {
        HealingAgentAttempt attempt = attempts.findById(attemptId).orElse(null);
        if (attempt == null) return;
        try {
            HealingProposal p = healingService.get(attempt.getProposalId());
            TestCase tc = testCases.findById(p.getTestCaseId()).orElse(null);
            if (tc == null) {
                fail(attempt, "The test case no longer exists");
                return;
            }
            AgentContext ctx = context(p, tc, attempt);
            attempt.setLearnedFrom(ctx.pastDecisions());
            attempt.setBaseStepsFingerprint(FixApplier.fingerprint(tc.getSteps()));
            attempts.save(attempt);

            List<LlmProvider> order = router.order(attempt.getRequestedProvider());
            HealingAgent.Outcome outcome = new HealingAgent(props.getMaxTurns()).run(ctx, order, step -> {
                attempt.getSteps().add(step);
                attempts.save(attempt);
            });
            if (outcome.fix() == null) {
                fail(attempt, outcome.failure());
                return;
            }
            AgentFix fix = outcome.fix();
            attempt.setProvider(outcome.provider());
            attempt.setModel(outcome.model());
            attempt.setFixKind(fix.kind());
            attempt.setFixStep(fix.step());
            attempt.setNewTarget(AgentFix.LOCATOR.equals(fix.kind()) ? Locator.parse(fix.target()).toString() : null);
            attempt.setNewValue(AgentFix.VALUE.equals(fix.kind()) ? fix.value() : null);
            attempt.setWaitMs(AgentFix.WAIT.equals(fix.kind()) ? fix.waitMs() : null);
            attempt.setExplanation(fix.explanation());
            attempt.setConfidence(fix.confidence());
            attempt.setPatchDiff(outcome.patch().diff());
            attempt.setPatchedSteps(outcome.patch().steps());
            verify(attempt, p);
            attempts.save(attempt);
            log.info("Healing agent attempt {} on proposal {}: {} via {} ({})", attempt.getNumber(), p.getId(),
                    summary(attempt), attempt.getProvider(), attempt.getStatus());
        } catch (RuntimeException e) {
            log.warn("Healing agent attempt {} failed", attemptId, e);
            fail(attempt, "Agent error: " + e.getMessage());
        }
    }

    private void verify(HealingAgentAttempt attempt, HealingProposal p) {
        if (AgentFix.APP_BUG.equals(attempt.getFixKind())) {
            skip(attempt, "Nothing to re-run: the agent says the app, not the test, is at fault");
            return;
        }
        boolean sameAsRanker = AgentFix.LOCATOR.equals(attempt.getFixKind()) && p.getHealedLocator() != null
                && p.getHealedLocator().equals(attempt.getNewTarget());
        if (sameAsRanker && "VERIFIED".equals(p.getStatus())) {
            attempt.setVerification("PASSED");
            attempt.setVerificationRunId(p.getVerificationRunId());
            attempt.setVerificationMessage("Same fix the ranker found; its clean re-run already passed");
            attempt.setStatus("READY");
            attempt.setFinishedAt(Instant.now());
            return;
        }
        if (sameAsRanker && "VERIFYING".equals(p.getStatus()) && p.getVerificationRunId() != null) {
            attempt.setVerificationRunId(p.getVerificationRunId());
            attempt.setStatus("VERIFYING");
            attempt.setVerificationMessage("Same fix the ranker found; waiting for its clean re-run");
            // the run may have finished while the agent was thinking
            testRuns.findById(p.getVerificationRunId()).filter(r -> r.getCompletedAt() != null).ifPresent(r -> {
                attempts.save(attempt);
                recordVerification(r);
                HealingAgentAttempt fresh = attempts.findById(attempt.getId()).orElse(attempt);
                attempt.setStatus(fresh.getStatus());
                attempt.setVerification(fresh.getVerification());
                attempt.setVerificationMessage(fresh.getVerificationMessage());
                attempt.setFinishedAt(fresh.getFinishedAt());
            });
            return;
        }
        if (!props.isVerify()) {
            skip(attempt, "Verification runs are turned off (AGENT_VERIFY=false)");
            return;
        }
        TestRun run = testRuns.save(TestRun.builder()
                .testCaseId(p.getTestCaseId())
                .appVersionId(p.getAppVersionId())
                .status("QUEUED")
                .queuedAt(Instant.now())
                .stepsOverride(attempt.getPatchedSteps())
                .verifiesAgentAttemptId(attempt.getId())
                .build());
        attempt.setVerificationRunId(run.getId());
        attempt.setVerificationMessage("Clean re-run " + run.getId() + " queued with this fix and self-healing off");
        attempt.setStatus("VERIFYING");
    }

    private void skip(HealingAgentAttempt a, String why) {
        a.setVerification("SKIPPED");
        a.setVerificationMessage(why);
        a.setStatus("READY");
        a.setFinishedAt(Instant.now());
    }

    private void fail(HealingAgentAttempt a, String error) {
        a.setStatus("FAILED");
        a.setError(error);
        a.setFinishedAt(Instant.now());
        attempts.save(a);
    }

    AgentContext context(HealingProposal p, TestCase tc, HealingAgentAttempt attempt) {
        String pkg = memory.packageName(p);
        TestCase.TestStep step = tc.getSteps().stream().filter(s -> s.getOrder() == p.getStepOrder()).findFirst().orElse(null);
        String query = String.join(" ", nz(p.getAction()), step != null ? nz(step.getDescription()) : "",
                nz(p.getErrorType()), nz(p.getErrorMessage()), nz(tc.getName()));
        List<String> past = memory.similar(p.getProjectId(), pkg, query, p.getOldLocator(), props.getExamples()).stream()
                .filter(m -> !p.getId().equals(m.getProposalId()))
                .map(HealingMemoryService::describe).toList();

        Set<String> rejected = new HashSet<>(memory.rejectedFixes(p.getProjectId(), pkg, p.getOldLocator()));
        List<String> previous = new ArrayList<>();
        for (HealingAgentAttempt a : attempts.findByProposalIdOrderByNumberAsc(p.getId())) {
            if (a.getId().equals(attempt.getId())) continue;
            String what = a.getFixKind() == null ? "no fix (" + nz(a.getError()) + ")"
                    : a.getFixKind().toLowerCase(Locale.ROOT) + " " + summary(a);
            previous.add("Attempt " + a.getNumber() + ": " + what
                    + (a.getVerification() != null ? ", re-run " + a.getVerification().toLowerCase(Locale.ROOT) : "")
                    + (a.getDecision() != null ? ", reviewer chose " + a.getDecision() : "")
                    + (a.getDecisionNote() != null ? " (\"" + a.getDecisionNote() + "\")" : ""));
            if (a.getFixKind() != null && ("REDO".equals(a.getDecision()) || "REJECTED".equals(a.getDecision())
                    || "FAILED".equals(a.getVerification()))) {
                rejected.add(AgentFix.key(a.getFixKind(), p.getOldLocator(), summary(a)));
            }
        }
        List<Integer> same = new ArrayList<>(p.getAdditionalStepOrders());
        return new AgentContext(p.getKind(), pkg, tc.getName(), tc.getSteps(), p.getStepOrder(), same,
                p.getOldLocator(), p.getErrorType(), p.getErrorMessage(), loadScreen(p.getScreenRef()),
                p.getCandidates(), past,
                q -> memory.similar(p.getProjectId(), pkg, q, p.getOldLocator(), 8).stream()
                        .map(HealingMemoryService::describe).toList(),
                rejected, previous, attempt.getFeedback());
    }

    UiHierarchy loadScreen(String artifactId) {
        if (artifactId == null) return UiHierarchy.of(List.of());
        try {
            Artifact a = artifacts.findById(artifactId).orElse(null);
            if (a == null || a.getStorageUri() == null) return UiHierarchy.of(List.of());
            return UiHierarchy.parse(Files.readString(Paths.get(a.getStorageUri()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("Could not read the saved screen {}: {}", artifactId, e.getMessage());
            return UiHierarchy.of(List.of());
        }
    }

    /** The fix in the words stored in memory (same form as {@link AgentFix#summary()}). */
    static String summary(HealingAgentAttempt a) {
        if (a.getFixKind() == null) return null;
        return switch (a.getFixKind()) {
            case AgentFix.LOCATOR -> a.getNewTarget();
            case AgentFix.VALUE -> "value '" + a.getNewValue() + "'";
            case AgentFix.WAIT -> "wait " + a.getWaitMs() + " ms";
            default -> "app bug";
        };
    }

    // ------------------------------------------------------------------ the person's decision

    public List<HealingAgentAttempt> attemptsFor(String proposalId) {
        healingService.get(proposalId);
        return attempts.findByProposalIdOrderByNumberAsc(proposalId);
    }

    public List<HealingAgentAttempt> attemptsForProject(List<String> proposalIds) {
        return proposalIds.isEmpty() ? List.of() : attempts.findByProposalIdIn(proposalIds);
    }

    /**
     * ACCEPT writes the latest fix into the test case, REJECT closes the proposal unchanged, REDO
     * starts a new attempt with the person's note (by default on the other model, for a second
     * opinion). All three are remembered.
     */
    public HealingProposal decide(String proposalId, String decision, String note, String provider, String userId) {
        HealingProposal p = healingService.get(proposalId);
        if (HealingService.isFinal(p.getStatus())) {
            throw new ApiException("This proposal is already " + p.getStatus(), HttpStatus.CONFLICT);
        }
        HealingAgentAttempt a = attempts.findByProposalIdOrderByNumberAsc(proposalId).stream()
                .max(Comparator.comparingInt(HealingAgentAttempt::getNumber))
                .orElseThrow(() -> new ApiException("The agent has not looked at this proposal yet", HttpStatus.CONFLICT));
        if ("RUNNING".equals(a.getStatus())) {
            throw new ApiException("The agent is still working; wait for its answer", HttpStatus.CONFLICT);
        }
        String d = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        String fix = summary(a);
        HealingProposal result;
        switch (d) {
            case "ACCEPT" -> {
                if (a.getFixKind() == null) {
                    throw new ApiException("This attempt has no fix to accept; press Redo or Reject", HttpStatus.CONFLICT);
                }
                if (!"READY".equals(a.getStatus())) {
                    throw new ApiException("The fix is still being checked by a clean re-run", HttpStatus.CONFLICT);
                }
                if ("FAILED".equals(a.getVerification())) {
                    throw new ApiException("The clean re-run with this fix failed, so it cannot be applied; press Redo",
                            HttpStatus.CONFLICT);
                }
                result = AgentFix.APP_BUG.equals(a.getFixKind())
                        ? healingService.close(p, "APP_BUG", userId, "Confirmed as an app bug: " + a.getExplanation()
                                + (blank(note) ? "" : ". Note: " + note))
                        : healingService.applyAgentFix(p, a.getPatchedSteps(), a.getBaseStepsFingerprint(), fix,
                                a.getPatchDiff(), userId, note);
                a.setDecision("ACCEPTED");
            }
            case "REJECT" -> {
                result = healingService.close(p, "REJECTED", userId, blank(note)
                        ? "Rejected the AI agent's fix; test case left unchanged" : note);
                a.setDecision("REJECTED");
            }
            case "REDO" -> {
                result = p;
                a.setDecision("REDO");
            }
            default -> throw new ApiException("decision must be ACCEPT, REJECT or REDO", HttpStatus.BAD_REQUEST);
        }
        if (!"ACCEPT".equals(d)) {
            cancelQueuedVerification(a);
        }
        a.setDecisionNote(blank(note) ? null : note.trim());
        a.setDecidedBy(userId);
        a.setDecidedAt(Instant.now());
        attempts.save(a);
        if (fix != null) {
            memory.record(p, a.getFixKind(), fix, "AGENT", a.getProvider(), d.equals("ACCEPT") ? "ACCEPTED"
                    : d.equals("REJECT") ? "REJECTED" : "REDO", note, userId);
        }
        if ("REDO".equals(d)) {
            String next = !blank(provider) ? provider
                    : a.getProvider() != null ? router.other(a.getProvider()) : null;
            start(proposalId, next, note, userId);
            p.getAuditTrail().add(AuditEntry.builder().at(Instant.now()).actor(userId).event("REDO")
                    .detail("Asked the AI agent to try again" + (blank(note) ? "" : ": " + note)).build());
            p.setUpdatedAt(Instant.now());
            result = healingService.save(p);
        }
        return result;
    }

    /** A re-run of a fix nobody wants any more should not take the emulator's time. */
    private void cancelQueuedVerification(HealingAgentAttempt a) {
        if (!"VERIFYING".equals(a.getStatus()) || a.getVerificationRunId() == null) return;
        boolean ownRun = testRuns.findById(a.getVerificationRunId())
                .map(r -> a.getId().equals(r.getVerifiesAgentAttemptId())).orElse(false);
        if (!ownRun) return; // the ranker's re-run: leave it, it verifies the ranker's own proposal
        queue.cancel(a.getVerificationRunId())
                .ifPresent(r -> {
                    a.setStatus("READY");
                    a.setVerification("SKIPPED");
                    a.setVerificationMessage("Re-run cancelled: the reviewer decided before it started");
                });
    }

    public List<HealingMemory> learned(String projectId) {
        return memory.forProject(projectId);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
