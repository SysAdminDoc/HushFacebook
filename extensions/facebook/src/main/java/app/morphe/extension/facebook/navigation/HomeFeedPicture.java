/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;

import app.morphe.extension.facebook.misc.HeaderPicture;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Home feed picture (#672): a picture of your own behind the Home feed. The posts keep their own
 * backgrounds, so it shows between and around them and below the last one, and it stays put while
 * they scroll over it.
 *
 * <p>The picture is shrunk when it's picked and kept as a PNG in Facebook's own files the way Home
 * header picture keeps its own ({@link HeaderPicture#copy(InputStream, File, HeaderPicture.Choice,
 * int, int)}), so the feed reads one file and never the picker's address.
 *
 * <p>It rides See-through bars' frame on the main screen ({@link TranslucentBars.Bars}), which runs
 * whenever the tab bar patch is in the app: while Home shows, the biggest list on screen that
 * scrolls up and down gets a {@link Backing}, a background that draws Facebook's own and the picture
 * over it, cut from the picture's middle to the list's shape. A list's background doesn't move with
 * its rows, so the picture stays put as the feed scrolls. Blank, Pause, settings not ready, a copy
 * that's missing or won't decode, or another tab, and the list gets Facebook's own background back.
 */
public final class HomeFeedPicture {
    /** Counted each time the feed's list gets the picture. */
    static final String SHOWN = "Home feed picture shown";
    /** Counted each time the feed's list gets Facebook's own background back. */
    static final String GIVEN_BACK = "Home feed picture given back";
    /** Counted once per screen when Home shows with no list found to put the picture behind. */
    static final String NO_FEED = "Home feed picture with no feed list";

    /** The copy, in Facebook's files folder. */
    static final String NAME = "hushfacebook-home-feed-picture.png";

    /**
     * The copy's longest side in pixels at most: about a phone screen's height, so the picture stays
     * sharp behind the feed and the bitmap the feed holds stays near one screen's size.
     */
    public static final int MAX_SIDE = 1920;

    /** How long one look at the copy holds before the file is looked at again. */
    static final long RECHECK_MS = 1000;
    /** How long until a look that found no feed list looks again, while Home lays itself out. */
    static final long LOOK_AGAIN_MS = 250;
    /** The most views one look for the feed list visits. */
    static final int MOST_VIEWS = 4000;

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /**
     * The copy last looked at, with the file's time and size then (-1 when it was missing), the
     * picture it gave or null when it gave none, and until when the look holds.
     */
    private static final class Read {
        final long modified;
        final long length;
        @Nullable
        final Bitmap picture;
        final long until;

        Read(long modified, long length, @Nullable Bitmap picture, long until) {
            this.modified = modified;
            this.length = length;
            this.picture = picture;
            this.until = until;
        }
    }

    @Nullable
    private static volatile Read last;

    private static volatile boolean bound;

    private HomeFeedPicture() {
    }

    /** The copy the feed shows. */
    public static File file(Context context) {
        return new File(context.getFilesDir(), NAME);
    }

    /**
     * Copies [input] to [target] the way Home header picture copies its own, at most
     * {@link #MAX_SIDE} on its longest side, and has the feed read the new copy.
     */
    public static void copy(@Nullable InputStream input, File target, HeaderPicture.Choice choice)
            throws HeaderPicture.Refused {
        HeaderPicture.copy(input, target, choice, MAX_SIDE, MAX_SIDE);
        forget();
    }

    /** The copy changed or went, so the next frame looks at the file again. */
    public static void forget() {
        last = null;
    }

    /**
     * The picture for the feed at [now], or null for Facebook's own background: nothing picked,
     * Pause, settings not ready, and a copy that's missing or won't decode. The file is looked at
     * once a second at most and read again only when its time or size changed, so a frame costs
     * nothing. Never throws.
     */
    @Nullable
    static Bitmap wanted(@Nullable Context context, long now) {
        if (context == null || !Utils.settingsReady() || Settings.HOME_FEED_PICTURE.get().isEmpty()) return null;
        Read held = last;
        if (held != null && now < held.until) return held.picture;
        try {
            File copy = file(context);
            boolean there = copy.isFile();
            long modified = there ? copy.lastModified() : -1;
            long length = there ? copy.length() : -1;
            if (held != null && held.modified == modified && held.length == length) {
                last = new Read(modified, length, held.picture, now + RECHECK_MS);
                return held.picture;
            }
            Bitmap picture = there ? BitmapFactory.decodeFile(copy.getPath()) : null;
            if (picture != null && (picture.getWidth() <= 0 || picture.getHeight() <= 0)) picture = null;
            if (picture == null) {
                Logger.printInfo(() -> there
                        ? "Home feed picture: the saved copy won't decode, so the feed keeps Facebook's background"
                        : "Home feed picture: the saved copy is missing, so the feed keeps Facebook's background");
            }
            last = new Read(modified, length, picture, now + RECHECK_MS);
            return picture;
        } catch (Throwable failure) {
            // Held as no picture for a second, so a failing read doesn't run on every frame.
            last = new Read(-2, -2, null, now + RECHECK_MS);
            Logger.printException(() -> "Home feed picture: could not read the saved copy", failure);
            return null;
        }
    }

    /**
     * The part of a [width] by [height] picture that fills a [boxWidth] by [boxHeight] box without
     * stretching, into [part]: its middle, the whole width with the top and bottom cut off when the
     * box is taller than the picture's shape, the whole height with the sides cut off when it's wider.
     */
    static void crop(int width, int height, int boxWidth, int boxHeight, Rect part) {
        if (boxWidth <= 0 || boxHeight <= 0) {
            part.set(0, 0, width, height);
        } else if ((long) width * boxHeight > (long) boxWidth * height) {
            int kept = Math.max(1, Math.round(height * (float) boxWidth / boxHeight));
            int left = (width - kept) / 2;
            part.set(left, 0, left + kept, height);
        } else {
            int kept = Math.max(1, Math.round(width * (float) boxHeight / boxWidth));
            int top = (height - kept) / 2;
            part.set(0, top, width, top + kept);
        }
    }

    /**
     * The feed's background while it shows the picture: Facebook's own drawable, kept and asked as
     * before, drawn first, then the picture over the whole box. It has no padding of its own, so
     * putting it on the list leaves the list's padding as Facebook set it.
     */
    public static final class Backing extends DrawableWrapper {
        final Bitmap picture;
        private final Paint brush = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Rect part = new Rect();

        /** Facebook's own goes in with {@link #setDrawable} once this is on the view. */
        Backing(Bitmap picture) {
            super(null);
            this.picture = picture;
        }

        @Override
        public void draw(Canvas canvas) {
            super.draw(canvas);
            Rect box = getBounds();
            if (box.isEmpty() || picture.isRecycled()) return;
            crop(picture.getWidth(), picture.getHeight(), box.width(), box.height(), part);
            canvas.drawBitmap(picture, part, box, brush);
        }

        @Override
        public boolean getPadding(Rect padding) {
            padding.set(0, 0, 0, 0);
            return false;
        }

        @Override
        public void setAlpha(int alpha) {
            super.setAlpha(alpha);
            brush.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            super.setColorFilter(filter);
            brush.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** One main screen's feed: puts the picture behind it and gives Facebook's background back. */
    static final class Painter {
        private WeakReference<View> list = new WeakReference<>(null);
        @Nullable
        private Backing ours;
        private long nextLook;
        private boolean saidNoFeed;
        private final Rect box = new Rect();

        /**
         * One frame of Home with [picture] wanted behind the feed. The list is looked for once a
         * second, sooner while none is found, and a list that leaves the screen gives its
         * background back at once.
         */
        void paint(View window, Bitmap picture, long now) {
            View shown = list.get();
            if (shown != null && (!shown.isAttachedToWindow() || !shown.isShown())) {
                takeOff(shown);
                list = new WeakReference<>(null);
                shown = null;
                nextLook = now;
            }
            if (now >= nextLook) {
                int width = window.getWidth();
                int height = window.getHeight();
                View found = shown != null && isFeed(shown, width, height) ? shown : feedIn(window, width, height);
                nextLook = now + (found != null ? RECHECK_MS : LOOK_AGAIN_MS);
                if (found != shown) {
                    if (shown != null) takeOff(shown);
                    list = new WeakReference<>(found);
                    shown = found;
                }
                if (found == null && !saidNoFeed && width > 0 && height > 0) {
                    saidNoFeed = true;
                    HookStatus.counted(FAMILY, NO_FEED);
                    Logger.printDebug(() -> "Home feed picture: no list on Home scrolls up and down over half the screen");
                }
            }
            if (shown == null) return;
            Drawable background = shown.getBackground();
            if (ours != null && background == ours && ours.picture == picture) return;
            // Facebook's own, also from under a picture this screen put there before.
            Drawable facebooks = background instanceof Backing ? ((Backing) background).getDrawable() : background;
            ours = new Backing(picture);
            shown.setBackground(ours);
            // Facebook's goes under ours only now: putting ours on the view took the view's
            // callback off it, and this gives it ours, so it still redraws and keeps its state.
            ours.setDrawable(facebooks);
            ours.setState(shown.getDrawableState());
            if (!bound) {
                bound = true;
                HookStatus.bound(FAMILY, "home feed picture");
            }
            HookStatus.counted(FAMILY, SHOWN);
            Logger.printDebug(() -> "Home feed picture: put behind the feed");
        }

        /** Facebook's own background back on the feed. Costs nothing when the picture isn't there. */
        void giveBack() {
            if (ours == null) return;
            View shown = list.get();
            if (shown != null && takeOff(shown)) {
                HookStatus.counted(FAMILY, GIVEN_BACK);
                Logger.printDebug(() -> "Home feed picture: gave the feed its background back");
            }
            ours = null;
            list = new WeakReference<>(null);
            nextLook = 0;
        }

        /**
         * Facebook's own background back on [shown] if it still has ours, with the padding the list
         * has now: Facebook's drawable can carry padding of its own, which putting it back would set.
         */
        private boolean takeOff(View shown) {
            Backing held = ours;
            ours = null;
            if (held == null || shown.getBackground() != held) return false;
            int left = shown.getPaddingLeft();
            int top = shown.getPaddingTop();
            int right = shown.getPaddingRight();
            int bottom = shown.getPaddingBottom();
            shown.setBackground(held.getDrawable());
            if (shown.getPaddingLeft() != left || shown.getPaddingTop() != top || shown.getPaddingRight() != right
                    || shown.getPaddingBottom() != bottom) {
                shown.setPadding(left, top, right, bottom);
            }
            return true;
        }

        /**
         * The biggest feed in [window] ({@link #isFeed}), looking inside lists that aren't feeds,
         * like a pager of tabs, but never inside one that is: a feed's rows are posts.
         */
        @Nullable
        private View feedIn(View window, int width, int height) {
            if (width <= 0 || height <= 0) return null;
            View best = null;
            long bestArea = 0;
            ArrayDeque<View> todo = new ArrayDeque<>();
            todo.add(window);
            int visited = 0;
            while (!todo.isEmpty() && visited++ < MOST_VIEWS) {
                View view = todo.poll();
                if (view.getVisibility() != View.VISIBLE) continue;
                if (TranslucentBars.isList(view) && isFeed(view, width, height)) {
                    long area = (long) box.width() * box.height();
                    if (area > bestArea) {
                        best = view;
                        bestArea = area;
                    }
                    continue;
                }
                if (view instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) view;
                    for (int i = 0; i < group.getChildCount(); i++) todo.add(group.getChildAt(i));
                }
            }
            return best;
        }

        /**
         * Whether [view] is a list on screen that scrolls up and down and is at least half the
         * [width] by [height] window each way: the feed, never a row of stories or reels. Its part
         * on screen is left in {@link #box}, so of a tab half swiped in, the one showing more wins.
         */
        private boolean isFeed(View view, int width, int height) {
            if (!TranslucentBars.isList(view) || !view.isAttachedToWindow() || !view.isShown()) return false;
            if (view.getWidth() * 2 < width || view.getHeight() * 2 < height) return false;
            if (!view.canScrollVertically(1) && !view.canScrollVertically(-1)) return false;
            return view.getGlobalVisibleRect(box) && !box.isEmpty();
        }
    }
}
