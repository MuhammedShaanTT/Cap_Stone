package com.capstone.platform.runner.explore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    boolean closed;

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

    private boolean promoShowing() {
        return ticker.nowMillis() < promoUntil;
    }

    @Override
    public String pageSource() {
        if (promoShowing()) {
            return xml(List.of(new Node("android.widget.ImageView", null, null, false)));
        }
        return xml(screens.get(current).nodes());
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
        return promoShowing() ? ".PromoScreen" : screens.get(current).activity();
    }

    @Override
    public void tap(String target) {
        tapped.add(current + "|" + target);
        String next = taps.get(current + "|" + target);
        if (next == null) {
            throw new IllegalStateException("no element matches " + target + " on " + current);
        }
        if (next.equals(history.peek())) {
            history.pop(); // like finish(): back to the previous screen
        } else if (!next.equals(current)) {
            history.push(current);
        }
        current = next;
    }

    @Override
    public void back() {
        current = history.isEmpty() ? "launcher" : history.pop();
    }

    @Override
    public void relaunch(String packageName) {
        relaunches++;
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
