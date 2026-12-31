/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Parcel;
import android.os.Parcelable;

import com.facebook.api.feed.method.DeleteStoryMethod;
import com.facebook.auth.usersession.FbUserSession;
import com.facebook.graphql.model.GraphQLActor;
import com.facebook.graphql.model.GraphQLComment;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Delete your posts' list (#635): with the switch on, each post of yours your profile's timeline
 * draws is kept, as a post or a share, newest first. Someone else's post on your timeline, a post
 * without the ids Facebook's delete needs, or anything that isn't a story is never kept. Off or
 * paused, nothing is. The timeline row is drawn as it came either way. A delete sends Facebook's own
 * parameters, the ones its post menu sends.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class OwnPostsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String YOU = OwnPostsForTests.YOU;

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.DELETE_OWN_POSTS.resetToDefault();
        OwnPosts.clear();
        HookStatus.clear();
    }

    private static void see(Object unit) {
        OwnPosts.sawWith(unit, OwnPosts.PATCHED, YOU);
    }

    /** Off, which is how it ships, nothing is kept and the row is drawn. */
    @Test
    public void offNothingIsKept() {
        assertFalse(Settings.DELETE_OWN_POSTS.defaultValue);
        GraphQLStory mine = OwnPostsForTests.story(YOU, "s1", "l1", "hello", 1_700_000_000L);

        assertFalse(OwnPosts.saw(mine));
        see(mine);
        assertTrue(OwnPosts.kept().isEmpty());
    }

    /** On, your posts and shares are kept, newest first; other people's posts and incomplete ones aren't. */
    @Test
    public void onOnlyYourPostsAreKept() {
        Settings.DELETE_OWN_POSTS.save(true);
        GraphQLStory older = OwnPostsForTests.story(YOU, "s1", "l1", "first post", 1_600_000_000L);
        GraphQLStory share = OwnPostsForTests.story(YOU, "s2", "l2", null, 1_700_000_000L);
        share.with("attached_story", new GraphQLStory());
        GraphQLStory theirs = OwnPostsForTests.story("200002", "s3", "l3", "on your wall", 1_650_000_000L);
        GraphQLStory noLegacyId = OwnPostsForTests.story(YOU, "s4", null, "half read", 1_650_000_000L);
        GraphQLStory noActors = new GraphQLStory();
        noActors.with("id", "s5").with("legacy_api_story_id", "l5");

        for (Object unit : Arrays.asList(older, share, theirs, noLegacyId, noActors, new TreeJNI(), new Object(), null)) {
            assertFalse("the row is drawn as it came", OwnPosts.saw(unit));
            see(unit);
        }
        see(older);

        List<Item> kept = OwnPosts.kept();
        assertEquals(2, kept.size());
        assertEquals("s2", kept.get(0).id);
        assertEquals("l2", kept.get(0).legacyId);
        assertEquals(Kind.SHARE, kept.get(0).kind);
        assertEquals("", kept.get(0).preview);
        assertEquals("s1", kept.get(1).id);
        assertEquals(Kind.POST, kept.get(1).kind);
        assertEquals("first post", kept.get(1).preview);
        assertEquals(1_600_000_000L, kept.get(1).postedSeconds);
    }

    /** Paused, the switch reads off and nothing is kept. */
    @Test
    public void pausedNothingIsKept() {
        Settings.DELETE_OWN_POSTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);

        assertFalse(OwnPostsForTests.keepsAPost());
    }

    /** A post's words show on one line, cut at 120 characters. */
    @Test
    public void switchingAccountsClearsThePreviousListBeforeTheNewAccountPosts() {
        Settings.DELETE_OWN_POSTS.save(true);
        see(OwnPostsForTests.story(YOU, "s1", "l1", "private", 1_600_000_000L));
        assertEquals(1, OwnPosts.kept().size());
        OwnPosts.sawWith(OwnPostsForTests.story(YOU, "s1", "l1", "private", 1_600_000_000L),
                OwnPosts.PATCHED, "200002");
        assertTrue(OwnPosts.kept().isEmpty());
        OwnPosts.sawWith(OwnPostsForTests.story("200002", "s2", "l2", "new", 1_600_000_000L),
                OwnPosts.PATCHED, "200002");
        assertEquals("s2", OwnPosts.kept().get(0).id);
    }

    @Test
    public void aPostReadAcrossAnAccountChangeIsDiscarded() {
        Settings.DELETE_OWN_POSTS.save(true);
        OwnPosts.sawWith(OwnPostsForTests.story(YOU, "s1", "l1", "old", 1_600_000_000L), (unit, you) -> {
            OwnPosts.sawWith(OwnPostsForTests.story("200002", "s2", "l2", "new", 1_600_000_000L),
                    OwnPosts.PATCHED, "200002");
            return OwnPosts.readStory(unit, you);
        }, YOU);
        assertEquals(1, OwnPosts.kept().size());
        assertEquals("s2", OwnPosts.kept().get(0).id);
    }

    @Test
    public void thePreviewIsOneShortLine() {
        assertEquals("", OwnPosts.preview(null));
        assertEquals("two lines", OwnPosts.preview("  two\n\nlines "));
        StringBuilder longWords = new StringBuilder();
        for (int at = 0; at < 30; at++) longWords.append("word ");
        String preview = OwnPosts.preview(longWords.toString());
        assertTrue(preview, preview.endsWith("..."));
        assertTrue(preview, preview.length() <= OwnPosts.PREVIEW_CHARS + 3);
    }

    /** The list keeps the latest seen once over its limit, dropping the first seen. */
    @Test
    public void theListHasALimit() {
        for (int at = 0; at < OwnPosts.MAX_KEPT + 5; at++) {
            OwnPosts.keep(new Item("s" + at, "l" + at, Kind.POST, 1_000L + at, ""));
        }

        List<Item> kept = OwnPosts.kept();
        assertEquals(OwnPosts.MAX_KEPT, kept.size());
        assertEquals("s" + (OwnPosts.MAX_KEPT + 4), kept.get(0).id);
        assertFalse(kept.stream().anyMatch(item -> item.id.equals("s0")));
    }

    /** The delete sends what Facebook's post menu sends: the legacy id, the id, and off the server too. */
    @Test
    public void theDeleteSendsThePostMenusParameters() throws Exception {
        Object params = OwnPosts.params("legacy7", "story7");

        DeleteStoryMethod.Params read = (DeleteStoryMethod.Params) params;
        assertEquals("legacy7", read.legacyApiPostId);
        assertEquals("story7", read.storyId);
        assertEquals("LOCAL_AND_SERVER", read.deleteMode);
    }

    /** A build the patch didn't fill deletes nothing and says it can't. */
    @Test
    public void anUnpatchedBuildDeletesNothing() throws Exception {
        assertFalse(OwnPosts.canDelete());
        assertFalse(OwnPosts.deleteNow(new Item("s1", "l1", Kind.POST, 1L, "")));
        assertFalse(OwnPosts.deleteNow(new Item("c1", null, Kind.COMMENT, 1L, "")));
    }

    private enum StoryMode { ACTIVE, ARCHIVED, HIGHLIGHTED }
    private interface MenuClick { void open(MenuRow item); }
    private static final class MenuRow { }
    private static final class StoryClick implements MenuClick {
        MenuRow opened;
        int count;
        @Override public void open(MenuRow item) { opened = item; count++; }
    }

    private static final class Archive {
        final StoryClick click = new StoryClick();
        final MenuRow row = new MenuRow();
        final Object card = new Object();
        final GraphQLStory model = OwnPostsForTests.story(YOU, "story", null, "archive", 1_700_000_000L);
        final List<Object> cards = Arrays.asList(card);
        StoryMode mode = StoryMode.ARCHIVED;
        String owner = YOU;
        Session session = new Session(YOU);
        Object viewer = new Object();
        Activity host;

        Archive(Activity host) { this.host = host; }

        Object offer() throws Exception {
            return OwnArchivedStories.offer(click, row, YOU, () ->
                    OwnArchivedStories.snapshot(mode, session, this, card, host, owner, model, viewer));
        }

        List<Item> list() {
            return OwnArchivedStories.items(host, YOU);
        }

        boolean review(Item item, String account) throws Exception {
            return OwnArchivedStories.review(item, account, host);
        }
    }

    @Test
    public void onlyAnArchivedCardInMyOwnBucketAndSessionCanAppear() throws Exception {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive story = new Archive(window.get());
            assertNull(story.offer());
            Settings.DELETE_OWN_POSTS.save(true);
            for (StoryMode mode : Arrays.asList(StoryMode.ACTIVE, StoryMode.HIGHLIGHTED)) {
                story.mode = mode;
                assertNull(story.offer());
            }
            story.mode = StoryMode.ARCHIVED;
            story.owner = "200002";
            assertNull(story.offer());
            story.owner = YOU;
            story.session = new Session("200002");
            assertNull(story.offer());
            story.session = new Session(YOU);
            story.cards.set(0, new Object());
            assertNull(story.offer());
            story.cards.set(0, story.card);
            story.owner = null;
            assertNull(story.offer());
            story.owner = YOU;
            story.model.with("actors", Arrays.asList(new GraphQLActor("200002", "Someone")));
            assertNull(story.offer());
            story.model.with("actors", Arrays.asList(new GraphQLActor(YOU, "You")));
            story.model.with("creation_time", 0L);
            assertNull(story.offer());
            assertTrue(story.list().isEmpty());
            assertEquals(0, story.click.count);
        }
    }

    @Test
    public void onlyTheExactOriginalArchiveRowCanOpenOnePrompt() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive first = new Archive(window.get());
            Archive second = new Archive(window.get());
            second.session = first.session;
            second.viewer = first.viewer;
            second.model.with("id", "another");
            assertTrue(first.offer() instanceof MenuClick);
            Item stale = first.list().get(0);
            assertNotNull(first.offer());
            assertNotNull(second.offer());
            assertEquals(2, first.list().size());
            assertFalse(first.review(stale, YOU));
            Item selected = first.list().stream().filter(i -> "story".equals(i.id)).findFirst().get();
            assertEquals("ARCHIVE", selected.kind.name());
            assertEquals(1_700_000_000L, selected.postedSeconds);
            assertEquals(0, first.click.count);
            assertTrue(first.review(selected, YOU));
            assertFalse(first.review(selected, YOU));
            assertEquals(1, first.click.count);
            assertTrue(first.row == first.click.opened);
            assertEquals(0, second.click.count);
            assertEquals(1, second.list().size());
        }
    }

    @Test
    public void theArchiveListHidesExpiredRowsEvenBeforeReview() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive story = new Archive(window.get());
            assertNotNull(story.offer());
            Item item = story.list().get(0);
            Session expired = story.session;
            story.session = new Session(YOU);
            assertTrue(story.list().isEmpty());
            story.session = expired;
            assertFalse(story.review(item, YOU));
            assertNotNull(story.offer());
            Archive next = new Archive(window.get());
            next.viewer = story.viewer;
            next.session = story.session;
            next.model.with("id", "next");
            story.model.releasedTree();
            assertNotNull(next.offer());
            assertEquals(1, next.list().size());
            assertEquals("next", next.list().get(0).id);
            assertEquals(0, story.click.count);
        }
    }

    @Test
    public void aNewViewerInTheSameActivityDropsThePreviousArchiveSelection() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive first = new Archive(window.get());
            assertNotNull(first.offer());
            Item stale = first.list().get(0);
            Archive reopened = new Archive(window.get());
            reopened.session = first.session;
            reopened.model.with("id", "new");
            assertNotNull(reopened.offer());
            assertFalse(first.review(stale, YOU));
            assertEquals(0, first.click.count);
            assertEquals(1, reopened.list().size());
            assertTrue(reopened.review(reopened.list().get(0), YOU));
            assertEquals(1, reopened.click.count);
        }
    }

    @Test
    public void aNewSessionForTheSameAccountDropsEarlierArchiveMenus() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive first = new Archive(window.get());
            assertNotNull(first.offer());
            Item stale = first.list().get(0);
            Archive signedBackIn = new Archive(window.get());
            signedBackIn.viewer = first.viewer;
            signedBackIn.model.with("id", "new");
            assertNotNull(signedBackIn.offer());
            assertEquals(1, signedBackIn.list().size());
            assertFalse(first.review(stale, YOU));
            assertEquals(0, first.click.count);
            assertTrue(signedBackIn.review(signedBackIn.list().get(0), YOU));
        }
    }

    @Test
    public void archiveReviewRechecksViewerAndSessionBeforeOpeningFacebook() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive story = new Archive(window.get());
            assertNotNull(story.offer());
            Item stale = story.list().get(0);
            story.session = new Session(YOU);
            assertFalse(story.review(stale, YOU));
            assertNotNull(story.offer());
            stale = story.list().get(0);
            story.viewer = new Object();
            assertFalse(story.review(stale, YOU));
            story.viewer = null;
            assertNull(story.offer());
            assertEquals(0, story.click.count);
        }
    }

    @Test
    public void closingTheStoryViewerExpiresItsActionsWhileTheActivityStaysOpen() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive first = new Archive(window.get());
            assertNotNull(first.offer());
            Item stale = first.list().get(0);
            OwnArchivedStories.viewerClosed(first.viewer);
            assertFalse(first.review(stale, YOU));
            assertTrue(first.list().isEmpty());
            assertEquals(0, first.click.count);

            Archive reopened = new Archive(window.get());
            reopened.session = first.session;
            assertNotNull(reopened.offer());
            OwnArchivedStories.viewerClosed(first.viewer);
            assertTrue(reopened.review(reopened.list().get(0), YOU));
            assertEquals(1, reopened.click.count);
        }
    }

    @Test
    public void aStaleOrTransferredArchiveCallbackNeverOpens() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup();
             var other = Robolectric.buildActivity(Activity.class).setup()) {
            Archive story = new Archive(window.get());
            assertNotNull(story.offer());
            Item item = story.list().get(0);
            assertFalse(story.review(item, "200002"));
            assertNotNull(story.offer());
            item = story.list().get(0);
            story.host = other.get();
            assertFalse(story.review(item, YOU));
            story.host = window.get();
            assertNotNull(story.offer());
            item = story.list().get(0);
            story.owner = "200002";
            assertFalse(story.review(item, YOU));
            story.owner = YOU;
            assertNotNull(story.offer());
            item = story.list().get(0);
            story.model.with("id", "new");
            assertFalse(story.review(item, YOU));
            assertNotNull(story.offer());
            item = story.list().get(0);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse(story.review(item, YOU));
            assertNull(story.offer());
            assertEquals(0, story.click.count);
        }
    }

    @Test
    public void emptyReleasedAndFinishedArchivesHaveNoReviewAction() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Archive story = new Archive(window.get());
            assertTrue(story.list().isEmpty());
            assertNotNull(story.offer());
            Item item = story.list().get(0);
            story.model.releasedTree();
            assertFalse(story.review(item, YOU));
            assertFalse(story.model.readAfterRelease);
            Archive next = new Archive(window.get());
            assertNotNull(next.offer());
            Item other = next.list().get(0);
            window.get().finish();
            assertFalse(next.review(other, YOU));
            assertTrue(next.list().isEmpty());
            assertEquals(0, next.click.count);
        }
    }

    // ---------------------------------------------------------------- who can see it

    /** Facebook's answer to its audience save: the post in it, seen by [icon]. */
    private static TreeJNI answer(String icon) {
        TreeJNI answer = new TreeJNI();
        TreeJNI edit = new TreeJNI().with(0x385e4756, new TreeJNI()
                .with("node", OwnPostsForTests.seenBy(new GraphQLStory(), icon)));
        return answer.with("privacy_scope_edit", edit);
    }

    /** Stands in for Facebook's save: remembers what it was asked and gives [answer]. */
    private static final class Saves implements OwnPosts.AudienceSave {
        final List<String> asked = new ArrayList<>();
        Object session = new Session(YOU);
        Object answer;

        Saves(Object answer) { this.answer = answer; }

        @Override public Object session() { return session; }

        @Override public Object send(Object from, String id, String saved) {
            asked.add(id + " " + saved);
            FutureTask<Object> future = new FutureTask<>(() -> {
                if (answer instanceof Exception) throw (Exception) answer;
                return answer;
            });
            future.run();
            return future;
        }
    }

    private static Item seen(String id, String icon) {
        see(OwnPostsForTests.seenBy(OwnPostsForTests.story(YOU, id, "l" + id, "hello", 1_700_000_000L), icon));
        return OwnPosts.kept().stream().filter(item -> item.id.equals(id)).findFirst().get();
    }

    private static boolean change(Item item, PostAudience to, OwnPosts.AudienceSave save) throws Exception {
        return OwnPosts.changer(to, () -> true, save).delete(item);
    }

    /** A post says who sees it by its icon's name, and one without the icon says nothing. */
    @Test
    public void aPostKeepsWhoCanSeeIt() {
        Settings.DELETE_OWN_POSTS.save(true);
        assertEquals("everyone", seen("s1", "everyone").audience);
        see(OwnPostsForTests.story(YOU, "s2", "l2", "hello", 1_600_000_000L));
        assertNull(OwnPosts.kept().get(1).audience);
    }

    /** Facebook's save gets the post's id and the audience's name there, and the list shows the new one. */
    @Test
    public void aChangeAsksFacebookAndShowsInTheList() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        Item post = seen("s1", "everyone");
        Saves saves = new Saves(answer("only_me"));

        assertTrue(change(post, PostAudience.ONLY_ME, saves));
        assertEquals(Arrays.asList("s1 SELF"), saves.asked);
        Item now = OwnPosts.kept().get(0);
        assertEquals("only_me", now.audience);
        assertEquals("ls1", now.legacyId);
        assertEquals("hello", now.preview);

        saves.answer = answer("friends");
        assertTrue(change(now, PostAudience.FRIENDS, saves));
        assertEquals(Arrays.asList("s1 SELF", "s1 FRIENDS"), saves.asked);
        assertEquals("friends", OwnPosts.kept().get(0).audience);
    }

    /** No answer, a refusal, or an answer that names another audience or none: the post still shows what it was. */
    @Test
    public void aRefusedChangeLeavesThePostAsItWas() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        Item post = seen("s1", "everyone");

        assertFalse(change(post, PostAudience.ONLY_ME, new Saves(null)));
        assertFalse(change(post, PostAudience.ONLY_ME, new Saves(answer("everyone"))));
        assertFalse("a save the server turned down counted as done", change(post, PostAudience.ONLY_ME, new Saves(new TreeJNI())));
        assertThrows(ExecutionException.class,
                () -> change(post, PostAudience.ONLY_ME, new Saves(new IllegalStateException("no"))));
        assertSame(post, OwnPosts.kept().get(0));
    }

    /** Another account signed in, the switch off, or the list's approval gone: nothing is asked and the run ends. */
    @Test
    public void aChangeNeedsTheSameAccountTheSwitchAndYourYes() {
        Settings.DELETE_OWN_POSTS.save(true);
        Item post = seen("s1", "everyone");
        Saves saves = new Saves(answer("only_me"));

        assertThrows(CancellationException.class,
                () -> OwnPosts.changer(PostAudience.ONLY_ME, () -> false, saves).delete(post));
        saves.session = new Session("200002");
        assertThrows(CancellationException.class, () -> change(post, PostAudience.ONLY_ME, saves));
        saves.session = null;
        assertThrows(CancellationException.class, () -> change(post, PostAudience.ONLY_ME, saves));
        saves.session = new Session(YOU);
        Settings.DELETE_OWN_POSTS.save(false);
        assertThrows(CancellationException.class, () -> change(post, PostAudience.ONLY_ME, saves));
        assertTrue(saves.asked.isEmpty());
    }

    /** A save makes Facebook draw rows again: one that says the same is still the post you ticked. */
    @Test
    public void aPostDrawnAgainUnchangedIsStillTheOneYouTicked() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        Item post = seen("s1", "everyone");
        assertSame(post, seen("s1", "everyone"));
        assertTrue(change(post, PostAudience.ONLY_ME, new Saves(answer("only_me"))));

        Item changed = seen("s1", "friends");
        assertEquals("friends", changed.audience);
        Saves late = new Saves(answer("only_me"));
        assertThrows(CancellationException.class, () -> change(post, PostAudience.ONLY_ME, late));
        assertTrue("a post that changed since you read the list isn't touched", late.asked.isEmpty());
    }

    /** A build without Facebook's save says it can't, so the list has no button for it. */
    @Test
    public void anUnpatchedBuildChangesNothing() {
        assertFalse(OwnPosts.canChangeAudience());
        assertNull(OwnPosts.sendAudience(new Session(YOU), "s1", "SELF"));
    }

    /** Posts that have the audience, a group's or an event's, and comments are left out of a change. */
    @Test
    public void onlyPostsAChangeWouldChangeAreAsked() {
        Item mine = new Item("1", "a", Kind.POST, 1, "", "only_me");
        Item open = new Item("2", "b", Kind.SHARE, 1, "", "everyone");
        Item list = new Item("3", "c", Kind.POST, 1, "", "friends_except_acquaintances");
        Item silent = new Item("4", "d", Kind.POST, 1, "");
        List<Item> all = Arrays.asList(mine, open, list, silent, new Item("5", "e", Kind.POST, 1, "", "group"),
                new Item("6", "f", Kind.POST, 1, "", "event"), new Item("7", null, Kind.COMMENT, 1, "", "everyone"));

        assertEquals(Arrays.asList(open, list, silent), PostAudience.ONLY_ME.changes(all));
        assertEquals(Arrays.asList(mine, list, silent), PostAudience.PUBLIC.changes(all));
        assertEquals(Arrays.asList(mine, open, list, silent), PostAudience.FRIENDS.changes(all));
        assertEquals(PostAudience.PUBLIC, PostAudience.of("everyone"));
        assertNull(PostAudience.of("group"));
        assertNull(PostAudience.of(null));
    }

    private enum Option { DELETE, REMOVE, BLOCK }

    private static final class Session extends FbUserSession implements Parcelable {
        final String viewer;
        Session(String viewer) { this.viewer = viewer; }
        public int describeContents() { return 0; }
        public void writeToParcel(Parcel parcel, int flags) { parcel.writeString(viewer); }
    }

    private static final class Wrapper {
        final Object model;
        Wrapper(Object model) { this.model = model; }
    }

    // The DELETE callback holds an activity, a session and a wrapped comment. No menu text is read.
    private static final class Action {
        final Object context;
        final Object session;
        final Object wrapper;
        int prompts;
        Action(Activity activity, String viewer, GraphQLComment comment) {
            context = activity;
            session = new Session(viewer);
            wrapper = new Wrapper(comment);
        }
        public Object invoke() { prompts++; return null; }
    }

    private static Item capture(Option option, Action action) throws Exception {
        return (Item) Class.forName(OwnPosts.class.getPackage().getName() + ".OwnComments")
                .getDeclaredMethod("capture", Object.class, Object.class, String.class)
                .invoke(null, option, action, YOU);
    }

    private static boolean review(Item item, String viewer, Activity host) throws Exception {
        return (boolean) Class.forName(OwnPosts.class.getPackage().getName() + ".OwnComments")
                .getDeclaredMethod("review", Item.class, String.class, Activity.class)
                .invoke(null, item, viewer, host);
    }

    private static GraphQLComment comment(String actor) {
        GraphQLComment comment = new GraphQLComment(null);
        comment.with("id", "comment1");
        comment.with("author", new GraphQLActor(actor, "author"));
        comment.with("body", new TreeJNI().with("text", "my comment"));
        comment.with("creation_time", 1_600_000_000L);
        return comment;
    }

    @Test
    public void olderSheetRequiresMySessionMyCommentAndTheSameUnchangedWrapper() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity host = window.get();
            Class<?> owner = Class.forName(OwnPosts.class.getPackage().getName() + ".OwnComments");
            var sheet = owner.getDeclaredMethod("rememberSheet", Object.class, android.content.Context.class,
                    Object.class, Object.class, Object.class, Object.class, String.class);
            assertNull(sheet.invoke(null, new Object(), host, new Object(), new Session("200002"),
                    new Wrapper(comment(YOU)), new Object(), YOU));
            assertNull(sheet.invoke(null, new Object(), host, new Object(), new Session(YOU),
                    new Wrapper(comment("200002")), new Object(), YOU));
            GraphQLComment model = comment(YOU);
            Item item = (Item) sheet.invoke(null, new Object(), new android.content.ContextWrapper(host),
                    new Object(), new Session(YOU), new Wrapper(model), new Object(), YOU);
            assertNotNull(item);
            assertEquals("my comment", item.preview);
            assertFalse(review(item, "200002", host));
            model.with("body", new TreeJNI().with("text", "new text"));
            assertFalse(review(item, YOU, host));
            assertFalse(review(item, YOU, host));
        }
    }

    @Test
    public void onlyFacebooksOwnDeleteActionOnMyCommentCanOpenItsConfirmation() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            Action mine = new Action(activity, YOU, comment(YOU));
            assertNull(capture(Option.REMOVE, mine));
            assertNull(capture(Option.BLOCK, mine));
            assertNull(capture(Option.DELETE, new Action(activity, YOU, comment("200002"))));
            assertNull(capture(Option.DELETE, new Action(activity, "200002", comment(YOU))));
            Item item = capture(Option.DELETE, mine);
            assertNotNull(item);
            assertEquals(Kind.COMMENT, item.kind);
            assertEquals("my comment", item.preview);
            assertEquals(1_600_000_000L, item.postedSeconds);
            assertNull(item.legacyId);
            assertEquals(0, mine.prompts);
            assertTrue(review(item, YOU, activity));
            assertFalse(review(item, YOU, activity));
            assertEquals(1, mine.prompts);
        }
    }

    @Test
    public void aChangedAccountModelWindowOrSwitchInvalidatesTheCommentAction() throws Exception {
        Settings.DELETE_OWN_POSTS.save(true);
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            GraphQLComment model = comment(YOU);
            Action mine = new Action(activity, YOU, model);
            Item item = capture(Option.DELETE, mine);
            assertNotNull(item);
            assertFalse(review(item, "200002", activity));
            item = capture(Option.DELETE, mine);
            assertFalse(review(item, YOU, null));
            item = capture(Option.DELETE, mine);
            model.with("author", new GraphQLActor("200002", "someone else"));
            assertFalse(review(item, YOU, activity));
            model.with("author", new GraphQLActor(YOU, "author"));
            item = capture(Option.DELETE, mine);
            assertNotNull(item);
            Settings.DELETE_OWN_POSTS.save(false);
            assertFalse(review(item, YOU, activity));
            assertNull(capture(Option.DELETE, mine));
            Settings.DELETE_OWN_POSTS.save(true);
            item = capture(Option.DELETE, mine);
            model.released();
            assertFalse(review(item, YOU, activity));
            assertFalse(model.readAfterRelease);
            assertEquals(0, mine.prompts);
        }
    }
}
