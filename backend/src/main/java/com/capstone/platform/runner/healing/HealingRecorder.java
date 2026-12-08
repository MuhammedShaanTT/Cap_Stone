package com.capstone.platform.runner.healing;

import com.capstone.platform.model.FailureAnalysis;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.HealingProposal.AuditEntry;
import com.capstone.platform.model.HealingProposal.RepairCandidate;
import com.capstone.platform.model.RepairVerification;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.repository.FailureAnalysisRepository;
import com.capstone.platform.repository.HealingProposalRepository;
import com.capstone.platform.repository.RepairVerificationRepository;
import com.capstone.platform.repository.TestRunRepository;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.execution.ExecutionResult;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.RunLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the executor's {@link HealingEvent}s into the audit record: evidence artifacts (page
 * source and screenshot at the moment of failure), a {@link FailureAnalysis} per broken locator,
 * and a {@link HealingProposal} with every ranked candidate and its trial outcome. When a repair
 * passed and the run passed, it queues a clean verification run with the healed locators and
 * healing turned off, and records the verdict when that run finishes.
 */
@Component
public class HealingRecorder {

    public static final String RANKER_ID = "maqp-locator-ranker";
    public static final String RANKER_VERSION = "locator-ranker-v1";

    private static final Logger log = LoggerFactory.getLogger(HealingRecorder.class);

    private final HealingProposalRepository proposals;
    private final FailureAnalysisRepository analyses;
    private final RepairVerificationRepository verifications;
    private final TestRunRepository testRuns;
    private final RunArtifactStore artifactStore;
    private final HealingProperties props;

    public HealingRecorder(HealingProposalRepository proposals, FailureAnalysisRepository analyses,
                           RepairVerificationRepository verifications, TestRunRepository testRuns,
                           RunArtifactStore artifactStore, HealingProperties props) {
        this.proposals = proposals;
        this.analyses = analyses;
        this.verifications = verifications;
        this.testRuns = testRuns;
        this.artifactStore = artifactStore;
        this.props = props;
    }

    /** What {@link #record} created, needed after the run's result is written. */
    public record Recorded(List<HealingProposal> proposals, boolean healed) {
        public static final Recorded NONE = new Recorded(List.of(), false);

        public List<String> proposalIds() {
            return proposals.stream().map(HealingProposal::getId).toList();
        }
    }

    /** Saves evidence, analyses and proposals for every repair attempted during the run. */
    public Recorded record(TestRun run, String projectId, ExecutionResult result, String workerId, RunLog runLog) {
        if (result.healingEvents().isEmpty()) {
            return Recorded.NONE;
        }
        Map<Locator, HealingProposal> byLocator = new LinkedHashMap<>();
        List<HealingProposal> created = new ArrayList<>();
        boolean anyHealed = false;
        for (HealingEvent event : result.healingEvents()) {
            if (event.reused()) {
                HealingProposal p = byLocator.get(event.originalLocator());
                if (p != null) {
                    List<Integer> more = new ArrayList<>(p.getAdditionalStepOrders());
                    more.add(event.stepOrder());
                    p.setAdditionalStepOrders(more);
                }
                continue;
            }
            try {
                HealingProposal p = recordOne(run, projectId, result, event, workerId);
                byLocator.put(event.originalLocator(), p);
                created.add(p);
                anyHealed |= event.healed();
            } catch (RuntimeException e) {
                log.warn("Could not record healing attempt for run {} step {}: {}", run.getId(), event.stepOrder(), e.getMessage());
                runLog.error("Could not save the healing record for step " + event.stepOrder() + ": " + e.getMessage());
            }
        }
        List<HealingProposal> saved = created.isEmpty() ? List.of() : proposals.saveAll(created);
        return new Recorded(saved, anyHealed);
    }

    private HealingProposal recordOne(TestRun run, String projectId, ExecutionResult result,
                                      HealingEvent event, String workerId) {
        List<String> evidence = new ArrayList<>();
        String base = "healing-step-" + event.stepOrder();
        String screenRef = null;
        String screenshotRef = null;
        if (event.pageSource() != null) {
            screenRef = store(evidence, projectId, run.getId(), "UI_HIERARCHY", base + ".xml",
                    event.pageSource().getBytes(StandardCharsets.UTF_8), "application/xml");
        }
        if (event.screenshot() != null) {
            screenshotRef = store(evidence, projectId, run.getId(), "SCREENSHOT", base + ".png", event.screenshot(), "image/png");
        }

        List<FailureAnalysis.Hypothesis> hypotheses = event.candidates().stream().limit(3)
                .map(c -> FailureAnalysis.Hypothesis.builder()
                        .description("The element for step " + event.stepOrder() + " is now " + c.element()
                                + ", reachable as " + c.locator())
                        .confidence(c.confidence())
                        .evidence(c.rationale())
                        .suggestedAction("Replace " + event.originalLocator() + " with " + c.locator())
                        .build())
                .toList();
        if (hypotheses.isEmpty()) {
            hypotheses = List.of(FailureAnalysis.Hypothesis.builder()
                    .description("No element on the screen resembles " + event.originalLocator()
                            + ". The element may be gone, on another screen, or the app may be in an unexpected state.")
                    .confidence(0)
                    .evidence(event.note())
                    .suggestedAction("Check the failure screenshot and UI hierarchy, then fix the step by hand")
                    .build());
        }
        Instant now = Instant.now();
        FailureAnalysis analysis = analyses.save(FailureAnalysis.builder()
                .testRunId(run.getId())
                .category("LOCATOR_CHANGE")
                .evidenceRefs(evidence)
                .hypotheses(hypotheses)
                .modelId(RANKER_ID)
                .promptVersion(RANKER_VERSION)
                .createdAt(now)
                .build());

        List<RepairCandidate> candidates = event.candidates().stream()
                .map(c -> RepairCandidate.builder()
                        .newLocator(c.locator().toString())
                        .strategy(c.locator().strategy())
                        .confidence(c.confidence())
                        .rationale(c.rationale())
                        .element(c.element())
                        .trialOutcome(c.outcome())
                        .trialMessage(c.message())
                        .build())
                .toList();
        HealingEvent.CandidateTrial chosen = event.chosen();
        double confidence = chosen != null ? chosen.confidence()
                : event.candidates().stream().mapToDouble(HealingEvent.CandidateTrial::confidence).max().orElse(0);

        String status;
        String note = event.note();
        if (!event.healed()) {
            status = "NO_REPAIR";
        } else if (!"PASSED".equals(result.status())) {
            status = "UNVERIFIED";
            note = "The step passed with the healed locator, but the run then failed: " + result.errorMessage();
        } else if (!props.isVerifyRepairs()) {
            status = "UNVERIFIED";
            note = "Verification runs are turned off (app.healing.verify-repairs=false)";
        } else {
            status = "VERIFYING";
        }

        List<AuditEntry> audit = new ArrayList<>();
        audit.add(AuditEntry.builder().at(now).actor(workerId).event("PROPOSED")
                .detail(event.healed()
                        ? String.format(Locale.ROOT, "%s failed; %d candidate(s) ranked; %s passed in-session (confidence %.2f)",
                        event.originalLocator(), candidates.size(), event.healedLocator(), confidence)
                        : event.originalLocator() + " failed; " + candidates.size() + " candidate(s) ranked; none passed")
                .build());

        return HealingProposal.builder()
                .analysisId(analysis.getId())
                .projectId(projectId)
                .appVersionId(run.getAppVersionId())
                .testRunId(run.getId())
                .testCaseId(run.getTestCaseId())
                .kind("LOCATOR")
                .screenRef(screenRef)
                .screenshotRef(screenshotRef)
                .stepOrder(event.stepOrder())
                .action(event.action())
                .oldLocator(event.originalLocator().toString())
                .healedLocator(event.healed() ? event.healedLocator().toString() : null)
                .candidates(candidates)
                .confidence(confidence)
                .patchDiff(event.healed() ? patchDiff(event) : null)
                .status(status)
                .note(note)
                .createdAt(now)
                .updatedAt(now)
                .auditTrail(audit)
                .build();
    }

    static String patchDiff(HealingEvent event) {
        return "  step " + event.stepOrder() + " " + event.action() + "\n"
                + "- target: " + event.originalLocator() + "\n"
                + "+ target: " + event.healedLocator();
    }

    /**
     * Call after the run's result has been written. Links the proposals to the run and, when they
     * are VERIFYING, queues one verification run covering every healed step.
     */
    public void afterRunCompleted(TestRun run, Recorded recorded) {
        List<HealingProposal> toVerify = recorded.proposals().stream()
                .filter(p -> "VERIFYING".equals(p.getStatus()))
                .toList();
        if (toVerify.isEmpty()) {
            return;
        }
        List<TestRun.LocatorOverride> overrides = new ArrayList<>();
        for (HealingProposal p : toVerify) {
            overrides.add(new TestRun.LocatorOverride(p.getStepOrder(), p.getHealedLocator()));
            for (Integer more : p.getAdditionalStepOrders()) {
                overrides.add(new TestRun.LocatorOverride(more, p.getHealedLocator()));
            }
        }
        TestRun verification = testRuns.save(TestRun.builder()
                .testCaseId(run.getTestCaseId())
                .appVersionId(run.getAppVersionId())
                .status("QUEUED")
                .queuedAt(Instant.now())
                .verifiesProposalIds(toVerify.stream().map(HealingProposal::getId).toList())
                .locatorOverrides(overrides)
                .build());
        Instant now = Instant.now();
        for (HealingProposal p : toVerify) {
            p.setVerificationRunId(verification.getId());
            p.setUpdatedAt(now);
            p.getAuditTrail().add(AuditEntry.builder().at(now).actor("system").event("VERIFICATION_QUEUED")
                    .detail("Clean re-run " + verification.getId() + " with the healed locator and healing off")
                    .build());
        }
        proposals.saveAll(toVerify);
        log.info("Queued verification run {} for {} healed locator(s) from run {}",
                verification.getId(), toVerify.size(), run.getId());
    }

    /** Records the verdict of a verification run on every proposal it covered. */
    public void onVerificationRunFinished(TestRun run) {
        if (run.getVerifiesProposalIds() == null || run.getVerifiesProposalIds().isEmpty()) {
            return;
        }
        boolean passed = "PASSED".equals(run.getStatus());
        Instant now = Instant.now();
        for (HealingProposal p : proposals.findAllById(run.getVerifiesProposalIds())) {
            verifications.save(RepairVerification.builder()
                    .proposalId(p.getId())
                    .verificationRunIds(List.of(run.getId()))
                    .result(run.getStatus())
                    .notes(passed ? "Test passed end to end with the healed locator and self-healing off"
                            : "Verification run " + run.getStatus() + ": " + run.getErrorMessage())
                    .verifiedAt(now)
                    .build());
            if (!"VERIFYING".equals(p.getStatus())) {
                continue; // already approved/rejected by a person; keep their decision
            }
            p.setStatus(passed ? "VERIFIED" : "VERIFICATION_FAILED");
            p.setUpdatedAt(now);
            p.getAuditTrail().add(AuditEntry.builder().at(now).actor("system")
                    .event(passed ? "VERIFIED" : "VERIFICATION_FAILED")
                    .detail("Verification run " + run.getId() + " " + run.getStatus()
                            + (passed ? "" : ": " + run.getErrorMessage()))
                    .build());
            proposals.save(p);
        }
    }

    private String store(List<String> refs, String projectId, String runId, String type, String filename,
                         byte[] content, String mime) {
        try {
            String id = artifactStore.save(projectId, runId, type, filename, content, mime);
            refs.add(id);
            return id;
        } catch (Exception e) {
            log.warn("Could not store {} for test run {}: {}", type, runId, e.getMessage());
            return null;
        }
    }
}
