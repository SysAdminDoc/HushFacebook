/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The row under a post, as Post action buttons changes it (issue #265): Like, Comment, Repost
 * (#450), Share, Send, Stars and gifts (#483) or Save (#541) taken out, and Save added.
 *
 * <p>Facebook decides which buttons a post's row shows from a list of button types its server
 * sends, and Save is one of the types its row already knows how to draw: a bookmark that saves the
 * post, and shows it saved, through Facebook's own code. Most accounts are never sent it. The
 * patch hands the list to {@link #types} as it's returned, with Facebook's Save constant. A hidden
 * button's type is dropped, and Save is added at the end while its switch is on. A row with no
 * buttons stays empty, so a post that shows no row doesn't get one, and a row whose buttons are
 * all hidden shows nothing, the way Facebook draws an empty one.
 */
public final class PostSaveButton {
    private PostSaveButton() {}

    /** The source every event of the button carries in the diagnostic report. */
    static final String SOURCE = "PostSaveButton";

    /** The type names of the buttons a switch can hide: Like is Facebook's REACT. */
    static final String LIKE = "REACT";
    static final String COMMENT = "COMMENT";
    /** The two arrows between Comment and Share, the type Facebook names REPOST (587). */
    static final String REPOST = "REPOST";
    static final String SHARE = "SHARE";
    static final String SEND = "SEND";
    /** The button some creators' posts get for sending them Stars or gifts (588, #483). */
    static final String STARS = "STARS";
    /** Save, which Facebook now sends some accounts on its own (#541). */
    static final String SAVE = "SAVE";

    /**
     * [types] without the buttons switched off, and with [save] added at the end while its switch
     * is on and Save's hide switch is off, or [types] itself when nothing changes, paused, before
     * the settings are ready, or when the row is empty. Never throws.
     */
    public static List<?> types(List<?> types, Object save) {
        try {
            if (types == null || types.isEmpty() || !Utils.settingsReady()) return types;
            boolean hidesSave = Settings.HIDE_POST_SAVE_BUTTON.get();
            boolean hides = Settings.HIDE_POST_LIKE_BUTTON.get() || Settings.HIDE_POST_COMMENT_BUTTON.get()
                    || Settings.HIDE_POST_REPOST_BUTTON.get() || Settings.HIDE_POST_SHARE_BUTTON.get()
                    || Settings.HIDE_POST_SEND_BUTTON.get() || Settings.HIDE_POST_STARS_BUTTON.get() || hidesSave;
            // Hiding Save wins over adding it, so the two switches can't fight over the row.
            boolean adds = save != null && Settings.POST_SAVE_BUTTON.get() && !hidesSave;
            if (!hides && !adds) return types;
            HookStatus.invoked(FamilyNames.POST_ACTION_BUTTONS);
            List<Object> row = new ArrayList<>(types.size() + 1);
            for (Object type : types) {
                if (!hidden(type)) row.add(type);
            }
            if (adds && !row.contains(save)) row.add(save);
            if (row.equals(types)) return types;
            HookStatus.bound(FamilyNames.POST_ACTION_BUTTONS, "post action row");
            return row;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "post action row", t);
            Logger.diagnosticError(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                () -> "could not change the buttons under a post", t);
            return types;
        }
    }

    /** The name Facebook's row gives the Save button's item, beside "Like", "Comment" and "Share" (591). */
    static final String SAVE_ITEM = "Save";

    /** Counted under the patch's name each time the Save button shows how many saved the post. */
    static final String SAVE_COUNT_SHOWN = "Save count shown";

    private static volatile boolean saveCountLogged;

    /**
     * The hook, first thing where the row with the counts inside its buttons writes a button's count,
     * handed the button's item name (#721). True for Save while Save count on the Save button is on, so
     * the patch reads the count Facebook keeps for the post and hands it to {@link #saveCountText}.
     * False for every other button, and off, paused, before the settings are ready or on a throw, so
     * Facebook's own code writes the count, which for Save is none.
     */
    public static boolean countsSaves(String name) {
        try {
            if (!SAVE_ITEM.equals(name) || !Utils.settingsReady() || !Settings.POST_SAVE_COUNT.get()) return false;
            HookStatus.invoked(FamilyNames.POST_ACTION_BUTTONS);
            HookStatus.bound(FamilyNames.POST_ACTION_BUTTONS, "save count");
            return true;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "save count", t);
            return false;
        }
    }

    /**
     * The Save button's text with the count Facebook keeps for the post (#721), the way the row writes
     * "12 likes": "12 saves" in the phone's language, the number written short with Short counts on
     * posts on. Null, so the button shows its word, when Facebook sent no count or 0, or Hide counts
     * on posts is on. Never throws.
     */
    public static String saveCountText(Integer count) {
        try {
            if (count == null || count <= 0) return null;
            if (Settings.HIDE_POST_COUNTS.get()) return null;
            String number = Settings.SHORT_POST_COUNTS.get()
                    ? PostPrompts.shortCount(count, Settings.SHORT_POST_COUNTS_WHOLE.get(), Locale.getDefault())
                    : null;
            if (number == null) number = NumberFormat.getIntegerInstance(Locale.getDefault()).format(count);
            String text = L10n.quantity(count, "%1$s save", "%1$s saves", number);
            HookStatus.counted(FamilyNames.POST_ACTION_BUTTONS, SAVE_COUNT_SHOWN);
            if (!saveCountLogged) {
                saveCountLogged = true;
                Logger.printDebug(() -> "Post action buttons: the Save button showed how many saved the post");
            }
            return text;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "save count", t);
            return null;
        }
    }

    /** True when [type]'s button is switched off. Facebook's types are enum constants. */
    private static boolean hidden(Object type) {
        if (type == null) return false;
        String name = type instanceof Enum ? ((Enum<?>) type).name() : type.toString();
        switch (name) {
            case LIKE: return Settings.HIDE_POST_LIKE_BUTTON.get();
            case COMMENT: return Settings.HIDE_POST_COMMENT_BUTTON.get();
            case REPOST: return Settings.HIDE_POST_REPOST_BUTTON.get();
            case SHARE: return Settings.HIDE_POST_SHARE_BUTTON.get();
            case SEND: return Settings.HIDE_POST_SEND_BUTTON.get();
            case STARS: return Settings.HIDE_POST_STARS_BUTTON.get();
            case SAVE: return Settings.HIDE_POST_SAVE_BUTTON.get();
            default: return false;
        }
    }
}
