package com.capstone.platform.runner.execution;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;

/**
 * Everything an executor needs for one run.
 *
 * @param apkPath absolute path of the uploaded APK, or null when the app is expected to be
 *                installed on the device already (then {@code appVersion.packageName} is launched)
 */
public record ExecutionRequest(
        TestRun testRun,
        TestCase testCase,
        AppVersion appVersion,
        String apkPath,
        RunLog log
) {}
