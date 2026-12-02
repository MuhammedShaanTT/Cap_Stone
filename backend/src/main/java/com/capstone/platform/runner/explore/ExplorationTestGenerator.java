package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppExploration.Element;
import com.capstone.platform.model.AppExploration.Screen;
import com.capstone.platform.model.AppExploration.Transition;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.execution.Locator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Writes test cases from an {@link AppExploration}. Every step targets an element that was really
 * on the screen at that point, so the tests run against the app as it is:
 * <ul>
 *   <li>a launch test: the first screen shows up with its main controls;</li>
 *   <li>one test per screen the explorer reached: tap the way there, check the new screen's
 *       elements, and press back when back returns;</li>
 *   <li>a test for each tap that leads to a screen already seen (an in-app back button, say);</li>
 *   <li>optionally extra tests written by Gemini from the same screen map. These are only kept
 *       after every step is checked against the map: steps on unknown elements, guessed texts and
 *       steps whose outcome was never observed are cut.</li>
 * </ul>
 */
public class ExplorationTestGenerator {

    private static final Logger log = LoggerFactory.getLogger(ExplorationTestGenerator.class);

    public static final String BY_EXPLORER = "EXPLORER";
    public static final String BY_AI = "AI_GEMINI_EXPLORED";
    public static final String PROMPT_VERSION = "explore-v1";

    private static final Pattern DYNAMIC_TEXT = Pattern.compile(
            ".*(\\d{1,2}:\\d{2}|\\d{4}-\\d{2}|\\d{5,}|%|\\bago\\b|today|yesterday).*", Pattern.CASE_INSENSITIVE);
    private static final int MAX_ASSERTS_PER_SCREEN = 2;
    private static final int MAX_AI_STEPS = 15;
    private static final int MAX_ELEMENTS_IN_PROMPT = 25;

    /** Sends a prompt to an LLM and returns its JSON answer, or null when it is not available. */
    @FunctionalInterface
    public interface AiWriter {
        String writeJson(String prompt);
    }

    private final AiWriter ai;
    private final String aiModelId;
    private final long elementTimeoutMs;
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * @param ai               null to only write the tests derived directly from the exploration
     * @param elementTimeoutMs how long the runner waits for an element; slower launches get an
     *                         explicit wait first
     */
    public ExplorationTestGenerator(AiWriter ai, String aiModelId, long elementTimeoutMs) {
        this.ai = ai;
        this.aiModelId = aiModelId;
        this.elementTimeoutMs = elementTimeoutMs;
    }

    /** Test cases (not saved yet) for the explored version, at most {@code max}. */
    public List<TestCase> generate(AppExploration exp, AppVersion version, String appName, int max) {
        if (exp == null || exp.getScreens() == null || exp.getScreens().isEmpty() || max <= 0) {
            return List.of();
        }
        ScreenMap map = new ScreenMap(exp);
        String app = appName != null && !appName.isBlank() ? appName : "The app";
        List<TestCase> out = new ArrayList<>();
        Set<String> signatures = new HashSet<>();

        addIfNew(out, signatures, launchTest(map, app));
        for (Screen s : exp.getScreens()) {
            if (s.getDepth() > 0) addIfNew(out, signatures, screenTest(map, s));
        }
        for (Transition t : exp.getTransitions()) {
            if (isReturnTransition(map, t)) addIfNew(out, signatures, returnTest(map, t));
        }
        if (out.size() > max) {
            out = new ArrayList<>(out.subList(0, max));
        }
        if (ai != null && out.size() < max) {
            for (TestCase tc : aiTests(map, app, out, max - out.size())) {
                addIfNew(out, signatures, tc);
            }
        }
        Instant now = Instant.now();
        String pre = "Fresh install of " + (exp.getPackageName() != null ? exp.getPackageName() : "the uploaded app")
                + " on the emulator (the runner reinstalls it before each test)";
        for (TestCase tc : out) {
            tc.setProjectId(version.getProjectId());
            tc.setAppVersionId(version.getId());
            tc.setPreconditions(List.of(pre));
            tc.setPromptVersion(PROMPT_VERSION);
            tc.setStatus("APPROVED");
            tc.setCreatedAt(now);
            if (tc.getGeneratedBy() == null) tc.setGeneratedBy(BY_EXPLORER);
        }
        return out;
    }

    // ---- tests straight from the exploration -------------------------------------------------

    private TestCase launchTest(ScreenMap map, String app) {
        Screen first = map.first();
        List<TestStep> steps = new ArrayList<>();
        initialWait(map, steps);
        List<Element> anchors = anchors(first, first.getElements().stream().map(Element::getLocator).toList());
        if (anchors.isEmpty()) return null;
        Element main = anchors.get(0);
        steps.add(step("WAIT", main.getLocator(), null, "Wait for the first screen (" + describe(main) + ")"));
        List<String> shown = new ArrayList<>(List.of(describe(main)));
        addChecks(steps, shown, anchors, MAX_ASSERTS_PER_SCREEN + 1);
        return TestCase.builder()
                .name(app + " starts on " + first.getTitle())
                .category("SMOKE")
                .priority("CRITICAL")
                .steps(number(steps))
                .expectedResults(List.of("The app installs and starts without crashing",
                        first.getTitle() + " shows " + String.join(", ", shown)))
                .build();
    }

    private TestCase screenTest(ScreenMap map, Screen target) {
        List<Transition> route = map.route(target);
        if (route == null || route.isEmpty()) return null;
        Transition last = route.get(route.size() - 1);
        List<Element> destAnchors = anchors(target, last.getToOnlyLocators());
        if (destAnchors.isEmpty()) return null;

        List<TestStep> steps = new ArrayList<>();
        initialWait(map, steps);
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < route.size(); i++) {
            Transition t = route.get(i);
            Screen from = map.screen(t.getFromScreen());
            if (i == 0) {
                steps.add(step("WAIT", t.getLocator(), null, "Wait for '" + t.getLabel() + "' on " + from.getTitle()));
            }
            steps.add(step("CLICK", t.getLocator(), null, "Tap '" + t.getLabel() + "'"));
            labels.add(t.getLabel());
            Screen to = map.screen(t.getToScreen());
            if (t != last) {
                List<Element> mid = anchors(to, t.getToOnlyLocators());
                if (!mid.isEmpty()) {
                    steps.add(step("WAIT", mid.get(0).getLocator(), null, "Wait for " + to.getTitle()));
                }
            }
        }
        Element main = destAnchors.get(0);
        steps.add(step("WAIT", main.getLocator(), null, "Wait for " + target.getTitle() + " (" + describe(main) + ")"));
        List<String> shown = new ArrayList<>(List.of(describe(main)));
        addChecks(steps, shown, destAnchors, MAX_ASSERTS_PER_SCREEN);
        List<String> expected = new ArrayList<>(List.of(target.getTitle() + " opens and shows " + String.join(", ", shown)));
        Screen from = map.screen(last.getFromScreen());
        if (last.isBackReturns()) {
            List<Element> backAnchors = anchors(from, last.getFromOnlyLocators());
            if (!backAnchors.isEmpty()) {
                steps.add(step("BACK", null, null, "Press back"));
                steps.add(step("WAIT", backAnchors.get(0).getLocator(), null, "Back on " + from.getTitle()));
                expected.add("Back returns to " + from.getTitle());
            }
        }
        return TestCase.builder()
                .name("Open " + target.getTitle() + " (" + String.join(" > ", labels) + ")")
                .category(target.getDepth() == 1 ? "SMOKE" : "FUNCTIONAL")
                .priority(target.getDepth() == 1 ? "HIGH" : "MEDIUM")
                .steps(number(steps))
                .expectedResults(expected)
                .build();
    }

    /** A tap that leads to a screen first reached another way, like an in-app back button. */
    private boolean isReturnTransition(ScreenMap map, Transition t) {
        if (!"NAVIGATED".equals(t.getOutcome()) || t.getToScreen() == null) return false;
        Screen to = map.screen(t.getToScreen());
        Screen from = map.screen(t.getFromScreen());
        if (to == null || from == null) return false;
        List<String> viaThis = new ArrayList<>(from.getPath());
        viaThis.add(t.getLocator());
        return !to.getPath().equals(viaThis);
    }

    private TestCase returnTest(ScreenMap map, Transition t) {
        Screen from = map.screen(t.getFromScreen());
        Screen to = map.screen(t.getToScreen());
        List<Element> toAnchors = anchors(to, t.getToOnlyLocators());
        if (toAnchors.isEmpty()) return null;
        List<TestStep> steps = new ArrayList<>();
        initialWait(map, steps);
        List<String> labels = new ArrayList<>();
        if (from.getDepth() == 0) {
            steps.add(step("WAIT", t.getLocator(), null, "Wait for '" + t.getLabel() + "' on " + from.getTitle()));
        } else {
            List<Transition> route = map.route(from);
            if (route == null) return null;
            for (int i = 0; i < route.size(); i++) {
                Transition r = route.get(i);
                if (i == 0) {
                    steps.add(step("WAIT", r.getLocator(), null, "Wait for '" + r.getLabel() + "' on "
                            + map.screen(r.getFromScreen()).getTitle()));
                }
                steps.add(step("CLICK", r.getLocator(), null, "Tap '" + r.getLabel() + "'"));
                labels.add(r.getLabel());
                List<Element> mid = anchors(map.screen(r.getToScreen()), r.getToOnlyLocators());
                if (!mid.isEmpty()) {
                    steps.add(step("WAIT", mid.get(0).getLocator(), null, "Wait for " + map.screen(r.getToScreen()).getTitle()));
                }
            }
        }
        steps.add(step("CLICK", t.getLocator(), null, "Tap '" + t.getLabel() + "'"));
        labels.add(t.getLabel());
        steps.add(step("WAIT", toAnchors.get(0).getLocator(), null, "Wait for " + to.getTitle()));
        return TestCase.builder()
                .name("'" + t.getLabel() + "' on " + from.getTitle() + " goes to " + to.getTitle())
                .category("REGRESSION")
                .priority("MEDIUM")
                .steps(number(steps))
                .expectedResults(List.of("Tapping '" + t.getLabel() + "' shows " + to.getTitle()))
                .build();
    }

    /** Explicit wait at the start when the app needs longer than the runner's element timeout to settle. */
    private void initialWait(ScreenMap map, List<TestStep> steps) {
        long ready = Math.max(nz(map.exp.getLaunchMillis()), map.exp.getLastTransientMillis() == null ? 0
                : map.exp.getLastTransientMillis() + 1500);
        if (ready > elementTimeoutMs * 7 / 10) {
            long ms = Math.min(60_000, ((ready + 2000 + 999) / 1000) * 1000);
            String why = map.exp.getTransientScreens() == null || map.exp.getTransientScreens().isEmpty()
                    ? "the app's start-up" : String.join(", ", map.exp.getTransientScreens());
            steps.add(step("WAIT", null, String.valueOf(ms), "Give the app time to get past " + why));
        }
    }

    /**
     * Elements from {@code locators} that make good checks on {@code screen}: ids first, then
     * labels, then texts that don't look like they change (no times, dates or long numbers).
     */
    static List<Element> anchors(Screen screen, List<String> locators) {
        if (screen == null || locators == null) return List.of();
        Set<String> allowed = new LinkedHashSet<>(locators);
        return screen.getElements().stream()
                .filter(e -> allowed.contains(e.getLocator()))
                .filter(e -> !e.getLocator().startsWith("text=") || isStatic(e.getText()))
                .sorted(Comparator.comparingInt(ExplorationTestGenerator::anchorRank))
                .toList();
    }

    private static int anchorRank(Element e) {
        String l = e.getLocator();
        int kind = l.startsWith("text=") ? 2 : l.startsWith("~") ? 1 : 0;
        // Prefer things that are read, not pressed: they rarely change state.
        return kind * 2 + (e.isClickable() ? 1 : 0);
    }

    static boolean isStatic(String text) {
        if (text == null) return false;
        String t = text.trim();
        return !t.isEmpty() && t.length() <= 40 && !DYNAMIC_TEXT.matcher(t).matches();
    }

    /**
     * Up to {@code max} checks after waiting for {@code anchors.get(0)}: that element's exact text
     * first (when it has a text that doesn't change), then the other elements, those with a fixed
     * text first.
     */
    private static void addChecks(List<TestStep> steps, List<String> shown, List<Element> anchors, int max) {
        List<TestStep> checks = new ArrayList<>();
        Element main = anchors.get(0);
        if (hasFixedText(main)) {
            checks.add(check(main));
        }
        List<Element> rest = new ArrayList<>(anchors.subList(1, anchors.size()));
        rest.sort(Comparator.comparingInt(e -> hasFixedText(e) ? 0 : 1));
        for (Element e : rest) {
            if (checks.size() >= max) break;
            checks.add(check(e));
            shown.add(describe(e));
        }
        steps.addAll(checks);
    }

    private static boolean hasFixedText(Element e) {
        return isStatic(e.getText()) && !e.getLocator().startsWith("text=");
    }

    private static TestStep check(Element e) {
        if (isStatic(e.getText()) && !e.getLocator().startsWith("text=")) {
            return step("ASSERT", e.getLocator(), e.getText(), "Check " + describe(e) + " says '" + e.getText().trim() + "'");
        }
        return step("ASSERT", e.getLocator(), null, "Check " + describe(e) + " is shown");
    }

    private static String describe(Element e) {
        if (e.getText() != null && !e.getText().isBlank() && e.getText().trim().length() <= 30) {
            return "'" + e.getText().trim() + "'";
        }
        if (e.getContentDesc() != null && !e.getContentDesc().isBlank()) return "'" + e.getContentDesc().trim() + "'";
        String id = e.getResourceId();
        if (id != null) {
            int slash = id.indexOf(":id/");
            return (slash >= 0 ? id.substring(slash + 4) : id) + (e.getClassName() != null ? " " + e.getClassName() : "");
        }
        return e.getLocator();
    }

    // ---- extra tests from Gemini ------------------------------------------------------------

    private List<TestCase> aiTests(ScreenMap map, String app, List<TestCase> existing, int max) {
        String raw;
        try {
            raw = ai.writeJson(prompt(map, app, existing, max));
        } catch (RuntimeException e) {
            log.warn("Gemini test generation failed: {}", e.getMessage());
            return List.of();
        }
        if (raw == null || raw.isBlank()) return List.of();
        JsonNode cases;
        try {
            JsonNode root = mapper.readTree(stripFence(raw));
            cases = root.isArray() ? root : root.path("testCases");
        } catch (Exception e) {
            log.warn("Gemini returned test cases that are not JSON: {}", e.getMessage());
            return List.of();
        }
        List<TestCase> out = new ArrayList<>();
        if (!cases.isArray()) return out;
        for (JsonNode c : cases) {
            if (out.size() >= max) break;
            String name = c.path("name").asText("").trim();
            List<String> why = new ArrayList<>();
            List<TestStep> steps = validate(map, c.path("steps"), why);
            if (steps.isEmpty()) {
                log.info("Dropped Gemini's test '{}': {}", name, String.join("; ", why));
                continue;
            }
            if (!why.isEmpty()) {
                log.info("Kept Gemini's test '{}' with changes: {}", name, String.join("; ", why));
            }
            List<TestStep> all = new ArrayList<>();
            initialWait(map, all);
            all.addAll(steps);
            out.add(TestCase.builder()
                    .name(name.isEmpty() ? "AI test " + (out.size() + 1) : name)
                    .category(c.path("category").asText("FUNCTIONAL").trim().toUpperCase(Locale.ROOT))
                    .priority(c.path("priority").asText("MEDIUM").trim().toUpperCase(Locale.ROOT))
                    .steps(number(all))
                    .expectedResults(strings(c.path("expectedResults")))
                    .generatedBy(BY_AI)
                    .modelId(aiModelId)
                    .build());
        }
        log.info("Gemini proposed {} test case(s) from the screen map; {} kept after checking every step",
                cases.size(), out.size());
        return out;
    }

    /**
     * Replays the proposed steps on the screen map. Checks on unknown elements are dropped, text
     * checks keep their value only when it is exactly what the screen showed, and the test is cut
     * at the first step whose effect was never observed (unknown element, unexplored tap, back from
     * a screen where back was not tried, swipes). Once something was typed or toggled, the texts
     * recorded while exploring may no longer be what the app shows (a player's name typed on one
     * screen shows up in the score on the next), so later text checks only check the element is
     * there, apart from the exact text typed into a field. Returns the steps kept, or an empty list
     * when nothing worth running is left.
     */
    List<TestStep> validate(ScreenMap map, JsonNode proposed) {
        return validate(map, proposed, new ArrayList<>());
    }

    /** As {@link #validate(ScreenMap, JsonNode)}, adding to {@code why} each step dropped or changed and why. */
    List<TestStep> validate(ScreenMap map, JsonNode proposed, List<String> why) {
        List<TestStep> out = new ArrayList<>();
        if (!proposed.isArray()) {
            why.add("it has no steps");
            return out;
        }
        String at = "S1";
        String cameFrom = null;
        boolean backReturns = false;
        boolean stateChanged = false;
        java.util.Map<String, String> typed = new java.util.HashMap<>();
        int actions = 0;
        int n = 0;
        loop:
        for (JsonNode st : proposed) {
            n++;
            if (out.size() >= MAX_AI_STEPS) {
                why.add("cut after " + MAX_AI_STEPS + " steps");
                break;
            }
            String action = st.path("action").asText("").trim().toUpperCase(Locale.ROOT);
            String target = st.path("target").asText("").trim();
            String value = st.hasNonNull("value") ? st.path("value").asText() : null;
            String desc = st.path("description").asText(null);
            Screen screen = map.screen(at);
            switch (action) {
                case "WAIT", "ASSERT" -> {
                    if (target.isEmpty()) {
                        if ("WAIT".equals(action) && value != null && value.trim().matches("\\d{1,5}")
                                && Long.parseLong(value.trim()) <= 10_000) {
                            out.add(step("WAIT", null, value.trim(), desc));
                        } else {
                            why.add("step " + n + ": dropped the " + action + " with no element");
                        }
                        continue;
                    }
                    Optional<Element> e = find(screen, target);
                    if (e.isEmpty()) {
                        why.add("step " + n + ": dropped the " + action + " of '" + target + "', which isn't on " + at);
                        continue;
                    }
                    String keep = null;
                    if ("ASSERT".equals(action) && value != null) {
                        String typedHere = typed.get(at + "|" + e.get().getLocator());
                        if (typedHere != null) {
                            keep = value.equals(typedHere) ? typedHere : null;
                        } else if (!stateChanged && e.get().getText() != null
                                && value.trim().equals(e.get().getText().trim()) && isStatic(e.get().getText())
                                && !e.get().getLocator().startsWith("text=")) {
                            keep = e.get().getText();
                        }
                        if (keep == null) {
                            why.add("step " + n + ": checks only that '" + target + "' is there, not that it shows '"
                                    + value + "'");
                        }
                    }
                    out.add(step(action, e.get().getLocator(), keep, desc));
                }
                case "CLICK" -> {
                    Optional<Element> e = find(screen, target);
                    if (e.isEmpty()) {
                        why.add("cut at step " + n + ": there is no '" + target + "' to tap on " + at);
                        break loop;
                    }
                    Transition t = map.transition(at, e.get().getLocator());
                    if (t == null) {
                        why.add("cut at step " + n + ": the tap on '" + target + "' on " + at + " wasn't tried while exploring");
                        break loop;
                    }
                    switch (t.getOutcome()) {
                        case "NAVIGATED" -> {
                            boolean opened = !isReturnTransition(map, t);
                            cameFrom = at;
                            backReturns = opened && t.isBackReturns();
                            at = t.getToScreen();
                            typed.clear(); // fields typed into stay behind on the old screen
                        }
                        case "CHANGED", "NO_CHANGE" -> stateChanged = true; // same screen, maybe a toggle
                        default -> {
                            why.add("cut at step " + n + ": the tap on '" + target + "' " + outcomeWords(t.getOutcome()));
                            break loop;
                        }
                    }
                    out.add(step("CLICK", e.get().getLocator(), null, desc));
                    actions++;
                }
                case "TYPE" -> {
                    Optional<Element> e = find(screen, target);
                    if (e.isEmpty() || !e.get().isEditable() || value == null) {
                        why.add("cut at step " + n + ": " + (e.isEmpty() ? "there is no '" + target + "' on " + at
                                : !e.get().isEditable() ? "'" + target + "' isn't a text field"
                                : "nothing to type into '" + target + "'"));
                        break loop;
                    }
                    String v = value.length() > 100 ? value.substring(0, 100) : value;
                    out.add(step("TYPE", e.get().getLocator(), v, desc));
                    typed.put(at + "|" + e.get().getLocator(), v);
                    stateChanged = true;
                    actions++;
                }
                case "BACK" -> {
                    if (cameFrom == null || !backReturns) {
                        why.add("cut at step " + n + ": going back from " + at + " wasn't seen to return while exploring");
                        break loop;
                    }
                    out.add(step("BACK", null, null, desc));
                    at = cameFrom;
                    cameFrom = null;
                    backReturns = false;
                    actions++;
                }
                default -> {
                    why.add("cut at step " + n + ": " + (action.isEmpty() ? "a step without an action"
                            : action + " isn't something exploring can confirm"));
                    break loop;
                }
            }
        }
        // A test should end by checking something.
        while (!out.isEmpty() && !isCheck(out.get(out.size() - 1))) {
            out.remove(out.size() - 1);
        }
        boolean hasCheck = out.stream().anyMatch(ExplorationTestGenerator::isCheck);
        if (!hasCheck) {
            why.add("nothing is left that checks the screen");
        } else if (actions == 0) {
            why.add("no tap, typing or back is left");
        }
        return hasCheck && actions > 0 ? out : new ArrayList<>();
    }

    private static String outcomeWords(String outcome) {
        return switch (outcome == null ? "" : outcome) {
            case "LEFT_APP" -> "left the app while exploring";
            case "TAP_FAILED" -> "failed while exploring";
            default -> "ended in " + outcome + " while exploring";
        };
    }

    private static boolean isCheck(TestStep s) {
        return ("ASSERT".equals(s.getAction()) || "WAIT".equals(s.getAction())) && s.getTarget() != null;
    }

    /** The element on {@code screen} that {@code target} means: same locator, id, text or label. */
    static Optional<Element> find(Screen screen, String target) {
        if (screen == null || target == null || target.isBlank()) return Optional.empty();
        for (Element e : screen.getElements()) {
            if (e.getLocator().equals(target)) return Optional.of(e);
        }
        Locator l;
        try {
            l = Locator.parse(target);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
        List<Element> matches = switch (l.strategy()) {
            case "id" -> {
                String local = l.value().substring(l.value().lastIndexOf('/') + 1);
                yield screen.getElements().stream()
                        .filter(e -> e.getResourceId() != null
                                && (e.getResourceId().equals(l.value()) || e.getResourceId().endsWith(":id/" + local)))
                        .toList();
            }
            case "text" -> screen.getElements().stream()
                    .filter(e -> e.getText() != null && e.getText().trim().equals(l.value().trim())).toList();
            case "accessibilityId" -> screen.getElements().stream()
                    .filter(e -> e.getContentDesc() != null && e.getContentDesc().trim().equals(l.value().trim())).toList();
            default -> List.of();
        };
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private String prompt(ScreenMap map, String app, List<TestCase> existing, int max) {
        ObjectNode root = mapper.createObjectNode();
        root.put("app", app);
        root.put("package", map.exp.getPackageName());
        ArrayNode screens = root.putArray("screens");
        for (Screen s : map.exp.getScreens()) {
            ObjectNode n = screens.addObject();
            n.put("key", s.getKey());
            n.put("title", s.getTitle());
            n.put("tapsFromStart", s.getDepth());
            ArrayNode els = n.putArray("elements");
            for (Element e : s.getElements().stream().limit(MAX_ELEMENTS_IN_PROMPT).toList()) {
                ObjectNode en = els.addObject();
                en.put("locator", e.getLocator());
                en.put("class", e.getClassName());
                if (e.getText() != null) en.put("text", e.getText());
                if (e.getContentDesc() != null) en.put("label", e.getContentDesc());
                if (e.isClickable()) en.put("clickable", true);
                if (e.isEditable()) en.put("editable", true);
            }
        }
        ArrayNode taps = root.putArray("observedTaps");
        for (Transition t : map.exp.getTransitions()) {
            ObjectNode n = taps.addObject();
            n.put("on", t.getFromScreen());
            n.put("tap", t.getLocator());
            n.put("result", t.getOutcome());
            if (t.getToScreen() != null) n.put("opens", t.getToScreen());
            if ("NAVIGATED".equals(t.getOutcome())) n.put("backReturns", t.isBackReturns());
        }
        ArrayNode names = root.putArray("existingTests");
        existing.forEach(tc -> names.add(tc.getName()));
        String data;
        try {
            data = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            data = root.toString();
        }
        return """
                You are a mobile QA engineer. An automated explorer installed an Android app on an emulator,
                tapped through it and recorded the screens below, the elements on each screen and what each
                tap did. Write up to %d NEW UI test cases for this app that are different from the existing
                tests listed, for example combining several screens, typing into editable fields, or
                checking texts.

                Strict rules (steps that break them are removed):
                - Every test starts on screen S1 right after a fresh launch.
                - Only use a locator listed for the screen the app is on at that step, copied exactly.
                - CLICK only taps listed in observedTaps for that screen; the app is then on the "opens" screen
                  (NAVIGATED) or the same screen (CHANGED: something on it changed, like a toggle; NO_CHANGE).
                - BACK only right after a tap whose backReturns is true.
                - Actions: CLICK target | TYPE target value (editable elements only) | ASSERT target [value]
                  (value must be the exact text shown, or omit it) | WAIT target | BACK. No SWIPE.
                - Texts in the map were read before anything was typed or toggled. After a TYPE or a CHANGED
                  tap, give ASSERT no value, except the exact text you typed on the field you typed it into.
                - End every test with an ASSERT or WAIT on the screen it ends on.

                Return only JSON: {"testCases":[{"name":"...","category":"FUNCTIONAL|SMOKE|REGRESSION",
                "priority":"HIGH|MEDIUM|LOW","steps":[{"action":"CLICK","target":"<locator>","value":null,
                "description":"..."}],"expectedResults":["..."]}]}

                Screen map:
                %s
                """.formatted(max, data);
    }

    private static String stripFence(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            int end = s.lastIndexOf("```");
            if (nl > 0 && end > nl) s = s.substring(nl + 1, end);
        }
        return s.trim();
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static void addIfNew(List<TestCase> out, Set<String> signatures, TestCase tc) {
        if (tc == null || tc.getSteps() == null || tc.getSteps().isEmpty()) return;
        String sig = signature(tc);
        if (signatures.add(sig)) out.add(tc);
    }

    private static String signature(TestCase tc) {
        StringBuilder sb = new StringBuilder();
        for (TestStep s : tc.getSteps()) {
            if ("WAIT".equals(s.getAction()) && s.getTarget() == null) continue;
            sb.append(s.getAction()).append(' ').append(s.getTarget()).append(' ').append(s.getValue()).append('\n');
        }
        return sb.toString();
    }

    private static TestStep step(String action, String target, String value, String description) {
        return TestStep.builder().action(action).target(target).value(value).description(description).build();
    }

    private static List<TestStep> number(List<TestStep> steps) {
        for (int i = 0; i < steps.size(); i++) steps.get(i).setOrder(i + 1);
        return steps;
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) arr.forEach(n -> {
            if (!n.asText("").isBlank()) out.add(n.asText());
        });
        return out;
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }

    /** Lookups over an exploration. */
    static final class ScreenMap {
        final AppExploration exp;

        ScreenMap(AppExploration exp) {
            this.exp = exp;
        }

        Screen first() {
            return exp.getScreens().get(0);
        }

        Screen screen(String key) {
            if (key == null) return null;
            return exp.getScreens().stream().filter(s -> key.equals(s.getKey())).findFirst().orElse(null);
        }

        Transition transition(String from, String locator) {
            return exp.getTransitions().stream()
                    .filter(t -> from.equals(t.getFromScreen()) && locator.equals(t.getLocator()))
                    .findFirst().orElse(null);
        }

        /** The taps, starting on S1, that reach {@code target}; null if they can't be followed. */
        List<Transition> route(Screen target) {
            List<Transition> route = new ArrayList<>();
            String at = first().getKey();
            for (String locator : target.getPath()) {
                Transition t = transition(at, locator);
                if (t == null || !"NAVIGATED".equals(t.getOutcome())) return null;
                route.add(t);
                at = t.getToScreen();
            }
            return target.getKey().equals(at) ? route : null;
        }
    }
}
