package com.capstone.platform.runner.explore;

import com.capstone.platform.model.AppExploration;
import com.capstone.platform.model.AppExploration.Screen;
import com.capstone.platform.model.AppExploration.Transition;
import com.capstone.platform.model.AppVersion;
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
