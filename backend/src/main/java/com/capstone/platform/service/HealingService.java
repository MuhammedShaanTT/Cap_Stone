package com.capstone.platform.service;

import com.capstone.platform.exception.ApiException;
import com.capstone.platform.exception.ResourceNotFoundException;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.HealingProposal.AuditEntry;
import com.capstone.platform.model.RepairVerification;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.repository.HealingProposalRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.RepairVerificationRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.runner.execution.Locator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Review of self-healing proposals. The runner proposes and verifies repairs; only a person can
 * write a repair into the test case (approve) or discard it (reject). Both are audited.
 */
@Service
public class HealingService {

    /** Proposals a person may apply: verified by a clean re-run, or healed but not re-run. */
    static final Set<String> APPROVABLE = Set.of("VERIFIED", "UNVERIFIED");
    static final Set<String> FINAL = Set.of("APPLIED", "REJECTED", "APP_BUG");

    private final HealingProposalRepository proposals;
    private final RepairVerificationRepository verifications;
    private final TestCaseRepository testCases;
    private final ProjectRepository projects;
    private final HealingMemoryService memory;

    public HealingService(HealingProposalRepository proposals, RepairVerificationRepository verifications,
                          TestCaseRepository testCases, ProjectRepository projects, HealingMemoryService memory) {
        this.proposals = proposals;
        this.verifications = verifications;
        this.testCases = testCases;
        this.projects = projects;
        this.memory = memory;
    }

    public static boolean isFinal(String status) {
        return FINAL.contains(status);
    }

    public List<HealingProposal> listForProject(String projectId) {
        if (!projects.existsById(projectId)) {
            throw new ResourceNotFoundException("Project", projectId);
        }
        return proposals.findByProjectIdOrderByCreatedAtDesc(projectId);
    }

    public HealingProposal get(String proposalId) {
        return proposals.findById(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("HealingProposal", proposalId));
    }

    public List<RepairVerification> verificationsFor(String proposalId) {
        get(proposalId);
        return verifications.findByProposalId(proposalId);
    }

    /** Writes the healed locator into every step of the test case that used the broken one. */
    public HealingProposal approve(String proposalId, String userId, String note) {
        HealingProposal p = get(proposalId);
        if (!APPROVABLE.contains(p.getStatus())) {
            throw new ApiException("Only VERIFIED or UNVERIFIED proposals can be applied; this one is "
                    + p.getStatus(), HttpStatus.CONFLICT);
        }
        TestCase tc = testCases.findById(p.getTestCaseId())
                .orElseThrow(() -> new ResourceNotFoundException("TestCase", p.getTestCaseId()));
        List<Integer> orders = new ArrayList<>();
        orders.add(p.getStepOrder());
        orders.addAll(p.getAdditionalStepOrders());

        List<TestCase.TestStep> steps = new ArrayList<>(tc.getSteps());
        for (int order : orders) {
            TestCase.TestStep step = steps.stream().filter(s -> s.getOrder() == order).findFirst()
                    .orElseThrow(() -> new ApiException("Step " + order + " no longer exists in test case "
                            + tc.getName(), HttpStatus.CONFLICT));
            String current = step.getTarget() == null ? null : Locator.parse(step.getTarget()).toString();
            if (!p.getOldLocator().equals(current)) {
                throw new ApiException("Step " + order + " has changed since this proposal was made (now "
                        + step.getTarget() + "); re-run the test instead", HttpStatus.CONFLICT);
            }
        }
        for (int order : orders) {
            steps.stream().filter(s -> s.getOrder() == order).forEach(s -> s.setTarget(p.getHealedLocator()));
        }
        tc.setSteps(steps);
        testCases.save(tc);

        Instant now = Instant.now();
        p.setStatus("APPLIED");
        p.setApprovedBy(userId);
        p.setApprovedAt(now);
        p.setUpdatedAt(now);
        p.getAuditTrail().add(AuditEntry.builder().at(now).actor(userId).event("APPLIED")
                .detail("Test case '" + tc.getName() + "' step(s) " + orders + ": " + p.getOldLocator()
                        + " -> " + p.getHealedLocator() + (blank(note) ? "" : ". Note: " + note))
                .build());
        HealingProposal saved = proposals.save(p);
        memory.record(saved, "LOCATOR", p.getHealedLocator(), "RANKER", null, "ACCEPTED", note, userId);
        return saved;
    }

    /**
     * Writes an AI agent's patched step list into the test case, if the test case still has the
     * steps the fix was made against.
     */
    public HealingProposal applyAgentFix(HealingProposal p, List<TestCase.TestStep> patched, String baseFingerprint,
                                         String fixSummary, String diff, String userId, String note) {
        if (FINAL.contains(p.getStatus())) {
            throw new ApiException("This proposal is already " + p.getStatus(), HttpStatus.CONFLICT);
        }
        TestCase tc = testCases.findById(p.getTestCaseId())
                .orElseThrow(() -> new ResourceNotFoundException("TestCase", p.getTestCaseId()));
        if (baseFingerprint != null && !baseFingerprint.equals(
                com.capstone.platform.runner.healing.agent.FixApplier.fingerprint(tc.getSteps()))) {
            throw new ApiException("Test case '" + tc.getName() + "' has changed since the agent made this fix; press Redo",
                    HttpStatus.CONFLICT);
        }
        tc.setSteps(patched);
        testCases.save(tc);
        Instant now = Instant.now();
        p.setStatus("APPLIED");
        if (fixSummary != null && fixSummary.matches("^(id|accessibilityId|text)=.+")) {
            p.setHealedLocator(fixSummary); // a locator fix: record the locator now in use
        }
        p.setPatchDiff(diff);
        p.setApprovedBy(userId);
        p.setApprovedAt(now);
        p.setUpdatedAt(now);
        p.getAuditTrail().add(AuditEntry.builder().at(now).actor(userId).event("APPLIED")
                .detail("AI agent fix applied to test case '" + tc.getName() + "': " + fixSummary
                        + (blank(note) ? "" : ". Note: " + note))
                .build());
        return proposals.save(p);
    }

    /** Closes a proposal with a final status chosen by a person (REJECTED or APP_BUG), without learning. */
    public HealingProposal close(HealingProposal p, String status, String userId, String detail) {
        if (FINAL.contains(p.getStatus())) {
            throw new ApiException("This proposal is already " + p.getStatus(), HttpStatus.CONFLICT);
        }
        Instant now = Instant.now();
        p.setStatus(status);
        if ("REJECTED".equals(status)) {
            p.setRejectionReason(blank(detail) ? null : detail);
        }
        p.setUpdatedAt(now);
        p.getAuditTrail().add(AuditEntry.builder().at(now).actor(userId).event(status)
                .detail(blank(detail) ? ("REJECTED".equals(status) ? "Rejected; test case left unchanged" : status) : detail)
                .build());
        return proposals.save(p);
    }

    public HealingProposal save(HealingProposal p) {
        return proposals.save(p);
    }

    public HealingProposal reject(String proposalId, String userId, String reason) {
        HealingProposal saved = close(get(proposalId), "REJECTED", userId, reason);
        if (saved.getHealedLocator() != null) {
            memory.record(saved, "LOCATOR", saved.getHealedLocator(), "RANKER", null, "REJECTED", reason, userId);
        }
        return saved;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
