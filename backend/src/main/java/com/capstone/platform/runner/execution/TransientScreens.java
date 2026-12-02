package com.capstone.platform.runner.execution;

import java.util.List;
import java.util.Locale;

/**
 * Screens an app shows for a while that close by themselves: splash screens, promo screens and
 * full-screen ads. Tests and the app explorer wait these out instead of acting on them.
 */
public final class TransientScreens {

    /** Activities with one of these words in their name are expected to close by themselves. */
    public static final List<String> WORDS = List.of("splash", "promo", "interstitial", "adactivity",
            "advert", "loading");

    /** The Wait button of Android's "... isn't responding" dialog. */
    public static final String ANR_WAIT_BUTTON = "android:id/aerr_wait";

    private TransientScreens() {}

    /** The activity's short name if it looks like a transient screen, else null. */
    public static String name(String activity) {
        if (activity == null || activity.isBlank()) return null;
        String simple = activity.substring(activity.lastIndexOf('.') + 1);
        String lower = simple.toLowerCase(Locale.ROOT);
        return WORDS.stream().anyMatch(lower::contains) ? simple : null;
    }
}
