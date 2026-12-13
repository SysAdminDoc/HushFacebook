/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Block in a post's menu (#714): a post's three-dot menu gets Block and the name of the person who
 * posted it, and a tap runs the same flow as Block button on comments: Facebook's profile Block
 * helper, handed a stand-in profile, opens Facebook's own "Block name?" dialog, and only its own
 * button blocks. Nothing here blocks anyone.
 *
 * <p>The row goes below Facebook's rows, through the hook Download any video's item uses, and only
 * on a post one person posted: an attachment's menu, a Page's or a group's post, a post with
 * several authors and the user's own posts get none. The person is the post's one actor, read by
 * the hash of the GraphQL field name, and the session is Facebook's own for the menu's screen,
 * through the lookup the patch puts in {@link #userSession}.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, the menu is
 * Facebook's own. Nothing here logs an id or a name.
 */
public final class PostBlock {
    private PostBlock() {
    }

    /** The member the report names once a post's menu has been through the hook. */
    static final String MENU_ROW = "post menu Block";

    /** Counted each time a tap opens Facebook's block dialog. */
    static final String BLOCK_OPENED = "Post menu Block sheet opened";

    /** Counted, with the reason, each time Facebook's block sheet fails after a tap here. */
    static final String BLOCK_FAILED = "Post menu Block sheet failed";

    /** Where a tap here was, as the log names it. */
    static final String PLACE = "Post menu block";

    /** What GraphQL calls a person. A Page or a group posting is something else. */
    static final String PERSON = "User";

    static final int ACTORS = "actors".hashCode();
    static final int ID = "id".hashCode();
    static final int NAME = "name".hashCode();

    private static final String FAMILY = FamilyNames.COMMENT_SHEET_OPTIONS;
    private static final String GRAPHQL_STORY = "com.facebook.graphql.model.GraphQLStory";

    /** Facebook's session for a screen. The tests hand in their own. */
    interface Sessions {
        @Nullable
        Object of(Context context);
    }

    static Sessions sessions = PostBlock::userSession;

    /**
     * Adds the row to [menu] when [item], what Facebook filled it for, is a post one person
     * posted. [helper], [profile] and [source] are Facebook's profile Block helper, the profile
     * interface it reads and the enum of places it's opened from, as the patch found them. Never
     * throws: this runs inside Facebook's menu code.
     */
    public static void add(@Nullable Menu menu, @Nullable View anchor, @Nullable Object item, Class<?> helper,
            Class<?> profile, Class<?> source) {
        try {
            if (!on() || menu == null || anchor == null) return;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, MENU_ROW);
            Context context = anchor.getContext();
            CommentBlock.Author poster = poster(item, context);
            if (poster == null) return;
            MenuItem entry = menu.add(L10n.f("Block %1$s", poster.name));
            if (entry == null) return;
            entry.setOnMenuItemClickListener(tapped -> {
                tap(context, poster, helper, profile, source);
                return true;
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, MENU_ROW, failure);
        }
    }

    /** The switch on, Hushfacebook running and its settings ready. */
    static boolean on() {
        return Utils.settingsReady() && Settings.POST_MENU_BLOCK.get();
    }

    /**
     * The one person who posted [item] and the session of [context]'s screen, or null when [item]
     * isn't a post, isn't one person's, is the user's own, or this build can't say.
     */
    @Nullable
    static CommentBlock.Author poster(@Nullable Object item, @Nullable Context context) {
        if (!isPost(item) || context == null) return null;
        List<?> actors = PostDetails.cachedTrees(item, ACTORS);
        // Several authors leave it unclear who the row would block, so it isn't offered.
        if (actors == null || actors.size() != 1) return null;
        Object actor = actors.get(0);
        if (!PERSON.equals(typeName(actor))) return null;
        String id = PostDetails.string(actor, ID);
        if (id == null || !id.matches("\\d{1,19}")) return null;
        Object session = sessions.of(context);
        if (session == null) return null;
        long viewer = CommentBlock.viewerId(session);
        if (viewer == 0L || String.valueOf(viewer).equals(id)) return null;
        String name = PostDetails.string(actor, NAME);
        name = name == null || name.trim().isEmpty() ? L10n.t("this person") : name.trim();
        return new CommentBlock.Author(id, name, session);
    }

    /**
     * A tap on the row: Facebook's block dialog for [poster], or a message saying it didn't open.
     * Answers whether it opened.
     */
    static boolean tap(Context context, CommentBlock.Author poster, Class<?> helper, Class<?> profile, Class<?> source) {
        try {
            // A menu can stay open while the switch goes off. The tap then does nothing.
            if (!on()) return false;
            if (CommentBlock.open(context, poster, helper, profile, source, PLACE, BLOCK_FAILED)) {
                HookStatus.counted(FAMILY, BLOCK_OPENED);
                return true;
            }
            HookStatus.missingMember(FAMILY, "method", "profile block helper", "block");
        } catch (Throwable failure) {
            // It runs inside Facebook's click dispatch, on the thread that draws the app.
            HookStatus.threw(FAMILY, MENU_ROW, failure);
        }
        try {
            Utils.showToastShort(L10n.t("Couldn't open Block for this person."));
        } catch (Throwable ignored) {
            // The report has it.
        }
        return false;
    }

    /**
     * Filled in by the patch: Facebook's lookup of the signed-in FbUserSession for a Context.
     * Unpatched it answers null, and no row is added.
     */
    @Nullable
    public static Object userSession(Context context) {
        return null;
    }

    private static boolean isPost(@Nullable Object item) {
        if (item == null) return false;
        for (Class<?> type = item.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals(GRAPHQL_STORY)) return true;
        }
        return false;
    }

    /** The GraphQL type name of [model], read only while its native tree is there, or null. */
    @Nullable
    static String typeName(@Nullable Object model) {
        if (model == null) return null;
        try {
            Object valid = model.getClass().getMethod("isValidGraphServicesJNIModel").invoke(model);
            if (!Boolean.TRUE.equals(valid)) return null;
            Object name = model.getClass().getMethod("getTypeName").invoke(model);
            return name instanceof String ? (String) name : null;
        } catch (Throwable unreadable) {
            return null;
        }
    }
}
