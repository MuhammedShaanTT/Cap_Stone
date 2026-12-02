package com.capstone.platform.runner.healing;

import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.StepSpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ranks elements on the current screen as replacements for a broken step locator.
 *
 * <p>Deterministic and explainable on purpose (no LLM call), so the same screen always gives the
 * same ranking and every score can be traced to its signals. Each element gets:
 * <ul>
 *   <li><b>identity</b> (weight 0.60): how close its resource id, content-desc or text is to the
 *       old locator, by shared word tokens and by edit distance;</li>
 *   <li><b>hint</b> (0.20): overlap between the step description and the element's labels;</li>
 *   <li><b>action fit</b> (0.20): whether the element can take the step's action (clickable for
 *       CLICK, a text field for TYPE).</li>
 * </ul>
 * When the step has no description the hint weight moves to identity. A candidate's locator is the
 * most stable selector that is unique on this screen (resource id, then content-desc, then text,
 * then XPath); a non-unique or index-based selector lowers confidence. A candidate that is nearly
 * tied with the next one is also lowered, because the choice between them is a guess.
 */
public class LocatorRanker {

    static final double W_IDENTITY = 0.60;
    static final double W_HINT = 0.20;
    static final double W_ACTION = 0.20;
    /** Below this identity/hint evidence an element is not considered at all. */
    static final double MIN_EVIDENCE = 0.30;
    static final double AMBIGUITY_MARGIN = 0.20;

    private static final Set<String> STOPWORDS = Set.of(
            "the", "a", "an", "on", "in", "into", "to", "of", "and", "or", "for", "with", "at",
            "click", "tap", "press", "type", "enter", "input", "assert", "verify", "check", "wait",
            "is", "be", "should", "shown", "visible", "displayed", "appears", "screen", "field",
            "id", "btn", "button", "txt", "tv", "et", "iv", "view", "layout", "android", "widget");
    private static final Pattern QUOTED = Pattern.compile("['\"]([^'\"]+)['\"]");
    private static final Pattern XPATH_CLASS = Pattern.compile("//([A-Za-z0-9_.]+)");

    private final int maxCandidates;

    public LocatorRanker() {
        this(5);
    }

    public LocatorRanker(int maxCandidates) {
        this.maxCandidates = maxCandidates;
    }

    public List<LocatorCandidate> rank(StepSpec step, UiHierarchy screen) {
        Locator old = step.locator();
        if (old == null || screen.isEmpty()) {
            return List.of();
        }
        List<String> oldStrings = oldIdentityStrings(old);
        Set<String> oldTokens = tokens(String.join(" ", oldStrings));
        Set<String> hintTokens = tokens(step.description());
        String oldClass = oldClassHint(old);

        List<Scored> scored = new ArrayList<>();
        for (UiNode n : screen.nodes()) {
            if (!n.displayed()) continue;
            Scored s = score(step, n, oldStrings, oldTokens, hintTokens, oldClass);
            if (s == null) continue;
            Locator loc = bestLocator(n, screen);
            if (loc == null) continue;
            double penalty = 0;
            String locNote = null;
            int matches = screen.count(loc);
            if ("xpath".equals(loc.strategy()) && loc.value().startsWith("(")) {
                penalty += 0.10;
                locNote = "only an index-based XPath identifies it";
            } else if (matches > 1) {
                penalty += 0.15;
                locNote = "selector matches " + matches + " elements";
            }
            scored.add(new Scored(n, loc, Math.max(0, s.score - penalty), s.reasons, locNote));
        }
        scored.sort(Comparator.comparingDouble((Scored s) -> s.score).reversed()
                .thenComparingInt(s -> s.node.index()));

        List<LocatorCandidate> out = new ArrayList<>();
        for (int i = 0; i < scored.size() && out.size() < maxCandidates; i++) {
            Scored s = scored.get(i);
            // Distance to the nearest other candidate, above or below: a near tie either way means
            // the screen offers two plausible elements and picking one is partly a guess.
            double gap = Double.MAX_VALUE;
            if (i + 1 < scored.size()) gap = Math.min(gap, s.score - scored.get(i + 1).score);
            if (i > 0) gap = Math.min(gap, scored.get(i - 1).score - s.score);
            double confidence = s.score;
            List<String> reasons = new ArrayList<>(s.reasons);
            if (s.locNote != null) reasons.add(s.locNote);
            if (gap < AMBIGUITY_MARGIN) {
                confidence -= (AMBIGUITY_MARGIN - gap);
                reasons.add(String.format(Locale.ROOT, "close to the next candidate (gap %.2f)", gap));
            }
            confidence = round(Math.max(0, Math.min(1, confidence)));
            out.add(new LocatorCandidate(s.locator, confidence, String.join("; ", reasons), s.node));
        }
        out.sort(Comparator.comparingDouble(LocatorCandidate::confidence).reversed()
                .thenComparingInt(c -> c.node().index()));
        return out;
    }

    private record Scored(UiNode node, Locator locator, double score, List<String> reasons, String locNote) {}

    private Scored score(StepSpec step, UiNode n, List<String> oldStrings, Set<String> oldTokens,
                         Set<String> hintTokens, String oldClass) {
        List<String> reasons = new ArrayList<>();

        double idSim = 0;
        if (n.resourceId() != null) {
            idSim = similarity(oldStrings, oldTokens, n.resourceIdLocalName());
        }
        double labelSim = 0;
        String labelKind = null;
        for (String[] label : new String[][]{{"content-desc", n.contentDesc()}, {"text", n.text()}}) {
            if (label[1] == null) continue;
            double sim = similarity(oldStrings, oldTokens, label[1]);
            if (sim > labelSim) {
                labelSim = sim;
                labelKind = label[0];
            }
        }
        // A label match is slightly weaker evidence than a resource id match, because labels are
        // translated and reworded more often than ids.
        double identity = Math.max(idSim, labelSim * 0.9);
        if (idSim > 0 && idSim >= labelSim * 0.9) {
            reasons.add(String.format(Locale.ROOT, "resource-id '%s' is %.0f%% similar to the old locator",
                    n.resourceIdLocalName(), idSim * 100));
        } else if (labelKind != null && labelSim > 0) {
            reasons.add(String.format(Locale.ROOT, "%s '%s' is %.0f%% similar to the old locator",
                    labelKind, "text".equals(labelKind) ? n.text() : n.contentDesc(), labelSim * 100));
        }
        if (oldClass != null && oldClass.equals(n.className())) {
            identity = Math.min(1, identity + 0.10);
            reasons.add("same widget class as the old XPath");
        }

        double hint = 0;
        if (!hintTokens.isEmpty()) {
            Set<String> nodeTokens = tokens(String.join(" ",
                    nz(n.resourceIdLocalName()), nz(n.text()), nz(n.contentDesc())));
            long shared = hintTokens.stream().filter(nodeTokens::contains).count();
            hint = (double) shared / hintTokens.size();
            if (shared > 0) {
                reasons.add(String.format(Locale.ROOT, "matches %d/%d words of the step description",
                        shared, hintTokens.size()));
            }
        }

        if (Math.max(identity, hint) < MIN_EVIDENCE) {
            return null;
        }

        double action = actionFit(step.action(), n);
        if (action >= 1) {
            reasons.add(switch (step.action()) {
                case "CLICK" -> "clickable " + n.simpleClass();
                case "TYPE" -> "text field (" + n.simpleClass() + ")";
                default -> n.simpleClass() + " with visible label";
            });
        } else {
            reasons.add(switch (step.action()) {
                case "CLICK" -> n.simpleClass() + " is not clickable";
                case "TYPE" -> n.simpleClass() + " is not a text field";
                default -> n.simpleClass() + " has no label";
            });
        }
        if (!n.enabled()) {
            action *= 0.5;
            reasons.add("element is disabled");
        }

        double score = hintTokens.isEmpty()
                ? (W_IDENTITY + W_HINT) * identity + W_ACTION * action
                : W_IDENTITY * identity + W_HINT * hint + W_ACTION * action;
        return new Scored(n, null, score, reasons, null);
    }

    static double actionFit(String action, UiNode n) {
        return switch (action) {
            case "CLICK" -> n.clickable() ? 1.0 : 0.3;
            case "TYPE" -> n.isTextInput() ? 1.0 : 0.1;
            default -> (n.text() != null || n.contentDesc() != null) ? 1.0 : 0.6;
        };
    }

    /** The most stable selector for this node, preferring one that is unique on the screen. */
    static Locator bestLocator(UiNode n, UiHierarchy screen) {
        List<Locator> options = new ArrayList<>();
        if (n.resourceId() != null) options.add(new Locator("id", n.resourceId()));
        if (n.contentDesc() != null) options.add(new Locator("accessibilityId", n.contentDesc()));
        if (n.text() != null) options.add(new Locator("text", n.text()));
        for (Locator l : options) {
            if (screen.count(l) == 1) return l;
        }
        if (n.className() != null && n.text() != null && !n.text().contains("'")) {
            Locator x = new Locator("xpath", "//" + n.className() + "[@text='" + n.text() + "']");
            long same = screen.nodes().stream()
                    .filter(o -> n.className().equals(o.className()) && n.text().equals(o.text())).count();
            if (same == 1) return x;
        }
        if (n.className() != null) {
            List<UiNode> sameClass = screen.nodes().stream().filter(o -> n.className().equals(o.className())).toList();
            int pos = sameClass.indexOf(n) + 1;
            if (pos > 0) {
                return new Locator("xpath", "(//" + n.className() + ")[" + pos + "]");
            }
        }
        return options.isEmpty() ? null : options.get(0);
    }

    /** Strings that identified the element in the old locator, e.g. the id or the quoted XPath values. */
    static List<String> oldIdentityStrings(Locator old) {
        String v = old.value();
        return switch (old.strategy()) {
            case "id" -> {
                int slash = v.indexOf(":id/");
                yield List.of(slash >= 0 ? v.substring(slash + 4) : v);
            }
            case "xpath", "uiautomator" -> {
                List<String> out = new ArrayList<>();
                Matcher m = QUOTED.matcher(v);
                while (m.find()) {
                    String s = m.group(1);
                    int slash = s.indexOf(":id/");
                    out.add(slash >= 0 ? s.substring(slash + 4) : s);
                }
                yield out.isEmpty() ? List.of(v) : out;
            }
            case "className" -> List.of();
            default -> List.of(v);
        };
    }

    static String oldClassHint(Locator old) {
        if ("className".equals(old.strategy())) return old.value();
        if ("xpath".equals(old.strategy())) {
            Matcher m = XPATH_CLASS.matcher(old.value());
            if (m.find() && m.group(1).contains(".")) return m.group(1);
        }
        return null;
    }

    /**
     * Best of token overlap (Jaccard, scaled by 0.9 so only an exact match scores 1.0) and
     * normalised edit similarity against any old identity string.
     */
    static double similarity(List<String> oldStrings, Set<String> oldTokens, String candidate) {
        if (candidate == null || candidate.isBlank()) return 0;
        Set<String> candTokens = tokens(candidate);
        double best = 0;
        if (!oldTokens.isEmpty() && !candTokens.isEmpty()) {
            Set<String> union = new LinkedHashSet<>(oldTokens);
            union.addAll(candTokens);
            long inter = oldTokens.stream().filter(candTokens::contains).count();
            // Same words in a different string (reordered, suffixed) is strong but not exact evidence.
            best = 0.9 * inter / union.size();
        }
        String c = normalise(candidate);
        for (String o : oldStrings) {
            String n = normalise(o);
            if (n.isEmpty() || c.isEmpty()) continue;
            if (n.equals(c)) return 1.0;
            best = Math.max(best, editSimilarity(n, c));
        }
        return best;
    }

    static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Lowercase word tokens: splits on punctuation, underscores and camelCase; drops stop words. */
    static Set<String> tokens(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null) return out;
        String spaced = s.replaceAll("([a-z])([A-Z])", "$1 $2").replaceAll("([A-Za-z])([0-9])", "$1 $2");
        Arrays.stream(spaced.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(t -> t.length() > 1 && !STOPWORDS.contains(t))
                .forEach(out::add);
        return out;
    }

    static double editSimilarity(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return 1.0 - (double) prev[b.length()] / Math.max(a.length(), b.length());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static double round(double d) {
        return Math.round(d * 100) / 100.0;
    }
}
