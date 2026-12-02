package com.capstone.platform.runner.execution;

import com.capstone.platform.runner.device.DeviceManager;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.options.UiAutomator2Options;
import org.openqa.selenium.WebDriverException;

import java.net.URI;
import java.time.Duration;

/**
 * Opens an Appium UiAutomator2 session. Separate from the executor so tests can supply a mock driver.
 */
public interface AppiumDriverFactory {

    AndroidDriver create(ExecutionRequest request);

    /** A real session against {@code app.appium.server-url}, on the device in {@code app.appium.udid}. */
    static AppiumDriverFactory remote(AppiumProperties props) {
        return remote(props, null);
    }

    /**
     * Default factory: before each session the {@link DeviceManager} picks the running emulator,
     * checks Appium and uninstalls the previous build, then Appium installs the uploaded APK fresh.
     */
    static AppiumDriverFactory remote(AppiumProperties props, DeviceManager devices) {
        return request -> {
            String pkg = request.appVersion().getPackageName();
            String serial = devices != null ? devices.prepareForRun(pkg, request.log()) : null;
            UiAutomator2Options options = new UiAutomator2Options()
                    .setDeviceName(props.getDeviceName())
                    .setNewCommandTimeout(Duration.ofSeconds(props.getNewCommandTimeoutSeconds()))
                    .setFullReset(props.isFullReset())
                    .setNoReset(false)
                    .setAutoGrantPermissions(true);
            if (serial != null) {
                options.setUdid(serial);
            } else if (props.getUdid() != null && !props.getUdid().isBlank()) {
                options.setUdid(props.getUdid());
            }
            if (props.getPlatformVersion() != null && !props.getPlatformVersion().isBlank()) {
                options.setPlatformVersion(props.getPlatformVersion());
            }
            if (request.apkPath() != null) {
                // Always install the uploaded build, even if the same version is already on the device.
                options.setApp(request.apkPath()).setEnforceAppInstall(true);
            }
            if (pkg != null && !pkg.isBlank()) {
                options.setAppPackage(pkg);
            }
            // Many apps hand off from a splash activity within milliseconds; waiting for the launcher
            // activity itself then fails with "never started". Any activity of the app will do.
            options.setAppWaitActivity("*");
            java.net.URL url;
            try {
                url = URI.create(props.getServerUrl()).toURL();
            } catch (java.net.MalformedURLException | IllegalArgumentException e) {
                throw new StepFailure(ErrorTypes.ENVIRONMENT, "Invalid app.appium.server-url: " + props.getServerUrl());
            }
            for (int attempt = 1; ; attempt++) {
                try {
                    return new AndroidDriver(url, options);
                } catch (WebDriverException e) {
                    if (attempt >= 2 || !helperCrashed(e)) {
                        throw e;
                    }
                    if (request.log() != null) {
                        request.log().info("Appium's helper app on the device stopped while starting ("
                                + firstLine(e.getMessage()) + "); trying once more in 5 s."
                                + " If this keeps happening, give the emulator more RAM.");
                    }
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        };
    }

    /**
     * True when session creation failed because the UiAutomator2 helper on the device died, which
     * on a busy emulator is usually Android's low-memory killer. One retry normally succeeds.
     */
    static boolean helperCrashed(Throwable e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
        return m.contains("instrumentation process cannot be initialized")
                || m.contains("uiautomator2 server is not running")
                || m.contains("socket hang up")
                || m.contains("econnreset")
                || (m.contains("uiautomator2") && m.contains("crash"));
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        int nl = s.indexOf('\n');
        return nl > 0 ? s.substring(0, nl) : s;
    }
}
