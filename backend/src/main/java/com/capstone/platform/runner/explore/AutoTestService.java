package com.capstone.platform.runner.explore;

import com.capstone.platform.dto.pipelinerun.CreatePipelineRunRequest;
import com.capstone.platform.dto.pipelinerun.PipelineRunResponse;
import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.Project;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.service.PipelineRunService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Automatic testing of one uploaded app version: explore the app on the emulator, write test cases
 * from the screens it really has, and queue them as a pipeline run. Progress is written to the
 * version's {@code autoTest*} fields, which the App Versions page shows.
 */
public class AutoTestService {

    private static final Logger log = LoggerFactory.getLogger(AutoTestService.class);

    public static final String PENDING = "PENDING";
    public static final String WAITING_FOR_DEVICE = "WAITING_FOR_DEVICE";
    public static final String EXPLORING = "EXPLORING";
    public static final String GENERATING = "GENERATING";
    public static final String QUEUED = "QUEUED";
    /** The generated tests have all run; the message says how many passed. */
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";
    /** States in which the worker still has something to do. */
    public static final Set<String> ACTIVE = Set.of(PENDING, WAITING_FOR_DEVICE, EXPLORING, GENERATING);

    private final MongoTemplate mongo;
    private final AppExplorer explorer;
    private final ExplorationTestGenerator generator;
    private final TestCaseRepository testCases;
    private final PipelineRunService pipelines;
    private final RunArtifactStore artifacts;
    private final ProjectRepository projects;
    private final AutoTestProperties props;

    public AutoTestService(MongoTemplate mongo, AppExplorer explorer, ExplorationTestGenerator generator,
                           TestCaseRepository testCases, PipelineRunService pipelines, RunArtifactStore artifacts,
                           ProjectRepository projects, AutoTestProperties props) {
        this.mongo = mongo;
        this.explorer = explorer;
        this.generator = generator;
        this.testCases = testCases;
        this.pipelines = pipelines;
        this.artifacts = artifacts;
        this.projects = projects;
        this.props = props;
    }

    /** Runs automatic testing for a version the worker has claimed (status EXPLORING). */
    public void run(AppVersion v) {
        String apkPath = artifacts.resolveLocalPath(v.getArtifactRef()).orElse(null);
        if (apkPath == null) {
            setStatus(v.getId(), FAILED, "The uploaded APK file is missing on disk. Upload it again.");
            return;
        }
        log.info("Automatic testing of {} version {}: exploring the app", v.getPackageName(), v.getVersion());
        AppExploration exp = explorer.explore(v, apkPath);
        Update link = new Update().set("autoTestExplorationId", exp.getId());
        if (exp.getPackageName() != null && (v.getPackageName() == null || v.getPackageName().isBlank())) {
            link.set("packageName", exp.getPackageName());
        }
        mongo.updateFirst(byId(v.getId()), link, AppVersion.class);
        if (!"COMPLETED".equals(exp.getStatus())) {
            setStatus(v.getId(), FAILED, "Couldn't explore the app on the emulator: " + exp.getErrorMessage());
            return;
        }

        int screens = exp.getScreens().size();
        setStatus(v.getId(), GENERATING, "Explored " + screens + " screen(s) of the app. Writing test cases from them...");
        String appName = projects.findById(v.getProjectId()).map(Project::getName).orElse(null);
        List<TestCase> cases = generator.generate(exp, v, appName, props.getMaxTestCases());
        if (cases.isEmpty()) {
            setStatus(v.getId(), FAILED, "The app's screens had nothing a test could check (no ids, texts or labels"
                    + " on them), so no test cases were written.");
            return;
        }
        long archived = archiveOlderGeneratedTests(v);
        List<TestCase> saved = testCases.saveAll(cases);
        PipelineRunResponse pipeline = pipelines.createPipelineRun(v.getProjectId(), new CreatePipelineRunRequest(
                null, "auto-test", "UPLOAD", v.getId(), saved.stream().map(TestCase::getId).toList(), null));
        String note = exp.getErrorMessage() != null ? " (exploring " + lowerFirst(exp.getErrorMessage()) + ")" : "";
        Update done = statusUpdate(QUEUED, saved.size() + " test case(s) written from " + screens
                + " real screen(s) are queued on the emulator" + note + ".")
                .set("autoTestPipelineRunId", pipeline.id());
        mongo.updateFirst(byId(v.getId()), done, AppVersion.class);
        log.info("Automatic testing of version {}: {} test case(s) queued in pipeline {}{}", v.getId(), saved.size(),
                pipeline.id(), archived > 0 ? " (" + archived + " older generated case(s) archived)" : "");
    }

    /**
     * Test cases generated for earlier uploads target an older build; archive them so "Trigger New
     * Run" picks the ones for the newest build. Hand-written cases are never touched.
     */
    long archiveOlderGeneratedTests(AppVersion v) {
        Query older = new Query(Criteria.where("projectId").is(v.getProjectId())
                .and("appVersionId").ne(v.getId())
                .and("generatedBy").in(ExplorationTestGenerator.BY_EXPLORER, ExplorationTestGenerator.BY_AI)
                .and("status").ne("ARCHIVED"));
        return mongo.updateMulti(older, new Update().set("status", "ARCHIVED"), TestCase.class).getModifiedCount();
    }

    public void setStatus(String versionId, String status, String message) {
        mongo.updateFirst(byId(versionId), statusUpdate(status, message), AppVersion.class);
    }

    public static Update statusUpdate(String status, String message) {
        return new Update().set("autoTestStatus", status)
                .set("autoTestMessage", message)
                .set("autoTestUpdatedAt", Instant.now());
    }

    private static Query byId(String id) {
        return new Query(Criteria.where("_id").is(id));
    }

    private static String lowerFirst(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
