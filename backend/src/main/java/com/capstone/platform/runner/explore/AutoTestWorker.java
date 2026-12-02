package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.device.DeviceStatus;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.capstone.platform.runner.explore.AutoTestService.EXPLORING;
import static com.capstone.platform.runner.explore.AutoTestService.GENERATING;
import static com.capstone.platform.runner.explore.AutoTestService.PENDING;
import static com.capstone.platform.runner.explore.AutoTestService.SKIPPED;
import static com.capstone.platform.runner.explore.AutoTestService.WAITING_FOR_DEVICE;

/**
 * Picks up app versions whose APK was just uploaded (auto-test PENDING) and tests them
 * automatically, one at a time, on its own thread so the test run worker keeps polling. While the
 * emulator or Appium is down, versions wait with the reason shown on the App Versions page.
 */
public class AutoTestWorker {

    private static final Logger log = LoggerFactory.getLogger(AutoTestWorker.class);

    private final MongoTemplate mongo;
    private final AutoTestService service;
    private final DeviceManager devices;
    private final ExecutorService executor;
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile boolean recovered;

    public AutoTestWorker(MongoTemplate mongo, AutoTestService service, DeviceManager devices) {
        this.mongo = mongo;
        this.service = service;
        this.devices = devices;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "auto-test-worker");
            t.setDaemon(true);
            return t;
        });
    }

    @Scheduled(fixedDelayString = "${app.autotest.poll-interval-ms:3000}",
               initialDelayString = "${app.autotest.initial-delay-ms:4000}")
    public void poll() {
        try {
            if (!recovered) {
                recoverInterrupted();
                recovered = true;
            }
            if (busy.get() || !hasWaitingVersions()) {
                return;
            }
            if (!devices.usesDevice()) {
                mongo.updateMulti(waiting(), AutoTestService.statusUpdate(SKIPPED,
                        "The test runner is in dry-run mode (RUNNER_EXECUTOR=dry-run), so there is no emulator"
                                + " to explore the app on. Set RUNNER_EXECUTOR=appium to test on the emulator."),
                        AppVersion.class);
                return;
            }
            DeviceStatus status = devices.status();
            if (!status.ready()) {
                markWaiting(status.problem() + (status.fix() != null ? " " + status.fix() : ""));
                return;
            }
            Optional<AppVersion> claimed = claim(status.serial());
            if (claimed.isEmpty()) {
                return;
            }
            AppVersion v = claimed.get();
            busy.set(true);
            log.info("Starting automatic testing of version {} ({})", v.getVersion(), v.getId());
            executor.submit(() -> {
                try {
                    service.run(v);
                } catch (Throwable t) {
                    log.error("Automatic testing of version {} crashed", v.getId(), t);
                    service.setStatus(v.getId(), AutoTestService.FAILED, "Automatic testing stopped with an error: "
                            + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                } finally {
                    busy.set(false);
                }
            });
        } catch (RuntimeException e) {
            log.error("Auto-test poll failed: {}", e.getMessage(), e);
        }
    }

    boolean isBusy() {
        return busy.get();
    }

    private boolean hasWaitingVersions() {
        return mongo.exists(waiting(), AppVersion.class);
    }

    private static Query waiting() {
        return new Query(Criteria.where("autoTestStatus").in(PENDING, WAITING_FOR_DEVICE));
    }

    /** Oldest waiting version first; atomic, so two platform instances never test the same upload. */
    private Optional<AppVersion> claim(String serial) {
        Query q = waiting().with(Sort.by(Sort.Direction.ASC, "autoTestUpdatedAt")).limit(1);
        Update u = AutoTestService.statusUpdate(EXPLORING, "Installing the app on " + serial
                + " and exploring its screens (takes a few minutes)...");
        return Optional.ofNullable(mongo.findAndModify(q, u, FindAndModifyOptions.options().returnNew(true),
                AppVersion.class));
    }

    private void markWaiting(String reason) {
        String message = "Waiting for the test device: " + reason;
        Query q = new Query(new Criteria().orOperator(
                Criteria.where("autoTestStatus").is(PENDING),
                Criteria.where("autoTestStatus").is(WAITING_FOR_DEVICE).and("autoTestMessage").ne(message)));
        mongo.updateMulti(q, AutoTestService.statusUpdate(WAITING_FOR_DEVICE, message), AppVersion.class);
    }

    /** Versions left mid-way by a restart start over. */
    private void recoverInterrupted() {
        long n = mongo.updateMulti(new Query(Criteria.where("autoTestStatus").in(EXPLORING, GENERATING)),
                AutoTestService.statusUpdate(PENDING, "Starting over: the platform restarted while this version was being tested."),
                AppVersion.class).getModifiedCount();
        mongo.updateMulti(new Query(Criteria.where("status").is("RUNNING")),
                new Update().set("status", "FAILED").set("errorMessage", "Interrupted by a platform restart")
                        .set("completedAt", Instant.now()),
                AppExploration.class);
        if (n > 0) {
            log.info("Restarting automatic testing for {} version(s) interrupted by a restart", n);
        }
    }

    @PreDestroy
    public void shutdown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(10, TimeUnit.SECONDS);
    }
}
