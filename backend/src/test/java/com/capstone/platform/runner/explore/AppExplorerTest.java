package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppExploration.Screen;
import com.capstone.platform.model.AppExploration.Transition;
import com.capstone.platform.model.AppVersion;
import com.capstone.platform.model.TestCase;
import com.capstone.platform.model.TestCase.TestStep;
import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.StepFailure;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.capstone.platform.runner.explore.FakeApp.id;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppExplorerTest {

    private final AppExplorationRepository repository = mock(AppExplorationRepository.class);
    private final AutoTestProperties props = new AutoTestProperties();
    private final FakeApp.FakeTicker ticker = new FakeApp.FakeTicker();
    private final AppVersion version = AppVersion.builder().id("v1").projectId("p1").version("1.60")
            .packageName(FakeApp.PKG).build();

    @BeforeEach
    void saveReturnsItsArgument() {
        when(repository.save(any(AppExploration.class))).thenAnswer(inv -> {
            AppExploration e = inv.getArgument(0);
            if (e.getId() == null) e.setId("exp1");
            return e;
        });
    }

    private AppExploration explore(FakeApp app) {
        return new AppExplorer((v, apk, log) -> app, null, repository, null, props, ticker).explore(version, "/tmp/app.apk");
    }

    @Test
    void walksTwoLevelsDeepAndRecordsEveryScreen() {
        FakeApp app = new FakeApp(ticker);

        AppExploration exp = explore(app);

        assertEquals("COMPLETED", exp.getStatus(), exp.getErrorMessage());
        assertNull(exp.getErrorMessage());
        assertEquals(FakeApp.PKG, exp.getPackageName());
        assertEquals(List.of("Welcome", "One Player", "Two Player", "Options", "Tic Tac Toe Board"),
                exp.getScreens().stream().map(Screen::getTitle).toList());
        Screen board = exp.getScreens().get(4);
        assertEquals(2, board.getDepth());
        assertEquals(List.of(id("oneplayer"), id("imgstart")), board.getPath());
        assertTrue(board.getElements().stream().noneMatch(e -> e.getLocator().contains("adview")),
                "ad banners are not test targets");
        assertTrue(app.closed);
    }

    @Test
    void neverTapsThingsThatLeaveTheApp() {
        FakeApp app = new FakeApp(ticker);

        explore(app);

        assertTrue(app.tapped.stream().noneMatch(t -> t.contains("moregames")), app.tapped.toString());
        assertTrue(app.tapped.stream().noneMatch(t -> t.contains("firstPlayer1")), "text fields are not tapped");
    }

    @Test
    void recordsWhatEachTapDid() {
        AppExploration exp = explore(new FakeApp(ticker));

        Transition two = find(exp, "S1", id("twoplayer"));
        assertEquals("NAVIGATED", two.getOutcome());
        assertEquals("S3", two.getToScreen());
        assertTrue(two.isBackReturns());
        assertTrue(two.getToOnlyLocators().contains(id("firstPlayer1")));
        assertTrue(two.getFromOnlyLocators().contains(id("oneplayer")));

        Transition backButton = find(exp, "S3", id("imgback1"));
        assertEquals("NAVIGATED", backButton.getOutcome());
        assertEquals("S1", backButton.getToScreen(), "the in-app back button leads to a known screen");

        assertEquals("NO_CHANGE", find(exp, "S4", id("sound")).getOutcome());
        assertEquals("S5", find(exp, "S3", id("imgstart1")).getToScreen());
    }

    @Test
    void waitsOutThePromoScreenAfterLaunch() {
        AppExploration exp = explore(new FakeApp(ticker));

        assertEquals(List.of("PromoScreen"), exp.getTransientScreens());
        assertNotNull(exp.getLastTransientMillis());
        assertTrue(exp.getLastTransientMillis() < 6000, "promo seen until " + exp.getLastTransientMillis());
        assertTrue(exp.getLaunchMillis() >= 6000 && exp.getLaunchMillis() <= 8000,
                "first screen ready after " + exp.getLaunchMillis() + " ms");
        assertEquals("Welcome", exp.getScreens().get(0).getTitle(), "the promo is not recorded as a screen");
    }

    @Test
    void respectsTheTapLimit() {
        props.setMaxTaps(2);

        AppExploration exp = explore(new FakeApp(ticker));

        assertEquals("COMPLETED", exp.getStatus());
        assertEquals(2, exp.getTransitions().size());
        assertEquals(3, exp.getScreens().size());
    }

    @Test
    void depthOneOnlyExploresTheFirstScreen() {
        props.setMaxDepth(1);

        AppExploration exp = explore(new FakeApp(ticker));

        assertTrue(exp.getTransitions().stream().allMatch(t -> "S1".equals(t.getFromScreen())));
        assertEquals(4, exp.getScreens().size());
    }

    @Test
    void appThatShowsNothingFails() {
        FakeApp app = new FakeApp(ticker) {
            @Override
            public String pageSource() {
                return "<hierarchy/>";
            }
        };

        AppExploration exp = explore(app);

        assertEquals("FAILED", exp.getStatus());
        assertEquals("The app showed an empty screen after launch", exp.getErrorMessage());
    }

    @Test
    void sessionProblemsAreReportedNotThrown() {
        AppExploration exp = new AppExplorer((v, apk, log) -> {
            throw new StepFailure(ErrorTypes.ENVIRONMENT, "Appium could not install or start the app: INSTALL_FAILED_NO_MATCHING_ABIS");
        }, null, repository, null, props, ticker).explore(version, "/tmp/app.apk");

        assertEquals("FAILED", exp.getStatus());
        assertTrue(exp.getErrorMessage().contains("INSTALL_FAILED_NO_MATCHING_ABIS"));
        assertNotNull(exp.getCompletedAt());
    }

    @Test
    void keepsWhatItSawWhenTheSessionDiesHalfway() {
        FakeApp app = new FakeApp(ticker) {
            boolean dead;

            @Override
            public void tap(String target) {
                if (tapped.size() == 2) dead = true; // the device goes away on the third tap
                super.tap(target);
            }

            @Override
            public String pageSource() {
                if (dead) throw new org.openqa.selenium.NoSuchSessionException("session deleted");
                return super.pageSource();
            }
        };

        AppExploration exp = explore(app);

        assertEquals("COMPLETED", exp.getStatus(), "screens seen before the failure are still usable");
        assertTrue(exp.getErrorMessage().startsWith("Stopped early: NoSuchSessionException"), exp.getErrorMessage());
        assertEquals(3, exp.getScreens().size());
    }

    @Test
    void togglesAreStateChangesAndDoNotHideTheRestOfTheScreen() {
        // The real Two Player screen: first-move and pieces toggles swap one image for another and
        // are remembered, so by the time the explorer comes back for "start" the screen looks different.
        FakeApp app = new FakeApp(ticker).useRealTwoPlayer();

        AppExploration exp = explore(app);

        assertEquals("COMPLETED", exp.getStatus(), exp.getErrorMessage());
        assertEquals(List.of("Welcome", "One Player", "Two Player", "Options", "Tic Tac Toe Board"),
                exp.getScreens().stream().map(Screen::getTitle).toList(), "toggled states are not new screens");
        assertEquals("S1", find(exp, "S3", id("imgback1")).getToScreen());
        assertEquals("S5", find(exp, "S3", id("imgstart1")).getToScreen(), "buttons are tried before toggles");
        assertEquals("CHANGED", find(exp, "S3", id("firstMoveCircle1")).getOutcome());
        assertEquals("CHANGED", find(exp, "S3", id("swap1")).getOutcome());
        assertTrue(exp.getTransitions().stream().noneMatch(t -> t.getLocator().equals(id("piecesalt1"))),
                "at most 4 taps per screen below the first");
        assertTrue(app.circleFirst);
    }

    @Test
    void comingBackAfterTogglesWereRememberedStillWorks() {
        // Toggles first and a generous per-screen limit: by the time the explorer comes back for
        // "back" and "start", two remembered toggles make Two Player look different.
        props.setMaxTapsPerScreen(10);
        FakeApp app = new FakeApp(ticker).useRealTwoPlayer();
        app.toggleButtonsFirst = true;

        AppExploration exp = explore(app);

        assertEquals("CHANGED", find(exp, "S3", id("firstMoveCircle1")).getOutcome());
        assertEquals("CHANGED", find(exp, "S3", id("piecesalt1")).getOutcome());
        assertEquals("S5", find(exp, "S3", id("imgstart1")).getToScreen(),
                "start is still tapped although two toggles are remembered by then");
        assertTrue(app.circleFirst && app.altPieces);
    }

    @Test
    void testsWrittenFromTheRealTwoPlayerScreenPassOnAFreshInstall() {
        AppExploration exp = explore(new FakeApp(ticker).useRealTwoPlayer());

        List<TestCase> tests = new ExplorationTestGenerator(null, null, 15_000)
                .generate(exp, version, "Tic Tac Toe", 10);

        assertTrue(tests.size() >= 6, tests.stream().map(TestCase::getName).toList().toString());
        for (TestCase tc : tests) {
            runOnFreshInstall(tc, new FakeApp(new FakeApp.FakeTicker()).useRealTwoPlayer());
        }
        TestCase two = tests.stream().filter(t -> t.getName().startsWith("Open Two Player")).findFirst().orElseThrow();
        assertEquals(List.of("WAIT " + id("twoplayer"), "CLICK " + id("twoplayer"), "WAIT " + id("firstMoveCrossSelected1"),
                        "ASSERT " + id("firstPlayer1") + " = Player 1", "ASSERT " + id("secondPlayer1") + " = Player 2",
                        "BACK", "WAIT " + id("oneplayer")),
                two.getSteps().stream().map(AppExplorerTest::show).toList());
    }

    @Test
    void everyGeneratedTestPassesOnAFreshInstall() {
        AppExploration exp = explore(new FakeApp(ticker));

        List<TestCase> tests = new ExplorationTestGenerator(null, null, 15_000).generate(exp, version, "Tic Tac Toe", 10);

        assertFalse(tests.isEmpty());
        for (TestCase tc : tests) {
            runOnFreshInstall(tc, new FakeApp(new FakeApp.FakeTicker()));
        }
    }

    @Test
    void anAdThatOpensLaterIsClosedWithBackAndNotRecorded() {
        FakeApp app = new FakeApp(ticker);
        app.adAfter.add("options|" + id("sound"));

        AppExploration exp = explore(app);

        assertEquals("COMPLETED", exp.getStatus(), exp.getErrorMessage());
        assertEquals(List.of("Welcome", "One Player", "Two Player", "Options", "Tic Tac Toe Board"),
                exp.getScreens().stream().map(Screen::getTitle).toList());
        assertEquals("NO_CHANGE", find(exp, "S4", id("sound")).getOutcome());
        assertFalse(app.adShowing, "back closed the ad");
        assertTrue(exp.getTransientScreens().contains("MoPubActivity"));
        assertTrue(exp.getLastTransientMillis() < 6000, "an ad long after launch is not part of starting the app: "
                + exp.getLastTransientMillis());
    }

    @Test
    void aTapThatAnAdGotInTheWayOfIsTriedAgain() {
        FakeApp app = new FakeApp(ticker);
        app.adBeforeNextTap = true;

        AppExploration exp = explore(app);

        Transition one = find(exp, "S1", id("oneplayer"));
        assertEquals("NAVIGATED", one.getOutcome());
        assertEquals("S2", one.getToScreen());
        assertEquals(List.of("welcome|" + id("oneplayer"), "welcome|" + id("oneplayer")), app.tapped.subList(0, 2),
                "the tap the ad got in the way of, then the same tap once the ad was closed");
    }

    @Test
    void adScreensAreRecognised() {
        assertTrue(com.capstone.platform.runner.execution.TransientScreens.isAd("com.mopub.mobileads.MoPubActivity"));
        assertEquals("AdActivity", com.capstone.platform.runner.execution.TransientScreens.name("com.google.android.gms.ads.AdActivity"));
        assertEquals("MoPubBrowser", com.capstone.platform.runner.execution.TransientScreens.name("com.mopub.common.MoPubBrowser"));
        assertNull(com.capstone.platform.runner.execution.TransientScreens.name(".WelcomeActivity"));
        assertFalse(com.capstone.platform.runner.execution.TransientScreens.isAd("com.optimesoftware.tictactoe.free.Options"));
    }

    /** Runs a generated test the way the runner does, on a freshly installed copy of the fake app. */
    private static void runOnFreshInstall(TestCase tc, FakeApp app) {
        app.promoUntil = 0; // the runner waits for the promo screen before each step
        for (TestStep st : tc.getSteps()) {
            String where = tc.getName() + ", step " + st.getOrder() + " (" + show(st) + ") on " + app.current;
            switch (st.getAction()) {
                case "WAIT" -> {
                    if (st.getTarget() != null) assertNotNull(app.node(st.getTarget()), where);
                }
                case "CLICK" -> assertDoesNotThrow(() -> app.tap(st.getTarget()), where);
                case "ASSERT" -> {
                    FakeApp.Node n = app.node(st.getTarget());
                    assertNotNull(n, where);
                    if (st.getValue() != null) assertEquals(st.getValue(), n.text(), where);
                }
                case "BACK" -> app.back();
                default -> fail("unexpected step in " + where);
            }
        }
    }

    private static String show(TestStep st) {
        return st.getAction() + (st.getTarget() != null ? " " + st.getTarget() : "")
                + (st.getValue() != null && !"WAIT".equals(st.getAction()) ? " = " + st.getValue() : "");
    }

    @Test
    void idWordsAreMatchedLikeLabels() {
        assertEquals(List.of("btn", "rate", "app"), AppExplorer.idTokens("btnRateApp"));
        assertEquals(List.of("more", "games"), AppExplorer.idTokens("more_games"));
        assertEquals("start", AppExplorer.prettyId("imgstart1"));
        assertEquals("first move circle", AppExplorer.prettyId("firstMoveCircle1"));
        assertEquals("Tic Tac Toe Board", AppExplorer.humanize("com.x.TicTacToeBoard"));
        assertEquals("Main Menu", AppExplorer.humanize(".ui.MainMenuActivity"));
    }

    private static Transition find(AppExploration exp, String from, String locator) {
        return exp.getTransitions().stream()
                .filter(t -> from.equals(t.getFromScreen()) && locator.equals(t.getLocator()))
                .findFirst().orElseThrow(() -> new AssertionError("no tap on " + locator + " from " + from
                        + " in " + exp.getTransitions()));
    }
}
