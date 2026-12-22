/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import com.facebook.graphql.model.GraphQLMedia;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphql.model.GraphQLStoryAttachment;
import com.facebook.graphql.modelutil.BaseModelWithTree;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Save photo in a post's menu: added below Facebook's own rows only for a post holding photos,
 * only while both switches are on and Hushfacebook runs, and a tap that saves each photo, one
 * after another, through the pipeline every save uses.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PhotoMenuItemTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String ATTACHMENTS = VideoMenuItemForTests.ATTACHMENTS;
    private static final String MEDIA = VideoMenuItemForTests.MEDIA;
    private static final String ATTACHED_STORY = VideoMenuItemForTests.ATTACHED_STORY;
    private static final String SUBATTACHMENTS = PhotoMenuItemForTests.SUBATTACHMENTS;

    private final List<PostDetails> saved = Collections.synchronizedList(new ArrayList<>());
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Settings.DOWNLOAD_PHOTOS.save(true);
        Settings.POST_MENU_PHOTO_SAVE.save(true);
        HookStatus.clear();
        // Every Meta name answers a private address, so a save that starts is refused before a
        // socket opens.
        MediaDownload.policyForTests = new MediaUrlPolicy(host -> new InetAddress[] { InetAddress.getByName("10.9.8.7") });
        MediaDownload.detailsForTests = saved::add;
    }

    @After
    public void tearDown() throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (MediaDownload.savesInFlight() > 0) {
            assertTrue("a save never finished", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
        PhotoFormat.readsAvifForTests = null;
        PhotoSave.resizerForTests = null;
        MediaDownload.policyForTests = null;
        MediaDownload.detailsForTests = null;
        PauseForTests.resume();
        Settings.DOWNLOAD_PHOTOS.resetToDefault();
        Settings.POST_MENU_PHOTO_SAVE.resetToDefault();
        Settings.POST_MENU_PHOTO_SEARCH.resetToDefault();
        Settings.COPY_TEXT_LENS.resetToDefault();
        Settings.POST_MENU_DOWNLOAD_FIRST.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void menuAndAlbumSavesUseTheSamePortraitAsTheViewer() {
        String base = PhotoMenuItemForTests.image(1) + "&cstp=mx1530x2048&ctp=d2_q65_s";
        GraphQLMedia portrait = PhotoMenuItemForTests.photo(1);
        portrait.with("imageHigh", new TreeJNI().with("uri", base + "1080x1446").number("width", 1080).number("height", 1446));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(portrait);
        GraphQLStory post = new GraphQLStory(null, attachment);
        int[] calls = {0};
        PhotoFormat.readsAvifForTests = true;
        PhotoSave.resizerForTests = (uri, w, h) -> {
            calls[0]++;
            return android.net.Uri.parse(base + w + "x" + h);
        };
        assertTrue(PhotoMenuItem.holdsPhoto(post, ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS));
        assertEquals("drawing the row never requests a bigger copy", 0, calls[0]);
        String best = base + "1530x2048";
        assertEquals(best, PhotoSave.saveAddress(portrait));
        Settings.POST_MENU_PHOTO_SEARCH.save(true);
        PhotoMenuItem.Photo single = PhotoMenuItem.photosOf(post, ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS).get(0);
        assertEquals(best, single.url);
        assertEquals(base + "1080x1446", single.searchUrl);
        GraphQLStory album = new GraphQLStory(null, new GraphQLStoryAttachment(null, attachment,
                new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(2))));
        List<PhotoMenuItem.Photo> photos = PhotoMenuItem.photosOf(album, ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals(best, photos.get(0).url);
        assertEquals(PhotoMenuItemForTests.image(2), photos.get(1).url);
        assertEquals("a later album page", best, PhotoMenuItem.photoOf(portrait, album).url);
        PhotoFormat.readsAvifForTests = false;
        assertEquals(base + "1080x1446", PhotoMenuItem.photoOf(portrait, post).url);
    }

    private static String title(Menu menu, int at) {
        return String.valueOf(menu.getItem(at).getTitle());
    }

    private Menu filled(Object item) {
        Menu menu = VideoMenuItemForTests.facebooksMenu(context);
        PhotoMenuItem.add(menu, new View(context), item, VideoMenuItemForTests.ICON,
                ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        return menu;
    }

    @Test
    public void copyTextOnlyOffersAnEligiblePhotoAndNeverASecureWindow() {
        android.app.Activity screen = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup().get();
        context = screen;
        Settings.POST_MENU_PHOTO_SAVE.save(false);
        GraphQLMedia photo = PhotoMenuItemForTests.photo(1);
        GraphQLStoryAttachment post = new GraphQLStoryAttachment(photo);
        assertEquals(2, filled(post).size());
        Settings.COPY_TEXT_LENS.save(true);
        assertEquals("no explicit permission", 2, filled(post).size());
        photo.holding("can_viewer_download", true);
        assertEquals(3, filled(post).size());
        assertNull("opening a menu shouldn't send anything", Shadows.shadowOf(screen).getNextStartedActivity());
        photo.holding("is_view_once", true);
        assertEquals("view once", 2, filled(post).size());
        photo.holding("is_view_once", false).holding("should_show_profile_picture_guard", true);
        assertEquals("guarded profile photo", 2, filled(post).size());
        photo.holding("should_show_profile_picture_guard", false);
        screen.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        assertEquals(2, filled(post).size());
    }

    private static String added(Menu menu) {
        return menu.size() == 3 ? String.valueOf(menu.getItem(2).getTitle()) : null;
    }

    private static GraphQLStory album(int photos) {
        GraphQLStoryAttachment[] each = new GraphQLStoryAttachment[photos];
        for (int i = 0; i < photos; i++) each[i] = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(i + 1));
        return new GraphQLStory(null, new GraphQLStoryAttachment(null, each));
    }

    /** Download first (#151): Save photo and Save all photos ride above Facebook's rows. */
    @Test
    public void downloadFirstPutsSavePhotoOnTop() {
        Settings.POST_MENU_DOWNLOAD_FIRST.save(true);
        Menu menu = filled(PhotoMenuItemForTests.photoPost());
        assertEquals(3, menu.size());
        assertEquals("Save photo", String.valueOf(menu.getItem(0).getTitle()));
        assertEquals("Save video", String.valueOf(menu.getItem(1).getTitle()));
        assertEquals("Save all photos", String.valueOf(filled(album(3)).getItem(0).getTitle()));
        assertEquals("a post without photos got a row", 2, filled(new GraphQLStory(null)).size());
    }

    @Test
    public void aPhotoPostGetsSavePhotoAndAnAlbumSaveAllPhotos() {
        assertEquals("Save photo", added(filled(PhotoMenuItemForTests.photoPost())));
        assertEquals("Save all photos", added(filled(album(3))));
        assertEquals("a shared post's photo is the shared post's", "Save photo",
                added(filled(new GraphQLStory(PhotoMenuItemForTests.photoPost()))));
        assertEquals("an attachment's own menu reads that attachment", "Save photo",
                added(filled(new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(1)))));
        assertTrue("Hook status has no line for the item",
                String.join(" | ", HookStatus.report()).contains(FamilyNames.PHOTO_DOWNLOAD));
    }

    @Test
    public void offPausedOrNoPhotoLeavesFacebooksMenu() {
        assertNull("a video post got the photo item",
                added(filled(new GraphQLStory(null, new GraphQLStoryAttachment(new GraphQLMedia("Video"))))));
        assertNull("a photo with no image got the item",
                added(filled(new GraphQLStory(null, new GraphQLStoryAttachment(new GraphQLMedia("Photo"))))));
        assertNull("something that isn't a post got the item", added(filled(new Object())));

        Settings.POST_MENU_PHOTO_SAVE.save(false);
        assertNull("its own switch off", added(filled(PhotoMenuItemForTests.photoPost())));
        Settings.POST_MENU_PHOTO_SAVE.save(true);
        Settings.DOWNLOAD_PHOTOS.save(false);
        assertNull("Save any photo off", added(filled(PhotoMenuItemForTests.photoPost())));
        Settings.DOWNLOAD_PHOTOS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused", added(filled(PhotoMenuItemForTests.photoPost())));
    }

    @Test
    public void aTapSavesEachPhotoInOrder() throws InterruptedException {
        List<PhotoMenuItem.Photo> photos = PhotoMenuItem.photosOf(album(3), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals(3, photos.size());
        assertEquals(PhotoMenuItemForTests.image(1), photos.get(0).url);
        assertEquals(PhotoMenuItemForTests.image(3), photos.get(2).url);

        Thread saves = PhotoMenuItem.tap(context, photos);
        assertNotNull("the saves didn't start", saves);
        saves.join(20_000);
        assertFalse("the saves never ended", saves.isAlive());
        assertEquals("each photo went to the downloader", 3, saved.size());

        Settings.POST_MENU_PHOTO_SAVE.save(false);
        assertNull("a tap after the switch went off saved", PhotoMenuItem.tap(context, photos));
        assertEquals(3, saved.size());
    }

    /**
     * An album post the feed sent with only its first [listed] photos in its own list, whose whole
     * list sent [sent] nodes and counts [counted] photos, the way Facebook keeps a big album (#702).
     */
    private static GraphQLStory partAlbum(int listed, int sent, int counted) {
        GraphQLStoryAttachment[] each = new GraphQLStoryAttachment[listed];
        for (int i = 0; i < listed; i++) each[i] = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(i + 1));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(null, each);
        List<TreeJNI> nodes = new ArrayList<>();
        for (int i = 0; i < sent; i++) nodes.add(new TreeJNI("StoryAttachment").with("media", PhotoMenuItemForTests.photo(i + 1)));
        attachment.with("all_subattachments", new TreeJNI("StoryAttachmentsConnection").number("count", counted).with("nodes", nodes));
        return new GraphQLStory(null, attachment);
    }

    /**
     * The same album as the phone hands it over: the feed copies the attachment through a builder,
     * so the copy has no native tree and its whole list, that list's nodes and its count sit only in
     * the models' own field caches, where Facebook's getters read them first.
     */
    private static GraphQLStory copiedAlbum(int listed, int sent, int counted) {
        GraphQLStoryAttachment[] each = new GraphQLStoryAttachment[listed];
        for (int i = 0; i < listed; i++) each[i] = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(i + 1));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(null, each);
        List<TreeJNI> nodes = new ArrayList<>();
        for (int i = 0; i < sent; i++) nodes.add(new TreeJNI("StoryAttachment").with("media", PhotoMenuItemForTests.photo(i + 1)));
        BaseModelWithTree whole = new BaseModelWithTree(0);
        whole.putToCache("nodes".hashCode(), nodes);
        whole.putToCache("count".hashCode(), counted);
        whole.released();
        attachment.putToCache("all_subattachments".hashCode(), whole);
        attachment.released();
        return new GraphQLStory(null, attachment);
    }

    /** #702 on the S22: 12 of 24 saved with no word, since only the copy's cache held the whole list. */
    @Test
    public void aCopiedAlbumReadsItsWholeListFromTheCopysCache() {
        List<PhotoMenuItem.Photo> whole = PhotoMenuItem.photosOf(copiedAlbum(12, 24, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals("every photo the copy's whole list holds", 24, whole.size());
        assertEquals(PhotoMenuItemForTests.image(24), whole.get(23).url);
        assertEquals(0, ((PhotoMenuItem.Album) whole).notSent);

        List<PhotoMenuItem.Photo> part = PhotoMenuItem.photosOf(copiedAlbum(12, 0, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals(12, part.size());
        assertEquals("the copy's count says what didn't come", 12, ((PhotoMenuItem.Album) part).notSent);
    }

    /**
     * #702: a 24-photo album saved 12, the feed's own list of it. Every photo the album's whole list
     * sent is saved, and an album counting more photos than Facebook sent says so as the save starts.
     */
    @Test
    public void anAlbumSavesEveryPhotoItsWholeListSentAndSaysWhatItCouldNotReach() throws InterruptedException {
        List<PhotoMenuItem.Photo> whole = PhotoMenuItem.photosOf(partAlbum(12, 24, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals("every photo the whole list sent", 24, whole.size());
        assertEquals(PhotoMenuItemForTests.image(24), whole.get(23).url);
        assertEquals(0, ((PhotoMenuItem.Album) whole).notSent);

        List<PhotoMenuItem.Photo> part = PhotoMenuItem.photosOf(partAlbum(12, 0, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals("the feed's own list when nothing more came", 12, part.size());
        assertEquals(12, ((PhotoMenuItem.Album) part).notSent);
        assertEquals("a whole list that counts what it sent owes nothing", 0, ((PhotoMenuItem.Album) PhotoMenuItem.photosOf(
                partAlbum(3, 3, 3), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS)).notSent);

        ShadowToast.reset();
        Thread saves = PhotoMenuItem.tap(context, part);
        assertNotNull("the saves didn't start", saves);
        saves.join(20_000);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the save didn't say what it couldn't reach", ShadowToast.showedToast(
                "Saving 12 photos. Open the album for the other 12."));
        assertEquals("each photo went to the downloader", 12, saved.size());
    }

    /**
     * An album post as the S22 got the NASA album in pass 30 (#702): no whole list at all, only its
     * first [listed] photos in its own list, and an album target whose media connection counts
     * [counted] photos (none when negative) and sent [edges] of them, each as an edge's node.
     */
    private static GraphQLStory targetAlbum(int listed, int edges, int counted) {
        GraphQLStoryAttachment[] each = new GraphQLStoryAttachment[listed];
        for (int i = 0; i < listed; i++) each[i] = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(i + 1));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(null, each);
        TreeJNI media = new TreeJNI("MediaSetMediaConnection");
        if (counted >= 0) media.number("count", counted);
        List<TreeJNI> sent = new ArrayList<>();
        for (int i = 0; i < edges; i++) sent.add(new TreeJNI("MediaSetMediaEdge").with("node", PhotoMenuItemForTests.photo(i + 1)));
        if (edges > 0) media.with("edges", sent);
        attachment.with("target", new TreeJNI("Album").with("media", media));
        return new GraphQLStory(null, attachment);
    }

    /**
     * #702, pass 30: 12 of the NASA post's 24 photos saved and nothing was said, since the count
     * was looked for only in a whole list the feed never sent. Facebook's collage takes its "+20"
     * from the album target's media count, so the save reads it there and says what it can't reach.
     */
    @Test
    public void anAlbumWithNoWholeListIsCountedFromItsTargetAsFacebooksCollageIs() throws InterruptedException {
        List<PhotoMenuItem.Photo> part = PhotoMenuItem.photosOf(targetAlbum(12, 0, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals(12, part.size());
        assertEquals("the album's own count says what didn't come", 12, ((PhotoMenuItem.Album) part).notSent);

        List<PhotoMenuItem.Photo> whole = PhotoMenuItem.photosOf(targetAlbum(12, 24, 24), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals("every photo the album's media sent", 24, whole.size());
        assertEquals(PhotoMenuItemForTests.image(24), whole.get(23).url);
        assertEquals(0, ((PhotoMenuItem.Album) whole).notSent);

        GraphQLStoryAttachment single = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(1));
        single.with("target", new TreeJNI("Album").with("media", new TreeJNI("MediaSetMediaConnection").number("count", 300)));
        PhotoMenuItem.Album one = (PhotoMenuItem.Album) PhotoMenuItem.photosOf(new GraphQLStory(null, single),
                ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals("a one-photo post's album isn't the post's", 0, one.notSent);
        assertTrue(one.countKnown);

        ShadowToast.reset();
        Thread saves = PhotoMenuItem.tap(context, part);
        assertNotNull("the saves didn't start", saves);
        saves.join(20_000);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the save didn't say what it couldn't reach", ShadowToast.showedToast(
                "Saving 12 photos. Open the album for the other 12."));
        assertEquals("each photo went to the downloader", 12, saved.size());
    }

    /** #702: an album that doesn't say how many it holds still says how many photos this save takes. */
    @Test
    public void anAlbumWithNoCountSaysHowManyItSaves() throws InterruptedException {
        PhotoMenuItem.Album unknown = (PhotoMenuItem.Album) PhotoMenuItem.photosOf(album(3), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertFalse("an album with no count read as counted", unknown.countKnown);
        PhotoMenuItem.Album known = (PhotoMenuItem.Album) PhotoMenuItem.photosOf(targetAlbum(3, 0, 3), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertTrue(known.countKnown);
        assertEquals(0, known.notSent);

        ShadowToast.reset();
        Thread saves = PhotoMenuItem.tap(context, unknown);
        assertNotNull("the saves didn't start", saves);
        saves.join(20_000);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the save didn't say how many it takes",
                ShadowToast.showedToast("Saving the 3 photos Facebook sent with the post."));

        ShadowToast.reset();
        saves = PhotoMenuItem.tap(context, known);
        assertNotNull(saves);
        saves.join(20_000);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("a fully counted album got the uncounted message",
                ShadowToast.showedToast("Saving the 3 photos Facebook sent with the post."));
    }

    /** A tap while saves hold every slot says so and starts none of the photos. */
    @Test
    public void aTapWhileEverySlotIsTakenSaysWhy() throws Exception {
        List<PhotoMenuItem.Photo> photos = PhotoMenuItem.photosOf(album(2), ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        try (SaveSlotsForTests ignored = SaveSlotsForTests.holdAll(context)) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            SettingsContextRule.forgetToasts();
            // The saves holding the slots are counted too.
            int before = saved.size();

            assertNull("a tap with every slot taken started saves", PhotoMenuItem.tap(context, photos));
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertEquals("Too many saves at once. Try again when one finishes.", ShadowToast.getTextOfLatestToast());
            assertEquals("the tap took a slot", SaveSlotsForTests.SLOTS, MediaDownload.savesInFlight());
            assertEquals("a photo went to the downloader", before, saved.size());
        }
    }

    /** Search photo (#245, #248): a one-photo post's menu only, with or without Save photo. */
    @Test
    public void searchPhotoGoesOnAOnePhotoPostOnly() {
        Settings.POST_MENU_PHOTO_SEARCH.save(true);
        Menu menu = filled(PhotoMenuItemForTests.photoPost());
        assertEquals(4, menu.size());
        assertEquals("Save photo", title(menu, 2));
        assertEquals("Search photo", title(menu, 3));
        Menu albums = filled(album(3));
        assertEquals("an album got Search photo", 3, albums.size());
        assertEquals("Save all photos", title(albums, 2));

        Settings.POST_MENU_PHOTO_SAVE.save(false);
        assertEquals("Search photo alone", "Search photo", added(filled(PhotoMenuItemForTests.photoPost())));
        assertEquals("an album with only Search photo on got a row", 2, filled(album(3)).size());
        Settings.DOWNLOAD_PHOTOS.save(false);
        assertEquals("Save any photo off", 2, filled(PhotoMenuItemForTests.photoPost()).size());
        Settings.DOWNLOAD_PHOTOS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 2, filled(PhotoMenuItemForTests.photoPost()).size());
    }

    /** With Download first, Save photo stays above Search photo in either kind of menu. */
    @Test
    public void downloadFirstKeepsSavePhotoAboveSearchPhoto() {
        Settings.POST_MENU_PHOTO_SEARCH.save(true);
        Settings.POST_MENU_DOWNLOAD_FIRST.save(true);
        Menu androids = filled(PhotoMenuItemForTests.photoPost());
        assertEquals("Save photo", title(androids, 0));
        assertEquals("Search photo", title(androids, 1));
        assertEquals("Save video", title(androids, 2));

        Menu facebooks = VideoMenuItemForTests.facebooksSortedMenu();
        PhotoMenuItem.add(facebooks, new View(context), PhotoMenuItemForTests.photoPost(), VideoMenuItemForTests.ICON,
                ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
        assertEquals(4, facebooks.size());
        assertEquals("Save photo", title(facebooks, 0));
        assertEquals("Search photo", title(facebooks, 1));
        assertEquals("Save video", title(facebooks, 2));
    }

    /** A tap on Search photo starts the search, here refused at the fetch, and says so. */
    @Test
    public void searchPhotoTakesTheTap() throws InterruptedException {
        Settings.POST_MENU_PHOTO_SEARCH.save(true);
        Settings.POST_MENU_PHOTO_SAVE.save(false);
        Menu menu = filled(PhotoMenuItemForTests.photoPost());
        MenuItem item = menu.getItem(2);
        assertEquals("Search photo", String.valueOf(item.getTitle()));
        ShadowToast.reset();
        assertTrue("the tap wasn't taken", menu.performIdentifierAction(item.getItemId(), 0));
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (ShadowToast.getTextOfLatestToast() == null) {
            assertTrue("the search never answered", System.nanoTime() < deadline);
            Thread.sleep(10);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertEquals("Couldn't get this photo. Try again in a moment.", ShadowToast.getTextOfLatestToast());
        assertEquals("the search went through a save", 0, saved.size());
    }

    @Test
    public void theMenuItemTakesTheTap() {
        Menu menu = filled(PhotoMenuItemForTests.photoPost());
        MenuItem item = menu.getItem(menu.size() - 1);
        // Switched off after the menu opened, the tap is taken and starts nothing, so no save
        // outlives the test. aTapSavesEachPhotoInOrder covers the saves.
        Settings.POST_MENU_PHOTO_SAVE.save(false);
        assertTrue("the tap wasn't taken", menu.performIdentifierAction(item.getItemId(), 0));
        assertEquals("a tap after the switch went off saved", 0, saved.size());
    }
}
