package com.capstone.platform.runner.healing;

import com.capstone.platform.dto.testrun.CreateTestRunRequest;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.Artifact;
import com.capstone.platform.model.FailureAnalysis;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.Project;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.model.TestRun.StepResult;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.ArtifactRepository;
import com.capstone.platform.repository.FailureAnalysisRepository;
import com.capstone.platform.repository.HealingProposalRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.RepairVerificationRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.PipelineRunAggregator;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.TestRunProcessor;
import com.capstone.platform.runner.TestRunQueue;
import com.capstone.platform.runner.execution.ExecutionRequest;
import com.capstone.platform.runner.execution.ExecutionResult;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.TestExecutor;
import com.capstone.platform.service.HealingService;
import com.capstone.platform.service.TestRunService;
import de.bwaldvogel.mongo.MongoServer;
import de.bwaldvogel.mongo.backend.memory.MemoryBackend;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Healing record → verification run → approval, against an in-memory MongoDB. The executor is a
 * stub that returns what the Appium executor would after healing a renamed button.
 */
@SpringBootTest
class SelfHealingFlowIntegrationTest {

    private static final MongoServer MONGO = new MongoServer(new MemoryBackend());
    private static final InetSocketAddress MONGO_ADDRESS = MONGO.bind();

    private static final Locator OLD = new Locator("id", "btn_login_submit");
    private static final Locator NEW = new Locator("id", "com.example.shop:id/btn_submit_login_v2");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.data.mongodb.uri",
                () -> "mongodb://localhost:" + MONGO_ADDRESS.getPort() + "/healing-test");
        registry.add("spring.data.mongodb.database", () -> "healing-test");
        registry.add("app.runner.enabled", () -> "false");
        registry.add("app.runner.executor", () -> "dry-run");
        Path artifacts = Files.createTempDirectory("maqp-healing");
        registry.add("app.artifacts.base-path", artifacts::toString);
    }

    @AfterAll
    static void stopMongo() {
        MONGO.shutdown();
    }

    @Autowired TestRunService testRunService;
    @Autowired TestRunQueue queue;
    @Autowired RunArtifactStore artifactStore;
    @Autowired PipelineRunAggregator aggregator;
    @Autowired HealingRecorder recorder;
    @Autowired HealingService healingService;
    @Autowired ProjectRepository projectRepository;
    @Autowired AppVersionRepository appVersionRepository;
    @Autowired TestCaseRepository testCaseRepository;
    @Autowired TestRunRepository testRunRepository;
    @Autowired HealingProposalRepository proposalRepository;
    @Autowired FailureAnalysisRepository analysisRepository;
    @Autowired RepairVerificationRepository verificationRepository;
    @Autowired ArtifactRepository artifactRepository;

    private AppVersion version;
    private TestCase login;

    @BeforeEach
    void setUp() {
        testRunRepository.deleteAll();
        Project project = projectRepository.save(Project.builder().name("Healing " + System.nanoTime()).build());
        version = appVersionRepository.save(AppVersion.builder().projectId(project.getId()).version("2.0.0")
                .packageName("com.example.shop").build());
        login = testCaseRepository.save(TestCase.builder().projectId(project.getId()).name("Login")
                .steps(List.of(
                        TestStep.builder().order(1).action("CLICK").target("btn_login_submit").build(),
                        TestStep.builder().order(2).action("ASSERT").target("home_title").value("Home").build(),
                        TestStep.builder().order(3).action("CLICK").target("id=btn_login_submit").build()))
                .build());
    }

    private TestRun runOnce(Function<ExecutionRequest, ExecutionResult> executor) {
        TestRunProcessor processor = new TestRunProcessor(testCaseRepository, appVersionRepository, queue,
                artifactStore, aggregator, new TestExecutor() {
                    public String name() { return "stub"; }
                    public ExecutionResult execute(ExecutionRequest r) { return executor.apply(r); }
                }, recorder);
        TestRun claimed = queue.claimNext("w1").orElseThrow();
        processor.process(claimed, "w1");
        return testRunRepository.findById(claimed.getId()).orElseThrow();
    }

    private static StepResult step(int order, String status, Locator target) {
        return StepResult.builder().order(order).action("CLICK").target(target.toString()).status(status).durationMs(5L).build();
    }

    private static ExecutionResult healedRun() {
        HealingEvent healed = new HealingEvent(1, "CLICK", OLD, NEW, List.of(
                new HealingEvent.CandidateTrial(NEW, 0.94, "resource-id similar; clickable Button",
                        "Button id=btn_submit_login_v2 text='Sign in'", "PASSED", null),
                new HealingEvent.CandidateTrial(new Locator("id", "com.example.shop:id/btn_forgot"), 0.31,
                        "resource-id 36% similar", "Button id=btn_forgot", "NOT_TRIED", "a higher-ranked candidate already passed")),
                false, "<hierarchy/>", new byte[]{1, 2, 3}, null);
        return ExecutionResult.passed(List.of(step(1, "HEALED", NEW), step(2, "PASSED", new Locator("id", "home_title")),
                step(3, "HEALED", NEW)), "Pixel 7", List.of(healed, HealingEvent.reused(3, "CLICK", OLD, NEW)));
    }

    @Test
    void healedRunIsVerifiedByACleanReRunThenAppliedOnApproval() {
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));

        TestRun first = runOnce(r -> {
            assertTrue(r.allowHealing());
            return healedRun();
        });

        assertEquals("PASSED", first.getStatus());
        assertEquals(Boolean.TRUE, first.getHealed());
        assertEquals(1, first.getHealingProposalIds().size());

        HealingProposal proposal = proposalRepository.findById(first.getHealingProposalIds().get(0)).orElseThrow();
        assertEquals("VERIFYING", proposal.getStatus());
        assertEquals("id=btn_login_submit", proposal.getOldLocator());
        assertEquals(NEW.toString(), proposal.getHealedLocator());
        assertEquals(List.of(3), proposal.getAdditionalStepOrders());
        assertEquals(0.94, proposal.getConfidence());
        assertEquals(2, proposal.getCandidates().size());
        assertEquals("PASSED", proposal.getCandidates().get(0).getTrialOutcome());
        assertEquals(List.of("PROPOSED", "VERIFICATION_QUEUED"),
                proposal.getAuditTrail().stream().map(HealingProposal.AuditEntry::getEvent).toList());

        FailureAnalysis analysis = analysisRepository.findById(proposal.getAnalysisId()).orElseThrow();
        assertEquals("LOCATOR_CHANGE", analysis.getCategory());
        assertEquals(HealingRecorder.RANKER_ID, analysis.getModelId());
        List<String> evidenceTypes = analysis.getEvidenceRefs().stream()
                .map(id -> artifactRepository.findById(id).map(Artifact::getType).orElse("?")).toList();
        assertEquals(List.of("UI_HIERARCHY", "SCREENSHOT"), evidenceTypes);

        // The clean verification run: healing off, healed locator applied to both steps
        TestRun queued = testRunRepository.findById(proposal.getVerificationRunId()).orElseThrow();
        assertEquals("QUEUED", queued.getStatus());
        assertEquals(List.of(proposal.getId()), queued.getVerifiesProposalIds());
        assertEquals(List.of(1, 3), queued.getLocatorOverrides().stream().map(TestRun.LocatorOverride::getOrder).toList());

        TestRun verification = runOnce(r -> {
            assertFalse(r.allowHealing());
            assertEquals(2, r.testRun().getLocatorOverrides().size());
            return ExecutionResult.passed(List.of(step(1, "PASSED", NEW)), "Pixel 7");
        });
        assertEquals("PASSED", verification.getStatus());

        proposal = proposalRepository.findById(proposal.getId()).orElseThrow();
        assertEquals("VERIFIED", proposal.getStatus());
        assertEquals(1, verificationRepository.findByProposalId(proposal.getId()).size());
        assertEquals("PASSED", verificationRepository.findByProposalId(proposal.getId()).get(0).getResult());

        // Only a person changes the test case
        assertEquals("btn_login_submit", testCaseRepository.findById(login.getId()).orElseThrow().getSteps().get(0).getTarget());
        HealingProposal applied = healingService.approve(proposal.getId(), "user-1", "looks right");
        assertEquals("APPLIED", applied.getStatus());
        assertEquals("user-1", applied.getApprovedBy());
        List<TestStep> steps = testCaseRepository.findById(login.getId()).orElseThrow().getSteps();
        assertEquals(NEW.toString(), steps.get(0).getTarget());
        assertEquals("home_title", steps.get(1).getTarget());
        assertEquals(NEW.toString(), steps.get(2).getTarget());
        assertEquals("APPLIED", applied.getAuditTrail().get(applied.getAuditTrail().size() - 1).getEvent());

        ApiException again = assertThrows(ApiException.class, () -> healingService.reject(applied.getId(), "user-1", "no"));
        assertEquals(HttpStatus.CONFLICT, again.getStatus());
        assertEquals(1, healingService.listForProject(version.getProjectId()).size());
    }

    @Test
    void failedVerificationCannotBeApplied() {
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));
        TestRun first = runOnce(r -> healedRun());
        String proposalId = first.getHealingProposalIds().get(0);

        runOnce(r -> new ExecutionResult("FAILED", "LOCATOR_NOT_FOUND", "Step 1 (CLICK) failed: no element matches",
                List.of(step(1, "FAILED", NEW)), "Pixel 7", null));

        HealingProposal proposal = proposalRepository.findById(proposalId).orElseThrow();
        assertEquals("VERIFICATION_FAILED", proposal.getStatus());
        ApiException e = assertThrows(ApiException.class, () -> healingService.approve(proposalId, "user-1", null));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals("btn_login_submit", testCaseRepository.findById(login.getId()).orElseThrow().getSteps().get(0).getTarget());
    }

    @Test
    void unhealedFailureIsRecordedWithoutAVerificationRun() {
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));

        TestRun run = runOnce(r -> new ExecutionResult("FAILED", "LOCATOR_NOT_FOUND", "Step 1 (CLICK) failed",
                List.of(step(1, "FAILED", OLD)), "Pixel 7", null,
                List.of(new HealingEvent(1, "CLICK", OLD, null, List.of(), false, "<hierarchy/>", null,
                        "No element on the screen resembles the old locator"))));

        assertEquals("FAILED", run.getStatus());
        assertNull(run.getHealed());
        HealingProposal proposal = proposalRepository.findById(run.getHealingProposalIds().get(0)).orElseThrow();
        assertEquals("NO_REPAIR", proposal.getStatus());
        assertNull(proposal.getVerificationRunId());
        assertEquals(1, testRunRepository.count(), "no verification run queued");
        FailureAnalysis analysis = analysisRepository.findById(proposal.getAnalysisId()).orElseThrow();
        assertEquals(0.0, analysis.getHypotheses().get(0).getConfidence());
    }
}
