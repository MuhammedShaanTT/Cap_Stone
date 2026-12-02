package com.capstone.platform.runner.healing;

import com.capstone.platform.runner.execution.Locator;

/**
 * A replacement locator proposed for a step whose original locator matched nothing.
 *
 * @param confidence 0..1, how likely this element is the one the step meant
 * @param rationale  human-readable evidence behind the score
 */
public record LocatorCandidate(Locator locator, double confidence, String rationale, UiNode node) {}
