package com.capstone.platform.runner.execution;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;

import java.util.Comparator;
import java.util.List;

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

    /**
     * The steps to run: the test case's own, or the run's {@code stepsOverride} when an AI fix is
     * being verified (the test case itself only changes when a person accepts the fix).
     */
    public List<TestCase.TestStep> steps() {
        List<TestCase.TestStep> steps = testRun != null && testRun.getStepsOverride() != null
                && !testRun.getStepsOverride().isEmpty() ? testRun.getStepsOverride() : testCase.getSteps();
        return steps.stream().sorted(Comparator.comparingInt(TestCase.TestStep::getOrder)).toList();
    }
}
