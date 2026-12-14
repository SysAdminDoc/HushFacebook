/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Pictures of the cards in Saved, shown while Play saved videos in a row moves on (#404).
 *
 * <p>Facebook's Reels viewer can't be handed the next saved video, so the chain closes it, goes back
 * to Saved, taps the next card, and a new viewer opens. All that time the screen was black, about two
 * seconds a video (a reporter, 2026-11-26). So while Saved, or the feed's Reels row (#599), is in
 * front and drawn, as a chain starts from a press and each time the chain taps a card, the cards on
 * either side of the one opening are drawn into small pictures ({@link #around}), the next one and the
 * one before in the chain's order. A stopped screen's image views can let their images go, so this
 * never waits until later. When the chain moves to one of them, that picture is the one coming
 * ({@link #coming}), and every cover the chain lays (over Saved, and over the screen or window its tap
 * opens, {@link SettleCover}) draws it on black in the player where the last video played
 * ({@link #remember}), shaped the way that video was ({@link #fill}), so it sits where the video
 * will. A card's picture is its whole image, not the part the card shows (Saved crops 9:16 to 3:4,
 * S22 2026-11-29). A swipe slides it in from
 * the opposite edge in step with the video going off ({@link #peek}), so the swipe ends on the next
 * video's picture and the video then takes its place.
 *
 * <p>A picture is at most half the screen wide and tall, kept in memory only and never written
 * anywhere. A chain holds two, the card it just tapped two more while it opens, and the covers the one
 * coming; older ones go with their chain. A card that fails to draw, or draws one plain color (its
 * image not loaded yet), gets no picture, and then the cover is black as before. Main thread only.
 */
final class SavedPictures {
    /** The most of the screen's width, and of its height, a picture takes up. */
    static final float MAX_SHARE = 0.5f;

    /** How long a swipe's picture keeps drawing itself again after the finger or a slide last moved it. */
    static final long LIVE_MS = SavedChain.SLIDE_MS * 3;

    /** The pictures of the cards either side of one: the next one and the one before. */
    static final class Pair {
        static final Pair NONE = new Pair(null, null);

        @Nullable final Bitmap next;
        @Nullable final Bitmap previous;

        Pair(@Nullable Bitmap next, @Nullable Bitmap previous) {
            this.next = next;
            this.previous = previous;
        }

        /** The picture of the card [direction] away: 1 the next one, -1 the one before. */
        @Nullable
        Bitmap toward(int direction) {
            return direction > 0 ? next : previous;
        }
    }

    /** The picture of the card the chain is moving to, which the covers draw. Null for black. */
    @Nullable private static volatile Bitmap coming;

    /**
     * Where the last video the chain looked at played: its player's place in its window, x, y, width
     * and height, then that window's width and height, then the video's own place in the player, x,
     * y, width and height. Null until one is read.
     */
    @Nullable private static volatile int[] player;

    /** How far apart two shapes, width over height, may be and still count as one, as a share of either. */
    static final float SAME_SHAPE = 0.04f;

    /** The swipe pictures, one on each window a swipe was taken on. */
    private static final Map<View, Peek> peeks = new WeakHashMap<>();

    private static final Paint FILTERED = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final RectF SPOT = new RectF();

    private SavedPictures() {
    }

    /** The pictures of the cards before and after [card] in [list], as the chain orders them. */
    static Pair around(@Nullable ViewGroup list, SavedChain.Card card) {
        if (list == null) return Pair.NONE;
        try {
            return new Pair(snapshot(SavedChain.nextTile(list, card)), snapshot(SavedChain.previousTile(list, card)));
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Saved videos in a row: the cards beside the one opening couldn't be found: " + failure);
            return Pair.NONE;
        }
    }

    /**
     * [card] drawn into a picture no more than {@link #MAX_SHARE} of the screen wide or tall: its
     * biggest image when that's a third of the card or more, else the whole card. The image goes in
     * whole, at its own shape, where it knows its size: a Saved card shows a reel's 9:16 picture
     * cropped to the card's 3:4, and that crop filling the screen came out about a third bigger than
     * the video after it (S22 2026-11-29). Null when it can't be drawn or draws one plain color.
     */
    @Nullable
    static Bitmap snapshot(@Nullable View card) {
        if (card == null || card.getWidth() <= 0 || card.getHeight() <= 0) return null;
        try {
            View source = pictureOf(card);
            Drawable image = source instanceof ImageView ? ((ImageView) source).getDrawable() : null;
            if (image != null && (image.getIntrinsicWidth() <= 0 || image.getIntrinsicHeight() <= 0)) image = null;
            int width = image != null ? image.getIntrinsicWidth() : source.getWidth();
            int height = image != null ? image.getIntrinsicHeight() : source.getHeight();
            DisplayMetrics screen = source.getResources().getDisplayMetrics();
            float scale = Math.min(1f, Math.min(screen.widthPixels * MAX_SHARE / width, screen.heightPixels * MAX_SHARE / height));
            int pictureWidth = Math.max(1, (int) (width * scale));
            int pictureHeight = Math.max(1, (int) (height * scale));
            Bitmap picture = image != null
                    ? drawn(image, width, height, pictureWidth, pictureHeight)
                    : drawn(source, width, height, pictureWidth, pictureHeight);
            if (plain(picture)) {
                Logger.printDebug(() -> "Saved videos in a row: a card drew one plain color, so it gets no picture");
                return null;
            }
            return picture;
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Saved videos in a row: a card's picture couldn't be drawn, so its cover stays black: " + failure);
            return null;
        }
    }

    /** [card]'s biggest shown image with something in it, when it's a third of the card or more, else [card]. */
    private static View pictureOf(View card) {
        ImageView image = biggestImage(card, null);
        if (image != null && (long) image.getWidth() * image.getHeight() * 3 >= (long) card.getWidth() * card.getHeight()) {
            return image;
        }
        return card;
    }

    @Nullable
    private static ImageView biggestImage(View view, @Nullable ImageView best) {
        if (view.getVisibility() != View.VISIBLE) return best;
        if (view instanceof ImageView && ((ImageView) view).getDrawable() != null
                && (best == null || (long) view.getWidth() * view.getHeight() > (long) best.getWidth() * best.getHeight())) {
            best = (ImageView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) best = biggestImage(group.getChildAt(i), best);
        }
        return best;
    }

    /** [source], [width] x [height], drawn into a picture [pictureWidth] x [pictureHeight]. */
    private static Bitmap drawn(View source, int width, int height, int pictureWidth, int pictureHeight) {
        try {
            Bitmap picture = Bitmap.createBitmap(pictureWidth, pictureHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(picture);
            canvas.scale(pictureWidth / (float) width, pictureHeight / (float) height);
            canvas.translate(-source.getScrollX(), -source.getScrollY());
            source.draw(canvas);
            canvas.setBitmap(null);
            return picture;
        } catch (IllegalArgumentException kept) {
            // A plain canvas refuses an image kept on the GPU ("Software rendering doesn't support
            // hardware bitmaps"), which Facebook's can be. A recorded picture takes it, and Android
            // draws that on the GPU and reads it back.
            Picture recorded = new Picture();
            Canvas canvas = recorded.beginRecording(width, height);
            canvas.translate(-source.getScrollX(), -source.getScrollY());
            source.draw(canvas);
            recorded.endRecording();
            return Bitmap.createBitmap(recorded, pictureWidth, pictureHeight, Bitmap.Config.ARGB_8888);
        }
    }

    /**
     * [image] whole, laid out at its own [width] x [height], drawn into a picture [pictureWidth] x
     * [pictureHeight]. Its bounds, which its view set, go back as they were.
     */
    private static Bitmap drawn(Drawable image, int width, int height, int pictureWidth, int pictureHeight) {
        Rect was = image.copyBounds();
        try {
            image.setBounds(0, 0, width, height);
            try {
                Bitmap picture = Bitmap.createBitmap(pictureWidth, pictureHeight, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(picture);
                canvas.scale(pictureWidth / (float) width, pictureHeight / (float) height);
                image.draw(canvas);
                canvas.setBitmap(null);
                return picture;
            } catch (IllegalArgumentException kept) {
                // A hardware bitmap, as in the view's own case above.
                Picture recorded = new Picture();
                image.draw(recorded.beginRecording(width, height));
                recorded.endRecording();
                return Bitmap.createBitmap(recorded, pictureWidth, pictureHeight, Bitmap.Config.ARGB_8888);
            }
        } finally {
            image.setBounds(was);
        }
    }

    /** Whether [picture] is one color at every point of a five by five grid across it, corners included. */
    static boolean plain(Bitmap picture) {
        int width = picture.getWidth();
        int height = picture.getHeight();
        int first = picture.getPixel(0, 0);
        for (int i = 0; i <= 4; i++) {
            for (int j = 0; j <= 4; j++) {
                if (picture.getPixel(i * (width - 1) / 4, j * (height - 1) / 4) != first) return false;
            }
        }
        return true;
    }

    @Nullable
    static Bitmap coming() {
        return coming;
    }

    /** Makes [picture] the one the covers draw, or black with null, and has them draw again. */
    static void coming(@Nullable Bitmap picture) {
        if (coming == picture) return;
        coming = picture;
        Utils.runOnMainThreadNowOrLater(SettleCover::repaint);
    }

    /**
     * Notes where the biggest video in [root]'s window plays: the place of the view holding it, the
     * whole player however Facebook shapes the video inside, and the video's own place in it, which
     * {@link #fill} shapes the next picture by. It's the laid-out place, so a swipe moving
     * the video, or having slid it off, doesn't change it in the Reels viewer. Facebook's list of saved
     * Watch videos lays its videos out again as it scrolls, though, so a swipe there leaves the video
     * cut by the window's top or bottom edge, or the next one coming in from below, and a picture
     * cropped to that place was a strip at the screen's edge with black over the rest (#404, a
     * reporter's recording 2026-12-07). Nothing changes when the window shows no video, the player
     * takes under a quarter of it, or the window's top or bottom edge cuts it.
     */
    static void remember(@Nullable View root) {
        try {
            if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) return;
            View video = SettleCover.biggestVideo(root);
            if (video == null) return;
            View holder = video.getParent() instanceof View ? (View) video.getParent() : video;
            int x = 0;
            int y = 0;
            View view = holder;
            while (view != root) {
                x += view.getLeft();
                y += view.getTop();
                if (!(view.getParent() instanceof View)) return; // Not in [root]'s window.
                view = (View) view.getParent();
                x -= view.getScrollX();
                y -= view.getScrollY();
            }
            int videoX = holder == video ? 0 : video.getLeft() - holder.getScrollX();
            int videoY = holder == video ? 0 : video.getTop() - holder.getScrollY();
            int[] place = {x, y, holder.getWidth(), holder.getHeight(), root.getWidth(), root.getHeight(),
                    videoX, videoY, video.getWidth(), video.getHeight()};
            if (usable(place, root.getWidth(), root.getHeight()) && whole(place)) player = place;
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Saved videos in a row: where the video plays couldn't be read: " + failure);
        }
    }

    /** Whether [place] was read on a window [width] x [height] and covers a quarter of it or more. */
    private static boolean usable(@Nullable int[] place, int width, int height) {
        return place != null
                && Math.abs(place[4] - width) <= SavedChain.SAME_PX && Math.abs(place[5] - height) <= SavedChain.SAME_PX
                && (long) place[2] * place[3] * 4 >= (long) width * height;
    }

    /**
     * Whether [place] is between its window's top and bottom edges, or reaches past both, give or take
     * {@link SavedChain#SAME_PX}: a player taller than its window fills it, where one past a single
     * edge is a video scrolled part way off.
     */
    private static boolean whole(int[] place) {
        int top = place[1];
        int bottom = place[1] + place[3];
        boolean inside = top >= -SavedChain.SAME_PX && bottom <= place[5] + SavedChain.SAME_PX;
        boolean past = top <= SavedChain.SAME_PX && bottom >= place[5] - SavedChain.SAME_PX;
        return inside || past;
    }

    /**
     * Draws [picture] on black over a window [width] x [height] whose top edge is at [top], inside the
     * player where the last video played in a window that size ({@link #remember}), or the whole
     * window before one did, and nothing outside the player or the window.
     *
     * <p>A picture the last video's shape goes where that video played, so the video that takes its
     * place shows at the same size: Android 11 at 720x1640 fitted a 9:16 reel inside its player (720x1280
     * at 0,73 in 720x1464 at 0,1), and the picture, cropped to fill the whole player, came out bigger
     * and jumped to the video's size as it showed, the shake a reporter saw (#404, 2026-12-13). A
     * picture of another shape is fitted inside the player, centered, when the last video was fitted
     * there (that phone fitted a 720x720 video at 0,373 and a 720x405 one at 0,530), and otherwise
     * cropped about its middle to fill it, as a phone that fills the screen with its reels plays them.
     */
    static void fill(Canvas canvas, Bitmap picture, int width, int height, float top) {
        float x = 0;
        float y = 0;
        float right = width;
        float bottom = height;
        float spotLeft = 0;
        float spotTop = 0;
        float spotRight = width;
        float spotBottom = height;
        boolean fitted = false;
        int[] place = player;
        if (usable(place, width, height)) {
            x = Math.max(0, place[0]);
            y = Math.max(0, place[1]);
            right = Math.min(width, place[0] + place[2]);
            bottom = Math.min(height, place[1] + place[3]);
            if (right <= x || bottom <= y) {
                x = 0;
                y = 0;
                right = width;
                bottom = height;
            } else {
                spotLeft = place[0];
                spotTop = place[1];
                spotRight = place[0] + place[2];
                spotBottom = place[1] + place[3];
                int videoWidth = place[8];
                int videoHeight = place[9];
                if (videoWidth > 0 && videoHeight > 0) {
                    if (sameShape(picture.getWidth() / (float) picture.getHeight(), videoWidth / (float) videoHeight)) {
                        spotLeft = place[0] + place[6];
                        spotTop = place[1] + place[7];
                        spotRight = spotLeft + videoWidth;
                        spotBottom = spotTop + videoHeight;
                    } else {
                        fitted = videoWidth <= place[2] + SavedChain.SAME_PX && videoHeight <= place[3] + SavedChain.SAME_PX
                                && (videoWidth < place[2] - SavedChain.SAME_PX || videoHeight < place[3] - SavedChain.SAME_PX);
                    }
                }
            }
        }
        float spotWidth = spotRight - spotLeft;
        float spotHeight = spotBottom - spotTop;
        float across = spotWidth / picture.getWidth();
        float down = spotHeight / picture.getHeight();
        float scale = fitted ? Math.min(across, down) : Math.max(across, down);
        float drawnWidth = picture.getWidth() * scale;
        float drawnHeight = picture.getHeight() * scale;
        float left = spotLeft + (spotWidth - drawnWidth) / 2f;
        float drawnTop = top + spotTop + (spotHeight - drawnHeight) / 2f;
        int saved = canvas.save();
        canvas.clipRect(0, top, width, top + height);
        canvas.drawColor(Color.BLACK);
        canvas.clipRect(x, top + y, right, top + bottom);
        SPOT.set(left, drawnTop, left + drawnWidth, drawnTop + drawnHeight);
        canvas.drawBitmap(picture, null, SPOT, FILTERED);
        canvas.restoreToCount(saved);
    }

    /** Whether two shapes, width over height, are within {@link #SAME_SHAPE} of each other. */
    static boolean sameShape(float one, float other) {
        return Math.abs(one - other) <= SAME_SHAPE * Math.min(one, other);
    }

    /**
     * Shows [pictures] past the edge of [moved] in the window whose top view is [root] while a swipe
     * moves it: the next item's below it as it goes up, the one before's above it as it goes down.
     */
    static void peek(@Nullable View root, @Nullable View moved, Pair pictures) {
        if (root == null || moved == null) return;
        remember(root);
        Peek peek = peeks.get(root);
        if (peek == null) {
            peek = new Peek(root);
            peek.setBounds(0, 0, SettleCover.BIG, SettleCover.BIG);
            root.getOverlay().add(peek);
            peeks.put(root, peek);
        }
        peek.moved = new WeakReference<>(moved);
        peek.pictures = pictures;
        peek.on = true;
        peek.ending = false;
        peek.mark();
    }

    /** The finger or a slide moved the swiped view in [root]'s window: its picture keeps up. */
    static void moved(@Nullable View root) {
        Peek peek = root == null ? null : peeks.get(root);
        if (peek != null) peek.mark();
    }

    /** The swipe in [root]'s window slides back: its picture goes once the view is back in place. */
    static void slidesBack(@Nullable View root) {
        Peek peek = root == null ? null : peeks.get(root);
        if (peek == null) return;
        peek.ending = true;
        peek.mark();
    }

    /**
     * The incoming item's picture during a swipe, drawn over the window past the edge of the view
     * the swipe moves, in step with it. It draws itself again each frame for {@link #LIVE_MS} after
     * the finger or a slide last moved the view, since a view's move alone doesn't redraw its window.
     */
    static final class Peek extends Drawable {
        private final WeakReference<View> root;
        private WeakReference<View> moved = new WeakReference<>(null);
        private Pair pictures = Pair.NONE;
        private boolean on;
        private boolean ending;
        private long markedAt;

        Peek(View root) {
            this.root = new WeakReference<>(root);
        }

        void mark() {
            markedAt = SavedChain.now();
            invalidateSelf();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            try {
                View window = root.get();
                View view = moved.get();
                if (!on || window == null || view == null) return;
                float shift = view.getTranslationY();
                if (shift != 0) {
                    int way = shift < 0 ? 1 : -1;
                    Bitmap picture = pictures.toward(way);
                    if (picture != null) {
                        float gone = Math.min(1f, Math.abs(shift) / Math.max(1, view.getHeight()));
                        float top = way * (1 - gone) * window.getHeight() - window.getTranslationY();
                        fill(canvas, picture, window.getWidth(), window.getHeight(), top);
                    }
                }
                boolean live = SavedChain.now() - markedAt <= LIVE_MS;
                if (ending && (shift == 0 || !live)) {
                    on = false;
                } else if (live) {
                    invalidateSelf();
                }
            } catch (Throwable failure) {
                on = false;
                Logger.printDebug(() -> "Saved videos in a row: the swipe's picture couldn't be drawn: " + failure);
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Forgets every picture, as a new Facebook process would. For tests. */
    static void resetForTests() {
        coming = null;
        player = null;
        peeks.clear();
    }
}
