/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.facebook.api.feed.method.DeleteStoryMethod;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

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
}
