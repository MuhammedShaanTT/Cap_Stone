package com.capstone.platform.runner.explore;

/**
 * The few things the explorer needs from a live app session. {@link AppiumExploreSession} is the
 * real one; tests use a scripted fake.
 */
public interface ExploreSession extends AutoCloseable {

    /** UiAutomator2 page source XML of the current screen. */
    String pageSource();

    /** PNG of the current screen, or null if it could not be taken. */
    byte[] screenshot();

    /** Package of the app in the foreground. */
    String currentPackage();

    /** Activity in the foreground, e.g. ".WelcomeActivity"; may be null. */
    String currentActivity();

    /** Finds the element for a runner target (resource id, text=..., ~label, xpath=...) and taps it. */
    void tap(String target);

    /** Presses the Android back button. */
    void back();

    /** Stops the app and starts it again from its launcher activity. */
    void relaunch(String packageName);

    /** Package Appium installed and launched (from the APK), or null if unknown. */
    String appPackage();

    /** Launch activity Appium used, or null if unknown. */
    String launchActivity();

    /** Short device description for the record, e.g. "sdk_gphone64_x86_64 Android 17 (emulator-5554)". */
    String device();

    @Override
    void close();
}
