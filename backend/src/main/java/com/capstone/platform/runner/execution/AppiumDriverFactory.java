package com.capstone.platform.runner.execution;

import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.options.UiAutomator2Options;

import java.net.URI;
import java.time.Duration;

/**
 * Opens an Appium UiAutomator2 session. Separate from the executor so tests can supply a mock driver.
 */
public interface AppiumDriverFactory {

    AndroidDriver create(ExecutionRequest request);

    /** Default factory: a real session against {@code app.appium.server-url}. */
    static AppiumDriverFactory remote(AppiumProperties props) {
        return request -> {
            UiAutomator2Options options = new UiAutomator2Options()
                    .setDeviceName(props.getDeviceName())
                    .setNewCommandTimeout(Duration.ofSeconds(props.getNewCommandTimeoutSeconds()))
                    .setFullReset(props.isFullReset())
                    .setNoReset(false)
                    .setAutoGrantPermissions(true);
            if (props.getUdid() != null && !props.getUdid().isBlank()) {
                options.setUdid(props.getUdid());
            }
            if (props.getPlatformVersion() != null && !props.getPlatformVersion().isBlank()) {
                options.setPlatformVersion(props.getPlatformVersion());
            }
            if (request.apkPath() != null) {
                options.setApp(request.apkPath());
            }
            String pkg = request.appVersion().getPackageName();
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
