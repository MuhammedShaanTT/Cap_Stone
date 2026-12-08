package com.capstone.platform.dto.healing;

/** Ask the AI agent to look at a proposal; provider is optional (gemini or gemma). */
public record AgentRunRequest(String provider, String note) {}
