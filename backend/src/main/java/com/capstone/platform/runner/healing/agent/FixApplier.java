package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.StepFailure;
import com.capstone.platform.runner.healing.UiHierarchy;
import com.capstone.platform.runner.healing.UiNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Checks a proposed fix against the saved screen and the test, and writes the patched step list.
 * The model's answer is never trusted on its own: a locator must point at exactly one element on
 * the screen, an expected text must be what that element shows, and so on.
 */
public final class FixApplier {

    static final Set<String> LOCATOR_STRATEGIES = Set.of("id", "accessibilityId", "text");
    static final long MIN_WAIT_MS = 500;
    static final long MAX_WAIT_MS = 30_000;

    private FixApplier() {}

    /** The patched steps and a readable diff, or the reason the fix was refused. */
    public record Result(boolean ok, String problem, List<TestStep> steps, String diff) {
        static Result refuse(String problem) {
            return new Result(false, problem, null, null);
        }
    }

    public static Result apply(AgentContext ctx, AgentFix fix) {
        if (fix.explanation() == null || fix.explanation().isBlank()) {
            return Result.refuse("Give an explanation for the reviewer");
        }
        TestStep step = ctx.step(fix.step());
        if (step == null && !AgentFix.APP_BUG.equals(fix.kind())) {
            return Result.refuse("There is no step " + fix.step() + "; steps are "
                    + ctx.steps().stream().map(s -> String.valueOf(s.getOrder())).toList());
        }
        String key = AgentFix.key(fix.kind(), step != null ? step.getTarget() : null, fix.summary());
        if (ctx.rejectedFixes().contains(key)) {
            return Result.refuse("The reviewer already rejected " + fix.summary() + " for this step. Propose something else");
        }
        return switch (fix.kind()) {
            case AgentFix.LOCATOR -> locator(ctx, fix, step);
            case AgentFix.VALUE -> value(ctx, fix, step);
            case AgentFix.WAIT -> waitStep(ctx, fix, step);
            case AgentFix.APP_BUG -> new Result(true, null, copy(ctx.steps()),
                    "  no change to the test: the app is not doing what step " + ctx.stepOrder() + " expects");
            default -> Result.refuse("kind must be locator, value, wait or app_bug");
        };
    }

    private static Result locator(AgentContext ctx, AgentFix fix, TestStep step) {
        if (fix.target() == null || fix.target().isBlank()) {
            return Result.refuse("A locator fix needs a locator, e.g. id=com.app:id/button");
        }
        Locator loc;
        try {
            loc = Locator.parse(fix.target());
        } catch (StepFailure e) {
            return Result.refuse(e.getMessage());
        }
        if (!LOCATOR_STRATEGIES.contains(loc.strategy())) {
            return Result.refuse("Use a stable locator: id=..., accessibilityId=... or text=... (not " + loc.strategy() + ")");
        }
        if (step.getTarget() != null && sameLocator(step.getTarget(), loc)) {
            return Result.refuse("That is the locator that already fails");
        }
        String check = checkOnScreen(ctx.screen(), loc, step.getAction());
        if (check != null) {
            return Result.refuse(check);
        }
        List<TestStep> out = copy(ctx.steps());
        List<Integer> changed = new ArrayList<>();
        String old = step.getTarget();
        for (TestStep s : out) {
            boolean target = s.getOrder() == step.getOrder()
                    || ("LOCATOR".equals(ctx.kind()) && old != null && s.getTarget() != null && sameLocator(s.getTarget(), Locator.parse(old)));
            if (target) {
                s.setTarget(loc.toString());
                changed.add(s.getOrder());
            }
        }
        return new Result(true, null, out, "  step " + join(changed) + " " + step.getAction() + "\n"
                + "- target: " + old + "\n+ target: " + loc);
    }

    private static Result value(AgentContext ctx, AgentFix fix, TestStep step) {
        String action = upper(step.getAction());
        if (!"ASSERT".equals(action) && !"TYPE".equals(action)) {
            return Result.refuse("Only ASSERT (expected text) and TYPE (text to type) steps have a value; step "
                    + step.getOrder() + " is " + action);
        }
        if (fix.value() == null) {
            return Result.refuse("A value fix needs the new value");
        }
        if (fix.value().equals(step.getValue())) {
            return Result.refuse("That is already the step's value");
        }
        if ("ASSERT".equals(action) && step.getTarget() != null && !ctx.screen().isEmpty()) {
            Optional<UiNode> el = find(ctx.screen(), Locator.parse(step.getTarget()));
            if (el.isPresent() && !Objects.equals(el.get().text(), fix.value())) {
                return Result.refuse("The element " + step.getTarget() + " shows '" + el.get().text()
                        + "', not '" + fix.value() + "'");
            }
        }
        List<TestStep> out = copy(ctx.steps());
        out.stream().filter(s -> s.getOrder() == step.getOrder()).forEach(s -> s.setValue(fix.value()));
        return new Result(true, null, out, "  step " + step.getOrder() + " " + action + " " + step.getTarget() + "\n"
                + "- value: " + quote(step.getValue()) + "\n+ value: " + quote(fix.value()));
    }

    private static Result waitStep(AgentContext ctx, AgentFix fix, TestStep step) {
        if (fix.waitMs() == null || fix.waitMs() < MIN_WAIT_MS || fix.waitMs() > MAX_WAIT_MS) {
            return Result.refuse("wait_ms must be between " + MIN_WAIT_MS + " and " + MAX_WAIT_MS);
        }
        List<TestStep> out = new ArrayList<>();
        for (TestStep s : copy(ctx.steps())) {
            if (s.getOrder() == step.getOrder()) {
                out.add(TestStep.builder().order(step.getOrder()).action("WAIT").value(String.valueOf(fix.waitMs()))
                        .description("Wait for the app to be ready (added by the AI healing agent)").build());
            }
            if (s.getOrder() >= step.getOrder()) {
                s.setOrder(s.getOrder() + 1);
            }
            out.add(s);
        }
        out.sort(Comparator.comparingInt(TestStep::getOrder));
        return new Result(true, null, out, "+ step " + step.getOrder() + " WAIT " + fix.waitMs() + " ms\n"
                + "  (old step " + step.getOrder() + " " + step.getAction() + " and later steps move down by one)");
    }

    /** Null when the locator matches exactly one element that suits the action, else why not. */
    public static String checkOnScreen(UiHierarchy screen, Locator loc, String action) {
        if (screen == null || screen.isEmpty()) {
            return null; // no saved screen: the verification run is the only check
        }
        int n = screen.count(loc);
        if (n == 0) return "No element on the screen matches " + loc;
        if (n > 1) return loc + " matches " + n + " elements; pick one that is unique";
        UiNode node = find(screen, loc).orElseThrow();
        if ("TYPE".equals(upper(action)) && !node.isTextInput()) {
            return loc + " is a " + node.simpleClass() + ", not a text field, so TYPE cannot use it";
        }
        return null;
    }

    public static Optional<UiNode> find(UiHierarchy screen, Locator loc) {
        return screen.nodes().stream().filter(n -> switch (loc.strategy()) {
            case "id" -> idMatches(n, loc.value());
            case "accessibilityId" -> loc.value().equals(n.contentDesc());
            case "text" -> loc.value().equals(n.text());
            case "className" -> loc.value().equals(n.className());
            default -> false;
        }).findFirst();
    }

    static boolean idMatches(UiNode n, String id) {
        if (n.resourceId() == null) return false;
        return id.contains(":id/") ? id.equals(n.resourceId()) : Objects.equals(id, n.resourceIdLocalName());
    }

    static boolean sameLocator(String raw, Locator other) {
        try {
            Locator a = Locator.parse(raw);
            if (!a.strategy().equals(other.strategy())) return false;
            if ("id".equals(a.strategy())) {
                return localId(a.value()).equals(localId(other.value()));
            }
            return a.value().equals(other.value());
        } catch (StepFailure e) {
            return false;
        }
    }

    private static String localId(String id) {
        int i = id.indexOf(":id/");
        return i >= 0 ? id.substring(i + 4) : id;
    }

    static List<TestStep> copy(List<TestStep> steps) {
        return steps.stream().map(s -> TestStep.builder().order(s.getOrder()).action(s.getAction())
                .target(s.getTarget()).value(s.getValue()).description(s.getDescription()).build())
                .sorted(Comparator.comparingInt(TestStep::getOrder)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /** Identifies a step list, so a fix is never applied to a test that changed after it was made. */
    public static String fingerprint(List<TestStep> steps) {
        StringBuilder sb = new StringBuilder();
        for (TestStep s : copy(steps)) {
            sb.append(s.getOrder()).append('|').append(s.getAction()).append('|').append(s.getTarget())
                    .append('|').append(s.getValue()).append('\n');
        }
        return Integer.toHexString(sb.toString().hashCode()) + ":" + steps.size();
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String quote(String s) {
        return s == null ? "(none)" : "'" + s + "'";
    }

    private static String join(List<Integer> orders) {
        return String.join(", ", orders.stream().map(String::valueOf).toList());
    }
}
