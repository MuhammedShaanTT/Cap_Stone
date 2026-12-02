package com.capstone.platform.runner.execution;

import com.capstone.platform.runner.device.DeviceManager;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.options.UiAutomator2Options;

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
            try {
                return new AndroidDriver(URI.create(props.getServerUrl()).toURL(), options);
            } catch (java.net.MalformedURLException e) {
                throw new StepFailure(ErrorTypes.ENVIRONMENT, "Invalid app.appium.server-url: " + props.getServerUrl());
            }
        };
    }
}
