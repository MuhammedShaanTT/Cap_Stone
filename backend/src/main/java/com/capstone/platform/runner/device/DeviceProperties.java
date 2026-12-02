package com.capstone.platform.runner.device;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for the local Android device the Appium runner uses ({@code app.device.*}).
 *
 * <p>The default setup is the Android Studio emulator running on the same machine as the
 * backend: adb finds it, Appium drives it, and every uploaded APK is installed onto it fresh.
 */
@ConfigurationProperties(prefix = "app.device")
public class DeviceProperties {

    /**
     * Full path to adb (adb.exe on Windows). Blank means: look in ANDROID_HOME / ANDROID_SDK_ROOT,
     * then the Android Studio default SDK folder, then PATH.
     */
    private String adbPath;

    /**
     * Keep runs QUEUED while no emulator or Appium is available, instead of failing them.
     * They start on their own once the emulator and Appium are up.
     */
    private boolean waitForDevice = true;

    /** Uninstall the app before each run so every run starts from a clean install. */
    private boolean uninstallBeforeRun = true;

    /** Timeout for a single adb command, in seconds (an APK uninstall can take a while). */
    private long adbTimeoutSeconds = 60;

    /** How long a device/Appium status check is reused before checking again, in milliseconds. */
    private long statusCacheMs = 5000;

    public String getAdbPath() { return adbPath; }
    public void setAdbPath(String adbPath) { this.adbPath = adbPath; }
    public boolean isWaitForDevice() { return waitForDevice; }
    public void setWaitForDevice(boolean waitForDevice) { this.waitForDevice = waitForDevice; }
    public boolean isUninstallBeforeRun() { return uninstallBeforeRun; }
    public void setUninstallBeforeRun(boolean uninstallBeforeRun) { this.uninstallBeforeRun = uninstallBeforeRun; }
    public long getAdbTimeoutSeconds() { return adbTimeoutSeconds; }
    public void setAdbTimeoutSeconds(long adbTimeoutSeconds) { this.adbTimeoutSeconds = adbTimeoutSeconds; }
    public long getStatusCacheMs() { return statusCacheMs; }
    public void setStatusCacheMs(long statusCacheMs) { this.statusCacheMs = statusCacheMs; }
}
