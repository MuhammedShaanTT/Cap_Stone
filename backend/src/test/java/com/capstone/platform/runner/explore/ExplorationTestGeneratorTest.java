package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.runner.execution.StepSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.capstone.platform.runner.explore.FakeApp.id;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExplorationTestGeneratorTest {

    private final AppVersion version = AppVersion.builder().id("v1").projectId("p1").version("1.60")
            .packageName(FakeApp.PKG).build();
    private AppExploration exploration;

    @BeforeEach
    void exploreTheFakeApp() {
        AppExplorationRepository repo = mock(AppExplorationRepository.class);
        when(repo.save(any(AppExploration.class))).thenAnswer(inv -> inv.getArgument(0));
        FakeApp.FakeTicker ticker = new FakeApp.FakeTicker();
        exploration = new AppExplorer((v, apk, log) -> new FakeApp(ticker), null, repo, null,
                new AutoTestProperties(), ticker).explore(version, "/tmp/app.apk");
        assertEquals("COMPLETED", exploration.getStatus());
    }

    private static ExplorationTestGenerator heuristicsOnly() {
        return new ExplorationTestGenerator(null, null, 10_000);
    }

    @Test
    void writesALaunchTestAndOneTestPerScreen() {
        List<TestCase> tests = heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 10);

        List<String> names = tests.stream().map(TestCase::getName).toList();
        assertEquals("Tic Tac Toe starts on Welcome", names.get(0));
        assertTrue(names.contains("Open One Player (oneplayer)"), names.toString());
        assertTrue(names.contains("Open Two Player (twoplayer)"), names.toString());
        assertTrue(names.contains("Open Options (options)"), names.toString());
        assertTrue(names.contains("Open Tic Tac Toe Board (oneplayer > start)"), names.toString());
        assertTrue(names.contains("'back' on Two Player goes to Welcome"), names.toString());
        for (TestCase tc : tests) {
            assertEquals("APPROVED", tc.getStatus());
            assertEquals(ExplorationTestGenerator.BY_EXPLORER, tc.getGeneratedBy());
            assertEquals("p1", tc.getProjectId());
            assertEquals("v1", tc.getAppVersionId());
        }
    }

    @Test
    void everyStepIsRunnableAndUsesARecordedLocator() {
        List<String> known = exploration.getScreens().stream()
                .flatMap(s -> s.getElements().stream()).map(AppExploration.Element::getLocator).toList();

        for (TestCase tc : heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 10)) {
            for (TestStep step : tc.getSteps()) {
                assertDoesNotThrow(() -> StepSpec.from(step), tc.getName() + " step " + step.getOrder());
                if (step.getTarget() != null) {
                    assertTrue(known.contains(step.getTarget()), tc.getName() + ": " + step.getTarget());
                }
            }
        }
    }

    @Test
    void screenTestTapsThereChecksTheScreenAndComesBack() {
        TestCase two = byName(heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 10),
                "Open Two Player (twoplayer)");

        List<String> steps = two.getSteps().stream()
                .map(s -> s.getAction() + " " + s.getTarget() + (s.getValue() != null ? " = " + s.getValue() : ""))
                .toList();
        assertEquals(List.of(
                "WAIT " + id("twoplayer"),
                "CLICK " + id("twoplayer"),
                "WAIT " + id("firstPlayer1"),
                "ASSERT " + id("firstPlayer1") + " = Player 1",
                "ASSERT " + id("secondPlayer1") + " = Player 2",
                "BACK null",
                "WAIT " + id("oneplayer")), steps);
    }

    @Test
    void deeperScreensReplayThePath() {
        TestCase board = byName(heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 10),
                "Open Tic Tac Toe Board (oneplayer > start)");

        List<String> actions = board.getSteps().stream().map(s -> s.getAction() + " " + s.getTarget()).toList();
        assertEquals("CLICK " + id("oneplayer"), actions.get(1));
        assertEquals("WAIT " + id("difficultyLabel"), actions.get(2));
        assertEquals("CLICK " + id("imgstart"), actions.get(3));
        assertTrue(board.getSteps().stream().anyMatch(s -> id("player1Score").equals(s.getTarget())
                && " Player 1: 0".equals(s.getValue())), "checks the score label's exact text");
    }

    @Test
    void slowStartsGetAnExplicitWaitFirst() {
        exploration.setLaunchMillis(4000L);
        exploration.setLastTransientMillis(15_000L);

        TestCase launch = heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 10).get(0);

        TestStep first = launch.getSteps().get(0);
        assertEquals("WAIT", first.getAction());
        assertNull(first.getTarget());
        assertEquals("19000", first.getValue());
        assertTrue(first.getDescription().contains("PromoScreen"));
    }

    @Test
    void respectsTheMaximum() {
        assertEquals(3, heuristicsOnly().generate(exploration, version, "Tic Tac Toe", 3).size());
        assertTrue(heuristicsOnly().generate(null, version, "x", 5).isEmpty());
    }

    @Test
    void geminiTestsAreCheckedStepByStepAgainstTheScreens() {
        AtomicReference<String> prompt = new AtomicReference<>();
        String answer = """
                {"testCases":[
                  {"name":"Rename player one","category":"FUNCTIONAL","priority":"HIGH","steps":[
                    {"action":"CLICK","target":"%1$s:id/twoplayer"},
                    {"action":"TYPE","target":"id=firstPlayer1","value":"Alice"},
                    {"action":"ASSERT","target":"%1$s:id/secondPlayer1","value":"Player 2"},
                    {"action":"BACK"},
                    {"action":"ASSERT","target":"%1$s:id/options"}]},
                  {"name":"Invented cells","steps":[
                    {"action":"CLICK","target":"id/cell_0_0"},
                    {"action":"ASSERT","target":"id/game_status_label","value":"X wins"}]},
                  {"name":"Rotate","steps":[
                    {"action":"SWIPE","value":"LANDSCAPE"},
                    {"action":"ASSERT","target":"%1$s:id/oneplayer"}]},
                  {"name":"Options title","steps":[
                    {"action":"CLICK","target":"%1$s:id/options"},
                    {"action":"ASSERT","target":"%1$s:id/title","value":"Settings"},
                    {"action":"CLICK","target":"%1$s:id/sound"},
                    {"action":"ASSERT","target":"text=Options"}]}
                ]}""".formatted(FakeApp.PKG);
        ExplorationTestGenerator gen = new ExplorationTestGenerator(p -> {
            prompt.set(p);
            return answer;
        }, "gemini-2.5-flash", 10_000);

        List<TestCase> tests = gen.generate(exploration, version, "Tic Tac Toe", 20);

        assertTrue(prompt.get().contains(id("twoplayer")), "the prompt lists the real locators");
        List<TestCase> ai = tests.stream().filter(t -> ExplorationTestGenerator.BY_AI.equals(t.getGeneratedBy())).toList();
        assertEquals(List.of("Rename player one", "Options title"), ai.stream().map(TestCase::getName).toList());

        TestCase rename = ai.get(0);
        assertEquals("gemini-2.5-flash", rename.getModelId());
        assertEquals(List.of("CLICK", "TYPE", "ASSERT", "BACK", "ASSERT"),
                rename.getSteps().stream().map(TestStep::getAction).toList());
        assertEquals(id("firstPlayer1"), rename.getSteps().get(1).getTarget(), "short ids are mapped to the real one");

        TestCase options = ai.get(1);
        TestStep wrongText = options.getSteps().get(1);
        assertEquals(id("title"), wrongText.getTarget());
        assertNull(wrongText.getValue(), "a guessed text is dropped, the element check stays");
        assertEquals(4, options.getSteps().size());
    }

    @Test
    void afterTypingTextChecksOnlyCheckTheElementIsThere() {
        // On the real app Gemini typed "Alice" as player 1, started the game and expected the score
        // label's text from exploring (" Player 1: 0"); the board showed " Alice: 0".
        String answer = """
                {"testCases":[
                  {"name":"Named players","steps":[
                    {"action":"CLICK","target":"%1$s:id/twoplayer"},
                    {"action":"ASSERT","target":"%1$s:id/secondPlayer1","value":"Player 2"},
                    {"action":"TYPE","target":"%1$s:id/firstPlayer1","value":"Alice"},
                    {"action":"ASSERT","target":"%1$s:id/firstPlayer1","value":"Alice"},
                    {"action":"ASSERT","target":"%1$s:id/secondPlayer1","value":"Player 2"},
                    {"action":"CLICK","target":"%1$s:id/imgstart1"},
                    {"action":"ASSERT","target":"%1$s:id/player1Score","value":" Player 1: 0"}]}
                ]}""".formatted(FakeApp.PKG);
        ExplorationTestGenerator gen = new ExplorationTestGenerator(p -> answer, "m", 10_000);

        TestCase named = byName(gen.generate(exploration, version, "Tic Tac Toe", 20), "Named players");

        List<String> steps = named.getSteps().stream()
                .map(st -> st.getAction() + " " + st.getTarget().substring(st.getTarget().indexOf('/') + 1)
                        + (st.getValue() != null ? " = " + st.getValue() : ""))
                .toList();
        assertEquals(List.of("CLICK twoplayer", "ASSERT secondPlayer1 = Player 2", "TYPE firstPlayer1 = Alice",
                "ASSERT firstPlayer1 = Alice", "ASSERT secondPlayer1", "CLICK imgstart1", "ASSERT player1Score"), steps);
    }

    @Test
    void eachDroppedOrCutStepSaysWhy() throws Exception {
        ExplorationTestGenerator.ScreenMap map = new ExplorationTestGenerator.ScreenMap(exploration);
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        List<String> why = new ArrayList<>();

        List<TestStep> invented = heuristicsOnly().validate(map, json.readTree("""
                [{"action":"CLICK","target":"id/cell_0_0"},
                 {"action":"ASSERT","target":"id/game_status_label","value":"X wins"}]"""), why);

        assertTrue(invented.isEmpty());
        assertEquals(List.of("cut at step 1: there is no 'id/cell_0_0' to tap on S1",
                "nothing is left that checks the screen"), why);

        why.clear();
        List<TestStep> guessed = heuristicsOnly().validate(map, json.readTree("""
                [{"action":"CLICK","target":"%1$s:id/options"},
                 {"action":"ASSERT","target":"%1$s:id/title","value":"Settings"},
                 {"action":"SWIPE","value":"UP"}]""".formatted(FakeApp.PKG)), why);

        assertEquals(2, guessed.size());
        assertEquals(2, why.size(), why.toString());
        assertTrue(why.get(0).startsWith("step 2: checks only that"), why.get(0));
        assertEquals("cut at step 3: SWIPE isn't something exploring can confirm", why.get(1));
    }

    @Test
    void geminiFailuresJustMeanNoExtraTests() {
        ExplorationTestGenerator broken = new ExplorationTestGenerator(p -> "not json", "m", 10_000);
        ExplorationTestGenerator down = new ExplorationTestGenerator(p -> null, "m", 10_000);
        int base = heuristicsOnly().generate(exploration, version, "T", 20).size();

        assertEquals(base, broken.generate(exploration, version, "T", 20).size());
        assertEquals(base, down.generate(exploration, version, "T", 20).size());
    }

    private static TestCase byName(List<TestCase> tests, String name) {
        List<String> names = new ArrayList<>();
        for (TestCase tc : tests) {
            if (tc.getName().equals(name)) return tc;
            names.add(tc.getName());
        }
        throw new AssertionError("no test named " + name + " in " + names);
    }
}
