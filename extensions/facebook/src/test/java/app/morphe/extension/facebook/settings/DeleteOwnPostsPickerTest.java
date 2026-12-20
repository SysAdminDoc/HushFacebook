/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;

/**
 * Your posts to delete (#635): Delete takes exactly the ticked posts the list shows at that
 * moment. A ticked post the filters now hide isn't taken, Select all ticks only what shows, and a
 * post Facebook deleted leaves the list and its tick with it.
 */
public class DeleteOwnPostsPickerTest {
    private static final long DAY = 86_400L;
    private static final long MONDAY = 1_797_120_000L;

    private final Item post = new Item("p1", "l1", Kind.POST, MONDAY + 3_600L, "a post");
    private final Item share = new Item("s1", "l2", Kind.SHARE, MONDAY + DAY + 3_600L, "");
    private final Item older = new Item("p2", "l3", Kind.POST, MONDAY - DAY, "older");

    private List<String> ids(List<Item> items) {
        String[] ids = new String[items.size()];
        for (int at = 0; at < ids.length; at++) ids[at] = items.get(at).id;
        return Arrays.asList(ids);
    }

    @Test
    public void archiveReviewIsLimitedToVisibleStoriesFromThatViewer() throws Exception {
        Kind archive = Kind.valueOf("ARCHIVE");
        Item a = new Item(post.id, null, archive, MONDAY, "first");
        Item b = new Item("b", null, archive, MONDAY + DAY, "second");
        Item comment = new Item(post.id, null, Kind.COMMENT, MONDAY, "comment");
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(
                Arrays.asList(post, share, comment, a, b));
        picker.selectAll(true);
        assertEquals(Arrays.asList(post, share), picker.reviewed());
        picker.getClass().getDeclaredMethod("archive").invoke(picker);
        assertTrue(picker.reviewed().isEmpty());
        picker.selectAll(true);
        assertEquals(Arrays.asList(a, b), picker.reviewed());
        picker.fromSeconds = MONDAY + DAY;
        assertEquals(Collections.singletonList(b), picker.reviewed());
        picker.replace(Arrays.asList(comment, share, a));
        assertTrue(picker.reviewed().isEmpty());
        picker.fromSeconds = 0;
        assertEquals(Collections.singletonList(a), picker.reviewed());
    }

    @Test
    public void commentsHaveTheirOwnDatedSelectionEvenWithARepeatedId() throws Exception {
        Item comment = new Item(post.id, null, Kind.COMMENT, MONDAY, "first comment");
        Item another = new Item("c2", null, Kind.COMMENT, MONDAY + DAY, "later");
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(
                Arrays.asList(post, share, comment, another));
        picker.selectAll(true);
        assertEquals(Arrays.asList(post, share), picker.reviewed());
        picker.getClass().getDeclaredMethod("comments", boolean.class).invoke(picker, true);
        assertTrue(picker.reviewed().isEmpty());
        assertEquals(Arrays.asList(comment, another), picker.shown());
        picker.untilSeconds = MONDAY + DAY;
        picker.selectAll(true);
        assertEquals(Collections.singletonList(comment), picker.reviewed());
        picker.getClass().getDeclaredMethod("comments", boolean.class).invoke(picker, false);
        assertTrue(picker.reviewed().isEmpty());
    }

    @Test
    public void aReplacementWithTheSameIdNeedsToBeReviewedAgain() {
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(post, share));
        picker.selectAll(true);
        Item replacement = new Item(post.id, "new", Kind.POST, MONDAY, "changed");
        picker.replace(Arrays.asList(replacement, share));
        assertEquals(Collections.singletonList(share), picker.reviewed());
        assertFalse(picker.isTicked(replacement));
    }

    @Test
    public void deleteTakesTheTickedPostsTheListShows() {
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(share, post, older));
        assertEquals(Collections.emptyList(), picker.reviewed());

        picker.tick(post, true);
        picker.tick(share, true);
        assertEquals(Arrays.asList("s1", "p1"), ids(picker.reviewed()));

        // Shared posts off: the ticked share no longer shows, so Delete doesn't take it.
        picker.shares = false;
        assertEquals(Collections.singletonList("p1"), ids(picker.reviewed()));
        picker.shares = true;
        assertEquals(Arrays.asList("s1", "p1"), ids(picker.reviewed()));

        // From Tuesday: the Monday post goes out of the list and out of what Delete takes.
        picker.fromSeconds = MONDAY + DAY;
        assertEquals(Collections.singletonList("s1"), ids(picker.reviewed()));
    }

    @Test
    public void selectAllTicksOnlyWhatShows() {
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(share, post, older));
        picker.posts = false;
        picker.selectAll(true);
        assertTrue(picker.allShownTicked());
        assertEquals(Collections.singletonList("s1"), ids(picker.reviewed()));

        picker.posts = true;
        assertFalse("the posts that showed later aren't ticked", picker.allShownTicked());
        assertEquals(Collections.singletonList("s1"), ids(picker.reviewed()));

        picker.selectAll(false);
        assertEquals(Collections.emptyList(), picker.reviewed());
    }

    @Test
    public void aDeletedPostLeavesTheListWithItsTick() {
        DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(share, post, older));
        picker.selectAll(true);

        picker.replace(Arrays.asList(share, older));
        assertEquals(Arrays.asList("s1", "p2"), ids(picker.reviewed()));
        assertEquals(2, picker.ticked.size());
    }
}
