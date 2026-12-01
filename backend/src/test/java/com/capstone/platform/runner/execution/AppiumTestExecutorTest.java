package com.capstone.platform.runner.execution;

import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.model.TestRun;
import com.capstone.platform.model.TestRun.StepResult;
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
}
