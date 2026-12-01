package com.capstone.platform.runner;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.InetAddress;
import java.util.UUID;

/**
 * Settings for the background job runner ({@code app.runner.*}) and the Appium
 * execution backend ({@code app.appium.*}).
 */
@ConfigurationProperties(prefix = "app.runner")
public class RunnerProperties {

    /** Turn the background worker on or off (e.g. off for API-only instances). */
    private boolean enabled = true;

    /** Delay between polls of the queue, in milliseconds. */
    private long pollIntervalMs = 2000;

    /** How many test runs this instance executes at once. One device = 1. */
    private int maxConcurrentRuns = 1;

    /** A RUNNING job older than this is assumed orphaned (crashed worker) and marked ERROR. */
    private long maxRunDurationSeconds = 900;

    /** Which executor runs tests: "appium" (real device/emulator) or "dry-run" (validate steps only). */
    private String executor = "appium";

    /** Identifier stamped on every run this instance executes. */
    private String workerId = defaultWorkerId();

    private static String defaultWorkerId() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "worker";
        }
        return host + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public long getPollIntervalMs() { return pollIntervalMs; }
    public void setPollIntervalMs(long pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }
    public int getMaxConcurrentRuns() { return maxConcurrentRuns; }
    public void setMaxConcurrentRuns(int maxConcurrentRuns) { this.maxConcurrentRuns = maxConcurrentRuns; }
    public long getMaxRunDurationSeconds() { return maxRunDurationSeconds; }
    public void setMaxRunDurationSeconds(long maxRunDurationSeconds) { this.maxRunDurationSeconds = maxRunDurationSeconds; }
    public String getExecutor() { return executor; }
    public void setExecutor(String executor) { this.executor = executor; }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }
}
