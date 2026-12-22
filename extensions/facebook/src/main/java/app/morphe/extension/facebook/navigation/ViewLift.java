/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.view.View;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Views moved with a translation on top of Facebook's own move, kept out of Litho's position math
 * (#466). Litho animates a host's Y by setting it to where it should be less where its parents are,
 * and it finds where they are by adding up their {@code getY()}, translation included, to the
 * LithoView. A parent lifted here would have that lift taken back off every child Litho animates,
 * so a reel's name and caption slid back down over its comment preview while the preview stayed
 * up. The patch has that walk (588's {@code LX/03lx;->A00}) ask {@link #lithoY} instead, which
 * leaves the lift out.
 *
 * <p>One view can be moved here by more than one owner: the lift above the tab bar and Clean mode's
 * way out share a host on the Reels tab (#606). Each owner's move is kept apart, and the view sits at
 * Facebook's translation plus all of them. A translation Facebook sets after the moves replaces
 * their base, so they go on top of it, and giving every one back leaves Facebook's. Only a
 * translation that differs from the one left here counts as Facebook's: when two owners each took
 * the other's move for Facebook's, each added its own again every frame, 352px a frame on the S22.
 */
public final class ViewLift {
    /** The owner of the lift above the tab bar, Reel details lift's and Immersive edge's. */
    private static final Object LIFT = new Object();

    /** Each moved view and its moves. */
    static final Map<View, Moves> MOVED = new WeakHashMap<>();

    /** One view's moves: Facebook's translation under them, the one left on the view, and each owner's. */
    static final class Moves {
        float baseX;
        float baseY;
        float leftX;
        float leftY;
        /** Each owner's move, x and y. */
        final Map<Object, float[]> by = new LinkedHashMap<>();
    }

    private ViewLift() {
    }

    /** Moves [view] up by [lift] in all, on top of Facebook's own move. 0 gives it back. */
    public static void move(View view, int lift) {
        shift(view, LIFT, 0f, -lift);
    }

    /**
     * Moves [view] by [dx], [dy] in all for [owner], on top of Facebook's own move and every other
     * owner's. 0, 0 gives that owner's move back.
     */
    public static void shift(View view, Object owner, float dx, float dy) {
        synchronized (MOVED) {
            Moves moves = MOVED.get(view);
            if (moves == null) {
                if (dx == 0f && dy == 0f) return;
                moves = new Moves();
                moves.baseX = moves.leftX = view.getTranslationX();
                moves.baseY = moves.leftY = view.getTranslationY();
                MOVED.put(view, moves);
            }
            if (dx == 0f && dy == 0f) {
                moves.by.remove(owner);
            } else {
                moves.by.put(owner, new float[] {dx, dy});
            }
            put(view, moves);
            if (moves.by.isEmpty()) MOVED.remove(view);
        }
    }

    /**
     * Puts every owner's move back on [view] if Facebook has set its translation since. Litho sets a
     * host's own translation again whenever it binds it, so an owner that measures where its view is
     * asks for this first, or it measures a view with nobody's move on it.
     */
    public static void settle(View view) {
        synchronized (MOVED) {
            Moves moves = MOVED.get(view);
            if (moves != null) put(view, moves);
        }
    }

    /** [view] at Facebook's translation plus every owner's move. One that isn't what was left there is Facebook's. */
    private static void put(View view, Moves moves) {
        float nowX = view.getTranslationX();
        float nowY = view.getTranslationY();
        if (nowX != moves.leftX) moves.baseX = nowX;
        if (nowY != moves.leftY) moves.baseY = nowY;
        float x = moves.baseX;
        float y = moves.baseY;
        for (float[] each : moves.by.values()) {
            x += each[0];
            y += each[1];
        }
        if (x != nowX) view.setTranslationX(x);
        if (y != nowY) view.setTranslationY(y);
        moves.leftX = x;
        moves.leftY = y;
    }

    /** How far [view] is moved up here now, all owners together, 0 when Facebook has moved it since. */
    static float liftOf(View view) {
        synchronized (MOVED) {
            Moves moves = MOVED.get(view);
            return moves != null && view.getTranslationY() == moves.leftY ? moves.baseY - moves.leftY : 0f;
        }
    }

    /** How far [owner] has [view] moved up now, 0 when Facebook has moved it since or [owner] hasn't. */
    public static float liftBy(View view, Object owner) {
        synchronized (MOVED) {
            Moves moves = MOVED.get(view);
            if (moves == null || view.getTranslationY() != moves.leftY) return 0f;
            float[] by = moves.by.get(owner);
            return by == null ? 0f : -by[1];
        }
    }

    /** Called by Litho's position walk in place of {@code View.getY()}: where [view] is without the moves. */
    public static float lithoY(View view) {
        float y = view.getY();
        try {
            return y + liftOf(view);
        } catch (Throwable ignored) {
            return y;
        }
    }

    static void resetForTests() {
        synchronized (MOVED) {
            MOVED.clear();
        }
    }
}
