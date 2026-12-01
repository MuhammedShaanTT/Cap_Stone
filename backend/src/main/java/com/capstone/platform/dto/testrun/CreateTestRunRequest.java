package com.capstone.platform.dto.testrun;

import jakarta.validation.constraints.NotBlank;

/**
 * Request payload for creating a test run.
 */
public record CreateTestRunRequest(
        @NotBlank(message = "App version ID is required")
        String appVersionId,

        String pipelineRunId,

        /** Ignored: the runner records which worker executed the run. Kept for API compatibility. */
        String executedBy,

        /** Optional label for the requested environment; replaced by the real device description once the run executes. */
        String environment
) {}
