package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.ai.LlmException;
import com.capstone.platform.ai.LlmProvider;
import com.capstone.platform.model.HealingAgentAttempt.AgentStep;
import com.capstone.platform.model.HealingProposal.RepairCandidate;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.StepFailure;
import com.capstone.platform.runner.healing.UiNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The agent loop. Each turn the model sees the failure, what it has done so far, and picks one
 * tool; the tool's result goes back to it on the next turn. It ends when the model proposes a fix
 * that passes {@link FixApplier}'s checks, or when it runs out of turns. When a provider fails or
 * keeps answering with something that is not JSON, the next provider takes over the same transcript.
 */
public class HealingAgent {

    public static final String PROMPT_VERSION = "healing-agent-v1";

    static final String SYSTEM = """
            You are the self-healing agent of MAQP, a platform that runs automated Android UI tests (Appium, \
            UiAutomator2). A test step failed. Work out why and propose ONE fix that a reviewer can accept.

            Each turn, reply with exactly one JSON object and nothing else:
            {"thought": "<one or two sentences>", "tool": "<tool name>", "args": { ... }}

            Tools:
            - list_screen {"filter": "<words, or empty for all>"}: elements on the screen at the moment of failure, with a locator for each.
            - check_locator {"locator": "id=...|accessibilityId=...|text=..."}: how many elements it matches on that screen, which one, and whether the reviewer rejected it before.
            - recall_decisions {"query": "<words>"}: earlier repairs the reviewer accepted or rejected.
            - propose_fix: ends your work. args by kind:
                {"kind": "locator", "step": <n>, "locator": "id=pkg:id/name", "explanation": "...", "confidence": 0.0-1.0}
                {"kind": "value", "step": <n>, "value": "<new expected text (ASSERT) or text to type (TYPE)>", "explanation": "...", "confidence": 0.0-1.0}
                {"kind": "wait", "step": <n>, "wait_ms": <500-30000>, "explanation": "...", "confidence": 0.0-1.0}   (inserts a wait before step n)
                {"kind": "app_bug", "step": <n>, "explanation": "...", "confidence": 0.0-1.0}   (the test is right and the app is wrong)

            Rules:
            - Only use elements that are really on the screen. Prefer a resource id, then accessibilityId (content-desc), then text.
            - Never propose a fix the reviewer rejected. Follow the reviewer's feedback when there is some.
            - Use what the reviewer accepted before as a guide for similar steps.
            - Pick the kind that fits the failure: a missing element usually needs a new locator; wrong text needs a value \
            change only if the new text is clearly correct behaviour; an element that appears late needs a wait; a crash or \
            clearly broken behaviour is an app bug.
            - The explanation is for a person: say what you found on the screen and why the fix is right, in plain words.
            """;

    private final ObjectMapper mapper = new ObjectMapper();
    private final int maxTurns;

    public HealingAgent(int maxTurns) {
        this.maxTurns = Math.max(2, maxTurns);
    }

    /** How the agent finished. Exactly one of fix / failure is set. */
    public record Outcome(AgentFix fix, FixApplier.Result patch, String provider, String model, String failure) {}

    /**
     * Runs the loop. {@code onStep} is called after every turn so progress can be saved and shown.
     */
    public Outcome run(AgentContext ctx, List<LlmProvider> providers, Consumer<AgentStep> onStep) {
        if (providers.isEmpty()) {
            return new Outcome(null, null, null, null,
                    "No AI model is set up: set GEMINI_API_KEY, or start Ollama with the Gemma model (ollama pull gemma4:12b)");
        }
        String context = context(ctx);
        List<String> transcript = new ArrayList<>();
        List<String> providerErrors = new ArrayList<>();
        int p = 0;
        int badReplies = 0;
        for (int turn = 1; turn <= maxTurns; turn++) {
            if (p >= providers.size()) {
                return new Outcome(null, null, null, null, "Every AI model failed: " + String.join("; ", providerErrors));
            }
            LlmProvider provider = providers.get(p);
            boolean last = turn == maxTurns;
            String prompt = context + "\n\n" + transcriptText(transcript)
                    + (last ? "\nThis is your last turn: call propose_fix now.\n" : "")
                    + "\nYour next JSON object:";
            long start = System.currentTimeMillis();
            String reply;
            try {
                reply = provider.complete(SYSTEM, prompt, true);
            } catch (LlmException e) {
                providerErrors.add(provider.label() + ": " + e.getMessage());
                onStep.accept(AgentStep.builder().turn(turn).provider(provider.id()).tool("(model error)")
                        .observation(e.getMessage() + (p + 1 < providers.size()
                                ? ". Switching to " + providers.get(p + 1).label() : ""))
                        .durationMs(System.currentTimeMillis() - start).build());
                p++;
                badReplies = 0;
                turn--; // a model that could not answer does not use up a turn
                continue;
            }
            long ms = System.currentTimeMillis() - start;
            JsonNode call = parse(reply);
            if (call == null || call.path("tool").asText("").isBlank()) {
                badReplies++;
                String obs = "Your reply was not a JSON object with \"tool\" and \"args\". Reply with JSON only.";
                transcript.add("Turn " + turn + ": (unusable reply) -> " + obs);
                onStep.accept(AgentStep.builder().turn(turn).provider(provider.id()).tool("(unusable reply)")
                        .args(shorten(reply, 300)).observation(obs).durationMs(ms).build());
                if (badReplies >= 2) {
                    providerErrors.add(provider.label() + ": did not answer in the expected format");
                    p++;
                    badReplies = 0;
                }
                continue;
            }
            badReplies = 0;
            String tool = call.path("tool").asText().trim().toLowerCase(Locale.ROOT);
            JsonNode args = call.has("args") && call.get("args").isObject() ? call.get("args") : call;
            String thought = call.path("thought").asText(null);

            if ("propose_fix".equals(tool)) {
                AgentFix fix = toFix(args, ctx);
                FixApplier.Result result = fix == null ? FixApplier.Result.refuse(
                        "kind must be locator, value, wait or app_bug, and step must be a step number")
                        : FixApplier.apply(ctx, fix);
                String obs = result.ok() ? "Fix accepted for verification." : "Refused: " + result.problem();
                onStep.accept(AgentStep.builder().turn(turn).provider(provider.id()).thought(thought).tool(tool)
                        .args(args.toString()).observation(obs).durationMs(ms).build());
                if (result.ok()) {
                    return new Outcome(fix, result, provider.id(), provider.model(), null);
                }
                transcript.add("Turn " + turn + ": propose_fix " + args + " -> " + obs);
                continue;
            }
            String obs = runTool(tool, args, ctx);
            onStep.accept(AgentStep.builder().turn(turn).provider(provider.id()).thought(thought).tool(tool)
                    .args(args.toString()).observation(obs).durationMs(ms).build());
            transcript.add("Turn " + turn + ": " + tool + " " + args + " -> " + obs);
        }
        return new Outcome(null, null, null, null, "The agent did not settle on a fix that passes the checks in "
                + maxTurns + " turns" + (providerErrors.isEmpty() ? "" : " (" + String.join("; ", providerErrors) + ")"));
    }

    // ---------------------------------------------------------------- tools

    String runTool(String tool, JsonNode args, AgentContext ctx) {
        return switch (tool) {
            case "list_screen" -> listScreen(ctx, args.path("filter").asText(""), 30);
            case "check_locator" -> checkLocator(ctx, args.path("locator").asText(""));
            case "recall_decisions" -> {
                List<String> found = ctx.recall().apply(args.path("query").asText(""));
                yield found.isEmpty() ? "No earlier decisions match." : String.join("\n", found);
            }
            default -> "Unknown tool '" + tool + "'. Use list_screen, check_locator, recall_decisions or propose_fix.";
        };
    }

    static String listScreen(AgentContext ctx, String filter, int max) {
        if (ctx.screen() == null || ctx.screen().isEmpty()) {
            return "No screen was saved for this failure.";
        }
        List<String> words = List.of(filter.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")).stream()
                .filter(w -> !w.isBlank()).toList();
        List<String> lines = new ArrayList<>();
        int total = 0;
        for (UiNode n : ctx.screen().nodes()) {
            if (!interesting(n)) continue;
            String line = describe(n);
            if (!words.isEmpty() && words.stream().noneMatch(line.toLowerCase(Locale.ROOT)::contains)) continue;
            total++;
            if (lines.size() < max) lines.add(line);
        }
        if (lines.isEmpty()) return "No element matches '" + filter + "'.";
        return String.join("\n", lines) + (total > lines.size() ? "\n(" + (total - lines.size()) + " more not shown; use a filter)" : "");
    }

    static boolean interesting(UiNode n) {
        return n.displayed() && (n.resourceId() != null || n.text() != null || n.contentDesc() != null || n.clickable());
    }

    static String describe(UiNode n) {
        StringBuilder sb = new StringBuilder("- ").append(n.simpleClass());
        if (n.text() != null) sb.append(" text='").append(n.text()).append('\'');
        if (n.contentDesc() != null) sb.append(" desc='").append(n.contentDesc()).append('\'');
        if (n.clickable()) sb.append(" clickable");
        if (!n.enabled()) sb.append(" disabled");
        String loc = n.resourceId() != null ? "id=" + n.resourceId()
                : n.contentDesc() != null ? "accessibilityId=" + n.contentDesc()
                : n.text() != null ? "text=" + n.text() : null;
        sb.append(loc != null ? "  locator: " + loc : "  (no stable locator)");
        return sb.toString();
    }

    static String checkLocator(AgentContext ctx, String raw) {
        if (raw.isBlank()) return "Give a locator, e.g. id=com.app:id/button";
        Locator loc;
        try {
            loc = Locator.parse(raw);
        } catch (StepFailure e) {
            return e.getMessage();
        }
        TestStep step = ctx.failingStep();
        StringBuilder sb = new StringBuilder();
        if (ctx.screen() == null || ctx.screen().isEmpty()) {
            sb.append("No screen was saved, so it cannot be checked here; the verification run will check it.");
        } else {
            int n = ctx.screen().count(loc);
            if (n < 0) {
                sb.append(loc.strategy()).append(" locators cannot be checked here; use id, accessibilityId or text.");
            } else if (n == 0) {
                sb.append("Matches nothing on the screen.");
            } else {
                sb.append("Matches ").append(n).append(n == 1 ? " element: " : " elements, first: ")
                        .append(FixApplier.find(ctx.screen(), loc).map(UiNode::describe).orElse("?"));
                String problem = step != null ? FixApplier.checkOnScreen(ctx.screen(), loc, step.getAction()) : null;
                if (problem != null && n == 1) sb.append(". Problem: ").append(problem);
            }
        }
        if (step != null && ctx.rejectedFixes().contains(AgentFix.key(AgentFix.LOCATOR, step.getTarget(), loc.toString()))) {
            sb.append(" The reviewer REJECTED this locator for this step before.");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- prompt

    static String context(AgentContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("App package: ").append(ctx.packageName() == null ? "unknown" : ctx.packageName()).append('\n');
        sb.append("Test: ").append(ctx.testName()).append('\n');
        sb.append("Steps:\n");
        for (TestStep s : ctx.steps()) {
            sb.append(s.getOrder() == ctx.stepOrder() ? "  >> " : "     ").append(s.getOrder()).append(". ")
                    .append(s.getAction());
            if (s.getTarget() != null) sb.append(' ').append(s.getTarget());
            if (s.getValue() != null) sb.append(" value='").append(s.getValue()).append('\'');
            if (s.getDescription() != null) sb.append("  # ").append(s.getDescription());
            sb.append('\n');
        }
        sb.append("Failed step: ").append(ctx.stepOrder());
        if (!ctx.sameTargetSteps().isEmpty()) {
            sb.append(" (steps ").append(ctx.sameTargetSteps()).append(" use the same target)");
        }
        sb.append('\n');
        if ("LOCATOR".equals(ctx.kind())) {
            sb.append("Failure: LOCATOR_NOT_FOUND, nothing on the screen matches ").append(ctx.oldTarget()).append('\n');
        } else {
            sb.append("Failure: ").append(ctx.errorType()).append(": ").append(shorten(ctx.errorMessage(), 400)).append('\n');
        }
        if (!ctx.candidates().isEmpty()) {
            sb.append("The rule-based ranker found these candidates:\n");
            for (RepairCandidate c : ctx.candidates()) {
                sb.append(String.format(Locale.ROOT, "- %s (%.0f%%, %s) %s%s%n", c.getNewLocator(), c.getConfidence() * 100,
                        c.getTrialOutcome() == null ? "not tried" : c.getTrialOutcome().toLowerCase(Locale.ROOT),
                        c.getElement() == null ? "" : c.getElement(),
                        c.getTrialMessage() == null ? "" : " — " + c.getTrialMessage()));
            }
        }
        sb.append("Screen at the moment of failure:\n").append(listScreen(ctx, "", 40)).append('\n');
        if (!ctx.pastDecisions().isEmpty()) {
            sb.append("What the reviewer decided on similar failures before (learn from these):\n");
            ctx.pastDecisions().forEach(l -> sb.append("- ").append(l).append('\n'));
        }
        if (!ctx.previousAttempts().isEmpty()) {
            sb.append("Your earlier attempts on this failure:\n");
            ctx.previousAttempts().forEach(l -> sb.append("- ").append(l).append('\n'));
        }
        if (ctx.feedback() != null && !ctx.feedback().isBlank()) {
            sb.append("The reviewer asked you to redo it and said: \"").append(ctx.feedback()).append("\"\n");
        }
        return sb.toString();
    }

    static String transcriptText(List<String> transcript) {
        if (transcript.isEmpty()) return "Nothing done yet.\n";
        return "What you have done so far:\n" + String.join("\n", transcript) + "\n";
    }

    // ---------------------------------------------------------------- parsing

    JsonNode parse(String reply) {
        if (reply == null) return null;
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            JsonNode node = mapper.readTree(reply.substring(start, end + 1));
            return node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    static AgentFix toFix(JsonNode a, AgentContext ctx) {
        String kind = a.path("kind").asText("").trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if ("APPBUG".equals(kind) || "BUG".equals(kind)) kind = AgentFix.APP_BUG;
        if (!List.of(AgentFix.LOCATOR, AgentFix.VALUE, AgentFix.WAIT, AgentFix.APP_BUG).contains(kind)) return null;
        int step = a.path("step").canConvertToInt() ? a.path("step").asInt() : ctx.stepOrder();
        if (a.path("step").isTextual()) {
            try {
                step = Integer.parseInt(a.path("step").asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        String target = text(a, "locator", text(a, "target", null));
        String value = a.has("value") && !a.get("value").isNull() ? a.get("value").asText() : null;
        Long waitMs = a.path("wait_ms").canConvertToLong() ? Long.valueOf(a.path("wait_ms").asLong())
                : a.path("waitMs").canConvertToLong() ? Long.valueOf(a.path("waitMs").asLong()) : null;
        double confidence = Math.max(0, Math.min(1, a.path("confidence").asDouble(0.5)));
        return new AgentFix(kind, step, target, value, waitMs, text(a, "explanation", null), confidence);
    }

    private static String text(JsonNode a, String field, String dflt) {
        JsonNode n = a.get(field);
        return n == null || n.isNull() || n.asText().isBlank() ? dflt : n.asText().trim();
    }

    static String shorten(String s, int max) {
        if (s == null) return "";
        String flat = s.replaceAll("\\s+", " ").trim();
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }
}
