package com.capstone.platform.controller;

import com.capstone.platform.dto.healing.HealingDecisionRequest;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.model.RepairVerification;
import com.capstone.platform.security.UserPrincipal;
import com.capstone.platform.service.HealingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Self-healing proposals produced by the test runner, with their evidence and audit trail.
 */
@RestController
@Tag(name = "Self-Healing", description = "Locator repair proposals, verification and approval")
@SecurityRequirement(name = "bearerAuth")
public class HealingController {

    private final HealingService healingService;

    public HealingController(HealingService healingService) {
        this.healingService = healingService;
    }

    @GetMapping("/api/v1/projects/{projectId}/healing-proposals")
    @Operation(summary = "List self-healing proposals for a project, newest first")
    public ResponseEntity<List<HealingProposal>> list(@PathVariable String projectId) {
        return ResponseEntity.ok(healingService.listForProject(projectId));
    }

    @GetMapping("/api/v1/healing-proposals/{proposalId}")
    @Operation(summary = "Get a healing proposal with ranked candidates and audit trail")
    public ResponseEntity<HealingProposal> get(@PathVariable String proposalId) {
        return ResponseEntity.ok(healingService.get(proposalId));
    }

    @GetMapping("/api/v1/healing-proposals/{proposalId}/verifications")
    @Operation(summary = "Verification runs recorded for a healing proposal")
    public ResponseEntity<List<RepairVerification>> verifications(@PathVariable String proposalId) {
        return ResponseEntity.ok(healingService.verificationsFor(proposalId));
    }

    @PostMapping("/api/v1/healing-proposals/{proposalId}/approve")
    @Operation(summary = "Apply a verified repair to the test case")
    public ResponseEntity<HealingProposal> approve(@PathVariable String proposalId,
                                                   @RequestBody(required = false) HealingDecisionRequest body,
                                                   @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(healingService.approve(proposalId, userId(principal),
                body != null ? body.reason() : null));
    }

    @PostMapping("/api/v1/healing-proposals/{proposalId}/reject")
    @Operation(summary = "Reject a repair; the test case stays unchanged")
    public ResponseEntity<HealingProposal> reject(@PathVariable String proposalId,
                                                  @RequestBody(required = false) HealingDecisionRequest body,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(healingService.reject(proposalId, userId(principal),
                body != null ? body.reason() : null));
    }

    private static String userId(UserPrincipal principal) {
        return principal != null ? principal.getId() : "anonymous";
    }
}
