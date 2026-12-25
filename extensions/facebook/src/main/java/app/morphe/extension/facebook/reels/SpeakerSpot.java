/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Lines up the speaker over a paused reel or Watch video with the buttons it belongs to (#665, #594).
 * Seen on the S22 with 589 (2026-12-07, 1080 wide at 2.625):
 *
 * <pre>
 *   ViewGroup 0,76-1080,2116                 a reel's page
 *     ViewGroup 0,76-1080,2116               the video controls, once paused
 *       ViewGroup 481,844-599,962            the speaker, with Speaker above the play button on
 *       Button 287,1037-405,1155             rewind
 *       Button 450,1007-630,1187             play
 *       Button 675,1037-793,1155             forward
 *     ViewGroup 0,1012-1080,2116             the corner
 *       ViewGroup 0,1012-1080,1990
 *         ViewGroup 945,1012-1080,1956       the side column (like, comment, share, ..., three dots)
 *       Button 933,1937-1057,2061            the speaker, with the switch off
 * </pre>
 *
 * <p>With Speaker above the play button on, Facebook's controls put the speaker 45 px (17 dp) over the
 * play button's top. Each button draws its circle inside its own box, with room around it, so lining up
 * the boxes left the circles further apart than the gap and off center (#665, 2026-12-13: "The speaker
 * is not aligned vertically with the pause or play button"). Here the speaker's drawn circle sits
 * {@link #GAP_DP} dp over the play button's drawn circle, centered on it, wherever the play button is
 * laid out. What each button draws is read now and then ({@link #DRAWN_MS}); a button that draws
 * nothing that can be read lines up by its box. Both go by where they're drawn, translation
 * included: the controls' speaker carries a transition key ("mute_button_transition_key" in 589's
 * controls render), and Litho animates such a view by setting its X and Y. On 0.28.0 and 0.29.0 the
 * speaker sat exactly where Facebook puts it (#665, 2026-12-23, "Alignment is different"): a move of
 * its box was taken back by that translation, and the next frame saw the box lined up and left it.
 * With the switch off, the speaker in the corner sits 17 px left of the side column's middle; here
 * it's centered under the column.
 *
 * <p>Each layout, and a frame now and then ({@link #LOOK_MS}), looks for speakers in the views at least
 * three quarters of the window tall (a reel's page and the controls fill it; a feed's rows don't),
 * and each frame moves every speaker found by
 * as much as it's off, from where Facebook laid it out, so Facebook's next layout of it is followed.
 * The speaker is the only thing moved. Paused, before the settings are ready, without the patch, or
 * with Hide the speaker button on, nothing moves.
 */
public final class SpeakerSpot {
    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Speaker lined up";
    /** Counted each time a speaker is found and held. */
    static final String HELD = "speaker lined up with its buttons";
    /** The room between the speaker's drawn circle and the play button's. */
    static final int GAP_DP = 8;
    /** How long what a button draws is kept before it's read again. */
    static final long DRAWN_MS = 500;
    /** The least alpha a pixel needs to count as drawn, so a faint shadow doesn't. */
    static final int DRAWN_ALPHA = 8;
    /** How much of the window's height a view needs before speakers are looked for under it. */
    static final float TALL = 0.75f;
    /** How deep a page is searched. */
    static final int DEPTH = 40;
    /** How far under the corner its side column may be. Two levels on 589. */
    static final int COLUMN_DEPTH = 4;
    /** The least time between two looks the frames make (#665). */
    static final long LOOK_MS = 300;
    private static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    /** A speaker held, and what it lines up with: above the play button, or under the side column. */
    static final class Spot {
        final WeakReference<View> with;
        final boolean abovePlay;

        Spot(View with, boolean abovePlay) {
            this.with = new WeakReference<>(with);
            this.abovePlay = abovePlay;
        }
    }

    /** Where a button draws, in its own box, as last read. */
    static final class Drawn {
        int width;
        int height;
        long at;
        @Nullable Rect box;
    }

    /** Each speaker held, by the speaker. */
    final Map<View, Spot> held = new WeakHashMap<>();
    /** What each button lined up draws, by the button. */
    private final Map<View, Drawn> drawn = new WeakHashMap<>();

    private static WeakReference<Application> watching = new WeakReference<>(null);
    private static final Map<View, Watch> watches = new WeakHashMap<>();

    /**
     * From the settings entry's application hook, in the main process: watches each screen Facebook
     * shows, when this build's controls could be told to build the speaker (the patch is in).
     */
    public static void watch(Context context) {
        try {
            if (!(context instanceof Application) || !PausedReelButtons.controlsSpeakerHooked()) return;
            Application application = (Application) context;
            if (watching.get() == application) return;
            application.registerActivityLifecycleCallbacks(new Screens());
            watching = new WeakReference<>(application);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** Whether a speaker goes over the play button (true), under the side column (false), or stays (null). */
    @Nullable
    static Boolean mode() {
        if (!PausedReelButtons.controlsSpeakerHooked() || !Utils.settingsReady()) return null;
        if (Settings.HIDE_REEL_SOUND_BUTTON.get()) return null;
        return Settings.VIDEO_SPEAKER_ABOVE_PLAY.get();
    }

    /** Looks under [root], in a window [height] tall, for speakers to line up. */
    void find(@Nullable View root, int height) {
        Boolean mode = mode();
        if (root == null || mode == null || height <= 0) return;
        search(root, height * TALL, mode, 0);
    }

    private void search(View view, float tall, boolean abovePlay, int depth) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE || view.getHeight() < tall) return;
        if (depth > DEPTH) return;
        ViewGroup group = (ViewGroup) view;
        if (abovePlay) {
            aboveIn(group);
        } else {
            for (int i = 0, n = group.getChildCount(); i < n; i++) underIn(group.getChildAt(i));
        }
        for (int i = 0, n = group.getChildCount(); i < n; i++) search(group.getChildAt(i), tall, abovePlay, depth + 1);
    }

    /**
     * The controls: a square child centered across [host] with a smaller square right above it, its
     * middle over the first. The nearest one above is the speaker.
     */
    private void aboveIn(ViewGroup host) {
        float density = host.getResources().getDisplayMetrics().density;
        for (int i = 0, n = host.getChildCount(); i < n; i++) {
            View play = host.getChildAt(i);
            if (!shown(play) || !square(play) || play.getWidth() < 40 * density) continue;
            if (Math.abs(middle(play) * 2 - host.getWidth()) > 8 * density) continue;
            View speaker = null;
            for (int j = 0; j < n; j++) {
                View each = host.getChildAt(j);
                if (each == play || !shown(each) || !square(each) || each.getHeight() >= play.getHeight()) continue;
                int mid = middle(each);
                if (mid < play.getLeft() || mid > play.getRight()) continue;
                if (each.getBottom() > play.getTop() || play.getTop() - each.getBottom() > play.getHeight()) continue;
                if (speaker == null || each.getBottom() > speaker.getBottom()) speaker = each;
            }
            if (speaker != null) hold(speaker, play, true);
        }
    }

    /**
     * The corner: a square child near [corner]'s right edge, under a column at that edge three times
     * as tall as it's wide, a level or two down, whose width takes in the square's middle.
     */
    private void underIn(View corner) {
        if (!(corner instanceof ViewGroup) || !shown(corner)) return;
        ViewGroup group = (ViewGroup) corner;
        for (int i = 0, n = group.getChildCount(); i < n; i++) {
            View speaker = group.getChildAt(i);
            if (!shown(speaker) || !square(speaker) || speaker.getRight() < group.getWidth() - speaker.getWidth()) continue;
            View column = columnIn(group, group, speaker, 0);
            if (column != null) hold(speaker, column, false);
        }
    }

    @Nullable
    private static View columnIn(ViewGroup corner, ViewGroup group, View speaker, int depth) {
        if (depth >= COLUMN_DEPTH) return null;
        int speakerMid = leftIn(speaker, corner) + speaker.getWidth() / 2;
        int speakerTop = topIn(speaker, corner);
        for (int i = 0, n = group.getChildCount(); i < n; i++) {
            View each = group.getChildAt(i);
            if (each == speaker || !shown(each)) continue;
            int left = leftIn(each, corner);
            boolean column = each.getHeight() >= each.getWidth() * 3 && left + each.getWidth() >= corner.getWidth() - 2
                    && speakerMid >= left && speakerMid <= left + each.getWidth()
                    && topIn(each, corner) + each.getHeight() <= speakerTop + speaker.getHeight();
            if (column) return each;
            if (each instanceof ViewGroup) {
                View found = columnIn(corner, (ViewGroup) each, speaker, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void hold(View speaker, View with, boolean abovePlay) {
        Spot spot = held.get(speaker);
        if (spot != null && spot.with.get() == with && spot.abovePlay == abovePlay) return;
        held.put(speaker, new Spot(with, abovePlay));
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, HELD);
        Logger.printDebug(() -> "Speaker lined up " + (abovePlay ? "over the play button" : "under the side column"));
    }

    /** Each frame: moves every speaker held by as much as it's off. Answers whether one moved. */
    boolean place() {
        if (held.isEmpty()) return false;
        Boolean mode = mode();
        boolean moved = false;
        Iterator<Map.Entry<View, Spot>> each = held.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<View, Spot> entry = each.next();
            View speaker = entry.getKey();
            Spot spot = entry.getValue();
            View with = spot.with.get();
            if (with == null || mode == null || mode != spot.abovePlay || !speaker.isAttachedToWindow()
                    && speaker.getParent() == null) {
                each.remove();
                continue;
            }
            if (!shown(speaker) || !shown(with)) continue;
            int dx;
            int dy = 0;
            if (spot.abovePlay) {
                if (speaker.getParent() != with.getParent()) {
                    each.remove();
                    continue;
                }
                int gap = Math.round(GAP_DP * speaker.getResources().getDisplayMetrics().density);
                Rect circle = drawnIn(speaker);
                Rect under = drawnIn(with);
                // Where each is drawn, its translation in: Litho animates the speaker by setting its X
                // and Y, so a box moved under a translation it set would still be drawn at Facebook's spot.
                dx = Math.round(with.getLeft() + with.getTranslationX() + under.centerX()
                        - (speaker.getLeft() + speaker.getTranslationX() + circle.centerX()));
                dy = Math.round(with.getTop() + with.getTranslationY() + under.top - gap
                        - (speaker.getTop() + speaker.getTranslationY() + circle.bottom));
            } else {
                ViewParent parent = speaker.getParent();
                if (!(parent instanceof View)) {
                    each.remove();
                    continue;
                }
                View corner = (View) parent;
                if (!within(with, corner)) {
                    each.remove();
                    continue;
                }
                dx = leftIn(with, corner) + with.getWidth() / 2 - middle(speaker);
            }
            if (dx != 0) speaker.offsetLeftAndRight(dx);
            if (dy != 0) speaker.offsetTopAndBottom(dy);
            if (dx != 0 || dy != 0) {
                speaker.invalidate();
                moved = true;
            }
        }
        return moved;
    }

    /** Where [view] draws in its own box, read again after {@link #DRAWN_MS} or a size change; its whole box when nothing could be read. */
    private Rect drawnIn(View view) {
        int width = view.getWidth();
        int height = view.getHeight();
        long now = SystemClock.uptimeMillis();
        Drawn known = drawn.get(view);
        if (known == null) {
            known = new Drawn();
            drawn.put(view, known);
            known.at = now - DRAWN_MS;
        }
        if (known.width != width || known.height != height || now - known.at >= DRAWN_MS) {
            known.width = width;
            known.height = height;
            known.at = now;
            known.box = drawnBox(view);
        }
        return known.box != null ? known.box : new Rect(0, 0, width, height);
    }

    /** The box around what [view] draws with more than {@link #DRAWN_ALPHA} alpha, in its own box; null when nothing could be read. */
    @Nullable
    static Rect drawnBox(View view) {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) return null;
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            view.draw(new Canvas(bitmap));
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            int left = width;
            int top = height;
            int right = -1;
            int bottom = -1;
            for (int y = 0; y < height; y++) {
                for (int x = 0, row = y * width; x < width; x++) {
                    if (pixels[row + x] >>> 24 <= DRAWN_ALPHA) continue;
                    if (x < left) left = x;
                    if (x > right) right = x;
                    if (y < top) top = y;
                    bottom = y;
                }
            }
            return right < 0 ? null : new Rect(left, top, right + 1, bottom + 1);
        } catch (RuntimeException undrawable) {
            return null;
        } finally {
            bitmap.recycle();
        }
    }

    private static boolean shown(View view) {
        return view.getVisibility() == View.VISIBLE && view.getWidth() > 0 && view.getHeight() > 0;
    }

    /** Within an eighth of its own size of square. */
    private static boolean square(View view) {
        return Math.abs(view.getWidth() - view.getHeight()) * 8 <= Math.max(view.getWidth(), view.getHeight());
    }

    private static int middle(View view) {
        return view.getLeft() + view.getWidth() / 2;
    }

    private static boolean within(View view, View ancestor) {
        for (ViewParent each = view.getParent(); each != null; each = each.getParent()) {
            if (each == ancestor) return true;
        }
        return false;
    }

    /** [view]'s left in [ancestor]'s own coordinates. */
    private static int leftIn(View view, View ancestor) {
        int left = 0;
        View each = view;
        while (each != ancestor && each != null) {
            left += each.getLeft();
            ViewParent parent = each.getParent();
            each = parent instanceof View ? (View) parent : null;
        }
        return left;
    }

    private static int topIn(View view, View ancestor) {
        int top = 0;
        View each = view;
        while (each != ancestor && each != null) {
            top += each.getTop();
            ViewParent parent = each.getParent();
            each = parent instanceof View ? (View) parent : null;
        }
        return top;
    }

    /**
     * One screen's watch: speakers are looked for after each layout and in the frames, and lined up
     * before each frame. Litho mounts a paused reel's controls into a page of the same size without
     * a layout pass, so on the S22 (pass 28, 2026-12-12) no layout came and the speaker was never
     * found. A frame looks at most once in {@link #LOOK_MS}, and a frame inside that wait leaves one
     * look for when it's up, which lines up what it finds, so controls mounted in the last frames
     * before the screen goes still are found too.
     */
    static final class Watch implements ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        final SpeakerSpot spot = new SpeakerSpot();
        private final WeakReference<View> decor;
        private long lastLook;
        private boolean lookWaiting;
        private final Runnable lateLook = this::lookLate;

        Watch(View decor) {
            this.decor = new WeakReference<>(decor);
        }

        private void look() {
            lastLook = SystemClock.uptimeMillis();
            View root = decor.get();
            if (root != null) spot.find(root, root.getHeight());
        }

        private void lookLate() {
            lookWaiting = false;
            try {
                look();
                spot.place();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }

        @Override
        public void onGlobalLayout() {
            try {
                look();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }

        @Override
        public boolean onPreDraw() {
            try {
                long since = SystemClock.uptimeMillis() - lastLook;
                if (since >= LOOK_MS) {
                    look();
                } else if (!lookWaiting) {
                    View root = decor.get();
                    if (root != null) {
                        lookWaiting = true;
                        root.postDelayed(lateLook, LOOK_MS - since);
                    }
                }
                spot.place();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
            return true;
        }
    }

    /** Starts watching [activity]'s window once. */
    static void watch(Activity activity) {
        View decor = activity.getWindow() == null ? null : activity.getWindow().peekDecorView();
        if (decor == null || watches.containsKey(decor)) return;
        Watch watch = new Watch(decor);
        ViewTreeObserver tree = decor.getViewTreeObserver();
        tree.addOnGlobalLayoutListener(watch);
        tree.addOnPreDrawListener(watch);
        watches.put(decor, watch);
    }

    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, @Nullable Bundle saved) { }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityResumed(Activity activity) {
            try {
                watch(activity);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle saved) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }
}
