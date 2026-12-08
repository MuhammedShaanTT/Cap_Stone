package com.capstone.platform.dto.healing;

/**
 * The person's answer to the AI agent's fix.
 *
 * @param decision ACCEPT, REJECT or REDO
 * @param note     optional; for REDO, what the agent should do differently
 * @param provider optional for REDO: gemini or gemma (default: the other model, for a second opinion)
 */
public record AgentDecisionRequest(String decision, String note, String provider) {}
