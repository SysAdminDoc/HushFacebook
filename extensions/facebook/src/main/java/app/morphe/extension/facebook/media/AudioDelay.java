/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.reels.PostTextSelect;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.ShimmerTitle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Audio delay (#696). Facebook's players time a video's picture by its sound: each audio renderer
 * is the player's clock, and it reads that clock from its audio output, which says how far into the
 * video the sound has played. The picture's renderer then shows each frame when the clock reaches
 * it. Each of those reads hands its answer here first, in microseconds, and the renderer goes on
 * with what comes back.
 *
 * <p>Moving the clock moves the picture and leaves the sound alone. A clock read later than the
 * sound (a positive delay) brings each frame in earlier, so the sound comes that much after the
 * picture; a negative delay holds the picture back, so the sound comes first. That's the way round
 * video players' audio delay settings work. A change shows on the video that's playing: a later
 * sound drops the frames it skips past, and an earlier one holds the picture until the sound
 * catches up, since the renderer never lets its clock run backwards.
 *
 * <p>The audio output answers {@link Long#MIN_VALUE} before it has played anything, which the
 * renderer reads as no position yet, so that answer goes back as it came. Nothing here may throw
 * into Facebook's player: with the switch off, paused, before the settings are ready or when
 * anything here fails, the read comes back as it was.
 */
public final class AudioDelay {
    /** The furthest the sound can be moved either way, in milliseconds. */
    public static final int MAX_MS = 1000;

    /** The most characters the row takes: a minus sign and the four digits of {@link #MAX_MS}. */
    public static final int MAX_CHARS = 5;

    /** Counted each time a clock read is moved. */
    static final String SHIFTED = "Audio clock read moved";

    private static final String FAMILY = FamilyNames.AUDIO_DELAY;

    /** The row's text the delay was last worked out from, and that delay in microseconds. */
    @Nullable
    private static volatile Parsed parsed;

    /** The delay the last move was logged for, so each delay is logged once. */
    private static volatile long loggedUs;

    // The renderer reads this on every clock tick. Keep a choice on the playback it belongs to,
    // so even a late dialog callback after a swipe can only update the old playback.
    @Nullable private static volatile AudioDelay playing;
    private final String id;
    @Nullable private volatile Integer overrideMs;

    private AudioDelay(String id) {
        this.id = id;
    }

    /** A pause or seek can start the same video again. A different or unidentified video resets it. */
    static void started(@Nullable Object player) {
        try {
            ResumePlayback.Facts facts = player != null && Utils.settingsReady() && Settings.AUDIO_DELAY.get()
                    ? ResumePlayback.facts(player) : null;
            AudioDelay last = playing;
            if (facts == null || facts.ad || facts.gif || facts.audioOnly) playing = null;
            else if (last == null || !last.id.equals(facts.videoId)) playing = new AudioDelay(facts.videoId);
        } catch (Throwable failure) {
            playing = null;
            HookStatus.threw(FAMILY, "video start", failure);
        }
    }

    /** Handler for this video's More sheet or post menu. The sheet sometimes omits its id. */
    @Nullable
    public static AudioDelay forReel(@Nullable String id) {
        try {
            AudioDelay current = playing;
            return current != null && (id == null || id.isEmpty() || current.id.equals(id))
                    && Utils.settingsReady() && Settings.AUDIO_DELAY.get() ? current : null;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "video menu", failure);
            return null;
        }
    }

    public String title() {
        try {
            return L10n.t("Sound delay");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "menu title", failure);
            return "Sound delay";
        }
    }

    /** Called through the More sheet's click interface. */
    public void run() {
        open(TapToPlay.currentScreen());
    }

    public void open(@Nullable Activity screen) {
        try {
            if (screen == null || screen.isFinishing() || screen.isDestroyed() || forReel(id) != this) return;
            AlertDialog.Builder builder = new AlertDialog.Builder(screen, PostTextSelect.dark(screen)
                    ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
            EditText input = new EditText(builder.getContext());
            input.setId(android.R.id.edit);
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
            input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_CHARS)});
            input.setText(String.valueOf(delayUs(id) / 1000));
            input.setSelectAllOnFocus(true);
            AlertDialog dialog = builder.setTitle(title())
                    .setMessage(L10n.f("How many milliseconds the sound plays after the picture, up to %1$s. Put a minus sign in "
                            + "front to play the sound that much before the picture instead. Leave it blank for 0.", MAX_MS))
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (box, which) -> {
                        if (forReel(id) == this) overrideMs = ms(input.getText().toString());
                    })
                    .setNeutralButton(L10n.t("Reset to defaults"), (box, which) -> overrideMs = null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            ShimmerTitle.wearTitleOf(dialog);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "sound delay editor", failure);
        }
    }

    /** A renderer with no known owner still gets the saved delay. */
    public static long shift(long positionUs) {
        return shift(null, positionUs);
    }

    /** The renderer supplies its own request's id, including a final read as another video starts. */
    public static long shift(@Nullable String videoId, long positionUs) {
        if (positionUs == Long.MIN_VALUE) return positionUs;
        try {
            long delayUs = delayUs(videoId);
            if (delayUs == 0) return positionUs;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "audio clock");
            HookStatus.counted(FAMILY, SHIFTED);
            if (loggedUs != delayUs) {
                loggedUs = delayUs;
                Logger.printDebug(() -> "Audio delay: each audio clock read moved by " + delayUs / 1000 + " ms");
            }
            return positionUs + delayUs;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "audio clock", failure);
            return positionUs;
        }
    }

    /** The delay to apply now, in microseconds: 0 with the switch off, paused or before the settings are ready. */
    private static long delayUs(@Nullable String videoId) {
        if (!Utils.settingsReady() || !Settings.AUDIO_DELAY.get()) return 0;
        AudioDelay current = playing;
        Integer local = current != null && current.id.equals(videoId) ? current.overrideMs : null;
        if (local != null) return local * 1000L;
        String text = Settings.AUDIO_DELAY_MS.get();
        Parsed last = parsed;
        if (last != null && last.text.equals(text)) return last.us;
        long us = ms(text) * 1000L;
        parsed = new Parsed(text, us);
        return us;
    }

    /**
     * The delay [text] gives, in milliseconds: its number held to {@link #MAX_MS} either way, and 0
     * for a blank row or anything {@link #clean} wouldn't keep.
     */
    public static int ms(@Nullable String text) {
        String clean = clean(text);
        if (clean.isEmpty()) return 0;
        int value = Integer.parseInt(clean);
        return Math.max(-MAX_MS, Math.min(MAX_MS, value));
    }

    /**
     * [typed] as the row stores it: an optional minus sign, then digits with no leading zero, at most
     * {@link #MAX_CHARS} characters in all, and a minus zero as 0. Anything else, a lone minus sign
     * included, is stored as blank, which is no delay.
     */
    public static String clean(@Nullable String typed) {
        if (typed == null) return "";
        String trimmed = typed.trim();
        boolean negative = trimmed.startsWith("-");
        String digits = negative ? trimmed.substring(1) : trimmed;
        if (digits.isEmpty() || trimmed.length() > MAX_CHARS) return "";
        for (int index = 0; index < digits.length(); index++) {
            char c = digits.charAt(index);
            if (c < '0' || c > '9') return "";
        }
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') start++;
        String number = digits.substring(start);
        return negative && !number.equals("0") ? "-" + number : number;
    }

    static void resetForTests() {
        playing = null;
        parsed = null;
        loggedUs = 0;
    }

    private static final class Parsed {
        final String text;
        final long us;

        Parsed(String text, long us) {
            this.text = text;
            this.us = us;
        }
    }
}
