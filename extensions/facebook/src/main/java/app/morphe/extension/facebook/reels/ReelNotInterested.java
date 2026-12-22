/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The Not interested button beside a reel (D#763), one of the buttons Download any reel adds to the
 * sidebar.
 *
 * <p>Facebook has the choice already, two taps away: hold the reel down, then tap Not interested.
 * That row calls one static method with the session, the reel and the row's own constant. The patch
 * hands the button's tap to the same method with the same constant, so the reel is marked by
 * Facebook's own code, with its own Undo, and nothing here sends or stores anything. The button is
 * built only while its switch is on, and only a tap on it marks a reel.
 *
 * <p>A build where any part of that method's call isn't found leaves {@link #filled} false, and its
 * reels get no such button.
 */
public final class ReelNotInterested {
    private static final String FAMILY = FamilyNames.REEL_DOWNLOAD;

    /** Counted under the patch's name each time a tap is handed to Facebook's own Not interested. */
    static final String MARKED = "reel marked Not interested from its button";

    /** Counted each time a tap had no reel to hand over. */
    static final String NOT_HANDED = "Not interested tap without a reel";

    /** What the button's own failures are reported as. */
    static final String TAP = "Not interested button";

    /** A test's answer to {@link #filled}. Never set on a phone. */
    static volatile boolean filledForTests;

    /** A test's stand-in for Facebook's Not interested, the filled {@link #mark}. Never set on a phone. */
    @Nullable
    static volatile Consumer<Object[]> markForTests;

    private ReelNotInterested() {
    }

    /**
     * Whether a reel's sidebar gets the button: its switch is on and this build's Not interested was
     * found. Asked by the sidebar as it's built, and again by the helper before it builds this
     * button. Off, paused, before the settings are ready, or when anything here fails, it's no.
     * Never throws.
     */
    public static boolean notInterestedButton() {
        try {
            return filled() && Utils.settingsReady() && Settings.REEL_NOT_INTERESTED_BUTTON.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAP, failure);
            return false;
        }
    }

    /** The button's name, in the phone's language, which a screen reader says. Never throws. */
    public static String notInterestedLabel() {
        try {
            return L10n.t("Not interested");
        } catch (Throwable failure) {
            return "Not interested";
        }
    }

    /**
     * What the button's handlers carry in place of the reel's player: the session and the sidebar's
     * scoped context, which Facebook's Not interested takes beside the reel. Never throws.
     */
    public static Object target(Object session, Object scoped) {
        return new Object[]{session, scoped};
    }

    /**
     * The button's tap on the reel whose props are [reel], with what {@link #target} made for it. A
     * tap Facebook's code couldn't take says so in a toast. Never throws.
     */
    public static void tapped(@Nullable Object target, @Nullable Object reel) {
        try {
            HookStatus.invoked(FAMILY);
            if (!(target instanceof Object[]) || ((Object[]) target).length != 2 || reel == null || !filled()) {
                HookStatus.counted(FAMILY, NOT_HANDED);
                failed();
                return;
            }
            Object[] held = (Object[]) target;
            mark(held[0], held[1], reel);
            HookStatus.bound(FAMILY, TAP);
            HookStatus.counted(FAMILY, MARKED);
            Logger.printDebug(() -> "Reel Not interested: handed to Facebook from the button");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAP, failure);
            Logger.printException(() -> "Reel Not interested: the button could not mark the reel", failure);
            failed();
        }
    }

    private static void failed() {
        try {
            Utils.showToastShort(L10n.t("Couldn't start that. Try again in a moment."));
        } catch (Throwable ignored) {
            // The tap runs in Facebook's own click dispatch, so nothing leaves it.
        }
    }

    // ---------------------------------------------------------------- stubs the patch fills

    /** Filled in by the patch to answer true once {@link #mark} is filled. */
    static boolean filled() {
        return filledForTests;
    }

    /**
     * Filled in by the patch: the method Facebook's own Not interested row calls, for the reel whose
     * props are [reel], with the [session] and the [scoped] context of the sidebar it's drawn in.
     */
    static void mark(Object session, Object scoped, Object reel) {
        Consumer<Object[]> marker = markForTests;
        if (marker != null) marker.accept(new Object[]{session, scoped, reel});
    }
}
