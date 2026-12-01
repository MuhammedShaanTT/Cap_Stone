package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestRun.StepResult;

import java.util.List;

/**
 * Outcome of one test execution.
 *
 * @param status       PASSED, FAILED or ERROR
 * @param errorType    LOCATOR_NOT_FOUND, ASSERTION_FAILED, TIMEOUT, CRASH, INVALID_STEP, ENVIRONMENT; null when passed
 * @param environment  device description reported by the executor (may be null)
 * @param screenshot   PNG bytes captured at the point of failure (may be null)
 */
public record ExecutionResult(
        String status,
        String errorType,
        String errorMessage,
        List<StepResult> stepResults,
        String environment,
        byte[] screenshot
) {
    public static ExecutionResult passed(List<StepResult> steps, String environment) {
        return new ExecutionResult("PASSED", null, null, steps, environment, null);
    }

    public boolean isPassed() {
        return "PASSED".equals(status);
    }
}
