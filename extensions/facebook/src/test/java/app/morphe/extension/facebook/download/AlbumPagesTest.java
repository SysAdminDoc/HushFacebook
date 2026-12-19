/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;

import com.facebook.base.activity.FbFragmentActivity;
import com.facebook.graphql.model.GraphQLMedia;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphql.model.GraphQLStoryAttachment;
import com.facebook.graphservice.tree.TreeJNI;
import com.facebook.photos.mediafetcher.query.MediaFetcherConstructionRuleHelper;
import com.facebook.photos.mediafetcher.query.SetTokenMediaQuery;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.download.AlbumPages.End;
import app.morphe.extension.facebook.download.AlbumPages.Page;
import app.morphe.extension.facebook.download.AlbumPages.Pager;
import app.morphe.extension.facebook.download.AlbumPages.Result;
import app.morphe.extension.facebook.download.PhotoMenuItem.Album;
import app.morphe.extension.facebook.download.PhotoMenuItem.Photo;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The rest of a big album (#702): the photos Facebook didn't send with the post, paged through its
 * own media set query after a tap, each photo once, stopping at the album's count, an empty or last
 * page, a failed page, Facebook leaving the screen, or ten pages.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AlbumPagesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String ATTACHMENTS = VideoMenuItemForTests.ATTACHMENTS;
    private static final String MEDIA = VideoMenuItemForTests.MEDIA;
    private static final String ATTACHED_STORY = VideoMenuItemForTests.ATTACHED_STORY;
    private static final String SUBATTACHMENTS = PhotoMenuItemForTests.SUBATTACHMENTS;
    private static final BooleanSupplier IN_FRONT = () -> false;

    private final List<PostDetails> saved = Collections.synchronizedList(new ArrayList<>());
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Settings.DOWNLOAD_PHOTOS.save(true);
        Settings.POST_MENU_PHOTO_SAVE.save(true);
        MediaFetcherConstructionRuleHelper.asked = 0;
        // Every Meta name answers a private address, so a save that starts is refused before a
        // socket opens.
        MediaDownload.policyForTests = new MediaUrlPolicy(host -> new InetAddress[] { InetAddress.getByName("10.9.8.7") });
        MediaDownload.detailsForTests = saved::add;
        ShadowToast.reset();
    }

    @After
    public void tearDown() throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (MediaDownload.savesInFlight() > 0) {
            assertTrue("a save never finished", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
        AlbumPages.pagerForTests = null;
        AlbumPages.backgroundedForTests = null;
        AlbumPages.runnerForTests = null;
        AlbumPages.filledForTests = false;
        MediaDownload.policyForTests = null;
        MediaDownload.detailsForTests = null;
        PauseForTests.resume();
        Settings.DOWNLOAD_PHOTOS.resetToDefault();
        Settings.POST_MENU_PHOTO_SAVE.resetToDefault();
    }

    // ---------------------------------------------------------------- the paging loop

    private static Photo photo(int number) {
        return new Photo("id" + number, PhotoMenuItemForTests.image(number), null);
    }

    private static List<Photo> photos(int from, int to) {
        List<Photo> each = new ArrayList<>();
        for (int i = from; i <= to; i++) each.add(photo(i));
        return each;
    }

    private static Page page(List<Photo> photos, String cursor, boolean more) {
        return new Page(photos, photos.size(), cursor, more);
    }

    private static List<String> ids(Result result) {
        List<String> ids = new ArrayList<>();
        for (Photo photo : result.photos) ids.add(photo.id);
        return ids;
    }

    /** Answers its pages in turn and notes the cursor each ask came with; null after the last. */
    private static final class Script implements Pager {
        final List<Page> pages;
        final List<String> cursors = new ArrayList<>();

        Script(Page... pages) {
            this.pages = Arrays.asList(pages);
        }

        @Override
        public Page page(String cursor) {
            cursors.add(cursor);
            return cursors.size() <= pages.size() ? pages.get(cursors.size() - 1) : null;
        }
    }

    @Test
    public void pagingStopsOnceTheAlbumsCountIsFound() {
        Script pager = new Script(page(photos(4, 6), "c1", true), page(photos(7, 9), "c2", true),
                page(photos(10, 12), "c3", true));
        Result result = AlbumPages.collect(photos(1, 3), 8, pager, IN_FRONT);
        assertEquals(End.COUNT, result.end);
        assertEquals(Arrays.asList("id1", "id2", "id3", "id4", "id5", "id6", "id7", "id8"), ids(result));
        assertEquals("the first page asks from the start, the next after its cursor", Arrays.asList(null, "c1"),
                pager.cursors);
        assertEquals(2, result.pages);
    }

    @Test
    public void pagingStopsOnAnEmptyPage() {
        Script pager = new Script(page(photos(4, 5), "c1", true), page(Collections.emptyList(), "c2", true),
                page(photos(6, 9), "c3", true));
        Result result = AlbumPages.collect(photos(1, 3), 10, pager, IN_FRONT);
        assertEquals(End.EMPTY, result.end);
        assertEquals(5, result.photos.size());
        assertEquals("no page after the empty one", 2, pager.cursors.size());
    }

    @Test
    public void pagingStopsWhenFacebookSaysThereIsNoNextPage() {
        Result last = AlbumPages.collect(photos(1, 3), 10, new Script(page(photos(4, 5), "c1", false),
                page(photos(6, 9), "c2", true)), IN_FRONT);
        assertEquals(End.LAST, last.end);
        assertEquals(5, last.photos.size());

        Result noCursor = AlbumPages.collect(photos(1, 3), 10, new Script(page(photos(4, 5), null, true),
                page(photos(6, 9), "c2", true)), IN_FRONT);
        assertEquals("a page with no cursor can't be followed", End.LAST, noCursor.end);
        assertEquals(1, noCursor.pages);
    }

    @Test
    public void pagingStopsAtTenPages() {
        AtomicInteger asked = new AtomicInteger();
        Pager endless = cursor -> {
            int n = asked.incrementAndGet();
            return page(Collections.singletonList(photo(100 + n)), "c" + n, true);
        };
        Result result = AlbumPages.collect(photos(1, 1), PhotoMenuItem.MAX_PHOTOS, endless, IN_FRONT);
        assertEquals(End.PAGES, result.end);
        assertEquals(AlbumPages.MAX_PAGES, asked.get());
        assertEquals(AlbumPages.MAX_PAGES, result.pages);
        assertEquals(1 + AlbumPages.MAX_PAGES, result.photos.size());
    }

    /** A page that sends the post's photos again, or one photo twice, saves each once. */
    @Test
    public void aPhotoSentAgainIsSavedOnce() {
        Photo sameIdOtherAddress = new Photo("id4", PhotoMenuItemForTests.image(44), null);
        Photo noIdSameAddress = new Photo(null, PhotoMenuItemForTests.image(1), null);
        Script pager = new Script(page(photos(2, 4), "c1", true),
                page(Arrays.asList(sameIdOtherAddress, noIdSameAddress, photo(5), photo(5)), "c2", true),
                page(Collections.emptyList(), null, false));
        Result result = AlbumPages.collect(photos(1, 3), 9, pager, IN_FRONT);
        assertEquals(Arrays.asList("id1", "id2", "id3", "id4", "id5"), ids(result));
        assertEquals(End.EMPTY, result.end);
    }

    @Test
    public void aFailedPageOrFacebookLeavingTheScreenStopsThePaging() {
        Result thrown = AlbumPages.collect(photos(1, 3), 6, cursor -> {
            throw new IllegalStateException("no page");
        }, IN_FRONT);
        assertEquals(End.FAILED, thrown.end);
        assertEquals("the post's own photos are still saved", 3, thrown.photos.size());

        Result none = AlbumPages.collect(photos(1, 3), 6, new Script(), IN_FRONT);
        assertEquals(End.FAILED, none.end);

        Script never = new Script(page(photos(4, 6), "c1", true));
        Result away = AlbumPages.collect(photos(1, 3), 6, never, () -> true);
        assertEquals(End.BACKGROUNDED, away.end);
        assertTrue("a page was asked for with Facebook off the screen", never.cursors.isEmpty());

        AtomicInteger checks = new AtomicInteger();
        Script once = new Script(page(photos(4, 5), "c1", true), page(photos(6, 6), "c2", true));
        Result leftAfterOne = AlbumPages.collect(photos(1, 3), 6, once, () -> checks.incrementAndGet() > 1);
        assertEquals(End.BACKGROUNDED, leftAfterOne.end);
        assertEquals(1, once.cursors.size());
        assertEquals(5, leftAfterOne.photos.size());
    }

    // ---------------------------------------------------------------- Facebook's query

    /** A page of the media set as Facebook's client answers it: the photos, and its page info. */
    private static TreeJNI answer(int from, int to, String cursor, boolean more) {
        List<GraphQLMedia> media = new ArrayList<>();
        for (int i = from; i <= to; i++) media.add(PhotoMenuItemForTests.photo(i));
        TreeJNI info = new TreeJNI("PageInfo").holding("has_next_page", more);
        if (cursor != null) info.with("end_cursor", cursor);
        return new TreeJNI("MediaSetMediaConnection").with("media", media).with("page_info", info);
    }

    /** The NASA post on the S22: 12 photos listed, an album target counting 24, and a media set token. */
    private static GraphQLStory bigAlbum(String token) {
        GraphQLStoryAttachment[] each = new GraphQLStoryAttachment[12];
        for (int i = 0; i < 12; i++) each[i] = new GraphQLStoryAttachment(PhotoMenuItemForTests.photo(i + 1));
        GraphQLStoryAttachment attachment = new GraphQLStoryAttachment(null, each);
        attachment.with("target", new TreeJNI("Album").with("media", new TreeJNI("MediaSetMediaConnection").number("count", 24)));
        if (token != null) attachment.with("media_reference_token", token);
        return new GraphQLStory(null, attachment);
    }

    private static Album albumOf(GraphQLStory story) {
        return (Album) PhotoMenuItem.photosOf(story, ATTACHMENTS, MEDIA, ATTACHED_STORY, SUBATTACHMENTS);
    }

    /**
     * Facebook's client, answering the first of [pages] for no cursor and the one after cursor
     * "cN" for "cN", and noting each request and session.
     */
    private static final class Client {
        final List<TreeJNI> pages;
        final List<SetTokenMediaQuery.Request> requests = Collections.synchronizedList(new ArrayList<>());
        final List<Object> sessions = Collections.synchronizedList(new ArrayList<>());

        Client(TreeJNI... pages) {
            this.pages = Arrays.asList(pages);
        }

        Object run(Object request, Object session) {
            SetTokenMediaQuery.Request asked = (SetTokenMediaQuery.Request) request;
            requests.add(asked);
            sessions.add(session);
            int at = asked.after == null ? 0 : Integer.parseInt(asked.after.substring(1));
            return CompletableFuture.completedFuture(new com.facebook.graphql.executor.GraphQLResult(
                    at < pages.size() ? pages.get(at) : answer(0, -1, null, false)));
        }
    }

    @Test
    public void facebooksOwnQueryIsAskedForThePhotosAfterTheLastListedOne() throws Exception {
        Album album = albumOf(bigAlbum("set-token"));
        assertEquals(12, album.size());
        assertEquals(12, album.notSent);
        assertEquals("the album pages from its last listed photo", "1000000000000012", album.lastListedId);
        FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
        Client client = new Client(answer(13, 18, "c1", true), answer(19, 24, null, false));
        AlbumPages.filledForTests = true;
        AlbumPages.runnerForTests = client::run;

        Pager pager = AlbumPages.pagerFor(album, screen);
        assertNotNull("the album's pages weren't reachable", pager);
        assertFalse("the viewer's rule was asked for every kind of media", MediaFetcherConstructionRuleHelper.askedForAll);

        Page first = pager.page(null);
        SetTokenMediaQuery.Request asked = client.requests.get(0);
        assertEquals("set-token", asked.nodeId);
        assertEquals("PHOTO", asked.mediaType);
        assertNull("the first page asks from the start", asked.after);
        assertEquals(AlbumPages.PAGE_SIZE, asked.first);
        assertEquals("the viewer opens on the last listed photo", "1000000000000012", asked.findAndAfter);
        assertSame("the query is the screen's session's", screen.session, asked.session);
        assertSame(screen.session, client.sessions.get(0));
        assertEquals(6, first.media);
        assertEquals(6, first.photos.size());
        assertEquals(PhotoMenuItemForTests.image(13), first.photos.get(0).url);
        assertEquals("1000000000000013", first.photos.get(0).id);
        assertEquals("c1", first.cursor);
        assertTrue(first.more);

        Page second = pager.page("c1");
        assertEquals("c1", client.requests.get(1).after);
        assertNull(second.cursor);
        assertFalse(second.more);

        Result result = AlbumPages.collect(album, 24, pager, IN_FRONT);
        assertEquals(End.COUNT, result.end);
        assertEquals(24, result.photos.size());
        assertEquals(PhotoMenuItemForTests.image(24), result.photos.get(23).url);
    }

    @Test
    public void nothingIsAskedWhereTheQueryCantBeReached() throws Exception {
        FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
        Client client = new Client(answer(13, 24, null, false));
        AlbumPages.runnerForTests = client::run;

        assertNull("an unpatched build asked for a page", AlbumPages.pagerFor(albumOf(bigAlbum("set-token")), screen));
        assertEquals(0, MediaFetcherConstructionRuleHelper.asked);

        AlbumPages.filledForTests = true;
        assertNull("an album with no media set token is paged by ids, which this doesn't ask",
                AlbumPages.pagerFor(albumOf(bigAlbum(null)), screen));
        assertNull("an album that sent every photo has nothing to page",
                AlbumPages.pagerFor(new Album(), screen));
        assertTrue(client.requests.isEmpty());

        AlbumPages.runnerForTests = (request, session) -> null;
        Pager unanswered = AlbumPages.pagerFor(albumOf(bigAlbum("set-token")), screen);
        assertNotNull(unanswered);
        assertThrows("a client answering no future made a page", IllegalStateException.class, () -> unanswered.page(null));
    }

    // ---------------------------------------------------------------- the tap

    private static void waitFor(BooleanSupplier done, String what) throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!done.getAsBoolean()) {
            assertTrue(what, System.nanoTime() < deadline);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /** #702: Download on the NASA post fetches the 12 photos Facebook didn't send and saves all 24. */
    @Test
    public void aTapOnABigAlbumSavesEveryPhoto() throws InterruptedException {
        FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
        Client client = new Client(answer(13, 24, null, false));
        AlbumPages.filledForTests = true;
        AlbumPages.runnerForTests = client::run;
        AlbumPages.backgroundedForTests = IN_FRONT;

        Thread paging = PhotoMenuItem.tap(screen, albumOf(bigAlbum("set-token")));
        assertNotNull("the saves didn't start", paging);
        assertTrue("the paging ran on the thread that draws the app", paging != Looper.getMainLooper().getThread());
        paging.join(20_000);
        waitFor(() -> saved.size() == 24, "each of the 24 photos didn't reach the downloader");
        assertTrue("the start didn't say how many it saves", ShadowToast.showedToast("Saving 24 photos..."));
        assertFalse("a whole album said the rest are in the album",
                ShadowToast.showedToast("Saving 24 photos. Open the album for the other 0."));
        assertEquals(1, client.requests.size());
    }

    /** #702: when the pages stop early, the saves take what came and say the rest are in the album. */
    @Test
    public void pagesThatStopEarlySayTheRestAreInTheAlbum() throws InterruptedException {
        FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
        Client client = new Client(answer(13, 18, "c1", true), answer(0, -1, "c2", true));
        AlbumPages.filledForTests = true;
        AlbumPages.runnerForTests = client::run;
        AlbumPages.backgroundedForTests = IN_FRONT;

        Thread paging = PhotoMenuItem.tap(screen, albumOf(bigAlbum("set-token")));
        assertNotNull(paging);
        paging.join(20_000);
        waitFor(() -> saved.size() == 18, "the 18 photos found didn't reach the downloader");
        assertTrue(ShadowToast.showedToast("Saving 24 photos..."));
        assertTrue("the early stop wasn't said", ShadowToast.showedToast("Saving 18 photos. Open the album for the other 6."));
        assertEquals("an empty page ends the paging", 2, client.requests.size());
    }

    /**
     * #702: a post's 24 photos say once that they're saving, once why the first one failed, and
     * then how many were saved. Two toasts per photo outran the five Android keeps for an app, so
     * the count at the end never showed.
     */
    @Test
    public void aBatchOfPhotosSaysItsStartOneFailureAndItsCount() throws InterruptedException {
        FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
        List<Photo> photos = new ArrayList<>();
        for (int i = 1; i <= 24; i++) photos.add(new Photo(PhotoMenuItemForTests.image(i), PostDetails.NONE));

        Thread saves = PhotoMenuItem.tap(screen, photos);
        assertNotNull("the saves didn't start", saves);
        saves.join(20_000);
        waitFor(() -> saved.size() == 24 && MediaDownload.savesInFlight() == 0, "the 24 photos didn't all end");
        assertEquals("the count didn't come last", "Photos saved: 0 of 24.", ShadowToast.getTextOfLatestToast());
        assertTrue("the start didn't say how many it saves", ShadowToast.showedToast("Saving 24 photos..."));
        assertFalse("a photo said it was saving on its own", ShadowToast.showedToast("Saving...")
                || ShadowToast.showedToast("Saving... Cancel it in Hushfacebook Downloads."));
        assertEquals("more toasts than the start, one failure and the count", 3, ShadowToast.shownToastCount());
    }

    /** #702: a batch whose photos all save ends on the count alone, after the start. */
    @Test
    public void aBatchOfPhotosThatAllSaveSaysItsStartAndItsCount() throws InterruptedException {
        MediaDownload.photoJobsForTests = url -> (writer, progress) -> Downloader.Result.ok("image/jpeg");
        try {
            FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
            List<Photo> photos = new ArrayList<>();
            for (int i = 1; i <= 24; i++) photos.add(new Photo(PhotoMenuItemForTests.image(i), PostDetails.NONE));

            Thread saves = PhotoMenuItem.tap(screen, photos);
            assertNotNull("the saves didn't start", saves);
            saves.join(20_000);
            waitFor(() -> saved.size() == 24 && MediaDownload.savesInFlight() == 0, "the 24 photos didn't all end");
            assertEquals("the count didn't come last", "Photos saved: 24.", ShadowToast.getTextOfLatestToast());
            assertTrue(ShadowToast.showedToast("Saving 24 photos..."));
            assertEquals("a photo toasted on its own", 2, ShadowToast.shownToastCount());
        } finally {
            MediaDownload.photoJobsForTests = null;
        }
    }

    @Test
    public void aSuccessfulBatchHonorsQuietSaves() throws InterruptedException {
        Settings.DOWNLOAD_QUIET.save(true);
        MediaDownload.photoJobsForTests = url -> (writer, progress) -> Downloader.Result.ok("image/jpeg");
        try {
            FbFragmentActivity screen = Robolectric.buildActivity(FbFragmentActivity.class).setup().get();
            Thread saves = PhotoMenuItem.tap(screen, photos(1, 3));
            assertNotNull(saves);
            saves.join(20_000);
            waitFor(() -> saved.size() == 3 && MediaDownload.savesInFlight() == 0, "the 3 photos didn't all end");
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, ShadowToast.shownToastCount());
        } finally {
            Settings.DOWNLOAD_QUIET.resetToDefault();
            MediaDownload.photoJobsForTests = null;
        }
    }

    /** A single photo isn't a batch: it says it's saving and where it went, as before. */
    @Test
    public void aSinglePhotoStillSpeaksForItself() throws InterruptedException {
        Thread saves = MediaDownload.savePhotos(context, Collections.singletonList(PhotoMenuItemForTests.image(1)),
                Collections.singletonList(PostDetails.NONE));
        assertNotNull(saves);
        saves.join(20_000);
        waitFor(() -> saved.size() == 1 && MediaDownload.savesInFlight() == 0, "the photo didn't end");
        assertTrue("the photo didn't say it was saving", ShadowToast.showedToast("Saving...")
                || ShadowToast.showedToast("Saving... Cancel it in Hushfacebook Downloads."));
        assertFalse("a single photo said a batch's count", ShadowToast.getTextOfLatestToast().startsWith("Photos saved"));
        assertEquals(2, ShadowToast.shownToastCount());
    }

    /** The end of an album's saves goes in the report, and the batch's own end says the count. */
    @Test
    public void theEndSaysHowManyPhotosWereSaved() throws InterruptedException {
        AlbumPages.savesEnded(23, 24);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the report's note toasted", 0, ShadowToast.shownToastCount());

        // Every save here is refused, and the chain still reports its count once, when the last ends.
        CountDownLatch ended = new CountDownLatch(1);
        AtomicInteger count = new AtomicInteger(-1);
        AtomicInteger calls = new AtomicInteger();
        Thread chain = MediaDownload.savePhotos(context,
                Arrays.asList(PhotoMenuItemForTests.image(1), PhotoMenuItemForTests.image(2)),
                Arrays.asList(PostDetails.NONE, PostDetails.NONE), saves -> {
                    calls.incrementAndGet();
                    count.set(saves);
                    ended.countDown();
                });
        assertNotNull(chain);
        assertTrue("the chain never reported its count", ended.await(20, TimeUnit.SECONDS));
        chain.join(20_000);
        assertEquals(0, count.get());
        assertEquals(1, calls.get());
        assertEquals(2, saved.size());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Photos saved: 0 of 2.", ShadowToast.getTextOfLatestToast());
    }
}
