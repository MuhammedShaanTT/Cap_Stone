package com.capstone.platform.runner.explore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A scripted Android app for explorer tests, shaped like the Tic Tac Toe APK it was tried on: a
 * promo screen that closes by itself after launch, a welcome screen with image buttons only, one-
 * and two-player setup screens, options and a game board with an ad banner.
 */
class FakeApp implements ExploreSession {

    static final String PKG = "com.optimesoftware.tictactoe.free";
    static final String LAUNCHER_PKG = "com.google.android.apps.nexuslauncher";

    static String id(String name) {
        return PKG + ":id/" + name;
    }

    record Node(String cls, String id, String text, boolean clickable) {}

    record Screen(String activity, List<Node> nodes) {}

    final Map<String, Screen> screens = new HashMap<>();
    /** "screen|locator" -> next screen. */
    final Map<String, String> taps = new HashMap<>();
    final List<String> tapped = new ArrayList<>();
    final Deque<String> history = new ArrayDeque<>();
    final FakeTicker ticker;
    String current = "welcome";
    long promoUntil;
    long promoMillis = 6000;
    int relaunches;
    int backPresses;
    boolean closed;

    /** Two Player as in the real app: toggles that swap one image for another, remembered like settings. */
    boolean realTwoPlayer;
    boolean circleFirst;
    boolean altPieces;
    boolean swapped;
    /** Make the toggles clickable buttons (tried first by the explorer) instead of image views. */
    boolean toggleButtonsFirst;
    final Map<String, Runnable> effects = new HashMap<>();

    /** A full-screen ad from an ad SDK: it opens after these "screen|locator" taps and closes on back. */
    static final String AD_ACTIVITY = "com.mopub.mobileads.MoPubActivity";
    final Set<String> adAfter = new HashSet<>();
    /** The ad pops up just as the next tap happens, so that tap misses. */
    boolean adBeforeNextTap;
    boolean adShowing;

    FakeApp(FakeTicker ticker) {
        this.ticker = ticker;
        this.promoUntil = ticker.nowMillis() + promoMillis;
        screens.put("welcome", new Screen(PKG + ".WelcomeActivity", List.of(
                new Node("android.widget.ImageButton", "oneplayer", null, true),
                new Node("android.widget.ImageButton", "twoplayer", null, true),
                new Node("android.widget.ImageButton", "moregames", null, true),
                new Node("android.widget.ImageView", "options", null, true))));
        screens.put("onePlayer", new Screen(PKG + ".OnePlayerActivity", List.of(
                new Node("android.widget.TextView", "difficultyLabel", "Difficulty", false),
                new Node("android.widget.ImageButton", "imgback", null, true),
                new Node("android.widget.ImageButton", "imgstart", null, true))));
        screens.put("twoPlayer", new Screen(PKG + ".TwoPlayerActivity", List.of(
                new Node("android.widget.EditText", "firstPlayer1", "Player 1", true),
                new Node("android.widget.EditText", "secondPlayer1", "Player 2", true),
                new Node("android.widget.ImageButton", "imgback1", null, true),
                new Node("android.widget.ImageButton", "imgstart1", null, true))));
        screens.put("options", new Screen(PKG + ".OptionsActivity", List.of(
                new Node("android.widget.TextView", "title", "Options", false),
                new Node("android.widget.CheckBox", "sound", "Sound", true),
                new Node("android.widget.ImageButton", "ok", null, true))));
        screens.put("board", new Screen(PKG + ".TicTacToeBoard", List.of(
                new Node("android.widget.ImageView", "imgview1", null, true),
                new Node("android.widget.ImageView", "imgview2", null, true),
                new Node("android.widget.TextView", "player1Score", " Player 1: 0", false),
                new Node("android.widget.ImageButton", "newgame", null, true),
                new Node("android.widget.FrameLayout", "adview", null, false))));
        screens.put("launcher", new Screen("com.android.launcher3.Launcher", List.of(
                new Node("android.widget.TextView", null, "Phone", true))));

        taps.put("welcome|" + id("oneplayer"), "onePlayer");
        taps.put("welcome|" + id("twoplayer"), "twoPlayer");
        taps.put("welcome|" + id("moregames"), "launcher");
        taps.put("welcome|" + id("options"), "options");
        taps.put("onePlayer|" + id("imgback"), "welcome");
        taps.put("onePlayer|" + id("imgstart"), "board");
        taps.put("twoPlayer|" + id("imgback1"), "welcome");
        taps.put("twoPlayer|" + id("imgstart1"), "board");
        taps.put("options|" + id("sound"), "options");
        taps.put("options|" + id("ok"), "welcome");
        taps.put("board|" + id("newgame"), "board");
    }

    /** The real Two Player screen's toggles; tapping one swaps it for its "selected" twin. */
    FakeApp useRealTwoPlayer() {
        realTwoPlayer = true;
        for (String toggle : List.of("firstMoveCircle1", "firstMoveCross1", "swap1", "piecesalt1", "piecesdef1")) {
            taps.put("twoPlayer|" + id(toggle), "twoPlayer");
        }
        effects.put("twoPlayer|" + id("firstMoveCircle1"), () -> circleFirst = true);
        effects.put("twoPlayer|" + id("firstMoveCross1"), () -> circleFirst = false);
        effects.put("twoPlayer|" + id("swap1"), () -> swapped = !swapped);
        effects.put("twoPlayer|" + id("piecesalt1"), () -> altPieces = true);
        effects.put("twoPlayer|" + id("piecesdef1"), () -> altPieces = false);
        return this;
    }

    List<Node> nodes(String screen) {
        if (realTwoPlayer && "twoPlayer".equals(screen)) {
            String toggle = toggleButtonsFirst ? "android.widget.ImageButton" : "android.widget.ImageView";
            return List.of(
                    new Node("android.widget.EditText", "firstPlayer1", swapped ? "Player 2" : "Player 1", true),
                    new Node("android.widget.EditText", "secondPlayer1", swapped ? "Player 1" : "Player 2", true),
                    new Node(toggle, circleFirst ? "firstMoveCross1" : "firstMoveCircle1", null, true),
                    new Node("android.widget.ImageView", circleFirst ? "firstMoveCircleSelected1" : "firstMoveCrossSelected1", null, false),
                    new Node(toggle, "swap1", null, true),
                    new Node(toggle, altPieces ? "piecesdef1" : "piecesalt1", null, true),
                    new Node("android.widget.ImageView", altPieces ? "piecealtsel1" : "piecedefsel1", null, false),
                    new Node("android.widget.ImageButton", "imgback1", null, true),
                    new Node("android.widget.ImageButton", "imgstart1", null, true));
        }
        return screens.get(screen).nodes();
    }

    /** The node a locator (a full resource id) points at on the current screen, if any. */
    Node node(String locator) {
        if (promoShowing() || adShowing) return null;
        return nodes(current).stream().filter(n -> n.id() != null && id(n.id()).equals(locator)).findFirst().orElse(null);
    }

    private boolean promoShowing() {
        return ticker.nowMillis() < promoUntil;
    }

    @Override
    public String pageSource() {
        if (promoShowing()) {
            return xml(List.of(new Node("android.widget.ImageView", null, null, false)));
        }
        if (adShowing) {
            return xml(List.of(new Node("android.widget.ImageView", null, null, true)));
        }
        return xml(nodes(current));
    }

    static String xml(List<Node> nodes) {
        StringBuilder sb = new StringBuilder("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n"
                + "<hierarchy index=\"0\" class=\"hierarchy\" rotation=\"0\" width=\"1080\" height=\"2400\">\n"
                + "<android.widget.FrameLayout class=\"android.widget.FrameLayout\" bounds=\"[0,0][1080,2400]\""
                + " clickable=\"false\" enabled=\"true\" displayed=\"true\">\n");
        int y = 200;
        for (Node n : nodes) {
            sb.append("<").append(n.cls()).append(" class=\"").append(n.cls()).append('"')
                    .append(" resource-id=\"").append(n.id() == null ? "" : id(n.id())).append('"')
                    .append(" text=\"").append(n.text() == null ? "" : n.text()).append('"')
                    .append(" content-desc=\"\" clickable=\"").append(n.clickable()).append('"')
                    .append(" enabled=\"true\" displayed=\"true\" bounds=\"[100,").append(y).append("][980,")
                    .append(y + 150).append("]\"/>\n");
            y += 200;
        }
        return sb.append("</android.widget.FrameLayout>\n</hierarchy>").toString();
    }

    @Override
    public byte[] screenshot() {
        return new byte[]{(byte) 0x89, 'P', 'N', 'G'};
    }

    @Override
    public String currentPackage() {
        return "launcher".equals(current) ? LAUNCHER_PKG : PKG;
    }

    @Override
    public String currentActivity() {
        if (promoShowing()) return ".PromoScreen";
        return adShowing ? AD_ACTIVITY : screens.get(current).activity();
    }

    @Override
    public void tap(String target) {
        tapped.add(current + "|" + target);
        if (adBeforeNextTap) {
            adBeforeNextTap = false;
            adShowing = true;
        }
        String key = current + "|" + target;
        String next = taps.get(key);
        if (next == null || node(target) == null) {
            throw new IllegalStateException("no element matches " + target + " on " + current);
        }
        Runnable effect = effects.get(key);
        if (effect != null) effect.run();
        if (adAfter.contains(key)) adShowing = true;
        if ("twoPlayer".equals(next) && !"twoPlayer".equals(current)) swapped = false; // names reset on entry
        if (next.equals(history.peek())) {
            history.pop(); // like finish(): back to the previous screen
        } else if (!next.equals(current)) {
            history.push(current);
        }
        current = next;
    }

    @Override
    public void back() {
        backPresses++;
        if (adShowing) {
            adShowing = false; // back closes the ad
            return;
        }
        current = history.isEmpty() ? "launcher" : history.pop();
    }

    @Override
    public void relaunch(String packageName) {
        relaunches++;
        adShowing = false;
        history.clear();
        current = "welcome";
        promoUntil = ticker.nowMillis() + promoMillis;
    }

    @Override
    public String appPackage() {
        return PKG;
    }

    @Override
    public String launchActivity() {
        return PKG + ".SplashActivity";
    }

    @Override
    public String device() {
        return "sdk_gphone16k_x86_64 Android 17 (emulator-5554)";
    }

    @Override
    public void close() {
        closed = true;
    }

    /** Time that only moves when the explorer sleeps. */
    static class FakeTicker implements AppExplorer.Ticker {
        long now;

        @Override
        public long nowMillis() {
            return now;
        }

        @Override
        public void sleep(long ms) {
            now += ms;
        }
    }
}
