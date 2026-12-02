package com.capstone.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What the app really looks like on the device: the screens the explorer reached after installing
 * and launching an uploaded APK, the elements on each screen (with a locator the runner can use),
 * and which tap led to which screen. Test cases are generated from this, so their locators are real.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "app_explorations")
public class AppExploration {

    @Id
    private String id;

    @Indexed
    private String projectId;

    @Indexed
    private String appVersionId;

    /** RUNNING, COMPLETED, FAILED */
    private String status;

    private String packageName;
    private String launchActivity;
    private String device;
    /** Why exploring failed, or why it stopped early (then the status is still COMPLETED). */
    private String errorMessage;
    private String logArtifactRef;

    /** Time from launch until the first screen was ready, in milliseconds. */
    private Long launchMillis;

    /**
     * Screens that showed for a while and went away by themselves (splash, promo, ad), by activity
     * name. Tests wait these out.
     */
    @Builder.Default
    private List<String> transientScreens = new ArrayList<>();

    /** Latest time after a launch that a transient screen was still showing, in milliseconds. */
    private Long lastTransientMillis;

    @Builder.Default
    private List<Screen> screens = new ArrayList<>();

    @Builder.Default
    private List<Transition> transitions = new ArrayList<>();

    private Instant startedAt;
    private Instant completedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Screen {
        /** S1, S2, ... in the order they were first seen; S1 is the screen after launch. */
        private String key;
        private String title;
        private String activity;
        /** Number of taps from the first screen. */
        private int depth;
        /** Locators tapped, starting on S1, to reach this screen. */
        @Builder.Default
        private List<String> path = new ArrayList<>();
        private String screenshotRef;
        private String pageSourceRef;
        @Builder.Default
        private List<Element> elements = new ArrayList<>();
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Element {
        /** A target the runner accepts, unique on this screen: resource id, text=..., or ~label. */
        private String locator;
        private String className;
        private String resourceId;
        private String text;
        private String contentDesc;
        private boolean clickable;
        private boolean editable;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Transition {
        private String fromScreen;
        /** The locator that was tapped. */
        private String locator;
        /** Human label of the tapped element (its text, label or id). */
        private String label;
        /** Destination screen key, or null when nothing changed or the app was left. */
        private String toScreen;
        /**
         * NAVIGATED (another screen), CHANGED (same screen, something on it changed: a toggle, a
         * selection), NO_CHANGE, LEFT_APP or TAP_FAILED.
         */
        private String outcome;
        /** For a tap that opened a new screen: whether pressing back returned to {@code fromScreen}. */
        private boolean backReturns;
        /** Locators on the destination that match nothing on the screen the tap started from. */
        @Builder.Default
        private List<String> toOnlyLocators = new ArrayList<>();
        /** Locators on the starting screen that match nothing on the destination. */
        @Builder.Default
        private List<String> fromOnlyLocators = new ArrayList<>();
    }
}
