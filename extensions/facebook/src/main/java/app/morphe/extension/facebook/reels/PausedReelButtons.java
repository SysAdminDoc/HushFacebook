/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The buttons over a paused reel or Watch video (#665): the play button, the two skips beside it (5 or
 * 10 seconds, as Facebook picks for the video) and the speaker the video controls can build, each on a gray circle.
 *
 * <ul>
 *   <li>{@link #circleColor} is called in place of the circle's {@code setColor}, in the controls'
 *       render (589) or the builder it calls (588), and paints it clear while the switch is on. The
 *       button keeps its size and place, so only the gray goes. {@link #circlePainted} does the same
 *       right after 591's shared color helper has painted the circle.</li>
 *   <li>{@link #speakerStyle} is handed the style the controls build the speaker with. A server flag
 *       can give it a dark chip with its own gray circle, and while the switch is on that becomes the
 *       bare icon the flag's other side gives, on the circle cleared above.</li>
 *   <li>{@link #showsSkipButtons} is handed, at the skip button builder's entry, the flag the builder
 *       checks first and answers null for. Both skips come from that builder, so false leaves both out,
 *       the way Facebook leaves them out for a video too short to skip.</li>
 *   <li>{@link #controlsSpeaker} is handed the controls' own answer to whether they build the speaker,
 *       before the Hide the speaker check. A server flag picks the controls or the corner under the side
 *       column for it, and the switch makes it the controls, right above the play button, with the
 *       corner's left out through {@link #takesFooterSpeaker}.</li>
 * </ul>
 */
public final class PausedReelButtons {
    /** The hook's name in the diagnostics report for the circles. */
    static final String CIRCLE_HOOK = "Paused video button circles";
    /** Counted each time a circle is painted clear. */
    static final String CIRCLE_CLEARED = "button circle cleared";

    /** The hook's name for the skip buttons. */
    static final String SKIP_HOOK = "Paused video skip buttons";
    /** Counted each time a skip button is left out. */
    static final String SKIP_LEFT_OUT = "skip button left out";

    /** The hook's name for the speaker in the video controls. */
    static final String SPEAKER_HOOK = "Speaker above the play button";
    /** Counted each time the controls are told to build the speaker. */
    static final String SPEAKER_MOVED = "speaker built above the play button";

    /** The hook's name for the speaker's own chip. */
    static final String SPEAKER_CHIP_HOOK = "Paused video speaker chip";
    /** Counted each time the speaker is built without its chip. */
    static final String SPEAKER_CHIP_DROPPED = "speaker chip left off";
    /** The sound toggle's style that draws the speaker on a dark chip. */
    static final String DARK_CHIP = "ACTION_CHIP_DARK";
    /** The sound toggle's style that draws the bare icon. */
    static final String ICON_BUTTON = "ICON_BUTTON";

    /** What {@link #controlsSpeakerHooked} answers until the patch fills it in. */
    static boolean controlsSpeakerHookedForTests;

    private PausedReelButtons() {
    }

    /**
     * Whether the patch found the controls' speaker check on this build. The patch replaces this body
     * with one answering true, so a build where the controls can't be told keeps the corner's speaker.
     */
    static boolean controlsSpeakerHooked() {
        return controlsSpeakerHookedForTests;
    }

    /**
     * Injection point, in place of the gray circle's {@code GradientDrawable.setColor(int)}: sets
     * {@code color}, or clear while Hide the circles behind video buttons is on. Never throws: on a failure
     * the circle gets Facebook's color.
     */
    public static void circleColor(GradientDrawable circle, int color) {
        circle.setColor(clearsCircles() ? Color.TRANSPARENT : color);
    }

    /**
     * Injection point, right after a shared helper has set the gray circle's color: paints it clear
     * while Hide the circles behind video buttons is on. Never throws: off, before the settings are
     * ready or on a failure the circle keeps the color it was given.
     */
    public static void circlePainted(GradientDrawable circle) {
        if (circle != null && clearsCircles()) circle.setColor(Color.TRANSPARENT);
    }

    private static boolean clearsCircles() {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, CIRCLE_HOOK);
            if (!Utils.settingsReady() || !Settings.HIDE_VIDEO_BUTTON_CIRCLES.get()) return false;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, CIRCLE_CLEARED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, CIRCLE_HOOK, failure);
            return false;
        }
    }

    /**
     * Injection point, in the video controls, right before the sound toggle is built: the style
     * Facebook picked for it. A server flag gives it the dark chip, which draws a gray circle of its
     * own around the speaker, or the bare icon on the circle {@link #circleColor} clears. While Hide
     * the circles behind video buttons is on, the dark chip becomes the bare icon. Never throws: off,
     * before the settings are ready or on a failure, Facebook's style stands.
     */
    public static Object speakerStyle(Object style) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, SPEAKER_CHIP_HOOK);
            if (!Utils.settingsReady() || !Settings.HIDE_VIDEO_BUTTON_CIRCLES.get()) return style;
            if (!(style instanceof Enum) || !DARK_CHIP.equals(((Enum<?>) style).name())) return style;
            Object[] all = ((Enum<?>) style).getDeclaringClass().getEnumConstants();
            if (all == null) return style;
            for (Object each : all) {
                if (each instanceof Enum && ICON_BUTTON.equals(((Enum<?>) each).name())) {
                    HookStatus.counted(FamilyNames.REEL_DECLUTTER, SPEAKER_CHIP_DROPPED);
                    return each;
                }
            }
            return style;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, SPEAKER_CHIP_HOOK, failure);
            return style;
        }
    }

    /**
     * Injection point, at the skip button builder's entry, handed the flag it answers null for when
     * false. An int, read non-zero as yes. Answers 0 while Hide the rewind and forward buttons is on. Never
     * throws: off, before the settings are ready or on a failure, Facebook's flag stands.
     */
    public static boolean showsSkipButtons(int shows) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, SKIP_HOOK);
            if (shows == 0 || !Utils.settingsReady() || !Settings.HIDE_VIDEO_SKIP_BUTTONS.get()) return shows != 0;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, SKIP_LEFT_OUT);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, SKIP_HOOK, failure);
            return shows != 0;
        }
    }

    /**
     * Injection point, in the video controls, handed their own answer to whether they build the
     * speaker, before {@link ReelDeclutter#showsSoundButton} gets it. An int, read non-zero as yes.
     * Answers yes while Speaker above the play button is on, so the controls build it whichever place
     * the server picked. Never throws: off, before the settings are ready or on a failure, Facebook's
     * answer stands.
     */
    public static boolean controlsSpeaker(int builds) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, SPEAKER_HOOK);
            if (builds != 0 || !movesSpeakerToControls()) return builds != 0;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, SPEAKER_MOVED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, SPEAKER_HOOK, failure);
            return builds != 0;
        }
    }

    /**
     * Whether the speaker goes to the video controls: the switch is on, this build's controls can be
     * told to build it, and Hide the speaker button is off (with it on there's no speaker to move).
     */
    static boolean movesSpeakerToControls() {
        return controlsSpeakerHooked() && Utils.settingsReady() && Settings.VIDEO_SPEAKER_ABOVE_PLAY.get()
                && !Settings.HIDE_REEL_SOUND_BUTTON.get();
    }

    /** Whether the corner under the side column leaves its speaker out, since the controls build it. */
    static boolean takesFooterSpeaker() {
        try {
            return movesSpeakerToControls();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, SPEAKER_HOOK, failure);
            return false;
        }
    }
}
