package com.capstone.platform.runner;

import com.capstone.platform.model.PipelineRun;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.PipelineRunRepository;
import com.capstone.platform.repository.TestRunRepository;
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

    public PipelineRunAggregator(PipelineRunRepository pipelineRunRepository,
                                 TestRunRepository testRunRepository) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.testRunRepository = testRunRepository;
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
    }
}
