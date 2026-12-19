/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.content.res.Resources;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Show feed reels uncropped (#581). A reel posted in the feed plays in a frame whose shape Facebook
 * works out from the story, held to a server-set least width over height and at most 16:9, so a
 * tall reel gets a wider frame and its picture is cut to fill it. Facebook hands the frame's shape to
 * the reel's cover and to its player from one helper, and the hook gets the helper's answer and the
 * video's own shape right before it returns. While the switch is on the frame takes the video's
 * shape, no taller than the screen has room for under the status bar and Facebook's top bar.
 *
 * <p>A tall video posted as a plain feed video is drawn by the rich video attachment, not the reel
 * unit, so the same switch also takes two of its hooks: the feed video sizer's frame height, which
 * stops short of the video's own height, and each answer of the shape clamp the rich video
 * component takes, which holds a video's width over height to the server minimum, or a shape it
 * settled on before, already 4:5 for a tall reel. Both keep the video whole within the same room.
 * Facebook's shape clamp itself has no hook (#688): the viewer a feed reel opens in sizes its video
 * through the same clamp, and a hook there made a reel opened from the feed fill the screen and then
 * shrink to fit.
 *
 * <p>That viewer's pages start at the top of the window, under the status bar, and end at the
 * comment box, and Facebook fits a 9:16 reel in the middle of the page. On the S22 the status bar
 * covered 75 of the 113 black pixels above the reel and left all 113 below it (#688). With the
 * switch on, {@link #viewerTop} moves a video fitted in the middle of a screen-sized page down by
 * half of what the status bar covers, so the reel sits evenly between the status bar and the comment
 * box. The Reels tab's pager starts below the status bar, so its reels stay where Facebook puts them.
 * Where Facebook shows its UP NEXT pill in place of the comment box, the black ends at the pill, not
 * at the page's bottom, so the reel goes in the middle of the room between the status bar and the
 * pill instead ({@link #evenedAbove}), and moves there when the pill shows after it was placed.
 */
public final class FeedReelShape {
    /** The member the report names once the helper has asked. */
    static final String HOOK = "Show feed reels uncropped";

    /** What the report counts each time a feed reel's frame takes the video's shape. */
    static final String SHOWN_WHOLE = "Feed reel shown uncropped";

    /** The member the report names once the feed video sizer has asked. */
    static final String FRAME_HOOK = "Show feed videos uncropped (frame)";

    /** What the report counts each time a feed video's frame keeps the video's height. */
    static final String FRAME_KEPT = "Feed video frame kept whole";

    /** The member the report names once the rich video component has asked. */
    static final String VIDEO_HOOK = "Show feed videos uncropped (video)";

    /** What the report counts each time the rich video component takes the video's own shape. */
    static final String VIDEO_KEPT = "Feed video took its own shape";

    /** The member the report names once the player view's placement has asked. */
    static final String VIEWER_HOOK = "Show feed reels uncropped (viewer)";

    /** What the report counts each time an opened reel moves down from under the status bar. */
    static final String VIEWER_EVENED = "Opened reel evened out under the status bar";

    /** What the report counts each time an opened reel is evened out between the status bar and Up next (#688). */
    static final String VIEWER_ABOVE_UP_NEXT = "Opened reel evened out above Up next";

    /** A container that isn't in a page of a pager, for {@link #restTop}. */
    static final int NO_PAGE = Integer.MIN_VALUE;

    /** How many draws, at most, a pill that just showed is waited on to be laid out (#688). */
    static final int PILL_DRAWS = 10;

    /** The status bar's height in pixels for the viewer hook, or null to ask the window. A test sets it. */
    @Nullable
    static volatile Integer statusBarForTests;

    /** The container of the UP NEXT pill last shown, held weakly; empty once another pill takes it (#688). */
    private static volatile WeakReference<View> upNextPill = new WeakReference<>(null);

    /** The opened reel last placed, for an UP NEXT pill that shows after it (#688). */
    @Nullable
    private static volatile Placed lastPlaced;

    /** An opened reel's player view, Facebook's distance for it, its height and the distance it got. */
    private static final class Placed {
        final WeakReference<View> video;
        final float facebooks;
        final int height;
        final float answered;

        Placed(View video, float facebooks, int height, float answered) {
            this.video = new WeakReference<>(video);
            this.facebooks = facebooks;
            this.height = height;
            this.answered = answered;
        }
    }

    /** Facebook's top bar, which its own tallest feed frame leaves room for, in dp. */
    static final float TOP_BAR_DP = 52f;

    /** The status bar when the phone doesn't say, in dp. */
    static final float STATUS_BAR_DP = 24f;

    private FeedReelShape() {
    }

    /**
     * Injection point, right before Facebook's feed reel frame helper returns: the frame's width over
     * height it's about to answer, and the video's own width over height (0 when the story didn't
     * say). Answers the shape the frame gets. Never throws.
     */
    public static float shape(float facebooks, float video) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            float whole = whole(facebooks, video, screen.widthPixels, room(screen));
            if (whole != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, SHOWN_WHOLE);
                Logger.printDebug(() -> "Feed reel frame: Facebook " + ReelFill.shape(facebooks) + ", video "
                        + ReelFill.shape(video) + ", shown " + ReelFill.shape(whole));
            }
            return whole;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return facebooks;
        }
    }

    /**
     * The frame's width over height for a video of {@code video} on a screen {@code width} pixels
     * wide with {@code room} pixels of height for the feed: the video's own shape, or the screen's
     * room when the video is taller than that. Facebook's answer when it, the video's shape or the
     * screen's size is unknown.
     */
    static float whole(float facebooks, float video, float width, float room) {
        if (!(facebooks > 0) || !(video > 0) || !(width > 0) || !(room > 0)) return facebooks;
        return Math.max(video, width / room);
    }

    /**
     * The shape to use when Facebook's clamp answered {@code facebooks} for a video of {@code video}
     * on a screen {@code width} pixels wide with {@code room} pixels for the feed. Only a clamp that
     * widened a tall video changes: it gets the video's own shape, or the room's when the video is
     * taller, never wider than Facebook's. Facebook's answer otherwise, or when a size is unknown.
     */
    static double taller(double facebooks, double video, double width, double room) {
        if (!(facebooks > 0) || !(video > 0) || !(width > 0) || !(room > 0) || !(facebooks > video)) return facebooks;
        return Math.min(facebooks, Math.max(video, width / room));
    }

    /** The feed can draw the cover and return before the player's shape clamp runs (#581). */
    public static float previewShape(float facebooks, double media) {
        return (float) shownVideoShape(facebooks, media, "Feed video preview");
    }

    /**
     * Injection point, right after the rich video component's shape clamp answers (#581): the shape,
     * width over height, the clamp answered, and the video's own shape read from its media (0 when
     * the media doesn't say). With the story's style info the component clamps the video's own shape;
     * without, a shape it settled on elsewhere, which for a tall reel can already be the server's
     * 4:5. The clamp itself is shared with the viewer a feed reel opens in, so only the answers this
     * render takes are asked about (#688). Answers the shape to use. Never throws.
     */
    public static double videoShape(double facebooks, double media) {
        return shownVideoShape(facebooks, media, "Feed video");
    }

    private static double shownVideoShape(double facebooks, double media, String label) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, VIDEO_HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            double shown = taller(facebooks, media, screen.widthPixels, room(screen));
            if (shown != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, VIDEO_KEPT);
                Logger.printDebug(() -> label + ": Facebook " + ReelFill.shape(facebooks) + ", video "
                        + ReelFill.shape(media) + ", shown " + ReelFill.shape(shown));
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, VIDEO_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * Injection point, right before Facebook's feed video sizer builds a frame's size (#581): the
     * frame's height and the video's own height at the frame's width, in pixels. Answers the frame's
     * height. Never throws.
     */
    public static int frameHeight(int facebooks, int video) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, FRAME_HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            int shown = tallerFrame(facebooks, video, room(Resources.getSystem().getDisplayMetrics()));
            if (shown != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, FRAME_KEPT);
                Logger.printDebug(() -> "Feed video frame: Facebook " + facebooks + " high, video " + video + ", shown " + shown);
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, FRAME_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * The frame's height when Facebook made it {@code facebooks} pixels for a video {@code video}
     * pixels high at the same width, with {@code room} pixels for the feed: the video's height, up to
     * the room, when the frame was cutting it. Facebook's height otherwise, or when a size is unknown.
     */
    static int tallerFrame(int facebooks, int video, float room) {
        if (facebooks <= 0 || video <= facebooks || !(room > 0)) return facebooks;
        return Math.max(facebooks, (int) Math.min(video, room));
    }

    /**
     * Injection point, in the method that sizes and places a player view (traced as
     * VideoResizeUtils.updateSizeAndTranslation), right after it works out how far down its container
     * the video goes (#688): the video's view, that distance in pixels and the video's height. Answers
     * the distance to use. Never throws.
     */
    public static float viewerTop(View video, float facebooks, int height) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, VIEWER_HOOK);
            if (!(facebooks > 0) || height <= 0 || video == null) return facebooks;
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            if (!video.isAttachedToWindow() || !(video.getParent() instanceof View)) return facebooks;
            float evened = placed(video, facebooks, height, "");
            lastPlaced = new Placed(video, facebooks, height, evened);
            return evened;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, VIEWER_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * Where an opened reel's [video] goes, Facebook having put it {@code facebooks} down its container:
     * evened out under the status bar, and above the UP NEXT pill while one shows over the viewer
     * (#688). Counted and logged when it moves; [when] starts the log line's ending.
     */
    private static float placed(View video, float facebooks, int height, String when) {
        Integer forced = statusBarForTests;
        int covered = coveredAbove(video, forced != null ? forced : statusBarShown(video.getRootWindowInsets()));
        int container = ((View) video.getParent()).getHeight();
        int card = upNextTop(video);
        float evened = evenedAbove(facebooks, height, container, covered, card);
        if (evened != facebooks) {
            boolean aboveCard = evened != evened(facebooks, height, container, covered);
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, aboveCard ? VIEWER_ABOVE_UP_NEXT : VIEWER_EVENED);
            Logger.printDebug(() -> "Feed reel viewer: a video " + height + " high, " + facebooks + " down, moved to "
                    + evened + " under " + covered + " of status bar"
                    + (aboveCard ? ", above Up next at " + card : "") + when);
        }
        return evened;
    }

    /**
     * Called by Clean up Reels each time Facebook shows a pill over the full-screen viewer a feed video
     * opens in, with the pill's container and whether it's the UP NEXT pill that shows (#688). The
     * container is shared with the other pills, the 2x speed one among them, so only an UP NEXT pill
     * marks it. The pill usually shows after the reel was placed, so once it's laid out, a reel still
     * where this put it moves to the middle of the room above it. Never throws.
     */
    public static void pillShown(@Nullable View pill, boolean upNext) {
        try {
            if (pill == null) return;
            if (!upNext) {
                if (upNextPill.get() == pill) upNextPill = new WeakReference<>(null);
                return;
            }
            upNextPill = new WeakReference<>(pill);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return;
            Utils.runOnMainThreadNowOrLater(() -> placeOnceLaidOut(pill));
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, VIEWER_HOOK, failure);
        }
    }

    /** Forgets the UP NEXT pill, the reel last placed and a test's status bar. */
    static void forgetForTests() {
        upNextPill = new WeakReference<>(null);
        lastPlaced = null;
        statusBarForTests = null;
    }

    /** Places the reel last placed again on one of the next {@link #PILL_DRAWS} draws that find [pill] laid out. */
    private static void placeOnceLaidOut(View pill) {
        int[] draws = {0};
        ViewTreeObserver observer = pill.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                boolean laidOut = pill.isShown() && pill.getHeight() > 0;
                if (laidOut || ++draws[0] >= PILL_DRAWS) {
                    ViewTreeObserver live = pill.getViewTreeObserver();
                    if (live.isAlive()) live.removeOnPreDrawListener(this);
                }
                if (laidOut) placeAgain(pill);
                return true;
            }
        });
    }

    /** Moves the reel last placed above [pill], when it's still at the distance it got and in the pill's window. */
    private static void placeAgain(View pill) {
        try {
            Placed placed = lastPlaced;
            View video = placed == null ? null : placed.video.get();
            if (video == null || !video.isAttachedToWindow() || video.getRootView() != pill.getRootView()) return;
            if (video.getTranslationY() != placed.answered || !(video.getParent() instanceof View)) return;
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return;
            float again = placed(video, placed.facebooks, placed.height, ", once Up next showed");
            if (again == placed.answered) return;
            lastPlaced = new Placed(video, placed.facebooks, placed.height, again);
            video.setTranslationY(again);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, VIEWER_HOOK, failure);
        }
    }

    /**
     * The top of the UP NEXT pill showing over [video]'s viewer, in [video]'s container with its page
     * at rest, the pill's own slide left out, or 0 for none: no pill marked, one hidden or not laid
     * out, one in another window, or a container in no page of a pager.
     */
    static int upNextTop(View video) {
        View pill = upNextPill.get();
        if (pill == null || !pill.isShown() || pill.getHeight() <= 0 || pill.getRootView() != video.getRootView()) return 0;
        int rest = restTop(video);
        if (rest == NO_PAGE) return 0;
        int[] at = new int[2];
        pill.getLocationInWindow(at);
        return Math.round(at[1] - pill.getTranslationY()) - rest;
    }

    /** How much of the window's top a shown status bar takes, in pixels: 0 while it's hidden or unknown. */
    @SuppressWarnings("deprecation")
    private static int statusBarShown(WindowInsets insets) {
        if (insets == null) return 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.isVisible(WindowInsets.Type.statusBars()) ? insets.getInsets(WindowInsets.Type.statusBars()).top : 0;
        }
        return insets.getSystemWindowInsetTop();
    }

    /**
     * How many pixels at the top of [video]'s container a status bar {@code statusBar} pixels high
     * covers, with the container's page at rest in its pager: the pager's top in the window plus the
     * container's place in its page, so a page the pager laid out ahead counts as the page on screen
     * does. 0 unless the container is about the size of the screen and sits in a page of a pager, a
     * list whose child is as wide as it and at least as tall.
     */
    static int coveredAbove(View video, int statusBar) {
        if (statusBar <= 0) return 0;
        int rest = restTop(video);
        return rest == NO_PAGE ? 0 : Math.max(0, statusBar - rest);
    }

    /**
     * Where the top of [video]'s container sits in the window with its page at rest in its pager: the
     * pager's top plus the container's place in its page. {@link #NO_PAGE} unless the container is
     * about the size of the screen and sits in a page of a pager, as {@link #coveredAbove} reads it.
     */
    static int restTop(View video) {
        if (!(video.getParent() instanceof View)) return NO_PAGE;
        View container = (View) video.getParent();
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        if (!ReelFill.fullScreen(true, container.getWidth(), container.getHeight(), screen.widthPixels, screen.heightPixels)) {
            return NO_PAGE;
        }
        View page = container;
        ViewParent up = container.getParent();
        while (up instanceof View && !PostLongPress.isNamed((View) up, PostLongPress.LIST)) {
            page = (View) up;
            up = up.getParent();
        }
        if (!(up instanceof View)) return NO_PAGE;
        View pager = (View) up;
        if (pager.getHeight() <= 0 || page.getWidth() != pager.getWidth() || page.getHeight() < pager.getHeight()) return NO_PAGE;
        int[] at = new int[2];
        pager.getLocationInWindow(at);
        int pagerTop = at[1];
        container.getLocationInWindow(at);
        int containerTop = at[1];
        page.getLocationInWindow(at);
        return pagerTop + (containerTop - at[1]);
    }

    /**
     * {@link #evened}, or with Facebook's UP NEXT pill {@code card} pixels down the container (0 for
     * none), the distance that puts the video in the middle of the room between the status bar and
     * the pill, when that room holds it (#688). The pill covers the page's bottom or sits under it
     * over black of its own, so the page's bottom isn't where the black under the video ends: on the
     * S22 a 1937-pixel reel showed 43 black pixels under the status bar and 67 above the pill at row
     * 2122. Never past the page's bottom, and Facebook's distance wherever {@link #evened} keeps it.
     */
    static float evenedAbove(float facebooks, int height, int container, int covered, int card) {
        float evened = evened(facebooks, height, container, covered);
        if (evened == facebooks || card - covered < height) return evened;
        return Math.min(covered + (card - covered - height) / 2f, container - height);
    }

    /**
     * How far down a container {@code container} pixels high a video {@code height} pixels high
     * goes, when Facebook put it {@code facebooks} pixels down and the status bar covers the
     * container's top {@code covered} pixels. A video Facebook fitted in the middle, with black above
     * and below, moves down by half of what's covered, so it sits evenly between the status bar and
     * the container's bottom, and never past that bottom. Facebook's distance otherwise.
     */
    static float evened(float facebooks, int height, int container, int covered) {
        if (!(facebooks > 0) || height <= 0 || covered <= 0 || container <= height) return facebooks;
        if (Math.abs(facebooks - (container - height) / 2f) > 1f) return facebooks;
        return facebooks + Math.min(covered / 2f, facebooks);
    }

    /** The screen's height for the feed, in pixels: below the status bar and Facebook's top bar. */
    private static float room(DisplayMetrics screen) {
        return screen.heightPixels - statusBar(screen) - TOP_BAR_DP * screen.density;
    }

    private static float statusBar(DisplayMetrics screen) {
        Resources system = Resources.getSystem();
        int id = system.getIdentifier("status_bar_height", "dimen", "android");
        if (id != 0) {
            int height = system.getDimensionPixelSize(id);
            if (height > 0) return height;
        }
        return STATUS_BAR_DP * screen.density;
    }
}
