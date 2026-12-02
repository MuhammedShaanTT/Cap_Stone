package com.capstone.platform.runner.explore;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatic testing after an APK upload ({@code app.autotest.*}): install the app on the emulator,
 * explore its first screens, generate test cases from what is really there and queue a pipeline run.
 */
@ConfigurationProperties(prefix = "app.autotest")
public class AutoTestProperties {

    /** Start automatic testing whenever a real APK is uploaded. */
    private boolean onUpload = true;

    /** How often the auto-test worker looks for uploaded versions to test, in milliseconds. */
    private long pollIntervalMs = 3000;

    /** At most this many taps while exploring an app (over all screens). */
    private int maxTaps = 15;

    /**
     * At most this many taps on each screen below the first, so one screen full of toggles doesn't
     * use up the whole budget before the others are tried.
     */
    private int maxTapsPerScreen = 4;

    /** How deep to explore: 1 = only the first screen's taps, 2 = also the taps on the screens they open. */
    private int maxDepth = 2;

    /** At most this many test cases are generated per version. */
    private int maxTestCases = 10;

    /**
     * How long to wait for the app's first screen after launch, and for splash, promo or ad screens
     * to close, in seconds.
     */
    private long launchTimeoutSeconds = 60;

    /**
     * After launch, keep watching the first screen this long before exploring, because promo
     * screens often open a few seconds after it, in milliseconds.
     */
    private long launchObserveMs = 10000;

    /** How long to wait for a screen to stop changing after a tap, in seconds. */
    private long settleTimeoutSeconds = 12;

    /** Delay between two looks at the screen while waiting for it to settle, in milliseconds. */
    private long settlePollMs = 1500;

    /**
     * Elements whose text, label or id contains one of these words are never tapped while exploring:
     * they usually leave the app, open a store page or start a purchase.
     */
    private List<String> skipWords = new ArrayList<>(List.of(
            "rate", "review", "share", "more games", "more apps", "privacy", "policy", "terms",
            "remove ads", "no ads", "buy", "purchase", "upgrade", "premium", "subscribe", "facebook",
            "twitter", "instagram", "youtube", "feedback", "contact", "email", "mail", "install",
            "download", "update", "exit", "quit", "logout", "log out", "sign out", "delete", "uninstall",
            "advert", "sponsored", "store", "play store"));

    public boolean isOnUpload() { return onUpload; }
    public void setOnUpload(boolean onUpload) { this.onUpload = onUpload; }
    public long getPollIntervalMs() { return pollIntervalMs; }
    public void setPollIntervalMs(long pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }
    public int getMaxTaps() { return maxTaps; }
    public void setMaxTaps(int maxTaps) { this.maxTaps = maxTaps; }
    public int getMaxTapsPerScreen() { return maxTapsPerScreen; }
    public void setMaxTapsPerScreen(int maxTapsPerScreen) { this.maxTapsPerScreen = maxTapsPerScreen; }
    public int getMaxDepth() { return maxDepth; }
    public void setMaxDepth(int maxDepth) { this.maxDepth = maxDepth; }
    public long getLaunchObserveMs() { return launchObserveMs; }
    public void setLaunchObserveMs(long launchObserveMs) { this.launchObserveMs = launchObserveMs; }
    public int getMaxTestCases() { return maxTestCases; }
    public void setMaxTestCases(int maxTestCases) { this.maxTestCases = maxTestCases; }
    public long getLaunchTimeoutSeconds() { return launchTimeoutSeconds; }
    public void setLaunchTimeoutSeconds(long launchTimeoutSeconds) { this.launchTimeoutSeconds = launchTimeoutSeconds; }
    public long getSettleTimeoutSeconds() { return settleTimeoutSeconds; }
    public void setSettleTimeoutSeconds(long settleTimeoutSeconds) { this.settleTimeoutSeconds = settleTimeoutSeconds; }
    public long getSettlePollMs() { return settlePollMs; }
    public void setSettlePollMs(long settlePollMs) { this.settlePollMs = settlePollMs; }
    public List<String> getSkipWords() { return skipWords; }
    public void setSkipWords(List<String> skipWords) { this.skipWords = skipWords; }
}
