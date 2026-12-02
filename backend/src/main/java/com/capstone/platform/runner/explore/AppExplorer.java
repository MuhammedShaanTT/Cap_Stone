package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppExploration.Element;
import com.capstone.platform.model.AppExploration.Screen;
import com.capstone.platform.model.AppExploration.Transition;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.RunLog;
import com.capstone.platform.runner.execution.StepFailure;
import com.capstone.platform.runner.execution.TransientScreens;
import com.capstone.platform.runner.healing.UiHierarchy;
import com.capstone.platform.runner.healing.UiNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Installs an uploaded APK on the emulator, waits for its first real screen and taps through it:
 * every promising element on the first screen, then on each screen those taps opened (two levels
 * deep by default), going back in between. It records every screen it reaches with the elements on
 * it, so generated test steps only use locators that exist in the real app.
 *
 * <p>Splash, promo and ad screens that go away by themselves are waited out, and Android's
 * "isn't responding" dialog is dismissed with Wait.
 */
public class AppExplorer {

    private static final Logger log = LoggerFactory.getLogger(AppExplorer.class);
    private static final Pattern BOUNDS = Pattern.compile("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]");
    private static final int MAX_ELEMENTS_PER_SCREEN = 60;
    private static final long MAX_EXPLORATION_MS = 6 * 60 * 1000;
    private static final List<String> AD_ID_WORDS = List.of("adview", "ad_view", "admob", "adcontainer",
            "ad_container", "banner", "native_ad", "nativead");
    static final String ANR_WAIT_BUTTON = TransientScreens.ANR_WAIT_BUTTON;
    /** A full-screen ad still open after this long gets a back press. */
    private static final long AD_BACK_AFTER_MS = 10_000;
    /** Splash, promo and ad screens seen this soon after a launch count as part of starting the app. */
    private static final long STARTUP_WINDOW_MS = 45_000;

    /** Opens an app session with the uploaded APK freshly installed and launched. */
    @FunctionalInterface
    public interface SessionOpener {
        ExploreSession open(AppVersion version, String apkPath, RunLog log);
    }

    /** Time source, so tests can run the waiting loops without waiting. */
    public interface Ticker {
        long nowMillis();

        void sleep(long ms);

        Ticker SYSTEM = new Ticker() {
            @Override
            public long nowMillis() {
                return System.currentTimeMillis();
            }

            @Override
            public void sleep(long ms) {
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StepFailure(ErrorTypes.ENVIRONMENT, "Exploration interrupted");
                }
            }
        };
    }

    private final SessionOpener opener;
    private final DeviceManager devices;
    private final AppExplorationRepository repository;
    private final RunArtifactStore artifacts;
    private final AutoTestProperties props;
    private final Ticker ticker;

    public AppExplorer(SessionOpener opener, DeviceManager devices, AppExplorationRepository repository,
                       RunArtifactStore artifacts, AutoTestProperties props, Ticker ticker) {
        this.opener = opener;
        this.devices = devices;
        this.repository = repository;
        this.artifacts = artifacts;
        this.props = props;
        this.ticker = ticker;
    }

    /** Explores the app and stores the result. Never throws: failures end up in the record's status. */
    public AppExploration explore(AppVersion version, String apkPath) {
        AppExploration exp = repository.save(AppExploration.builder()
                .projectId(version.getProjectId())
                .appVersionId(version.getId())
                .packageName(version.getPackageName())
                .status("RUNNING")
                .startedAt(Instant.now())
                .build());
        RunLog runLog = new RunLog();
        runLog.info("Exploring " + (version.getPackageName() != null ? version.getPackageName() : "the app")
                + " version " + version.getVersion());
        try {
            if (devices != null) {
                devices.withDevice(() -> {
                    new Walk(exp, runLog).run(version, apkPath);
                    return null;
                });
            } else {
                new Walk(exp, runLog).run(version, apkPath);
            }
            exp.setStatus("COMPLETED");
            runLog.info("Done: " + exp.getScreens().size() + " screen(s), " + exp.getTransitions().size() + " tap(s)");
        } catch (RuntimeException e) {
            String msg = e instanceof StepFailure ? e.getMessage() : describe(e);
            if (!(e instanceof StepFailure)) {
                log.warn("Exploration of version {} failed", version.getId(), e);
            }
            if (!exp.getScreens().isEmpty()) {
                // What was seen so far is still real and usable for tests.
                exp.setStatus("COMPLETED");
                exp.setErrorMessage("Stopped early: " + msg);
                runLog.error("Exploration stopped early: " + msg);
            } else {
                exp.setStatus("FAILED");
                exp.setErrorMessage(msg);
                runLog.error("Exploration failed: " + msg);
            }
        }
        exp.setCompletedAt(Instant.now());
        exp.setLogArtifactRef(save(exp, "LOG", "explore.log", runLog.toString().getBytes(StandardCharsets.UTF_8), "text/plain"));
        return repository.save(exp);
    }

    // ---- one exploration ------------------------------------------------------------------

    record Snapshot(String source, UiHierarchy hierarchy, String pkg, String activity, String settleSignature,
                    String screenSignature) {}

    record Candidate(String locator, String label) {}

    /** State of a single exploration: the session, what was seen and where we are. */
    private final class Walk {
        private final AppExploration exp;
        private final RunLog runLog;
        private final Map<String, Snapshot> seen = new LinkedHashMap<>();
        private final Set<String> tapped = new HashSet<>();
        private ExploreSession session;
        private String pkg;
        private long deadline;
        private long lastLaunchAt;
        /** When the screen the last settle returned first looked the way it did at the end. */
        private long readyAt;
        private int taps;

        Walk(AppExploration exp, RunLog runLog) {
            this.exp = exp;
            this.runLog = runLog;
        }

        void run(AppVersion version, String apkPath) {
            deadline = ticker.nowMillis() + MAX_EXPLORATION_MS;
            try (ExploreSession s = opener.open(version, apkPath, runLog)) {
                session = s;
                lastLaunchAt = ticker.nowMillis();
                pkg = firstNonBlank(session.appPackage(), version.getPackageName());
                exp.setPackageName(pkg);
                exp.setLaunchActivity(session.launchActivity());
                exp.setDevice(session.device());
                runLog.info("App installed and launched on " + exp.getDevice());

                Snapshot home = settle(true);
                exp.setLaunchMillis(Math.max(0, readyAt - lastLaunchAt));
                if (home.hierarchy().isEmpty()) {
                    throw new StepFailure(ErrorTypes.ENVIRONMENT, "The app showed an empty screen after launch");
                }
                if (pkg != null && home.pkg() != null && !pkg.equals(home.pkg())) {
                    runLog.info("After launch the foreground app is " + home.pkg() + ", not " + pkg);
                }
                Screen first = register(home, null, null);
                runLog.info("First screen '" + first.getTitle() + "' after " + exp.getLaunchMillis() + " ms: "
                        + first.getElements().size() + " element(s)");
                walk(home);
            }
        }

        /** Breadth first: the first screen's taps, then the taps on each screen they opened. */
        private void walk(Snapshot current) {
            Deque<String> queue = new ArrayDeque<>(List.of("S1"));
            outer:
            while (!queue.isEmpty()) {
                Screen screen = screen(queue.poll());
                Snapshot snap = seen.get(screen.getKey());
                Snapshot parentSnap = screen.getDepth() == 0 ? null : seen.get(parentKey(screen));
                List<Candidate> candidates = candidates(snap.hierarchy(), parentSnap == null ? null : parentSnap.hierarchy());
                runLog.info("Screen " + screen.getKey() + " '" + screen.getTitle() + "': " + candidates.size()
                        + " element(s) worth tapping");
                int tapsHere = 0;
                for (Candidate c : candidates) {
                    if (screen.getDepth() > 0 && tapsHere >= props.getMaxTapsPerScreen()) {
                        runLog.info("  " + props.getMaxTapsPerScreen() + " taps on " + screen.getKey()
                                + " is enough, moving on");
                        break;
                    }
                    if (taps >= props.getMaxTaps()) {
                        runLog.info("Tap limit (" + props.getMaxTaps() + ") reached, stopping exploration");
                        break outer;
                    }
                    if (ticker.nowMillis() > deadline) {
                        runLog.info("Time limit reached, stopping exploration");
                        break outer;
                    }
                    if (!tapped.add(screen.getKey() + "|" + c.locator())) continue;
                    current = navigateTo(screen, current, c.locator());
                    if (current == null) {
                        runLog.info("Could not get back to " + screen.getKey() + ", skipping the rest of it");
                        continue outer;
                    }
                    if (absent(c.locator(), current.hierarchy())) {
                        // A toggle tapped earlier can swap one control for another.
                        runLog.info("  " + c.locator() + " is no longer on " + screen.getKey() + ", skipping it");
                        continue;
                    }
                    tapsHere++;
                    current = tapAndRecord(screen, snap, current, c, queue);
                }
            }
        }

        /**
         * Taps {@code c} on {@code screen} and records what happened.
         *
         * @param snap   the screen as first recorded
         * @param before the screen right before this tap (a toggle tapped earlier may have changed it)
         */
        private Snapshot tapAndRecord(Screen screen, Snapshot snap, Snapshot before, Candidate c, Deque<String> queue) {
            taps++;
            runLog.info("On " + screen.getKey() + " tap " + c.locator() + " ('" + c.label() + "')");
            try {
                tap(c.locator());
            } catch (RuntimeException e) {
                runLog.info("  tap failed: " + describe(e));
                exp.getTransitions().add(transition(screen.getKey(), c, null, "TAP_FAILED"));
                return null;
            }
            Snapshot after = settle(false);
            if (leftApp(after)) {
                runLog.info("  left the app (now in " + after.pkg() + ")");
                exp.getTransitions().add(transition(screen.getKey(), c, null, "LEFT_APP"));
                return after;
            }
            if (same(after, before)) {
                runLog.info("  screen did not change");
                exp.getTransitions().add(transition(screen.getKey(), c, null, "NO_CHANGE"));
                return after;
            }
            if (sameScreenNewState(after, before)) {
                runLog.info("  same screen, something on it changed");
                exp.getTransitions().add(transition(screen.getKey(), c, null, "CHANGED"));
                return after;
            }
            Transition t = transition(screen.getKey(), c, null, "NAVIGATED");
            // Only elements that tell the two screens apart however the toggles are set: new ones
            // were on neither version of the starting screen, old ones were on both.
            for (Element el : elements(after.hierarchy())) {
                if (absent(el.getLocator(), before.hierarchy()) && absent(el.getLocator(), snap.hierarchy())) {
                    t.getToOnlyLocators().add(el.getLocator());
                }
            }
            for (Element el : screen.getElements()) {
                if (!absent(el.getLocator(), before.hierarchy()) && absent(el.getLocator(), after.hierarchy())) {
                    t.getFromOnlyLocators().add(el.getLocator());
                }
            }
            Screen known = find(after);
            if (known != null) {
                t.setToScreen(known.getKey());
                exp.getTransitions().add(t);
                runLog.info("  went to " + known.getKey() + " ('" + known.getTitle() + "')");
                return after;
            }
            Screen dest = register(after, screen, c);
            t.setToScreen(dest.getKey());
            session.back();
            Snapshot back = settle(false);
            t.setBackReturns(matches(back, before) || matches(back, snap));
            exp.getTransitions().add(t);
            runLog.info("  opened " + dest.getKey() + " ('" + dest.getTitle() + "')"
                    + (t.isBackReturns() ? "; back returns to " + screen.getKey() : "; back goes elsewhere"));
            if (dest.getDepth() < props.getMaxDepth()) {
                queue.add(dest.getKey());
            }
            return back;
        }

        /**
         * Gets to {@code target} by going back to the first screen and replaying its path. Null if
         * it can't.
         *
         * @param next the element that will be tapped there
         */
        private Snapshot navigateTo(Screen target, Snapshot current, String next) {
            Snapshot targetSnap = seen.get(target.getKey());
            if (current != null && isAt(current, targetSnap, next)) return current;
            List<String> path = target.getPath();
            Snapshot cur = toFirstScreen(current, path.isEmpty() ? next : path.get(0));
            if (cur == null) return null;
            String at = "S1";
            for (int i = 0; i < path.size(); i++) {
                String locator = path.get(i);
                Transition t = navigated(at, locator);
                if (t == null) return null;
                try {
                    tap(locator);
                } catch (RuntimeException e) {
                    runLog.info("  could not tap " + locator + " on the way to " + target.getKey() + ": " + describe(e));
                    return null;
                }
                cur = settle(false);
                if (!isAt(cur, seen.get(t.getToScreen()), i + 1 < path.size() ? path.get(i + 1) : next)) return null;
                at = t.getToScreen();
            }
            return cur;
        }

        private Snapshot toFirstScreen(Snapshot current, String next) {
            Snapshot home = seen.get("S1");
            Snapshot cur = current != null ? current : snapshot();
            for (int i = 0; i < 3 && !isAt(cur, home, next) && !leftApp(cur); i++) {
                session.back();
                cur = settle(false);
            }
            if (isAt(cur, home, next)) return cur;
            runLog.info("  restarting the app to get back to the first screen");
            session.relaunch(pkg);
            lastLaunchAt = ticker.nowMillis();
            cur = settle(true);
            return isAt(cur, home, next) ? cur : null;
        }

        /**
         * Taps an element. If that fails because a promo or ad screen (or Android's "isn't
         * responding" dialog) came up in the meantime, waits for it to go and tries once more.
         */
        private void tap(String locator) {
            try {
                session.tap(locator);
            } catch (RuntimeException e) {
                Snapshot now = snapshot();
                boolean covered = transientActivity(now.activity()) != null
                        || (now.source() != null && now.source().contains(ANR_WAIT_BUTTON));
                if (!covered) throw e;
                runLog.info("  " + (transientActivity(now.activity()) != null ? transientActivity(now.activity())
                        : "a system dialog") + " covered the screen; waiting, then tapping again");
                settle(false);
                session.tap(locator);
            }
        }

        private Transition navigated(String from, String locator) {
            return exp.getTransitions().stream()
                    .filter(t -> from.equals(t.getFromScreen()) && locator.equals(t.getLocator())
                            && "NAVIGATED".equals(t.getOutcome()))
                    .findFirst().orElse(null);
        }

        // ---- waiting for the screen ----

        /**
         * Waits until the screen stops changing: two looks in a row show the same thing, or the same
         * controls (an ad or animation may keep changing the rest). Splash, promo and ad screens are
         * waited out. After a launch it also keeps watching for a few seconds, because promo screens
         * often open just after the first screen.
         */
        private Snapshot settle(boolean launch) {
            long start = ticker.nowMillis();
            long limit = 1000 * (launch ? props.getLaunchTimeoutSeconds() : props.getSettleTimeoutSeconds());
            long transientLimit = 1000 * props.getLaunchTimeoutSeconds();
            long observeUntil = launch ? start + props.getLaunchObserveMs() : start;
            ticker.sleep(launch ? 2000 : 800);
            Snapshot prev = snapshot();
            long prevAt = ticker.nowMillis();
            long stableSince = -1;
            boolean sawTransient = false;
            long transientSince = -1;
            boolean pressedBack = false;
            int sameControls = 0;
            while (ticker.nowMillis() - start < (sawTransient ? Math.max(limit, transientLimit) : limit)) {
                ticker.sleep(props.getSettlePollMs());
                Snapshot cur = snapshot();
                long curAt = ticker.nowMillis();
                if (cur.source() != null && cur.source().contains(ANR_WAIT_BUTTON)) {
                    runLog.info("  Android says something isn't responding; pressing Wait");
                    try {
                        session.tap(ANR_WAIT_BUTTON);
                    } catch (RuntimeException ignored) {
                        // it may have closed by itself
                    }
                    sameControls = 0;
                    stableSince = -1;
                    prev = cur;
                    prevAt = curAt;
                    continue;
                }
                if (isTransient(cur, launch)) {
                    if (!sawTransient) {
                        runLog.info("  waiting for " + (cur.activity() != null ? cur.activity() : "the splash screen")
                                + " to close");
                    }
                    sawTransient = true;
                    noteTransient(cur);
                    if (transientSince < 0) transientSince = curAt;
                    if (!pressedBack && TransientScreens.isAd(cur.activity()) && curAt - transientSince >= AD_BACK_AFTER_MS) {
                        // Full-screen ads rarely close by themselves; back closes most once allowed.
                        runLog.info("  " + transientActivity(cur.activity()) + " is still open; pressing back");
                        pressedBack = true;
                        try {
                            session.back();
                        } catch (RuntimeException ignored) {
                            // keep waiting
                        }
                    }
                    sameControls = 0;
                    stableSince = -1;
                    prev = cur;
                    prevAt = curAt;
                    continue;
                }
                sameControls = cur.screenSignature().equals(prev.screenSignature()) ? sameControls + 1 : 0;
                boolean stable = !cur.hierarchy().isEmpty()
                        && (cur.settleSignature().equals(prev.settleSignature()) || sameControls >= 2);
                if (stable && stableSince < 0) {
                    stableSince = prevAt;
                } else if (!stable) {
                    stableSince = -1;
                }
                if (stable && curAt >= observeUntil) {
                    readyAt = stableSince;
                    return cur;
                }
                prev = cur;
                prevAt = curAt;
            }
            runLog.info("  screen kept changing, using the last view");
            readyAt = prevAt;
            return prev;
        }

        private boolean isTransient(Snapshot s, boolean launch) {
            if (transientActivity(s.activity()) != null) return true;
            // A launch screen with nothing identifiable on it is a splash image.
            return launch && s.screenSignature().isEmpty() && !leftApp(s);
        }

        private void noteTransient(Snapshot s) {
            String name = transientActivity(s.activity());
            if (name != null && !exp.getTransientScreens().contains(name)) {
                exp.getTransientScreens().add(name);
            }
            // Only what shows up shortly after a launch is part of starting the app; an ad later on is not.
            long since = ticker.nowMillis() - lastLaunchAt;
            if (since <= STARTUP_WINDOW_MS && (exp.getLastTransientMillis() == null || since > exp.getLastTransientMillis())) {
                exp.setLastTransientMillis(since);
            }
        }

        private Snapshot snapshot() {
            String source = session.pageSource();
            UiHierarchy h;
            try {
                h = UiHierarchy.parse(source);
            } catch (IllegalArgumentException e) {
                h = UiHierarchy.of(List.of());
            }
            return new Snapshot(source, h, session.currentPackage(), session.currentActivity(),
                    settleSignature(h), screenSignature(h));
        }

        private boolean leftApp(Snapshot s) {
            return pkg != null && s.pkg() != null && !pkg.equals(s.pkg());
        }

        // ---- screens ----

        private Screen screen(String key) {
            return exp.getScreens().stream().filter(s -> s.getKey().equals(key)).findFirst().orElseThrow();
        }

        private String parentKey(Screen screen) {
            String last = screen.getPath().get(screen.getPath().size() - 1);
            List<String> parentPath = screen.getPath().subList(0, screen.getPath().size() - 1);
            for (Screen s : exp.getScreens()) {
                if (s.getPath().equals(parentPath) && navigatedTo(s.getKey(), last, screen.getKey())) {
                    return s.getKey();
                }
            }
            return "S1";
        }

        private boolean navigatedTo(String from, String locator, String to) {
            Transition t = navigated(from, locator);
            return t != null ? to.equals(t.getToScreen()) : seen.containsKey(from);
        }

        private Screen find(Snapshot snap) {
            for (Map.Entry<String, Snapshot> e : seen.entrySet()) {
                if (same(e.getValue(), snap)) return screen(e.getKey());
            }
            for (Map.Entry<String, Snapshot> e : seen.entrySet()) {
                if (sameScreenNewState(e.getValue(), snap)) return screen(e.getKey());
            }
            return null;
        }

        /** Records a screen the first time it is seen (same controls = same screen). */
        private Screen register(Snapshot snap, Screen from, Candidate via) {
            String key = "S" + (exp.getScreens().size() + 1);
            List<String> path = new ArrayList<>();
            if (from != null) {
                path.addAll(from.getPath());
                path.add(via.locator());
            }
            Screen screen = Screen.builder()
                    .key(key)
                    .activity(snap.activity())
                    .depth(path.size())
                    .path(path)
                    .elements(elements(snap.hierarchy()))
                    .build();
            Snapshot fromSnap = from == null ? null : seen.get(from.getKey());
            screen.setTitle(title(screen, from, fromSnap == null ? null : fromSnap.hierarchy(),
                    via == null ? null : via.label()));
            screen.setPageSourceRef(save(exp, "PAGE_SOURCE", key + ".xml",
                    snap.source() != null ? snap.source().getBytes(StandardCharsets.UTF_8) : new byte[0],
                    "application/xml"));
            byte[] png = session.screenshot();
            if (png != null) {
                screen.setScreenshotRef(save(exp, "SCREENSHOT", key + ".png", png, "image/png"));
            }
            exp.getScreens().add(screen);
            seen.put(key, snap);
            return screen;
        }
    }

    // ---- elements and what to tap -----------------------------------------------------------

    /** Elements a test can target on this screen, each with a locator unique on it. */
    static List<Element> elements(UiHierarchy h) {
        List<Element> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (UiNode n : h.nodes()) {
            if (!n.displayed()) continue;
            if (n.text() == null && n.contentDesc() == null && n.resourceId() == null) continue;
            if (n.resourceId() != null && n.resourceId().startsWith("android:id/") && n.text() == null && n.contentDesc() == null) continue;
            if (isAd(n.resourceIdLocalName())) continue;
            String locator = bestLocator(n, h);
            if (locator == null || !seen.add(locator)) continue;
            out.add(Element.builder()
                    .locator(locator)
                    .className(n.simpleClass())
                    .resourceId(n.resourceId())
                    .text(n.text())
                    .contentDesc(n.contentDesc())
                    .clickable(n.clickable())
                    .editable(n.isTextInput())
                    .build());
            if (out.size() >= MAX_ELEMENTS_PER_SCREEN) break;
        }
        return out;
    }

    /** Resource id if unique, else exact text, else accessibility label; null if none is unique. */
    static String bestLocator(UiNode n, UiHierarchy h) {
        if (n.resourceId() != null && h.count(new Locator("id", n.resourceId())) == 1) {
            return n.resourceId();
        }
        if (usableText(n.text()) && h.count(new Locator("text", n.text())) == 1) {
            return "text=" + n.text();
        }
        if (usableText(n.contentDesc()) && h.count(new Locator("accessibilityId", n.contentDesc())) == 1) {
            return "~" + n.contentDesc();
        }
        return null;
    }

    private static boolean usableText(String s) {
        return s != null && !s.isBlank() && s.length() <= 60 && s.indexOf('\n') < 0 && s.equals(s.trim())
                && s.indexOf('"') < 0;
    }

    /**
     * Elements worth tapping on a screen, in screen order: enabled, clickable, not a text field, not
     * a full-screen container, not something that leaves the app or buys something, and (below the
     * first screen) not something the previous screen already had.
     */
    List<Candidate> candidates(UiHierarchy h, UiHierarchy parent) {
        int[] screen = screenSize(h);
        long screenArea = (long) screen[0] * screen[1];
        Map<String, Candidate> out = new LinkedHashMap<>();
        Map<String, Integer> rank = new java.util.HashMap<>();
        List<int[]> unlabeledClickables = new ArrayList<>();
        for (UiNode n : h.nodes()) {
            if (!n.clickable() || !n.enabled() || !n.displayed() || n.isTextInput()) continue;
            int[] b = bounds(n.bounds());
            if (b != null && screenArea > 0 && area(b) * 2 > screenArea) continue; // full-screen containers
            String locator = bestLocator(n, h);
            if (locator == null) {
                if (b != null) unlabeledClickables.add(b);
                continue;
            }
            if (parent != null && !absent(locator, parent)) continue;
            if (skip(label(n), n.resourceIdLocalName())) continue;
            if (out.putIfAbsent(locator, new Candidate(locator, label(n))) == null) rank.put(locator, tapRank(n));
        }
        // A clickable row often has no text itself but contains a label: tapping the label taps the row.
        for (UiNode n : h.nodes()) {
            if (n.clickable() || !n.displayed() || !usableText(n.text())) continue;
            int[] b = bounds(n.bounds());
            if (b == null || unlabeledClickables.stream().noneMatch(p -> inside(b, p))) continue;
            String locator = bestLocator(n, h);
            if (locator == null || (parent != null && !absent(locator, parent))) continue;
            if (skip(n.text(), n.resourceIdLocalName())) continue;
            out.putIfAbsent(locator, new Candidate(locator, n.text()));
        }
        // Buttons usually lead somewhere and on/off controls rarely do: with a few taps per screen,
        // try buttons first and toggles last (screen order otherwise).
        List<Candidate> ordered = new ArrayList<>(out.values());
        ordered.sort(java.util.Comparator.comparingInt(c -> rank.getOrDefault(c.locator(), 1)));
        return ordered;
    }

    private static final Set<String> BUTTON_CLASSES = Set.of("Button", "ImageButton", "MaterialButton",
            "AppCompatButton", "AppCompatImageButton", "FloatingActionButton", "ExtendedFloatingActionButton");
    private static final Set<String> TOGGLE_CLASSES = Set.of("CheckBox", "Switch", "SwitchCompat",
            "SwitchMaterial", "RadioButton", "ToggleButton", "CheckedTextView", "SeekBar", "MaterialCheckBox",
            "MaterialRadioButton", "MaterialSwitch", "AppCompatCheckBox", "AppCompatRadioButton");

    /** 0 for buttons, 2 for checkboxes, switches and the like, 1 for anything else that is clickable. */
    private static int tapRank(UiNode n) {
        String cls = n.simpleClass();
        if (cls == null) return 1;
        if (BUTTON_CLASSES.contains(cls)) return 0;
        return TOGGLE_CLASSES.contains(cls) ? 2 : 1;
    }

    private boolean skip(String label, String idName) {
        String l = label != null ? label.toLowerCase(Locale.ROOT) : "";
        List<String> idTokens = idTokens(idName);
        String idJoined = String.join("", idTokens);
        for (String w : props.getSkipWords()) {
            String word = w.toLowerCase(Locale.ROOT).trim();
            if (word.isEmpty()) continue;
            if (containsWord(l, word)) return true;
            if (word.contains(" ")) {
                if (idJoined.contains(word.replace(" ", ""))) return true;
            } else if (idTokens.stream().anyMatch(t -> t.startsWith(word))) {
                return true;
            }
        }
        return isAd(idName);
    }

    private static boolean isAd(String idName) {
        if (idName == null) return false;
        String id = idName.toLowerCase(Locale.ROOT);
        return AD_ID_WORDS.stream().anyMatch(id::contains);
    }

    /** "btnRateApp" -> [btn, rate, app]; "more_games" -> [more, games]. */
    static List<String> idTokens(String idName) {
        if (idName == null || idName.isBlank()) return List.of();
        String spaced = idName.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("[_\\-.]+", " ");
        List<String> out = new ArrayList<>();
        for (String t : spaced.trim().split("\\s+")) {
            if (!t.isEmpty()) out.add(t.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static boolean containsWord(String haystack, String word) {
        if (haystack.isEmpty() || word.isEmpty()) return false;
        return Pattern.compile("(^|[^a-z])" + Pattern.quote(word) + "($|[^a-z])").matcher(haystack).find();
    }

    /** Text, else accessibility label, else a readable form of the id ("imgstart1" -> "start"). */
    static String label(UiNode n) {
        if (n.text() != null && !n.text().isBlank()) return n.text().trim();
        if (n.contentDesc() != null && !n.contentDesc().isBlank()) return n.contentDesc().trim();
        return prettyId(n.resourceIdLocalName());
    }

    static String prettyId(String idName) {
        if (idName == null || idName.isBlank()) return "element";
        String name = idName.replaceAll("\\d+$", "");
        for (String prefix : List.of("img_", "btn_", "iv_", "ib_", "tv_", "bt_", "img", "btn")) {
            if (name.toLowerCase(Locale.ROOT).startsWith(prefix) && name.length() - prefix.length() >= 3) {
                name = name.substring(prefix.length());
                break;
            }
        }
        String pretty = String.join(" ", idTokens(name));
        return pretty.isBlank() ? idName : pretty;
    }

    static String transientActivity(String activity) {
        return TransientScreens.name(activity);
    }

    private static boolean absent(String locator, UiHierarchy h) {
        return h.count(Locator.parse(locator)) == 0;
    }

    /** "Main Menu" for ".ui.MainMenuActivity"; for a screen in the same activity, a heading on it. */
    static String title(Screen screen, Screen from, UiHierarchy fromHierarchy, String tappedLabel) {
        String fromActivity = humanize(screen.getActivity());
        boolean sameActivity = from != null && from.getActivity() != null
                && from.getActivity().equals(screen.getActivity());
        if (fromActivity != null && !sameActivity) {
            return fromActivity;
        }
        for (Element el : screen.getElements()) {
            if (fromHierarchy != null && !absent(el.getLocator(), fromHierarchy)) continue;
            if (!el.isClickable() && !el.isEditable() && el.getText() != null
                    && el.getText().trim().length() <= 30 && !el.getText().matches(".*\\d.*")) {
                return el.getText().trim();
            }
        }
        if (from == null) {
            return fromActivity != null ? fromActivity : "First screen";
        }
        return tappedLabel != null ? from.getTitle() + " after '" + tappedLabel + "'" : "Screen " + screen.getKey();
    }

    static String humanize(String activity) {
        if (activity == null || activity.isBlank()) return null;
        String name = activity.substring(activity.lastIndexOf('.') + 1);
        int dollar = name.indexOf('$');
        if (dollar >= 0) name = name.substring(0, dollar);
        name = name.replaceAll("Activity$", "");
        if (name.isBlank()) return null;
        String spaced = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1 $2").replace('_', ' ').trim();
        return spaced.isEmpty() ? null : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    static int[] bounds(String s) {
        if (s == null) return null;
        Matcher m = BOUNDS.matcher(s);
        if (!m.matches()) return null;
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))};
    }

    private static long area(int[] b) {
        return (long) Math.max(0, b[2] - b[0]) * Math.max(0, b[3] - b[1]);
    }

    private static boolean inside(int[] inner, int[] outer) {
        return inner[0] >= outer[0] && inner[1] >= outer[1] && inner[2] <= outer[2] && inner[3] <= outer[3];
    }

    private static int[] screenSize(UiHierarchy h) {
        int w = 0, ht = 0;
        for (UiNode n : h.nodes()) {
            int[] b = bounds(n.bounds());
            if (b != null) {
                w = Math.max(w, b[2]);
                ht = Math.max(ht, b[3]);
            }
        }
        return new int[]{w, ht};
    }

    // ---- signatures ------------------------------------------------------------------------

    /** Everything visible, for "has the screen stopped changing". */
    static String settleSignature(UiHierarchy h) {
        StringBuilder sb = new StringBuilder();
        for (UiNode n : h.nodes()) {
            if (!n.displayed()) continue;
            sb.append(n.className()).append('|').append(n.resourceId()).append('|').append(n.text())
                    .append('|').append(n.contentDesc()).append('|').append(n.bounds()).append('\n');
        }
        return sb.toString();
    }

    /** Controls only (ids, labels, clickable texts), for "is this the same screen". Ads are ignored. */
    static String screenSignature(UiHierarchy h) {
        Set<String> parts = new TreeSet<>();
        for (UiNode n : h.nodes()) {
            if (!n.displayed() || isAd(n.resourceIdLocalName())) continue;
            if (n.resourceId() == null && n.contentDesc() == null && !(n.clickable() && n.text() != null)) continue;
            parts.add(n.simpleClass() + "|" + n.resourceId() + "|" + n.contentDesc()
                    + "|" + (n.clickable() ? n.text() : ""));
        }
        return String.join("\n", parts);
    }

    private static boolean same(Snapshot a, Snapshot b) {
        return a != null && b != null && a.screenSignature().equals(b.screenSignature());
    }

    /** The same screen, possibly with a toggle flipped or a text changed since it was recorded. */
    static boolean matches(Snapshot a, Snapshot b) {
        return same(a, b) || sameScreenNewState(a, b);
    }

    /**
     * Same activity and only a few controls differ: at most four changed, and more in common than
     * changed. That is a toggle swapping one image for another, two names swapped or a box ticked,
     * not a different screen.
     */
    static boolean sameScreenNewState(Snapshot a, Snapshot b) {
        if (!sameActivity(a, b)) return false;
        Set<String> x = parts(a);
        Set<String> y = parts(b);
        int common = common(x, y);
        int changed = x.size() + y.size() - 2 * common;
        return common >= 3 && changed <= 4 && common >= changed;
    }

    /**
     * Whether {@code cur} is the recorded screen {@code target} for the purpose of tapping
     * {@code next} on it: the same screen in any state, or (after several toggles were flipped) the
     * same activity with controls in common that still shows {@code next}.
     */
    static boolean isAt(Snapshot cur, Snapshot target, String next) {
        if (matches(cur, target)) return true;
        if (next == null || !sameActivity(cur, target) || absent(next, cur.hierarchy())) return false;
        return common(parts(cur), parts(target)) >= 2;
    }

    private static boolean sameActivity(Snapshot a, Snapshot b) {
        return a != null && b != null && a.activity() != null && a.activity().equals(b.activity());
    }

    private static Set<String> parts(Snapshot s) {
        Set<String> out = new HashSet<>(List.of(s.screenSignature().split("\n")));
        out.remove("");
        return out;
    }

    private static int common(Set<String> x, Set<String> y) {
        int n = 0;
        for (String part : x) {
            if (y.contains(part)) n++;
        }
        return n;
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static Transition transition(String from, Candidate c, String to, String outcome) {
        return Transition.builder()
                .fromScreen(from)
                .locator(c.locator())
                .label(c.label())
                .toScreen(to)
                .outcome(outcome)
                .build();
    }

    private String save(AppExploration exp, String type, String filename, byte[] content, String mime) {
        if (artifacts == null) return null;
        try {
            return artifacts.save(exp.getProjectId(), "explore-" + exp.getId(), type, filename, content, mime);
        } catch (Exception e) {
            log.debug("Could not store {} for exploration {}: {}", filename, exp.getId(), e.getMessage());
            return null;
        }
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    static String describe(Throwable e) {
        String msg = e.getMessage();
        if (msg == null) return e.getClass().getSimpleName();
        int nl = msg.indexOf('\n');
        return e.getClass().getSimpleName() + ": " + (nl > 0 ? msg.substring(0, nl) : msg);
    }
}
