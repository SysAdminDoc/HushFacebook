/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.SharedPreferences;
import android.graphics.Outline;
import android.graphics.Rect;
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
import app.morphe.extension.shared.settings.HushfacebookPause;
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
 *
 * <p>Each media frame is also kept to its own box, the switch on or off (#698): a photo drew over
 * the profile picture and name at the top of its post, as a 4:5 photo laid out centered in a square
 * box does when nothing on the way up clips it, and the button row, drawn after it, hid its bottom.
 * The frame gets clip bounds of its own size. Only what's inside the frame is cut: the S22's video
 * posts lay the frame over the bottom of the text's host above it, so the frame keeps its whole box
 * there. It isn't proven which view Facebook left unclipped on the reporter's phone; this cuts at
 * the frame either way. A frame Facebook clips
 * itself keeps Facebook's clip, a photo scaled or moved in place, as a zoom does, isn't cut while
 * it is, and a frame that stops being media, or every frame once Hushfacebook pauses, gets its
 * clip taken off.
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

    /** Counted under the patch's name once for each frame whose media ran past it and was cut there. */
    static final String KEPT_INSIDE = "Feed photo kept inside its frame";

    private static final String FAMILY = FamilyNames.PHOTO_CAROUSEL;

    /** The frames rounded here, each with the outline Facebook gave it. Main thread only, as drawing is. */
    private static final Map<View, Facebooks> ROUNDED_FRAMES = new WeakHashMap<>();

    /** The frames kept to their box here, each with the clip set. Main thread only, as drawing is. */
    private static final Map<View, Kept> KEPT = new WeakHashMap<>();

    private static volatile boolean logged;
    private static volatile boolean keptLogged;

    // A playing SurfaceView can update without Litho drawing its host again. Refresh the current
    // frames after the preference page has applied the change, including changes from Favorites.
    private static final Map<ViewGroup, Boolean> FEEDS = new WeakHashMap<>();
    /** The preferences {@link #CHANGED} listens to, so a fresh store (a test's) gets it too. */
    @Nullable
    private static SharedPreferences listeningTo;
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

    /** The clip a frame was kept to here, and whether it was counted. */
    private static final class Kept {
        @Nullable Rect clip;
        boolean counted;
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
     * The hook, first thing in a Litho host's dispatchDraw. Keeps [host] to its own box when it's a
     * post's media frame and rounds it when the switch is on too, and gives a frame clipped or
     * rounded here Facebook's clip and outline back otherwise.
     */
    public static void frame(ViewGroup host) {
        try {
            HookStatus.invoked(FAMILY);
            if (Utils.settingsReady() && Setting.preferences.preferences != listeningTo) {
                listeningTo = Setting.preferences.preferences;
                listeningTo.registerOnSharedPreferenceChangeListener(CHANGED);
            }
            ViewParent parent = host.getParent();
            if (parent instanceof View && isRow((View) parent) && parent.getParent() instanceof ViewGroup) {
                FEEDS.put((ViewGroup) parent.getParent(), Boolean.TRUE);
            }
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) {
                if (!ROUNDED_FRAMES.isEmpty()) putBack(host);
                if (!KEPT.isEmpty()) letOut(host);
                return;
            }
            boolean media = isMediaFrame(host);
            if (media) keepInside(host);
            else if (!KEPT.isEmpty()) letOut(host);
            if (!on()) {
                if (!ROUNDED_FRAMES.isEmpty()) putBack(host);
                return;
            }
            if (media) round(host);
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

    /**
     * Keeps [frame], a post's media frame, to its own box, unless Facebook clips it itself or its
     * media is scaled or moved in place.
     */
    private static void keepInside(ViewGroup frame) {
        Kept kept = KEPT.get(frame);
        Rect current = frame.getClipBounds();
        if (current != null && (kept == null || !current.equals(kept.clip))) {
            // Facebook's own clip, which stays.
            if (kept != null) KEPT.remove(frame);
            return;
        }
        if (kept == null) {
            kept = new Kept();
            KEPT.put(frame, kept);
        }
        if (moved(frame)) {
            if (kept.clip != null) {
                frame.setClipBounds(null);
                kept.clip = null;
            }
            return;
        }
        Rect wanted = new Rect(0, 0, frame.getWidth(), frame.getHeight());
        if (!wanted.equals(kept.clip)) {
            frame.setClipBounds(wanted);
            kept.clip = wanted;
        }
        if (kept.counted || !runsPast(frame)) return;
        kept.counted = true;
        HookStatus.counted(FAMILY, KEPT_INSIDE);
        if (!keptLogged) {
            keptLogged = true;
            Logger.printDebug(() -> "Rounded feed media: a post's media ran past its frame and was cut there");
        }
    }

    /** Whether one of [frame]'s children is laid out past its edges. */
    static boolean runsPast(ViewGroup frame) {
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            if (child.getLeft() < 0 || child.getTop() < 0 || child.getRight() > frame.getWidth()
                    || child.getBottom() > frame.getHeight()) return true;
        }
        return false;
    }

    /** Whether something in [frame], a child or one of its children, is scaled or moved in place. */
    static boolean moved(ViewGroup frame) {
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (movedItself(child)) return true;
            if (!(child instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) child;
            for (int j = 0; j < group.getChildCount(); j++) {
                if (movedItself(group.getChildAt(j))) return true;
            }
        }
        return false;
    }

    private static boolean movedItself(View view) {
        return view.getScaleX() != 1f || view.getScaleY() != 1f
                || view.getTranslationX() != 0f || view.getTranslationY() != 0f;
    }

    /** Takes the clip set here off [view], unless something else set its clip since. */
    private static void letOut(View view) {
        Kept kept = KEPT.remove(view);
        if (kept == null || kept.clip == null) return;
        if (kept.clip.equals(view.getClipBounds())) view.setClipBounds(null);
    }

    /** Puts Facebook's outline back on [view] when it was rounded here. */
    private static void putBack(View view) {
        Facebooks facebooks = ROUNDED_FRAMES.remove(view);
        if (facebooks == null) return;
        view.setOutlineProvider(facebooks.provider);
        view.setClipToOutline(facebooks.clip);
    }
}
