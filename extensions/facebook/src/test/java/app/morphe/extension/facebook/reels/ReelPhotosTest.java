/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphql.model.GraphQLMedia;
import com.facebook.graphql.model.GraphQLStoryAttachment;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.reels.FollowedReelsForTests.FollowStatus;
import app.morphe.extension.facebook.reels.ReelLanguagesTest.Reel;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide photo posts in Reels (#267): on, an item on the Reels tab whose story's attachments carry a
 * photo and no video comes off its page. A reel, a post with a video beside its photos, a story with
 * no readable media and an item with no story stay, each counted under what the read found. Off or
 * paused, the tab is stock.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelPhotosTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The patch's own media reader, the other rules' readers refusing to be asked. */
    private final ReelWords.Readers readers = new ReelWords.Readers(
            story -> { throw new AssertionError("the language rule is off"); },
            story -> { throw new AssertionError("the words rule is off"); },
            story -> { throw new AssertionError("the link rule is off"); },
            story -> { throw new AssertionError("the likes rule is off"); },
            ReelPhotos.PATCHED);

    @Before
    public void viewers() {
        // A player another test opened would keep the next page's first reel.
        FollowedReels.forgetViewers();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_REEL_PHOTO_POSTS.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** An item whose story's attachments hold [media], one attachment each. */
    private static Reel item(GraphQLMedia... media) {
        Reel reel = new Reel(FollowStatus.CAN_SUBSCRIBE);
        List<TreeJNI> attachments = new ArrayList<>();
        for (GraphQLMedia one : media) attachments.add(new GraphQLStoryAttachment(one).with("media", one));
        reel.story.with("attachments", attachments);
        return reel;
    }

    private Collection<?> filter(Collection<?> page) {
        return FollowedReels.followedOnly(page, FollowedReelsForTests.MODEL, FollowedReelsForTests.STATUSES,
                readers, FollowedReels.PAGES_ROUTE);
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    /** Off, which is how it ships, every item stays and no story is read. */
    @Test
    public void offEveryItemStays() {
        assertFalse(Settings.HIDE_REEL_PHOTO_POSTS.defaultValue);
        List<Object> page = Arrays.asList(item(new GraphQLMedia("Photo")), item(new GraphQLMedia("Video")));

        assertSame(page, filter(page));
        assertNull(line(ReelPhotos.ROUTE));
    }

    /** On, photo posts come off; reels, a photo beside a video, other media and unread items stay. */
    @Test
    public void onPhotoPostsComeOff() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel photo = item(new GraphQLMedia("Photo"));
        Reel album = item(new GraphQLMedia("Photo"), new GraphQLMedia("Photo"));
        Reel reel = item(new GraphQLMedia("Video"));
        Reel photoAndVideo = item(new GraphQLMedia("Photo"), new GraphQLMedia("Video"));
        Reel bare = item();
        GraphQLMedia gone = new GraphQLMedia("Photo");
        gone.released();
        Reel released = item(gone);
        Reel other = item(new GraphQLMedia("GenericAttachmentMedia"));
        Object card = new Object();

        Collection<?> kept = filter(Arrays.asList(photo, album, reel, photoAndVideo, bare, released, other, card));

        assertEquals(Arrays.asList(reel, photoAndVideo, bare, released, other, card), new ArrayList<>(kept));
        String photos = line(ReelPhotos.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), photos);
        assertTrue(photos, photos.contains("Removed: " + ReelPhotos.PHOTO + " 2"));
        assertTrue(photos, photos.contains(ReelPhotos.VIDEO + " 2"));
        assertTrue(photos, photos.contains(ReelPhotos.NO_MEDIA + " 2"));
        assertTrue(photos, photos.contains(ReelPhotos.OTHER + "GenericAttachmentMedia 1"));
        assertTrue(photos, photos.contains(ReelLanguages.NO_STORY + " 1"));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains(FollowedReels.PHOTO_REASON + " 2"));
    }

    /** A story Facebook copied through a builder holds its attachments only in its field cache. */
    @Test
    public void aStoryWithItsAttachmentsOnlyInTheCacheIsRead() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel cached = new Reel(FollowStatus.CAN_SUBSCRIBE);
        GraphQLMedia media = new GraphQLMedia("Photo");
        cached.story.putToCache("attachments".hashCode(),
                Collections.singletonList(new GraphQLStoryAttachment(media).with("media", media)));
        cached.story.released();

        assertEquals(Collections.emptyList(), new ArrayList<>(filter(Collections.singletonList(cached))));
    }

    /** A media reader that throws leaves the item, counted as a failed read. */
    @Test
    public void aReaderThatThrowsLeavesTheItem() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel reel = item(new GraphQLMedia("Photo"));
        ReelPhotos.Media broken = story -> { throw new IllegalStateException("tree gone"); };

        assertEquals(ReelLanguages.READ_FAILED, ReelPhotos.kindOf(reel, FollowedReelsForTests.MODEL, broken));
        assertFalse(ReelPhotos.drops(reel, FollowedReelsForTests.MODEL, broken));
    }

    /** Paused, the switch reads off and the tab is stock. */
    @Test
    public void pausedEveryItemStays() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Object> page = Arrays.asList(item(new GraphQLMedia("Photo")), item(new GraphQLMedia("Photo")));

        assertSame(page, filter(page));
    }
}
