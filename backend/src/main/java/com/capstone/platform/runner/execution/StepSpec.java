package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestCase.TestStep;

import java.util.Locale;
import java.util.Set;

/**
 * Validated, normalised form of a {@link TestStep}.
 *
 * <p>Supported actions:
 * <ul>
 *   <li>CLICK target</li>
 *   <li>TYPE target value</li>
 *   <li>ASSERT target [value] (element visible; when value is set, its text must equal value)</li>
 *   <li>WAIT target (until visible) or WAIT value (milliseconds)</li>
 *   <li>SWIPE value = UP | DOWN | LEFT | RIGHT</li>
 *   <li>BACK (Android back button)</li>
 * </ul>
 */
public record StepSpec(int order, String action, Locator locator, String value, String description) {

    public static final Set<String> ACTIONS = Set.of("CLICK", "TYPE", "ASSERT", "WAIT", "SWIPE", "BACK");
    public static final Set<String> DIRECTIONS = Set.of("UP", "DOWN", "LEFT", "RIGHT");
    static final long MAX_WAIT_MS = 60_000;
    static final Set<String> VISIBILITY_WORDS = Set.of("visible", "is visible", "displayed", "is displayed",
            "shown", "is shown", "present", "exists", "true");

    /** @throws StepFailure with INVALID_STEP when the step cannot be executed as written */
    public static StepSpec from(TestStep step) {
        String action = step.getAction() == null ? "" : step.getAction().trim().toUpperCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) {
            throw StepFailure.invalidStep("Step " + step.getOrder() + ": unsupported action '" + step.getAction()
                    + "' (supported: " + String.join(", ", ACTIONS.stream().sorted().toList()) + ")");
        }
        boolean hasTarget = step.getTarget() != null && !step.getTarget().isBlank();
        String value = step.getValue();
        if (!"TYPE".equals(action) && value != null && value.isBlank()) {
            value = null; // "" from a form or generator means "no value", not "expect empty text"
        }
        if ("ASSERT".equals(action) && value != null && VISIBILITY_WORDS.contains(value.trim().toLowerCase(Locale.ROOT))) {
            value = null; // "visible"/"displayed" describe the check itself, not the element's text
        }
        Locator locator = hasTarget ? Locator.parse(step.getTarget()) : null;

        switch (action) {
            case "CLICK", "ASSERT" -> require(hasTarget, step, "needs a target");
            case "TYPE" -> {
                require(hasTarget, step, "needs a target");
                require(value != null, step, "needs a value to type");
            }
            case "WAIT" -> {
                if (!hasTarget) {
                    long ms = parseWaitMs(step);
                    require(ms >= 0 && ms <= MAX_WAIT_MS, step, "wait must be between 0 and " + MAX_WAIT_MS + " ms");
                }
            }
            case "SWIPE" -> {
                String dir = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
                require(DIRECTIONS.contains(dir), step, "needs a direction value (UP, DOWN, LEFT or RIGHT)");
                value = dir;
            }
            default -> { /* BACK */ }
        }
        return new StepSpec(step.getOrder(), action, locator, value, step.getDescription());
    }

    /** The same step aimed at a different element (used by self-healing). */
    public StepSpec withLocator(Locator replacement) {
        return new StepSpec(order, action, replacement, value, description);
    }

    public long waitMs() {
        return Long.parseLong(value.trim());
    }

    private static long parseWaitMs(TestStep step) {
        try {
            return Long.parseLong(step.getValue() == null ? "" : step.getValue().trim());
        } catch (NumberFormatException e) {
            throw StepFailure.invalidStep("Step " + step.getOrder() + ": WAIT needs a target or a number of milliseconds");
        }
    }

    private static void require(boolean ok, TestStep step, String message) {
        if (!ok) {
            throw StepFailure.invalidStep("Step " + step.getOrder() + " (" + step.getAction() + ") " + message);
        }
    }
}
