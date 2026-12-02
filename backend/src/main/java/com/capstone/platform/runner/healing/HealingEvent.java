package com.capstone.platform.runner.healing;

import com.capstone.platform.runner.execution.Locator;

import java.util.List;

/**
 * What the executor did when a step's locator matched nothing: the screen it saw, the ranked
 * candidates, and which (if any) made the step pass in the same session.
 *
 * @param healedLocator the candidate that passed, or null when none did
 * @param reused        true when this step reused a locator healed earlier in the same run
 *                      (same broken locator), so no new ranking was done
 * @param pageSource    UiAutomator2 XML at the moment of failure (evidence), may be null
 * @param screenshot    PNG at the moment of failure (evidence), may be null
 * @param note          why healing could not run, when it could not
 */
public record HealingEvent(
        int stepOrder,
        String action,
        Locator originalLocator,
        Locator healedLocator,
        List<CandidateTrial> candidates,
        boolean reused,
        String pageSource,
        byte[] screenshot,
        String note
) {
    public boolean healed() {
        return healedLocator != null;
    }

    public CandidateTrial chosen() {
        return candidates.stream().filter(c -> "PASSED".equals(c.outcome())).findFirst().orElse(null);
    }

    public static HealingEvent reused(int stepOrder, String action, Locator original, Locator healed) {
        return new HealingEvent(stepOrder, action, original, healed, List.of(), true, null, null,
                "Reused the locator healed earlier in this run");
    }

    /**
     * One ranked candidate and what happened when it was tried.
     *
     * @param outcome PASSED (step succeeded with it), FAILED (tried, step still failed) or NOT_TRIED
     */
    public record CandidateTrial(
            Locator locator,
            double confidence,
            String rationale,
            String element,
            String outcome,
            String message
    ) {}
}
