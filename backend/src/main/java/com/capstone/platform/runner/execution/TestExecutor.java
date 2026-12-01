package com.capstone.platform.runner.execution;

/**
 * Runs a structured {@link com.capstone.platform.model.TestCase} against an app.
 * Implementations must not throw: every failure is reported through {@link ExecutionResult}.
 */
public interface TestExecutor {

    /** Short name shown in run metadata, e.g. "appium-uiautomator2". */
    String name();

    ExecutionResult execute(ExecutionRequest request);
}
