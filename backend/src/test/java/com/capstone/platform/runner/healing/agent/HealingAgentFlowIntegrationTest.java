package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.ai.LlmProvider;
import com.capstone.platform.dto.testrun.CreateTestRunRequest;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.HealingAgentAttempt;
import com.capstone.platform.model.HealingMemory;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.Project;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.model.TestRun.StepResult;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.HealingAgentAttemptRepository;
import com.capstone.platform.repository.HealingMemoryRepository;
import com.capstone.platform.repository.HealingProposalRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.PipelineRunAggregator;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.TestRunProcessor;
import com.capstone.platform.runner.TestRunQueue;
import com.capstone.platform.runner.execution.ExecutionRequest;
import com.capstone.platform.runner.execution.ExecutionResult;
import com.capstone.platform.runner.execution.TestExecutor;
import com.capstone.platform.runner.healing.HealingRecorder;
import com.capstone.platform.service.HealingAgentService;
import com.capstone.platform.service.HealingMemoryService;
import com.capstone.platform.service.TestRunService;
import de.bwaldvogel.mongo.MongoServer;
import de.bwaldvogel.mongo.backend.memory.MemoryBackend;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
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
 * Failed run → failure case → agent fix (scripted model) → clean re-run → Accept / Redo, against
 * an in-memory MongoDB.
 */
@SpringBootTest
class HealingAgentFlowIntegrationTest {

    private static final MongoServer MONGO = new MongoServer(new MemoryBackend());
    private static final InetSocketAddress MONGO_ADDRESS = MONGO.bind();
    static final ScriptedProvider MODEL = new ScriptedProvider("fake");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.data.mongodb.uri", () -> "mongodb://localhost:" + MONGO_ADDRESS.getPort() + "/agent-test");
        registry.add("spring.data.mongodb.database", () -> "agent-test");
        registry.add("app.runner.enabled", () -> "false");
        registry.add("app.runner.executor", () -> "dry-run");
        registry.add("app.gemini.api-key", () -> "");
        registry.add("app.llm.local.enabled", () -> "false");
        registry.add("app.llm.order", () -> "fake");
        Path artifacts = Files.createTempDirectory("maqp-agent");
        registry.add("app.artifacts.base-path", artifacts::toString);
    }

    @TestConfiguration
    static class FakeModel {
        @Bean
        LlmProvider fakeProvider() {
            return MODEL;
        }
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
    @Autowired HealingAgentService agent;
    @Autowired HealingMemoryService memoryService;
    @Autowired ProjectRepository projectRepository;
    @Autowired AppVersionRepository appVersionRepository;
    @Autowired TestCaseRepository testCaseRepository;
    @Autowired TestRunRepository testRunRepository;
    @Autowired HealingProposalRepository proposalRepository;
    @Autowired HealingAgentAttemptRepository attemptRepository;
    @Autowired HealingMemoryRepository memoryRepository;

    private AppVersion version;
    private TestCase login;
    private String screen;

    @BeforeEach
    void setUp() throws Exception {
        testRunRepository.deleteAll();
        memoryRepository.deleteAll();
        screen = Files.readString(Path.of("src/test/resources/healing/login-v2.xml"));
        Project project = projectRepository.save(Project.builder().name("Agent " + System.nanoTime()).build());
        version = appVersionRepository.save(AppVersion.builder().projectId(project.getId()).version("2.0.0")
                .packageName("com.example.shop").build());
        login = testCaseRepository.save(TestCase.builder().projectId(project.getId()).name("Login")
                .steps(List.of(
                        TestStep.builder().order(1).action("CLICK").target("id=btn_submit_login_v2").build(),
                        TestStep.builder().order(2).action("ASSERT").target("id=title").value("Welcome").description("Home title").build()))
                .build());
    }

    private TestRun runOnce(Function<ExecutionRequest, ExecutionResult> executor) {
        TestRunProcessor processor = new TestRunProcessor(testCaseRepository, appVersionRepository, queue,
                artifactStore, aggregator, new TestExecutor() {
                    public String name() { return "stub"; }
                    public ExecutionResult execute(ExecutionRequest r) { return executor.apply(r); }
                }, recorder);
        processor.setHealingAgent(agent);
        TestRun claimed = queue.claimNext("w1").orElseThrow();
        processor.process(claimed, "w1");
        return testRunRepository.findById(claimed.getId()).orElseThrow();
    }

    private ExecutionResult wrongTitle() {
        return new ExecutionResult("FAILED", "ASSERTION_FAILED", "Step 2 (ASSERT) failed: expected 'Welcome' but was 'Welcome back'",
                List.of(StepResult.builder().order(1).action("CLICK").status("PASSED").build(),
                        StepResult.builder().order(2).action("ASSERT").target("id=title").status("FAILED").build()),
                "Pixel 7", null, List.of(), screen);
    }

    private HealingAgentAttempt awaitAttempt(String proposalId, int number) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            HealingAgentAttempt a = attemptRepository.findByProposalIdOrderByNumberAsc(proposalId).stream()
                    .filter(x -> x.getNumber() == number).findFirst().orElse(null);
            if (a != null && !"RUNNING".equals(a.getStatus())) return a;
            Thread.sleep(50);
        }
        fail("agent attempt " + number + " did not finish");
        return null;
    }

    private static String valueFix(String value) {
        return "{\"thought\":\"The title text changed\",\"tool\":\"propose_fix\",\"args\":{\"kind\":\"value\",\"step\":2,\"value\":\""
                + value + "\",\"explanation\":\"The home title now reads " + value + "\",\"confidence\":0.8}}";
    }

    @Test
    void failedRunGetsAnAgentFixThatIsVerifiedThenAccepted() throws Exception {
        MODEL.add("{\"tool\":\"list_screen\",\"args\":{\"filter\":\"title\"}}", valueFix("Welcome back"));
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));
        TestRun failed = runOnce(r -> wrongTitle());
        assertEquals("FAILED", failed.getStatus());

        HealingProposal p = proposalRepository.findByTestCaseId(login.getId()).get(0);
        assertEquals("FAILURE", p.getKind());
        assertEquals("NEEDS_REVIEW", p.getStatus());
        assertEquals("ASSERTION_FAILED", p.getErrorType());
        assertNotNull(p.getScreenRef(), "failure screen saved for the agent");

        HealingAgentAttempt a = awaitAttempt(p.getId(), 1);
        assertEquals("VERIFYING", a.getStatus(), a.getError());
        assertEquals("VALUE", a.getFixKind());
        assertEquals("fake", a.getProvider());
        assertEquals(2, a.getSteps().size());
        assertTrue(a.getSteps().get(0).getObservation().contains("Welcome back"));

        ApiException early = assertThrows(ApiException.class, () -> agent.decide(p.getId(), "ACCEPT", null, null, "u1"));
        assertEquals(HttpStatus.CONFLICT, early.getStatus());

        TestRun verification = runOnce(r -> {
            assertFalse(r.allowHealing());
            assertEquals("Welcome back", r.steps().get(1).getValue(), "the re-run uses the patched steps");
            assertEquals("Welcome", r.testCase().getSteps().get(1).getValue(), "the test case itself is unchanged");
            return ExecutionResult.passed(List.of(), "Pixel 7");
        });
        assertEquals("PASSED", verification.getStatus());
        assertEquals(1, proposalRepository.findByTestCaseId(login.getId()).size(), "a verification run opens no new case");

        a = attemptRepository.findById(a.getId()).orElseThrow();
        assertEquals("READY", a.getStatus());
        assertEquals("PASSED", a.getVerification());

        HealingProposal applied = agent.decide(p.getId(), "accept", "matches the new design", null, "u1");
        assertEquals("APPLIED", applied.getStatus());
        assertEquals("Welcome back", testCaseRepository.findById(login.getId()).orElseThrow().getSteps().get(1).getValue());
        assertEquals("ACCEPTED", attemptRepository.findById(a.getId()).orElseThrow().getDecision());

        List<HealingMemory> learned = memoryService.forProject(version.getProjectId());
        assertEquals(1, learned.size());
        assertEquals("ACCEPTED", learned.get(0).getDecision());
        assertEquals("value 'Welcome back'", learned.get(0).getFix());
        assertEquals("com.example.shop", learned.get(0).getPackageName());
        String jsonl = memoryService.exportJsonl(version.getProjectId());
        assertTrue(jsonl.contains("\"label\":\"good\""), jsonl);

        // the next failure of this app gets the accepted decision as an example
        testCaseRepository.save(TestCase.builder().projectId(version.getProjectId()).name("Login again")
                .steps(login.getSteps()).build());
        MODEL.add(valueFix("Welcome back"));
        TestCase other = testCaseRepository.findAll().stream().filter(t -> "Login again".equals(t.getName())).findFirst().orElseThrow();
        testRunService.createTestRun(other.getId(), new CreateTestRunRequest(version.getId(), null, null, null));
        runOnce(r -> wrongTitle());
        HealingProposal second = proposalRepository.findByTestCaseId(other.getId()).get(0);
        HealingAgentAttempt secondAttempt = awaitAttempt(second.getId(), 1);
        assertEquals(1, secondAttempt.getLearnedFrom().size());
        assertTrue(secondAttempt.getLearnedFrom().get(0).contains("was ACCEPTED"));
        assertTrue(MODEL.prompts.get(MODEL.prompts.size() - 1).contains("matches the new design"));
    }

    @Test
    void redoAsksAgainWithFeedbackAndNeverRepeatsTheFix() throws Exception {
        MODEL.add(valueFix("Welcome back"));
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));
        runOnce(r -> wrongTitle());
        HealingProposal p = proposalRepository.findByTestCaseId(login.getId()).get(0);
        HealingAgentAttempt first = awaitAttempt(p.getId(), 1);
        assertEquals("VERIFYING", first.getStatus());

        // Redo while the re-run is still queued: the model repeats itself, is refused, then reports an app bug
        MODEL.add(valueFix("Welcome back"),
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"app_bug\",\"step\":2,\"explanation\":\"The spec says Welcome; the app is wrong\",\"confidence\":0.7}}");
        agent.decide(p.getId(), "REDO", "Welcome is the required text, the app changed it by mistake", "fake", "u1");
        HealingAgentAttempt second = awaitAttempt(p.getId(), 2);
        assertEquals("READY", second.getStatus(), second.getError());
        assertEquals("APP_BUG", second.getFixKind());
        assertEquals("SKIPPED", second.getVerification());
        assertTrue(second.getSteps().get(0).getObservation().startsWith("Refused"), second.getSteps().get(0).getObservation());
        assertEquals("Welcome is the required text, the app changed it by mistake", second.getFeedback());
        first = attemptRepository.findById(first.getId()).orElseThrow();
        assertEquals("REDO", first.getDecision());
        assertEquals("CANCELLED", testRunRepository.findById(first.getVerificationRunId()).orElseThrow().getStatus(),
                "the queued re-run of the abandoned fix does not take the emulator's time");

        HealingProposal bug = agent.decide(p.getId(), "ACCEPT", null, null, "u1");
        assertEquals("APP_BUG", bug.getStatus());
        assertEquals("Welcome", testCaseRepository.findById(login.getId()).orElseThrow().getSteps().get(1).getValue());
        List<String> decisions = memoryService.forProject(version.getProjectId()).stream().map(HealingMemory::getDecision).toList();
        assertTrue(decisions.containsAll(List.of("REDO", "ACCEPTED")), decisions.toString());

        ApiException closed = assertThrows(ApiException.class, () -> agent.decide(p.getId(), "REDO", null, null, "u1"));
        assertEquals(HttpStatus.CONFLICT, closed.getStatus());
    }

    @Test
    void aFixIsNotAppliedToATestThatChangedSince() throws Exception {
        MODEL.add(valueFix("Welcome back"));
        testRunService.createTestRun(login.getId(), new CreateTestRunRequest(version.getId(), null, null, null));
        runOnce(r -> wrongTitle());
        HealingProposal p = proposalRepository.findByTestCaseId(login.getId()).get(0);
        awaitAttempt(p.getId(), 1);
        runOnce(r -> ExecutionResult.passed(List.of(), "Pixel 7"));

        TestCase tc = testCaseRepository.findById(login.getId()).orElseThrow();
        tc.getSteps().get(0).setTarget("id=something_else");
        testCaseRepository.save(tc);
        ApiException e = assertThrows(ApiException.class, () -> agent.decide(p.getId(), "ACCEPT", null, null, "u1"));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertTrue(e.getMessage().contains("Redo"));

        HealingProposal rejected = agent.decide(p.getId(), "REJECT", "I'll fix it by hand", null, "u1");
        assertEquals("REJECTED", rejected.getStatus());
        assertEquals("REJECTED", memoryService.forProject(version.getProjectId()).get(0).getDecision());
    }
}
