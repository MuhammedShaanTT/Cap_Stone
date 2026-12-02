package com.capstone.platform.dto.healing;

/** Optional note when approving, or the reason when rejecting, a healing proposal. */
public record HealingDecisionRequest(String reason) {}
