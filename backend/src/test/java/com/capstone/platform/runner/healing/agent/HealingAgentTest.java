package com.capstone.platform.runner.healing.agent;

import com.capstone.platform.model.HealingAgentAttempt.AgentStep;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.runner.healing.UiHierarchy;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HealingAgentTest {

    static UiHierarchy screen() throws Exception {
        return UiHierarchy.parse(Files.readString(Path.of("src/test/resources/healing/login-v2.xml")));
    }

    static List<TestStep> steps() {
        return List.of(
                TestStep.builder().order(1).action("TYPE").target("id=input_email").value("a@b.c").description("Enter email").build(),
                TestStep.builder().order(2).action("CLICK").target("id=btn_login_submit").description("Tap sign in").build(),
                TestStep.builder().order(3).action("ASSERT").target("id=title").value("Welcome").build());
    }

    static AgentContext ctx(String kind, int step, String oldTarget, Set<String> rejected, String feedback) throws Exception {
        return new AgentContext(kind, "com.example.shop", "Login", steps(), step, List.of(), oldTarget,
                "LOCATOR".equals(kind) ? "LOCATOR_NOT_FOUND" : "ASSERTION_FAILED", "expected 'Welcome' but was 'Welcome back'",
                screen(), List.of(),
                List.of("CLICK id=btn_old failed (LOCATOR_NOT_FOUND): fix id=com.example.shop:id/btn_new was ACCEPTED by the reviewer"),
                q -> List.of("recalled: " + q), rejected, List.of(), feedback);
    }

    @Test
    void checksALocatorThenProposesIt() throws Exception {
        ScriptedProvider gemini = new ScriptedProvider("gemini",
                "{\"thought\":\"The sign-in button was renamed\",\"tool\":\"check_locator\",\"args\":{\"locator\":\"id=com.example.shop:id/btn_submit_login_v2\"}}",
                "```json\n{\"thought\":\"Unique button\",\"tool\":\"propose_fix\",\"args\":{\"kind\":\"locator\",\"step\":2,\"locator\":\"id=com.example.shop:id/btn_submit_login_v2\",\"explanation\":\"The Sign in button now has id btn_submit_login_v2\",\"confidence\":0.9}}\n```");
        List<AgentStep> steps = new ArrayList<>();
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("LOCATOR", 2, "id=btn_login_submit", Set.of(), null),
                List.of(gemini), steps::add);

        assertNull(out.failure());
        assertEquals("LOCATOR", out.fix().kind());
        assertEquals("gemini", out.provider());
        assertEquals("id=com.example.shop:id/btn_submit_login_v2", out.patch().steps().get(1).getTarget());
        assertEquals("id=input_email", out.patch().steps().get(0).getTarget(), "other steps unchanged");
        assertTrue(out.patch().diff().contains("+ target: id=com.example.shop:id/btn_submit_login_v2"));
        assertEquals(2, steps.size());
        assertTrue(steps.get(0).getObservation().startsWith("Matches 1 element"), steps.get(0).getObservation());
        // the model saw the screen and the reviewer's past decisions
        assertTrue(gemini.prompts.get(0).contains("btn_submit_login_v2"));
        assertTrue(gemini.prompts.get(0).contains("was ACCEPTED by the reviewer"));
        // the second prompt carries the first tool result
        assertTrue(gemini.prompts.get(1).contains("check_locator"));
    }

    @Test
    void refusesAnElementThatIsNotOnTheScreenAndLetsTheModelCorrectItself() throws Exception {
        ScriptedProvider gemini = new ScriptedProvider("gemini",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"locator\",\"step\":2,\"locator\":\"id=login_button\",\"explanation\":\"guess\",\"confidence\":0.4}}",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"locator\",\"step\":2,\"locator\":\"text=Sign in\",\"explanation\":\"The button reads Sign in\",\"confidence\":0.8}}");
        List<AgentStep> steps = new ArrayList<>();
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("LOCATOR", 2, "id=btn_login_submit", Set.of(), null),
                List.of(gemini), steps::add);
        assertEquals("text=Sign in", out.fix().target());
        assertTrue(steps.get(0).getObservation().contains("No element on the screen matches"));
        assertTrue(gemini.prompts.get(1).contains("Refused"));
    }

    @Test
    void neverProposesAFixTheReviewerRejected() throws Exception {
        String key = AgentFix.key("LOCATOR", "id=btn_login_submit", "id=com.example.shop:id/btn_forgot");
        ScriptedProvider gemini = new ScriptedProvider("gemini",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"locator\",\"step\":2,\"locator\":\"id=com.example.shop:id/btn_forgot\",\"explanation\":\"x\"}}",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"locator\",\"step\":2,\"locator\":\"id=com.example.shop:id/btn_submit_login_v2\",\"explanation\":\"y\"}}");
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("LOCATOR", 2, "id=btn_login_submit", Set.of(key), "not the forgot link"),
                List.of(gemini), s -> {});
        assertEquals("id=com.example.shop:id/btn_submit_login_v2", out.fix().target());
        assertTrue(gemini.prompts.get(0).contains("not the forgot link"), "Redo feedback reaches the model");
    }

    @Test
    void fallsBackToTheLocalModelWhenGeminiFails() throws Exception {
        ScriptedProvider gemini = new ScriptedProvider("gemini", "!error");
        ScriptedProvider gemma = new ScriptedProvider("gemma",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"value\",\"step\":3,\"value\":\"Welcome back\",\"explanation\":\"The title now says Welcome back\",\"confidence\":0.7}}");
        List<AgentStep> steps = new ArrayList<>();
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("FAILURE", 3, "id=title", Set.of(), null),
                List.of(gemini, gemma), steps::add);
        assertEquals("gemma", out.provider());
        assertEquals("Welcome back", out.patch().steps().get(2).getValue());
        assertEquals("(model error)", steps.get(0).getTool());
        assertTrue(steps.get(0).getObservation().contains("Switching to gemma"));
    }

    @Test
    void valueFixMustMatchWhatTheScreenShows() throws Exception {
        ScriptedProvider gemini = new ScriptedProvider("gemini",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"value\",\"step\":3,\"value\":\"Hello\",\"explanation\":\"x\"}}",
                "not json at all",
                "{\"tool\":\"propose_fix\",\"args\":{\"kind\":\"app_bug\",\"step\":3,\"explanation\":\"The title should say Welcome\",\"confidence\":0.6}}");
        List<AgentStep> steps = new ArrayList<>();
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("FAILURE", 3, "id=title", Set.of(), null), List.of(gemini), steps::add);
        assertTrue(steps.get(0).getObservation().contains("shows 'Welcome back'"));
        assertEquals("(unusable reply)", steps.get(1).getTool());
        assertEquals("APP_BUG", out.fix().kind());
        assertEquals(steps(), out.patch().steps(), "an app bug changes no step");
    }

    @Test
    void waitFixInsertsAStepAndRenumbers() throws Exception {
        AgentFix fix = new AgentFix("WAIT", 2, null, null, 3000L, "The button appears after a loading spinner", 0.6);
        FixApplier.Result r = FixApplier.apply(ctx("FAILURE", 2, "id=btn_login_submit", Set.of(), null), fix);
        assertTrue(r.ok(), r.problem());
        assertEquals(4, r.steps().size());
        assertEquals("WAIT", r.steps().get(1).getAction());
        assertEquals(2, r.steps().get(1).getOrder());
        assertEquals("3000", r.steps().get(1).getValue());
        assertEquals("CLICK", r.steps().get(2).getAction());
        assertEquals(3, r.steps().get(2).getOrder());
        assertFalse(FixApplier.apply(ctx("FAILURE", 2, null, Set.of(), null),
                new AgentFix("WAIT", 2, null, null, 120_000L, "x", 0.5)).ok(), "waits are capped");
    }

    @Test
    void typeNeedsATextField() throws Exception {
        AgentFix fix = new AgentFix("LOCATOR", 1, "text=Sign in", null, null, "x", 0.5);
        FixApplier.Result r = FixApplier.apply(ctx("LOCATOR", 1, "id=input_email", Set.of(), null), fix);
        assertFalse(r.ok());
        assertTrue(r.problem().contains("not a text field"));
    }

    @Test
    void givesUpWithAReasonWhenNoModelIsSetUp() throws Exception {
        HealingAgent.Outcome out = new HealingAgent(6).run(ctx("LOCATOR", 2, "id=btn_login_submit", Set.of(), null), List.of(), s -> {});
        assertNull(out.fix());
        assertTrue(out.failure().contains("GEMINI_API_KEY"));

        HealingAgent.Outcome all = new HealingAgent(6).run(ctx("LOCATOR", 2, "id=btn_login_submit", Set.of(), null),
                List.of(new ScriptedProvider("gemini", "!error"), new ScriptedProvider("gemma", "!error")), s -> {});
        assertTrue(all.failure().startsWith("Every AI model failed"), all.failure());
    }
}
