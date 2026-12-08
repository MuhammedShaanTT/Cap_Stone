package com.capstone.platform.model;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.index.Indexed;

import java.time.Instant;
import java.util.List;

/**
 * Healing proposal — candidate repair for a step whose locator stopped matching.
 *
 * <p>Created by the test runner when it ranks replacement elements for a broken locator. The
 * runner tries candidates in the same session; if one passes, a clean verification run (healing
 * off, healed locator in place) is queued. The test case itself only changes when a person
 * approves a verified proposal. Every state change is appended to {@link #auditTrail}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "healing_proposals")
public class HealingProposal {

    @Id
    private String id;

    @Indexed
    private String analysisId;

    @Indexed
    private String projectId;

    private String appVersionId;

    @Indexed
    private String testRunId;         // run in which the locator broke

    @Indexed
    private String testCaseId;

    /**
     * LOCATOR: a step's locator matched nothing (the ranker's repair, if any, is in healedLocator).
     * FAILURE: the run failed another way (wrong text, timeout, crash); only the AI agent suggests a fix.
     */
    @Builder.Default
    private String kind = "LOCATOR";

    private String errorType;         // FAILURE: ASSERTION_FAILED, TIMEOUT, CRASH, LOCATOR_NOT_FOUND
    private String errorMessage;      // FAILURE: what the runner reported

    private String screenRef;         // artifact id of the UI hierarchy (XML) at the moment of failure
    private String screenshotRef;     // artifact id of the screenshot at the moment of failure

    private int stepOrder;
    private String action;

    /** Other steps of the same test that used the same broken locator and reused this repair. */
    @Builder.Default
    private List<Integer> additionalStepOrders = List.of();

    private String oldLocator;

    private String healedLocator;     // candidate that passed in-session, null if none did

    private String verificationRunId; // clean re-run queued to verify healedLocator

    private String patchDiff;         // human-readable change to the test case

    @Builder.Default
    private List<RepairCandidate> candidates = List.of();

    private double confidence;        // confidence of the healed candidate, else the best candidate

    private String patchRef;          // Diff / patch artifact reference

    /**
     * VERIFYING (verification run queued), VERIFIED, VERIFICATION_FAILED, UNVERIFIED (healed but
     * not re-run), NO_REPAIR (no candidate passed), NEEDS_REVIEW (FAILURE kind, waiting for the AI
     * agent and a person), APPLIED (approved, test case updated), APP_BUG (a person confirmed the
     * agent's finding that the app, not the test, is wrong), REJECTED.
     */
    @Builder.Default
    private String status = "VERIFYING";

    private String note;

    private String approvedBy;        // User ID of reviewer
    private Instant approvedAt;
    private String rejectionReason;

    @CreatedDate
    private Instant createdAt;

    private Instant updatedAt;

    @Builder.Default
    private List<AuditEntry> auditTrail = new java.util.ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RepairCandidate {
        private String newLocator;
        private String strategy;      // id, accessibilityId, text, xpath
        private double confidence;
        private String rationale;
        private String element;       // the on-screen element this locator points at
        private String trialOutcome;  // PASSED, FAILED, NOT_TRIED
        private String trialMessage;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AuditEntry {
        private Instant at;
        private String actor;         // worker id, user id, or "system"
        private String event;         // PROPOSED, VERIFICATION_QUEUED, VERIFIED, VERIFICATION_FAILED, APPLIED, REJECTED
        private String detail;
    }
}
