package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun.StepResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Validates a test case's steps and locators without a device. Used for CI and for demos where
 * no emulator is available. It never claims the app works: a valid test ends PASSED with the
 * environment reported as DRY_RUN, so dashboards can tell it apart from a device run.
 */
public class DryRunTestExecutor implements TestExecutor {

    public static final String ENVIRONMENT = "DRY_RUN (steps validated, not executed on a device)";

    @Override
    public String name() {
        return "dry-run";
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        List<TestCase.TestStep> steps = request.testCase().getSteps().stream()
                .sorted(Comparator.comparingInt(TestCase.TestStep::getOrder))
                .toList();
        if (steps.isEmpty()) {
            request.log().error("Test case has no steps");
            return new ExecutionResult("ERROR", ErrorTypes.INVALID_STEP, "Test case has no steps", List.of(), ENVIRONMENT, null);
        }
        List<StepResult> results = new ArrayList<>();
        for (TestCase.TestStep step : steps) {
            try {
                StepSpec spec = StepSpec.from(step);
                request.log().info("Step " + spec.order() + " OK: " + spec.action()
                        + (spec.locator() != null ? " " + spec.locator() : ""));
                results.add(AppiumTestExecutor.stepResult(spec, "PASSED", 0L, "validated only"));
            } catch (StepFailure f) {
                request.log().error(f.getMessage());
                results.add(StepResult.builder().order(step.getOrder()).action(step.getAction())
                        .target(step.getTarget()).status("FAILED").durationMs(0L).message(f.getMessage()).build());
                return new ExecutionResult("ERROR", f.getErrorType(), f.getMessage(), results, ENVIRONMENT, null);
            }
        }
        return ExecutionResult.passed(results, ENVIRONMENT);
    }
}
