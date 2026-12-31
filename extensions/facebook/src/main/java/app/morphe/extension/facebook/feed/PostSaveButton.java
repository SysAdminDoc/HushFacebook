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

    /** Counted under the patch's name each time a row with buttons added tries its counts before their words. */
    static final String COUNTS_FIRST = "counts kept before words";

    /**
     * The hook at the end of the builder of what the row with the counts inside its buttons tries,
     * in order, until one fits (#721): Facebook's candidates, then each button's text without a count
     * ([texts]), its count text or null ([counts]) and its word alone ([labels]). Facebook tries every
     * count, then the first two, the first one and none, which suits Like, Comment and Share. With
     * Save or Download added, or a count on Save, the row is wider, so on many posts every count
     * doesn't fit and the next try drops Share's and Comment's counts while Save and Download keep
     * their words. Here a row of more than three buttons drops counts one at a time from the end
     * instead, and before any count goes the buttons without one show their icon alone (an empty
     * text, which the row draws as Facebook draws a word that doesn't fit). Words alone stay the last
     * try. Facebook's list comes back with none of those switches on, paused, before the settings are
     * ready, for three buttons or fewer, and on a throw. With {@code Icons only on post buttons} on,
     * a row of any size gets no word at all (#778).
     */
    public static List<List<String>> labelCandidates(List<List<String>> candidates, List<String> texts,
                                                     List<String> counts, List<String> labels) {
        try {
            if (candidates == null || texts == null || counts == null || labels == null) return candidates;
            int buttons = texts.size();
            if (counts.size() != buttons || labels.size() != buttons) return candidates;
            if (PostButtonIcons.iconsOnly()) return countsAndIcons(counts);
            if (buttons <= 3) return candidates;
            if (!Utils.settingsReady() || !(Settings.POST_SAVE_BUTTON.get() || Settings.POST_DOWNLOAD_BUTTON.get()
                    || Settings.POST_SAVE_COUNT.get())) {
                return candidates;
            }
            List<List<String>> tries = new ArrayList<>();
            for (int kept = buttons; kept >= 1; kept--) {
                List<String> words = new ArrayList<>(buttons);
                List<String> icons = new ArrayList<>(buttons);
                boolean counted = false;
                for (int i = 0; i < buttons; i++) {
                    String count = i < kept ? counts.get(i) : null;
                    counted |= count != null;
                    words.add(count != null ? count : i < kept ? texts.get(i) : labels.get(i));
                    icons.add(count != null ? count : "");
                }
                addTry(tries, words);
                // An all-icon try would always fit and leave nothing for the words-alone try.
                if (counted) addTry(tries, icons);
            }
            List<String> wordsAlone = new ArrayList<>(labels);
            tries.remove(wordsAlone);
            tries.add(wordsAlone);
            if (tries.equals(candidates)) return candidates;
            HookStatus.invoked(FamilyNames.POST_ACTION_BUTTONS);
            HookStatus.bound(FamilyNames.POST_ACTION_BUTTONS, "button counts");
            HookStatus.counted(FamilyNames.POST_ACTION_BUTTONS, COUNTS_FIRST);
            return tries;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "button counts", t);
            return candidates;
        }
    }

    /** What a row without words tries (#778): every count, then one fewer from the end each time, and icons alone last. */
    private static List<List<String>> countsAndIcons(List<String> counts) {
        List<List<String>> tries = new ArrayList<>();
        for (int kept = counts.size(); kept >= 0; kept--) {
            List<String> icons = new ArrayList<>(counts.size());
            for (int i = 0; i < counts.size(); i++) {
                String count = i < kept ? counts.get(i) : null;
                icons.add(count != null ? count : "");
            }
            addTry(tries, icons);
        }
        return tries;
    }

    /** Adds [candidate] to [tries] unless it's already there. */
    private static void addTry(List<List<String>> tries, List<String> candidate) {
        if (!tries.contains(candidate)) tries.add(candidate);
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
