package com.capstone.platform.runner.execution;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Appium connection and session settings ({@code app.appium.*}).
 */
@ConfigurationProperties(prefix = "app.appium")
public class AppiumProperties {

    private String serverUrl = "http://localhost:4723";

    /** Device name passed to UiAutomator2; any value works for a single attached device. */
    private String deviceName = "Android Emulator";

    /** Optional adb serial to pin a specific device or emulator. */
    private String udid;

    /** Optional Android platform version (e.g. "14"). */
    private String platformVersion;

    /** How long a single step waits for its element to appear, in seconds. */
    private long elementTimeoutSeconds = 10;

    /** Appium newCommandTimeout, in seconds. */
    private long newCommandTimeoutSeconds = 120;

    /** Reset app state between runs (UiAutomator2 noReset=false). */
    private boolean fullReset = false;

    public String getServerUrl() { return serverUrl; }
    public void setServerUrl(String serverUrl) { this.serverUrl = serverUrl; }
    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String deviceName) { this.deviceName = deviceName; }
    public String getUdid() { return udid; }
    public void setUdid(String udid) { this.udid = udid; }
    public String getPlatformVersion() { return platformVersion; }
    public void setPlatformVersion(String platformVersion) { this.platformVersion = platformVersion; }
    public long getElementTimeoutSeconds() { return elementTimeoutSeconds; }
    public void setElementTimeoutSeconds(long elementTimeoutSeconds) { this.elementTimeoutSeconds = elementTimeoutSeconds; }
    public long getNewCommandTimeoutSeconds() { return newCommandTimeoutSeconds; }
    public void setNewCommandTimeoutSeconds(long newCommandTimeoutSeconds) { this.newCommandTimeoutSeconds = newCommandTimeoutSeconds; }
    public boolean isFullReset() { return fullReset; }
    public void setFullReset(boolean fullReset) { this.fullReset = fullReset; }
}
