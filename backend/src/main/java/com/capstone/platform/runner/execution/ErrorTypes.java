package com.capstone.platform.runner.execution;

/**
 * Values stored in {@code TestRun.errorType}. The first four come from the original data model;
 * INVALID_STEP and ENVIRONMENT separate broken test definitions and infrastructure problems
 * from genuine app failures so they are not counted against the app.
 */
public final class ErrorTypes {
    public static final String LOCATOR_NOT_FOUND = "LOCATOR_NOT_FOUND";
    public static final String ASSERTION_FAILED = "ASSERTION_FAILED";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String CRASH = "CRASH";
    public static final String INVALID_STEP = "INVALID_STEP";
    public static final String ENVIRONMENT = "ENVIRONMENT";

    private ErrorTypes() {}

    /** App-attributable failures end the run as FAILED; everything else as ERROR. */
    public static String runStatusFor(String errorType) {
        return switch (errorType) {
            case LOCATOR_NOT_FOUND, ASSERTION_FAILED, TIMEOUT, CRASH -> "FAILED";
            default -> "ERROR";
        };
    }
}
