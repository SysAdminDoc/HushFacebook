/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.facebook.katana.activity.react.ImmersiveReactActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide pictures on the Blocked list (#361). The page copies the S22's Blocking page on 585 as
 * dumpsys has it (2026-11-02): the plus beside Add to blocked list is a 67 by 68 px image in a
 * 113 px square, and each blocked person's picture is a 113 px square image beside the name.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
public class BlockedListPicturesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void setUp() {
        BlockedListPictures.forgetForTests();
        Settings.HIDE_BLOCKED_LIST_PICTURES.resetToDefault();
    }

    @After
    public void tearDown() {
        PauseForTests.resume();
        Settings.BLOCKED_LIST_COUNT.resetToDefault();
        Settings.HIDE_BLOCKED_LIST_PICTURES.resetToDefault();
        BlockedListPictures.forgetForTests();
    }

    @Test
    public void startsOff() {
        assertFalse(Settings.HIDE_BLOCKED_LIST_PICTURES.defaultValue);
    }

    @Test
    public void countsRowsOnceAsTheyLoadEvenWhenTheirPicturesAreHidden() {
        assertFalse(Settings.BLOCKED_LIST_COUNT.defaultValue);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        assertTrue(root.findViewWithTag("hushfacebook_blocked_count") == null);

        Settings.BLOCKED_LIST_COUNT.save(true);
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        BlockedListPictures.resumed(page.activity);
        layOut(page.activity);
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertTrue("no count on the Blocking page", badge != null);
        assertEquals("2", badge.getText().toString());
        assertFalse(badge.isClickable());
        assertEquals(View.INVISIBLE, page.first.getVisibility());

        page.row(680);
        layOut(page.activity);
        assertEquals("3", badge.getText().toString());
        page.list.removeView((View) page.second.getParent());
        layOut(page.activity);
        assertEquals("2", badge.getText().toString());
        Settings.BLOCKED_LIST_COUNT.save(false);
        BlockedListPictures.resumed(page.activity);
        assertTrue(root.findViewWithTag("hushfacebook_blocked_count") == null);
    }

    @Test
    public void theCountIncludesEarlierRowsAfterReactUnmountsThem() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        TextView badge = page.activity.getWindow().getDecorView().findViewWithTag("hushfacebook_blocked_count");
        assertEquals("2+", badge.getText().toString());
        page.above = true;
        page.below = false;
        page.list.removeView((View) page.first.getParent());
        page.row(680);
        layOut(page.activity);
        assertEquals("3", badge.getText().toString());
        BlockedListPictures.resumed(page.activity);
        assertEquals("a second pass counted the same rows twice", "3", badge.getText().toString());
    }

    @Test
    public void movingTheSameRowsDuringAScrollDoesNotCountThemTwice() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertEquals("2+", badge.getText().toString());

        // Yoga can change positions without replacing a row or asking Android for another layout.
        page.above = true;
        page.below = false;
        ((View) page.first.getParent()).offsetTopAndBottom(6);
        ((View) page.second.getParent()).offsetTopAndBottom(8);
        root.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("both accounts have the same display name", "2", badge.getText().toString());
    }

    @Test
    public void rebindingTheSecondNamesakeToANewViewDoesNotInventAThird() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertEquals("2+", badge.getText().toString());
        page.list.removeView((View) page.second.getParent());
        layOut(page.activity);
        page.row(560);
        layOut(page.activity);
        assertEquals("2+", badge.getText().toString());
    }

    @Test
    public void aSlotRecycledOnTheOtherSideOfANamesakeLosesItsOldPosition() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        TextView badge = page.activity.getWindow().getDecorView().findViewWithTag("hushfacebook_blocked_count");
        View second = (View) page.second.getParent();
        page.list.removeView(second);
        page.row(560);
        layOut(page.activity);
        assertEquals("2+", badge.getText().toString());
        page.list.removeView((View) page.first.getParent());
        FrameLayout.LayoutParams slot = (FrameLayout.LayoutParams) second.getLayoutParams();
        slot.topMargin = 440;
        page.list.addView(second, 1, slot);
        layOut(page.activity);
        assertEquals("2+", badge.getText().toString());
    }

    @Test
    public void aReturningNamesakeDoesNotCountAgainInARecycledSlot() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        TextView first = (TextView) ((ViewGroup) page.first.getParent()).getChildAt(1);
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertEquals("2+", badge.getText().toString());
        for (int turn = 0; turn < 2; turn++) {
            first.setText("Another");
            root.getViewTreeObserver().dispatchOnPreDraw();
            first.setText("Someone");
            root.getViewTreeObserver().dispatchOnPreDraw();
            assertEquals("3+", badge.getText().toString());
        }
    }

    @Test
    public void recycledRowsCountNewAccountsAndRecognizeTheOldOnesOnScrollBack() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        TextView first = (TextView) ((ViewGroup) page.first.getParent()).getChildAt(1);
        TextView second = page.name;
        first.setText("One");
        second.setText("Two");
        page.below = true;
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertEquals("2+", badge.getText().toString());

        page.above = true;
        page.below = false;
        first.setText("Three");
        second.setText("Four");
        root.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("same slots, different people", "4", badge.getText().toString());
        assertEquals(View.INVISIBLE, page.first.getVisibility());
        first.setText("Two");
        second.setText("Three");
        page.below = true;
        root.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("4+", badge.getText().toString());
    }

    @Test
    public void flattenedReactRowsCanMountTextAfterTheirPictures() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        page.list.removeAllViews();
        ImageView picture = new ImageView(page.activity);
        place(page.list, picture, 42, 444, 155, 557);
        page.below = true;
        layOut(page.activity);
        BlockedListPictures.resumed(page.activity);
        View root = page.activity.getWindow().getDecorView();
        TextView badge = root.findViewWithTag("hushfacebook_blocked_count");
        assertEquals("1+", badge.getText().toString());

        TextView text = new TextView(page.activity);
        text.setText("First");
        place(page.list, text, 190, 470, 800, 530);
        layOut(page.activity);
        assertEquals("the late label didn't add another account", "1+", badge.getText().toString());

        page.above = true;
        page.below = false;
        text.setText("Second");
        root.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("2", badge.getText().toString());
    }

    @Test
    public void theCountLeavesOtherReactScreensAlone() {
        Settings.BLOCKED_LIST_COUNT.save(true);
        Page page = new Page(blocking("route_name", "FriendsCenterRoute"));
        BlockedListPictures.resumed(page.activity);
        assertTrue(page.activity.getWindow().getDecorView().findViewWithTag("hushfacebook_blocked_count") == null);
    }

    @Test
    public void hidesThePicturesAndKeepsThePlusAndTheNames() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));

        BlockedListPictures.resumed(page.activity);

        assertEquals(View.INVISIBLE, page.first.getVisibility());
        assertEquals(View.INVISIBLE, page.second.getVisibility());
        assertEquals("the plus went", View.VISIBLE, page.plus.getVisibility());
        assertEquals("a name went", View.VISIBLE, page.name.getVisibility());
    }

    @Test
    public void aRowThatScrollsInIsHiddenAtTheNextLayout() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        BlockedListPictures.resumed(page.activity);

        ImageView third = page.row(560);
        layOut(page.activity);

        assertEquals(View.INVISIBLE, third.getVisibility());
    }

    @Test
    public void aRowReactMountsLateIsHiddenAtTheNextDraw() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        BlockedListPictures.resumed(page.activity);

        // React Native sets a mounted view's frame itself and its groups skip requestLayout, so no
        // layout pass runs for the new row (the S22 showed exactly that). The next draw still comes.
        ReactGroup row = new ReactGroup(page.activity);
        page.list.addView(row);
        row.layout(0, 680, 1080, 800);
        ImageView late = new ImageView(page.activity);
        row.addView(late);
        late.layout(42, 4, 155, 117);
        page.activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw();

        assertEquals(View.INVISIBLE, late.getVisibility());
    }

    @Test
    public void theUriTellsThePageApartToo() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("uri", "/privacy_blocking/"));

        BlockedListPictures.resumed(page.activity);

        assertEquals(View.INVISIBLE, page.first.getVisibility());
    }

    @Test
    public void anotherReactPageKeepsItsPictures() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", "FriendsCenterRoute"));

        BlockedListPictures.resumed(page.activity);
        layOut(page.activity);

        assertEquals(View.VISIBLE, page.first.getVisibility());
    }

    @Test
    public void anotherScreenWithTheRouteKeepsItsPictures() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), Activity.class)
                .putExtra("route_name", BlockedListPictures.ROUTE);
        Page page = new Page(Robolectric.buildActivity(Activity.class, intent).setup().get());

        BlockedListPictures.resumed(page.activity);

        assertEquals(View.VISIBLE, page.first.getVisibility());
    }

    @Test
    public void switchedOffTheyComeBackWhenThePageReturns() {
        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        BlockedListPictures.resumed(page.activity);
        assertEquals(View.INVISIBLE, page.first.getVisibility());

        Settings.HIDE_BLOCKED_LIST_PICTURES.save(false);
        BlockedListPictures.resumed(page.activity);

        assertEquals(View.VISIBLE, page.first.getVisibility());
        assertEquals(View.VISIBLE, page.second.getVisibility());
    }

    @Test
    public void offOrPausedTheyStay() {
        Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
        BlockedListPictures.resumed(page.activity);
        assertEquals("hidden with the switch off", View.VISIBLE, page.first.getVisibility());

        Settings.HIDE_BLOCKED_LIST_PICTURES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        BlockedListPictures.resumed(page.activity);
        assertEquals("hidden while paused", View.VISIBLE, page.first.getVisibility());
    }

    @Test
    public void aNestedRouteCounts() {
        Bundle args = new Bundle();
        args.putString("route_name", BlockedListPictures.ROUTE);
        assertTrue(BlockedListPictures.blockingRoute(new Intent().putExtra("fragment_args", args)));
        assertFalse(BlockedListPictures.blockingRoute(new Intent()));
        assertFalse(BlockedListPictures.blockingRoute(null));
    }

    /** For PausedHooksTest: with the switch on, the Blocking page's pictures go. */
    public static boolean aBlockingPageHides() {
        BlockedListPictures.forgetForTests();
        try {
            Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
            BlockedListPictures.resumed(page.activity);
            return page.first.getVisibility() == View.INVISIBLE;
        } finally {
            BlockedListPictures.forgetForTests();
        }
    }

    public static boolean aBlockingPageCounts() {
        BlockedListPictures.forgetForTests();
        try {
            Page page = new Page(blocking("route_name", BlockedListPictures.ROUTE));
            BlockedListPictures.resumed(page.activity);
            return page.activity.getWindow().getDecorView().findViewWithTag("hushfacebook_blocked_count") != null;
        } finally {
            BlockedListPictures.forgetForTests();
        }
    }

    private static Activity blocking(String key, String value) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), ImmersiveReactActivity.class)
                .putExtra(key, value)
                .putExtra("title", "Blocking");
        return Robolectric.buildActivity(ImmersiveReactActivity.class, intent).setup().get();
    }

    /** The Blocking page: the Add to blocked list row and two blocked people. */
    private static final class Page {
        final Activity activity;
        final FrameLayout list;
        final ImageView plus;
        final ImageView first;
        final ImageView second;
        TextView name;
        boolean above, below;

        Page(Activity activity) {
            this.activity = activity;
            FrameLayout root = new FrameLayout(activity);
            list = new FrameLayout(activity) {
                @Override public boolean canScrollVertically(int direction) {
                    return direction < 0 ? above : below;
                }
            };
            place(root, list, 0, 0, 1080, 2181);
            FrameLayout square = new FrameLayout(activity);
            place(list, square, 42, 300, 155, 413);
            plus = new ImageView(activity);
            place(square, plus, 23, 22, 90, 90);
            first = row(440);
            second = row(560);
            activity.setContentView(root);
            layOut(activity);
        }

        ImageView row(int top) {
            FrameLayout row = new FrameLayout(activity);
            place(list, row, 0, top, 1080, top + 120);
            ImageView picture = new ImageView(activity);
            place(row, picture, 42, 4, 155, 117);
            name = new TextView(activity);
            name.setText("Someone");
            place(row, name, 190, 30, 800, 90);
            return picture;
        }
    }

    /** A React Native view group: Yoga sets its children's frames, and requestLayout does nothing. */
    private static final class ReactGroup extends FrameLayout {
        ReactGroup(Activity activity) {
            super(activity);
        }

        @Override
        public void requestLayout() {
        }
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private static void layOut(Activity screen) {
        screen.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }
}
