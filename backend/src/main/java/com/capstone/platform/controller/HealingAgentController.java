package com.capstone.platform.controller;

import com.capstone.platform.ai.LlmProvider;
import com.capstone.platform.ai.LlmRouter;
import com.capstone.platform.dto.healing.AgentDecisionRequest;
import com.capstone.platform.dto.healing.AgentRunRequest;
import com.capstone.platform.model.HealingAgentAttempt;
import com.capstone.platform.model.HealingMemory;
import com.capstone.platform.model.HealingProposal;
import com.capstone.platform.security.UserPrincipal;
import com.capstone.platform.service.HealingAgentService;
import com.capstone.platform.service.HealingMemoryService;
import com.capstone.platform.service.HealingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The AI healing agent: which models are available, what the agent did on each proposal, and the
 * person's Accept / Reject / Redo.
 */
@RestController
@Tag(name = "AI Healing Agent", description = "Gemini + local Gemma agent that suggests and verifies test fixes")
@SecurityRequirement(name = "bearerAuth")
public class HealingAgentController {

    private final HealingAgentService agent;
    private final HealingService healing;
    private final HealingMemoryService memory;
    private final LlmRouter router;

    public HealingAgentController(HealingAgentService agent, HealingService healing, HealingMemoryService memory,
                                  LlmRouter router) {
        this.agent = agent;
        this.healing = healing;
        this.memory = memory;
        this.router = router;
    }

    @GetMapping("/api/v1/ai/providers")
    @Operation(summary = "AI models the platform can use (Gemini, local Gemma) and whether they answer")
    public ResponseEntity<Map<String, Object>> providers() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order", router.defaultOrder());
        body.put("providers", router.statuses());
        body.put("agentEnabled", agent.properties().isEnabled());
        body.put("autoRun", agent.properties().isAutoRun());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/projects/{projectId}/healing-agent/attempts")
    @Operation(summary = "Every AI agent attempt on the project's healing proposals")
    public ResponseEntity<List<HealingAgentAttempt>> attempts(@PathVariable String projectId) {
        List<String> ids = healing.listForProject(projectId).stream().map(HealingProposal::getId).toList();
        return ResponseEntity.ok(agent.attemptsForProject(ids));
    }

    @GetMapping("/api/v1/healing-proposals/{proposalId}/agent")
    @Operation(summary = "The AI agent's attempts on one proposal, oldest first")
    public ResponseEntity<List<HealingAgentAttempt>> attemptsFor(@PathVariable String proposalId) {
        return ResponseEntity.ok(agent.attemptsFor(proposalId));
    }

    @PostMapping("/api/v1/healing-proposals/{proposalId}/agent/run")
    @Operation(summary = "Ask the AI agent to suggest a fix (runs in the background)")
    public ResponseEntity<HealingAgentAttempt> run(@PathVariable String proposalId,
                                                   @RequestBody(required = false) AgentRunRequest body,
                                                   @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.accepted().body(agent.start(proposalId, body != null ? body.provider() : null,
                body != null ? body.note() : null, userId(principal)));
    }

    @PostMapping("/api/v1/healing-proposals/{proposalId}/agent/decision")
    @Operation(summary = "Accept, reject or redo the AI agent's latest fix")
    public ResponseEntity<HealingProposal> decide(@PathVariable String proposalId,
                                                  @RequestBody AgentDecisionRequest body,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(agent.decide(proposalId, body.decision(), body.note(), body.provider(), userId(principal)));
    }

    @GetMapping("/api/v1/projects/{projectId}/healing-memory")
    @Operation(summary = "What the agent has learned: reviewed fixes, newest first")
    public ResponseEntity<List<HealingMemory>> learned(@PathVariable String projectId) {
        return ResponseEntity.ok(agent.learned(projectId));
    }

    @GetMapping(value = "/api/v1/projects/{projectId}/healing-memory/export", produces = "application/x-ndjson")
    @Operation(summary = "Reviewed fixes as a JSONL fine-tuning dataset")
    public ResponseEntity<String> export(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"maqp-healing-dataset.jsonl\"")
                .contentType(MediaType.parseMediaType("application/x-ndjson"))
                .body(memory.exportJsonl(projectId));
    }

    private static String userId(UserPrincipal principal) {
        return principal != null ? principal.getId() : "anonymous";
    }
}
