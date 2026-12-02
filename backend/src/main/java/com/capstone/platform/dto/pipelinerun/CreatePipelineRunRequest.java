package com.capstone.platform.dto.pipelinerun;

import java.util.List;

/**
 * Request payload for creating a pipeline run. Creating one queues a test run for each selected
 * test case; the runner executes them and the pipeline's status follows their results.
 *
 * @param appVersionId optional; defaults to the project's most recently uploaded app version
 * @param testCaseIds  optional; defaults to the project's APPROVED test cases, or every
 *                     non-archived test case when none are approved yet
 * @param category     optional filter for the default selection, e.g. SMOKE or REGRESSION
 */
public record CreatePipelineRunRequest(
        String commitSha,

        String branch,

        String triggerType,

        String appVersionId,

        List<String> testCaseIds,

        String category
) {
    /** Branch/commit-only request, as sent by older clients. */
    public CreatePipelineRunRequest(String commitSha, String branch, String triggerType) {
        this(commitSha, branch, triggerType, null, null, null);
    }
}
