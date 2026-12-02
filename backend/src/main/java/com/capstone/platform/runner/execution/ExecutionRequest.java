package com.capstone.platform.runner.execution;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;

/**
 * Everything an executor needs for one run.
 *
 * @param apkPath absolute path of the uploaded APK, or null when the app is expected to be
 *                installed on the device already (then {@code appVersion.packageName} is launched)
 * @param allowHealing false for repair-verification runs, which must pass with the healed
 *                     locators as given and never heal again
 */
public record ExecutionRequest(
        TestRun testRun,
        TestCase testCase,
        AppVersion appVersion,
        String apkPath,
        RunLog log,
        boolean allowHealing
) {
    public ExecutionRequest(TestRun testRun, TestCase testCase, AppVersion appVersion, String apkPath, RunLog log) {
        this(testRun, testCase, appVersion, apkPath, log, true);
    }
}
