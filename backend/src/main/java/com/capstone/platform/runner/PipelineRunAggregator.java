package com.capstone.platform.runner;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.PipelineRun;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.PipelineRunRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.explore.AutoTestService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Derives a pipeline run's status and counters from the test runs linked to it.
 *
 * <p>PENDING until one of its runs starts, RUNNING while any is QUEUED/RUNNING, then SUCCEEDED
 * when every non-cancelled run PASSED, otherwise FAILED. Security scans will feed in here once
 * the scan runner exists.
 */
@Component
public class PipelineRunAggregator {

    private static final Set<String> ACTIVE = Set.of("QUEUED", "RUNNING");

    private final PipelineRunRepository pipelineRunRepository;
    private final TestRunRepository testRunRepository;
    private final MongoTemplate mongo;

    public PipelineRunAggregator(PipelineRunRepository pipelineRunRepository,
                                 TestRunRepository testRunRepository) {
        this(pipelineRunRepository, testRunRepository, null);
    }

    @Autowired
    public PipelineRunAggregator(PipelineRunRepository pipelineRunRepository,
                                 TestRunRepository testRunRepository, MongoTemplate mongo) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.testRunRepository = testRunRepository;
        this.mongo = mongo;
    }

    public synchronized void refresh(String pipelineRunId) {
        if (pipelineRunId == null || pipelineRunId.isBlank()) {
            return;
        }
        PipelineRun pipeline = pipelineRunRepository.findById(pipelineRunId).orElse(null);
        if (pipeline == null || "CANCELLED".equals(pipeline.getStatus())) {
            return;
        }
        List<TestRun> runs = testRunRepository.findByPipelineRunId(pipelineRunId);
        List<TestRun> counted = runs.stream().filter(r -> !"CANCELLED".equals(r.getStatus())).toList();
        int passed = (int) counted.stream().filter(r -> "PASSED".equals(r.getStatus())).count();
        boolean anyActive = counted.stream().anyMatch(r -> ACTIVE.contains(r.getStatus()));
        boolean anyStarted = counted.stream().anyMatch(r -> !"QUEUED".equals(r.getStatus()));

        pipeline.setTestRunCount(counted.size());
        pipeline.setTestPassCount(passed);

        if (anyActive) {
            if (anyStarted) {
                pipeline.setStatus("RUNNING");
            }
            pipeline.setCompletedAt(null);
            pipeline.setDurationMs(null);
        } else if (!counted.isEmpty()) {
            pipeline.setStatus(passed == counted.size() ? "SUCCEEDED" : "FAILED");
            Instant done = Instant.now();
            pipeline.setCompletedAt(done);
            if (pipeline.getStartedAt() != null) {
                pipeline.setDurationMs(Duration.between(pipeline.getStartedAt(), done).toMillis());
            }
        }
        pipelineRunRepository.save(pipeline);
        if (!anyActive && !counted.isEmpty()) {
            finishAutoTest(pipeline, passed, counted.size());
        }
    }

    /** The tests written after an upload have all run: say so on the app version. */
    private void finishAutoTest(PipelineRun pipeline, int passed, int total) {
        if (mongo == null || pipeline.getAppVersionId() == null || !"UPLOAD".equals(pipeline.getTriggerType())) {
            return;
        }
        String message = passed == total
                ? (total == 1 ? "The test" : "All " + total + " tests") + " written from the app's screens passed on the emulator."
                : passed + " of " + total + " tests passed on the emulator; " + (total - passed) + " failed."
                        + " Open the test runs to see which step failed.";
        mongo.updateFirst(new Query(Criteria.where("_id").is(pipeline.getAppVersionId())
                        .and("autoTestPipelineRunId").is(pipeline.getId())),
                AutoTestService.statusUpdate(AutoTestService.COMPLETED, message), AppVersion.class);
    }
}
