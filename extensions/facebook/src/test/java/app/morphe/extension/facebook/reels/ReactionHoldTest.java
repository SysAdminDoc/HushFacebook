/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.FrameLayout;
import android.widget.PopupWindow;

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
import org.robolectric.shadows.ShadowLog;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hold to react (#454): a press held on a feed post's photo long-clicks the post's Like, the
 * first button of its footer, as Facebook's own long press on Like does. With Pick each time the rest
 * of the gesture goes to Like in Like's coordinates, screen ones kept, so sliding over the tray and
 * letting go picks; the post itself gets a cancel. With one reaction chosen, the tray Like opens is
 * clicked at that reaction through its accessibility helper once it lists all seven. Like only lets
 * the hold's tray through. The post copies the S22's Home feed: Like, Comment and Share touching in
 * one clickable bar.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class ReactionHoldTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final List<String> clicked = new ArrayList<>();
    /** What Like got: its long press, and each touch as action, local x and y, then screen x and y. */
    private final List<String> like = new ArrayList<>();
    /** What Like only answered, asked as Like's long press ran. */
    private final List<Boolean> skipped = new ArrayList<>();
    /** The reactions clicked in the tray, by place. */
    private final List<Integer> picked = new ArrayList<>();
    private ActivityController<Activity> window;
    private Activity activity;
    private FrameLayout root;
    private View photo;
    private View likeButton;
    /** What the tray Like's long press shows holds, place by place, as FeedbackReaction ids; null shows none. */
    private int[] trayKeys = STOCK;
    /** Whether its accessibility helper lists Facebook's label node after the reactions, as 587 and 588's do. */
    private boolean trayLabel;
    /** Whether a screen reader runs, so the tray's helper builds each reaction's node. */
    private boolean screenReader;
    /** The last tray shown. */
    private Tray tray;
    /** Whether the tray shows in a popup window over Like, as Facebook shows it, rather than inside the screen. */
    private boolean trayInPopup;
    /** The popup the last tray shows in, when {@link #trayInPopup}. */
    private PopupWindow popup;
    /** Where Facebook puts the popup's top: over Like, the tray's height above it. */
    private static final int TRAY_TOP = 628;
    private static final int TRAY_HEIGHT = 160;
    /** Facebook's seven in the tray's own order, as FeedbackReaction ids: Like, Love, Care, Haha, Wow, Sad, Angry. */
    private static final int[] STOCK = {1, 2, 16, 4, 3, 7, 8};
    /** What Facebook's touch interceptor got after the patch's question, as the action. */
    private final List<String> interceptor = new ArrayList<>();
    /** Where a lift on Like gives a reaction, as Facebook's tray does under the finger; -1 for nowhere. */
    private int pickAtX = -1;
    /** The player whose video the photo becomes in {@link #photoPlaysAVideo}, held here since the hold keeps players weakly. */
    private final Object player = new Object();
    /** The feed list the post sits in. */
    private RecyclerView list;

    @Before
    public void setUp() {
        PostLongPress.reset();
        FeedVideoHold.reset();
        StoppedListHold.reset();
        ReactionHold.keys = (dock, place) -> dock instanceof Tray ? ((Tray) dock).keyAt(place) : ReactionHold.PAST_THE_END;
        Settings.HOLD_PHOTO_TO_REACT.save(true);
        Settings.HOLD_VIDEO_TO_REACT.save(true);
        window = Robolectric.buildActivity(Activity.class).setup();
        activity = window.get();
        root = new FrameLayout(activity);
        list = new RecyclerView(activity, true);
        place(root, list, 0, 100, 1080, 2100);
        post(list);
        activity.setContentView(root);
        layOut();
        window.windowFocusChanged(true);
        waitFor(0);
    }

    @After
    public void restore() {
        if (popup != null && popup.isShowing()) popup.dismiss();
        PostLongPress.reset();
        FeedVideoHold.reset();
        StoppedListHold.reset();
        ReactionHold.keys = ReactionHold::reactionKeyStub;
        BaseSettings.DEBUG.resetToDefault();
        Settings.SKIP_HOLD_THAT_STOPS_SCROLL.resetToDefault();
        Settings.HOLD_PHOTO_TO_REACT.resetToDefault();
        Settings.HOLD_VIDEO_TO_REACT.resetToDefault();
        Settings.HOLD_FEED_VIDEO_FOR_2X.resetToDefault();
        Settings.HOLD_REACTION.resetToDefault();
        Settings.LONG_PRESS_OPENS_COMMENTS.resetToDefault();
        Settings.LIKE_ONLY.resetToDefault();
        HookStatus.clear();
    }

    private static void bothSwitchesOff() {
        Settings.HOLD_PHOTO_TO_REACT.save(false);
        Settings.HOLD_VIDEO_TO_REACT.save(false);
    }

    /** The post's photo becomes a feed video, its player attached to it the way Facebook attaches one. */
    private void photoPlaysAVideo() {
        FeedVideoHold.access = new FeedVideoHold.Players() {
            @Override
            public ViewGroup view(Object of) {
                return of == player ? (ViewGroup) photo : null;
            }

            @Override
            public Object origin(Object of) {
                return null;
            }

            @Override
            public float speed(Object of) {
                return 1f;
            }

            @Override
            public void speed(Object of, float speed) {
            }
        };
        FeedVideoHold.attached((ViewGroup) photo, player);
    }

    /** A feed post: name line, photo, then the footer bar with Like, Comment and Share. */
    private void post(ViewGroup into) {
        FrameLayout post = new FrameLayout(activity);
        place(into, post, 0, 0, 1080, 1000);
        FrameLayout header = new FrameLayout(activity);
        header.setClickable(true);
        place(post, header, 0, 0, 1080, 181);
        photo = new FrameLayout(activity);
        photo.setOnClickListener(v -> clicked.add("photo tap"));
        photo.setOnLongClickListener(v -> clicked.add("photo long"));
        place(post, photo, 0, 181, 1080, 688);
        FrameLayout bar = new FrameLayout(activity);
        bar.setClickable(true);
        place(post, bar, 0, 688, 1080, 812);
        likeButton = button("like");
        likeButton.setOnLongClickListener(v -> {
            like.add("long");
            skipped.add(CommentSheetOptions.skipReactionPicker());
            if (trayKeys != null) showTray();
            return true;
        });
        likeButton.setOnTouchListener((v, event) -> {
            like.add(MotionEvent.actionToString(event.getActionMasked()) + " " + Math.round(event.getX()) + ","
                    + Math.round(event.getY()) + " " + Math.round(event.getRawX()) + "," + Math.round(event.getRawY()));
            // Facebook's tray gives the reaction under a finger that lets go on one, and stops taking
            // touches as it closes. 588 closes it on every lift (LX/039O;->A01 calls A02, which makes
            // the popup untouchable), and a lift that picked nothing opens it to tap a moment later.
            if (event.getActionMasked() == MotionEvent.ACTION_UP && popup != null) {
                popup.setTouchable(false);
                popup.update();
                if (Math.round(event.getRawX()) == pickAtX) {
                    picked.add(-1);
                } else {
                    PopupWindow shown = popup;
                    v.postDelayed(() -> {
                        shown.setTouchable(true);
                        shown.update();
                    }, 16);
                }
            }
            return true;
        });
        place(bar, likeButton, 0, 0, 162, 124);
        place(bar, button("comment"), 162, 0, 324, 124);
        place(bar, button("share"), 324, 0, 448, 124);
    }

    /** What Facebook does on Like's long press: makes the tray, which the patch hands over, and shows it. */
    private void showTray() {
        tray = new Tray(activity, trayKeys, trayLabel, screenReader, picked);
        ReactionHold.dockMade(tray);
        if (trayInPopup) {
            // As 588's reaction picker does: a focusable popup the tray's size over Like, placed from the
            // top of the screen, whose touch interceptor takes every touch, the patch asking first with
            // the tray's pill.
            popup = new PopupWindow(tray, 900, TRAY_HEIGHT);
            popup.setTouchable(true);
            popup.setFocusable(true);
            popup.setClippingEnabled(false);
            popup.setBackgroundDrawable(new ColorDrawable(0));
            Tray shown = tray;
            popup.setTouchInterceptor((v, event) -> {
                if (ReactionHold.trayTouched(v, event, shown.pill)) return true;
                interceptor.add(MotionEvent.actionToString(event.getActionMasked()));
                return true;
            });
            popup.showAtLocation(root, Gravity.TOP | Gravity.LEFT, 100, TRAY_TOP);
            return;
        }
        place(root, tray, 100, 400, 1000, 560);
        layOut();
    }

    /** The layout of the popup the tray shows in. */
    private WindowManager.LayoutParams trayWindow() {
        return (WindowManager.LayoutParams) tray.getRootView().getLayoutParams();
    }

    /** A touch on the screen while the popup shows, which goes to the popup: the patch's question, then Facebook's interceptor. */
    private MotionEvent onPopup(int action, int x, int y) {
        MotionEvent event = event(action, x, y);
        tray.getRootView().dispatchTouchEvent(event);
        return event;
    }

    /** Where on the screen the tray's [n]th reaction sits. */
    private Rect reaction(int n) {
        return tray.reaction(n);
    }

    /**
     * The reaction tray, holding [keys] place by place and noting which place it clicks. As 588's
     * does on a phone with no screen reader running, its accessibility helper (LX/0iVu) lists one
     * node per place, by the place's number, then with [label] the node -3, a label it never clicks:
     * the tray's own class, one pixel at the pill's top left, described by a label string. Unless a
     * [screenReader] runs it builds no reaction's node (none has a label, and Facebook's
     * ExploreByTouchHelper throws), nor any node it doesn't list. It draws the reactions on a pill
     * that ends short of its popup's bottom.
     */
    private static final class Tray extends View {
        /** The id of the label node 587's and 588's helpers list after the reactions. */
        static final int LABEL = -3;
        static final String TRAY_CLASS = "com.facebook.feedback.sharedcomponents.reactions.dock.RopeStyleUFIDockView";
        static final String NO_LABEL = "Callbacks must add text or a content description in populateNodeForVirtualViewId()";
        private static final String[] NAMES = {"Like", "Love", "Care", "Haha", "Wow", "Sad", "Angry"};
        private final int[] keys;
        private final boolean label;
        private final boolean screenReader;
        private final List<Integer> picked;
        /** The pill behind the reactions, in the tray's own coordinates. */
        final Drawable pill = new ColorDrawable(0xFFFFFFFF);

        Tray(Context context, int[] keys, boolean label, boolean screenReader, List<Integer> picked) {
            super(context);
            this.keys = keys;
            this.label = label;
            this.screenReader = screenReader;
            this.picked = picked;
            pill.setBounds(10, 20, 880, 140);
        }

        /** Where on the screen the label node sits: one pixel at the pill's top left. */
        Rect labelBounds() {
            int[] at = new int[2];
            getLocationOnScreen(at);
            Rect pillBounds = pill.getBounds();
            return new Rect(at[0] + pillBounds.left, at[1] + pillBounds.top, at[0] + pillBounds.left + 1, at[1] + pillBounds.top + 1);
        }

        /** What the patch's stub reads at [place]. */
        int keyAt(int place) {
            return place < 0 || place >= keys.length ? ReactionHold.PAST_THE_END : keys[place];
        }

        /** Where on the screen reaction [n] sits: in a row across the pill, 100 px each, 20 apart. */
        Rect reaction(int n) {
            int[] at = new int[2];
            getLocationOnScreen(at);
            int left = at[0] + 20 + n * 120;
            return new Rect(left, at[1] + 30, left + 100, at[1] + 130);
        }

        @Override
        public AccessibilityNodeProvider getAccessibilityNodeProvider() {
            return new AccessibilityNodeProvider() {
                @Override
                public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
                    if (label && id == LABEL) {
                        AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(Tray.this, LABEL);
                        info.setClassName(TRAY_CLASS);
                        info.setBoundsInScreen(labelBounds());
                        info.setVisibleToUser(true);
                        info.setContentDescription("Reactions");
                        return info;
                    }
                    if (screenReader && id >= 0 && id < keys.length) {
                        AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(Tray.this, id);
                        info.setClassName("android.view.View");
                        info.setBoundsInScreen(reaction(id));
                        info.setVisibleToUser(true);
                        info.setContentDescription(NAMES[id]);
                        return info;
                    }
                    if (id != View.NO_ID) throw new RuntimeException(NO_LABEL);
                    AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(Tray.this);
                    for (int i = 0; i < keys.length; i++) info.addChild(Tray.this, i);
                    if (label) info.addChild(Tray.this, LABEL);
                    return info;
                }

                @Override
                public boolean performAction(int id, int action, Bundle arguments) {
                    if (action != AccessibilityNodeInfo.ACTION_CLICK || id < 0 || id >= keys.length) return false;
                    picked.add(id);
                    return true;
                }
            };
        }
    }

    private View button(String label) {
        View view = new View(activity);
        view.setOnClickListener(v -> clicked.add(label));
        return view;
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

    private static int[] middleOf(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new int[] {at[0] + view.getWidth() / 2, at[1] + view.getHeight() / 2};
    }

    private static MotionEvent event(int action, int x, int y) {
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, x, y, 0);
    }

    private MotionEvent send(MotionEvent event) {
        PostLongPress.touch(activity, event);
        return event;
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void holdLongEnough() {
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_GESTURES + ":")) return line;
        }
        return "";
    }

    @Test
    public void aHoldOnThePhotoOpensLikesTrayAndHandsLikeTheRestOfTheGesture() {
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals(List.of("long"), like);
        assertTrue("no comment, no photo: " + clicked, clicked.isEmpty());
        assertEquals("the footer's first button is Like", likeButton, PostLongPress.likeButton((View) photo.getParent()));

        int[] likeAt = new int[2];
        likeButton.getLocationInWindow(likeAt);
        int x = at[0] + 300;
        int y = at[1] - 200;
        assertEquals("the post gets a cancel", MotionEvent.ACTION_CANCEL,
                send(event(MotionEvent.ACTION_MOVE, x, y)).getActionMasked());
        assertEquals("the lift goes on as a cancel too", MotionEvent.ACTION_CANCEL,
                send(event(MotionEvent.ACTION_UP, x, y)).getActionMasked());
        assertEquals(List.of("long",
                "ACTION_MOVE " + (x - likeAt[0]) + "," + (y - likeAt[1]) + " " + x + "," + y,
                "ACTION_UP " + (x - likeAt[0]) + "," + (y - likeAt[1]) + " " + x + "," + y), like);
        assertTrue("Pick each time clicks nothing in the tray: " + picked, picked.isEmpty());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.OPENED + " 1"));
        assertTrue(statusLine(), statusLine().contains(PostLongPress.HELD + " 1"));

        // The next gesture is Facebook's again, and Like gets none of it.
        assertEquals(MotionEvent.ACTION_DOWN, send(event(MotionEvent.ACTION_DOWN, at[0], at[1])).getActionMasked());
        assertEquals(MotionEvent.ACTION_MOVE, send(event(MotionEvent.ACTION_MOVE, at[0], at[1])).getActionMasked());
        assertEquals(MotionEvent.ACTION_UP, send(event(MotionEvent.ACTION_UP, at[0], at[1])).getActionMasked());
        holdLongEnough();
        assertEquals(3, like.size());
    }

    /** A tray to pick from opens by the finger: its popup moves up by how far the finger is above Like. */
    @Test
    public void aTrayToPickFromOpensByTheFinger() {
        trayInPopup = true;
        int[] at = middleOf(photo);
        int[] likeAt = new int[2];
        likeButton.getLocationOnScreen(likeAt);
        int by = Math.round(at[1] - (likeAt[1] + likeButton.getHeight() / 2f));
        assertTrue("the finger is above Like: " + by, by < -200);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals(List.of("long"), like);
        assertEquals("the tray's window moved up by the finger's height above Like", TRAY_TOP + by, trayWindow().y);
        assertTrue(statusLine(), statusLine().contains(ReactionHold.PLACED + " 1"));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(100);
        assertTrue("Pick one each time leaves the tray open to tap", popup.isShowing());
        assertEquals("and moves it once", TRAY_TOP + by, trayWindow().y);
    }

    /**
     * A press off the reactions of a tray a hold left open closes it and gives nothing, even in the
     * tray's reach below them, where Facebook would pick the reaction above the finger. A press on a
     * reaction goes on to Facebook.
     */
    @Test
    public void aTapOffTheReactionsClosesTheHoldsTrayAndGivesNothing() {
        trayInPopup = true;
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(100);
        assertTrue("the lift leaves the tray open to tap", popup.isShowing());

        Rect love = reaction(1);
        onPopup(MotionEvent.ACTION_DOWN, love.centerX(), love.centerY());
        onPopup(MotionEvent.ACTION_UP, love.centerX(), love.centerY());
        assertEquals("a tap on a reaction is Facebook's", List.of("ACTION_DOWN", "ACTION_UP"), interceptor);
        assertTrue(popup.isShowing());

        Rect wow = reaction(4);
        onPopup(MotionEvent.ACTION_DOWN, wow.centerX(), wow.bottom + 20);
        onPopup(MotionEvent.ACTION_MOVE, wow.centerX(), wow.bottom + 25);
        onPopup(MotionEvent.ACTION_UP, wow.centerX(), wow.bottom + 25);
        assertEquals("Facebook never saw the press under Wow", 2, interceptor.size());
        waitFor(500);
        assertFalse("the press closed the tray", popup.isShowing());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.CLOSED_BY_TAP + " 1"));
        assertTrue("and picked nothing: " + picked, picked.isEmpty());
    }

    /** The tray Like's own long press opens isn't a hold's, so every press on it stays Facebook's. */
    @Test
    public void aTrayLikesOwnLongPressOpenedIsLeftToFacebook() {
        trayInPopup = true;
        int[] at = middleOf(likeButton);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        likeButton.performLongClick();
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        assertTrue(popup.isShowing());
        assertEquals("Facebook's own tray stays where Facebook put it", TRAY_TOP, trayWindow().y);

        Rect wow = reaction(4);
        onPopup(MotionEvent.ACTION_DOWN, wow.centerX(), wow.bottom + 20);
        onPopup(MotionEvent.ACTION_UP, wow.centerX(), wow.bottom + 20);
        assertEquals(List.of("ACTION_DOWN", "ACTION_UP"), interceptor);
        assertTrue(popup.isShowing());
    }

    /**
     * Slide to pick one: letting go without having picked closes the tray Facebook would leave open,
     * and a slide that lets go on a reaction gives it, leaving the closing tray to Facebook.
     */
    @Test
    public void slideToPickOneClosesATrayTheLiftLeftOpen() {
        trayInPopup = true;
        Settings.HOLD_REACTION.save(HoldReaction.SLIDE);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertTrue(popup.isShowing());
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(500);
        assertFalse("letting go off the reactions closed the tray", popup.isShowing());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.CLOSED_ON_LIFT + " 1"));
        assertTrue(picked.toString(), picked.isEmpty());

        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        Rect haha = reaction(3);
        pickAtX = haha.centerX();
        send(event(MotionEvent.ACTION_MOVE, haha.centerX(), haha.centerY()));
        send(event(MotionEvent.ACTION_UP, haha.centerX(), haha.centerY()));
        waitFor(500);
        assertEquals("the slide gave the reaction it let go on", List.of(-1), picked);
        assertTrue("the closing tray is Facebook's to close", popup.isShowing());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.CLOSED_ON_LIFT + " 1"));
    }

    @Test
    public void oneReactionChosenIsClickedInTheTrayOnceItShows() {
        Settings.HOLD_REACTION.save(HoldReaction.LOVE);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        waitFor(200);
        assertEquals("Love is second in the tray", List.of(1), picked);
        assertTrue(statusLine(), statusLine().contains(ReactionHold.REACTED + " 1"));
        assertEquals(MotionEvent.ACTION_CANCEL, send(event(MotionEvent.ACTION_MOVE, at[0] + 50, at[1])).getActionMasked());
        assertEquals(MotionEvent.ACTION_CANCEL, send(event(MotionEvent.ACTION_UP, at[0] + 50, at[1])).getActionMasked());
        assertEquals("with a reaction chosen Like gets no touches", List.of("long"), like);

        Settings.HOLD_REACTION.save(HoldReaction.ANGRY);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(200);
        assertEquals(List.of(1, 6), picked);
    }

    /** A hold with [choice] chosen, given time to click, then let go. */
    private void holdFor(HoldReaction choice) {
        Settings.HOLD_REACTION.save(choice);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        waitFor(1000);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
    }

    @Test
    public void aRightToLeftTrayOfSevenGetsTheChosenReactionWhereverItSits() {
        // 588's picker hands the tray its reactions the other way round in a right-to-left layout
        // (LX/039O;->A0A reverses them when A03 says so), so Love is sixth.
        trayKeys = new int[] {8, 7, 3, 4, 16, 2, 1};
        holdFor(HoldReaction.LOVE);
        assertEquals("Love, sixth in a right-to-left tray", List.of(5), picked);
        assertTrue(statusLine(), statusLine().contains(ReactionHold.REACTED + " 1"));
    }

    @Test
    public void aTrayOfEightWithFacebooksLabelNodeLastStillGetsTheChosenReaction() {
        // #607: 587's and 588's helpers list a label node (-3) after the seven, so the tray lists 8.
        trayKeys = STOCK;
        trayLabel = true;
        holdFor(HoldReaction.LOVE);
        assertEquals("Love is second, the label after Angry", List.of(1), picked);
        assertTrue(statusLine(), statusLine().contains(ReactionHold.REACTED + " 1"));
    }

    @Test
    public void aTrayOfEightWithSomethingElseFirstStillGetsTheChosenReaction() {
        trayKeys = new int[] {ReactionHold.NOT_A_REACTION, 1, 2, 16, 4, 3, 7, 8};
        holdFor(HoldReaction.LOVE);
        assertEquals("Love is third, after a place that isn't a reaction and Like", List.of(2), picked);
        assertTrue(statusLine(), statusLine().contains(ReactionHold.REACTED + " 1"));
    }

    @Test
    public void aTrayOfPlaceholdersIsNeverClicked() {
        // While its reactions load, the tray holds placeholders (588's LX/0bJo), none of them one.
        trayKeys = new int[7];
        java.util.Arrays.fill(trayKeys, ReactionHold.NOT_A_REACTION);
        holdFor(HoldReaction.WOW);
        assertTrue(picked.toString(), picked.isEmpty());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.OTHER_TRAY + " 1"));
    }

    @Test
    public void whatATrayThatDoesntListSevenHoldsIsLoggedOncePerProcess() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        trayKeys = STOCK;
        trayLabel = true;
        holdFor(HoldReaction.LOVE);
        Rect label = tray.labelBounds();
        root.removeView(tray);
        holdFor(HoldReaction.HAHA);
        assertEquals(List.of(1, 3), picked);
        List<String> named = trayLines();
        assertEquals(named.toString(), 1, named.size());
        // #607: each place's node, and each node past the places, as the helper builds it or why it can't.
        StringBuilder wanted = new StringBuilder("the tray lists 8 nodes and holds 7 reactions: ");
        String[] files = {"like", "love", "care", "haha", "wow", "sad", "angry"};
        for (int place = 0; place < files.length; place++) {
            wanted.append(place).append(' ').append(files[place]).append(" (no node: ").append(Tray.NO_LABEL).append("), ");
        }
        wanted.append("and node -3 outside its reaction list (").append(Tray.TRAY_CLASS).append(' ')
                .append(label.toShortString()).append(" shown, described \"Reactions\")");
        assertTrue(named.get(0), named.get(0).endsWith(wanted.toString()));
    }

    @Test
    public void withAScreenReaderEachReactionsNodeIsDescribed() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        trayKeys = STOCK;
        trayLabel = true;
        screenReader = true;
        holdFor(HoldReaction.LOVE);
        assertEquals(List.of(1), picked);
        List<String> named = trayLines();
        assertEquals(named.toString(), 1, named.size());
        assertTrue(named.get(0), named.get(0).contains(
                "1 love (android.view.View " + tray.reaction(1).toShortString() + " shown, described \"Love\"), 2 care ("));
    }

    @Test
    public void aTrayOfSevenReactionsAndNothingElseIsNotLogged() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        trayKeys = STOCK;
        holdFor(HoldReaction.SAD);
        assertEquals(List.of(5), picked);
        assertTrue(trayLines().toString(), trayLines().isEmpty());
    }

    @Test
    public void aTrayListingSevenOfWhichOneIsNoReactionIsLogged() {
        // Counted by what each place is: seven listed nodes with a placeholder among them hold six reactions.
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        trayKeys = new int[] {1, 2, ReactionHold.NOT_A_REACTION, 4, 3, 7, 8};
        holdFor(HoldReaction.LOVE);
        assertEquals(List.of(1), picked);
        List<String> named = trayLines();
        assertEquals(named.toString(), 1, named.size());
        assertTrue(named.get(0), named.get(0).contains("the tray lists 7 nodes and holds 6 reactions: 0 like ("));
        assertTrue(named.get(0), named.get(0).contains(", 2 not a reaction (no node: "));
    }

    /** The debug lines describing a tray. */
    private static List<String> trayLines() {
        List<String> named = new ArrayList<>();
        for (ShadowLog.LogItem line : ShadowLog.getLogs()) {
            if (line.msg != null && line.msg.contains("Feed post reactions: the tray lists")) named.add(line.msg);
        }
        return named;
    }

    @Test
    public void aTrayWithoutTheChosenReactionIsLeftOpenToPickFrom() {
        Settings.HOLD_REACTION.save(HoldReaction.WOW);
        trayKeys = new int[] {1, 2, 16, 4, 7, 8};
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        waitFor(1000);
        assertTrue(picked.toString(), picked.isEmpty());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.OTHER_TRAY + " 1"));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        root.removeView(tray);

        trayKeys = null;
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        waitFor(1000);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        assertTrue(statusLine(), statusLine().contains(ReactionHold.NO_TRAY + " 1"));
    }

    @Test
    public void aLaterHoldStopsTheEarlierOnesClick() {
        Settings.HOLD_REACTION.save(HoldReaction.SAD);
        trayKeys = null;
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        // A tray from somewhere else shows before the hold's wait runs out.
        trayKeys = STOCK;
        bothSwitchesOff();
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        showTray();
        waitFor(1000);
        assertTrue("only the hold that opened a tray clicks in it: " + picked, picked.isEmpty());
    }

    @Test
    public void likeOnlyLetsTheHoldsTrayThroughAndNoOtherLongPress() {
        Settings.LIKE_ONLY.save(true);
        assertTrue("Like's own long press stays skipped", CommentSheetOptions.skipReactionPicker());
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("the hold's tray opens", List.of(false), skipped);
        assertFalse("and stays let through while the finger picks", CommentSheetOptions.skipReactionPicker());
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        assertTrue("the lift ends it", CommentSheetOptions.skipReactionPicker());

        Settings.HOLD_REACTION.save(HoldReaction.CARE);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        waitFor(200);
        assertEquals(List.of(false, false), skipped);
        assertEquals(List.of(2), picked);
        assertTrue("the click's over", CommentSheetOptions.skipReactionPicker());
    }

    @Test
    public void onAFeedPostReactingComesBeforeOpeningComments() {
        Settings.LONG_PRESS_OPENS_COMMENTS.save(true);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals(List.of("long"), like);
        assertTrue(clicked.toString(), clicked.isEmpty());
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));

        bothSwitchesOff();
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("with the switch off the hold opens comments again", List.of("comment"), clicked);
        assertEquals("Like got the first hold's lift and no second long press", 2, like.size());
    }

    @Test
    public void aLikeWithNoLongPressLeavesTheGestureToFacebook() {
        likeButton.setLongClickable(false);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertTrue(like.toString(), like.isEmpty());
        assertEquals(MotionEvent.ACTION_UP, send(event(MotionEvent.ACTION_UP, at[0], at[1])).getActionMasked());
        assertTrue(statusLine(), statusLine().contains(ReactionHold.NO_LONG_PRESS + " 1"));
    }

    @Test
    public void withTheSwitchOffAHoldIsFacebooks() {
        bothSwitchesOff();
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals(MotionEvent.ACTION_UP, send(event(MotionEvent.ACTION_UP, at[0], at[1])).getActionMasked());
        assertTrue(like.toString(), like.isEmpty());
        assertTrue(clicked.toString(), clicked.isEmpty());
    }

    /** Hold a feed photo to react alone reacts on a photo and leaves a hold on a feed video to Facebook. */
    @Test
    public void thePhotoSwitchAloneLeavesAVideosHoldToFacebook() {
        Settings.HOLD_VIDEO_TO_REACT.save(false);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("a photo's hold reacts", List.of("long"), like);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));

        photoPlaysAVideo();
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("the video's hold goes on as Facebook's", MotionEvent.ACTION_UP,
                send(event(MotionEvent.ACTION_UP, at[0], at[1])).getActionMasked());
        assertEquals("Like got the first hold's lift and no second long press", 2, like.size());
        assertTrue(clicked.toString(), clicked.isEmpty());
        assertTrue(statusLine(), statusLine().contains(PostLongPress.REACT_OFF + " 1"));
        assertTrue(statusLine(), statusLine().contains(PostLongPress.HELD + " 1"));
    }

    /**
     * Hold a feed video to react alone reacts on a video, and a hold on a photo goes to Long press
     * opens comments as it would with no react switch on.
     */
    @Test
    public void theVideoSwitchAloneReactsOnAVideoAndLeavesAPhotoToComments() {
        Settings.HOLD_PHOTO_TO_REACT.save(false);
        Settings.LONG_PRESS_OPENS_COMMENTS.save(true);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("a photo's hold opens comments", List.of("comment"), clicked);
        assertTrue(like.toString(), like.isEmpty());
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));

        photoPlaysAVideo();
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("a video's hold reacts", List.of("long"), like);
        assertEquals("and opens no comments", List.of("comment"), clicked);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        assertTrue(statusLine(), statusLine().contains(ReactionHold.OPENED + " 1"));
        assertTrue(statusLine(), statusLine().contains(PostLongPress.OPENED + " 1"));
    }

    /** With Hold a feed video for 2x on, a hold on a feed video is that one's, and it reacts again once 2x is off. */
    @Test
    public void holdAFeedVideoFor2xComesFirstOnAVideo() {
        Settings.HOLD_PHOTO_TO_REACT.save(false);
        photoPlaysAVideo();
        FeedVideoHold.inBuildForTests = true;
        Settings.HOLD_FEED_VIDEO_FOR_2X.save(true);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertTrue(like.toString(), like.isEmpty());
        assertTrue(statusLine(), statusLine().contains(PostLongPress.ON_VIDEO + " 1"));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));

        Settings.HOLD_FEED_VIDEO_FOR_2X.save(false);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals(List.of("long"), like);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
    }

    /**
     * One frame of the feed moving up by [dy], as a RecyclerView moves it: its rows shift, and the
     * window tells its scroll listeners as it draws.
     */
    private void feedMoves(int dy) throws Exception {
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).offsetTopAndBottom(-dy);
        Method dispatch = ViewTreeObserver.class.getDeclaredMethod("dispatchOnScrollChanged");
        dispatch.setAccessible(true);
        dispatch.invoke(activity.getWindow().getDecorView().getViewTreeObserver());
    }

    /** A fling: a finger drags the feed up and lets go, and it goes on moving for a few frames. */
    private void fling() throws Exception {
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        waitFor(16);
        send(event(MotionEvent.ACTION_MOVE, at[0], at[1] - 100));
        feedMoves(20);
        waitFor(16);
        send(event(MotionEvent.ACTION_UP, at[0], at[1] - 150));
        for (int frame = 0; frame < 5; frame++) {
            waitFor(16);
            feedMoves(10);
        }
    }

    /**
     * Ignore holds that stop a scroll (#657): a finger that comes down while the feed still moves
     * stops it, and holding it there opens no reactions, neither through Hold a feed photo to react
     * nor through Facebook's own long press on Like. Off, the hold reacts as it always did.
     */
    @Test
    public void aHoldThatStopsTheMovingFeedOpensNoReactions() throws Exception {
        assertFalse("Ignore holds that stop a scroll doesn't start off", Settings.SKIP_HOLD_THAT_STOPS_SCROLL.get());
        Settings.SKIP_HOLD_THAT_STOPS_SCROLL.save(true);
        fling();
        // A frame after the feed last moved, the finger comes down on the photo and stays.
        waitFor(16);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertTrue("the hold that stopped the feed opened the reactions: " + like, like.isEmpty());
        assertTrue(statusLine(), statusLine().contains(StoppedListHold.FEED_HOLD + " 1"));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));

        // Facebook's own long press on Like, from a finger that stopped the feed on it.
        fling();
        waitFor(16);
        int[] onLike = middleOf(likeButton);
        send(event(MotionEvent.ACTION_DOWN, onLike[0], onLike[1]));
        waitFor(ViewConfiguration.getLongPressTimeout());
        likeButton.performLongClick();
        assertEquals("Like's long press that stopped the feed opened the reactions", List.of(true), skipped);
        send(event(MotionEvent.ACTION_UP, onLike[0], onLike[1]));

        Settings.SKIP_HOLD_THAT_STOPS_SCROLL.save(false);
        like.clear();
        skipped.clear();
        fling();
        waitFor(16);
        at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("with the switch off the hold reacts as before", List.of("long"), like);
        assertEquals(List.of(false), skipped);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
    }

    /**
     * A finger that comes down on the still feed and moves it before it rests there opens no
     * reactions either, on the photo or on Like.
     */
    @Test
    public void aHoldThatDraggedTheFeedBeforeItRestedOpensNoReactions() throws Exception {
        Settings.SKIP_HOLD_THAT_STOPS_SCROLL.save(true);
        int[] at = middleOf(photo);
        // A tap first, which starts the listening, and the feed is still long after it.
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(1000);

        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        waitFor(16);
        feedMoves(6);
        holdLongEnough();
        assertTrue("the hold that dragged the feed opened the reactions: " + like, like.isEmpty());
        assertTrue(statusLine(), statusLine().contains(StoppedListHold.FEED_HOLD + " 1"));
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(1000);

        int[] onLike = middleOf(likeButton);
        send(event(MotionEvent.ACTION_DOWN, onLike[0], onLike[1]));
        waitFor(16);
        feedMoves(6);
        waitFor(ViewConfiguration.getLongPressTimeout());
        likeButton.performLongClick();
        assertEquals("Like's long press after a drag opened the reactions", List.of(true), skipped);
        send(event(MotionEvent.ACTION_UP, onLike[0], onLike[1]));
    }

    /** With the switch on, a hold on a feed that came to rest by itself reacts as it always did. */
    @Test
    public void aHoldOnTheFeedAtRestStillOpensTheReactions() throws Exception {
        Settings.SKIP_HOLD_THAT_STOPS_SCROLL.save(true);
        fling();
        waitFor(500);
        int[] at = middleOf(photo);
        send(event(MotionEvent.ACTION_DOWN, at[0], at[1]));
        holdLongEnough();
        assertEquals("a hold on the resting feed reacts", List.of("long"), like);
        assertEquals(List.of(false), skipped);
        send(event(MotionEvent.ACTION_UP, at[0], at[1]));
        waitFor(1000);

        skipped.clear();
        int[] onLike = middleOf(likeButton);
        send(event(MotionEvent.ACTION_DOWN, onLike[0], onLike[1]));
        waitFor(ViewConfiguration.getLongPressTimeout());
        likeButton.performLongClick();
        assertEquals("Like's long press on the resting feed was kept closed", List.of(false), skipped);
        send(event(MotionEvent.ACTION_UP, onLike[0], onLike[1]));
        assertFalse(statusLine(), statusLine().contains(StoppedListHold.FEED_HOLD));
    }
}
