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
import app.morphe.extension.facebook.reels.ReelMidCardsForTests.Section;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide photo posts in Reels (#267): on, an item on the Reels tab whose story's attachments carry a
 * photo and no video comes off its page, and so does a post with nothing attached, a text post
 * (D#763). A reel, a post with a video beside its photos, a story with no readable media and an item
 * with no story stay, each counted under what the read found. Off or paused, the tab is stock.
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
        Settings.FOLLOWED_REELS_ONLY.resetToDefault();
        FollowedReels.forgetViewers();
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

    /** What the report counts a post with nothing attached under. */
    private static final String TEXT_POST = "text post";

    /** On, photo and text posts come off; reels, a photo beside a video, other media and unread items stay. */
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

        assertEquals(Arrays.asList(reel, photoAndVideo, released, other, card), new ArrayList<>(kept));
        String photos = line(ReelPhotos.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), photos);
        assertTrue(photos, photos.contains(ReelPhotos.PHOTO + " 2"));
        assertTrue(photos, photos.contains(TEXT_POST + " 1"));
        assertTrue(photos, photos.contains(ReelPhotos.VIDEO + " 2"));
        assertTrue(photos, photos.contains(ReelPhotos.NO_MEDIA + " 1"));
        assertTrue(photos, photos.contains(ReelPhotos.OTHER + "GenericAttachmentMedia 1"));
        assertTrue(photos, photos.contains(ReelLanguages.NO_STORY + " 1"));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains(FollowedReels.PHOTO_REASON + " 3"));
    }

    /**
     * D#763: friends' posts and group posts with nothing but words came between the reels too. A post
     * with nothing attached comes off as a text post, and so does a share of one, while a share of a
     * reel stays. A story whose attachments can't be read at all stays: that's no proof it holds no
     * video. The kind goes by what's attached, never by whose post it is or where it was posted.
     */
    @Test
    public void onTextPostsComeOffToo() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel text = item();
        Reel groupText = item();
        Reel sharedText = sharing(item());
        Reel sharedReel = sharing(item(new GraphQLMedia("Video")));
        Reel unread = new Reel(FollowStatus.CAN_SUBSCRIBE);
        unread.story.released();
        Reel reel = item(new GraphQLMedia("Video"));

        Collection<?> kept = filter(Arrays.asList(text, groupText, sharedText, sharedReel, unread, reel));

        assertEquals(Arrays.asList(sharedReel, unread, reel), new ArrayList<>(kept));
        String photos = line(ReelPhotos.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), photos);
        assertTrue(photos, photos.contains("Removed: " + TEXT_POST + " 3"));
        assertTrue(photos, photos.contains(ReelPhotos.NO_MEDIA + " 1"));
        assertTrue(photos, photos.contains(ReelPhotos.VIDEO + " 2"));
    }

    private List<?> section(Object viewer, Object... items) {
        Section section = new Section(new ArrayList<>(Arrays.asList(items)));
        return FollowedReels.followedSections(viewer, Collections.singletonList(section),
                FollowedReelsForTests.MODEL, FollowedReelsForTests.STATUSES, readers);
    }

    private void emptyPhotoPages(Object viewer, int count) {
        for (int i = 1; i <= count; i++) {
            assertTrue("photo page " + i, section(viewer, item(new GraphQLMedia("Photo"))).isEmpty());
        }
    }

    @Test
    public void aSearchVideoWithoutAReelModelStillCountsAsTheFirstVideo() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Object viewer = new Object();
        Reel opening = item(new GraphQLMedia("Video"));
        FollowedReels.playerOpening();
        FollowedReels.injectedVideo(Collections.singletonList(opening));
        assertEquals(1, filter(Collections.singletonList(opening)).size());
        for (int i = 0; i < 6; i++) assertEquals(1, section(viewer, item(new GraphQLMedia("Video")).story).size());

        Reel photo = item(new GraphQLMedia("Photo"));
        assertTrue(section(viewer, photo).isEmpty());
        assertTrue(filter(Collections.singletonList(photo)).isEmpty());
        assertFalse(FollowedReels.isOpenedReel(photo, FollowedReelsForTests.MODEL));
    }

    @Test
    public void searchOpeningWithOnlyAStoryVideoDoesNotExemptTheNextPhoto() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Object viewer = new Object();
        FollowedReels.playerOpening();
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video")).story).size());
        assertTrue(section(viewer, item(new GraphQLMedia("Photo"))).isEmpty());
    }

    @Test
    public void aFlatPageCanAlsoOpenWithJustAStoryVideo() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        FollowedReels.playerOpening();
        assertEquals(1, filter(Collections.singletonList(item(new GraphQLMedia("Video")).story)).size());
        assertTrue(filter(Collections.singletonList(item(new GraphQLMedia("Photo")))).isEmpty());
    }

    @Test
    public void aSurvivingStoryVideoAlsoEndsARunOfEmptyPages() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Object viewer = new Object();
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video"))).size());
        emptyPhotoPages(viewer, 29);
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video")).story).size());
        emptyPhotoPages(viewer, 2);
    }

    /** Search can send more than ten single-photo pages between two videos (#267). */
    @Test
    public void photoRunsBetweenVideosKeepFiltering() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Object viewer = new Object();
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video"))).size());
        for (int i = 0; i < 3; i++) {
            emptyPhotoPages(viewer, 12);
            Reel video = item(new GraphQLMedia("Photo"), new GraphQLMedia("Video"));
            List<?> kept = section(viewer, item(new GraphQLMedia("Photo")), video);
            assertEquals(Collections.singletonList(video), ((Section) kept.get(0)).items);
        }
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertFalse(sections, sections.contains(FollowedReels.SHOWING_ALL));
        assertFalse(sections, sections.contains("kept a page of photos"));
    }

    /** When Facebook has only photos, let one page through and try again on the next. */
    @Test
    public void photoFallbackKeepsOnePageAcrossRoutesAndThenResumes() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Object viewer = new Object();
        Reel first = item(new GraphQLMedia("Photo"));
        assertEquals(1, section(viewer, first).size());
        assertEquals(Collections.singletonList(first), filter(Collections.singletonList(first)));
        emptyPhotoPages(viewer, 30);
        assertEquals(1, section(viewer, new Object()).size());
        // A photo can have a story without a reel model.
        List<Object> photos = Arrays.asList(item(new GraphQLMedia("Photo")), item(new GraphQLMedia("Photo")).story);
        assertEquals(1, section(viewer, photos.toArray()).size());
        assertSame(photos, filter(photos));
        assertSame(photos, FollowedReels.followedOnly(photos, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.ANNOUNCED_ROUTE));
        emptyPhotoPages(viewer, 1);
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertTrue(sections, sections.contains("kept a page of photos 1"));
        assertFalse(sections, sections.contains(FollowedReels.SHOWING_ALL));
    }

    /** Even at the photo limit, a page with a video must go through every enabled rule. */
    @Test
    public void mixedPagesStillCountTowardTheRealReelLimit() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Object viewer = new Object();
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video"))).size());
        emptyPhotoPages(viewer, 30);
        for (int i = 0; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            assertTrue(section(viewer, item(new GraphQLMedia("Photo")), item(new GraphQLMedia("Video"))).isEmpty());
        }
        assertEquals(1, section(viewer, item(new GraphQLMedia("Video"))).size());
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertTrue(sections, sections.contains(FollowedReels.SHOWING_ALL + " 1"));
        assertFalse(sections, sections.contains("kept a page of photos"));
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

    /** An attachment without media of its own, holding [media] in the list field [album]. */
    private static GraphQLStoryAttachment album(String album, GraphQLMedia... media) {
        List<TreeJNI> parts = new ArrayList<>();
        for (GraphQLMedia one : media) parts.add(new GraphQLStoryAttachment(one).with("media", one));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(null);
        if (album.equals("all_subattachments")) {
            attachment.with(album, new GraphQLStoryAttachment(null).with("nodes", parts));
        } else {
            attachment.with(album, parts);
        }
        return attachment;
    }

    /** An item whose story shows [attachment]. */
    private static Reel holding(TreeJNI attachment) {
        Reel reel = new Reel(FollowStatus.CAN_SUBSCRIBE);
        reel.story.with("attachments", Collections.singletonList(attachment));
        return reel;
    }

    /**
     * A group's album keeps its photos on the attachment's own attachments, so it comes off as a photo
     * post. One with a video among them stays, the first photo standing for the album or not.
     */
    @Test
    public void anAlbumIsReadByThePhotosItHolds() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel shown = holding(album("subattachments", new GraphQLMedia("Photo"), new GraphQLMedia("Photo")));
        Reel whole = holding(album("all_subattachments", new GraphQLMedia("Photo"), new GraphQLMedia("Photo")));
        Reel mixed = holding(album("subattachments", new GraphQLMedia("Photo"), new GraphQLMedia("Video")));
        Reel behindAPhoto = holding(album("all_subattachments", new GraphQLMedia("Photo"), new GraphQLMedia("Video"))
                .with("media", new GraphQLMedia("Photo")));

        assertEquals(Arrays.asList(mixed, behindAPhoto),
                new ArrayList<>(filter(Arrays.asList(shown, mixed, whole, behindAPhoto))));
        String photos = line(ReelPhotos.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), photos);
        assertTrue(photos, photos.contains("Removed: " + ReelPhotos.PHOTO + " 2"));
        assertTrue(photos, photos.contains(ReelPhotos.VIDEO + " 2"));
    }

    /** A shared post shows what it shares: a photo post or a text post comes off, a reel stays. */
    @Test
    public void aSharedPostIsReadByWhatItShares() {
        Settings.HIDE_REEL_PHOTO_POSTS.save(true);
        Reel photo = sharing(item(new GraphQLMedia("Photo")));
        Reel photos = sharing(holding(album("subattachments", new GraphQLMedia("Photo"))));
        Reel reel = sharing(item(new GraphQLMedia("Video")));
        Reel text = sharing(item());
        // Its own video is what plays, whatever the shared post shows.
        Reel answer = item(new GraphQLMedia("Video"));
        answer.story.with("attached_story", item(new GraphQLMedia("Photo")).story);

        assertEquals(Arrays.asList(reel, answer),
                new ArrayList<>(filter(Arrays.asList(photo, reel, photos, text, answer))));
    }

    /** An item sharing [shared]'s story, with nothing attached to its own. */
    private static Reel sharing(Reel shared) {
        Reel reel = item();
        reel.story.with("attached_story", shared.story);
        return reel;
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
