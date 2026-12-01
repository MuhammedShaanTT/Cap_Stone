package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestRun.StepResult;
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
import java.util.List;
import java.util.Map;

/**
 * Executes a structured test case on an Android device/emulator through Appium (UiAutomator2).
 *
 * <p>Steps run in order; the first failure stops the run, a screenshot is captured, and the
 * remaining steps are reported as SKIPPED.
 */
public class AppiumTestExecutor implements TestExecutor {

    private static final Logger log = LoggerFactory.getLogger(AppiumTestExecutor.class);

    private final AppiumDriverFactory driverFactory;
    private final AppiumProperties props;

    public AppiumTestExecutor(AppiumDriverFactory driverFactory, AppiumProperties props) {
        this.driverFactory = driverFactory;
        this.props = props;
    }

    @Override
    public String name() {
        return "appium-uiautomator2";
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        RunLog runLog = request.log();
        List<TestCase.TestStep> steps = request.testCase().getSteps().stream()
                .sorted(Comparator.comparingInt(TestCase.TestStep::getOrder))
                .toList();
        List<StepResult> results = new ArrayList<>();

        // Validate every step before touching a device, so a broken definition costs nothing.
        List<StepSpec> specs = new ArrayList<>();
        try {
            for (TestCase.TestStep step : steps) {
                specs.add(StepSpec.from(step));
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
        try {
            WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(props.getElementTimeoutSeconds()));
            for (int i = 0; i < specs.size(); i++) {
                StepSpec spec = specs.get(i);
                long start = System.currentTimeMillis();
                runLog.info("Step " + spec.order() + ": " + spec.action()
                        + (spec.locator() != null ? " " + spec.locator() : "")
                        + (spec.value() != null && !"TYPE".equals(spec.action()) ? " value=" + spec.value() : "")
                        + (spec.description() != null ? " — " + spec.description() : ""));
                try {
                    runStep(driver, wait, spec);
                    results.add(stepResult(spec, "PASSED", System.currentTimeMillis() - start, null));
                } catch (RuntimeException | AssertionError e) {
                    String errorType = classify(e, driver, request);
                    String msg = "Step " + spec.order() + " (" + spec.action() + ") failed: " + describe(e);
                    runLog.error(msg + " [" + errorType + "]");
                    results.add(stepResult(spec, "FAILED", System.currentTimeMillis() - start, msg));
                    for (StepSpec rest : specs.subList(i + 1, specs.size())) {
                        results.add(stepResult(rest, "SKIPPED", 0L, null));
                    }
                    return new ExecutionResult(ErrorTypes.runStatusFor(errorType), errorType, msg,
                            results, environment, screenshot(driver, runLog));
                }
            }
            runLog.info("All " + specs.size() + " steps passed");
            return ExecutionResult.passed(results, environment);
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
