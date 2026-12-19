/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.function.ToIntFunction;

import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Feed behind the status bar (discussion #674), on a main screen laid out the way Facebook 588's is
 * on Android 15: the content view padded down by the status bar with Facebook's strip in that gap,
 * the main screen below it, the top bar over the view holding the tab pager, and Home's list in the
 * pager's first page, inside a view that fills the page. The list pads its first post clear of the
 * top bar, and keeps its posts where they are when its padding changes, as Facebook's does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FeedReachTest {
    /**
     * Lays its rows out one under another the way AndroidX's linear layout manager does: from its top
     * padding the first time, and after that from where its first row is, so a change of padding
     * moves no row. A gap the first row left below the top padding is closed.
     */
    static final class AnchoredList extends RecyclerView {
        private boolean laidOut;

        AnchoredList(Context context) {
            super(context, true);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int y = getPaddingTop();
            if (laidOut && getChildCount() > 0) y = Math.min(getChildAt(0).getTop(), getPaddingTop());
            laidOut = true;
            for (int i = 0, n = getChildCount(); i < n; i++) {
                View child = getChildAt(i);
                child.layout(getPaddingLeft(), y, getPaddingLeft() + child.getMeasuredWidth(), y + child.getMeasuredHeight());
                y += child.getMeasuredHeight();
            }
        }
    }

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WIDE = 720;
    private static final int TALL = 1600;
    private static final int STATUS = 75;
    private static final int TOP = 88;
    private static final int ROW = 400;

    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    private ViewGroup content;
    private View strip;
    private FrameLayout root;
    private FrameLayout source;
    private FrameLayout under;
    private ViewPager pager;
    private FrameLayout page;
    private FrameLayout other;
    private FrameLayout wrap;
    private RecyclerView list;
    private View row;
    private FrameLayout topHolder;
    private FeedReach reach;
    private long now = 10_000;
    private final ToIntFunction<View> realStatusBar = TranslucentBars.statusBar;

    @Before
    public void prepare() {
        HookStatus.clear();
        TranslucentBars.statusBar = view -> STATUS;
        TranslucentBars.homeForTests = true;
        TranslucentBars.forgetStretchDueForTests();
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class);
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar);
        Activity activity = controller.setup().get();

        root = new FrameLayout(activity);
        source = new FrameLayout(activity);
        under = new FrameLayout(activity);
        pager = new ViewPager(activity);
        page = new FrameLayout(activity);
        other = new FrameLayout(activity);
        wrap = new FrameLayout(activity);
        list = new AnchoredList(activity);
        row = new View(activity);
        row.setBackground(new ColorDrawable(Color.WHITE));
        list.setPadding(0, TOP, 0, 0);
        list.addView(row, new FrameLayout.LayoutParams(MATCH, ROW));
        wrap.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));
        page.addView(wrap, new FrameLayout.LayoutParams(MATCH, MATCH));
        pager.addView(page, new ViewGroup.LayoutParams(MATCH, MATCH));
        pager.addView(other, new ViewGroup.LayoutParams(MATCH, MATCH));
        under.addView(pager, new FrameLayout.LayoutParams(MATCH, MATCH));
        source.addView(under, new FrameLayout.LayoutParams(MATCH, MATCH));
        topHolder = new FrameLayout(activity);
        topHolder.setBackground(new ColorDrawable(TranslucentBarsForTests.TOP_COLOUR));
        topHolder.addView(new TranslucentBarsForTests.TopBar(activity), new FrameLayout.LayoutParams(MATCH, TOP));
        source.addView(topHolder, new FrameLayout.LayoutParams(MATCH, TOP, Gravity.TOP));
        root.addView(source, new FrameLayout.LayoutParams(MATCH, MATCH));
        activity.setContentView(root);

        // 588 pads the content view by the status bar and puts its strip in that gap.
        content = activity.findViewById(android.R.id.content);
        content.setPadding(0, STATUS, 0, 0);
        content.setClipToPadding(false);
        strip = new View(activity);
        strip.setBackground(new ColorDrawable(TranslucentBarsForTests.TOP_COLOUR));
        FrameLayout.LayoutParams gap = new FrameLayout.LayoutParams(MATCH, STATUS, Gravity.TOP);
        gap.topMargin = -STATUS;
        content.addView(strip, 0, gap);
        layout();
        assertEquals("the content view sits at the window's top", 0, windowTop(content));
        assertEquals("the strip fills the status bar's gap", 0, windowTop(strip));
        assertEquals("the main screen starts below the status bar", STATUS, windowTop(source));
        assertEquals("the first post starts under the top bar", STATUS + TOP, windowTop(row));
        reach = new FeedReach();
    }

    @After
    public void restore() {
        TranslucentBars.statusBar = realStatusBar;
        TranslucentBars.homeForTests = null;
        PauseForTests.resume();
        Settings.FEED_BEHIND_STATUS_BAR.resetToDefault();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.SEE_THROUGH_OPACITY.resetToDefault();
        Settings.SEE_THROUGH_BLUR.resetToDefault();
        HookStatus.clear();
    }

    private void layout() {
        ShadowLooper.idleMainLooper();
        content.measure(View.MeasureSpec.makeMeasureSpec(WIDE, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(TALL + STATUS, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, WIDE, TALL + STATUS);
    }

    /** A frame of the reach alone: it runs, Facebook lays the screen out again, and it runs again. */
    private int frame() {
        reach.reach(topHolder, STATUS, now);
        layout();
        return reach.reach(topHolder, STATUS, now);
    }

    private static int windowTop(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1];
    }

    private static int margin(View view) {
        return ((ViewGroup.MarginLayoutParams) view.getLayoutParams()).topMargin;
    }

    private void assertLeftAlone() {
        layout();
        assertEquals(0, reach.gap);
        assertEquals(0, margin(wrap));
        assertEquals(STATUS, windowTop(list));
        assertEquals(TOP, list.getPaddingTop());
        assertTrue("the list clips to its padding again", list.getClipToPadding());
        assertEquals(STATUS + TOP, windowTop(row));
        for (ViewGroup group : new ViewGroup[] {page, pager, under, source, root, content}) {
            assertTrue(group.getClass().getSimpleName() + " clips its children again", group.getClipChildren());
        }
        assertFalse("the content view's own padding clip stays Facebook's", content.getClipToPadding());
        for (View view : new View[] {wrap, page, other, pager, under, source, topHolder, root, strip}) {
            assertNull(view.getClass().getSimpleName() + " has no clip box", view.getClipBounds());
        }
    }

    @Test
    public void theSwitchStartsOffAndBelongsToTheTabBarFamily() {
        assertFalse(Settings.FEED_BEHIND_STATUS_BAR.get());
        assertFalse("a change shows on the next frame, without a restart", Settings.FEED_BEHIND_STATUS_BAR.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.FEED_BEHIND_STATUS_BAR));
        assertFalse(FeedReach.on());
        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        assertTrue(FeedReach.on());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Facebook keeps its own layout", FeedReach.on());
    }

    @Test
    public void homesFeedRunsBehindTheStatusBarAndTheFirstPostStaysPut() {
        assertEquals(STATUS, frame());

        assertEquals("the view holding the list in Home's page is pulled up", -STATUS, margin(wrap));
        assertEquals("the feed starts at the window's top", 0, windowTop(list));
        assertEquals(TALL + STATUS, list.getHeight());
        assertEquals("padded by the gap", TOP + STATUS, list.getPaddingTop());
        assertFalse(list.getClipToPadding());
        assertEquals("the first post starts where it did, under the top bar", STATUS + TOP, windowTop(row));
        assertEquals("the top bar stays below the status bar", STATUS, windowTop(topHolder));
        assertEquals("the pager itself doesn't move", STATUS, windowTop(pager));
        assertSame(list, reach.home());
        for (ViewGroup group : new ViewGroup[] {page, pager, under, source, root, content}) {
            assertFalse(group.getClass().getSimpleName() + " stops clipping", group.getClipChildren());
        }
        for (View parent : new View[] {page, pager, under, source, root}) {
            assertEquals(parent.getClass().getSimpleName() + " is opened up by the gap and no more",
                    new Rect(0, -STATUS, WIDE, parent.getHeight()), parent.getClipBounds());
        }
        assertEquals("the pulled view keeps to its own box", new Rect(0, 0, WIDE, TALL + STATUS), wrap.getClipBounds());
        assertEquals("another tab's page keeps to its own", new Rect(0, 0, WIDE, TALL), other.getClipBounds());
        assertEquals(new Rect(0, 0, WIDE, TOP), topHolder.getClipBounds());
        assertEquals("Facebook's strip keeps to its own", new Rect(0, 0, WIDE, STATUS), strip.getClipBounds());
    }

    @Test
    public void theFramesItRunsUpAndGoesBackInShowNoJump() {
        assertEquals(STATUS, reach.reach(topHolder, STATUS, now));
        assertEquals("drawn before the next layout, the feed is already up", 0, windowTop(list));
        assertEquals("with its first post where it was", STATUS + TOP, windowTop(row));
        layout();
        assertEquals(STATUS + TOP, windowTop(row));

        reach.retreat();
        assertEquals("put back, the frame before the next layout has the feed down again", STATUS, windowTop(list));
        assertEquals("with its first post where it was", STATUS + TOP, windowTop(row));
        assertLeftAlone();
    }

    @Test
    public void aFeedScrolledDownStaysPutOnScreenBothWays() {
        View[] rows = new View[5];
        rows[0] = row;
        for (int i = 1; i < rows.length; i++) {
            rows[i] = new View(row.getContext());
            list.addView(rows[i], new FrameLayout.LayoutParams(MATCH, ROW));
        }
        layout();
        int scrolled = 2 * ROW + 100;
        for (View each : rows) each.offsetTopAndBottom(-scrolled);
        layout();
        int third = windowTop(rows[2]);
        assertEquals("scrolled down, the third post is near the top", STATUS + TOP - scrolled + 2 * ROW, third);

        assertEquals(STATUS, frame());
        assertEquals("the posts on screen don't move as the feed runs up", third, windowTop(rows[2]));
        reach.retreat();
        layout();
        assertEquals("or as it goes back", third, windowTop(rows[2]));
        assertEquals(TOP, list.getPaddingTop());
    }

    @Test
    public void aTopBarSlidAwayStaysOutOfTheStatusBar() {
        frame();

        topHolder.setTranslationY(-40f);
        assertEquals(STATUS, frame());
        assertEquals("cut off at the main screen's top, as it was", new Rect(0, 40, WIDE, TOP), topHolder.getClipBounds());

        topHolder.setTranslationY(-TOP - 30f);
        frame();
        assertTrue("slid all the way, none of it shows", topHolder.getClipBounds().isEmpty());

        topHolder.setVisibility(View.INVISIBLE);
        assertEquals("the top bar out of sight doesn't let the feed go", STATUS, reach.reach(null, STATUS, now));

        topHolder.setVisibility(View.VISIBLE);
        topHolder.setTranslationY(0f);
        frame();
        assertEquals(new Rect(0, 0, WIDE, TOP), topHolder.getClipBounds());
    }

    @Test
    public void everythingGoesBackAsFacebookHadIt() {
        frame();
        reach.retreat();
        assertLeftAlone();
        assertNull(reach.home());
        assertEquals("and comes again", STATUS, frame());
    }

    @Test
    public void nothingMovesWhenTheGapIsntTheStatusBars() {
        assertEquals(0, reach.reach(topHolder, 60, now));
        assertLeftAlone();
        assertEquals("no status bar", 0, reach.reach(topHolder, 0, now));
        assertLeftAlone();
        assertEquals("no top bar", 0, reach.reach(null, STATUS, now));
        assertLeftAlone();
    }

    @Test
    public void anotherTabsPageStaysPut() {
        pager.scrollTo(WIDE, 0);
        assertEquals(0, frame());
        assertLeftAlone();

        pager.scrollTo(0, 0);
        assertEquals(STATUS, frame());
        pager.scrollTo(WIDE, 0);
        assertEquals("Home's page going off to the side lets it go", 0, frame());
        assertLeftAlone();
    }

    @Test
    public void aFeedFacebookPutsBackIsLeftAsFacebookHasItAWhile() {
        frame();
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) wrap.getLayoutParams();
        params.topMargin = 0;
        wrap.setLayoutParams(params);

        assertEquals(0, reach.reach(topHolder, STATUS, now));
        assertLeftAlone();
        now += FeedReach.REST_MS - 1;
        assertEquals(0, frame());
        now += 1;
        assertEquals("tried again after a rest", STATUS, frame());
    }

    @Test
    public void statusBarIconsReadOverWhatShowsBehindThem() {
        assertTrue("Facebook's white", FeedReach.darkIcons(0xFFFFFFFF));
        assertTrue("its light gray feed", FeedReach.darkIcons(0xFFF0F2F5));
        assertFalse("its dark mode", FeedReach.darkIcons(0xFF242526));
        assertFalse("a dark blue top bar color", FeedReach.darkIcons(0xFF1E3A8A));
    }

    /** The main screen's bars, asked for one frame with the status bar [STATUS] tall. */
    private TranslucentBars.Bars bars() {
        return new TranslucentBars.Bars(root, TranslucentBarsForTests.TopBar.class.getName(),
                TranslucentBarsForTests.TabBar.class.getName());
    }

    private static int alpha(View view) {
        return Color.alpha(((ColorDrawable) view.getBackground()).getColor());
    }

    @Test
    public void onHomeTheBarsRunTheFeedBehindAndOtherTabsPutItBack() {
        TranslucentBars.Bars bars = bars();
        bars.update();
        layout();
        assertEquals("off by default", 0, margin(wrap));

        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        bars.update();
        layout();
        bars.update();
        assertEquals(-STATUS, margin(wrap));
        assertEquals(0, windowTop(list));

        TranslucentBars.homeForTests = false;
        bars.update();
        assertLeftAlone();

        TranslucentBars.homeForTests = true;
        bars.update();
        layout();
        assertEquals(-STATUS, margin(wrap));
        Settings.FEED_BEHIND_STATUS_BAR.save(false);
        bars.update();
        assertLeftAlone();

        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        bars.update();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        bars.update();
        assertLeftAlone();
    }

    @Test
    public void withNoStripThereNothingMoves() {
        // The status bar hidden, or the Reels tab's strip closed: no strip in the gap.
        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        TranslucentBars.Bars bars = bars();
        strip.setVisibility(View.GONE);
        bars.update();
        assertLeftAlone();
    }

    @Test
    public void theStripGoesClearOverThePosts() {
        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        TranslucentBars.Bars bars = bars();
        bars.update();
        layout();
        bars.update();
        assertEquals("at the feed's top only the list's empty top is behind it, so it keeps Facebook's color",
                255, alpha(strip));

        row.offsetTopAndBottom(STATUS / 2 - (STATUS + TOP));
        bars.update();
        int half = alpha(strip);
        assertTrue("half clear with a post half under it: " + half, half > 100 && half < 155);

        row.offsetTopAndBottom(-STATUS);
        bars.update();
        assertEquals("clear with posts all the way under it", 0, alpha(strip));
        assertSame("and still found as Facebook's strip", strip, bars.stripNow(root, STATUS));
        assertEquals(TranslucentBarsForTests.TOP_COLOUR & 0xFFFFFF,
                ((ColorDrawable) strip.getBackground()).getColor() & 0xFFFFFF);

        Settings.FEED_BEHIND_STATUS_BAR.save(false);
        bars.update();
        assertEquals("its own color back", TranslucentBarsForTests.TOP_COLOUR,
                ((ColorDrawable) strip.getBackground()).getColor());
    }

    @Test
    public void returningOpaqueHeaderCoversTheClockEvenWithPostsBehindIt() {
        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        TranslucentBars.Bars bars = bars();
        bars.update();
        layout();
        row.offsetTopAndBottom(-(STATUS + TOP + STATUS));
        topHolder.setTranslationY(-TOP);
        bars.update();
        assertEquals(0, alpha(strip));

        topHolder.setTranslationY(-TOP / 2f);
        bars.update();
        assertEquals(128, alpha(strip), 1);
        topHolder.setTranslationY(0);
        bars.update();
        assertEquals("the header is back but the feed still shows behind the clock", 255, alpha(strip));
        assertEquals("the feed stays put", -STATUS, margin(wrap));
        topHolder.setTranslationY(-TOP);
        bars.update();
        assertEquals(0, alpha(strip));
    }

    @Test
    public void withSeeThroughBarsTheStripIsFrostedFromThePostsBehindIt() {
        Settings.FEED_BEHIND_STATUS_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.SEE_THROUGH_OPACITY.save("50");
        TranslucentBars.Bars bars = bars();
        bars.update();
        layout();
        row.offsetTopAndBottom(-(STATUS + TOP + STATUS));
        bars.update();
        bars.frostStrip(root, under, STATUS);

        TranslucentBars.StripFrost frost = (TranslucentBars.StripFrost) bars.strip;
        assertNotNull(frost);
        assertSame(strip, frost.strip);
        assertEquals("the strip's own box, where the posts run behind it, not the band below turned over",
                new Rect(0, -STATUS, WIDE, 0), frost.band);
        assertEquals("the bars' opacity over the posts", 128, Color.alpha(frost.tint));
        assertEquals(0, alpha(strip));

        Settings.SEE_THROUGH_BLUR.save("0");
        bars.update();
        bars.frostStrip(root, under, STATUS);
        frost = (TranslucentBars.StripFrost) bars.strip;
        assertNotNull(frost);
        assertTrue("no blur, no copy: the posts show through the tint as they are", frost.band.isEmpty());
        assertEquals(128, Color.alpha(frost.tint));
    }
}
