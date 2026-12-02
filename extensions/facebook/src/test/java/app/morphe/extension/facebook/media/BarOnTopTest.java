/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * #505/#631: in the viewer a feed reel post opens, Facebook's "Add a comment" button is a later
 * sibling of the seek bar's branch and covers the bar's lower half (emulator 2026-12-02: SeekBar
 * [0,2126][1080,2236], button [0,2179][1080,2337], the bar's line at rows 2176 to 2185). The shapes
 * here are that dump's, in its pixels.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class BarOnTopTest {
    /** A view that takes every touch and counts the downs it got. */
    private static final class Taker extends View {
        int downs;

        Taker(Context context) {
            super(context);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) downs++;
            return true;
        }
    }

    private final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

    @After
    public void forget() {
        BarOnTop.forget();
    }

    private static FrameLayout.LayoutParams at(int top, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(1080, height);
        params.topMargin = top;
        return params;
    }

    private static void layOut(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2337, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1080, 2337);
    }

    private static void down(View root, int y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 540, y, 0);
        root.dispatchTouchEvent(event);
        event.recycle();
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, 540, y, 0);
        root.dispatchTouchEvent(up);
        up.recycle();
    }

    /** The dump's shape: the bar's branch (two layouts deep) first, the comment button after it. */
    private final class Viewer {
        final FrameLayout root = new FrameLayout(activity);
        final FrameLayout branch = new FrameLayout(activity);
        final FrameLayout row = new FrameLayout(activity);
        final Taker bar = new Taker(activity);
        final Taker button = new Taker(activity);

        Viewer(boolean clickableButton) {
            root.addView(new View(activity), at(0, 2337));
            row.addView(bar, at(0, 110));
            branch.addView(row, at(970, 110));
            root.addView(branch, at(1156, 1080));
            button.setClickable(clickableButton);
            root.addView(button, at(2179, 158));
            layOut(root);
        }
    }

    @Test
    public void aPressOnTheBarsLowerHalfSeeksAndBelowTheBarTheButtonStillTakesIt() {
        Viewer viewer = new Viewer(true);

        assertSame("the branch the bar hangs from goes above the button", viewer.branch, BarOnTop.lift(viewer.bar));
        down(viewer.root, 2181);
        assertEquals("a press on the bar's line under the button's top seeks", 1, viewer.bar.downs);
        assertEquals(0, viewer.button.downs);
        down(viewer.root, 2140);
        assertEquals("the bar's upper half as before", 2, viewer.bar.downs);
        down(viewer.root, 2300);
        assertEquals("under the bar the button keeps its taps", 1, viewer.button.downs);
        assertEquals(2, viewer.bar.downs);
        assertSame("a second look finds the bar already on top", viewer.branch, BarOnTop.lift(viewer.bar));
    }

    @Test
    public void aSiblingThatTakesNoTapsOrMissesTheBarIsLeftAlone() {
        Viewer plain = new Viewer(false);
        assertNull("a covering view that takes no taps", BarOnTop.lift(plain.bar));
        assertEquals(0f, plain.branch.getZ(), 0f);

        Viewer moved = new Viewer(true);
        moved.button.setLayoutParams(at(2240, 97));
        layOut(moved.root);
        assertNull("a button wholly under the bar", BarOnTop.lift(moved.bar));
        assertEquals(0f, moved.branch.getZ(), 0f);

        Viewer hidden = new Viewer(true);
        hidden.button.setVisibility(View.GONE);
        assertNull("a hidden button", BarOnTop.lift(hidden.bar));
    }

    @Test
    public void aScrimOverTheWholeBarStaysOnTop() {
        Viewer viewer = new Viewer(false);
        Taker scrim = new Taker(activity);
        scrim.setClickable(true);
        viewer.root.addView(scrim, at(0, 2337));
        layOut(viewer.root);

        assertNull("a sheet's scrim over the whole bar isn't a button lying on it", BarOnTop.lift(viewer.bar));
        assertEquals(0f, viewer.branch.getZ(), 0f);
        down(viewer.root, 2181);
        assertEquals("the scrim keeps the press", 1, scrim.downs);
        assertEquals(0, viewer.bar.downs);
    }
}
