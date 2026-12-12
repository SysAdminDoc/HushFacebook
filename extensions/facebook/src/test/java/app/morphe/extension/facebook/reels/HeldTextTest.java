/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Select text Facebook doesn't copy (#715): a hold on text that takes no tap and no hold, in a list
 * that scrolls up and down, opens that text in the select box and takes the rest of the gesture.
 * The profile below stands in for a profile's intro card: a Litho host that lists two texts and
 * takes nothing, beside a button and a post's text, which copies itself on a hold.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class HeldTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String BIO = "Dog dad. Coffee first.";
    private static final String CITY = "Lives in Venice, Florida";

    private final List<String> facebook = new ArrayList<>();
    private ActivityController<Activity> window;
    private Activity activity;
    private FrameLayout root;
    private RecyclerView list;
    private FrameLayout row;
    private PostLongPressTest.LithoHost intro;
    private PostLongPressTest.LithoHost postText;
    private View edit;

    @Before
    public void setUp() {
        PostLongPress.reset();
        PostTextSelect.reset();
        Settings.SELECT_HELD_TEXT.save(true);
        window = Robolectric.buildActivity(Activity.class).setup();
        activity = window.get();
        root = new FrameLayout(activity);
        list = new RecyclerView(activity, true);
        place(root, list, 0, 100, 1080, 2100);
        row = new FrameLayout(activity);
        place(list, row, 0, 0, 1080, 900);
        intro = new PostLongPressTest.LithoHost(activity);
        intro.drawn.add(BIO);
        intro.drawn.add("  ");
        intro.drawn.add(CITY);
        place(row, intro, 34, 40, 1046, 400);
        edit = new View(activity);
        edit.setOnClickListener(v -> facebook.add("edit"));
        place(row, edit, 34, 420, 1046, 520);
        postText = new PostLongPressTest.LithoHost(activity);
        postText.drawn.add("A post's text copies itself on a hold.");
        postText.setOnLongClickListener(v -> {
            facebook.add("copy");
            return true;
        });
        place(row, postText, 34, 540, 1046, 700);
        activity.setContentView(root);
        layOut();
        window.windowFocusChanged(true);
        waitFor(0);
    }

    @After
    public void restore() {
        PostLongPress.reset();
        PostTextSelect.reset();
        PauseForTests.resume();
        Settings.SELECT_HELD_TEXT.resetToDefault();
        Settings.SELECT_POST_TEXT.resetToDefault();
        Settings.LONG_PRESS_OPENS_COMMENTS.resetToDefault();
        HookStatus.clear();
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layOut() {
        activity.getWindow().getDecorView().requestLayout();
        waitFor(100);
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static int[] middleOf(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new int[] {at[0] + view.getWidth() / 2, at[1] + view.getHeight() / 2};
    }

    private static MotionEvent event(int action, int[] at) {
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, at[0], at[1], 0);
    }

    private MotionEvent send(MotionEvent event) {
        PostLongPress.touch(activity, event);
        return event;
    }

    /** Holds [view] past the long-press time and hands back the lift as the hook passed it on. */
    private MotionEvent hold(View view) {
        int[] at = middleOf(view);
        send(event(MotionEvent.ACTION_DOWN, at));
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
        return send(event(MotionEvent.ACTION_UP, at));
    }

    private View decor() {
        return activity.getWindow().getDecorView();
    }

    /** The text the open box shows, or null with no box open. */
    private static String boxText() {
        AlertDialog box = PostTextSelect.shownDialog();
        if (box == null) return null;
        TextView text = selectable(box.getWindow().getDecorView());
        assertNotNull("the box holds selectable text", text);
        return text.getText().toString();
    }

    private static TextView selectable(View view) {
        if (view instanceof TextView && ((TextView) view).isTextSelectable()) return (TextView) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            TextView found = selectable(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_GESTURES + ":")) return line;
        }
        return "";
    }

    @Test
    public void theSwitchStartsOff() {
        assertFalse(Settings.SELECT_HELD_TEXT.defaultValue);
    }

    @Test
    public void aHoldOnTextNothingTakesOpensItsTextsOnePerLineAndTakesTheRestOfTheGesture() {
        int[] at = middleOf(intro);
        send(event(MotionEvent.ACTION_DOWN, at));
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
        assertEquals("the blank text is left out", BIO + "\n" + CITY, boxText());
        assertEquals("a move after the box opened went on as a cancel", MotionEvent.ACTION_CANCEL,
                send(event(MotionEvent.ACTION_MOVE, at)).getActionMasked());
        assertEquals("the lift went on as a cancel", MotionEvent.ACTION_CANCEL,
                send(event(MotionEvent.ACTION_UP, at)).getActionMasked());
        assertTrue(statusLine(), statusLine().contains(HeldText.OPENED + " 1"));
        assertFalse("the post copy's own count stays out of it", statusLine().contains(PostTextSelect.OPENED));

        // The next gesture is Facebook's again, and a tap opens nothing.
        PostTextSelect.shownDialog().dismiss();
        assertEquals(MotionEvent.ACTION_DOWN, send(event(MotionEvent.ACTION_DOWN, at)).getActionMasked());
        assertEquals(MotionEvent.ACTION_UP, send(event(MotionEvent.ACTION_UP, at)).getActionMasked());
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
        assertNull(boxText());
    }

    @Test
    public void aShortPressOrADragOpensNothing() {
        int[] at = middleOf(intro);
        send(event(MotionEvent.ACTION_DOWN, at));
        waitFor(ViewConfiguration.getLongPressTimeout() / 2);
        assertEquals(MotionEvent.ACTION_UP, send(event(MotionEvent.ACTION_UP, at)).getActionMasked());
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
        assertNull("a tap", boxText());

        send(event(MotionEvent.ACTION_DOWN, at));
        send(event(MotionEvent.ACTION_MOVE, new int[] {at[0], at[1] + 200}));
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
        assertNull("a drag of the list", boxText());
    }

    @Test
    public void textThatTakesATapOrAHoldStaysFacebooks() {
        int[] at = middleOf(postText);
        assertNull("a post's text copies itself", HeldText.textAt(decor(), at[0], at[1]));
        assertEquals(MotionEvent.ACTION_UP, hold(postText).getActionMasked());
        assertNull(boxText());

        intro.setOnClickListener(v -> facebook.add("intro tap"));
        at = middleOf(intro);
        assertNull("text a tap opens", HeldText.textAt(decor(), at[0], at[1]));
        assertEquals(MotionEvent.ACTION_UP, hold(intro).getActionMasked());
        assertNull(boxText());

        at = middleOf(edit);
        assertNull("a button", HeldText.textAt(decor(), at[0], at[1]));
        assertFalse(statusLine(), statusLine().contains(HeldText.OPENED));
    }

    @Test
    public void aTextViewCountsAndAHostWithNoTextDoesNot() {
        TextView plain = new TextView(activity);
        plain.setText("  Works at the library  ");
        place(row, plain, 34, 720, 1046, 800);
        PostLongPressTest.LithoHost picture = new PostLongPressTest.LithoHost(activity);
        place(row, picture, 34, 800, 1046, 880);
        layOut();
        int[] at = middleOf(plain);
        assertEquals("Works at the library", HeldText.textAt(decor(), at[0], at[1]));
        at = middleOf(picture);
        assertNull("a host that draws no text", HeldText.textAt(decor(), at[0], at[1]));
        assertNull("a view that can't say", HeldText.textOf(new View(activity)));
    }

    @Test
    public void outsideAListThatScrollsUpAndDownNothingOpens() {
        int[] at = middleOf(intro);
        assertEquals(BIO + "\n" + CITY, HeldText.textAt(decor(), at[0], at[1]));

        // In a carousel, a list that scrolls sideways.
        row.removeView(intro);
        RecyclerView carousel = new RecyclerView(activity, false);
        place(row, carousel, 34, 40, 1046, 400);
        carousel.addView(intro, new FrameLayout.LayoutParams(1012, 360));
        layOut();
        at = middleOf(intro);
        assertNull("in a carousel", HeldText.textAt(decor(), at[0], at[1]));

        // In a scroller inside the row.
        carousel.removeView(intro);
        ScrollView scroller = new ScrollView(activity);
        place(row, scroller, 34, 40, 1046, 400);
        scroller.addView(intro, new FrameLayout.LayoutParams(1012, 360));
        layOut();
        at = middleOf(intro);
        assertNull("in a scroller", HeldText.textAt(decor(), at[0], at[1]));

        // On a full-size page, as a reel's caption is.
        scroller.removeView(intro);
        list.removeView(row);
        FrameLayout page = new FrameLayout(activity);
        place(list, page, 0, 0, 1080, 2000);
        place(page, intro, 34, 1500, 1046, 1800);
        layOut();
        at = middleOf(intro);
        assertNull("on a full-size page", HeldText.textAt(decor(), at[0], at[1]));

        // In no list at all.
        page.removeView(intro);
        place(root, intro, 34, 0, 1046, 90);
        layOut();
        at = middleOf(intro);
        assertNull("in no list", HeldText.textAt(decor(), at[0], at[1]));
    }

    @Test
    public void offOrPausedAHoldOpensNothing() {
        Settings.SELECT_HELD_TEXT.save(false);
        assertEquals(MotionEvent.ACTION_UP, hold(intro).getActionMasked());
        assertNull(boxText());

        // Select part of a post's text alone leaves text nothing copies alone too.
        Settings.SELECT_POST_TEXT.save(true);
        assertEquals(MotionEvent.ACTION_UP, hold(intro).getActionMasked());
        assertNull(boxText());

        Settings.SELECT_POST_TEXT.save(false);
        Settings.SELECT_HELD_TEXT.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(MotionEvent.ACTION_UP, hold(intro).getActionMasked());
        assertNull(boxText());
        assertFalse(statusLine(), statusLine().contains(HeldText.OPENED));
    }

    @Test
    public void itComesBeforeLongPressOpensComments() {
        Settings.LONG_PRESS_OPENS_COMMENTS.save(true);
        assertEquals(MotionEvent.ACTION_CANCEL, hold(intro).getActionMasked());
        assertEquals(BIO + "\n" + CITY, boxText());
        assertTrue("nothing of Facebook's ran: " + facebook, facebook.isEmpty());
    }
}
