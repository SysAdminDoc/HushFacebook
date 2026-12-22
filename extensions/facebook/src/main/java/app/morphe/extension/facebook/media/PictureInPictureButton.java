/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A small button over the screen Picture-in-picture has armed the window on, whose tap opens the
 * window right away (#44). It is a plain view added to the activity's content frame, so it needs no
 * hook into Facebook's own layouts and is the same on every build. It is there while the window is
 * armed on the screen, the switch is on, no window is open, and the reel on screen is a shape the
 * window takes; otherwise it is taken off again. While the armed video is off screen, on another tab
 * or scrolled away, it stays there unseen, since Facebook leaves the window armed for it and a tap
 * would put the page on screen in the window. It sits halfway down the screen, and in a feed, where
 * the video takes only part of the screen, it moves up or down to stay on the video, off the posts
 * around it.
 */
public final class PictureInPictureButton {
    private static final String FAMILY = FamilyNames.PICTURE_IN_PICTURE;

    /** Counted each time the button is put on a screen. */
    static final String BUTTON_ADDED = "button added";

    private static final int SIZE_DP = 44;
    private static final int MARGIN_DP = 6;

    /** How often, while its screen draws, the button looks whether the video is still on screen, in ms. */
    static final long LOOK_MS = 150;

    private static WeakReference<Button> button = new WeakReference<>(null);

    private PictureInPictureButton() {
    }

    /**
     * Brings the button in line with the window's state, on the main thread. Called wherever that
     * state changes. Does nothing, and posts nothing, while the button is off and none is showing.
     */
    static void sync() {
        try {
            if (button.get() == null && PictureInPicture.buttonScreen() == null) return;
            Utils.runOnMainThread(PictureInPictureButton::apply);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "button", failure);
        }
    }

    /** Puts the button on the screen it belongs on and takes it off any other. Never throws. */
    static void apply() {
        try {
            Activity target = PictureInPicture.buttonScreen();
            Button current = button.get();
            if (current != null && (target == null || current.screen != target || current.getParent() == null)) {
                ViewGroup parent = (ViewGroup) current.getParent();
                if (parent != null) parent.removeView(current);
                button = new WeakReference<>(null);
                current = null;
            }
            if (target == null || current != null) return;
            ViewGroup content = target.findViewById(android.R.id.content);
            if (content == null) return;
            Button added = new Button(target);
            float density = target.getResources().getDisplayMetrics().density;
            int size = Math.round(SIZE_DP * density);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.START | Gravity.CENTER_VERTICAL);
            params.leftMargin = Math.round(MARGIN_DP * density);
            // Entering the window resizes the screen: the next layout takes the button off.
            added.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (l != ol || t != ot || r != or || b != ob) sync();
            });
            added.follow();
            content.addView(added, params);
            button = new WeakReference<>(added);
            HookStatus.bound(FAMILY, "button");
            HookStatus.counted(FAMILY, BUTTON_ADDED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "button", failure);
        }
    }

    /** The button on screen, or null. Tests only. */
    @Nullable
    static View showing() {
        return button.get();
    }

    /** The button's title, also its content description. */
    public static String label() {
        try {
            return L10n.t("Picture-in-picture button");
        } catch (Throwable failure) {
            return "Picture-in-picture button";
        }
    }

    /** A dark disc with a window inside a window, drawn with no resources. */
    static final class Button extends View {
        final Activity screen;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Runnable look = this::look;
        private final ViewTreeObserver.OnPreDrawListener drawn = this::drawn;
        private final Rect video = new Rect();
        private final int[] at = new int[2];
        private boolean looking;

        Button(Activity screen) {
            super((Context) screen);
            this.screen = screen;
            setContentDescription(label());
            setAlpha(0.75f);
            setClickable(true);
            setOnClickListener(v -> Utils.runOnMainThread(() -> PictureInPicture.enterFromButton(screen)));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnPreDrawListener(drawn);
        }

        @Override
        protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnPreDrawListener(drawn);
            removeCallbacks(look);
            looking = false;
            super.onDetachedFromWindow();
        }

        /** Its screen draws, so the video may have moved: one look follows the last frame at the latest. */
        private boolean drawn() {
            stayOnVideo();
            if (!looking) {
                looking = true;
                postDelayed(look, LOOK_MS);
            }
            return true;
        }

        private void look() {
            looking = false;
            follow();
        }

        /** Shows it while the armed video is on screen. */
        void follow() {
            int wanted = PictureInPicture.videoAway() ? INVISIBLE : VISIBLE;
            if (getVisibility() != wanted) setVisibility(wanted);
        }

        /** Moves it up or down from the middle of the screen as far as the video needs, and no further. */
        private void stayOnVideo() {
            float shift = 0;
            if (getVisibility() == VISIBLE && getHeight() > 0 && PictureInPicture.videoPlace(video)) {
                getLocationInWindow(at);
                float top = at[1] - getTranslationY();
                float lowest = video.bottom - getHeight();
                if (lowest < video.top) shift = video.exactCenterY() - getHeight() / 2f - top;
                else shift = Math.max(video.top, Math.min(lowest, top)) - top;
            }
            if (getTranslationY() != shift) setTranslationY(shift);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xCC000000);
            canvas.drawCircle(w / 2, h / 2, Math.min(w, h) / 2, paint);
            paint.setColor(0xFFFFFFFF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, w / 22f));
            rect.set(w * 0.25f, h * 0.30f, w * 0.75f, h * 0.70f);
            canvas.drawRoundRect(rect, w / 20f, w / 20f, paint);
            paint.setStyle(Paint.Style.FILL);
            rect.set(w * 0.45f, h * 0.48f, w * 0.70f, h * 0.65f);
            canvas.drawRect(rect, paint);
        }
    }
}
