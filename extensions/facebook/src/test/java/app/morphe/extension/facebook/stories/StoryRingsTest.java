/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide story rings (#397): each switch takes the ring off only its own place, and off, paused or
 * before the settings are ready, every picture keeps the ring Facebook gave it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoryRingsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A stand-in for Facebook's ring kinds, which keep their names in the app. */
    private enum Ring { LIVE, STORY_SEEN, STORY_UNSEEN, STORY_UNSEEN_CLOSE_FRIEND }

    /** Facebook's story bucket as the viewer plays it: its owner and its cards, oldest first. */
    private static final class Played {
        final String owner;
        final List<String> cards;

        Played(String owner, String... cards) {
            this.owner = owner;
            this.cards = Arrays.asList(cards);
        }
    }

    /** The bucket stubs as the patch fills them. A bucket's id is its owner's, as it is for most people. */
    private static final StorySeen.Stories PLAYED = new StorySeen.Stories() {
        @Override public String bucketId(Object bucket) { return "bucket-" + ((Played) bucket).owner; }
        @Override public List<?> cards(Object bucket) { return ((Played) bucket).cards; }
        @Override public String storyId(Object card) { return (String) card; }
        @Override public boolean hasUnwatched(Object bucket) { return true; }
        @Override public void publishWatched(Object bucket, String bucketId) { }
        @Override public String ownerId(Object bucket) { return ((Played) bucket).owner; }
        @Override public String ownerPicture(Object bucket) {
            return "https://scontent.xx.fbcdn.net/v/t39.30808-1/443344_" + ownerId(bucket) + "_9888889_n.jpg?size=80";
        }
    };

    private static final class Component implements app.morphe.extension.facebook.profile.BloksNode {
        final android.util.SparseArray<Object> attributes = new android.util.SparseArray<>();

        @Override public android.util.SparseArray<?> hushfacebookAttributes() { return attributes; }
        @Override public int hushfacebookFacts() { return 0; }
        @Override public void hushfacebookSetFacts(int facts) { }
    }

    private static Component result(String asset) {
        Component root = new Component();
        Component image = root;
        for (int i = 0; i < 5; i++) {
            Component child = new Component();
            image.attributes.put(32, Arrays.asList(child));
            image = child;
        }
        image.attributes.put(41, "https://scontent-iad1.fbcdn.net/v/t39.30808-1/443344_" + asset + "_9888889_n.jpg?stp=s200");
        image.attributes.put(73, "profile_picture");
        return root;
    }

    private static final class RingBox extends android.graphics.drawable.ColorDrawable {
        private final android.graphics.Paint edge = new android.graphics.Paint();
        private final android.graphics.Paint fill = new android.graphics.Paint();

        RingBox() {
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            edge.setStrokeWidth(6);
            edge.setColor(0xff5b71a7);
            fill.setColor(0xff223355);
        }
    }

    @Test
    public void bloksSearchOwnsItsBorderOnlyUntilTheResultIsReused() {
        grayWatchedAnonymously();
        watch(new Played("123456789", "old", "last"), "old", "last");
        Context app = RuntimeEnvironment.getApplication();
        android.widget.FrameLayout avatar = new android.widget.FrameLayout(app);
        android.widget.FrameLayout box = avatar;
        for (int i = 0; i < 3; i++) {
            android.widget.FrameLayout child = new android.widget.FrameLayout(app);
            box.addView(child);
            box = child;
        }
        avatar.setContentDescription("Profile photo with story ring, unseen story");
        RingBox ring = new RingBox();
        box.setBackground(ring);
        StorySeen.useForTests(PLAYED);
        assertFalse(app.getSharedPreferences(SeenBuckets.OWNERS_FILE, Context.MODE_PRIVATE)
                .getAll().toString().contains("443344_"));
        StoryRings.bindPicture(avatar, result("987654321"));
        assertEquals(0xff5b71a7, ring.edge.getColor());

        StoryRings.bindPicture(avatar, result("123456789"));
        assertEquals(0xff979a9f, ring.edge.getColor());
        assertEquals(0xff223355, ring.fill.getColor());
        assertEquals("Profile photo with story ring, seen story", avatar.getContentDescription());
        StoryRings.unbindPicture(avatar);
        assertEquals("Profile photo with story ring, unseen story", avatar.getContentDescription());
        assertEquals(0xff5b71a7, ring.edge.getColor());
        StoryRings.bindPicture(avatar, result("987654321"));
        assertEquals(0xff5b71a7, ring.edge.getColor());

        Settings.HIDE_PROFILE_STORY_RINGS.save(true);
        StoryRings.bindPicture(avatar, result("987654321"));
        assertEquals(0, ring.edge.getColor());
        StoryRings.bindPicture(avatar, null);
        assertEquals(0xff5b71a7, ring.edge.getColor());
        Settings.HIDE_PROFILE_STORY_RINGS.save(false);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        StoryRings.bindPicture(avatar, result("123456789"));
        assertEquals(0xff5b71a7, ring.edge.getColor());
        PauseForTests.resume();
        StorySeen.bucketMade(new Played("123456789", "old", "last", "new"));
        shadowOf(Looper.getMainLooper()).idle();
        StoryRings.bindPicture(avatar, result("123456789"));
        assertEquals(0xff5b71a7, ring.edge.getColor());
        StoryRings.unbindPicture(avatar);
    }


    private static final long HOUR_MS = 60L * 60 * 1000;

    @Before
    public void start() {
        HookStatus.clear();
        forgetWatched();
        StoryRings.forgetNoted();
        StorySeen.useForTests(PLAYED);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        BaseSettings.DEBUG.resetToDefault();
        StoryRings.forgetNoted();
        Settings.HIDE_FEED_STORY_RINGS.resetToDefault();
        Settings.HIDE_COMMENT_STORY_RINGS.resetToDefault();
        Settings.HIDE_PROFILE_STORY_RINGS.resetToDefault();
        Settings.VIEW_STORIES_ANONYMOUSLY.resetToDefault();
        Settings.GRAY_WATCHED_STORIES.resetToDefault();
        StoryRings.ringOwner(null);
        StorySeen.useForTests(null);
        forgetWatched();
        HookStatus.clear();
    }

    private static void forgetWatched() {
        for (String file : new String[] {SeenBuckets.FILE, SeenBuckets.CARDS_FILE, SeenBuckets.TRAY_FILE, SeenBuckets.OWNERS_FILE}) {
            RuntimeEnvironment.getApplication().getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    /** The viewer plays each of [cards] of [bucket], one after the other. */
    private static void watch(Played bucket, String... cards) {
        for (String card : cards) StorySeen.viewed(bucket, card, new Object(), null);
    }

    /** The ring a render drawing [owner]'s picture ends up with, for Facebook's [ring]. */
    private static Object ringOf(String owner, Object ring) {
        StoryRings.ringOwner(owner);
        return StoryRings.profileRing(ring);
    }

    private static void grayWatchedAnonymously() {
        Settings.VIEW_STORIES_ANONYMOUSLY.save(true);
        Settings.GRAY_WATCHED_STORIES.save(true);
    }

    /** The debug lines the rings and the watches wrote since the log was cleared, in order. */
    private static List<String> ringLines() {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem line : ShadowLog.getLogs()) {
            if (line.msg != null && (line.msg.contains("Story rings:") || line.msg.contains("newest story"))) lines.add(line.msg);
        }
        return lines;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.STORY_RINGS + ":")) return line;
        }
        return null;
    }

    @Test
    public void theThreeSwitchesStartOffAndBelongToTheirPatch() {
        assertFalse(Settings.HIDE_FEED_STORY_RINGS.defaultValue);
        assertFalse(Settings.HIDE_COMMENT_STORY_RINGS.defaultValue);
        assertFalse(Settings.HIDE_PROFILE_STORY_RINGS.defaultValue);
        assertTrue(PatchFamily.STORY_RINGS.switches.contains(Settings.HIDE_FEED_STORY_RINGS));
        assertTrue(PatchFamily.STORY_RINGS.switches.contains(Settings.HIDE_COMMENT_STORY_RINGS));
        assertTrue(PatchFamily.STORY_RINGS.switches.contains(Settings.HIDE_PROFILE_STORY_RINGS));
    }

    @Test
    public void eachSwitchTakesTheRingOffOnlyItsOwnPlace() {
        Settings.HIDE_FEED_STORY_RINGS.save(true);
        assertFalse("the feed kept its ring", StoryRings.feedRing(1));
        assertFalse("the feed switch hid a comment ring", StoryRings.hideCommentRing());
        assertSame("the feed switch hid a profile ring", Ring.STORY_UNSEEN, StoryRings.profileRing(Ring.STORY_UNSEEN));

        Settings.HIDE_FEED_STORY_RINGS.save(false);
        Settings.HIDE_COMMENT_STORY_RINGS.save(true);
        assertTrue("the comments switch hid a feed ring", StoryRings.feedRing(1));
        assertTrue("a comment kept its ring", StoryRings.hideCommentRing());
        assertSame("the comments switch hid a profile ring", Ring.LIVE, StoryRings.profileRing(Ring.LIVE));

        Settings.HIDE_COMMENT_STORY_RINGS.save(false);
        Settings.HIDE_PROFILE_STORY_RINGS.save(true);
        assertTrue("the profiles switch hid a feed ring", StoryRings.feedRing(1));
        assertFalse("the profiles switch hid a comment ring", StoryRings.hideCommentRing());
        assertNull("a profile kept its ring", StoryRings.profileRing(Ring.LIVE));

        String line = statusLine();
        assertTrue(line, line.endsWith("Counted: " + StoryRings.FEED_RING_HIDDEN + " 1, "
                + StoryRings.COMMENT_RING_HIDDEN + " 1, " + StoryRings.PROFILE_RING_HIDDEN + " 1"));
    }

    @Test
    public void aPictureWithNoRingStaysWithoutOneAndIsntCounted() {
        Settings.HIDE_FEED_STORY_RINGS.save(true);
        Settings.HIDE_PROFILE_STORY_RINGS.save(true);
        assertFalse(StoryRings.feedRing(0));
        assertNull(StoryRings.profileRing(null));
        String line = statusLine();
        assertFalse("a picture with no ring was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void offPausedOrColdEveryPictureKeepsItsRing() {
        assertTrue("off, a feed ring went", StoryRings.feedRing(1));
        assertFalse("off, a comment ring went", StoryRings.hideCommentRing());
        assertSame("off, a profile ring went", Ring.STORY_SEEN, StoryRings.profileRing(Ring.STORY_SEEN));

        Settings.HIDE_FEED_STORY_RINGS.save(true);
        Settings.HIDE_COMMENT_STORY_RINGS.save(true);
        Settings.HIDE_PROFILE_STORY_RINGS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertTrue("paused by " + reason + ", a feed ring went", StoryRings.feedRing(1));
            assertFalse("paused by " + reason + ", a comment ring went", StoryRings.hideCommentRing());
            assertSame("paused by " + reason + ", a profile ring went", Ring.LIVE, StoryRings.profileRing(Ring.LIVE));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertTrue("a feed ring went before the settings were ready", StoryRings.feedRing(1));
            assertFalse("a comment ring went before the settings were ready", StoryRings.hideCommentRing());
            assertSame("a profile ring went before the settings were ready", Ring.LIVE, StoryRings.profileRing(Ring.LIVE));
        });

        String line = statusLine();
        assertFalse("a ring left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertFalse("on again after the pause, the feed ring stayed", StoryRings.feedRing(1));
    }

    /**
     * #666: a Page's story watched to the end with View stories anonymously on reads as watched on
     * its profile picture and in search too, gray instead of blue, though Facebook's servers never
     * heard of the view. Someone else's ring, a LIVE ring and one already watched stay Facebook's.
     */
    @Test
    public void aStoryWatchedToTheEndHereGraysItsOwnersProfileRing() {
        grayWatchedAnonymously();
        assertSame("before the watch", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
        watch(new Played("page", "c1", "c2"), "c1", "c2");

        assertSame("the watched Page's ring", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));
        assertSame("a close friend's ring", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN_CLOSE_FRIEND));
        assertSame("a ring already watched", Ring.STORY_SEEN, ringOf("page", Ring.STORY_SEEN));
        assertSame("a LIVE ring", Ring.LIVE, ringOf("page", Ring.LIVE));
        assertNull("no ring", ringOf("page", null));
        assertSame("someone else's ring", Ring.STORY_UNSEEN, ringOf("friend", Ring.STORY_UNSEEN));
        assertSame("a picture whose owner wasn't told", Ring.STORY_UNSEEN, ringOf(null, Ring.STORY_UNSEEN));

        // A restart, which a force-stop is: the watch is read back from the phone.
        StorySeen.useForTests(PLAYED);
        assertSame("after a restart", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));

        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + StoryRings.PROFILE_RING_WATCHED + " 3"));
    }

    /** The ring a search result's render drawing [owner]'s picture ends up with, its ring state naming [bucket]. */
    private static Object searchRing(String owner, String bucket, Object ring) {
        StoryRings.ringOwner(owner);
        StoryRings.ringState(bucket);
        return StoryRings.profileRing(ring);
    }

    /**
     * #666, pass 32 on the S22 (590): a Page's ring in search results stayed blue after its story
     * was watched to the end here. A search result's render keeps an id of its own that isn't the
     * owner a watch records, but its ring state holds the id of the story bucket a tap opens, and
     * that grays the ring too, until the bucket gets a newer story. The next render on the thread
     * doesn't keep the last one's bucket.
     */
    @Test
    public void aSearchResultsRingGraysByTheBucketItOpens() {
        grayWatchedAnonymously();
        watch(new Played("page", "c1", "c2"), "c1", "c2");

        assertSame("a search result opening the watched bucket", Ring.STORY_SEEN,
                searchRing("result", "bucket-page", Ring.STORY_UNSEEN));
        assertSame("a search result opening someone else's bucket", Ring.STORY_UNSEEN,
                searchRing("result", "bucket-friend", Ring.STORY_UNSEEN));
        assertSame("a search result with no bucket", Ring.STORY_UNSEEN, searchRing("result", null, Ring.STORY_UNSEEN));
        searchRing("result", "bucket-page", Ring.STORY_UNSEEN);
        assertSame("a later render took the last search result's bucket", Ring.STORY_UNSEEN,
                ringOf("result", Ring.STORY_UNSEEN));

        StorySeen.useForTests(PLAYED);
        assertSame("after a restart", Ring.STORY_SEEN, searchRing("result", "bucket-page", Ring.STORY_UNSEEN));
        StorySeen.bucketMade(new Played("page", "c1", "c2", "c3"));
        shadowOf(Looper.getMainLooper()).idle();
        assertSame("a newer story", Ring.STORY_UNSEEN, searchRing("result", "bucket-page", Ring.STORY_UNSEEN));
        assertSame("a newer story, by its owner", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
    }

    @Test
    public void aStoryWatchedPartwayKeepsItsRing() {
        grayWatchedAnonymously();
        watch(new Played("page", "c1", "c2", "c3"), "c1", "c2");
        assertSame(Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
    }

    /**
     * A newer story brings the ring back: Facebook builds the owner's bucket with a newest card that
     * wasn't watched here. One built with fewer cards, such as a Page opened from its picture, whose
     * newest was watched, keeps it gray.
     */
    @Test
    public void aNewerStoryBringsTheRingBack() {
        grayWatchedAnonymously();
        watch(new Played("page", "c1", "c2"), "c1", "c2");

        StorySeen.bucketMade(new Played("page", "c1", "c2"));
        StorySeen.bucketMade(new Played("page", "c1"));
        StorySeen.bucketMade(new Played("friend", "f1"));
        shadowOf(Looper.getMainLooper()).idle();
        assertSame("the same stories", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));

        StorySeen.bucketMade(new Played("page", "c1", "c2", "c3"));
        shadowOf(Looper.getMainLooper()).idle();
        assertSame("a newer story", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
        StorySeen.useForTests(PLAYED);
        assertSame("a newer story, after a restart", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));

        watch(new Played("page", "c1", "c2", "c3"), "c3");
        assertSame("the newer story watched too", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));
    }

    /** A story is up for a day, so a watch is kept that long and no longer. */
    @Test
    public void aWatchIsKeptForADay() {
        grayWatchedAnonymously();
        long now = System.currentTimeMillis();
        RuntimeEnvironment.getApplication().getSharedPreferences(SeenBuckets.OWNERS_FILE, Context.MODE_PRIVATE).edit()
                .putString("today", SeenBuckets.encode("c1", now - 23 * HOUR_MS))
                .putString("yesterday", SeenBuckets.encode("c1", now - 25 * HOUR_MS))
                .commit();
        assertSame("watched 23 hours ago", Ring.STORY_SEEN, ringOf("today", Ring.STORY_UNSEEN));
        assertSame("watched 25 hours ago", Ring.STORY_UNSEEN, ringOf("yesterday", Ring.STORY_UNSEEN));
    }

    /**
     * It takes View stories anonymously and Gray out watched stories, the switches the stories row
     * grays by. Either off, paused or cold, Facebook's ring stands, and Hide story rings on
     * profiles still takes the ring off.
     */
    @Test
    public void itTakesBothSwitchesAndHidingStillWins() {
        grayWatchedAnonymously();
        watch(new Played("page", "c1"), "c1");
        assertSame(Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));

        Settings.GRAY_WATCHED_STORIES.save(false);
        assertSame("Gray out watched stories off", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
        Settings.GRAY_WATCHED_STORIES.save(true);
        Settings.VIEW_STORIES_ANONYMOUSLY.save(false);
        assertSame("View stories anonymously off", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
        Settings.VIEW_STORIES_ANONYMOUSLY.save(true);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("before the settings are ready", Ring.STORY_UNSEEN, ringOf("page", Ring.STORY_UNSEEN)));

        Settings.HIDE_PROFILE_STORY_RINGS.save(true);
        assertNull("Hide story rings on profiles", ringOf("page", Ring.STORY_UNSEEN));
        Settings.HIDE_PROFILE_STORY_RINGS.save(false);
        assertSame("on again", Ring.STORY_SEEN, ringOf("page", Ring.STORY_UNSEEN));
    }

    /**
     * #666 on 590: with Debug logging on, an unwatched profile ring left blue says why once per
     * owner, and a watch to the end says whose it recorded, both by the shape of the id alone, so a
     * phone's log shows whether the two ids match. Never the whole id.
     */
    @Test
    public void aRingLeftBlueSaysWhyOncePerOwnerByTheShapeOfTheId() {
        String page = "100064000000001";
        String other = "100064000000002";
        BaseSettings.DEBUG.save(true);
        grayWatchedAnonymously();
        ShadowLog.clear();

        assertSame(Ring.STORY_UNSEEN, ringOf(null, Ring.STORY_UNSEEN));
        assertSame(Ring.STORY_UNSEEN, ringOf(null, Ring.STORY_UNSEEN));
        assertSame(Ring.STORY_UNSEEN, ringOf(page, Ring.STORY_UNSEEN));
        assertSame(Ring.STORY_UNSEEN_CLOSE_FRIEND, ringOf(page, Ring.STORY_UNSEEN_CLOSE_FRIEND));
        assertSame(Ring.STORY_SEEN, ringOf(other, Ring.STORY_SEEN));
        assertSame(Ring.LIVE, ringOf(other, Ring.LIVE));
        watch(new Played(page, "c1", "c2"), "c1", "c2");
        assertSame(Ring.STORY_SEEN, ringOf(page, Ring.STORY_UNSEEN));
        watch(new Played(null, "n1"), "n1");
        Settings.GRAY_WATCHED_STORIES.save(false);
        assertSame(Ring.STORY_UNSEEN, ringOf(other, Ring.STORY_UNSEEN));

        List<String> lines = ringLines();
        assertEquals(lines.toString(), Arrays.asList(
                "Story rings: an unwatched profile ring whose render didn't say whose picture it is",
                "Story rings: an unwatched profile ring for the id of 15 digits starting 1000 stays Facebook's, "
                        + "their stories weren't all watched here",
                "Story views: watched the newest story of the id of 15 digits starting 1000 here",
                "Story views: watched a bucket's newest story here, but the bucket has no owner id",
                "Story rings: an unwatched profile ring for the id of 15 digits starting 1000 stays Facebook's, "
                        + "Gray out watched stories is off"), lines);
        for (String line : lines) assertFalse(line, line.contains("10006400"));
        assertEquals("9 characters starting pfbi", StorySeen.idShape("pfbid0abc"));
        assertEquals("4 digits", StorySeen.idShape("1234"));
    }

    @Test
    public void theRingLinesTakeDebugLoggingAndStopAtTheirLimit() {
        grayWatchedAnonymously();
        ShadowLog.clear();
        ringOf("100064000000001", Ring.STORY_UNSEEN);
        assertTrue("Debug logging off wrote " + ringLines(), ringLines().isEmpty());

        BaseSettings.DEBUG.save(true);
        for (int owner = 0; owner < StoryRings.NOTED_OWNERS + 5; owner++) ringOf("owner" + owner, Ring.STORY_UNSEEN);
        assertEquals(StoryRings.NOTED_OWNERS, ringLines().size());
    }
}
