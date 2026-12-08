package com.capstone.platform.model;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;

import java.time.Instant;
import java.util.List;

/**
 * Test run — single execution of a test case against an app version.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "test_runs")
@CompoundIndex(name = "version_status", def = "{'appVersionId': 1, 'status': 1}")
public class TestRun {

    @Id
    private String id;

    @Indexed
    private String testCaseId;

    @Indexed
    private String appVersionId;

    private String pipelineRunId;

    @Builder.Default
    private String status = "QUEUED"; // QUEUED, RUNNING, PASSED, FAILED, ERROR, CANCELLED

    private Instant queuedAt;
    private Instant startedAt;
    private Instant completedAt;
    private Long durationMs;

    private String errorMessage;
    private String errorType;         // LOCATOR_NOT_FOUND, ASSERTION_FAILED, TIMEOUT, CRASH

    @Builder.Default
    private List<String> artifactRefs = List.of(); // screenshots, logs

    private String executedBy;        // Worker/agent identifier
    private String environment;       // Device/emulator info

    @Builder.Default
    private List<StepResult> stepResults = List.of(); // per-step outcome, filled by the runner

    // --- Self-healing ---
    private Boolean healed;           // true when at least one step passed only after a locator repair

    @Builder.Default
    private List<String> healingProposalIds = List.of(); // repairs proposed from this run

    /** Set on a verification run: the proposals whose healed locators this run checks. */
    @Builder.Default
    private List<String> verifiesProposalIds = List.of();

    /** Set on a verification run: step targets replaced by healed locators. Healing is off for these runs. */
    @Builder.Default
    private List<LocatorOverride> locatorOverrides = List.of();

    /**
     * Set on a run that verifies an AI agent's fix: the whole step list with the fix applied, used
     * instead of the test case's steps. Healing is off for these runs.
     */
    private List<TestCase.TestStep> stepsOverride;

    /** Set on a run that verifies an AI agent's fix: the agent attempt it checks. */
    private String verifiesAgentAttemptId;

    /** True for runs that only check a repair; they never heal or start the AI agent themselves. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isVerificationRun() {
        return (verifiesProposalIds != null && !verifiesProposalIds.isEmpty()) || verifiesAgentAttemptId != null;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StepResult {
        private int order;
        private String action;
        private String target;
        private String status;        // PASSED, HEALED, FAILED, SKIPPED
        private Long durationMs;
        private String message;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LocatorOverride {
        private int order;            // step order
        private String target;        // replacement locator, e.g. id=com.app:id/btn_submit
    }
}
