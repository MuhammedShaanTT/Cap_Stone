package com.capstone.platform.runner.execution;

import com.capstone.platform.model.TestCase.TestStep;
import io.appium.java_client.AppiumBy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StepSpecTest {

    private static TestStep step(String action, String target, String value) {
        return TestStep.builder().order(1).action(action).target(target).value(value).build();
    }

    @Test
    void parsesLocatorShorthands() {
        assertEquals(new Locator("id", "login_btn"), Locator.parse("login_btn"));
        assertEquals(new Locator("id", "com.app:id/login"), Locator.parse("id=com.app:id/login"));
        assertEquals(new Locator("xpath", "//android.widget.Button[1]"), Locator.parse("//android.widget.Button[1]"));
        assertEquals(new Locator("accessibilityId", "Login"), Locator.parse("~Login"));
        assertEquals(new Locator("accessibilityId", "Login"), Locator.parse("accessibilityId=Login"));
        assertEquals(new Locator("text", "Sign in"), Locator.parse("text=Sign in"));
        assertEquals(new Locator("className", "android.widget.EditText"), Locator.parse("class=android.widget.EditText"));
    }

    @Test
    void xpathWithEqualsSignIsNotTreatedAsPrefix() {
        Locator l = Locator.parse("//*[@text='a=b']");
        assertEquals("xpath", l.strategy());
    }

    @Test
    void textLocatorBuildsUiSelector() {
        assertEquals(AppiumBy.androidUIAutomator("new UiSelector().text(\"Say \\\"hi\\\"\")"),
                Locator.parse("text=Say \"hi\"").toBy());
    }

    @Test
    void normalisesActionAndSwipeDirection() {
        StepSpec spec = StepSpec.from(step("swipe", null, "up"));
        assertEquals("SWIPE", spec.action());
        assertEquals("UP", spec.value());
    }

    @Test
    void rejectsInvalidSteps() {
        assertEquals(ErrorTypes.INVALID_STEP, assertThrows(StepFailure.class, () -> StepSpec.from(step("TAP", "x", null))).getErrorType());
        assertThrows(StepFailure.class, () -> StepSpec.from(step("CLICK", " ", null)));
        assertThrows(StepFailure.class, () -> StepSpec.from(step("TYPE", "email", null)));
        assertThrows(StepFailure.class, () -> StepSpec.from(step("WAIT", null, "soon")));
        assertThrows(StepFailure.class, () -> StepSpec.from(step("WAIT", null, "999999")));
        assertThrows(StepFailure.class, () -> StepSpec.from(step("SWIPE", null, "diagonal")));
        assertThrows(StepFailure.class, () -> StepSpec.from(step("CLICK", "id=", null)));
    }

    @Test
    void waitAcceptsTargetOrDuration() {
        assertNotNull(StepSpec.from(step("WAIT", "spinner", null)).locator());
        assertEquals(500, StepSpec.from(step("WAIT", null, "500")).waitMs());
    }

    @Test
    void assertValuesThatDescribeTheCheckAreNotTextComparisons() {
        assertNull(StepSpec.from(step("ASSERT", "title", "visible")).value());
        assertNull(StepSpec.from(step("ASSERT", "title", " Displayed ")).value());
        assertNull(StepSpec.from(step("ASSERT", "title", "")).value());
        assertNull(StepSpec.from(step("CLICK", "login", "")).value());
        assertEquals("Visible results", StepSpec.from(step("ASSERT", "title", "Visible results")).value());
        assertEquals("", StepSpec.from(step("TYPE", "email", "")).value(), "typing nothing clears the field");
    }
}
