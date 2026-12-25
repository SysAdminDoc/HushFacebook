/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static app.morphe.extension.facebook.feed.RoundedFeedMediaForTests.drawAll;
import static app.morphe.extension.facebook.feed.RoundedFeedMediaForTests.rounded;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Outline;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.feed.RoundedFeedMediaForTests.Post;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Rounded feed photos and videos (#690), on trees shaped like the S22's: with the switch on, the
 * media frame of a photo, video or album post gets the rounded outline and nothing else in the
 * feed does, the photo keeps its tap, and off or paused every host keeps Facebook's outline. A
 * frame Litho reuses elsewhere, or one drawn again once the switch is off or Hushfacebook pauses,
 * gets Facebook's outline back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RoundedFeedMediaTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.ROUNDED_FEED_MEDIA.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PHOTO_CAROUSEL + ":")) return line;
        }
        return "";
    }

    /** Every view of [view]'s tree that has the rounded outline. */
    private static List<View> roundedIn(View view) {
        List<View> found = new ArrayList<>();
        if (rounded(view)) found.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) found.addAll(roundedIn(group.getChildAt(i)));
        }
        return found;
    }

    @Test
    public void theSwitchStartsOffInPhotoCarouselsFamily() {
        assertFalse("the switch doesn't start off", Settings.ROUNDED_FEED_MEDIA.get());
        assertFalse("posts already in the feed change as they're drawn again", Settings.ROUNDED_FEED_MEDIA.rebootApp);
        assertTrue(PatchFamily.PHOTO_CAROUSEL.switches.contains(Settings.ROUNDED_FEED_MEDIA));
    }

    @Test
    public void offEveryHostKeepsFacebooksOutline() {
        for (Post post : new Post[] {RoundedFeedMediaForTests.photoPost(), RoundedFeedMediaForTests.videoPost(),
                RoundedFeedMediaForTests.albumPost()}) {
            ViewOutlineProvider facebooks = post.frame.getOutlineProvider();
            drawAll(post.row);
            assertEquals("a host got rounded with the switch off", 0, roundedIn(post.list).size());
            assertSame("the frame's outline changed with the switch off", facebooks, post.frame.getOutlineProvider());
        }
        assertFalse("the hook didn't report itself", statusLine().isEmpty());
    }

    @Test
    public void onAPhotosFrameIsRoundedAndNothingElse() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        Post post = RoundedFeedMediaForTests.photoPost();
        List<View> clicked = new ArrayList<>();
        post.photo.setOnClickListener(clicked::add);
        drawAll(post.row);

        List<View> rounded = roundedIn(post.list);
        assertEquals("rounded: " + rounded, 1, rounded.size());
        assertSame("the photo's frame isn't the one rounded", post.frame, rounded.get(0));
        assertTrue("the photo lost its tap", post.photo.performClick());
        assertEquals("a tap on the photo didn't reach Facebook", 1, clicked.size());
        assertTrue("the status line doesn't count the rounded frame", statusLine().contains(RoundedFeedMedia.ROUNDED + " 1"));

        // The corners: about 20 dp, over the whole frame.
        Outline outline = new Outline();
        post.frame.getOutlineProvider().getOutline(post.frame, outline);
        float density = post.frame.getResources().getDisplayMetrics().density;
        assertEquals("the corner", RoundedFeedMedia.CORNER_DP * density, outline.getRadius(), 0.01f);
        Rect bounds = new Rect();
        assertTrue("the outline isn't a rounded rectangle", outline.getRect(bounds));
        assertEquals(new Rect(0, 0, post.frame.getWidth(), post.frame.getHeight()), bounds);

        // Drawn again, it's rounded once and counted once.
        drawAll(post.row);
        assertTrue("drawing again counted the frame again", statusLine().contains(RoundedFeedMedia.ROUNDED + " 1"));
    }

    @Test
    public void onAVideosAndAnAlbumsFramesAreRoundedAndNothingElse() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        for (Post post : new Post[] {RoundedFeedMediaForTests.videoPost(), RoundedFeedMediaForTests.albumPost()}) {
            drawAll(post.row);
            List<View> rounded = roundedIn(post.list);
            assertEquals("rounded: " + rounded, 1, rounded.size());
            assertSame("the media frame isn't the one rounded", post.frame, rounded.get(0));
        }
    }

    @Test
    public void onAColoredBackgroundTextPostIsRoundedAndKeepsItsTap() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        // D#777: a full-size background stayed square beside rounded photos. So does a shorter one.
        for (Post post : new Post[] {RoundedFeedMediaForTests.fullBackgroundPost(), RoundedFeedMediaForTests.backgroundPost()}) {
            List<View> clicked = new ArrayList<>();
            post.frame.setOnClickListener(clicked::add);
            drawAll(post.row);

            List<View> rounded = roundedIn(post.list);
            assertEquals("rounded: " + rounded, 1, rounded.size());
            assertSame("the background isn't the one rounded", post.frame, rounded.get(0));
            assertTrue("the background lost its tap", post.frame.performClick());
            assertEquals("a tap on the background didn't reach Facebook", 1, clicked.size());
        }
        assertTrue("the status line doesn't count both", statusLine().contains(RoundedFeedMedia.ROUNDED + " 2"));
    }

    @Test
    public void onTheRestOfTheFeedKeepsFacebooksOutline() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        // A strip under a post's text sits where media would.
        Post strip = RoundedFeedMediaForTests.stripPost();
        drawAll(strip.row);
        assertEquals("a part of a post with no media got rounded", 0, roundedIn(strip.list).size());
        // A reel in a row of reels between posts, and a photo post outside the feed's list, like the
        // photo viewer's or a story's.
        ViewGroup reel = RoundedFeedMediaForTests.reelInARow();
        View top = reel;
        while (top.getParent() instanceof View) top = (View) top.getParent();
        drawAll(top);
        assertEquals("a reel in the feed got rounded", 0, roundedIn(top).size());
        Post elsewhere = RoundedFeedMediaForTests.photoPost(View.NO_ID);
        drawAll(elsewhere.row);
        assertEquals("a photo outside the feed's list got rounded", 0, roundedIn(elsewhere.list).size());
    }

    @Test
    public void aFrameLithoReusesElsewhereGetsFacebooksOutlineBack() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        Post post = RoundedFeedMediaForTests.photoPost();
        ViewOutlineProvider facebooks = post.frame.getOutlineProvider();
        boolean clipped = post.frame.getClipToOutline();
        drawAll(post.row);
        assertTrue(rounded(post.frame));

        // Litho mounts the same host as a post's header next time.
        post.column.removeView(post.frame);
        post.column.addView(post.frame, 0);
        post.frame.layout(0, 0, 1080, 181);
        RoundedFeedMedia.frame(post.frame);
        assertFalse("a reused host kept the corners", rounded(post.frame));
        assertSame("a reused host didn't get Facebook's outline back", facebooks, post.frame.getOutlineProvider());
        assertEquals(clipped, post.frame.getClipToOutline());
    }

    @Test
    public void changingTheSwitchUpdatesAlreadyDrawnPostsWithoutARebind() {
        Activity previous = Utils.getActivity();
        try (var controller = Robolectric.buildActivity(Activity.class).create()) {
            Activity activity = controller.get();
            Utils.setActivity(activity);
            for (Post post : new Post[] {RoundedFeedMediaForTests.videoPost(), RoundedFeedMediaForTests.photoPost(),
                    RoundedFeedMediaForTests.albumPost()}) {
                activity.setContentView(post.list);
                ViewOutlineProvider original = post.frame.getOutlineProvider();
                int height = post.frame.getHeight();
                drawAll(post.row);
                assertFalse(rounded(post.frame));

                // The settings page can cover the feed without detaching or redrawing it.
                post.list.setVisibility(View.INVISIBLE);
                Settings.ROUNDED_FEED_MEDIA.save(true);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                post.list.setVisibility(View.VISIBLE);
                assertTrue("visible frame stayed square", rounded(post.frame));
                assertEquals(1, roundedIn(post.list).size());
                assertEquals(height, post.frame.getHeight());

                Settings.ROUNDED_FEED_MEDIA.save(false);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                assertFalse("visible frame stayed rounded", rounded(post.frame));
                assertSame(original, post.frame.getOutlineProvider());
                assertEquals(height, post.frame.getHeight());
            }
        } finally {
            Utils.setActivity(previous);
        }
    }

    @Test
    public void offAgainOrPausedARoundedFrameGetsFacebooksOutlineBackAsItDraws() {
        Settings.ROUNDED_FEED_MEDIA.save(true);
        Post post = RoundedFeedMediaForTests.photoPost();
        ViewOutlineProvider facebooks = post.frame.getOutlineProvider();
        drawAll(post.row);
        assertTrue(rounded(post.frame));

        Settings.ROUNDED_FEED_MEDIA.save(false);
        drawAll(post.row);
        assertFalse("turning the switch off left the corners", rounded(post.frame));
        assertSame(facebooks, post.frame.getOutlineProvider());

        Settings.ROUNDED_FEED_MEDIA.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            drawAll(post.row);
            assertTrue("on again, the frame wasn't rounded", rounded(post.frame));
            PauseForTests.pause(reason);
            drawAll(post.row);
            assertFalse("a Hushfacebook paused by " + reason + " left the corners", rounded(post.frame));
            assertEquals("paused by " + reason + ", a host got rounded", 0, roundedIn(post.list).size());
            PauseForTests.resume();
        }
    }

    /**
     * #698: a photo drew over the profile picture and name at the top of its post. A 4:5 photo
     * laid out centered in a square box runs out of the box above and below it, and with clipping
     * off on the way up nothing stopped it over the header (the button row, drawn after it, hid
     * the bottom). Every post's media frame is kept to its own box, the switch on or off, so the
     * photo is cut at the box's edge, and the frame is counted once when something ran past it.
     */
    @Test
    public void aPhotoRunningPastItsFrameIsCutAtTheFrameWithTheSwitchOff() {
        Post post = RoundedFeedMediaForTests.photoPost();
        post.photo.layout(0, -98, 1080, 884);
        post.column.setClipChildren(false);
        post.frame.setClipChildren(false);
        drawAll(post.row);
        assertEquals("the frame's own box", new Rect(0, 0, 1080, 786), post.frame.getClipBounds());
        assertTrue(statusLine(), statusLine().contains(RoundedFeedMedia.KEPT_INSIDE + " 1"));
        assertEquals("nothing rounded with the switch off", 0, roundedIn(post.list).size());
        assertNull("the photo itself keeps Facebook's", post.photo.getClipBounds());
        assertNull("the header keeps Facebook's", post.header.getClipBounds());
        assertNull("the column keeps Facebook's", post.column.getClipBounds());

        drawAll(post.row);
        assertTrue("counted once for the frame: " + statusLine(), statusLine().contains(RoundedFeedMedia.KEPT_INSIDE + " 1"));
        // Laid out again at another size, the box follows.
        post.frame.layout(0, 304, 1080, 1384);
        drawAll(post.row);
        assertEquals(new Rect(0, 0, 1080, 1080), post.frame.getClipBounds());
    }

    /**
     * The S22's video posts lay the media frame over the bottom of the text's host above it, so a
     * frame keeps its whole box there: only what runs past the frame itself is cut.
     */
    @Test
    public void aFrameLaidOverTheTextAboveItKeepsItsWholeBox() {
        Post post = RoundedFeedMediaForTests.photoPost();
        post.frame.layout(0, 250, 1080, 1090);
        post.photo.layout(0, 0, 1080, 840);
        drawAll(post.row);
        assertEquals("the frame's whole box", new Rect(0, 0, 1080, 840), post.frame.getClipBounds());
        assertFalse(statusLine(), statusLine().contains(RoundedFeedMedia.KEPT_INSIDE));
    }

    /** A photo or colored text post inside its box keeps the whole box, which cuts nothing it draws, and isn't counted. */
    @Test
    public void aPhotoInsideItsFrameKeepsTheWholeBox() {
        for (Post post : new Post[] {RoundedFeedMediaForTests.photoPost(), RoundedFeedMediaForTests.albumPost()}) {
            drawAll(post.row);
            assertEquals(new Rect(0, 0, post.frame.getWidth(), post.frame.getHeight()), post.frame.getClipBounds());
        }
        Post strip = RoundedFeedMediaForTests.stripPost();
        drawAll(strip.row);
        assertNull("a strip under a post isn't media", strip.frame.getClipBounds());
        // A colored background text post is a media frame too since D#777's rounding, and its own
        // box cuts nothing it draws.
        Post background = RoundedFeedMediaForTests.backgroundPost();
        drawAll(background.row);
        assertEquals(new Rect(0, 0, background.frame.getWidth(), background.frame.getHeight()),
                background.frame.getClipBounds());
        assertFalse(statusLine(), statusLine().contains(RoundedFeedMedia.KEPT_INSIDE));
    }

    /** A photo Facebook scales or moves in place, as a zoom does, isn't cut while it's moved. */
    @Test
    public void aPhotoScaledOrMovedInPlaceIsntCut() {
        Post post = RoundedFeedMediaForTests.photoPost();
        drawAll(post.row);
        assertNotNull(post.frame.getClipBounds());
        post.photo.setScaleX(1.6f);
        post.photo.setScaleY(1.6f);
        drawAll(post.row);
        assertNull("a zoomed photo was cut", post.frame.getClipBounds());
        post.photo.setScaleX(1f);
        post.photo.setScaleY(1f);
        post.photo.setTranslationY(-40f);
        drawAll(post.row);
        assertNull("a moved photo was cut", post.frame.getClipBounds());
        post.photo.setTranslationY(0f);
        drawAll(post.row);
        assertNotNull("back in place, it's kept to its box again", post.frame.getClipBounds());
    }

    /**
     * Facebook's own clip stays. A frame Litho reuses for something that isn't media gets its
     * clip taken off, and so does every frame once Hushfacebook is paused.
     */
    @Test
    public void facebooksClipStaysAndAReusedOrPausedFrameIsFacebooks() {
        Post post = RoundedFeedMediaForTests.photoPost();
        Rect facebooks = new Rect(0, 10, 500, 500);
        post.frame.setClipBounds(facebooks);
        drawAll(post.row);
        assertEquals(facebooks, post.frame.getClipBounds());

        Post reused = RoundedFeedMediaForTests.photoPost();
        drawAll(reused.row);
        assertNotNull(reused.frame.getClipBounds());
        reused.frame.setClickable(true);
        drawAll(reused.row);
        assertNull("a reused host kept the clip", reused.frame.getClipBounds());
        reused.frame.setClickable(false);
        drawAll(reused.row);
        assertNotNull(reused.frame.getClipBounds());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        drawAll(reused.row);
        assertNull("paused, the frame is Facebook's", reused.frame.getClipBounds());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            Post cold = RoundedFeedMediaForTests.photoPost();
            drawAll(cold.row);
            assertNull("before the settings are ready, the frame is Facebook's", cold.frame.getClipBounds());
        });
    }
}
