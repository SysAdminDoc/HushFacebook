/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.content.Intent;

import app.morphe.extension.shared.L10n;

/**
 * An optional launcher entry for a page with only stories, the Stories row the Menu gets with it,
 * and the page a start with Stories chosen opens over Home (#764). It is Facebook's own screen of
 * everyone's stories, which 589 through 591 all carry and give no link of their own, so the request
 * names the screen itself. Never evicts another shortcut.
 */
public final class StoriesShortcut {
    static final String ID = "hushfacebook_stories";

    /** Facebook's screen that shows its stories page and nothing else. Its name is in the manifest. */
    static final String SCREEN = "com.facebook.audience.snacks.storysurface.activity.StoriesSurfaceActivity";

    /** The screen refuses a request without extras. Facebook reads no such extra. */
    static final String MARK = "app.morphe.extension.facebook.STORIES_PAGE";

    private static final RouteShortcut SHORTCUT = new RouteShortcut(ID, "Stories", StoriesShortcut::request,
            Settings.STORIES_SHORTCUT, context -> L10n.t(context, "Stories"),
            () -> L10n.t("Stories isn't available in this build."), android.R.drawable.ic_menu_gallery);

    private StoriesShortcut() { }

    private static Intent request(Context context) {
        return new Intent(Intent.ACTION_VIEW).setClassName(context.getPackageName(), SCREEN).putExtra(MARK, true);
    }

    static Intent intent(Context context) {
        return SHORTCUT.intent(context);
    }

    /** Whether the Stories row belongs in the Menu: the switch is on and this build has the screen. */
    public static boolean wanted(Context context) {
        return SHORTCUT.wanted(context);
    }

    /**
     * Opens the stories page from [context], inside the current task when it's an activity. False
     * when this build has no such screen or Android refused to start it.
     */
    public static boolean open(Context context) {
        return SHORTCUT.open(context);
    }

    /** The toast for a row this build can't open. */
    public static String unavailable() {
        return SHORTCUT.unavailable();
    }

    static void refresh(Context context) {
        SHORTCUT.refresh(context);
    }

    /** Settings changes give immediate feedback; application starts quietly retry when needed. */
    static void changed(Context context) {
        SHORTCUT.changed(context);
    }

    static SavedShortcut.Result refreshNow(Context context) {
        return SHORTCUT.refreshNow(context);
    }
}
