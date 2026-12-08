package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestRun.StepResult;
import com.capstone.platform.runner.healing.HealingEvent;

import java.util.List;

/**
 * Outcome of one test execution.
 *
 * @param status       PASSED, FAILED or ERROR
 * @param errorType    LOCATOR_NOT_FOUND, ASSERTION_FAILED, TIMEOUT, CRASH, INVALID_STEP, ENVIRONMENT; null when passed
 * @param environment  device description reported by the executor (may be null)
 * @param screenshot   PNG bytes captured at the point of failure (may be null)
 * @param healingEvents locator repairs attempted during the run (empty when none)
 * @param failurePageSource UiAutomator2 XML of the screen when the run failed (may be null); the
 *                          AI healing agent reads it to suggest a fix
 */
public record ExecutionResult(
        String status,
        String errorType,
        String errorMessage,
        List<StepResult> stepResults,
        String environment,
        byte[] screenshot,
        List<HealingEvent> healingEvents,
        String failurePageSource
) {
    public ExecutionResult {
        healingEvents = healingEvents == null ? List.of() : List.copyOf(healingEvents);
    }

    public ExecutionResult(String status, String errorType, String errorMessage, List<StepResult> stepResults,
                           String environment, byte[] screenshot, List<HealingEvent> healingEvents) {
        this(status, errorType, errorMessage, stepResults, environment, screenshot, healingEvents, null);
    }

    public ExecutionResult(String status, String errorType, String errorMessage, List<StepResult> stepResults,
                           String environment, byte[] screenshot) {
        this(status, errorType, errorMessage, stepResults, environment, screenshot, List.of());
    }

    public static ExecutionResult passed(List<StepResult> steps, String environment) {
        return new ExecutionResult("PASSED", null, null, steps, environment, null);
    }

    public static ExecutionResult passed(List<StepResult> steps, String environment, List<HealingEvent> healing) {
        return new ExecutionResult("PASSED", null, null, steps, environment, null, healing);
    }

    public boolean isPassed() {
        return "PASSED".equals(status);
    }
}
