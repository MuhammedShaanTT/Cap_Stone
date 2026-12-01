package com.capstone.platform.runner.execution;

/**
 * Thrown inside an executor when a step fails for a reason the executor has already classified.
 */
public class StepFailure extends RuntimeException {

    private final String errorType;

    public StepFailure(String errorType, String message) {
        super(message);
        this.errorType = errorType;
    }

    public String getErrorType() {
        return errorType;
    }

    public static StepFailure invalidStep(String message) {
        return new StepFailure(ErrorTypes.INVALID_STEP, message);
    }

    public static StepFailure assertion(String message) {
        return new StepFailure(ErrorTypes.ASSERTION_FAILED, message);
    }
}
