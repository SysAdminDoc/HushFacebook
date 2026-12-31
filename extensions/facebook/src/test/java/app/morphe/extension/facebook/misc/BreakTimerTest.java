/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.app.DialogFragment;
import android.content.Intent;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.facebook.navigation.tabbar.ui.TabBarContainerLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import app.morphe.extension.facebook.navigation.FacebookTabs;
import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsEntry;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Take breaks: browsing a feed for the use time puts a cover over it for the break length, and only
 * over feeds and reel screens. A second resume, a rotation, time with the screen off and other pages
 * don't count, time away as long as a break starts the count over, and a break holds across a
 * restart of Facebook or of the phone. The switch off or Hushfacebook paused end it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class BreakTimerTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A browsing screen, as the feed screen check sees it, that counts the times it was sent away. */
    public static final class Feed extends Activity {
        int sentBack;
        /** Where the last touch reached the screen, after anything in front of its window. */
        float touchedX = Float.NaN;

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            touchedX = event.getX();
            return super.dispatchTouchEvent(event);
        }

        @Override
        public boolean moveTaskToBack(boolean nonRoot) {
            sentBack++;
            return true;
        }
    }

    /** A page that isn't browsing, such as a profile or a chat. */
    public static final class Page extends Activity {
    }

    private final List<ActivityController<?>> controllers = new ArrayList<>();
    private final long[] wall = {1_800_000_000_000L};
    /** The wall clock and the time zone the tests give a process, a fixed time unless {@link #clockAt} set one. */
    private LongSupplier wallSeam = () -> wall[0];
    private Supplier<ZoneId> zoneSeam = ZoneId::systemDefault;
    private final ZoneId[] zone = {ZoneId.of("America/New_York")};

    @Before
    public void freshProcess() {
        BreakTimer.forgetForTests();
        seams();
        Settings.TAKE_BREAKS.save(true);
        Settings.BREAK_AFTER.save(BreakTimer.Use.TEN_MINUTES);
        screenOn(true);
    }

    @After
    public void restore() {
        BreakTimer.forgetForTests();
        PauseForTests.resume();
        Settings.TAKE_BREAKS.resetToDefault();
        Settings.BREAK_AFTER.resetToDefault();
        Settings.BREAK_LENGTH.resetToDefault();
        Settings.BREAK_AFTER_REELS.resetToDefault();
        Settings.BREAK_SNOOZE.resetToDefault();
        Settings.BREAK_LOCK.resetToDefault();
        Settings.BREAK_FADE.resetToDefault();
        Settings.BREAK_REELS.resetToDefault();
        Settings.BREAK_AFTER_POSTS.resetToDefault();
        Settings.BREAK_POSTS.resetToDefault();
        Settings.BREAK_REELS_LONGER.resetToDefault();
        Settings.BREAK_DAILY.resetToDefault();
        Settings.BREAK_DAILY_LIMIT.resetToDefault();
        Settings.BREAK_TODAY_READOUT.resetToDefault();
        Settings.BREAK_NIGHT.resetToDefault();
        Settings.BREAK_NIGHT_FROM.resetToDefault();
        Settings.BREAK_NIGHT_UNTIL.resetToDefault();
        for (ActivityController<?> controller : controllers) controller.close();
    }

    /** What a new process starts with, but the feed check and the wall clock the tests' own. */
    private void seams() {
        BreakTimer.feedScreen = activity -> activity instanceof Feed;
        BreakTimer.postsScreen = activity -> activity instanceof Feed;
        BreakTimer.wallClock = wallSeam;
        BreakTimer.zone = zoneSeam;
    }

    /**
     * The phone's clock at [local] in the test's time zone ({@link #zone}, New York unless a test
     * moves it) from now on, going on with the main thread's time, across restarts too.
     */
    private void clockAt(String local) {
        long at = LocalDateTime.parse(local).atZone(zone[0]).toInstant().toEpochMilli();
        long from = SystemClock.elapsedRealtime();
        wallSeam = () -> at + SystemClock.elapsedRealtime() - from;
        zoneSeam = () -> zone[0];
        seams();
    }

    /** Daily total on with [limit] a day, and the use time long enough that no break of its own comes first. */
    private static void dailyTotal(BreakTimer.Daily limit) {
        Settings.BREAK_AFTER.save(BreakTimer.Use.SIXTY_MINUTES);
        Settings.BREAK_DAILY.save(true);
        Settings.BREAK_DAILY_LIMIT.save(limit);
    }

    /** The cover's line that starts with [start]. */
    private static String lineStarting(String start) {
        for (TextView text : texts()) {
            if (text.getText().toString().startsWith(start)) return text.getText().toString();
        }
        throw new AssertionError("the cover has no line starting \"" + start + "\"");
    }

    /** Facebook starting a new process: what's on disk is all that's left. */
    private void restartFacebook() {
        BreakTimer.forgetForTests();
        seams();
    }

    private static void bootCount(int count) {
        android.provider.Settings.Global.putInt(RuntimeEnvironment.getApplication().getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, count);
    }

    private static void screenOn(boolean on) {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(PowerManager.class)).setIsInteractive(on);
    }

    private <T extends Activity> T screen(Class<T> type) {
        ActivityController<T> controller = Robolectric.buildActivity(type).setup();
        controllers.add(controller);
        return controller.get();
    }

    /** [millis] of the main thread's time going by, the count's ticks with it. */
    private static void pass(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** A feed in front for the whole use time but a second, so the next second starts a break. */
    private Feed almostUsedUp() {
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(599_000);
        assertFalse("a break came early", BreakTimer.covering());
        return feed;
    }

    /** A feed browsed until a break covers it. */
    private Feed onABreak() {
        Feed feed = almostUsedUp();
        pass(1_000);
        assertTrue("the use time ran out without a break", BreakTimer.covering());
        return feed;
    }

    private static int coversShowing() {
        int showing = 0;
        for (Dialog dialog : ShadowDialog.getShownDialogs()) {
            if (dialog.isShowing()) showing++;
        }
        return showing;
    }

    private static List<TextView> texts(View view, List<TextView> found) {
        if (view instanceof TextView) found.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) texts(group.getChildAt(i), found);
        }
        return found;
    }

    private static List<TextView> texts() {
        Dialog cover = ShadowDialog.getLatestDialog();
        assertNotNull("no cover was made", cover);
        return texts(cover.getWindow().getDecorView(), new ArrayList<>());
    }

    /** The cover's lines, for a failure to say what it showed instead. */
    private static String shown() {
        List<String> lines = new ArrayList<>();
        for (TextView text : texts()) lines.add(text.getText().toString());
        return lines.toString();
    }

    private static boolean shows(String line) {
        for (TextView text : texts()) {
            if (line.contentEquals(text.getText())) return true;
        }
        return false;
    }

    private static Button button(String label) {
        for (TextView text : texts()) {
            if (text instanceof Button && label.contentEquals(text.getText())) return (Button) text;
        }
        throw new AssertionError("no " + label + " button on the cover");
    }

    /** Reel [id] starting in front, as the player hook hands it over, and whether it plays on. */
    private static void reel(String id, boolean playsOn) {
        BreakTimer.reelStarted();
        BreakTimer.reelPlaying(id, () -> playsOn);
    }

    /** Reels "reel[from]" on, [count] of them, each played until the count checks it. */
    private static void watchReels(int from, int count) {
        for (int i = from; i < from + count; i++) {
            reel("reel" + i, true);
            pass(BreakTimer.REEL_WATCHED_AFTER_MS);
        }
    }

    /** A reel screen in front with reels counted. */
    private Page reelsCounted() {
        Settings.BREAK_AFTER_REELS.save(true);
        Page reels = screen(Page.class);
        BreakTimer.resumed(reels);
        return reels;
    }

    @Test
    public void offLeavesFacebookStock() {
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(61).toMillis());
        assertFalse(BreakTimer.covering());
        assertEquals(0, coversShowing());
    }

    @Test
    public void theUseTimeRunningOutCoversTheFeedForTheBreak() {
        onABreak();
        assertTrue(shows("Time for a break"));
        assertTrue(shows("5:00"));
        assertTrue(shows("Home, Feeds, Video and Reels open again in 5 minutes."));
        assertTrue(shows("Chats, your profile and the Menu still work."));

        pass(Duration.ofMinutes(4).plusSeconds(30).toMillis());
        assertTrue(shows("0:30"));
        assertTrue(shows("Home, Feeds, Video and Reels open again in under a minute."));
        assertTrue(BreakTimer.covering());

        pass(30_000);
        assertFalse("the break outlasted its length", BreakTimer.covering());
        assertEquals("Your break is over.", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void theChosenTimesAreTheOnesUsed() {
        Settings.BREAK_AFTER.save(BreakTimer.Use.FIFTEEN_MINUTES);
        Settings.BREAK_LENGTH.save(BreakTimer.Length.ONE_MINUTE);
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(14).toMillis());
        assertFalse(BreakTimer.covering());
        pass(Duration.ofMinutes(1).toMillis());
        assertTrue(BreakTimer.covering());
        assertTrue(shows("1:00"));
        pass(60_000);
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void otherPagesArentCountedOrCovered() {
        Page page = screen(Page.class);
        BreakTimer.resumed(page);
        pass(Duration.ofMinutes(11).toMillis());
        assertFalse("a page that isn't browsing counted", BreakTimer.covering());

        BreakTimer.paused(page);
        Feed feed = onABreak();
        BreakTimer.paused(feed);
        BreakTimer.resumed(page);
        pass(5_000);
        assertEquals("a profile or chat was covered", 1, coversShowing());
    }

    @Test
    public void aSecondResumeOrARotationDoesntCountTwice() {
        Feed before = screen(Feed.class);
        BreakTimer.resumed(before);
        BreakTimer.resumed(before);
        pass(300_000);
        // Android's order for a rotation: the old screen goes, then the new one comes.
        BreakTimer.paused(before);
        BreakTimer.destroyed(before);
        Feed after = screen(Feed.class);
        BreakTimer.resumed(after);
        pass(299_000);
        assertFalse("time was counted twice", BreakTimer.covering());
        pass(1_000);
        assertTrue(BreakTimer.covering());
    }

    @Test
    public void timeWithTheScreenOffIsntCounted() {
        screenOn(false);
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(11).toMillis());
        assertFalse(BreakTimer.covering());

        screenOn(true);
        pass(Duration.ofMinutes(9).toMillis());
        assertFalse(BreakTimer.covering());
    }

    /**
     * Pass 11b: the Hushfacebook settings are a dialog over the feed, which stays resumed under it,
     * so their time counted toward the break. Six minutes in them add nothing, and the count goes
     * on from where it was once they're closed. Pass 12: that's longer than the five-minute break,
     * and the time in them started the count over as time away.
     */
    @Test
    public void timeInTheHushfacebookSettingsOverAFeedIsntCounted() {
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(5).toMillis());
        assertTrue(SettingsEntry.open(feed));
        pass(Duration.ofMinutes(6).toMillis());
        assertTrue("the settings never showed", SettingsEntry.showingOver(feed));

        ((DialogFragment) feed.getFragmentManager().findFragmentByTag("hushfacebook_settings")).dismiss();
        pass(Duration.ofMinutes(4).toMillis());
        assertFalse("time in the settings counted", BreakTimer.covering());
        pass(Duration.ofMinutes(2).toMillis());
        assertTrue("the count didn't go on after the settings closed", BreakTimer.covering());
    }

    @Test
    public void timeAwayAsLongAsABreakStartsTheCountOver() {
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(9).toMillis());
        BreakTimer.paused(feed);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5));
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(9).toMillis());
        assertFalse("five minutes away didn't start the count over", BreakTimer.covering());

        BreakTimer.paused(feed);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(4));
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(1).toMillis());
        assertTrue("four minutes away started the count over", BreakTimer.covering());
    }

    @Test
    public void leavingAndComingBackDoesntEndABreak() {
        Feed feed = onABreak();
        BreakTimer.paused(feed);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2));
        BreakTimer.resumed(feed);
        pass(1_000);
        assertTrue(BreakTimer.covering());
        assertTrue(shows("Home, Feeds, Video and Reels open again in 3 minutes."));
    }

    @Test
    public void aBreakHoldsAcrossARestartOfFacebook() {
        bootCount(7);
        onABreak();
        pass(60_000);
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        assertTrue("a restart ended the break", BreakTimer.covering());
        assertTrue(shows("Home, Feeds, Video and Reels open again in 4 minutes."));

        pass(Duration.ofMinutes(4).toMillis());
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void aPhoneRestartKeepsTheSmallerTimeLeft() {
        bootCount(7);
        onABreak();
        bootCount(8);
        wall[0] += Duration.ofMinutes(2).toMillis();
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        assertTrue("a phone restart ended the break", BreakTimer.covering());
        assertTrue(shows("3:00"));
    }

    @Test
    public void movingTheClockBackCantLengthenABreak() {
        bootCount(7);
        onABreak();
        bootCount(8);
        wall[0] -= Duration.ofHours(1).toMillis();
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        assertTrue(BreakTimer.covering());
        assertTrue(shows("5:00"));
    }

    @Test
    public void aCountFromBeforeAPhoneRestartStartsOver() {
        bootCount(7);
        Feed feed = almostUsedUp();
        BreakTimer.paused(feed);
        bootCount(8);
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(9).toMillis());
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void switchingItOffEndsTheBreakAndTheCount() {
        onABreak();
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(BreakTimer.covering());

        Settings.TAKE_BREAKS.save(true);
        BreakTimer.switched();
        pass(Duration.ofMinutes(9).toMillis());
        assertFalse("the old count or break came back", BreakTimer.covering());
        pass(Duration.ofMinutes(1).toMillis());
        assertTrue("turning it on again didn't count", BreakTimer.covering());
    }

    @Test
    public void pausedHushfacebookEndsTheBreak() {
        onABreak();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        pass(1_000);
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void aScreenAReelStartedOnCountsAndIsCovered() {
        Page reels = screen(Page.class);
        BreakTimer.resumed(reels);
        BreakTimer.reelStarted();
        pass(600_000);
        assertTrue("reels didn't count", BreakTimer.covering());
    }

    @Test
    public void twentyDifferentReelsStartABreakBeforeTheUseTime() {
        reelsCounted();
        watchReels(0, 19);
        assertEquals(19, BreakTimer.reelsCounted());
        assertFalse("a break came before the 20th reel", BreakTimer.covering());
        watchReels(19, 1);
        assertTrue("20 reels didn't start a break", BreakTimer.covering());
        assertTrue(shows("5:00"));
        assertEquals("the reels didn't start over with the break", 0, BreakTimer.reelsCounted());
    }

    @Test
    public void thePickedCountStartsTheBreakSoTheNextReelPlaysUnderTheCover() {
        for (BreakTimer.Reels picked : BreakTimer.Reels.values()) {
            restartFacebook();
            Settings.BREAK_REELS.save(picked);
            reelsCounted();
            watchReels(0, picked.count - 1);
            assertFalse("a break came before reel " + picked.count, BreakTimer.covering());
            watchReels(picked.count - 1, 1);
            assertTrue(picked.count + " reels didn't start a break", BreakTimer.covering());
            reel("reel" + picked.count, true);
            pass(BreakTimer.REEL_WATCHED_AFTER_MS);
            assertTrue("reel " + (picked.count + 1) + " played uncovered", BreakTimer.covering());
            pass(Duration.ofMinutes(5).toMillis());
            assertFalse("the break outlasted its length", BreakTimer.covering());
        }
    }

    @Test
    public void byDefaultTwentyReelsStartABreakAndEveryReelsBreakLastsTheBreakLength() {
        assertEquals(BreakTimer.Reels.TWENTY, Settings.BREAK_REELS.get());
        assertFalse("the growing wait starts on", Settings.BREAK_REELS_LONGER.get());
        reelsCounted();
        for (int round = 0; round < 3; round++) {
            watchReels(round * 20, 19);
            assertFalse(BreakTimer.covering());
            watchReels(round * 20 + 19, 1);
            assertTrue(BreakTimer.covering());
            assertTrue("reels break " + (round + 1) + " grew with the switch off", shows("5:00"));
            pass(Duration.ofMinutes(5).toMillis());
            assertFalse(BreakTimer.covering());
        }
    }

    @Test
    public void theGrowingWaitMakesTheSecondReelsBreakLongerUntilAColdStart() {
        Settings.BREAK_REELS_LONGER.save(true);
        Settings.BREAK_REELS.save(BreakTimer.Reels.TEN);
        Page reels = reelsCounted();
        watchReels(0, 10);
        assertTrue(BreakTimer.covering());
        assertTrue("the first reels break wasn't the break length", shows("5:00"));
        pass(Duration.ofMinutes(5).toMillis());
        assertFalse(BreakTimer.covering());

        watchReels(10, 10);
        assertTrue(BreakTimer.covering());
        assertTrue("the second reels break wasn't longer", shows("10:00"));
        pass(Duration.ofMinutes(10).minusSeconds(1).toMillis());
        assertTrue("the second reels break ended at the first one's length", BreakTimer.covering());
        pass(1_000);
        assertFalse(BreakTimer.covering());

        BreakTimer.paused(reels);
        restartFacebook();
        BreakTimer.resumed(screen(Page.class));
        watchReels(20, 10);
        assertTrue(BreakTimer.covering());
        assertTrue("a cold start didn't start the wait over", shows("5:00"));
    }

    @Test
    public void theGrowingWaitStopsAtAnHourAndASnoozedBreakKeepsItsLength() {
        Settings.BREAK_REELS_LONGER.save(true);
        Settings.BREAK_REELS.save(BreakTimer.Reels.TEN);
        Settings.BREAK_LENGTH.save(BreakTimer.Length.THIRTY_MINUTES);
        Settings.BREAK_SNOOZE.save(true);
        reelsCounted();
        watchReels(0, 10);
        assertTrue(shows("30:00"));
        pass(Duration.ofMinutes(30).toMillis());
        assertFalse(BreakTimer.covering());

        watchReels(10, 10);
        assertTrue(shows("60:00"));
        button("5 more minutes").performClick();
        pass(Duration.ofMinutes(5).toMillis());
        assertTrue("the snoozed break didn't come back", BreakTimer.covering());
        assertTrue("the snoozed break came back at the plain break length", shows("60:00"));
        pass(Duration.ofMinutes(60).toMillis());
        assertFalse(BreakTimer.covering());

        watchReels(20, 10);
        assertTrue("the wait grew past an hour", shows("60:00"));
    }

    @Test
    public void reelsArentCountedWithTheirSwitchOff() {
        assertFalse("the reel switch starts on", Settings.BREAK_AFTER_REELS.get());
        BreakTimer.resumed(screen(Page.class));
        watchReels(0, 25);
        assertEquals(0, BreakTimer.reelsCounted());
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void aReelCountsOnceAndOnlyWhenItPlayedOn() {
        reelsCounted();
        reel("looped", true);
        pass(BreakTimer.REEL_WATCHED_AFTER_MS - 1);
        assertEquals("a reel counted before its check", 0, BreakTimer.reelsCounted());
        pass(1);
        assertEquals(1, BreakTimer.reelsCounted());
        for (int i = 0; i < 25; i++) {
            reel("looped", true);
            pass(BreakTimer.REEL_WATCHED_AFTER_MS);
        }
        assertEquals("a reel playing again counted again", 1, BreakTimer.reelsCounted());
        for (int i = 0; i < 25; i++) {
            reel("scrolled past " + i, false);
            pass(BreakTimer.REEL_WATCHED_AFTER_MS);
        }
        assertEquals("a reel scrolled past counted", 1, BreakTimer.reelsCounted());
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void theReelsStartOverAfterABreak() {
        reelsCounted();
        watchReels(0, 20);
        assertTrue(BreakTimer.covering());
        watchReels(100, 3);
        assertEquals("reels counted on a break", 0, BreakTimer.reelsCounted());
        pass(Duration.ofMinutes(5).toMillis());
        assertFalse(BreakTimer.covering());
        watchReels(0, 19);
        assertFalse("reels from before the break still counted", BreakTimer.covering());
        watchReels(19, 1);
        assertTrue(BreakTimer.covering());
    }

    @Test
    public void timeAwayTheSwitchesAndAPauseStartTheReelsOver() {
        Page reels = reelsCounted();
        watchReels(0, 10);
        BreakTimer.paused(reels);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5));
        BreakTimer.resumed(reels);
        assertEquals("five minutes away didn't start the reels over", 0, BreakTimer.reelsCounted());

        watchReels(0, 10);
        Settings.BREAK_AFTER_REELS.save(false);
        pass(1_000);
        assertEquals("the reel switch off left the count", 0, BreakTimer.reelsCounted());
        Settings.BREAK_AFTER_REELS.save(true);

        watchReels(0, 10);
        Settings.TAKE_BREAKS.save(false);
        pass(1_000);
        assertEquals("Take breaks off left the reels' count", 0, BreakTimer.reelsCounted());
        Settings.TAKE_BREAKS.save(true);

        watchReels(0, 10);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        pass(1_000);
        assertEquals("a pause left the reels' count", 0, BreakTimer.reelsCounted());
        PauseForTests.resume();

        watchReels(0, 19);
        assertFalse("an old count came back", BreakTimer.covering());
    }

    @Test
    public void theReelsHoldAcrossARestartOfFacebookButNotOfThePhone() {
        bootCount(7);
        Page reels = reelsCounted();
        watchReels(0, 15);
        BreakTimer.paused(reels);
        restartFacebook();
        Page next = screen(Page.class);
        BreakTimer.resumed(next);
        watchReels(15, 4);
        assertEquals("a restart of Facebook lost the reels", 19, BreakTimer.reelsCounted());

        BreakTimer.paused(next);
        bootCount(8);
        restartFacebook();
        BreakTimer.resumed(screen(Page.class));
        watchReels(19, 1);
        assertEquals("reels from before a phone restart still counted", 1, BreakTimer.reelsCounted());
        assertFalse(BreakTimer.covering());
    }

    @Test
    public void aCheckFromBeforeTheReelsStartedOverCountsNothing() {
        reelsCounted();
        watchReels(0, 5);
        reel("late", true);
        pass(1_000);
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        shadowOf(Looper.getMainLooper()).idle();
        Settings.TAKE_BREAKS.save(true);
        BreakTimer.switched();
        pass(BreakTimer.REEL_WATCHED_AFTER_MS);
        assertEquals("a reel from the old count was counted", 0, BreakTimer.reelsCounted());
    }

    @Test
    public void reelsFromThePlayersOwnThreadAreCountedOnTheMainThread() throws Exception {
        Page reels = reelsCounted();
        for (int i = 0; i < Settings.BREAK_REELS.get().count; i++) {
            String id = "reel" + i;
            Thread player = new Thread(() -> reel(id, true));
            player.start();
            player.join();
            if (i == 0) {
                assertFalse("the player's thread took the reel itself", BreakTimer.browsing(reels));
                shadowOf(Looper.getMainLooper()).idle();
                assertTrue("the main thread never took it", BreakTimer.browsing(reels));
            }
            pass(BreakTimer.REEL_WATCHED_AFTER_MS);
        }
        assertTrue(BreakTimer.covering());
    }

    @Test
    public void goToTheMenuOpensFacebooksMenuLink() {
        Feed feed = onABreak();
        button("Go to the Menu").performClick();
        Intent menu = shadowOf(feed).getNextStartedActivity();
        assertNotNull(menu);
        assertEquals(Intent.ACTION_VIEW, menu.getAction());
        assertEquals("fb://bookmarks", String.valueOf(menu.getData()));
        assertEquals("com.facebook.katana.IntentUriHandler", menu.getComponent().getClassName());
        assertFalse("asked the main screen for a tab its bar may not have", menu.hasExtra(FacebookTabs.TARGET_TAB_ID));
        assertTrue("a page under the main screen was left open", feed.isFinishing());
    }

    @Test
    public void closeAndBackLeaveTheFeed() {
        Feed feed = onABreak();
        button("Close Facebook").performClick();
        assertEquals(1, feed.sentBack);

        ShadowDialog.getLatestDialog().onBackPressed();
        assertTrue("Back left a page that isn't the main screen open", feed.isFinishing());
    }

    @Test
    public void theButtonsAreBigEnoughToTap() {
        Feed feed = onABreak();
        float density = feed.getResources().getDisplayMetrics().density;
        for (String label : Arrays.asList("Go to the Menu", "Close Facebook", "Break settings")) {
            assertTrue(label + " is under 48dp", button(label).getMinHeight() >= Math.round(48 * density));
        }
    }

    @Test
    public void fiveMoreMinutesIsntOfferedWithItsSwitchOff() {
        assertFalse("the snooze switch starts on", Settings.BREAK_SNOOZE.get());
        onABreak();
        assertEquals(View.GONE, button("5 more minutes").getVisibility());
        assertFalse(BreakTimer.snoozeOffered());
    }

    @Test
    public void fiveMoreMinutesHoldsTheBreakOffOnceThenItComesBackWhole() {
        Settings.BREAK_SNOOZE.save(true);
        Feed feed = onABreak();
        Button snooze = button("5 more minutes");
        assertEquals(View.VISIBLE, snooze.getVisibility());
        float density = feed.getResources().getDisplayMetrics().density;
        assertTrue("5 more minutes is under 48dp", snooze.getMinHeight() >= Math.round(48 * density));
        snooze.performClick();
        assertFalse("the cover stayed up", BreakTimer.covering());
        assertEquals(0, coversShowing());
        assertEquals("Your break is back in 5 minutes.", ShadowToast.getTextOfLatestToast());

        pass(Duration.ofMinutes(5).minusSeconds(1).toMillis());
        assertFalse("the break came back early", BreakTimer.covering());
        pass(1_000);
        assertTrue("the break didn't come back", BreakTimer.covering());
        assertTrue("the break came back short", shows("5:00"));
        assertEquals("a break was snoozed twice", View.GONE, button("5 more minutes").getVisibility());

        pass(Duration.ofMinutes(5).toMillis());
        assertFalse(BreakTimer.covering());
        assertEquals("Your break is over.", ShadowToast.getTextOfLatestToast());

        // The next break can be snoozed again.
        pass(Duration.ofMinutes(10).toMillis());
        assertTrue(BreakTimer.covering());
        assertEquals(View.VISIBLE, button("5 more minutes").getVisibility());
    }

    @Test
    public void aSnoozeHoldsAcrossARestartOfFacebook() {
        bootCount(7);
        Settings.BREAK_SNOOZE.save(true);
        onABreak();
        button("5 more minutes").performClick();
        pass(60_000);
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        pass(1_000);
        assertFalse("a restart brought the break back early", BreakTimer.covering());
        pass(Duration.ofMinutes(4).toMillis());
        assertTrue("a restart lost the snoozed break", BreakTimer.covering());
        assertEquals("a restart offered a second snooze", View.GONE, button("5 more minutes").getVisibility());
    }

    @Test
    public void takeBreaksOffEndsASnooze() {
        Settings.BREAK_SNOOZE.save(true);
        onABreak();
        button("5 more minutes").performClick();
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        shadowOf(Looper.getMainLooper()).idle();
        Settings.TAKE_BREAKS.save(true);
        BreakTimer.switched();
        pass(Duration.ofMinutes(9).toMillis());
        assertFalse("the snoozed break came back after the switch was off", BreakTimer.covering());
        pass(Duration.ofMinutes(1).toMillis());
        assertTrue(BreakTimer.covering());
        assertEquals(View.VISIBLE, button("5 more minutes").getVisibility());
    }

    /**
     * Lock breaks: the cover keeps only its ways to leave, Take breaks switched off another way (a
     * reset, Favorite switches) doesn't end the break, a restart of Facebook keeps the lock, Pause
     * and an import are refused with the time it ends, and at that time it all ends.
     */
    @Test
    public void thePickedNumberOfPostsStartsABreakEachCountedOnce() {
        bootCount(7);
        assertEquals("the post count starts at 30", BreakTimer.Posts.THIRTY, Settings.BREAK_POSTS.get());
        Settings.BREAK_AFTER_POSTS.save(true);
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        for (int i = 0; i < 28; i++) BreakTimer.postSeen("post" + i);
        BreakTimer.postSeen("post3");
        assertEquals("a post scrolled past twice counted twice", 28, BreakTimer.postsCounted());

        // A profile or a group in front: its posts don't count.
        BreakTimer.paused(feed);
        Page page = screen(Page.class);
        BreakTimer.resumed(page);
        BreakTimer.postSeen("profile post");
        BreakTimer.paused(page);
        assertEquals("a post off Home and Feeds counted", 28, BreakTimer.postsCounted());

        // A restart of Facebook keeps the count, and a post from another thread counts on the main one.
        restartFacebook();
        Feed again = screen(Feed.class);
        BreakTimer.resumed(again);
        Thread other = new Thread(() -> BreakTimer.postSeen("post28"));
        other.start();
        try {
            other.join();
        } catch (InterruptedException interrupted) {
            throw new AssertionError(interrupted);
        }
        pass(1);
        assertEquals(29, BreakTimer.postsCounted());
        assertFalse("a break came before the 30th post", BreakTimer.covering());

        BreakTimer.postSeen("post29");
        assertTrue("the 30th post started no break", BreakTimer.covering());
        assertEquals("the posts didn't start over at the break", 0, BreakTimer.postsCounted());
        BreakTimer.postSeen("post30");
        assertEquals("a post counted during the break", 0, BreakTimer.postsCounted());
        pass(Duration.ofMinutes(5).toMillis());
        assertFalse("the posts break outlasted its length", BreakTimer.covering());

        // With the switch off, posts aren't counted at all.
        Settings.BREAK_AFTER_POSTS.save(false);
        BreakTimer.postSeen("post31");
        assertEquals(0, BreakTimer.postsCounted());
    }

    @Test
    public void aLockedBreakCantBeCutShortAndEndsOnTime() {
        bootCount(7);
        // Half a minute past the hour, so the end's minute doesn't hang on a millisecond.
        wall[0] += 30_000;
        Settings.BREAK_SNOOZE.save(true);
        Settings.BREAK_LOCK.save(true);
        Feed feed = onABreak();
        assertEquals("a locked break offered a snooze", View.GONE, button("5 more minutes").getVisibility());
        assertEquals("a locked break offered its settings", View.GONE, button("Break settings").getVisibility());
        assertEquals(View.VISIBLE, button("Close Facebook").getVisibility());
        assertEquals(View.VISIBLE, button("Go to the Menu").getVisibility());
        // The break started this moment and lasts the default 5 minutes, by a wall clock that stands still.
        String ends = BreakTimer.timeLabel(java.time.Instant.ofEpochMilli(wall[0] + 300_000).atZone(ZoneId.systemDefault()));
        assertEquals(ends, BreakTimer.lockedUntil(feed));
        List<String> said = new ArrayList<>();
        assertTrue("Pause went ahead during a locked break",
                BreakTimer.refusesWhileLocked(feed, until -> { said.add(until); return "waits until " + until; }));
        assertEquals(Arrays.asList(ends), said);

        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        pass(60_000);
        assertTrue("Take breaks off ended the locked break", BreakTimer.covering());

        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        pass(1_000);
        assertTrue("a restart of Facebook ended the locked break", BreakTimer.covering());
        assertEquals(View.GONE, button("Break settings").getVisibility());

        pass(Duration.ofMinutes(4).toMillis());
        assertFalse("the locked break ran past its length", BreakTimer.covering());
        assertEquals(null, BreakTimer.lockedUntil(feed));
        assertFalse("Pause was refused after the break", BreakTimer.refusesWhileLocked(feed, until -> "never"));
    }

    /** A reel opened during a locked break is covered with Take breaks off too: a reset used to let reels opened after it through. */
    @Test
    public void aLockedBreakCoversAReelOpenedAfterTakeBreaksWentOff() {
        bootCount(9);
        Settings.BREAK_LOCK.save(true);
        Feed feed = onABreak();
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        BreakTimer.paused(feed);
        Page reels = screen(Page.class);
        BreakTimer.resumed(reels);
        BreakTimer.destroyed(feed);
        assertFalse("a page with no reel is covered", BreakTimer.covering());
        BreakTimer.reelStarted();
        assertTrue("the reel plays through the locked break", BreakTimer.covering());
        pass(Duration.ofMinutes(5).toMillis());
        assertFalse(BreakTimer.covering());
        BreakTimer.reelStarted();
        assertFalse("a reel after the break was covered", BreakTimer.covering());
    }

    /**
     * Night hours and Daily total stay usable while a break is locked, and either puts its own cover
     * up. The locked break runs on under it: no "5 more minutes" there, and once the night's cover is
     * switched off or over, the break's own is back until its time is up. It used to end with it.
     */
    @Test
    public void aLockedBreakRunsOnUnderTheNightsCover() {
        bootCount(8);
        Settings.BREAK_SNOOZE.save(true);
        Settings.BREAK_LOCK.save(true);
        Settings.BREAK_NIGHT_FROM.save(QuietHour.H15);
        Settings.BREAK_NIGHT_UNTIL.save(QuietHour.H17);
        clockAt("2026-12-25T15:00:30");
        Feed feed = onABreak();
        String ends = BreakTimer.lockedUntil(feed);
        assertNotNull(ends);

        Settings.BREAK_NIGHT.save(true);
        pass(1_000);
        assertTrue("the night didn't cover", BreakTimer.limitCovering());
        assertEquals("the night's cover offered a way out of the locked break", View.GONE,
                button("5 more minutes").getVisibility());
        assertEquals("its own rows are usable", View.VISIBLE, button("Break settings").getVisibility());
        assertEquals("the lock ended with the night's cover up", ends, BreakTimer.lockedUntil(feed));

        restartFacebook();
        feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(1_000);
        assertEquals("a restart under the night's cover ended the lock", ends, BreakTimer.lockedUntil(feed));

        ShadowToast.reset();
        Settings.BREAK_NIGHT.save(false);
        pass(1_000);
        assertFalse(BreakTimer.limitCovering());
        assertTrue("switching the night on and off ended the locked break", BreakTimer.covering());
        assertEquals(View.GONE, button("Break settings").getVisibility());
        assertEquals("the break was called over", null, ShadowToast.getTextOfLatestToast());

        pass(Duration.ofMinutes(5).toMillis());
        assertFalse("the locked break ran past its length", BreakTimer.covering());
        assertEquals("Your break is over.", ShadowToast.getTextOfLatestToast());

        // One that isn't locked still goes with the longer cover.
        Settings.BREAK_LOCK.save(false);
        pass(599_000);
        pass(1_000);
        assertTrue(BreakTimer.covering());
        Settings.BREAK_NIGHT.save(true);
        pass(1_000);
        assertTrue(BreakTimer.limitCovering());
        Settings.BREAK_NIGHT.save(false);
        pass(1_000);
        assertFalse("a break that isn't locked came back", BreakTimer.covering());
    }

    /** A night that ends before the locked break does leaves the break's cover up, with the break's own time on it. */
    @Test
    public void aLockedBreakThatEndsAfterTheNightKeepsItsOwnCover() {
        bootCount(9);
        Settings.BREAK_LOCK.save(true);
        Settings.BREAK_NIGHT_FROM.save(QuietHour.H15);
        Settings.BREAK_NIGHT_UNTIL.save(QuietHour.H16);
        clockAt("2026-12-25T15:47:00");
        Feed feed = onABreak();
        Settings.BREAK_NIGHT.save(true);
        pass(1_000);
        assertFalse("the night's cover said Facebook opens at 4:00", BreakTimer.limitCovering());
        assertTrue(shown(), shows("4:59"));
        pass(Duration.ofMinutes(4).toMillis());
        assertTrue("the break ended with the night", BreakTimer.covering());
        assertNotNull(BreakTimer.lockedUntil(feed));
        pass(Duration.ofMinutes(1).toMillis());
        assertFalse(BreakTimer.covering());
    }

    /** A locked break that ends while the night's cover is up is over with no cover of its own after. */
    @Test
    public void aLockedBreakCanEndUnderTheNightsCover() {
        bootCount(10);
        Settings.BREAK_SNOOZE.save(true);
        Settings.BREAK_LOCK.save(true);
        Settings.BREAK_NIGHT_FROM.save(QuietHour.H15);
        Settings.BREAK_NIGHT_UNTIL.save(QuietHour.H17);
        clockAt("2026-12-25T15:00:30");
        Feed feed = onABreak();
        Settings.BREAK_NIGHT.save(true);
        pass(Duration.ofMinutes(5).plusSeconds(1).toMillis());
        assertTrue(BreakTimer.limitCovering());
        assertEquals(null, BreakTimer.lockedUntil(feed));
        assertEquals("the night can be snoozed once the lock is over", View.VISIBLE,
                button("5 more minutes").getVisibility());
        Settings.BREAK_NIGHT.save(false);
        pass(1_000);
        assertFalse(BreakTimer.covering());
    }

    /** A drag on [feed]'s window from x [from] to [to], and where the move reached the screen. */
    private static float drag(Feed feed, float from, float to) {
        Window.Callback touches = feed.getWindow().getCallback();
        long at = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, from, 500f, 0);
        MotionEvent move = MotionEvent.obtain(at, at + 16, MotionEvent.ACTION_MOVE, to, 500f, 0);
        try {
            touches.dispatchTouchEvent(down);
            touches.dispatchTouchEvent(move);
        } finally {
            down.recycle();
            move.recycle();
        }
        return feed.touchedX;
    }

    @Test
    public void fadeBeforeABreakGraysAndSlowsTheLastMinutesAndGoesWithTheCover() {
        assertFalse("Fade before a break starts on", Settings.BREAK_FADE.get());
        Settings.BREAK_FADE.save(true);
        Feed feed = screen(Feed.class);
        View content = feed.findViewById(android.R.id.content);
        int ownLayer = content.getLayerType();
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(4).plusSeconds(30).toMillis());
        assertEquals("faded with more than 5 minutes left", 0, BreakFade.shown(feed));

        pass(Duration.ofMinutes(1).toMillis());
        assertEquals("4:30 left", 1, BreakFade.shown(feed));
        assertEquals("no gray over the screen", View.LAYER_TYPE_HARDWARE, content.getLayerType());
        pass(Duration.ofMinutes(4).toMillis());
        assertEquals("0:30 left", BreakFade.STEPS, BreakFade.shown(feed));
        assertEquals("a drag at the last step moves the page two fifths as far", 140f, drag(feed, 100f, 200f), 0.01f);
        assertFalse("the fade brought the break early", BreakTimer.covering());

        pass(30_000);
        assertTrue("the break didn't come on time", BreakTimer.covering());
        assertEquals("the fade outlasted the cover", 0, BreakFade.shown(feed));
        assertEquals(ownLayer, content.getLayerType());
        assertEquals("a drag stayed slow under the cover", 200f, drag(feed, 100f, 200f), 0.01f);
    }

    @Test
    public void fadeBeforeABreakGoesTheMomentItsSwitchDoes() {
        Settings.BREAK_FADE.save(true);
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(8).plusSeconds(30).toMillis());
        assertEquals("1:30 left", 4, BreakFade.shown(feed));

        Settings.BREAK_FADE.save(false);
        BreakTimer.switched();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the gray stayed with the switch off", 0, BreakFade.shown(feed));
        assertEquals("a drag stayed slow with the switch off", 200f, drag(feed, 100f, 200f), 0.01f);
        pass(Duration.ofMinutes(1).plusSeconds(30).toMillis());
        assertTrue("the break didn't come on time", BreakTimer.covering());
    }

    @Test
    public void theClockRoundsUpToTheSecond() {
        assertEquals("5:00", BreakTimer.clockText(300_000));
        assertEquals("4:01", BreakTimer.clockText(240_001));
        assertEquals("an hour's break starts at 60:00", "60:00", BreakTimer.clockText(3_600_000));
        assertEquals("1:00:01", BreakTimer.clockText(3_600_001));
        assertEquals("13:29:59", BreakTimer.clockText(48_599_000));
        assertEquals("0:00", BreakTimer.clockText(0));
        assertEquals("0:00", BreakTimer.clockText(-5));
    }

    @Test
    public void choicesReadBackFromAFileOnly() {
        for (BreakTimer.Use use : BreakTimer.Use.values()) assertEquals(use, BreakTimer.Use.fromFile(use.fileValue));
        for (BreakTimer.Length length : BreakTimer.Length.values()) {
            assertEquals(length, BreakTimer.Length.fromFile(length.fileValue));
        }
        for (BreakTimer.Reels reels : BreakTimer.Reels.values()) assertEquals(reels, BreakTimer.Reels.fromFile(reels.fileValue));
        for (BreakTimer.Daily daily : BreakTimer.Daily.values()) assertEquals(daily, BreakTimer.Daily.fromFile(daily.fileValue));
        assertEquals(null, BreakTimer.Daily.fromFile("ONE_HOUR"));
        assertEquals(null, BreakTimer.Daily.fromFile(60));
        assertEquals(null, BreakTimer.Use.fromFile("TEN_MINUTES"));
        assertEquals(null, BreakTimer.Length.fromFile(5));
        assertEquals(null, BreakTimer.Reels.fromFile("TWENTY"));
        assertEquals(null, BreakTimer.Reels.fromFile(20));
    }

    // ------------------------------------------------------------------ a day's total and night hours

    @Test
    public void theDailyTotalAndNightHoursStartOff() {
        assertFalse(Settings.BREAK_DAILY.get());
        assertFalse(Settings.BREAK_NIGHT.get());
        assertEquals(BreakTimer.Daily.ONE_HOUR, Settings.BREAK_DAILY_LIMIT.get());
        assertEquals(QuietHour.H23, Settings.BREAK_NIGHT_FROM.get());
        assertEquals(QuietHour.H6, Settings.BREAK_NIGHT_UNTIL.get());
    }

    /**
     * Once the day's time is used, the same plain cover stays over the feed until local midnight,
     * counting down to it, and the next day counts from nothing.
     */
    @Test
    public void aUsedUpDayIsCoveredUntilMidnightAndTheNextDayStartsOver() {
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T20:00:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(1_799_000);
        assertFalse("the day's cover came early", BreakTimer.covering());
        pass(1_000);
        assertTrue("the day's time ran out without a cover", BreakTimer.limitCovering());
        assertTrue(shows("Time for a break"));
        String line = lineStarting("Today's time is used up. Home, Feeds, Video and Reels open again at ");
        assertTrue(line, line.contains("12:00"));
        assertTrue("the clock counts down to midnight", shows("3:30:00"));
        for (String label : Arrays.asList("Go to the Menu", "Close Facebook", "Break settings")) {
            assertEquals(label, View.VISIBLE, button(label).getVisibility());
        }
        assertEquals("a snooze with its switch off", View.GONE, button("5 more minutes").getVisibility());

        // Away until a second before midnight, and back.
        BreakTimer.paused(feed);
        pass(Duration.ofHours(3).plusMinutes(29).plusSeconds(59).toMillis());
        BreakTimer.resumed(feed);
        assertTrue("the cover ended before midnight", BreakTimer.limitCovering());
        pass(1_000);
        assertFalse("the cover outlasted midnight", BreakTimer.covering());
        assertEquals("Your break is over.", ShadowToast.getTextOfLatestToast());
        pass(1_799_000);
        assertFalse("the new day started with the old day's time", BreakTimer.covering());
        pass(1_000);
        assertTrue(BreakTimer.limitCovering());
        assertTrue(shows("23:30:00"));
    }

    /**
     * Show today's time puts the day's count on a feed with Daily total off. TalkBack
     * reads it and touches go past it, a page takes it down and doesn't count, Daily total coming on
     * goes by the same count and its cover takes the line down, and midnight starts it over.
     */
    @Test
    public void showTodaysTimeShowsTheDaysCountOnAFeedAndStartsOverAtMidnight() {
        Settings.BREAK_AFTER.save(BreakTimer.Use.SIXTY_MINUTES);
        Settings.BREAK_TODAY_READOUT.save(true);
        clockAt("2026-12-25T23:00:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(59_000);
        assertEquals("0 min today", TodayReadout.shown(feed));
        pass(Duration.ofMinutes(12).toMillis());
        assertEquals("12 min today", TodayReadout.shown(feed));
        assertEquals("Time on Facebook today, 12 min", String.valueOf(TodayReadout.spoken(feed)));
        TextView line = null;
        for (TextView text : texts(feed.getWindow().getDecorView(), new ArrayList<>())) {
            if ("12 min today".contentEquals(text.getText())) line = text;
        }
        assertNotNull("the line isn't in the feed's window", line);
        assertFalse("the line takes touches", line.isClickable() || line.isLongClickable());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, line.getImportantForAccessibility());

        // A page isn't browsing: no line on it or behind it, and its time doesn't count.
        BreakTimer.paused(feed);
        Page page = screen(Page.class);
        BreakTimer.resumed(page);
        pass(Duration.ofMinutes(5).toMillis());
        assertNull(TodayReadout.shown(page));
        assertNull("the feed's line stayed up behind the page", TodayReadout.shown(feed));
        BreakTimer.paused(page);
        BreakTimer.resumed(feed);
        // The count runs once a second, so up to a second goes uncounted at the switch.
        pass(2_000);
        assertEquals("13 min today", TodayReadout.shown(feed));

        // Daily total coming on goes by the same count, and its cover takes the line down.
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        pass(Duration.ofMinutes(16).plusSeconds(50).toMillis());
        assertEquals("29 min today", TodayReadout.shown(feed));
        assertFalse(BreakTimer.covering());
        pass(15_000);
        assertTrue("the day's cover went by another count", BreakTimer.limitCovering());
        assertNull("the line showed over the day's cover", TodayReadout.shown(feed));

        // Midnight ends the cover and starts the count over.
        pass(Duration.ofMinutes(25).plusSeconds(30).toMillis());
        assertFalse(BreakTimer.covering());
        assertEquals("0 min today", TodayReadout.shown(feed));

        Settings.BREAK_TODAY_READOUT.save(false);
        BreakTimer.switched();
        pass(1_000);
        assertNull("the line outlasted its switch", TodayReadout.shown(feed));

        Settings.BREAK_TODAY_READOUT.save(true);
        BreakTimer.switched();
        pass(1_000);
        assertNotNull(TodayReadout.shown(feed));
        BreakTimer.paused(feed);
        BreakTimer.destroyed(feed);
        assertNull("a closed screen was still held by its line", TodayReadout.shown(feed));
    }

    /**
     * On a feed the line sits just above the tabs, scrolled away or not, clear of the logo and the
     * composer at the top, or at the bottom with the tabs at the top. On Reels it's under the status
     * bar.
     */
    @Test
    public void todaysTimeSitsAboveTheTabsOnAFeedAndAtTheTopOfReels() {
        Settings.BREAK_AFTER.save(BreakTimer.Use.SIXTY_MINUTES);
        Settings.BREAK_TODAY_READOUT.save(true);
        Feed feed = screen(Feed.class);
        FrameLayout page = new FrameLayout(feed);
        TabBarContainerLayout tabs = new TabBarContainerLayout(feed);
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 60, Gravity.BOTTOM);
        page.addView(tabs, low);
        feed.setContentView(page);
        pass(100);
        BreakTimer.resumed(feed);
        pass(2_000);
        View decor = feed.getWindow().getDecorView();
        TextView line = lineOn(feed);
        int[] tabsAt = new int[2];
        tabs.getLocationInWindow(tabsAt);
        assertTrue("the tabs aren't at the bottom", tabsAt[1] > decor.getHeight() / 2);
        assertTrue("the line is over the tabs", line.getBottom() <= tabsAt[1]);
        assertTrue("the line is far from the tabs", line.getBottom() > tabsAt[1] - 60);
        int resting = line.getBottom();

        // Scrolled away, the tabs leave the line where it was, so they don't come back under it.
        tabs.setTranslationY(60);
        pass(2_000);
        assertEquals(resting, line.getBottom());
        tabs.setTranslationY(0);

        tabs.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 60, Gravity.TOP));
        pass(2_000);
        assertTrue("the line stayed over tabs that moved to the top", line.getBottom() > resting);
        assertTrue("the line ran off the screen", line.getBottom() <= decor.getHeight());

        BreakTimer.postsScreen = activity -> false;
        pass(2_000);
        assertTrue("the line isn't at the top of Reels", line.getTop() < decor.getHeight() / 4);
        assertTrue("the line isn't in the middle", Math.abs(line.getLeft() + line.getRight() - decor.getWidth()) <= 2);
    }

    private TextView lineOn(Activity screen) {
        String shown = TodayReadout.shown(screen);
        for (TextView text : texts(screen.getWindow().getDecorView(), new ArrayList<>())) {
            if (shown != null && shown.contentEquals(text.getText())) return text;
        }
        throw new AssertionError("no line on the screen");
    }

    @Test
    public void theDaysCountHoldsAcrossRestartsOfFacebookAndOfThePhone() {
        bootCount(3);
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T10:00:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(20).toMillis());
        BreakTimer.paused(feed);

        restartFacebook();
        feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(599_000);
        assertFalse(BreakTimer.covering());
        pass(1_000);
        assertTrue("a cold start of Facebook lost the day's count", BreakTimer.limitCovering());
        BreakTimer.paused(feed);

        bootCount(4);
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        pass(1_000);
        assertTrue("a phone restart lost the day's count", BreakTimer.limitCovering());
    }

    /**
     * The day is the phone's local day: a time zone moved east past midnight starts it over, and
     * moved back, to a day before the count's, keeps what was counted rather than starting over.
     */
    @Test
    public void aTimeZoneMovedPastMidnightStartsTheDayOverAndMovedBackKeepsTheCount() {
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T23:00:00");
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(20).toMillis());
        // In Tokyo it's already the afternoon of the 26th.
        zone[0] = ZoneId.of("Asia/Tokyo");
        pass(Duration.ofMinutes(10).toMillis());
        assertFalse("the new day kept the old day's time", BreakTimer.covering());
        // Back in New York it's the 25th again: the 10 minutes since stay, the 20 before don't come back.
        zone[0] = ZoneId.of("America/New_York");
        pass(1_199_000);
        assertFalse("moving the zone back brought the old count back", BreakTimer.covering());
        pass(1_000);
        assertTrue("moving the zone back started the day over", BreakTimer.limitCovering());
        assertTrue("covered until New York's midnight", shows("10:00"));
    }

    /**
     * The clock is set in the phone's settings, so Facebook is left and come back to. Coming back
     * ticks at once, at a known time: a tick of the running count lands anywhere in its second.
     */
    @Test
    public void theClockSetBackKeepsTheDaysCount() {
        bootCount(6);
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T10:00:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(Duration.ofMinutes(30).toMillis());
        assertTrue(BreakTimer.limitCovering());
        // A day back: the cover stays, to the midnight of the day the clock now shows.
        BreakTimer.paused(feed);
        clockAt("2026-12-24T10:30:00");
        BreakTimer.resumed(feed);
        assertTrue("setting the clock back took the cover off", BreakTimer.limitCovering());
        assertTrue("the cover shows " + shown(), shows("13:30:00"));
        restartFacebook();
        BreakTimer.resumed(screen(Feed.class));
        pass(1_000);
        assertTrue("setting the clock back and restarting took the cover off", BreakTimer.limitCovering());
    }

    @Test
    public void takeBreaksOffLiftsTheDaysCoverButKeepsItsCount() {
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T10:00:00");
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(30).toMillis());
        assertTrue(BreakTimer.limitCovering());
        Settings.TAKE_BREAKS.save(false);
        BreakTimer.switched();
        pass(1_000);
        assertFalse("the switch off left the cover up", BreakTimer.covering());
        Settings.TAKE_BREAKS.save(true);
        BreakTimer.switched();
        pass(1_000);
        assertTrue("turning Take breaks off and on gave the day's time back", BreakTimer.limitCovering());
    }

    @Test
    public void nightHoursCoverFromTheirStartUntilTheirEnd() {
        Settings.BREAK_AFTER.save(BreakTimer.Use.SIXTY_MINUTES);
        Settings.BREAK_NIGHT_FROM.save(QuietHour.H22);
        Settings.BREAK_NIGHT_UNTIL.save(QuietHour.H6);
        clockAt("2026-12-25T22:30:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        pass(1_000);
        assertFalse("night hours covered with their switch off", BreakTimer.covering());

        Settings.BREAK_NIGHT.save(true);
        clockAt("2026-12-25T21:59:30");
        pass(29_000);
        assertFalse("the night came early", BreakTimer.covering());
        pass(1_000);
        assertTrue("the night didn't cover", BreakTimer.limitCovering());
        assertTrue(shows("Time for a break"));
        String line = lineStarting("It's night hours. Home, Feeds, Video and Reels open again at ");
        assertTrue(line, line.contains("6:00"));
        assertTrue("the clock counts down to the night's end", shows("8:00:00"));

        BreakTimer.paused(feed);
        pass(Duration.ofHours(7).plusMinutes(59).plusSeconds(59).toMillis());
        BreakTimer.resumed(feed);
        assertTrue("the night ended early", BreakTimer.limitCovering());
        pass(1_000);
        assertFalse("the night outlasted its end", BreakTimer.covering());
        assertEquals("Your break is over.", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void fiveMoreMinutesHoldsTheNightsCoverOffOnceANight() {
        bootCount(5);
        Settings.BREAK_SNOOZE.save(true);
        Settings.BREAK_NIGHT.save(true);
        clockAt("2026-12-25T23:30:00");
        Feed feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        assertTrue(BreakTimer.limitCovering());
        Button snooze = button("5 more minutes");
        assertEquals(View.VISIBLE, snooze.getVisibility());
        snooze.performClick();
        assertFalse("the cover stayed up", BreakTimer.covering());
        assertEquals("Your break is back in 5 minutes.", ShadowToast.getTextOfLatestToast());
        pass(Duration.ofMinutes(5).minusSeconds(1).toMillis());
        assertFalse("the night came back early", BreakTimer.covering());
        pass(1_000);
        assertTrue("the night didn't come back", BreakTimer.limitCovering());
        assertEquals("the night was snoozed twice", View.GONE, button("5 more minutes").getVisibility());

        BreakTimer.paused(feed);
        restartFacebook();
        feed = screen(Feed.class);
        BreakTimer.resumed(feed);
        assertTrue(BreakTimer.limitCovering());
        assertEquals("a restart offered a second snooze", View.GONE, button("5 more minutes").getVisibility());

        // The next night can be snoozed again.
        BreakTimer.paused(feed);
        pass(Duration.ofHours(23).plusMinutes(30).toMillis());
        BreakTimer.resumed(feed);
        assertTrue(BreakTimer.limitCovering());
        assertEquals(View.VISIBLE, button("5 more minutes").getVisibility());
    }

    @Test
    public void fiveMoreMinutesHoldsTheDaysCoverOffOnce() {
        Settings.BREAK_SNOOZE.save(true);
        dailyTotal(BreakTimer.Daily.THIRTY_MINUTES);
        clockAt("2026-12-25T10:00:00");
        BreakTimer.resumed(screen(Feed.class));
        pass(Duration.ofMinutes(30).toMillis());
        assertTrue(BreakTimer.limitCovering());
        button("5 more minutes").performClick();
        assertFalse(BreakTimer.covering());
        pass(Duration.ofMinutes(5).toMillis());
        assertTrue("the day's cover didn't come back", BreakTimer.limitCovering());
        assertEquals("the day was snoozed twice", View.GONE, button("5 more minutes").getVisibility());
    }
}
