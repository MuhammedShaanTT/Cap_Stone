package com.capstone.platform.runner.healing;

import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.execution.Locator;
import com.capstone.platform.runner.execution.StepSpec;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class LocatorRankerTest {

    public static String loginScreen() throws IOException {
        try (InputStream in = LocatorRankerTest.class.getResourceAsStream("/healing/login-v2.xml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static StepSpec step(String action, String target, String value, String description) {
        return StepSpec.from(TestStep.builder().order(1).action(action).target(target).value(value)
                .description(description).build());
    }

    private final LocatorRanker ranker = new LocatorRanker();

    @Test
    void parsesUiAutomatorPageSource() throws IOException {
        UiHierarchy screen = UiHierarchy.parse(loginScreen());
        assertEquals(8, screen.nodes().size());
        UiNode button = screen.nodes().stream().filter(n -> "Sign in".equals(n.text())).findFirst().orElseThrow();
        assertEquals("android.widget.Button", button.className());
        assertEquals("btn_submit_login_v2", button.resourceIdLocalName());
        assertTrue(button.clickable());
        assertEquals(1, screen.count(new Locator("id", "btn_submit_login_v2")));
        assertEquals(1, screen.count(new Locator("id", "com.example.shop:id/btn_submit_login_v2")));
        assertEquals(0, screen.count(new Locator("id", "btn_login_submit")));
    }

    @Test
    void renamedResourceIdIsTheTopCandidate() throws IOException {
        List<LocatorCandidate> ranked = ranker.rank(step("CLICK", "btn_login_submit", null, "Tap sign in"),
                UiHierarchy.parse(loginScreen()));

        LocatorCandidate top = ranked.get(0);
        assertEquals(new Locator("id", "com.example.shop:id/btn_submit_login_v2"), top.locator());
        assertTrue(top.confidence() >= 0.8, "confidence " + top.confidence());
        assertTrue(top.rationale().contains("resource-id"), top.rationale());
        assertTrue(top.rationale().contains("clickable"), top.rationale());
        for (LocatorCandidate other : ranked.subList(1, ranked.size())) {
            assertTrue(other.confidence() < top.confidence());
        }
    }

    @Test
    void typeStepPrefersATextField() throws IOException {
        List<LocatorCandidate> ranked = ranker.rank(step("TYPE", "input_email", "a@b.c", null),
                UiHierarchy.parse(loginScreen()));

        assertEquals(new Locator("id", "com.example.shop:id/input_email_v2"), ranked.get(0).locator());
        assertTrue(ranked.get(0).confidence() >= 0.7, "confidence " + ranked.get(0).confidence());
    }

    @Test
    void textLocatorFindsTheRewordedLabel() throws IOException {
        // "Sign In" -> "Sign in": a case change only
        List<LocatorCandidate> ranked = ranker.rank(step("CLICK", "text=Sign In", null, null),
                UiHierarchy.parse(loginScreen()));

        assertEquals("com.example.shop:id/btn_submit_login_v2", ranked.get(0).locator().value());
    }

    @Test
    void xpathLocatorUsesItsQuotedValues() throws IOException {
        List<LocatorCandidate> ranked = ranker.rank(
                step("CLICK", "//android.widget.Button[@resource-id='com.example.shop:id/btn_forgot_password']", null, null),
                UiHierarchy.parse(loginScreen()));

        assertEquals("com.example.shop:id/btn_forgot", ranked.get(0).locator().value());
        assertTrue(ranked.get(0).rationale().contains("same widget class"), ranked.get(0).rationale());
    }

    @Test
    void nothingSimilarGivesNoCandidates() throws IOException {
        assertTrue(ranker.rank(step("CLICK", "checkout_total_amount", null, null),
                UiHierarchy.parse(loginScreen())).isEmpty());
    }

    @Test
    void nearTiesAreMarkedAsAmbiguous() {
        UiHierarchy screen = UiHierarchy.of(List.of(
                new UiNode(0, "android.widget.Button", "app:id/save_draft", "Save", null, null, true, true, true),
                new UiNode(1, "android.widget.Button", "app:id/save_final", "Save", null, null, true, true, true)));

        List<LocatorCandidate> ranked = ranker.rank(step("CLICK", "save", null, null), screen);

        assertEquals(2, ranked.size());
        assertTrue(ranked.get(0).rationale().contains("close to the next candidate"), ranked.get(0).rationale());
        assertTrue(ranked.get(0).confidence() < 0.8, "confidence " + ranked.get(0).confidence());
    }

    @Test
    void rejectsPageSourceWithADoctype() {
        String evil = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<hierarchy><node text=\"&e;\"/></hierarchy>";
        assertThrows(IllegalArgumentException.class, () -> UiHierarchy.parse(evil));
    }
}
