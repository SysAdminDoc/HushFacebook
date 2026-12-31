/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.shared.SettingsContextRule;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class DeleteOwnPostsDialogTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Test
    public void theStoryArchiveOpensForTheCurrentUserWithoutAnOwnerOverrideOrAnAction() throws Exception {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity host = window.get();
            Intent route = (Intent) DeleteOwnPostsScreen.class.getDeclaredMethod("archiveRoute", Activity.class)
                    .invoke(null, host);
            assertEquals(host.getPackageName(), route.getComponent().getPackageName());
            assertEquals("com.facebook.audience.stories.archive.StoriesArchiveActivity",
                    route.getComponent().getClassName());
            assertEquals("USER_STORY_ARCHIVE", route.getStringExtra("archive_type"));
            assertEquals("stories_surface", route.getStringExtra("archive_entry_point"));
            assertEquals(2, route.getExtras().size());
            assertFalse(route.hasExtra("owner_id"));
        }
    }

    @Test
    public void archiveSelectAllAllowsOnlyReviewAndCanStopBeforeTheFirstPrompt() throws Exception {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            BulkDelete.Kind archive = BulkDelete.Kind.valueOf("ARCHIVE");
            DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(
                    new BulkDelete.Item("a", null, archive, 1, "first"),
                    new BulkDelete.Item("b", null, archive, 2, "second")));
            picker.getClass().getDeclaredMethod("archive").invoke(picker);
            AlertDialog dialog = (AlertDialog) DeleteOwnPostsScreen.class.getDeclaredMethod("show",
                    RecentlyWatchedScreen.Host.class, android.content.Context.class, DeleteOwnPostsScreen.Picker.class,
                    boolean.class).invoke(null, RecentlyWatchedScreen.over(activity, ScreenColors.DEFAULT), activity, picker, true);
            try {
                Button review = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
                assertEquals("Review next", review.getText().toString());
                assertFalse(review.isEnabled());
                CheckBox all = selectAll(dialog.findViewById(android.R.id.custom));
                all.performClick();
                assertEquals(2, picker.reviewed().size());
                assertTrue(review.isEnabled());
                review.performClick();
                assertFalse(review.isEnabled());
                assertFalse(all.isEnabled());
                dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
            } finally {
                dialog.dismiss();
            }
        }
    }

    @Test
    public void stopIsAvailableFromTheFirstClickAndTheSelectionIsLocked() {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            RecentlyWatchedScreen.Host host = new RecentlyWatchedScreen.Host() {
                public ScreenColors palette() { return ScreenColors.DEFAULT; }
                public Activity activity() { return activity; }
                public AlertDialog show(AlertDialog.Builder builder) { return builder.show(); }
                public void opened() {}
            };
            AlertDialog dialog = DeleteOwnPostsScreen.show(host, activity, Arrays.asList(
                    new BulkDelete.Item("1", "a", BulkDelete.Kind.POST, 1, "first"),
                    new BulkDelete.Item("2", "b", BulkDelete.Kind.POST, 2, "second")), true);
            try {
                Button delete = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
                Button stop = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
                ViewGroup content = (ViewGroup) dialog.findViewById(android.R.id.custom);
                CheckBox all = selectAll(content);
                all.performClick();
                assertTrue(delete.isEnabled());
                delete.performClick();
                assertEquals(View.VISIBLE, stop.getVisibility());
                assertTrue(stop.isEnabled());
                assertFalse(delete.isEnabled());
                assertFalse(all.isEnabled());
                stop.performClick();
            } finally {
                dialog.dismiss();
            }
        }
    }

    /** Change who can see sits over the ticked posts where the build has Facebook's save, and nowhere else. */
    @Test
    public void changeWhoCanSeeShowsOnlyWhereTheBuildCanAndNeedsATick() {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            for (boolean can : new boolean[]{true, false}) {
                DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(
                        new BulkDelete.Item("1", "a", BulkDelete.Kind.POST, 1, "first", "everyone"),
                        new BulkDelete.Item("2", "b", BulkDelete.Kind.POST, 2, "second", "friends")));
                assertFalse("a build the patch didn't fill", picker.audience);
                picker.audience = can;
                AlertDialog dialog = DeleteOwnPostsScreen.show(
                        RecentlyWatchedScreen.over(activity, ScreenColors.DEFAULT), activity, picker, true);
                try {
                    View content = dialog.findViewById(android.R.id.custom);
                    Button change = button(content, "Change who can see 0");
                    assertFalse(change.isEnabled());
                    assertEquals(can ? View.VISIBLE : View.GONE, ((View) change.getParent()).getVisibility());
                    selectAll(content).performClick();
                    assertEquals("Change who can see 2", change.getText().toString());
                    assertTrue(change.isEnabled());
                } finally {
                    dialog.dismiss();
                }
            }
        }
    }

    /** The menu names the three audiences with how many ticked posts each would change, and starts with those. */
    @Test
    public void theAudienceMenuStartsWithThePostsItWouldChange() {
        try (var window = Robolectric.buildActivity(Activity.class).setup()) {
            BulkDelete.Item open = new BulkDelete.Item("1", "a", BulkDelete.Kind.POST, 1, "first", "everyone");
            BulkDelete.Item other = new BulkDelete.Item("2", "b", BulkDelete.Kind.SHARE, 2, "second", "everyone");
            BulkDelete.Item unticked = new BulkDelete.Item("3", "c", BulkDelete.Kind.POST, 3, "third", "friends");
            DeleteOwnPostsScreen.Picker picker = new DeleteOwnPostsScreen.Picker(Arrays.asList(open, other, unticked));
            picker.ticked.addAll(Arrays.asList(open, other));
            List<String> started = new ArrayList<>();
            Menu menu = DeleteOwnPostsScreen.audienceMenu(window.get(), new View(window.get()), picker,
                    (items, to) -> started.add(to + " " + items.size())).getMenu();

            assertEquals(3, menu.size());
            assertEquals("Only me · 2", menu.getItem(0).getTitle().toString());
            assertEquals("Friends · 2", menu.getItem(1).getTitle().toString());
            assertEquals("Public · 0", menu.getItem(2).getTitle().toString());
            assertTrue(menu.getItem(0).isEnabled());
            assertFalse("every ticked post is public already", menu.getItem(2).isEnabled());
            menu.performIdentifierAction(menu.getItem(0).getItemId(), 0);
            assertEquals(Arrays.asList("ONLY_ME 2"), started);
        }
    }

    private static Button button(View node, String text) {
        if (node instanceof Button && text.contentEquals(((Button) node).getText())) return (Button) node;
        if (node instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) node;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button button = button(group.getChildAt(i), text);
                if (button != null) return button;
            }
        }
        return null;
    }

    private static CheckBox selectAll(View node) {
        if (node instanceof CheckBox && !((CheckBox) node).isChecked()) return (CheckBox) node;
        if (node instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) node;
            for (int i = 0; i < group.getChildCount(); i++) {
                CheckBox box = selectAll(group.getChildAt(i));
                if (box != null) return box;
            }
        }
        return null;
    }
}
