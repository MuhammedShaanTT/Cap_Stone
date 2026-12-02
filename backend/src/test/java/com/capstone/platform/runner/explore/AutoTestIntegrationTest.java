package com.capstone.platform.runner.explore;

import com.capstone.platform.dto.appversion.AppVersionResponse;
import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.PipelineRun;
import com.capstone.platform.model.Project;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.repository.AppVersionRepository;
import com.capstone.platform.repository.PipelineRunRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.PipelineRunAggregator;
import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.device.DeviceStatus;
import com.capstone.platform.service.AppVersionService;
import com.capstone.platform.service.apk.AxmlBuilder;
import de.bwaldvogel.mongo.MongoServer;
import de.bwaldvogel.mongo.backend.memory.MemoryBackend;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Upload -> automatic testing against an in-memory MongoDB: the package comes from the APK, the
 * worker waits for the device and claims the upload, and the tests written from the exploration
 * are queued as a pipeline run. The explorer itself is replaced by the scripted {@link FakeApp}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AutoTestIntegrationTest {

    private static final MongoServer MONGO = new MongoServer(new MemoryBackend());
    private static final InetSocketAddress MONGO_ADDRESS = MONGO.bind();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.data.mongodb.uri",
                () -> "mongodb://localhost:" + MONGO_ADDRESS.getPort() + "/autotest-test");
        registry.add("spring.data.mongodb.database", () -> "autotest-test");
        registry.add("app.runner.enabled", () -> "false");
        registry.add("app.runner.executor", () -> "dry-run");
        Path artifacts = Files.createTempDirectory("maqp-autotest");
        registry.add("app.artifacts.base-path", artifacts::toString);
    }

    @AfterAll
    static void stopMongo() {
        MONGO.shutdown();
    }

    @MockitoBean AppExplorer explorer;

    @Autowired AppVersionService appVersionService;
    @Autowired AutoTestService autoTestService;
    @Autowired MongoTemplate mongo;
    @Autowired ProjectRepository projects;
    @Autowired AppVersionRepository versions;
    @Autowired TestCaseRepository testCases;
    @Autowired TestRunRepository testRuns;
    @Autowired PipelineRunRepository pipelines;
    @Autowired AppExplorationRepository explorations;
    @Autowired PipelineRunAggregator aggregator;
    @Autowired MockMvc mvc;

    private Project project;

    @BeforeEach
    void newProject() {
        project = projects.save(Project.builder().name("Tic Tac Toe " + System.nanoTime()).build());
    }

    private AppVersionResponse uploadTicTacToe(String version) throws Exception {
        Path dir = Files.createTempDirectory("apk");
        Path apk = AxmlBuilder.apk(dir, AxmlBuilder.manifest(FakeApp.PKG, 21, "1.60",
                FakeApp.PKG + ".SplashActivity"));
        return appVersionService.uploadApkDirect(project.getId(), version,
                new MockMultipartFile("file", "Tic+Tac+Toe_1.60.apk", "application/vnd.android.package-archive",
                        Files.readAllBytes(apk)));
    }

    @Test
    void uploadReadsThePackageFromTheApkAndStartsAutomaticTesting() throws Exception {
        AppVersionResponse uploaded = uploadTicTacToe("1.60");

        assertEquals(FakeApp.PKG, uploaded.packageName(), "not the old hard-coded com.example.calculator");
        assertEquals("21", uploaded.versionCode());
        assertEquals("PENDING", uploaded.autoTestStatus());
        assertNotNull(uploaded.autoTestUpdatedAt());
    }

    @Test
    void filesThatAreNotRealApksAreNotTested() {
        AppVersionResponse uploaded = appVersionService.uploadApkDirect(project.getId(), "fake",
                new MockMultipartFile("file", "sample.apk", "application/octet-stream", "not an apk".getBytes()));

        assertEquals("SKIPPED", uploaded.autoTestStatus());
        assertNull(uploaded.packageName());
    }

    @Test
    void testsWrittenFromTheExplorationAreQueuedAsAPipelineRun() throws Exception {
        AppVersion older = versions.save(AppVersion.builder().projectId(project.getId()).version("1.59").build());
        TestCase oldGenerated = testCases.save(TestCase.builder().projectId(project.getId()).appVersionId(older.getId())
                .name("old").generatedBy(ExplorationTestGenerator.BY_EXPLORER).status("APPROVED").build());
        TestCase handWritten = testCases.save(TestCase.builder().projectId(project.getId()).appVersionId(older.getId())
                .name("mine").generatedBy("MANUAL").status("APPROVED").build());
        AppVersion v = versions.findById(uploadTicTacToe("1.60").id()).orElseThrow();
        when(explorer.explore(any(), anyString())).thenAnswer(inv -> exploreFakeApp(inv.getArgument(0)));

        autoTestService.run(v);

        AppVersion after = versions.findById(v.getId()).orElseThrow();
        assertEquals("QUEUED", after.getAutoTestStatus(), after.getAutoTestMessage());
        assertTrue(after.getAutoTestMessage().contains("real screen(s) are queued"), after.getAutoTestMessage());
        assertNotNull(after.getAutoTestExplorationId());

        List<TestCase> written = testCases.findByAppVersionId(v.getId());
        assertTrue(written.size() >= 5, "launch test plus one per screen, got " + written.size());
        assertTrue(written.stream().allMatch(tc -> "APPROVED".equals(tc.getStatus())
                && ExplorationTestGenerator.BY_EXPLORER.equals(tc.getGeneratedBy())));

        PipelineRun pipeline = pipelines.findById(after.getAutoTestPipelineRunId()).orElseThrow();
        assertEquals("UPLOAD", pipeline.getTriggerType());
        assertEquals(v.getId(), pipeline.getAppVersionId());
        List<TestRun> runs = testRuns.findByPipelineRunId(pipeline.getId());
        assertEquals(written.size(), runs.size());
        assertTrue(runs.stream().allMatch(r -> "QUEUED".equals(r.getStatus())));

        assertEquals("ARCHIVED", testCases.findById(oldGenerated.getId()).orElseThrow().getStatus());
        assertEquals("APPROVED", testCases.findById(handWritten.getId()).orElseThrow().getStatus());

        // When the last run finishes, the version says how it went instead of "queued".
        for (int i = 0; i < runs.size(); i++) {
            TestRun r = runs.get(i);
            r.setStatus(i == 0 ? "FAILED" : "PASSED");
            testRuns.save(r);
            aggregator.refresh(pipeline.getId());
            if (i < runs.size() - 1) {
                assertEquals("QUEUED", versions.findById(v.getId()).orElseThrow().getAutoTestStatus());
            }
        }
        AppVersion done = versions.findById(v.getId()).orElseThrow();
        assertEquals("COMPLETED", done.getAutoTestStatus());
        assertEquals((runs.size() - 1) + " of " + runs.size() + " tests passed on the emulator; 1 failed."
                + " Open the test runs to see which step failed.", done.getAutoTestMessage());
    }

    @Test
    void testingAgainReplacesTheTestsWrittenTheFirstTime() throws Exception {
        AppVersion v = versions.findById(uploadTicTacToe("1.60").id()).orElseThrow();
        when(explorer.explore(any(), anyString())).thenAnswer(inv -> exploreFakeApp(inv.getArgument(0)));
        autoTestService.run(v);
        List<String> first = testCases.findByAppVersionId(v.getId()).stream().map(TestCase::getId).toList();

        appVersionService.restartAutoTest(project.getId(), v.getId());
        autoTestService.run(versions.findById(v.getId()).orElseThrow());

        List<TestCase> all = testCases.findByAppVersionId(v.getId());
        assertEquals(2 * first.size(), all.size());
        assertTrue(all.stream().filter(tc -> first.contains(tc.getId())).allMatch(tc -> "ARCHIVED".equals(tc.getStatus())));
        assertEquals(first.size(), all.stream().filter(tc -> "APPROVED".equals(tc.getStatus())).count());
    }

    @Test
    void aFailedExplorationIsShownOnTheVersion() throws Exception {
        AppVersion v = versions.findById(uploadTicTacToe("1.61").id()).orElseThrow();
        when(explorer.explore(any(), anyString())).thenAnswer(inv -> explorations.save(AppExploration.builder()
                .appVersionId(v.getId()).projectId(project.getId()).status("FAILED")
                .errorMessage("Appium could not install or start the app: INSTALL_FAILED_NO_MATCHING_ABIS")
                .startedAt(Instant.now()).build()));

        autoTestService.run(v);

        AppVersion after = versions.findById(v.getId()).orElseThrow();
        assertEquals("FAILED", after.getAutoTestStatus());
        assertTrue(after.getAutoTestMessage().contains("INSTALL_FAILED_NO_MATCHING_ABIS"));
        assertNull(after.getAutoTestPipelineRunId());
    }

    @Test
    void workerWaitsForTheEmulatorThenTakesTheUpload() throws Exception {
        AppVersion v = versions.findById(uploadTicTacToe("1.62").id()).orElseThrow();
        AppVersion interrupted = versions.save(AppVersion.builder().projectId(project.getId()).version("1.63")
                .autoTestStatus("EXPLORING").autoTestUpdatedAt(Instant.now()).build());
        DeviceManager devices = mock(DeviceManager.class);
        AutoTestService service = mock(AutoTestService.class);
        when(devices.usesDevice()).thenReturn(true);
        when(devices.status()).thenReturn(deviceStatus(false));
        AutoTestWorker worker = new AutoTestWorker(mongo, service, devices);
        try {
            worker.poll();

            AppVersion waiting = versions.findById(v.getId()).orElseThrow();
            assertEquals("WAITING_FOR_DEVICE", waiting.getAutoTestStatus());
            assertTrue(waiting.getAutoTestMessage().contains("No Android emulator is running."));
            assertEquals("WAITING_FOR_DEVICE", versions.findById(interrupted.getId()).orElseThrow().getAutoTestStatus(),
                    "a version cut off by a restart starts over");

            when(devices.status()).thenReturn(deviceStatus(true));
            worker.poll();

            verify(service, timeout(5000)).run(any(AppVersion.class));
            long exploring = versions.findAll().stream().filter(x -> "EXPLORING".equals(x.getAutoTestStatus())).count();
            assertEquals(1, exploring, "one upload at a time");
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void pagesOfTheWebAppLoadWhenOpenedDirectly() throws Exception {
        mvc.perform(get("/app/projects/abc/versions")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/login")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/api/v1/projects")).andExpect(status().is4xxClientError());
    }

    private AppExploration exploreFakeApp(AppVersion v) {
        FakeApp.FakeTicker ticker = new FakeApp.FakeTicker();
        return new AppExplorer((ver, apk, log) -> new FakeApp(ticker), null, explorations, null,
                new AutoTestProperties(), ticker).explore(v, "/tmp/app.apk");
    }

    private static DeviceStatus deviceStatus(boolean ready) {
        return new DeviceStatus(ready, "appium", ready ? null : "No Android emulator is running.",
                ready ? null : "Open Android Studio, go to Device Manager and press play.", "adb", true, List.of(),
                ready ? "emulator-5554" : null, "http://localhost:4723", ready, ready ? "3.6.0" : null, true,
                Instant.now());
    }
}
