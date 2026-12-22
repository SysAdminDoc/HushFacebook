/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

/**
 * Opens a screen that may not be on this phone: another app's, or one of Hushfacebook's own that a
 * Root Mount install's manifest doesn't declare (#743).
 *
 * <p>Android says so with an {@link android.content.ActivityNotFoundException}, which our rows and
 * buttons answer with a second way or a message. From one of Facebook's own activities they never
 * heard it. The class under nearly all of them (FbFragmentActivity, 589 to 591) catches it around
 * {@code startActivity} and returns as if the screen had opened, so a tap did nothing at all.
 *
 * <p>A start for one of Facebook's own components stays with {@code startActivity}: Facebook's catch
 * also switches such a component on and tries it again.
 */
public final class OpenScreen {
    private OpenScreen() {
    }

    /**
     * Starts [intent] from [from], in the task of the activity under it if there is one.
     *
     * @throws android.content.ActivityNotFoundException when nothing on this phone takes it.
     */
    @SuppressWarnings("deprecation") // The one start Android has that Facebook's activities leave alone.
    public static void start(Context from, Intent intent) {
        Activity screen = activityOf(from);
        if (screen != null) screen.startActivityFromChild(screen, intent, -1);
        else from.startActivity(intent);
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
