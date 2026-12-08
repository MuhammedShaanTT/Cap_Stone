package com.capstone.platform.runner.execution;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.model.TestRun.StepResult;
import com.capstone.platform.runner.healing.HealingEvent;
import com.capstone.platform.runner.healing.HealingProperties;
import com.capstone.platform.runner.healing.LocatorRankerTest;
import io.appium.java_client.AppiumBy;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.appmanagement.ApplicationState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.SessionNotCreatedException;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AppiumTestExecutorTest {

    private AndroidDriver driver;
    private AppiumProperties props;
    private AppVersion appVersion;

    @BeforeEach
    void setUp() {
        driver = mock(AndroidDriver.class);
        props = new AppiumProperties();
        props.setElementTimeoutSeconds(1);
        appVersion = AppVersion.builder().id("v1").projectId("p1").version("1.0.0")
                .packageName("com.example.calculator").build();
    }

    private ExecutionRequest request(TestStep... steps) {
        TestCase tc = TestCase.builder().id("tc1").name("t").steps(List.of(steps)).build();
        return new ExecutionRequest(TestRun.builder().id("r1").build(), tc, appVersion, null, new RunLog());
    }

    private static TestStep step(int order, String action, String target, String value) {
        return TestStep.builder().order(order).action(action).target(target).value(value).build();
    }

    private WebElement element(String text) {
        WebElement el = mock(WebElement.class);
        when(el.isDisplayed()).thenReturn(true);
        when(el.isEnabled()).thenReturn(true);
        when(el.getText()).thenReturn(text);
        return el;
    }

    @Test
    void passesWhenEveryStepSucceeds() {
        WebElement input = element("");
        WebElement button = element("Login");
        WebElement title = element("Dashboard");
        when(driver.findElement(AppiumBy.id("email_input"))).thenReturn(input);
        when(driver.findElement(AppiumBy.id("login_btn"))).thenReturn(button);
        when(driver.findElement(AppiumBy.accessibilityId("title"))).thenReturn(title);

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(2, "CLICK", "login_btn", null),
                step(1, "TYPE", "email_input", "admin@example.com"),
                step(3, "ASSERT", "~title", "Dashboard")));

        assertEquals("PASSED", result.status());
        assertNull(result.errorType());
        assertEquals(List.of(1, 2, 3), result.stepResults().stream().map(StepResult::getOrder).toList());
        assertTrue(result.stepResults().stream().allMatch(s -> "PASSED".equals(s.getStatus())));
        verify(input).sendKeys("admin@example.com");
        verify(button).click();
        verify(driver).quit();
    }

    @Test
    void missingElementFailsWithLocatorNotFoundAndSkipsTheRest() {
        when(driver.findElement(any())).thenThrow(new NoSuchElementException("no such element"));
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.RUNNING_IN_FOREGROUND);
        when(driver.getScreenshotAs(OutputType.BYTES)).thenReturn(new byte[]{1, 2, 3});

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(1, "CLICK", "btn_5", null),
                step(2, "CLICK", "btn_plus", null)));

        assertEquals("FAILED", result.status());
        assertEquals(ErrorTypes.LOCATOR_NOT_FOUND, result.errorType());
        assertTrue(result.errorMessage().contains("no element matches id=btn_5"), result.errorMessage());
        assertEquals("FAILED", result.stepResults().get(0).getStatus());
        assertEquals("SKIPPED", result.stepResults().get(1).getStatus());
        assertArrayEquals(new byte[]{1, 2, 3}, result.screenshot());
        verify(driver).quit();
    }

    @Test
    void textMismatchFailsWithAssertionFailed() {
        WebElement display = element("7");
        when(driver.findElement(AppiumBy.id("result"))).thenReturn(display);

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(1, "ASSERT", "result", "8")));

        assertEquals("FAILED", result.status());
        assertEquals(ErrorTypes.ASSERTION_FAILED, result.errorType());
        assertTrue(result.errorMessage().contains("expected text '8' but was '7'"));
    }

    @Test
    void appThatStoppedRunningIsReportedAsCrash() {
        when(driver.findElement(any())).thenThrow(new WebDriverException("instrumentation process is not running"));
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.NOT_RUNNING);

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(1, "CLICK", "btn_divide", null)));

        assertEquals("FAILED", result.status());
        assertEquals(ErrorTypes.CRASH, result.errorType());
    }

    @Test
    void elementPresentButNeverVisibleIsATimeout() {
        WebElement hidden = mock(WebElement.class);
        when(hidden.isDisplayed()).thenReturn(false);
        when(driver.findElement(AppiumBy.id("spinner_done"))).thenReturn(hidden);
        when(driver.findElements(AppiumBy.id("spinner_done"))).thenReturn(List.of(hidden));

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(1, "WAIT", "spinner_done", null)));

        assertEquals("FAILED", result.status());
        assertEquals(ErrorTypes.TIMEOUT, result.errorType());
    }

    @Test
    void unreachableAppiumServerIsAnEnvironmentError() {
        AppiumDriverFactory failing = r -> { throw new SessionNotCreatedException("Could not start a new session"); };

        ExecutionResult result = new AppiumTestExecutor(failing, props).execute(request(
                step(1, "CLICK", "btn_5", null)));

        assertEquals("ERROR", result.status());
        assertEquals(ErrorTypes.ENVIRONMENT, result.errorType());
        assertEquals("SKIPPED", result.stepResults().get(0).getStatus());
    }

    @Test
    void invalidStepIsRejectedBeforeOpeningASession() {
        AppiumDriverFactory factory = mock(AppiumDriverFactory.class);

        ExecutionResult result = new AppiumTestExecutor(factory, props).execute(request(
                step(1, "TELEPORT", "x", null)));

        assertEquals("ERROR", result.status());
        assertEquals(ErrorTypes.INVALID_STEP, result.errorType());
        verifyNoInteractions(factory);
    }

    // --- self-healing ---

    private AppiumTestExecutor healingExecutor() {
        HealingProperties healing = new HealingProperties();
        healing.setCandidateTimeoutSeconds(1);
        return new AppiumTestExecutor(r -> driver, props, healing);
    }

    private void brokenLoginButton() throws Exception {
        when(driver.findElement(AppiumBy.id("btn_login_submit"))).thenThrow(new NoSuchElementException("gone"));
        when(driver.findElements(AppiumBy.id("btn_login_submit"))).thenReturn(List.of());
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.RUNNING_IN_FOREGROUND);
        when(driver.getPageSource()).thenReturn(LocatorRankerTest.loginScreen());
    }

    @Test
    void brokenLocatorIsHealedFromTheUiHierarchyAndTheRunContinues() throws Exception {
        brokenLoginButton();
        WebElement signIn = element("Sign in");
        WebElement title = element("Home");
        when(driver.findElement(AppiumBy.id("com.example.shop:id/btn_submit_login_v2"))).thenReturn(signIn);
        when(driver.findElement(AppiumBy.id("home_title"))).thenReturn(title);

        ExecutionResult result = healingExecutor().execute(request(
                step(1, "CLICK", "btn_login_submit", null),
                step(2, "ASSERT", "home_title", "Home"),
                step(3, "CLICK", "btn_login_submit", null)));

        assertEquals("PASSED", result.status());
        assertEquals("HEALED", result.stepResults().get(0).getStatus());
        assertEquals("id=com.example.shop:id/btn_submit_login_v2", result.stepResults().get(0).getTarget());
        assertTrue(result.stepResults().get(0).getMessage().contains("Healed: id=btn_login_submit"));
        assertEquals("PASSED", result.stepResults().get(1).getStatus());
        assertEquals("HEALED", result.stepResults().get(2).getStatus(), "same broken locator reuses the repair");
        verify(signIn, times(2)).click();

        assertEquals(2, result.healingEvents().size());
        HealingEvent event = result.healingEvents().get(0);
        assertTrue(event.healed());
        assertFalse(event.reused());
        assertEquals("PASSED", event.candidates().get(0).outcome());
        assertNotNull(event.pageSource());
        assertTrue(result.healingEvents().get(1).reused());
    }

    @Test
    void candidateThatDoesNotPassTheStepIsNotAcceptedAsARepair() throws Exception {
        brokenLoginButton();
        // The best candidate exists but the assertion on its text fails: not a valid repair.
        WebElement signIn = element("Log in");
        when(driver.findElement(AppiumBy.id("com.example.shop:id/btn_submit_login_v2"))).thenReturn(signIn);
        when(driver.findElement(AppiumBy.id("com.example.shop:id/btn_forgot"))).thenThrow(new NoSuchElementException("x"));
        when(driver.findElement(AppiumBy.id("com.example.shop:id/login_root"))).thenThrow(new NoSuchElementException("x"));

        ExecutionResult result = healingExecutor().execute(request(
                step(1, "ASSERT", "btn_login_submit", "Sign in")));

        assertEquals("FAILED", result.status());
        assertEquals(ErrorTypes.LOCATOR_NOT_FOUND, result.errorType());
        HealingEvent event = result.healingEvents().get(0);
        assertFalse(event.healed());
        assertEquals("FAILED", event.candidates().get(0).outcome());
        assertTrue(event.candidates().get(0).message().contains("expected text 'Sign in'"));
    }

    @Test
    void verificationRunsUseOverridesAndNeverHeal() throws Exception {
        brokenLoginButton();
        WebElement signIn = element("Sign in");
        when(driver.findElement(AppiumBy.id("com.example.shop:id/btn_submit_login_v2"))).thenReturn(signIn);
        TestCase tc = TestCase.builder().id("tc1").name("t")
                .steps(List.of(step(1, "CLICK", "btn_login_submit", null))).build();
        TestRun run = TestRun.builder().id("r2").verifiesProposalIds(List.of("p1"))
                .locatorOverrides(List.of(new TestRun.LocatorOverride(1, "id=com.example.shop:id/btn_submit_login_v2")))
                .build();

        ExecutionResult result = healingExecutor().execute(
                new ExecutionRequest(run, tc, appVersion, null, new RunLog(), false));

        assertEquals("PASSED", result.status());
        assertEquals("PASSED", result.stepResults().get(0).getStatus());
        assertEquals("verifying healed locator", result.stepResults().get(0).getMessage());
        assertTrue(result.healingEvents().isEmpty());
        verify(driver, never()).getPageSource();
    }

    @Test
    void healingCanBeTurnedOff() throws Exception {
        brokenLoginButton();
        HealingProperties off = new HealingProperties();
        off.setEnabled(false);

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props, off).execute(request(
                step(1, "CLICK", "btn_login_submit", null)));

        assertEquals(ErrorTypes.LOCATOR_NOT_FOUND, result.errorType());
        assertTrue(result.healingEvents().isEmpty());
        // no healing; the screen is read once, after the failure, as evidence for the AI agent
        verify(driver, times(1)).getPageSource();
        assertNotNull(result.failurePageSource());
    }

    @Test
    void waitsForAPromoScreenToCloseBeforeTheNextStep() {
        WebElement button = element("Play");
        when(driver.findElement(AppiumBy.id("play"))).thenReturn(button);
        when(driver.executeScript("mobile: getCurrentActivity"))
                .thenReturn(".PromoScreen", ".PromoScreen", ".WelcomeActivity");
        RunLog log = new RunLog();
        TestCase tc = TestCase.builder().id("tc1").name("t").steps(List.of(step(1, "CLICK", "play", null))).build();

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(
                new ExecutionRequest(TestRun.builder().id("r1").build(), tc, appVersion, null, log));

        assertEquals("PASSED", result.status());
        assertTrue(log.toString().contains("Waiting for PromoScreen to close"), log.toString());
        assertTrue(log.toString().contains("PromoScreen closed"), log.toString());
        verify(button).click();
    }

    @Test
    void closesAndroidsNotRespondingDialogAndRetriesTheStep() {
        boolean[] dialogOpen = {true};
        WebElement button = element("Login");
        WebElement waitButton = element("Wait");
        doAnswer(inv -> {
            dialogOpen[0] = false;
            return null;
        }).when(waitButton).click();
        when(driver.findElement(AppiumBy.id("login_btn"))).thenAnswer(inv -> {
            if (dialogOpen[0]) throw new NoSuchElementException("covered by a dialog");
            return button;
        });
        when(driver.findElements(AppiumBy.id("android:id/aerr_wait")))
                .thenAnswer(inv -> dialogOpen[0] ? List.of(waitButton) : List.of());
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.RUNNING_IN_FOREGROUND);
        RunLog log = new RunLog();
        TestCase tc = TestCase.builder().id("tc1").name("t").steps(List.of(step(1, "CLICK", "login_btn", null))).build();

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(
                new ExecutionRequest(TestRun.builder().id("r1").build(), tc, appVersion, null, log));

        assertEquals("PASSED", result.status(), result.errorMessage());
        verify(waitButton).click();
        verify(button).click();
        assertTrue(log.toString().contains("isn't responding"), log.toString());
    }

    @Test
    void tapsAgainWhenTheEmulatorDroppedATap() {
        int[] taps = {0};
        WebElement start = element("Start");
        WebElement board = element("Board");
        doAnswer(inv -> {
            taps[0]++; // the first tap is dropped, the second one opens the board
            return null;
        }).when(start).click();
        when(driver.findElement(AppiumBy.id("imgstart"))).thenAnswer(inv -> {
            if (taps[0] >= 2) throw new NoSuchElementException("left the screen");
            return start;
        });
        when(driver.findElements(AppiumBy.id("imgstart"))).thenAnswer(inv -> taps[0] >= 2 ? List.of() : List.of(start));
        when(driver.findElement(AppiumBy.id("board"))).thenAnswer(inv -> {
            if (taps[0] < 2) throw new NoSuchElementException("not open yet");
            return board;
        });
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.RUNNING_IN_FOREGROUND);
        RunLog log = new RunLog();
        TestCase tc = TestCase.builder().id("tc1").name("t").steps(List.of(
                step(1, "CLICK", "imgstart", null),
                step(2, "WAIT", "board", null))).build();

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(
                new ExecutionRequest(TestRun.builder().id("r1").build(), tc, appVersion, null, log));

        assertEquals("PASSED", result.status(), result.errorMessage());
        verify(start, times(2)).click();
        assertTrue(log.toString().contains("didn't take effect"), log.toString());
        String note = result.stepResults().get(1).getMessage();
        assertTrue(note != null && note.contains("tapped again"), String.valueOf(note));
    }

    @Test
    void aTapThatWorkedIsNeverRepeated() {
        WebElement start = element("Start");
        when(driver.findElement(AppiumBy.id("imgstart"))).thenReturn(start);
        // The tap worked (the button is gone), but the screen it opened lacks what the test waits for.
        when(driver.findElements(AppiumBy.id("imgstart"))).thenReturn(List.of());
        when(driver.findElement(AppiumBy.id("board"))).thenThrow(new NoSuchElementException("no board"));
        when(driver.queryAppState("com.example.calculator")).thenReturn(ApplicationState.RUNNING_IN_FOREGROUND);

        ExecutionResult result = new AppiumTestExecutor(r -> driver, props).execute(request(
                step(1, "CLICK", "imgstart", null),
                step(2, "WAIT", "board", null)));

        assertEquals("FAILED", result.status());
        verify(start, times(1)).click();
    }

    @Test
    void onlyHelperCrashesAreRetriedWhenStartingASession() {
        assertTrue(AppiumDriverFactory.helperCrashed(new SessionNotCreatedException(
                "Could not start a new session. Response code 500. Message: The instrumentation process cannot be initialized.")));
        assertFalse(AppiumDriverFactory.helperCrashed(new SessionNotCreatedException(
                "Could not start a new session. Message: Cannot start the 'com.example' application")));
    }
}
