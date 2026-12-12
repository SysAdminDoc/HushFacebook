/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Select text Facebook doesn't copy (#715). A profile's intro, like most text outside a post, takes
 * no hold at all, so there's no copy for {@link PostTextSelect} to open. With the switch on, a hold
 * that {@link PostLongPress} timed to the long-press time opens the text under the finger in the
 * same box, when nothing there takes a tap or a hold and it sits in a list that scrolls up and down.
 *
 * <p>The text is what the view under the finger draws: a TextView's text, or every text a Litho host
 * lists (ComponentHost.getTextContent, which 583 keeps by name), one per line, since a host doesn't
 * say which of its texts sits where. Anything that takes the touch (a button, a name, a post's text,
 * which copies itself, a photo with its own long press) stays Facebook's, and so do a feed video, a
 * bar, a full-size page such as a reel, and a carousel, pager or scroller. A hold this opens the box
 * for takes the rest of its gesture from Facebook, so the lift taps nothing and the list doesn't move.
 */
public final class HeldText {
    private static final String FAMILY = FamilyNames.REEL_GESTURES;

    /** Counted for each box a hold on text opened. */
    static final String OPENED = "held text opened to select";
    /** Counted for each hold on text whose box couldn't open, the screen being gone. */
    static final String NO_SCREEN = "held text: no screen to open on";

    private HeldText() {
    }

    /** Whether the switch is on. The readiness check comes first. */
    static boolean on() {
        return Utils.settingsReady() && Settings.SELECT_HELD_TEXT.get();
    }

    /**
     * A hold at the screen point ([x], [y]) inside [root] reached the long-press time: opens the text
     * there to select when it's this one's. Says whether the box opened, so the rest of the gesture
     * is taken from Facebook. Never throws.
     */
    static boolean open(View root, int x, int y) {
        try {
            if (!on()) return false;
            String text = textAt(root, x, y);
            if (text == null) return false;
            if (!PostTextSelect.showOnScreen(text)) {
                HookStatus.counted(FAMILY, NO_SCREEN);
                return false;
            }
            HookStatus.counted(FAMILY, OPENED);
            Logger.printDebug(() -> "Held text: " + OPENED + ", " + text.length() + " characters");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "held text select", failure);
            return false;
        }
    }

    /**
     * The text a hold at the screen point ([x], [y]) inside [root] is on, or null when the hold there
     * is Facebook's: something takes the touch, a feed video plays there, it isn't in a list that
     * scrolls up and down or it's a full-size page of one, or nothing there draws text.
     */
    @Nullable
    static String textAt(View root, int x, int y) {
        View view = PostLongPress.hit(root, x, y);
        if (view == null || view.isClickable() || view.isLongClickable() || view instanceof SeekBar) return null;
        if (FeedVideoHold.videoUnder(root, x, y)) return null;
        String text = textOf(view);
        if (text == null || !inList(view)) return null;
        return text;
    }

    /**
     * Whether [view] sits in a row of a list that scrolls up and down, the row not a full-size page,
     * with no carousel, pager or scroller between them.
     */
    private static boolean inList(View view) {
        for (View on = view; ; ) {
            ViewParent parent = on.getParent();
            if (!(parent instanceof View)) return false;
            View up = (View) parent;
            if (PostLongPress.isNamed(up, PostLongPress.LIST)) {
                if (!up.canScrollVertically(1) && !up.canScrollVertically(-1)) return false;
                return !PostLongPress.isPage(on, (ViewGroup) up);
            }
            if (PostLongPress.isScroller(up)) return false;
            on = up;
        }
    }

    /**
     * The text [view] draws, trimmed: a TextView's, or a Litho host's texts one per line. Null when
     * it draws none or its texts can't be read.
     */
    @Nullable
    static String textOf(View view) {
        if (view instanceof TextView) return trimmed(((TextView) view).getText());
        List<?> drawn;
        try {
            Object content = view.getClass().getMethod("getTextContent").invoke(view);
            if (!(content instanceof List)) return null;
            drawn = (List<?>) content;
        } catch (ReflectiveOperationException | SecurityException e) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Object item : drawn) {
            if (!(item instanceof CharSequence)) continue;
            String line = trimmed((CharSequence) item);
            if (line == null) continue;
            if (text.length() > 0) text.append('\n');
            text.append(line);
        }
        return text.length() == 0 ? null : text.toString();
    }

    @Nullable
    private static String trimmed(@Nullable CharSequence text) {
        if (text == null) return null;
        String trimmed = text.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
