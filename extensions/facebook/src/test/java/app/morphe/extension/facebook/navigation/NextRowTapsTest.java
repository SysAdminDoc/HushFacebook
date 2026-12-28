/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import com.facebook.katana.immersiveactivity.ImmersiveActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * #795: in the full-screen viewer a reel from Home opens, the next reel's row sits in the band
 * under the reel on screen, and a tap there started that reel out of sight. The list here asks
 * the hook first in onInterceptTouchEvent, as the patched RecyclerView does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class NextRowTapsTest {
    private static final int WIDTH = 300;
    private static final int LIST = 400;
    private static final int BAND = 60;
    private static final int ROW = LIST - BAND;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final AtomicInteger thisReelTaps = new AtomicInteger();
    private final AtomicInteger nextReelTaps = new AtomicInteger();
    private FrameLayout holder;
    private ViewGroup list;
    private View nextReel;

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        HookStatus.clear();
    }

    /** A viewer on [screen]: a list whose rows stop [BAND] short of it, the next one under the band. */
    private void viewerOn(Activity screen) {
        holder = new FrameLayout(screen);
        list = new HookedList(screen);
        reel(screen, 0, thisReelTaps);
        nextReel = reel(screen, ROW, nextReelTaps);
        holder.addView(list, new FrameLayout.LayoutParams(WIDTH, LIST, Gravity.TOP));
        screen.setContentView(holder, new FrameLayout.LayoutParams(WIDTH, LIST));
        layout();
    }

    private View reel(Context context, int top, AtomicInteger taps) {
        View reel = new View(context);
        // Facebook's reel starts or stops its video on a tap anywhere on it.
        reel.setOnClickListener(view -> taps.incrementAndGet());
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(WIDTH, ROW, Gravity.TOP);
        at.topMargin = top;
        list.addView(reel, at);
        return reel;
    }

    private void layout() {
        holder.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(LIST, View.MeasureSpec.EXACTLY));
        holder.layout(0, 0, WIDTH, LIST);
    }

    private void tap(float y) {
        long down = SystemClock.uptimeMillis();
        MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, WIDTH / 2f, y, 0);
        MotionEvent lift = MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, WIDTH / 2f, y, 0);
        holder.dispatchTouchEvent(press);
        holder.dispatchTouchEvent(lift);
        // A view posts its click to the main thread after the lift.
        ShadowLooper.idleMainLooper();
        press.recycle();
        lift.recycle();
    }

    @Test
    public void aTapOnTheNextReelsStripInTheViewerLeavesThatReelAlone() {
        viewerOn(Robolectric.buildActivity(ImmersiveActivity.class).setup().get());

        tap(ROW + BAND / 2f);
        assertEquals("the next reel never hears of the tap", 0, nextReelTaps.get());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(NextRowTaps.KEPT + " 1"));

        tap(ROW / 2f);
        assertEquals("a tap on the reel on screen still reaches it", 1, thisReelTaps.get());
    }

    @Test
    public void aButtonInTheStripKeepsItsTap() {
        viewerOn(Robolectric.buildActivity(ImmersiveActivity.class).setup().get());
        list.removeView(nextReel);
        FrameLayout row = new FrameLayout(holder.getContext());
        AtomicInteger pillTaps = new AtomicInteger();
        View pill = new View(holder.getContext());
        pill.setOnClickListener(view -> pillTaps.incrementAndGet());
        row.addView(pill, new FrameLayout.LayoutParams(WIDTH / 2, BAND, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(WIDTH, ROW, Gravity.TOP);
        at.topMargin = ROW;
        list.addView(row, at);
        layout();

        tap(ROW + BAND / 2f);
        assertEquals("an UP NEXT pill in the strip still opens", 1, pillTaps.get());
    }

    @Test
    public void anotherScreensListIsLeftAlone() {
        viewerOn(Robolectric.buildActivity(Activity.class).setup().get());

        tap(ROW + BAND / 2f);
        assertEquals("a list that isn't a reel list keeps every tap", 1, nextReelTaps.get());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    /** RecyclerView as the patch leaves it: the hook asked first thing in onInterceptTouchEvent. */
    private static final class HookedList extends RecyclerView {
        HookedList(Context context) {
            super(context, true);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            if (NextRowTaps.takesTouch(this, event)) return true;
            return super.onInterceptTouchEvent(event);
        }
    }
}
