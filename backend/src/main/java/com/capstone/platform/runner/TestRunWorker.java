package com.capstone.platform.runner;

import com.capstone.platform.model.TestRun;
import com.capstone.platform.runner.device.DeviceManager;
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
 *
 * <p>With a real device (the Appium executor) runs go one at a time, because they share the single
 * emulator, and runs stay QUEUED while the emulator or Appium is not available.
 */
public class TestRunWorker {

    private static final Logger log = LoggerFactory.getLogger(TestRunWorker.class);

    private final TestRunQueue queue;
    private final TestRunProcessor processor;
    private final PipelineRunAggregator pipelineAggregator;
    private final RunnerProperties props;
    private final ExecutorService pool;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final DeviceManager devices;
    private final int slots;

    public TestRunWorker(TestRunQueue queue, TestRunProcessor processor,
                         PipelineRunAggregator pipelineAggregator, RunnerProperties props) {
        this(queue, processor, pipelineAggregator, props, null);
    }

    public TestRunWorker(TestRunQueue queue, TestRunProcessor processor,
                         PipelineRunAggregator pipelineAggregator, RunnerProperties props,
                         DeviceManager devices) {
        this.queue = queue;
        this.processor = processor;
        this.pipelineAggregator = pipelineAggregator;
        this.props = props;
        this.devices = devices;
        int configured = Math.max(1, props.getMaxConcurrentRuns());
        if (devices != null && devices.usesDevice() && configured > 1) {
            log.warn("app.runner.max-concurrent-runs={} ignored: test runs share one device, so they run one at a time",
                    configured);
            configured = 1;
        }
        this.slots = configured;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(slots, r -> {
            Thread t = new Thread(r, "test-run-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        log.info("Test run worker {} started (executor slots: {}, poll every {} ms)",
                props.getWorkerId(), slots, props.getPollIntervalMs());
    }

    @Scheduled(fixedDelayString = "${app.runner.poll-interval-ms:2000}",
               initialDelayString = "${app.runner.initial-delay-ms:5000}")
    public void poll() {
        try {
            reapStaleRuns();
            if (inFlight.get() >= slots) {
                return;
            }
            if (devices != null && !devices.canStartRuns()) {
                return;
            }
            if (devices != null && devices.usesDevice() && devices.isBusy()) {
                return; // an app exploration has the emulator; runs start when it is done
            }
            while (inFlight.get() < slots) {
                Optional<TestRun> claimed = queue.claimNext(props.getWorkerId());
                if (claimed.isEmpty()) {
                    return;
                }
                TestRun run = claimed.get();
                inFlight.incrementAndGet();
                log.info("Claimed test run {} (test case {})", run.getId(), run.getTestCaseId());
                pool.submit(() -> {
                    try {
                        if (devices != null && devices.usesDevice()) {
                            devices.withDevice(() -> processor.process(run, props.getWorkerId()));
                        } else {
                            processor.process(run, props.getWorkerId());
                        }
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
