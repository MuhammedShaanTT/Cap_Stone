package com.capstone.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One run of the AI healing agent on a {@link HealingProposal}: every model call and tool result
 * (so a person can see how it reached its answer), the fix it proposes, the clean re-run that
 * checks the fix, and the person's decision (Accept, Reject or Redo with feedback).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "healing_agent_attempts")
public class HealingAgentAttempt {

    @Id
    private String id;

    @Indexed
    private String proposalId;

    @Indexed
    private String projectId;

    private int number;               // 1 for the first attempt, 2 after the first Redo, ...

    private String requestedProvider; // gemini, gemma, or null for the default order
    private String provider;          // provider that produced the final answer
    private String model;

    /** RUNNING, VERIFYING (re-run queued), READY (waiting for a person), FAILED (no usable answer). */
    private String status;

    // --- the fix ---
    private String fixKind;           // LOCATOR, VALUE, WAIT, APP_BUG
    private Integer fixStep;          // step the fix is about
    private String newTarget;         // LOCATOR
    private String newValue;          // VALUE
    private Long waitMs;              // WAIT
    private String explanation;
    private Double confidence;
    private String patchDiff;
    private List<TestCase.TestStep> patchedSteps; // whole step list with the fix applied
    private String baseStepsFingerprint;          // the steps the fix was made against

    // --- verification ---
    private String verificationRunId;
    private String verification;      // PASSED, FAILED, SKIPPED (no re-run possible or needed)
    private String verificationMessage;

    // --- how the agent got there ---
    @Builder.Default
    private List<AgentStep> steps = new ArrayList<>();
    @Builder.Default
    private List<String> learnedFrom = new ArrayList<>(); // past decisions shown to the model
    private String feedback;          // the person's note from the Redo that started this attempt
    private String error;

    // --- the person's decision ---
    private String decision;          // ACCEPTED, REJECTED, REDO
    private String decisionNote;
    private String decidedBy;
    private Instant decidedAt;

    private Instant startedAt;
    private Instant finishedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AgentStep {
        private int turn;
        private String provider;
        private String thought;
        private String tool;
        private String args;
        private String observation;
        private long durationMs;
    }
}
