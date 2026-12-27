/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;

/**
 * Fade before a break, Take breaks' gradual friction. Over the last {@link #FADE_MS} of use time
 * before a break, the browsing screen in front turns gray a step at a time, one step a minute, and
 * a drag on it moves the page less, so the break doesn't come all at once. The cover still comes
 * when the time is up, and the fade goes the moment the cover does, the break ends, a snooze starts
 * or the switch goes off.
 *
 * <p>The gray is a saturation filter on a hardware layer over the screen's content view, which
 * draws the same pixels with less color and leaves layout and touches alone. The slowdown scales
 * each drag about the point it started at, by the step its first touch saw, before the screen gets
 * it: a tap barely moves and still lands, and a fling ends slower because the moves it's measured
 * from are shorter. Both are given back as they were when the fade ends.
 *
 * <p>BreakTimer decides the step on each of its ticks; this class only shows it.
 */
final class BreakFade {
    /** How long before a break the fade starts. */
    static final long FADE_MS = 5 * 60_000L;

    /** How many steps it takes, one a minute. */
    static final int STEPS = 5;

    /** Each screen faded, with what its content view had before. */
    private static final Map<Activity, Faded> faded = new WeakHashMap<>();
    /** Each window whose touches go through {@link Drag}, with the step it scales drags by. */
    private static final Map<Window, Drag> drags = new WeakHashMap<>();

    private BreakFade() {
    }

    private static final class Faded {
        final View content;
        /** The content view's own layer type, given back with no paint when the fade ends. */
        final int layerType;
        int step;

        Faded(View content) {
            this.content = content;
            this.layerType = content.getLayerType();
        }
    }

    /** The step [leftMs] before a break: 0 until the last {@link #FADE_MS}, then 1 to {@link #STEPS}. */
    static int step(long leftMs) {
        if (leftMs <= 0 || leftMs >= FADE_MS) return 0;
        return (int) Math.min(STEPS, (FADE_MS - leftMs) / 60_000L + 1);
    }

    /** How much color [step] leaves: all of it at 0, a tenth at the last step. */
    static float saturation(int step) {
        return 1f - 0.18f * Math.max(0, Math.min(STEPS, step));
    }

    /** How far a drag moves the page at [step]: all the way at 0, two fifths at the last step. */
    static float dragScale(int step) {
        return 1f - 0.12f * Math.max(0, Math.min(STEPS, step));
    }

    /** The step [activity] shows, 0 for none. */
    static int shown(Activity activity) {
        Faded fade = faded.get(activity);
        return fade == null ? 0 : fade.step;
    }

    /** Shows [step] on [activity], or takes the fade off it at 0. */
    static void show(Activity activity, int step) {
        try {
            Faded fade = faded.get(activity);
            if (step <= 0) {
                if (fade != null) clear(activity, fade);
                return;
            }
            if (fade != null && fade.step == step) return;
            View content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            if (fade == null || fade.content != content) {
                if (fade != null) clear(activity, fade);
                fade = new Faded(content);
                faded.put(activity, fade);
            }
            fade.step = step;
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(saturation(step));
            Paint paint = new Paint();
            paint.setColorFilter(new ColorMatrixColorFilter(gray));
            content.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
            drag(activity).step = step;
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not fade the screen", failure);
        }
    }

    /** Takes the fade off every screen that has it. */
    static void clearAll() {
        for (Map.Entry<Activity, Faded> entry : new ArrayList<>(faded.entrySet())) {
            clear(entry.getKey(), entry.getValue());
        }
    }

    private static void clear(Activity activity, Faded fade) {
        faded.remove(activity);
        try {
            fade.content.setLayerType(fade.layerType, null);
            Window window = activity.getWindow();
            Drag drag = window == null ? null : drags.get(window);
            if (drag != null) drag.step = 0;
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not take the fade off", failure);
        }
    }

    /** The drag scaler on [activity]'s window, put in front of its touches the first time. */
    private static Drag drag(Activity activity) {
        Window window = activity.getWindow();
        Drag drag = drags.get(window);
        if (drag != null) return drag;
        Window.Callback inner = window.getCallback();
        drag = new Drag(inner);
        if (inner != null) {
            window.setCallback((Window.Callback) Proxy.newProxyInstance(BreakFade.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, drag));
        }
        drags.put(window, drag);
        return drag;
    }

    /**
     * Hands every call on to the window's own callback, and a touch while a fade is up scaled about
     * where its drag started, by the step its first touch saw.
     */
    static final class Drag implements InvocationHandler {
        @Nullable private final Window.Callback inner;
        /** The step drags starting now are scaled by. */
        int step;
        /** The scale of the drag under way, 1 for none, and where it started. */
        private float scale = 1f, downX, downY;

        Drag(@Nullable Window.Callback inner) {
            this.inner = inner;
        }

        /** [event] as the screen should get it, a copy when it's scaled; the caller recycles a copy. */
        MotionEvent scaled(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                scale = dragScale(step);
                downX = event.getX();
                downY = event.getY();
            }
            if (scale >= 1f) return event;
            MotionEvent copy = MotionEvent.obtain(event);
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale, downX, downY);
            copy.transform(matrix);
            return copy;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (inner == null) return null;
            if ("dispatchTouchEvent".equals(method.getName()) && args != null && args.length == 1
                    && args[0] instanceof MotionEvent) {
                MotionEvent event = (MotionEvent) args[0];
                MotionEvent given = event;
                try {
                    given = scaled(event);
                } catch (Throwable failure) {
                    Logger.printException(() -> "Breaks: could not slow the drag", failure);
                }
                try {
                    return inner.dispatchTouchEvent(given);
                } finally {
                    if (given != event) given.recycle();
                }
            }
            try {
                return method.invoke(inner, args);
            } catch (InvocationTargetException thrown) {
                throw thrown.getCause() == null ? thrown : thrown.getCause();
            }
        }
    }

    /** Forgets every screen and window, for tests that start a new process. */
    static void forgetForTests() {
        faded.clear();
        drags.clear();
    }
}
