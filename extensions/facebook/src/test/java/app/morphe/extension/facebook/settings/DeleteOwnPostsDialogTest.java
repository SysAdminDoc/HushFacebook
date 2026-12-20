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

import java.util.Arrays;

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
