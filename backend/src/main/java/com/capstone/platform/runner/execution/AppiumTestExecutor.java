package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.model.TestRun.StepResult;
import com.capstone.platform.runner.healing.HealingEvent;
import com.capstone.platform.runner.healing.HealingEvent.CandidateTrial;
import com.capstone.platform.runner.healing.HealingProperties;
import com.capstone.platform.runner.healing.LocatorCandidate;
import com.capstone.platform.runner.healing.LocatorRanker;
import com.capstone.platform.runner.healing.UiHierarchy;
import io.appium.java_client.AppiumBy;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.nativekey.AndroidKey;
import io.appium.java_client.android.nativekey.KeyEvent;
import io.appium.java_client.appmanagement.ApplicationState;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.SessionNotCreatedException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.PointerInput;
import org.openqa.selenium.interactions.Sequence;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Executes a structured test case on an Android device/emulator through Appium (UiAutomator2).
 *
 * <p>Steps run in order; the first failure stops the run, a screenshot is captured, and the
 * remaining steps are reported as SKIPPED.
 *
 * <p>Self-healing: when a step fails because its locator matches nothing (and the app is still
 * running), the executor reads the screen's UI hierarchy, ranks replacement elements with
 * {@link LocatorRanker}, and tries the most confident ones in the same session. If one makes the
 * step pass, the step is reported as HEALED and the run continues; later steps that use the same
 * broken locator reuse the repair. Every attempt is returned as a {@link HealingEvent} so the
 * processor can keep an audit record and queue a clean verification run.
 */
public class AppiumTestExecutor implements TestExecutor {

    private static final Logger log = LoggerFactory.getLogger(AppiumTestExecutor.class);

    private final AppiumDriverFactory driverFactory;
    private final AppiumProperties props;
    private final HealingProperties healing;
    private final LocatorRanker ranker;

    public AppiumTestExecutor(AppiumDriverFactory driverFactory, AppiumProperties props) {
        this(driverFactory, props, new HealingProperties());
    }

    public AppiumTestExecutor(AppiumDriverFactory driverFactory, AppiumProperties props, HealingProperties healing) {
        this.driverFactory = driverFactory;
        this.props = props;
        this.healing = healing;
        this.ranker = new LocatorRanker(healing.getMaxCandidates());
    }

    @Override
    public String name() {
        return "appium-uiautomator2";
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        RunLog runLog = request.log();
        List<TestCase.TestStep> steps = request.steps();
        List<StepResult> results = new ArrayList<>();

        // Validate every step before touching a device, so a broken definition costs nothing.
        List<StepSpec> specs = new ArrayList<>();
        Map<Integer, Locator> overrides = new HashMap<>();
        try {
            List<TestRun.LocatorOverride> requested = request.testRun() != null
                    && request.testRun().getLocatorOverrides() != null
                    ? request.testRun().getLocatorOverrides() : List.of();
            for (TestRun.LocatorOverride o : requested) {
                overrides.put(o.getOrder(), Locator.parse(o.getTarget()));
            }
            for (TestCase.TestStep step : steps) {
                StepSpec spec = StepSpec.from(step);
                Locator override = overrides.get(spec.order());
                if (override != null && spec.locator() != null) {
                    runLog.info("Step " + spec.order() + ": verifying healed locator " + override
                            + " in place of " + spec.locator());
                    spec = spec.withLocator(override);
                }
                specs.add(spec);
            }
        } catch (StepFailure f) {
            runLog.error(f.getMessage());
            return new ExecutionResult("ERROR", f.getErrorType(), f.getMessage(), List.of(), null, null);
        }
        if (specs.isEmpty()) {
            String msg = "Test case has no steps";
            runLog.error(msg);
            return new ExecutionResult("ERROR", ErrorTypes.INVALID_STEP, msg, List.of(), null, null);
        }

        AndroidDriver driver;
        runLog.info("Opening Appium session at " + props.getServerUrl()
                + (request.apkPath() != null ? " with APK " + request.apkPath()
                : " for installed package " + request.appVersion().getPackageName()));
        try {
            driver = driverFactory.create(request);
        } catch (StepFailure f) {
            runLog.error(f.getMessage());
            return new ExecutionResult("ERROR", f.getErrorType(), f.getMessage(), skipAll(specs), null, null);
        } catch (SessionNotCreatedException e) {
            String msg = connectionRefused(e)
                    ? "Appium server not reachable at " + props.getServerUrl() + " (is `appium` running?)"
                    : "Appium could not start a session: " + firstLine(e.getMessage());
            runLog.error(msg);
            return new ExecutionResult("ERROR", ErrorTypes.ENVIRONMENT, msg, skipAll(specs), null, null);
        } catch (RuntimeException e) {
            String msg = "Appium server not reachable at " + props.getServerUrl() + ": " + firstLine(e.getMessage());
            runLog.error(msg);
            return new ExecutionResult("ERROR", ErrorTypes.ENVIRONMENT, msg, skipAll(specs), null, null);
        }

        String environment = describeDevice(driver);
        runLog.info("Session " + driver.getSessionId() + " on " + environment);
        boolean healingAllowed = healing.isEnabled() && request.allowHealing();
        List<HealingEvent> healingEvents = new ArrayList<>();
        Map<Locator, Locator> healedLocators = new HashMap<>();
        Set<Locator> brokenAndUnhealed = new HashSet<>();
        try {
            WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(props.getElementTimeoutSeconds()));
            Locator lastClicked = null;
            for (int i = 0; i < specs.size(); i++) {
                StepSpec spec = specs.get(i);
                String passStatus = "PASSED";
                String passNote = overrides.containsKey(spec.order()) && spec.locator() != null
                        ? "verifying healed locator" : null;
                Locator reuse = spec.locator() != null ? healedLocators.get(spec.locator()) : null;
                if (reuse != null) {
                    healingEvents.add(HealingEvent.reused(spec.order(), spec.action(), spec.locator(), reuse));
                    passStatus = "HEALED";
                    passNote = "Reused healed locator " + reuse + " (was " + spec.locator() + ")";
                    runLog.info("Step " + spec.order() + ": " + passNote);
                    spec = spec.withLocator(reuse);
                }
                waitOutTransientScreen(driver, runLog);
                long start = System.currentTimeMillis();
                runLog.info("Step " + spec.order() + ": " + spec.action()
                        + (spec.locator() != null ? " " + spec.locator() : "")
                        + (spec.value() != null && !"TYPE".equals(spec.action()) ? " value=" + spec.value() : "")
                        + (spec.description() != null ? " — " + spec.description() : ""));
                Throwable failure = null;
                try {
                    runStep(driver, wait, spec);
                } catch (RuntimeException | AssertionError first) {
                    failure = first;
                    // Something may have covered the app while the step waited: Android's "not
                    // responding" dialog or a promo/ad screen. Clear it and try the step once more.
                    boolean retry = closeNotRespondingDialog(driver, runLog) || waitOutTransientScreen(driver, runLog);
                    if (!retry && tapAgainIfItDidNotTakeEffect(driver, spec, lastClicked, first, runLog)) {
                        retry = true;
                        String tappedAgain = "The tap on " + lastClicked
                                + " in the step before didn't take effect, so it was tapped again";
                        passNote = passNote == null ? tappedAgain : passNote + "; " + tappedAgain;
                    }
                    if (retry) {
                        try {
                            runStep(driver, wait, spec);
                            failure = null;
                        } catch (RuntimeException | AssertionError again) {
                            failure = again;
                        }
                    }
                }
                if (failure == null) {
                    results.add(stepResult(spec, passStatus, System.currentTimeMillis() - start, passNote));
                    lastClicked = "CLICK".equals(spec.action()) ? spec.locator() : null;
                    continue;
                }
                lastClicked = null;
                {
                    Throwable e = failure;
                    String errorType = classify(e, driver, request);
                    if (healingAllowed && reuse == null && ErrorTypes.LOCATOR_NOT_FOUND.equals(errorType)
                            && spec.locator() != null && !brokenAndUnhealed.contains(spec.locator())) {
                        HealingEvent event = heal(driver, spec, runLog);
                        healingEvents.add(event);
                        if (event.healed()) {
                            healedLocators.put(spec.locator(), event.healedLocator());
                            CandidateTrial chosen = event.chosen();
                            String note = String.format(Locale.ROOT, "Healed: %s -> %s (confidence %.2f)",
                                    spec.locator(), event.healedLocator(), chosen != null ? chosen.confidence() : 0);
                            results.add(stepResult(spec.withLocator(event.healedLocator()), "HEALED",
                                    System.currentTimeMillis() - start, note));
                            continue;
                        }
                        brokenAndUnhealed.add(spec.locator());
                    }
                    String msg = "Step " + spec.order() + " (" + spec.action() + ") failed: " + describe(e);
                    runLog.error(msg + " [" + errorType + "]");
                    results.add(stepResult(spec, "FAILED", System.currentTimeMillis() - start, msg));
                    for (StepSpec rest : specs.subList(i + 1, specs.size())) {
                        results.add(stepResult(rest, "SKIPPED", 0L, null));
                    }
                    return new ExecutionResult(ErrorTypes.runStatusFor(errorType), errorType, msg,
                            results, environment, screenshot(driver, runLog), healingEvents, quietPageSource(driver));
                }
            }
            long healed = results.stream().filter(r -> "HEALED".equals(r.getStatus())).count();
            runLog.info("All " + specs.size() + " steps passed"
                    + (healed > 0 ? " (" + healed + " after self-healing)" : ""));
            return ExecutionResult.passed(results, environment, healingEvents);
        } finally {
            try {
                driver.quit();
            } catch (RuntimeException e) {
                log.debug("Ignoring error while closing Appium session: {}", e.getMessage());
            }
        }
    }

    private void runStep(AndroidDriver driver, WebDriverWait wait, StepSpec spec) {
        try {
            doStep(driver, wait, spec);
        } catch (TimeoutException e) {
            // Selenium's visibility/clickable conditions swallow NoSuchElementException, so a
            // timeout alone does not say whether the element was missing or just not ready.
            if (spec.locator() != null && elementAbsent(driver, spec)) {
                throw new StepFailure(ErrorTypes.LOCATOR_NOT_FOUND, "no element matches " + spec.locator()
                        + " after " + props.getElementTimeoutSeconds() + "s");
            }
            throw e;
        }
    }

    /**
     * Ranks replacement elements from the current screen and tries the best ones in this session.
     * A trial is the step itself with the candidate locator, so "passed" means the step really
     * did its job (clicked, typed, or found the expected text), not just that an element exists.
     */
    HealingEvent heal(AndroidDriver driver, StepSpec spec, RunLog runLog) {
        String source;
        try {
            source = driver.getPageSource();
        } catch (RuntimeException e) {
            String note = "Could not read the page source: " + firstLine(e.getMessage());
            runLog.error("Self-healing skipped for step " + spec.order() + ": " + note);
            return new HealingEvent(spec.order(), spec.action(), spec.locator(), null, List.of(), false, null, null, note);
        }
        byte[] shot = quietScreenshot(driver);
        UiHierarchy screen;
        try {
            screen = UiHierarchy.parse(source);
        } catch (IllegalArgumentException e) {
            runLog.error("Self-healing skipped for step " + spec.order() + ": " + e.getMessage());
            return new HealingEvent(spec.order(), spec.action(), spec.locator(), null, List.of(), false,
                    source, shot, e.getMessage());
        }
        List<LocatorCandidate> ranked = ranker.rank(spec, screen);
        runLog.info("Self-healing step " + spec.order() + ": " + screen.nodes().size() + " elements on screen, "
                + ranked.size() + " candidate(s) for " + spec.locator());
        if (ranked.isEmpty()) {
            return new HealingEvent(spec.order(), spec.action(), spec.locator(), null, List.of(), false, source, shot,
                    "No element on the screen resembles the old locator");
        }

        WebDriverWait shortWait = new WebDriverWait(driver, Duration.ofSeconds(healing.getCandidateTimeoutSeconds()));
        List<CandidateTrial> trials = new ArrayList<>();
        Locator healed = null;
        int attempts = 0;
        for (LocatorCandidate c : ranked) {
            String element = c.node().describe();
            if (healed != null) {
                trials.add(new CandidateTrial(c.locator(), c.confidence(), c.rationale(), element, "NOT_TRIED",
                        "a higher-ranked candidate already passed"));
                continue;
            }
            if (c.confidence() < healing.getMinConfidence()) {
                trials.add(new CandidateTrial(c.locator(), c.confidence(), c.rationale(), element, "NOT_TRIED",
                        "below the minimum confidence " + healing.getMinConfidence()));
                continue;
            }
            if (attempts >= healing.getMaxAttempts()) {
                trials.add(new CandidateTrial(c.locator(), c.confidence(), c.rationale(), element, "NOT_TRIED",
                        "attempt limit reached"));
                continue;
            }
            attempts++;
            try {
                doStep(driver, shortWait, spec.withLocator(c.locator()));
                healed = c.locator();
                trials.add(new CandidateTrial(c.locator(), c.confidence(), c.rationale(), element, "PASSED", null));
                runLog.info(String.format(Locale.ROOT, "  candidate %s (confidence %.2f) PASSED", c.locator(), c.confidence()));
            } catch (RuntimeException | AssertionError e) {
                trials.add(new CandidateTrial(c.locator(), c.confidence(), c.rationale(), element, "FAILED", describe(e)));
                runLog.info(String.format(Locale.ROOT, "  candidate %s (confidence %.2f) failed: %s",
                        c.locator(), c.confidence(), describe(e)));
            }
        }
        String note = healed != null ? null : attempts == 0
                ? "No candidate reached the minimum confidence " + healing.getMinConfidence()
                : "None of the " + attempts + " candidate(s) tried made the step pass";
        if (note != null) {
            runLog.info("  " + note);
        }
        return new HealingEvent(spec.order(), spec.action(), spec.locator(), healed, trials, false, source, shot, note);
    }

    private static byte[] quietScreenshot(AndroidDriver driver) {
        try {
            return driver.getScreenshotAs(OutputType.BYTES);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean elementAbsent(AndroidDriver driver, StepSpec spec) {
        try {
            List<WebElement> found = driver.findElements(spec.locator().toBy());
            return found == null || found.isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void doStep(AndroidDriver driver, WebDriverWait wait, StepSpec spec) {
        switch (spec.action()) {
            case "CLICK" -> wait.until(ExpectedConditions.elementToBeClickable(spec.locator().toBy())).click();
            case "TYPE" -> {
                WebElement el = wait.until(ExpectedConditions.visibilityOfElementLocated(spec.locator().toBy()));
                el.clear();
                el.sendKeys(spec.value());
            }
            case "ASSERT" -> {
                WebElement el = wait.until(ExpectedConditions.visibilityOfElementLocated(spec.locator().toBy()));
                if (spec.value() != null) {
                    String actual = el.getText();
                    if (!spec.value().equals(actual)) {
                        throw StepFailure.assertion("expected text '" + spec.value() + "' but was '" + actual + "'");
                    }
                }
            }
            case "WAIT" -> {
                if (spec.locator() != null) {
                    wait.until(ExpectedConditions.visibilityOfElementLocated(spec.locator().toBy()));
                } else {
                    sleep(spec.waitMs());
                }
            }
            case "SWIPE" -> swipe(driver, spec.value());
            case "BACK" -> driver.pressKey(new KeyEvent(AndroidKey.BACK));
            default -> throw StepFailure.invalidStep("Unsupported action " + spec.action());
        }
    }

    private void swipe(AndroidDriver driver, String direction) {
        Dimension size = driver.manage().window().getSize();
        int cx = size.width / 2, cy = size.height / 2;
        int dx = (int) (size.width * 0.35), dy = (int) (size.height * 0.3);
        // Direction is the way content moves: swipe UP drags the finger from bottom to top.
        int[] from, to;
        switch (direction) {
            case "UP" -> { from = new int[]{cx, cy + dy}; to = new int[]{cx, cy - dy}; }
            case "DOWN" -> { from = new int[]{cx, cy - dy}; to = new int[]{cx, cy + dy}; }
            case "LEFT" -> { from = new int[]{cx + dx, cy}; to = new int[]{cx - dx, cy}; }
            default -> { from = new int[]{cx - dx, cy}; to = new int[]{cx + dx, cy}; }
        }
        PointerInput finger = new PointerInput(PointerInput.Kind.TOUCH, "finger");
        Sequence seq = new Sequence(finger, 0)
                .addAction(finger.createPointerMove(Duration.ZERO, PointerInput.Origin.viewport(), from[0], from[1]))
                .addAction(finger.createPointerDown(PointerInput.MouseButton.LEFT.asArg()))
                .addAction(finger.createPointerMove(Duration.ofMillis(400), PointerInput.Origin.viewport(), to[0], to[1]))
                .addAction(finger.createPointerUp(PointerInput.MouseButton.LEFT.asArg()));
        driver.perform(List.of(seq));
    }

    /** Maps an exception from a step to a TestRun error type. */
    String classify(Throwable e, AndroidDriver driver, ExecutionRequest request) {
        if (e instanceof AssertionError) {
            return ErrorTypes.ASSERTION_FAILED;
        }
        if (e instanceof StepFailure f && !ErrorTypes.LOCATOR_NOT_FOUND.equals(f.getErrorType())) {
            return f.getErrorType();
        }
        // A missing element or driver error is often the app having died underneath the test.
        if (appNotRunning(driver, request)) {
            return ErrorTypes.CRASH;
        }
        if (e instanceof StepFailure f) {
            return f.getErrorType();
        }
        if (e instanceof TimeoutException t) {
            return t.getCause() instanceof NoSuchElementException ? ErrorTypes.LOCATOR_NOT_FOUND : ErrorTypes.TIMEOUT;
        }
        if (e instanceof NoSuchElementException) {
            return ErrorTypes.LOCATOR_NOT_FOUND;
        }
        if (e instanceof NoSuchSessionException) {
            return ErrorTypes.ENVIRONMENT;
        }
        if (e instanceof WebDriverException) {
            return ErrorTypes.CRASH;
        }
        return ErrorTypes.ENVIRONMENT;
    }

    private boolean appNotRunning(AndroidDriver driver, ExecutionRequest request) {
        String pkg = request.appVersion().getPackageName();
        if (pkg == null || pkg.isBlank()) {
            return false;
        }
        try {
            ApplicationState state = driver.queryAppState(pkg);
            return state == ApplicationState.NOT_RUNNING || state == ApplicationState.NOT_INSTALLED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * If a splash, promo or ad screen is in front, waits (up to {@code transient-timeout-seconds})
     * for it to close by itself, pressing back once if it stays more than half that time (an ad
     * from an ad SDK after 10 s, since those rarely close by themselves).
     *
     * @return true if such a screen was showing
     */
    boolean waitOutTransientScreen(AndroidDriver driver, RunLog runLog) {
        String activity = currentActivity(driver);
        String name = TransientScreens.name(activity);
        if (name == null) {
            return false;
        }
        long timeoutMs = props.getTransientTimeoutSeconds() * 1000;
        long backAfterMs = TransientScreens.isAd(activity) ? Math.min(10_000, timeoutMs / 2) : timeoutMs / 2;
        long started = System.currentTimeMillis();
        runLog.info("Waiting for " + name + " to close");
        boolean pressedBack = false;
        while (System.currentTimeMillis() - started < timeoutMs) {
            sleep(1000);
            String now = TransientScreens.name(currentActivity(driver));
            if (now == null) {
                runLog.info(name + " closed after " + (System.currentTimeMillis() - started) / 1000 + "s");
                sleep(500);
                return true;
            }
            if (!pressedBack && System.currentTimeMillis() - started > backAfterMs) {
                runLog.info(name + " is still open; pressing back");
                pressedBack = true;
                try {
                    driver.pressKey(new KeyEvent(AndroidKey.BACK));
                } catch (RuntimeException ignored) {
                    // keep waiting
                }
            }
        }
        runLog.info(name + " did not close within " + timeoutMs / 1000 + "s");
        return true;
    }

    private static String currentActivity(AndroidDriver driver) {
        try {
            Object a = driver.executeScript("mobile: getCurrentActivity");
            return a != null ? a.toString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * A busy emulator sometimes drops a tap: the step clicked, but the screen never changed, so
     * the next step waits in vain for the screen the tap should have opened. When a WAIT for an
     * element fails right after a click and the clicked element is still on the screen, taps it
     * once more.
     *
     * @return true if it tapped again (the caller then retries the step)
     */
    boolean tapAgainIfItDidNotTakeEffect(AndroidDriver driver, StepSpec spec, Locator lastClicked, Throwable failure,
                                         RunLog runLog) {
        if (lastClicked == null || !"WAIT".equals(spec.action()) || spec.locator() == null) return false;
        boolean notFound = failure instanceof TimeoutException || failure instanceof NoSuchElementException
                || (failure instanceof StepFailure f && ErrorTypes.LOCATOR_NOT_FOUND.equals(f.getErrorType()));
        if (!notFound) return false;
        try {
            List<WebElement> still = driver.findElements(lastClicked.toBy());
            if (still == null || still.isEmpty() || !still.get(0).isDisplayed()) return false;
            runLog.info("The tap on " + lastClicked + " didn't take effect (it is still on the screen); tapping it again");
            still.get(0).click();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Presses Wait on Android's "... isn't responding" dialog if it is showing. */
    boolean closeNotRespondingDialog(AndroidDriver driver, RunLog runLog) {
        try {
            List<WebElement> wait = driver.findElements(AppiumBy.id(TransientScreens.ANR_WAIT_BUTTON));
            if (wait == null || wait.isEmpty()) {
                return false;
            }
            wait.get(0).click();
            runLog.info("Closed Android's \"isn't responding\" dialog (pressed Wait)");
            sleep(1000);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String quietPageSource(AndroidDriver driver) {
        try {
            return driver.getPageSource();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private byte[] screenshot(AndroidDriver driver, RunLog runLog) {
        try {
            return driver.getScreenshotAs(OutputType.BYTES);
        } catch (RuntimeException e) {
            runLog.error("Could not capture failure screenshot: " + firstLine(e.getMessage()));
            return null;
        }
    }

    private String describeDevice(AndroidDriver driver) {
        try {
            Map<String, Object> caps = driver.getCapabilities().asMap();
            Object model = caps.getOrDefault("deviceModel", caps.get("appium:deviceModel"));
            Object version = caps.getOrDefault("platformVersion", caps.get("appium:platformVersion"));
            Object udid = caps.getOrDefault("deviceUDID", caps.get("appium:deviceUDID"));
            StringBuilder sb = new StringBuilder(model != null ? model.toString() : props.getDeviceName());
            if (version != null) sb.append(" Android ").append(version);
            if (udid != null) sb.append(" (").append(udid).append(')');
            return sb.toString();
        } catch (RuntimeException e) {
            return props.getDeviceName();
        }
    }

    private static List<StepResult> skipAll(List<StepSpec> specs) {
        return specs.stream().map(s -> stepResult(s, "SKIPPED", 0L, null)).toList();
    }

    static StepResult stepResult(StepSpec spec, String status, Long durationMs, String message) {
        return StepResult.builder()
                .order(spec.order())
                .action(spec.action())
                .target(spec.locator() != null ? spec.locator().toString() : null)
                .status(status)
                .durationMs(durationMs)
                .message(message)
                .build();
    }

    private static boolean connectionRefused(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Throwable e) {
        if (e instanceof StepFailure) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName() + ": " + firstLine(e.getMessage());
    }

    private static String firstLine(String s) {
        if (s == null) return "(no message)";
        int nl = s.indexOf('\n');
        return nl > 0 ? s.substring(0, nl) : s;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StepFailure(ErrorTypes.ENVIRONMENT, "Interrupted while waiting");
        }
    }
}
