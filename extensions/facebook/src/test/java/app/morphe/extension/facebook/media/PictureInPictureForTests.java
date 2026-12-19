/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;

import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;

/** Runs the picture-in-picture hooks the way a phone on Android 12 with the feature would. */
public final class PictureInPictureForTests {
    private PictureInPictureForTests() {
    }

    /** Whether the check says yes for an activity on Android 12 with the phone's feature on. */
    public static boolean allowsWithTheFeature() {
        return allows(Build.VERSION_CODES.S, true);
    }

    /** Whether the Reels viewer's gate says yes on Android 12. */
    public static boolean surfaceAllows() {
        return surfaceAllows(Build.VERSION_CODES.S);
    }

    /** Whether the full-screen Watch viewer's flag, which Facebook answered no, comes out yes on Android 12. */
    public static boolean immersiveAllows() {
        return immersiveAllows(Build.VERSION_CODES.S, false);
    }

    static boolean immersiveAllows(int apiLevel, boolean answer) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            return PictureInPicture.immersiveAllowed(answer);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    /** Whether the Video tab's copy of the Reels viewer's gate, which Facebook answered no, comes out yes on Android 12. */
    public static boolean homeGateAllows() {
        return homeGateAllows(Build.VERSION_CODES.S, false);
    }

    /** Whether the Video tab's deep-dive flag, which Facebook answered no, comes out yes on Android 12. */
    public static boolean homeFlagAllows() {
        return homeFlagAllows(Build.VERSION_CODES.S, false);
    }

    static boolean homeGateAllows(int apiLevel, boolean answer) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            return PictureInPicture.homeGateAllowed(answer);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    static boolean homeFlagAllows(int apiLevel, boolean answer) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            return PictureInPicture.homeFlagAllowed(answer);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    /**
     * Whether a reel's More sheet on a screen just armed, on Android 12 with the phone's feature,
     * gets the Picture-in-picture row. Forgets the arming after.
     */
    public static boolean offersTheMenuRow() {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true);
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = Build.VERSION_CODES.S;
        try {
            Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
            PictureInPicture.armed(activity, new Object(), null);
            return PictureInPictureRow.forSheet(activity) != null;
        } finally {
            PictureInPicture.forget();
            PictureInPicture.apiLevel = was;
        }
    }

    /**
     * Whether a screen just armed, on Android 12 with the phone's feature, is the one the floating
     * button belongs on. Forgets the arming after.
     */
    public static boolean offersTheButton() {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true);
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = Build.VERSION_CODES.S;
        try {
            Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
            PictureInPicture.armed(activity, new Object(), null);
            return PictureInPicture.buttonScreen() == activity;
        } finally {
            PictureInPicture.forget();
            PictureInPicture.apiLevel = was;
        }
    }

    static boolean allows(int apiLevel, boolean feature) {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, feature);
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            Activity activity = Robolectric.buildActivity(Activity.class).get();
            return PictureInPicture.allowed(activity);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    /**
     * Takes [views] through the window on [apiLevel] the way Facebook does: the viewer, opened
     * [openings] times on the way in, hides each one, and its picture-in-picture handler shows each
     * one again on the way back.
     */
    static void throughTheWindow(int apiLevel, int openings, View... views) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            for (int opened = 0; opened < openings; opened++) {
                for (View view : views) {
                    PictureInPicture.hiding(view);
                    view.setVisibility(View.GONE);
                }
            }
            for (View view : views) PictureInPicture.shownAgain(view, View.VISIBLE);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    /** What the Reels viewer's arming step reads as the reel's video id, [read], becomes when it was asked to arm for [asked], on Android 12. */
    public static String armingVideo(String asked, String read) {
        return armingVideo(Build.VERSION_CODES.S, asked, read);
    }

    /** Whether a reel the Reels viewer has no data for is armed by the video id its step was asked for, on Android 12 (#715). */
    public static boolean armsAReelWithNoData() {
        return "2041".equals(armingVideo("2041", null));
    }

    static String armingVideo(int apiLevel, String asked, String read) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            PictureInPicture.armingFor(asked);
            return PictureInPicture.armingVideo(read);
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }

    static boolean surfaceAllows(int apiLevel) {
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = apiLevel;
        try {
            return PictureInPicture.surfaceAllowed();
        } finally {
            PictureInPicture.apiLevel = was;
        }
    }
}
