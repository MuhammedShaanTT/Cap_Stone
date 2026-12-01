package com.capstone.platform.runner;

import com.capstone.platform.model.TestRun;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Background loop that pulls QUEUED test runs and executes them, at most
 * {@code app.runner.max-concurrent-runs} at a time. Registered by {@link RunnerConfig} only when
 * {@code app.runner.enabled=true}.
 */
public class TestRunWorker {

    private static final Logger log = LoggerFactory.getLogger(TestRunWorker.class);

    private final TestRunQueue queue;
    private final TestRunProcessor processor;
    private final PipelineRunAggregator pipelineAggregator;
    private final RunnerProperties props;
    private final ExecutorService pool;
    private final AtomicInteger inFlight = new AtomicInteger();

    public TestRunWorker(TestRunQueue queue, TestRunProcessor processor,
                         PipelineRunAggregator pipelineAggregator, RunnerProperties props) {
        this.queue = queue;
        this.processor = processor;
        this.pipelineAggregator = pipelineAggregator;
        this.props = props;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(Math.max(1, props.getMaxConcurrentRuns()), r -> {
            Thread t = new Thread(r, "test-run-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        log.info("Test run worker {} started (executor slots: {}, poll every {} ms)",
                props.getWorkerId(), props.getMaxConcurrentRuns(), props.getPollIntervalMs());
    }

    @Scheduled(fixedDelayString = "${app.runner.poll-interval-ms:2000}",
               initialDelayString = "${app.runner.initial-delay-ms:5000}")
    public void poll() {
        try {
            reapStaleRuns();
            while (inFlight.get() < Math.max(1, props.getMaxConcurrentRuns())) {
                Optional<TestRun> claimed = queue.claimNext(props.getWorkerId());
                if (claimed.isEmpty()) {
                    return;
                }
                TestRun run = claimed.get();
                inFlight.incrementAndGet();
                log.info("Claimed test run {} (test case {})", run.getId(), run.getTestCaseId());
                pool.submit(() -> {
                    try {
                        processor.process(run, props.getWorkerId());
                    } catch (Throwable t) {
                        log.error("Test run {} crashed the worker thread", run.getId(), t);
                    } finally {
                        inFlight.decrementAndGet();
                    }
                });
            }
        } catch (RuntimeException e) {
            log.error("Test run poll failed: {}", e.getMessage(), e);
        }
    }

    private void reapStaleRuns() {
        Instant cutoff = Instant.now().minusSeconds(props.getMaxRunDurationSeconds());
        for (TestRun reaped : queue.reapStale(cutoff)) {
            log.warn("Test run {} exceeded {}s and was marked ERROR", reaped.getId(), props.getMaxRunDurationSeconds());
            pipelineAggregator.refresh(reaped.getPipelineRunId());
        }
    }

    int inFlight() {
        return inFlight.get();
    }

    @PreDestroy
    public void shutdown() throws InterruptedException {
        pool.shutdown();
        if (!pool.awaitTermination(30, TimeUnit.SECONDS)) {
            pool.shutdownNow();
        }
    }
}
