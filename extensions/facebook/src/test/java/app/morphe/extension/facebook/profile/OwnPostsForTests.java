/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import java.util.Collections;

/** Hands Delete your posts' timeline hook stories shaped like Facebook's. */
public final class OwnPostsForTests {
    /** The signed-in account the tests use. */
    public static final String YOU = "100001";

    private OwnPostsForTests() {
    }

    /** A story by [actor] with its ids, words and posted time, as the timeline component draws it. */
    public static GraphQLStory story(String actor, String id, String legacyId, String words, long postedSeconds) {
        GraphQLStory story = new GraphQLStory();
        story.with("actors", Collections.singletonList(new TreeJNI().with("id", actor)));
        if (id != null) story.with("id", id);
        if (legacyId != null) story.with("legacy_api_story_id", legacyId);
        if (words != null) story.with("message", new TreeJNI().with("text", words));
        if (postedSeconds > 0) story.with("creation_time", postedSeconds);
        return story;
    }

    /** [story] with the icon Facebook gives a post seen by [icon]. */
    static GraphQLStory seenBy(GraphQLStory story, String icon) {
        story.with("privacy_scope", new TreeJNI().with("icon_image", new TreeJNI().with("name", icon)));
        return story;
    }

    /** Whether the hook, with its switch as it is, keeps a post of yours for the list. */
    public static boolean keepsAPost() {
        OwnPosts.clear();
        OwnPosts.sawWith(story(YOU, "s1", "l1", "hello", 1_700_000_000L), OwnPosts.PATCHED, YOU);
        boolean kept = OwnPosts.kept().size() == 1;
        OwnPosts.clear();
        return kept;
    }
}
