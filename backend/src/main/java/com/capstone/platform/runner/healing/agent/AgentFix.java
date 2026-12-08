package com.capstone.platform.runner.healing.agent;

import java.util.Locale;

/**
 * A fix the agent proposes. One change per fix, so each can be verified and judged on its own.
 *
 * @param kind   LOCATOR (new target for a step), VALUE (new expected text for ASSERT or text for
 *               TYPE), WAIT (insert a wait before a step) or APP_BUG (the test is right, the app is wrong)
 * @param step   step order the fix is about
 */
public record AgentFix(String kind, int step, String target, String value, Long waitMs,
                       String explanation, double confidence) {

    public static final String LOCATOR = "LOCATOR";
    public static final String VALUE = "VALUE";
    public static final String WAIT = "WAIT";
    public static final String APP_BUG = "APP_BUG";

    /** What the fix is, in a form that is the same each time the same fix is proposed. */
    public String summary() {
        return switch (kind) {
            case LOCATOR -> target;
            case VALUE -> "value '" + value + "'";
            case WAIT -> "wait " + waitMs + " ms";
            default -> "app bug";
        };
    }

    /** Key used to refuse a fix a person already rejected for the same step. */
    public static String key(String kind, String oldTarget, String fixSummary) {
        return (kind + "|" + (oldTarget == null ? "" : oldTarget) + "|" + fixSummary).toLowerCase(Locale.ROOT);
    }
}
