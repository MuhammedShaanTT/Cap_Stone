package com.capstone.platform.runner;

import com.capstone.platform.dto.pipelinerun.CreatePipelineRunRequest;
import com.capstone.platform.dto.pipelinerun.PipelineRunResponse;
import com.capstone.platform.dto.testrun.CreateTestRunRequest;
import com.capstone.platform.dto.testrun.TestRunResponse;
import com.capstone.platform.exception.ApiException;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.Artifact;
import com.capstone.platform.model.PipelineRun;
import com.capstone.platform.model.Project;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.ArtifactRepository;
import com.capstone.platform.repository.PipelineRunRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.service.PipelineRunService;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the queue → worker → result flow against an in-memory MongoDB with the dry-run executor.
 * The scheduled worker is disabled so the test drives each poll itself.
 */
@SpringBootTest
class TestRunRunnerIntegrationTest {

    private static final MongoServer MONGO = new MongoServer(new MemoryBackend());
    private static final InetSocketAddress MONGO_ADDRESS = MONGO.bind();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.data.mongodb.uri",
                () -> "mongodb://localhost:" + MONGO_ADDRESS.getPort() + "/runner-test");
        registry.add("spring.data.mongodb.database", () -> "runner-test");
        registry.add("app.runner.enabled", () -> "false");
        registry.add("app.runner.executor", () -> "dry-run");
        Path artifacts = Files.createTempDirectory("maqp-artifacts");
        registry.add("app.artifacts.base-path", artifacts::toString);
    }

    @AfterAll
    static void stopMongo() {
        MONGO.shutdown();
    }

    @Autowired TestRunService testRunService;
    @Autowired PipelineRunService pipelineRunService;
    @Autowired TestRunQueue queue;
    @Autowired TestRunProcessor processor;
    @Autowired PipelineRunAggregator aggregator;
    @Autowired ProjectRepository projectRepository;
    @Autowired AppVersionRepository appVersionRepository;
    @Autowired TestCaseRepository testCaseRepository;
    @Autowired TestRunRepository testRunRepository;
    @Autowired PipelineRunRepository pipelineRunRepository;
    @Autowired ArtifactRepository artifactRepository;

    private AppVersion version;
    private TestCase goodCase;
    private TestCase brokenCase;

    @BeforeEach
    void setUp() {
        testRunRepository.deleteAll();
        Project project = projectRepository.save(Project.builder().name("Runner test " + System.nanoTime()).build());
        version = appVersionRepository.save(AppVersion.builder().projectId(project.getId()).version("1.0.0")
                .packageName("com.example.calculator").build());
        goodCase = testCaseRepository.save(TestCase.builder().projectId(project.getId()).name("Addition")
                .steps(List.of(
                        TestStep.builder().order(1).action("CLICK").target("btn_5").build(),
                        TestStep.builder().order(2).action("ASSERT").target("result").value("5").build()))
                .build());
        brokenCase = testCaseRepository.save(TestCase.builder().projectId(project.getId()).name("Broken")
                .steps(List.of(TestStep.builder().order(1).action("TELEPORT").target("x").build()))
                .build());
    }

    private RunnerProperties workerProps(String workerId) {
        RunnerProperties p = new RunnerProperties();
        p.setWorkerId(workerId);
        p.setMaxConcurrentRuns(1);
        return p;
    }

    /** Polls until nothing is queued or running (the worker executes on its own thread). */
    private void drain(TestRunWorker worker) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            worker.poll();
            boolean busy = worker.inFlight() > 0 || testRunRepository.findAll().stream()
                    .anyMatch(r -> "QUEUED".equals(r.getStatus()) || "RUNNING".equals(r.getStatus()));
            if (!busy) {
                return;
            }
            Thread.sleep(50);
        }
        fail("Worker did not drain the queue within 10s");
    }

    @Test
    void queuedRunsAreExecutedAndRollUpIntoThePipeline() throws Exception {
        PipelineRun pipeline = pipelineRunRepository.save(PipelineRun.builder()
                .projectId(version.getProjectId()).status("PENDING").startedAt(Instant.now()).build());

        TestRunResponse first = testRunService.createTestRun(goodCase.getId(),
                new CreateTestRunRequest(version.getId(), pipeline.getId(), null, null));
        TestRunResponse second = testRunService.createTestRun(brokenCase.getId(),
                new CreateTestRunRequest(version.getId(), pipeline.getId(), null, null));
        assertEquals("QUEUED", first.status());
        assertNotNull(first.queuedAt());
        assertNull(first.startedAt());
        assertEquals(2, pipelineRunRepository.findById(pipeline.getId()).orElseThrow().getTestRunCount());

        TestRunWorker worker = new TestRunWorker(queue, processor, aggregator, workerProps("w1"));
        drain(worker);
        worker.shutdown();

        TestRun passed = testRunRepository.findById(first.id()).orElseThrow();
        assertEquals("PASSED", passed.getStatus());
        assertEquals("w1", passed.getExecutedBy());
        assertNotNull(passed.getStartedAt());
        assertNotNull(passed.getCompletedAt());
        assertEquals(2, passed.getStepResults().size());
        assertTrue(passed.getEnvironment().startsWith("DRY_RUN"));
        Artifact logArtifact = artifactRepository.findById(passed.getArtifactRefs().get(0)).orElseThrow();
        assertEquals("LOG", logArtifact.getType());
        assertTrue(Files.readString(Path.of(logArtifact.getStorageUri())).contains("Finished with status PASSED"));

        TestRun broken = testRunRepository.findById(second.id()).orElseThrow();
        assertEquals("ERROR", broken.getStatus());
        assertEquals("INVALID_STEP", broken.getErrorType());

        PipelineRun finished = pipelineRunRepository.findById(pipeline.getId()).orElseThrow();
        assertEquals("FAILED", finished.getStatus());
        assertEquals(2, finished.getTestRunCount());
        assertEquals(1, finished.getTestPassCount());
        assertNotNull(finished.getCompletedAt());
    }

    @Test
    void creatingAPipelineRunQueuesItsTestsAndFollowsTheirResults() throws Exception {
        // Nothing approved yet, so every non-archived case runs against the latest version.
        PipelineRunResponse created = pipelineRunService.createPipelineRun(version.getProjectId(),
                new CreatePipelineRunRequest("abc1234", "main", null));
        assertEquals("PENDING", created.status());
        assertEquals(version.getId(), created.appVersionId());
        assertEquals(2, created.testRunCount());
        List<TestRun> queued = testRunRepository.findByPipelineRunId(created.id());
        assertEquals(2, queued.size());
        assertTrue(queued.stream().allMatch(r -> "QUEUED".equals(r.getStatus())
                && version.getId().equals(r.getAppVersionId())));

        TestRunWorker worker = new TestRunWorker(queue, processor, aggregator, workerProps("w1"));
        drain(worker);
        worker.shutdown();

        PipelineRunResponse finished = pipelineRunService.getPipelineRun(created.id());
        assertEquals("FAILED", finished.status());
        assertEquals(2, finished.testRunCount());
        assertEquals(1, finished.testPassCount());
        assertNotNull(finished.completedAt());
    }

    @Test
    void pipelineRunsPreferApprovedCasesAndHonourExplicitSelection() throws Exception {
        goodCase.setStatus("APPROVED");
        testCaseRepository.save(goodCase);

        PipelineRunResponse approvedOnly = pipelineRunService.createPipelineRun(version.getProjectId(),
                new CreatePipelineRunRequest(null, "main", null));
        assertEquals(1, approvedOnly.testRunCount());
        assertEquals(goodCase.getId(), testRunRepository.findByPipelineRunId(approvedOnly.id()).get(0).getTestCaseId());

        TestRunWorker worker = new TestRunWorker(queue, processor, aggregator, workerProps("w1"));
        drain(worker);
        worker.shutdown();
        assertEquals("SUCCEEDED", pipelineRunService.getPipelineRun(approvedOnly.id()).status());

        PipelineRunResponse explicit = pipelineRunService.createPipelineRun(version.getProjectId(),
                new CreatePipelineRunRequest(null, "main", "MANUAL", version.getId(),
                        List.of(brokenCase.getId()), null));
        assertEquals(1, explicit.testRunCount());
        assertEquals(brokenCase.getId(), testRunRepository.findByPipelineRunId(explicit.id()).get(0).getTestCaseId());
    }

    @Test
    void pipelineRunsAreRejectedWhenThereIsNothingToRun() {
        Project empty = projectRepository.save(Project.builder().name("Empty " + System.nanoTime()).build());
        long before = pipelineRunRepository.count();

        ApiException noVersion = assertThrows(ApiException.class, () -> pipelineRunService.createPipelineRun(
                empty.getId(), new CreatePipelineRunRequest(null, "main", null)));
        assertEquals(HttpStatus.BAD_REQUEST, noVersion.getStatus());

        appVersionRepository.save(AppVersion.builder().projectId(empty.getId()).version("1.0.0").build());
        ApiException noCases = assertThrows(ApiException.class, () -> pipelineRunService.createPipelineRun(
                empty.getId(), new CreatePipelineRunRequest(null, "main", null)));
        assertEquals(HttpStatus.BAD_REQUEST, noCases.getStatus());

        ApiException foreignCase = assertThrows(ApiException.class, () -> pipelineRunService.createPipelineRun(
                empty.getId(), new CreatePipelineRunRequest(null, "main", null, null,
                        List.of(goodCase.getId()), null)));
        assertEquals(HttpStatus.BAD_REQUEST, foreignCase.getStatus());

        assertEquals(before, pipelineRunRepository.count());
    }

    @Test
    void aRunIsClaimedOnlyOnce() {
        testRunService.createTestRun(goodCase.getId(), new CreateTestRunRequest(version.getId(), null, null, null));

        Optional<TestRun> a = queue.claimNext("w1");
        Optional<TestRun> b = queue.claimNext("w2");

        assertTrue(a.isPresent());
        assertEquals("RUNNING", a.get().getStatus());
        assertTrue(b.isEmpty());
    }

    @Test
    void onlyQueuedRunsCanBeCancelled() {
        TestRunResponse queued = testRunService.createTestRun(goodCase.getId(),
                new CreateTestRunRequest(version.getId(), null, null, null));
        assertEquals("CANCELLED", testRunService.cancelTestRun(queued.id()).status());
        assertTrue(queue.claimNext("w1").isEmpty());

        TestRunResponse other = testRunService.createTestRun(goodCase.getId(),
                new CreateTestRunRequest(version.getId(), null, null, null));
        queue.claimNext("w1");
        ApiException ex = assertThrows(ApiException.class, () -> testRunService.cancelTestRun(other.id()));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void staleRunningRunsAreReapedAndLateResultsDiscarded() {
        TestRunResponse queued = testRunService.createTestRun(goodCase.getId(),
                new CreateTestRunRequest(version.getId(), null, null, null));
        TestRun claimed = queue.claimNext("dead-worker").orElseThrow();

        List<TestRun> reaped = queue.reapStale(Instant.now().plusSeconds(1));
        assertEquals(1, reaped.size());
        TestRun after = testRunRepository.findById(queued.id()).orElseThrow();
        assertEquals("ERROR", after.getStatus());
        assertEquals("TIMEOUT", after.getErrorType());

        // The dead worker comes back and tries to report: its result must not overwrite the reap.
        processor.process(claimed, "dead-worker");
        assertEquals("ERROR", testRunRepository.findById(queued.id()).orElseThrow().getStatus());
    }
}
