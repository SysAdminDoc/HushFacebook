/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.SharedPreferences;
import android.graphics.Outline;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Rounded feed photos and videos (#690): the frame Facebook draws a post's photo, album or video
 * in gets rounded corners, clipped by its outline, while the switch is on.
 *
 * <p>The S22 view trees (device pass 25, Facebook 58x) put every post in a row of the feed's list
 * ({@code android:id/list}), a LithoView, with two Litho hosts that hold one child each above the
 * post's column: a host whose children are the header, the text, the media frame and the button
 * row. A photo is a clickable host with no child views inside the media frame, an album a grid of
 * hosts, and a video Facebook's player under six more hosts. The media frame is the column's child
 * that spans its whole width below its top, isn't clickable itself and holds the media. The header
 * starts at the column's top, the text and the button row sit inside its padding, and a strip
 * under a post is far wider than tall, so none of those is taken. A text post on a colored
 * background is one clickable host with nothing inside on that same path, as wide as the column
 * below its top, and it's rounded too: a full-size one stayed square beside rounded photos (D#777).
 * Rows of reels, the stories tray and the reels in a
 * row of the feed are lists of their own inside a row, and their hosts never sit on that path.
 *
 * <p>The patch calls {@link #frame} first thing in each Litho host's {@code dispatchDraw}, so a
 * host Litho reuses for another part of a post is judged again each time it draws, and a frame
 * rounded here gets Facebook's own outline back when it stops being one, the switch goes off or
 * Hushfacebook pauses. Every host draws through here, so a host that isn't a frame costs a few
 * parent reads.
 */
public final class RoundedFeedMedia {

    private RoundedFeedMedia() {}

    /** Litho's host view, by name, as the other view walkers here match it. */
    static final String HOST = "com.facebook.litho.ComponentHost";

    /** The view each row of a Litho list is. */
    static final String ROW = "com.facebook.litho.LithoView";

    /** The corners, in dp. */
    static final float CORNER_DP = 20f;

    /** How many hosts of one child each can sit between a row and its post's column. */
    static final int MAX_WRAPPERS = 3;

    /** A frame this many times as wide as it is tall, or wider, is a strip, not media. */
    static final int STRIP_RATIO = 4;

    /** Counted under the patch's name each time a frame gets rounded corners. */
    static final String ROUNDED = "Feed photo or video rounded";

    private static final String FAMILY = FamilyNames.PHOTO_CAROUSEL;

    /** The frames rounded here, each with the outline Facebook gave it. Main thread only, as drawing is. */
    private static final Map<View, Facebooks> ROUNDED_FRAMES = new WeakHashMap<>();

    private static volatile boolean logged;

    // A playing SurfaceView can update without Litho drawing its host again. Refresh the current
    // frames after the preference page has applied the change, including changes from Favorites.
    private static final Map<ViewGroup, Boolean> FEEDS = new WeakHashMap<>();
    private static boolean listening;
    private static final SharedPreferences.OnSharedPreferenceChangeListener CHANGED = (prefs, key) -> {
        if (Settings.ROUNDED_FEED_MEDIA.key.equals(key)) Utils.runOnMainThread(RoundedFeedMedia::refresh);
    };

    private static void refresh() {
        if (!on()) {
            for (View frame : ROUNDED_FRAMES.keySet().toArray(new View[0])) putBack(frame);
            return;
        }
        // The settings page can hide the feed. Its rows are still attached and can be
        // shown again with their old display lists, without a new dispatchDraw.
        for (ViewGroup list : FEEDS.keySet()) {
            for (int i = 0; i < list.getChildCount(); i++) roundVisible(list.getChildAt(i));
        }
    }

    private static void roundVisible(View view) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE) return;
        if (isMediaFrame(view)) {
            round(view);
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) roundVisible(group.getChildAt(i));
    }

    /** The outline a frame had before it was rounded here. */
    private static final class Facebooks {
        final ViewOutlineProvider provider;
        final boolean clip;

        Facebooks(ViewOutlineProvider provider, boolean clip) {
            this.provider = provider;
            this.clip = clip;
        }
    }

    /** A rounded rectangle the size of the view. */
    static final ViewOutlineProvider CORNERS = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            float radius = CORNER_DP * view.getResources().getDisplayMetrics().density;
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
        }
    };

    /** Whether frames get rounded: the switch on, nothing paused, the settings ready. */
    static boolean on() {
        return Utils.settingsReady() && Settings.ROUNDED_FEED_MEDIA.get();
    }

    /**
     * The hook, first thing in a Litho host's dispatchDraw. Rounds [host] when it's a post's media
     * frame and the switch is on, and gives a frame rounded here Facebook's outline back otherwise.
     */
    public static void frame(ViewGroup host) {
        try {
            HookStatus.invoked(FAMILY);
            if (!listening && Utils.settingsReady()) {
                Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(CHANGED);
                listening = true;
            }
            ViewParent parent = host.getParent();
            if (parent instanceof View && isRow((View) parent) && parent.getParent() instanceof ViewGroup) {
                FEEDS.put((ViewGroup) parent.getParent(), Boolean.TRUE);
            }
            if (!on()) {
                if (!ROUNDED_FRAMES.isEmpty()) putBack(host);
                return;
            }
            if (isMediaFrame(host)) round(host);
            else if (!ROUNDED_FRAMES.isEmpty()) putBack(host);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "rounded media", failure);
        }
    }

    /**
     * Whether [view] is a post's media frame, on the path the class comment describes: a host that
     * holds the media and isn't clickable itself, or a colored background text post's clickable
     * host with nothing inside.
     */
    static boolean isMediaFrame(View view) {
        if (!isHost(view) || view.isClickable() != (((ViewGroup) view).getChildCount() == 0)) return false;
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0 || width >= height * STRIP_RATIO || view.getTop() <= 0) return false;
        ViewParent up = view.getParent();
        if (!(up instanceof View) || !isHost((View) up)) return false;
        ViewGroup column = (ViewGroup) up;
        if (column.getChildCount() < 2 || view.getLeft() != 0 || view.getRight() != column.getWidth()) return false;
        return rowAbove(column) != null;
    }

    /** The row of a feed list [column] belongs to, through hosts of one child each, or null. */
    @Nullable
    static View rowAbove(View column) {
        View inner = column;
        for (int depth = 0; depth <= MAX_WRAPPERS; depth++) {
            ViewParent parent = inner.getParent();
            if (!(parent instanceof View)) return null;
            View outer = (View) parent;
            if (isRow(outer)) return depth > 0 ? outer : null;
            if (!isHost(outer) || ((ViewGroup) outer).getChildCount() != 1) return null;
            inner = outer;
        }
        return null;
    }

    /** Whether [view] is a LithoView that is a row of a list. */
    private static boolean isRow(View view) {
        if (!ROW.equals(view.getClass().getName())) return false;
        ViewParent list = view.getParent();
        return list instanceof View && ((View) list).getId() == android.R.id.list;
    }

    private static boolean isHost(View view) {
        return view instanceof ViewGroup && HOST.equals(view.getClass().getName());
    }

    /** Gives [frame] the rounded outline, keeping Facebook's to put back. */
    private static void round(View frame) {
        if (ROUNDED_FRAMES.containsKey(frame)) return;
        ROUNDED_FRAMES.put(frame, new Facebooks(frame.getOutlineProvider(), frame.getClipToOutline()));
        frame.setOutlineProvider(CORNERS);
        frame.setClipToOutline(true);
        HookStatus.bound(FAMILY, "rounded media");
        HookStatus.counted(FAMILY, ROUNDED);
        if (!logged) {
            logged = true;
            Logger.printDebug(() -> "Rounded feed media: a post's media frame got rounded corners");
        }
    }

    /** Puts Facebook's outline back on [view] when it was rounded here. */
    private static void putBack(View view) {
        Facebooks facebooks = ROUNDED_FRAMES.remove(view);
        if (facebooks == null) return;
        view.setOutlineProvider(facebooks.provider);
        view.setClipToOutline(facebooks.clip);
    }
}
