/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;

/**
 * 3-dot menu order (#705): the rows a person puts on top of a post's three-dot menu and of a reel's
 * More sheet, in the order they pick, each menu with its own list. Rows of a kind the list names
 * come first, in the list's order, and every other row follows in Facebook's order.
 *
 * <p>The menus reach the extension in parts, so a row moves within its own part. A post's sheet
 * comes as its first page and its More options list ({@link PostMenuItems#arrange}), a reel's More
 * sheet as one list per group of rows ({@link PostMenuItems#reelRows}). Once a reel's sheet has built
 * the rows of all its cards, their models move between them too ({@link PostMenuItems#reelSheetEnds}),
 * so on a reel a listed row goes above the other cards' rows, each card keeping its size. Interested, Not interested
 * and Manage your Feed sit in a card of their own above them. Interested and Not interested can be
 * listed, and take their place in their own part; one that isn't listed stays first in it. Manage
 * your Feed is never listed.
 *
 * <p>The reel list also orders the buttons Facebook shows when a reel is held down
 * ({@link PostMenuItems#longPressRows}, D#763), which come as one list and have no card.
 *
 * <p>Facebook's rows go by the kinds Post menu items already reads. Hushfacebook's own rows have
 * none: on a reel they go by the ids the patches give them, and in a post's menu by the object
 * itself, which the code adding each row hands to {@link #ownRow}.
 *
 * <p>Both lists live in one setting, {@link Settings#MENU_ORDER}: the post menu's kinds, a
 * semicolon, then the reel menu's, commas between kinds.
 */
public final class MenuOrder {
    private MenuOrder() {}

    /**
     * Hushfacebook's Download rows: a reel's Download and Save photo, and every row a post's menu
     * gets through Download first's placing (Download to phone or Save all videos, Save photo,
     * Search photo, Open in another app).
     */
    public static final String DOWNLOAD = "DOWNLOAD";
    /** Hushfacebook's Copy caption row on a reel. */
    public static final String COPY_CAPTION = "COPY_CAPTION";
    /** Hushfacebook's Picture-in-picture row on a reel. */
    public static final String PICTURE_IN_PICTURE = "PICTURE_IN_PICTURE";
    /** Playback speed: Facebook's row on a reel, Hushfacebook's in a post's menu. */
    public static final String PLAYBACK_SPEED = "PLAYBACK_SPEED";

    /** The ids Hushfacebook's own reel rows carry, as the patches write them. */
    static final String DOWNLOAD_ROW = "hushfacebook_download_reel";
    static final String SAVE_PHOTO_ROW = "hushfacebook_save_reel_photo";
    static final String COPY_CAPTION_ROW = "hushfacebook_copy_caption";
    static final String PICTURE_IN_PICTURE_ROW = "hushfacebook_picture_in_picture";

    /** Manage your Feed, which the lists never offer or keep. */
    static final String MANAGE_FEED = "TUNE_YOUR_ALGORITHM";

    /**
     * The top card's kinds, Interested, Not interested and Manage your Feed. One the list doesn't name
     * stays ahead of the rows it came with.
     */
    static final Set<String> CARD = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            PostMenuItems.SEE_MORE, PostMenuItems.SEE_LESS, MANAGE_FEED)));

    /** Hushfacebook's own rows each list offers first. */
    static final List<String> OWN_POST = Collections.unmodifiableList(Arrays.asList(
            DOWNLOAD, PLAYBACK_SPEED, PostMenuItems.SKIP_SILENT_PARTS));
    static final List<String> OWN_REEL = Collections.unmodifiableList(Arrays.asList(
            PLAYBACK_SPEED, DOWNLOAD, COPY_CAPTION, PICTURE_IN_PICTURE, PostMenuItems.SKIP_SILENT_PARTS));

    /**
     * Kinds neither list offers (#705, S22 pass 30): GENERIC_ACTION, the kind a post's menu gives a
     * row Facebook has no kind for, which names no one row a person can find, and BUG, a reel row the
     * list read as "Something went wrong" that no menu showed. A saved list naming one still loads,
     * shows on top in its dialog and sorts.
     */
    static final Set<String> NOT_OFFERED = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "GENERIC_ACTION", "BUG")));

    /**
     * Reel More sheet kinds the post list doesn't offer (#705: Remix this reel showed in it). None is
     * a constant of the enum a post's menu types its rows with (589's LX/0JKS), so no post's menu has
     * a row of one.
     */
    static final Set<String> REEL_ONLY = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            PostMenuItems.REMIX, "CLEAR_MODE", "AUTO_ADVANCE", "CAPTIONS_AND_TRANSLATIONS", "TRANSCRIPT",
            "AUDIO_AND_LANGUAGE", PostMenuItems.QUALITY, "OTHER")));

    /** Between the post menu's list and the reel menu's. */
    static final char SPLIT = ';';

    /** The longest the setting gets, in chars, as long as Post menu items' own list. */
    public static final int MAX_CHARS = PostMenuItems.MAX_HIDDEN_CHARS;

    /** How many of Hushfacebook's own post menu rows are remembered: a menu gets five at most. */
    static final int REMEMBERED = 16;

    private static final Pattern KIND = Pattern.compile("[A-Z][A-Z0-9_]*");

    /** The own post menu rows added lately, oldest first, held weakly, beside their kinds. */
    private static final List<WeakReference<Object>> OWN_ROWS = new ArrayList<>();
    private static final List<String> OWN_KINDS = new ArrayList<>();

    /**
     * Keeps [row], one of Hushfacebook's own rows just added to a post's menu, as a row of [kind], so
     * the sheet's hook can place it by the object itself. The newest few are kept, weakly.
     */
    public static void ownRow(@Nullable Object row, String kind) {
        if (row == null) return;
        synchronized (OWN_ROWS) {
            for (int i = OWN_ROWS.size() - 1; i >= 0; i--) {
                Object kept = OWN_ROWS.get(i).get();
                if (kept == null || kept == row) {
                    OWN_ROWS.remove(i);
                    OWN_KINDS.remove(i);
                }
            }
            while (OWN_ROWS.size() >= REMEMBERED) {
                OWN_ROWS.remove(0);
                OWN_KINDS.remove(0);
            }
            OWN_ROWS.add(new WeakReference<>(row));
            OWN_KINDS.add(kind);
        }
    }

    /** The kind [row] was kept as by {@link #ownRow}, or null for any other row. */
    @Nullable
    static String ownKindOf(@Nullable Object row) {
        if (row == null) return null;
        synchronized (OWN_ROWS) {
            for (int i = 0; i < OWN_ROWS.size(); i++) {
                if (OWN_ROWS.get(i).get() == row) return OWN_KINDS.get(i);
            }
        }
        return null;
    }

    /** The kind one of Hushfacebook's own reel rows stands for, by the id its patch gives it, or null. */
    @Nullable
    static String reelOwnKind(@Nullable String id) {
        if (id == null) return null;
        switch (id) {
            case DOWNLOAD_ROW:
            case SAVE_PHOTO_ROW: return DOWNLOAD;
            case COPY_CAPTION_ROW: return COPY_CAPTION;
            case PICTURE_IN_PICTURE_ROW: return PICTURE_IN_PICTURE;
            default: return null;
        }
    }

    /** The post menu's list, as the menus read it: empty while paused or before anything's saved. */
    static List<String> postOrder() {
        return post(Settings.MENU_ORDER.get());
    }

    /** The reel menu's list, as the menus read it. */
    static List<String> reelOrder() {
        return reel(Settings.MENU_ORDER.get());
    }

    /** The post menu's kinds in [saved], in order, each once. */
    public static List<String> post(@Nullable String saved) {
        return part(saved, 0);
    }

    /** The reel menu's kinds in [saved], in order, each once. */
    public static List<String> reel(@Nullable String saved) {
        return part(saved, 1);
    }

    private static List<String> part(@Nullable String saved, int which) {
        if (saved == null || saved.isEmpty()) return new ArrayList<>();
        int split = saved.indexOf(SPLIT);
        String part = which == 0 ? (split < 0 ? saved : saved.substring(0, split))
                : (split < 0 ? "" : saved.substring(split + 1));
        Set<String> kinds = new LinkedHashSet<>();
        for (String piece : part.split(",")) {
            String kind = piece.trim();
            if (KIND.matcher(kind).matches() && !MANAGE_FEED.equals(kind)) kinds.add(kind);
        }
        return new ArrayList<>(kinds);
    }

    /**
     * Both lists as the setting holds them, each kind once, as far as {@link #MAX_CHARS} reaches,
     * the post menu's first. Empty when both are.
     */
    public static String stored(List<String> post, List<String> reel) {
        String posts = joined(post, MAX_CHARS);
        String reels = joined(reel, MAX_CHARS - posts.length() - 1);
        return reels.isEmpty() ? posts : posts + SPLIT + reels;
    }

    /** [kinds] with commas between, each kind once, as many as fit in [room] chars. */
    private static String joined(List<String> kinds, int room) {
        StringBuilder value = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        for (String kind : kinds) {
            if (kind == null || !KIND.matcher(kind).matches() || MANAGE_FEED.equals(kind) || !seen.add(kind)) continue;
            int length = value.length() == 0 ? kind.length() : value.length() + 1 + kind.length();
            if (length > room) break;
            if (value.length() > 0) value.append(',');
            value.append(kind);
        }
        return value.toString();
    }

    /** [saved] as the setting stores it. */
    public static String clean(@Nullable String saved) {
        return stored(post(saved), reel(saved));
    }

    /** Whether [saved] is exactly as {@link #clean} stores it. */
    public static boolean isClean(@Nullable String saved) {
        return saved != null && saved.equals(clean(saved));
    }

    /**
     * [rows] with the rows of a kind in [order] first, in its order, then every other row in the
     * order it came, the top card's kinds [order] doesn't name staying ahead of all. [kinds] holds
     * each row's kind, null for a row with none. Null when nothing moves.
     */
    @Nullable
    static <T> List<T> sorted(List<T> rows, List<String> kinds, List<String> order) {
        if (order.isEmpty() || rows.size() < 2 || kinds.size() != rows.size()) return null;
        int[] ranks = new int[rows.size()];
        boolean listed = false;
        for (int i = 0; i < ranks.length; i++) {
            String kind = kinds.get(i);
            int at = kind == null ? -1 : order.indexOf(kind);
            listed |= at >= 0;
            ranks[i] = at >= 0 ? at : kind != null && CARD.contains(kind) ? -1 : order.size();
        }
        if (!listed) return null;
        List<Integer> places = new ArrayList<>();
        for (int i = 0; i < ranks.length; i++) places.add(i);
        // Stable, so rows of one rank keep the order they came in.
        Collections.sort(places, (a, b) -> Integer.compare(ranks[a], ranks[b]));
        boolean moved = false;
        List<T> sorted = new ArrayList<>(rows.size());
        for (int i = 0; i < places.size(); i++) {
            moved |= places.get(i) != i;
            sorted.add(rows.get(places.get(i)));
        }
        return moved ? sorted : null;
    }

    /** Puts [list] in the order [sorted] holds, in place. */
    static <T> void rewrite(List<T> list, List<T> sorted) {
        list.clear();
        list.addAll(sorted);
    }

    /**
     * The rows a list offers, for the reel menu when [reel]: Hushfacebook's own first, then the kinds
     * Post menu items offers, but for Manage your Feed, the ones it keeps out and a story menu's, which
     * neither menu has (#475), a held reel's, which take the reel list's places by its own kinds
     * (D#763), the ones {@link #NOT_OFFERED} names, and in the post list the reel
     * rows {@link #REEL_ONLY} names. Skip silent parts only while its switch is on, the only time a
     * menu has its row (#705).
     */
    public static List<String> choices(boolean reel) {
        Set<String> all = new LinkedHashSet<>(reel ? OWN_REEL : OWN_POST);
        Set<String> hidden = PostMenuItems.hidden();
        for (String kind : PostMenuItems.choices()) {
            if (MANAGE_FEED.equals(kind) || hidden.contains(kind) || PostMenuItems.isStoryKind(kind)
                    || PostMenuItems.isHoldKind(kind) || NOT_OFFERED.contains(kind) || (!reel && REEL_ONLY.contains(kind))) {
                continue;
            }
            all.add(kind);
        }
        if (!Settings.SKIP_SILENT_PARTS.savedValue()) all.remove(PostMenuItems.SKIP_SILENT_PARTS);
        return new ArrayList<>(all);
    }

    /** What the list calls [kind], in the reel menu's list when [reel]. */
    public static String label(String kind, boolean reel) {
        switch (kind) {
            case DOWNLOAD: return reel ? L10n.t("Download")
                    : L10n.t("Download, Save photo, Search photo and Open in another app");
            case COPY_CAPTION: return L10n.t("Copy caption");
            case PICTURE_IN_PICTURE: return L10n.t("Picture-in-picture");
            default: return PostMenuItems.label(kind);
        }
    }

    /**
     * The list a dialog shows: [saved]'s kinds first, in its order, then the rest of [choices]. The
     * first {@code saved.size()} rows are the ones on top.
     */
    public static List<String> shown(List<String> saved, List<String> choices) {
        Set<String> all = new LinkedHashSet<>(saved);
        all.addAll(choices);
        return new ArrayList<>(all);
    }

    /**
     * A tap on row [position] of [shown], whose first [listed] rows are on top: a row on top moves up
     * a place, any other joins the end of the rows on top. Answers how many rows are on top now.
     */
    public static int tap(List<String> shown, int listed, int position) {
        if (position < 0 || position >= shown.size()) return listed;
        if (position < listed) {
            if (position > 0) Collections.swap(shown, position, position - 1);
            return listed;
        }
        shown.add(listed, shown.remove(position));
        return listed + 1;
    }

    /** How many rows both lists in [saved] put on top. */
    public static int count(@Nullable String saved) {
        return post(saved).size() + reel(saved).size();
    }

    /** Forgets the own rows kept. Tests only. */
    static void forgetForTests() {
        synchronized (OWN_ROWS) {
            OWN_ROWS.clear();
            OWN_KINDS.clear();
        }
    }
}
