/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.download.MenuTop;
import app.morphe.extension.facebook.download.StoryPhoto;
import app.morphe.extension.facebook.media.PostMenuSpeed;
import app.morphe.extension.facebook.navigation.GlassSheet;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * What the post menu sheet's hook asks. Facebook tags each row of a post's three-dot menu with a
 * kind, a constant of one enum: SEE_MORE for Interested, SEE_LESS for Not interested, SAVE, REPORT,
 * CAST and about fifty more. One method sorts a filled menu into the sheet's parts, a holder with a
 * field for each of the Interested, Not interested and Manage your Feed rows, a list for the first
 * page and one for More options, and the hook hands that holder here before Facebook draws it.
 *
 * <p>Post menu items (#475) takes the kinds picked in its list out of every part, and writes down
 * the kinds Facebook has shown on this phone, so its list offers the real ones beside the common
 * ones. Keep the reel speed's Playback speed row (#473) has no kind, so Facebook files it under More
 * options; with {@link Settings#POST_MENU_SPEED_ON_TOP} on it moves to the end of the first page, the
 * way Facebook's own presenter moves its Why am I seeing this row there after the sort. Facebook draws
 * Interested and Not interested as one card only when it has both, so with one of them picked the
 * other moves to the top of the first page. Download first in post menus
 * ({@link Settings#POST_MENU_DOWNLOAD_FIRST}) puts its rows ahead of Facebook's, and Facebook files
 * those under More options too, so they move to the end of the first page, above Playback speed
 * (#603).
 *
 * <p>Some posts Facebook sorts for a sheet in two steps: only Save post (and Report or the AI info
 * row) on the first page, the rest behind a More options row. Open the full post menu
 * ({@link Settings#FULL_POST_MENU}) answers no to the holder's flag for that, so Facebook draws the
 * More options rows under the first page on the one sheet (#629).
 *
 * <p>The holder's fields are found by what they hold, and the kind by the names the patch hands over:
 * the row metadata's class and its kind field, and the first page's list. Settings that aren't ready
 * yet, a holder of another shape, or a failure in here, and the sheet stays as Facebook sorted it.
 *
 * <p>A reel's More sheet has no kinds. Each of its rows carries an id instead, such as
 * fds_control_type_save or fds_control_clear_mode, and {@link #reelRows} reads each id as a kind of
 * the same list: Interested and Not interested by the post menu's own names, the rest by the id
 * with its fds_control_ wrapping taken off. So Save, Copy link or Report picked once leave both
 * menus, and the reel's own rows join the list the first time a reel's sheet shows them.
 *
 * <p>A story's 3-dot menu has neither kinds nor ids. Facebook builds it as one list of items, each
 * with an icon (a constant of the icon enum, whose names Redex keeps, such as SHARE, LINK or
 * DOWNLOAD) and a number for what the item does, the same on 589 and 590. Some icons stand for more
 * than one item (HIDE for Mute and for several others), and some numbers for more than one icon,
 * so {@link #storyRows} reads each item as a kind of the same list from both: STORY_SHARE_67 for
 * Share, STORY_MINUS_CIRCLE_104 for Not interested. A story kind never names a post's or a reel's
 * row, so a row picked there stays in a story's menu, and the other way round. Hushfacebook's own
 * Save photo item has no kind; its switch is Save any story's.
 *
 * <p>The buttons Facebook shows when a reel is held down come as one list of an enum's constants,
 * whose names Redex keeps, the same eleven on 589 and 591. {@link #longPressRows} reads each as a
 * kind of its own, HOLD_SAVE for Save, so a Save or Report ticked for the 3-dot menus before this
 * was here takes nothing from the long press. 3-dot menu order for reels places them by the reel
 * menu's own kinds, since both are a reel's menu (D#763).
 *
 * <p>The reel sheet lays its groups out as cards, each row built from its model by one method. 3-dot
 * menu order puts each group in order as it's listed ({@link #reelRows}), then moves the models
 * between the rows built for the whole sheet ({@link #reelSheetEnds}), so a listed row goes above
 * another card's rows too (#705).
 */
public final class PostMenuItems {
    /** Counted under the patch's name each time a sheet loses a row. */
    static final String HIDDEN = "Post menu row kept out";

    /** Counted under the patch's name each time a reel's More sheet loses a row. */
    static final String REEL_HIDDEN = "Reel menu row kept out";

    /** Counted under the patch's name each time a story's 3-dot menu loses a row (#475). */
    static final String STORY_HIDDEN = "Story menu row kept out";

    /** Counted under the patch's name each time the buttons under a held reel lose one (D#763). */
    static final String HOLD_HIDDEN = "Long press button kept out";

    /** Counted under the patch's name each time those buttons go in the reel menu's order (D#763). */
    static final String HOLD_ORDERED = "Long press buttons put in your order";

    /** What the kind of every button under a held reel starts with, before its constant's name (D#763). */
    static final String HOLD = "HOLD_";

    /** What every story menu kind starts with, before its icon's name and its number (#475). */
    static final String STORY = "STORY_";

    /** How each story menu item class reaches its icon and its number: a pair of Fields, or NONE. */
    private static final Map<Class<?>, Object> storyFields = new ConcurrentHashMap<>();

    /** The ids Hushfacebook's own reel rows carry. Each of those has a switch of its own, but one. */
    static final String OWN_ROW = "hushfacebook_";

    /**
     * Skip silent parts' row, the own row with no switch of its own besides the feature's, so the
     * list can keep it out like one of Facebook's (#475). The id is SkipSilenceRow.kt's SKIP_ROW_ID.
     */
    static final String SKIP_SILENCE_ROW = "hushfacebook_skip_silence";
    public static final String SKIP_SILENT_PARTS = "SKIP_SILENT_PARTS";

    /**
     * The id every sheet row made without one answers (588 LX/0b1J;->A04): Quality settings, the
     * rows a post menu's items become, ours among them, and shop and ad rows alike (#475). Only the
     * icon tells them apart, so only the row wearing {@link #QUALITY_ICON} gets a kind, the one the
     * list has called Quality settings since 2026-11-21.
     */
    static final String NO_ID = "fds_control_type_best_guess_post_control";
    static final String QUALITY_ICON = "HD";
    static final String QUALITY = "BEST_GUESS_POST";

    /**
     * Remix this reel. A reel open to remixes makes the row with a null id, wearing this icon (588
     * LX/0aiJ.2, an LX/0Zsh), and 0Zsh answers a null id with {@link #OTHER_ROW}, the id Request
     * community note has too, so only the icon tells them apart. One that isn't open to remixes makes
     * it with {@link #REMIX_ROW}. Both are the one kind (#475).
     */
    static final String OTHER_ROW = "fds_control_type_other";
    static final String REMIX_ICON = "ARROWS_SQUARE_ADD";
    static final String REMIX_ROW = "fds_control_remix_video";
    static final String REMIX = "REMIX";
    /** What 0.25.0 wrote down for {@link #REMIX_ROW}, read as {@link #REMIX} now (#475). */
    private static final String OLD_REMIX = "REMIX_VIDEO";

    /** What a few reel kinds still start with when their id had a wrapping the list doesn't take off. */
    private static final String[] KIND_WRAPS = {"FB_CONTROL_TYPE_", "FB_CONTROL_"};

    /** What a reel row id starts and ends with around its kind, taken off in this order. */
    private static final String[] REEL_ID_STARTS = {"fds_control_type_", "fds_control_", "fds_"};
    private static final String REEL_ID_END = "_control";

    /** Marks a row class that has no way to its model, so it isn't searched again. */
    private static final Object NONE = new Object();

    /** How each row class reaches its model, and each model class its id: a Field, a Method or NONE. */
    private static final Map<Class<?>, Object> reelModels = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Object> reelIds = new ConcurrentHashMap<>();
    /** How each model class reaches its icon's name: a pair of Fields or NONE. */
    private static final Map<Class<?>, Object> reelIcons = new ConcurrentHashMap<>();

    /** The model class and id method name the two maps above were filled for. */
    @Nullable
    private static volatile Class<?> reelModelClass;
    @Nullable
    private static volatile String reelIdName;

    /** Counted under Keep the reel speed's name each time Playback speed goes to the first page. */
    static final String SPEED_MOVED = "post menu Playback speed put on the first page";

    /** Counted under Download any video's name for each of Download first's rows put on the first page. */
    static final String DOWNLOAD_MOVED = "post menu Download put on the first page";

    /** What a post menu opened whole counts as in the debug report (#629). */
    static final String FULL_MENU = "Post menu opened whole";

    /** Counted for each list of a post's menu 3-dot menu order changed (#705). */
    static final String ORDERED = "Post menu part put in your order";

    /** Counted for each group of a reel's More sheet 3-dot menu order changed (#705). */
    static final String REEL_ORDERED = "Reel menu group put in your order";

    /** Counted for each reel More sheet whose rows 3-dot menu order moved between its cards (#705). */
    static final String REEL_SHEET_ORDERED = "Reel menu put in your order across its cards";

    /** The most rows noted for one reel More sheet; a sheet has a dozen or two. */
    static final int MAX_SHEET_ROWS = 64;

    /** The rows built for the reel More sheet being laid out now on this thread, oldest first. */
    private static final ThreadLocal<SheetRows> sheetRows = new ThreadLocal<>();

    /**
     * At most this many kinds are written down, so a renamed enum can't grow the setting forever.
     * Room for a post's fifty-odd kinds, a reel's twenty-odd, a story's twenty-odd (#475) and the
     * eleven a held reel has (D#763).
     */
    static final int SEEN_LIMIT = 150;

    /**
     * The longest the list of kinds to keep out gets, in chars, each one byte in a settings file.
     * Room for every one of Facebook's fifty-odd kinds.
     */
    public static final int MAX_HIDDEN_CHARS = 2048;

    /**
     * The kinds the list offers before Facebook has shown a menu, in the order a menu usually has
     * them. Each is a constant of 587's kind enum.
     */
    static final List<String> COMMON = Collections.unmodifiableList(Arrays.asList(
            "SEE_MORE", "SEE_LESS", "TUNE_YOUR_ALGORITHM", "SAVE", "REPORT", "CAST", "FAVORITE", "WAIST",
            "NOTIFY", "COPY_LINK", "HIDE", "SNOOZE", "UNFOLLOW"));

    /** An enum constant's name, the only thing the settings ever hold. */
    private static final Pattern KIND = Pattern.compile("[A-Z][A-Z0-9_]*");

    private static final String FAMILY = FamilyNames.POST_MENU_ITEMS;

    /** The kinds written down so far, read once, so a menu that shows nothing new writes nothing. */
    @Nullable
    private static volatile Set<String> seen;

    private static volatile boolean logged;

    /** The kinds of Interested and Not interested. */
    static final String SEE_MORE = "SEE_MORE";
    static final String SEE_LESS = "SEE_LESS";

    /** The reel sheet sections logged with Debug logging on, each once. */
    private static final Set<String> sectionsLogged = ConcurrentHashMap.newKeySet();
    /** The most reel sheet sections logged in one run. */
    static final int MAX_SECTIONS_LOGGED = 24;
    static final String SECTION = "Post menu items: reel More sheet section: ";

    /** How the last holder handed over is read, kept since a build sorts every menu into one shape. */
    @Nullable
    private static volatile Shape shape;

    /** The holder's flag for a sheet in two steps, kept since a build sorts every menu into one class. */
    @Nullable
    private static volatile Field twoStepField;

    private PostMenuItems() {
    }

    /**
     * The hook in front of the sorting method's return, handed the holder it answers, the class of a
     * row's metadata (Java's name for it), the metadata's kind field, the holder's first page list and
     * its flag for a sheet in two steps (null when the patch found none). Changes the holder in place.
     * Never throws.
     */
    public static void arrange(@Nullable Object holder, @Nullable String metadata, @Nullable String kindField,
            @Nullable String firstPage, @Nullable String twoSteps) {
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (holder == null || metadata == null || kindField == null || firstPage == null || !Utils.settingsReady()) {
            return;
        }
        Shape read = null;
        try {
            if (PatchFamily.POST_MENU_ITEMS.inBuild()) {
                HookStatus.invoked(FAMILY);
                read = shapeOf(holder, metadata, kindField, firstPage);
                hide(holder, read);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "post menu items", failure);
        }
        try {
            if (PatchFamily.POST_MENU_ITEMS.inBuild() && Settings.FULL_POST_MENU.get()) openWhole(holder, twoSteps);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "full post menu", failure);
        }
        try {
            if (PostMenuSpeed.onFirstPage()) {
                if (read == null) read = shapeOf(holder, metadata, kindField, firstPage);
                speedOnTop(holder, read);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.KEEP_REEL_SPEED, "post menu speed on the first page", failure);
        }
        try {
            // After the speed row's move, so Download can go above it.
            if (MenuTop.onFirstPage()) {
                if (read == null) read = shapeOf(holder, metadata, kindField, firstPage);
                downloadOnTop(holder, read);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.VIDEO_DOWNLOAD, "post menu Download on the first page", failure);
        }
        try {
            // Last, so the rows moved to the first page above take their place in the list (#705).
            if (PatchFamily.POST_MENU_ITEMS.inBuild()) {
                List<String> order = MenuOrder.postOrder();
                if (!order.isEmpty()) {
                    if (read == null) read = shapeOf(holder, metadata, kindField, firstPage);
                    order(holder, read, order);
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "post menu order", failure);
        }
        // The sheet shows after this, and its window gets the frost once it's up (#641).
        if (PatchFamily.POST_MENU_ITEMS.inBuild()) GlassSheet.menuSorted();
    }

    /**
     * The hook in front of each return of the method that lists the rows of a reel More sheet's
     * section, handed the list it answers, the class of a row's model (Java's name for it) and the
     * model's id method. Answers the list to return: [rows] itself, or a copy without the rows of a
     * picked kind and in the order 3-dot menu order lists (#705). Never throws.
     */
    public static List<?> reelRows(@Nullable List<?> rows, @Nullable String model, @Nullable String idMethod) {
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (rows == null || rows.isEmpty() || model == null || idMethod == null || !Utils.settingsReady()) {
            return rows;
        }
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return rows;
            HookStatus.invoked(FAMILY);
            Class<?> modelClass = reelModel(model, idMethod);
            Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
            List<String> order = MenuOrder.reelOrder();
            List<String> kinds = new ArrayList<>();
            // Each row left's kind for the order, Hushfacebook's own rows by their ids.
            List<String> places = order.isEmpty() ? null : new ArrayList<>();
            List<Object> kept = null;
            StringBuilder section = debugging() ? new StringBuilder() : null;
            for (int i = 0; i < rows.size(); i++) {
                Object row = rows.get(i);
                Object meta = reelMeta(row, modelClass);
                String id = meta == null ? null : idOf(meta, idMethod);
                String icon = iconTells(id) ? reelIcon(meta) : null;
                String kind = reelKind(id, icon);
                if (section != null) {
                    if (section.length() > 0) section.append(", ");
                    section.append(row == null ? "null" : row.getClass().getName()).append('=').append(id);
                    if (icon != null) section.append('/').append(icon);
                }
                if (kind != null) kinds.add(kind);
                if (kind != null && hidden.contains(kind)) {
                    if (kept == null) kept = new ArrayList<>(rows.subList(0, i));
                    continue;
                }
                if (kept != null) kept.add(row);
                if (places != null) places.add(kind != null ? kind : MenuOrder.reelOwnKind(id));
            }
            remember(kinds);
            if (section != null && sectionsLogged.size() < MAX_SECTIONS_LOGGED && sectionsLogged.add(section.toString())) {
                String line = SECTION + section;
                Logger.printDebug(() -> line);
            }
            if (kept != null) {
                HookStatus.bound(FAMILY, "reel menu items");
                for (int i = kept.size(); i < rows.size(); i++) HookStatus.counted(FAMILY, REEL_HIDDEN);
                if (!logged) {
                    logged = true;
                    Logger.printDebug(() -> "Post menu items: kept a row out of a reel's More sheet");
                }
            }
            List<?> shown = kept != null ? kept : rows;
            List<?> sorted = places == null ? null : MenuOrder.sorted(shown, places, order);
            if (sorted == null) return shown;
            HookStatus.bound(FAMILY, "reel menu order");
            HookStatus.counted(FAMILY, REEL_ORDERED);
            return sorted;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu items", failure);
            return rows;
        }
    }

    /** The rows built while one reel More sheet is laid out, with the names its models are read by. */
    private static final class SheetRows {
        final String model;
        final String idMethod;
        final List<Object> rows = new ArrayList<>();

        SheetRows(String model, String idMethod) {
            this.model = model;
            this.idMethod = idMethod;
        }
    }

    /**
     * Injection point, first thing in the method that lays a reel More sheet out in its cards (589
     * LX/0J7L;->A0p), handed the row model's class (Java's name for it) and its id method. With a
     * 3-dot menu order for reels, the rows built from here on are noted. Never throws.
     */
    public static void reelSheetStarts(@Nullable String model, @Nullable String idMethod) {
        sheetRows.remove();
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (model == null || idMethod == null || !Utils.settingsReady()) return;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild() || MenuOrder.reelOrder().isEmpty()) return;
            sheetRows.set(new SheetRows(model, idMethod));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu order", failure);
        }
    }

    /**
     * Injection point, in front of each return of the method that turns one row model into a row of
     * a reel More sheet (589 LX/0JeZ;->A00), handed the row it answers. Notes it while a sheet is
     * being laid out. Never throws.
     */
    public static void reelRowBuilt(@Nullable Object row) {
        SheetRows sheet = sheetRows.get();
        if (sheet != null && row != null && sheet.rows.size() < MAX_SHEET_ROWS) sheet.rows.add(row);
    }

    /**
     * Injection point, in front of each return of the method {@link #reelSheetStarts} opens. Facebook
     * builds each card of the sheet from a group of rows of its own, so a group's order alone can't
     * move a row above another card's (#705, 12-13). Here every row the sheet built has its model
     * handed on, so the rows the list names come first across the whole sheet, in its order, and the
     * rest follow in Facebook's order. Each card keeps as many rows as it had. Never throws.
     */
    public static void reelSheetEnds() {
        SheetRows sheet = sheetRows.get();
        if (sheet == null) return;
        sheetRows.remove();
        try {
            if (!orderAcross(sheet.rows, reelModel(sheet.model, sheet.idMethod), sheet.idMethod, MenuOrder.reelOrder())) {
                return;
            }
            HookStatus.bound(FAMILY, "reel menu order");
            HookStatus.counted(FAMILY, REEL_SHEET_ORDERED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu order", failure);
        }
    }

    /**
     * Hands the models of [rows], the rows one sheet built in the order it built them, on between them
     * so the kinds [order] lists come first, in its order, and every other row keeps its turn after
     * them. A row holds its [model] in a field. The top card's rows (Interested, Not interested and
     * Your algorithm) keep theirs, and no model moves into them. Answers whether a row changed.
     */
    static boolean orderAcross(List<Object> rows, Class<?> model, String idMethod, List<String> order)
            throws ReflectiveOperationException {
        if (order.isEmpty() || rows.size() < 2) return false;
        List<Object> holders = new ArrayList<>();
        List<Field> slots = new ArrayList<>();
        List<Object> models = new ArrayList<>();
        List<String> places = new ArrayList<>();
        for (Object row : rows) {
            Field slot = modelSlot(row.getClass(), model);
            Object meta = slot == null ? null : slot.get(row);
            if (meta == null) continue;
            String id = idOf(meta, idMethod);
            String kind = reelKind(id, iconTells(id) ? reelIcon(meta) : null);
            if (kind != null && MenuOrder.CARD.contains(kind)) continue;
            holders.add(row);
            slots.add(slot);
            models.add(meta);
            places.add(kind != null ? kind : MenuOrder.reelOwnKind(id));
        }
        List<Object> sorted = MenuOrder.sorted(models, places, order);
        if (sorted == null) return false;
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i) != models.get(i)) slots.get(i).set(holders.get(i), sorted.get(i));
        }
        return true;
    }

    /** The field a row of class [type] holds its [model] in, or null when it holds none in a field. */
    @Nullable
    private static Field modelSlot(Class<?> type, Class<?> model) {
        Object way = reelModels.get(type);
        if (way == null) {
            way = wayToModel(type, model);
            reelModels.put(type, way);
        }
        return way instanceof Field ? (Field) way : null;
    }

    /**
     * Injection point, first thing in the render of a reel More sheet's Interested and Not interested
     * rows: true when both are picked, and the render draws nothing. Never throws.
     */
    public static boolean reelPreferencesHidden() {
        if (!Utils.settingsReady()) return false;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return false;
            HookStatus.invoked(FAMILY);
            Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
            if (!hidden.contains(SEE_MORE) || !hidden.contains(SEE_LESS)) return false;
            HookStatus.bound(FAMILY, "reel menu Interested and Not interested");
            HookStatus.counted(FAMILY, REEL_HIDDEN);
            HookStatus.counted(FAMILY, REEL_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu Interested and Not interested", failure);
            return false;
        }
    }

    /**
     * Injection point, where that render hands its two rows, Interested and then Not interested, to
     * their column: answers [rows] without the one picked. Anything but those two rows, or both or
     * neither picked, comes back as it was. Never throws.
     */
    public static List<?> reelPreferenceRows(@Nullable List<?> rows) {
        if (rows == null || rows.size() != 2 || !Utils.settingsReady()) return rows;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return rows;
            Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
            boolean interested = hidden.contains(SEE_MORE);
            if (interested == hidden.contains(SEE_LESS)) return rows;
            List<Object> kept = new ArrayList<>(1);
            kept.add(rows.get(interested ? 1 : 0));
            HookStatus.bound(FAMILY, "reel menu Interested and Not interested");
            HookStatus.counted(FAMILY, REEL_HIDDEN);
            return kept;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu Interested and Not interested", failure);
            return rows;
        }
    }

    /**
     * Injection point, first thing in the method that turns one reel More sheet row model into its
     * row, handed the model, the model class (Java's name for it) and its id method: true when the
     * row is of a picked kind, and the method answers no row, which the sheet's column skips. The
     * sheet's top card (Interested, Not interested and Your algorithm, each with a line under it)
     * is built this way, outside the section lists. Never throws.
     */
    public static boolean reelRowHidden(@Nullable Object row, @Nullable String model, @Nullable String idMethod) {
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (row == null || model == null || idMethod == null || !Utils.settingsReady()) return false;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return false;
            HookStatus.invoked(FAMILY);
            String kind = reelKindOf(row, reelModel(model, idMethod), idMethod);
            if (kind == null) return false;
            remember(Collections.singletonList(kind));
            if (!parse(Settings.HIDDEN_POST_MENU_ITEMS.get()).contains(kind)) return false;
            HookStatus.bound(FAMILY, "reel menu rows");
            HookStatus.counted(FAMILY, REEL_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel menu rows", failure);
            return false;
        }
    }

    /**
     * For a row Hushfacebook adds to a post's menu itself, Skip silent parts' one: writes its [kind]
     * down so the list offers it, and answers whether it's picked, when the row isn't added. A post
     * menu turns its items into sheet rows with no id, so the reel sheet's hook can't tell it there
     * (#475). Never throws.
     */
    public static boolean keepsOut(String kind) {
        if (!Utils.settingsReady()) return false;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return false;
            HookStatus.invoked(FAMILY);
            remember(Collections.singletonList(kind));
            if (!parse(Settings.HIDDEN_POST_MENU_ITEMS.get()).contains(kind)) return false;
            HookStatus.bound(FAMILY, "post menu items");
            HookStatus.counted(FAMILY, HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "post menu items", failure);
            return false;
        }
    }

    /**
     * The hook where a story's 3-dot menu has its items, every way the menu builder makes them,
     * before Facebook draws them (#475). Answers [items] itself, or a copy without the items of a
     * picked story kind; the patch copies the answer back into an ImmutableList. Hushfacebook's own
     * Save photo item and an item of another shape have no kind and stay. Never throws.
     */
    public static List<?> storyRows(@Nullable List<?> items) {
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (items == null || items.isEmpty() || !Utils.settingsReady()) return items;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return items;
            HookStatus.invoked(FAMILY);
            Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
            List<String> kinds = new ArrayList<>();
            List<Object> kept = null;
            for (int i = 0; i < items.size(); i++) {
                Object item = items.get(i);
                String kind = StoryPhoto.isOffered(item) ? null : storyKind(item);
                if (kind != null) kinds.add(kind);
                if (kind != null && hidden.contains(kind)) {
                    if (kept == null) kept = new ArrayList<>(items.subList(0, i));
                    continue;
                }
                if (kept != null) kept.add(item);
            }
            remember(kinds);
            if (kept == null) return items;
            HookStatus.bound(FAMILY, "story menu items");
            for (int i = kept.size(); i < items.size(); i++) HookStatus.counted(FAMILY, STORY_HIDDEN);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Post menu items: kept a row out of a story's menu");
            }
            return kept;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "story menu items", failure);
            return items;
        }
    }

    /**
     * The story kind of [item]: {@link #STORY}, its icon's name, an underscore and its number, as
     * STORY_SHARE_67. Null for an item whose class hasn't exactly one enum field and one int field,
     * or whose icon is unset.
     */
    @Nullable
    static String storyKind(@Nullable Object item) throws IllegalAccessException {
        if (item == null) return null;
        Object way = storyFields.get(item.getClass());
        if (way == null) {
            way = wayToStoryKind(item.getClass());
            storyFields.put(item.getClass(), way);
        }
        if (!(way instanceof Field[])) return null;
        Field[] fields = (Field[]) way;
        Object icon = fields[0].get(item);
        if (!(icon instanceof Enum)) return null;
        String kind = STORY + ((Enum<?>) icon).name() + "_" + fields[1].getInt(item);
        return KIND.matcher(kind).matches() ? kind : null;
    }

    /** [type]'s one enum field and one int field, an item's icon and number, or NONE without exactly one of each. */
    private static Object wayToStoryKind(Class<?> type) {
        Field icon = null;
        Field number = null;
        int icons = 0;
        int numbers = 0;
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            if (Enum.class.isAssignableFrom(field.getType())) {
                icon = field;
                icons++;
            } else if (field.getType() == int.class) {
                number = field;
                numbers++;
            }
        }
        if (icons != 1 || numbers != 1) return NONE;
        icon.setAccessible(true);
        number.setAccessible(true);
        return new Field[]{icon, number};
    }

    /**
     * The hook in front of each return of the method that lists the buttons Facebook shows when a reel
     * is held down, each a constant of one enum (D#763). Answers [rows] itself, or a copy without the
     * picked ones and in the order 3-dot menu order for reels lists; the patch copies the answer back
     * into an ImmutableList. Never throws.
     */
    public static List<?> longPressRows(@Nullable List<?> rows) {
        // PatchFamily names Settings, which mustn't load before the extension has its context.
        if (rows == null || rows.isEmpty() || !Utils.settingsReady()) return rows;
        try {
            if (!PatchFamily.POST_MENU_ITEMS.inBuild()) return rows;
            HookStatus.invoked(FAMILY);
            Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
            List<String> order = MenuOrder.reelOrder();
            List<String> kinds = new ArrayList<>();
            List<Object> kept = new ArrayList<>();
            List<String> places = new ArrayList<>();
            for (Object row : rows) {
                String name = row instanceof Enum ? ((Enum<?>) row).name() : null;
                String kind = name != null && KIND.matcher(name).matches() ? HOLD + name : null;
                if (kind != null) kinds.add(kind);
                if (kind != null && hidden.contains(kind)) continue;
                kept.add(row);
                // Only a listed kind has a place. An unlisted Interested would lead the rest, as in the sheet's card.
                String place = holdPlace(name);
                places.add(place != null && order.contains(place) ? place : null);
            }
            remember(kinds);
            int gone = rows.size() - kept.size();
            List<Object> sorted = MenuOrder.sorted(kept, places, order);
            if (gone == 0 && sorted == null) return rows;
            HookStatus.bound(FAMILY, "long press buttons");
            for (int i = 0; i < gone; i++) HookStatus.counted(FAMILY, HOLD_HIDDEN);
            if (sorted != null) HookStatus.counted(FAMILY, HOLD_ORDERED);
            return sorted != null ? sorted : kept;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "long press buttons", failure);
            return rows;
        }
    }

    /**
     * The reel menu's kind for the row the long press button [name] is the same as, which is what 3-dot
     * menu order for reels lists. Null for one the reel menu has no row for.
     */
    @Nullable
    static String holdPlace(@Nullable String name) {
        if (name == null) return null;
        switch (name) {
            case "SHOW_MORE": return SEE_MORE;
            case "SHOW_LESS": return SEE_LESS;
            case "PLAYBACK": return MenuOrder.PLAYBACK_SPEED;
            case "QUALITY": return QUALITY;
            case "CAPTIONS": return "CAPTIONS_AND_TRANSLATIONS";
            case "COPY_TEXT": return MenuOrder.COPY_CAPTION;
            case "SAVE":
            case "HIDE":
            case "REPORT":
            case "CLEAR_MODE": return name;
            default: return null;
        }
    }

    /** Whether [kind] is a button under a held reel, which only that sheet has. */
    static boolean isHoldKind(String kind) {
        return kind.startsWith(HOLD);
    }

    /** Whether [kind] is a row of a story's menu, which only that menu has. */
    public static boolean isStoryKind(String kind) {
        return kind.startsWith(STORY);
    }

    /** Whether Debug logging is on, false when that can't be read. */
    private static boolean debugging() {
        try {
            return BaseSettings.DEBUG.get();
        } catch (Throwable failure) {
            return false;
        }
    }

    /**
     * The kind a reel row's [id] stands for: SEE_MORE and SEE_LESS for Interested and Not interested,
     * else the id without its fds_control_ wrapping, in capitals. SKIP_SILENT_PARTS for Skip silent
     * parts' row. Null for Hushfacebook's other rows and for an id that leaves no kind.
     */
    @Nullable
    static String reelKind(@Nullable String id) {
        return reelKind(id, null);
    }

    /**
     * The kind of a reel row with [id] wearing the icon named [icon]: as {@link #reelKind(String)},
     * except that a row with {@link #NO_ID} has a kind only when its icon is Quality settings' or
     * Remix's one.
     */
    @Nullable
    static String reelKind(@Nullable String id, @Nullable String icon) {
        if (SKIP_SILENCE_ROW.equals(id)) return SKIP_SILENT_PARTS;
        if (id == null || id.startsWith(OWN_ROW)) return null;
        if (NO_ID.equals(id)) {
            if (QUALITY_ICON.equals(icon)) return QUALITY;
            return REMIX_ICON.equals(icon) ? REMIX : null;
        }
        if (OTHER_ROW.equals(id) && REMIX_ICON.equals(icon)) return REMIX;
        switch (id) {
            case "fds_control_type_preference_signal_positive": return "SEE_MORE";
            case "fds_control_type_preference_signal_negative": return "SEE_LESS";
            case REMIX_ROW: return REMIX;
            default: break;
        }
        String rest = id;
        for (String start : REEL_ID_STARTS) {
            if (rest.startsWith(start)) {
                rest = rest.substring(start.length());
                break;
            }
        }
        if (rest.endsWith(REEL_ID_END) && rest.length() > REEL_ID_END.length()) {
            rest = rest.substring(0, rest.length() - REEL_ID_END.length());
        }
        String kind = rest.toUpperCase(Locale.ROOT);
        return KIND.matcher(kind).matches() ? kind : null;
    }

    /** [row]'s kind, read off its model's id and, for a row made without an id, its icon. */
    @Nullable
    static String reelKindOf(@Nullable Object row, Class<?> model, String idMethod) throws ReflectiveOperationException {
        Object meta = reelMeta(row, model);
        if (meta == null) return null;
        String id = idOf(meta, idMethod);
        return reelKind(id, iconTells(id) ? reelIcon(meta) : null);
    }

    /** Whether a reel row with [id] needs its icon read for its kind: no id, or the one Remix shares. */
    static boolean iconTells(@Nullable String id) {
        return NO_ID.equals(id) || OTHER_ROW.equals(id);
    }

    /**
     * [row]'s model: the row itself when it is a [model], else the model it holds in a field or
     * answers from a method that takes nothing. Null when it has none.
     */
    @Nullable
    static Object reelMeta(@Nullable Object row, Class<?> model) throws ReflectiveOperationException {
        if (row == null) return null;
        if (model.isInstance(row)) return row;
        Object way = reelModels.get(row.getClass());
        if (way == null) {
            way = wayToModel(row.getClass(), model);
            reelModels.put(row.getClass(), way);
        }
        if (way instanceof Field) return ((Field) way).get(row);
        if (way instanceof Method) return ((Method) way).invoke(row);
        return null;
    }

    /** The id the model [meta] answers from its method [idMethod], or null. */
    @Nullable
    static String idOf(Object meta, String idMethod) throws ReflectiveOperationException {
        Object way = reelIds.get(meta.getClass());
        if (way == null) {
            Method found = noArgMethod(meta.getClass(), idMethod, String.class);
            way = found != null ? found : NONE;
            reelIds.put(meta.getClass(), way);
        }
        if (!(way instanceof Method)) return null;
        Object id = ((Method) way).invoke(meta);
        return id instanceof String ? (String) id : null;
    }

    /**
     * The name of the icon the model [meta] wears, or null. 588's row model holds its icon in a
     * class of an image address and an icon enum (LX/0b3x: a Uri and LX/01Yk), and the enum keeps
     * Facebook's names, HD for Quality settings.
     */
    @Nullable
    static String reelIcon(@Nullable Object meta) throws IllegalAccessException {
        if (meta == null) return null;
        Object way = reelIcons.get(meta.getClass());
        if (way == null) {
            way = wayToIcon(meta.getClass());
            reelIcons.put(meta.getClass(), way);
        }
        if (!(way instanceof Field[])) return null;
        Field[] path = (Field[]) way;
        Object holder = path[0].get(meta);
        Object icon = holder == null ? null : path[1].get(holder);
        return icon instanceof Enum ? ((Enum<?>) icon).name() : null;
    }

    /** The field of [type] holding its icon and that holder's enum field, or NONE. */
    private static Object wayToIcon(Class<?> type) {
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            for (Field field : at.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                Field icon = iconField(field.getType());
                if (icon == null) continue;
                field.setAccessible(true);
                icon.setAccessible(true);
                return new Field[]{field, icon};
            }
        }
        return NONE;
    }

    /** [type]'s enum field when [type] holds an image address and an enum, the shape of an icon. */
    @Nullable
    private static Field iconField(Class<?> type) {
        if (type.isPrimitive() || type.isArray() || type.getName().startsWith("java.")) return null;
        boolean address = false;
        Field icon = null;
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            if (field.getType() == Uri.class) address = true;
            else if (icon == null && field.getType().isEnum()) icon = field;
        }
        return address ? icon : null;
    }

    /**
     * The model class named [model], loaded where the extension is (the patch merges it into the
     * app). The ways to models and ids found so far are forgotten when the names change.
     */
    private static Class<?> reelModel(String model, String idMethod) throws ClassNotFoundException {
        Class<?> known = reelModelClass;
        if (known != null && known.getName().equals(model) && idMethod.equals(reelIdName)) return known;
        reelModels.clear();
        reelIds.clear();
        reelIcons.clear();
        Class<?> loaded = Class.forName(model, false, PostMenuItems.class.getClassLoader());
        reelIdName = idMethod;
        reelModelClass = loaded;
        return loaded;
    }

    /** The field holding a [model], or else the method taking nothing that answers one, or NONE. */
    private static Object wayToModel(Class<?> type, Class<?> model) {
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            for (Field field : at.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && model.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            for (Method method : at.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) && method.getParameterTypes().length == 0
                        && model.isAssignableFrom(method.getReturnType())) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return NONE;
    }

    /** [type]'s method [name] that takes nothing and answers a [answer], declared on it or above it. */
    @Nullable
    private static Method noArgMethod(Class<?> type, String name, Class<?> answer) {
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            for (Method method : at.getDeclaredMethods()) {
                if (method.getName().equals(name) && !Modifier.isStatic(method.getModifiers())
                        && method.getParameterTypes().length == 0 && answer.isAssignableFrom(method.getReturnType())) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    /** Takes the rows of a picked kind out of [holder]'s lists and its rows of their own. */
    private static void hide(Object holder, Shape read) throws IllegalAccessException {
        List<String> kinds = new ArrayList<>();
        Set<String> hidden = parse(Settings.HIDDEN_POST_MENU_ITEMS.get());
        int dropped = 0;
        for (Field field : read.lists) {
            Object value = field.get(holder);
            if (!(value instanceof List)) continue;
            for (Iterator<?> rows = ((List<?>) value).iterator(); rows.hasNext(); ) {
                String kind = read.kind(rows.next());
                if (kind == null) continue;
                kinds.add(kind);
                if (hidden.contains(kind)) {
                    rows.remove();
                    dropped++;
                }
            }
        }
        // Facebook draws Interested and Not interested as one card, and only when both are there (588
        // LX/0ZfE;->A0G), so with one of them picked the other goes on top of the first page (#475).
        Object top = read.firstPage.get(holder);
        boolean split = hidden.contains(SEE_MORE) != hidden.contains(SEE_LESS) && top instanceof List;
        Object single = null;
        Field singleField = null;
        boolean partnerGone = false;
        for (Field field : read.rows) {
            Object row = field.get(holder);
            String kind = read.kind(row);
            if (kind == null) continue;
            kinds.add(kind);
            boolean paired = SEE_MORE.equals(kind) || SEE_LESS.equals(kind);
            if (hidden.contains(kind)) {
                field.set(holder, null);
                dropped++;
                partnerGone |= paired;
            } else if (split && paired) {
                single = row;
                singleField = field;
            }
        }
        if (single != null && partnerGone) {
            singleField.set(holder, null);
            @SuppressWarnings("unchecked")
            List<Object> firstPage = (List<Object>) top;
            firstPage.add(0, single);
        }
        remember(kinds);
        if (dropped == 0) return;
        HookStatus.bound(FAMILY, "post menu items");
        for (int i = 0; i < dropped; i++) HookStatus.counted(FAMILY, HIDDEN);
        if (!logged) {
            logged = true;
            Logger.printDebug(() -> "Post menu items: kept a row out of a post menu");
        }
    }

    /**
     * Answers no to [holder]'s flag for a sheet in two steps, the one the patch names (#629). Facebook
     * then draws the More options list under the first page on the one sheet, as it does when its own
     * gate for two steps is off, so no row moves. A holder with no such flag stays as it is.
     */
    private static void openWhole(Object holder, @Nullable String twoSteps) throws ReflectiveOperationException {
        if (twoSteps == null) return;
        Field flag = twoStepField;
        if (flag == null || flag.getDeclaringClass() != holder.getClass() || !flag.getName().equals(twoSteps)) {
            flag = Shape.field(holder.getClass(), twoSteps);
            if (flag.getType() != boolean.class || Modifier.isStatic(flag.getModifiers())) return;
            twoStepField = flag;
        }
        if (!flag.getBoolean(holder)) return;
        flag.setBoolean(holder, false);
        HookStatus.bound(FAMILY, "full post menu");
        HookStatus.counted(FAMILY, FULL_MENU);
    }

    /** Moves Keep the reel speed's Playback speed row from More options to the end of the first page. */
    private static void speedOnTop(Object holder, Shape read) throws IllegalAccessException {
        Object top = read.firstPage.get(holder);
        if (!(top instanceof List)) return;
        @SuppressWarnings("unchecked")
        List<Object> firstPage = (List<Object>) top;
        for (Field field : read.lists) {
            if (field.equals(read.firstPage)) continue;
            Object value = field.get(holder);
            if (!(value instanceof List)) continue;
            for (Iterator<?> rows = ((List<?>) value).iterator(); rows.hasNext(); ) {
                Object row = rows.next();
                if (!PostMenuSpeed.isRow(row)) continue;
                rows.remove();
                firstPage.add(row);
                HookStatus.bound(FamilyNames.KEEP_REEL_SPEED, "post menu speed on the first page");
                HookStatus.counted(FamilyNames.KEEP_REEL_SPEED, SPEED_MOVED);
                return;
            }
        }
    }

    /**
     * Moves the rows Download first in post menus put on top (Download to phone, Save photo, Open in
     * another app) from More options to the end of the first page, in their order, and above Keep
     * the reel speed's Playback speed row when that's there (#603).
     */
    private static void downloadOnTop(Object holder, Shape read) throws IllegalAccessException {
        Object top = read.firstPage.get(holder);
        if (!(top instanceof List)) return;
        @SuppressWarnings("unchecked")
        List<Object> firstPage = (List<Object>) top;
        List<Object> moved = new ArrayList<>();
        for (Field field : read.lists) {
            if (field.equals(read.firstPage)) continue;
            Object value = field.get(holder);
            if (!(value instanceof List)) continue;
            for (Iterator<?> rows = ((List<?>) value).iterator(); rows.hasNext(); ) {
                Object row = rows.next();
                if (!MenuTop.isRow(row)) continue;
                rows.remove();
                moved.add(row);
            }
        }
        if (moved.isEmpty()) return;
        int at = firstPage.size();
        for (int i = 0; i < firstPage.size(); i++) {
            if (PostMenuSpeed.isRow(firstPage.get(i))) {
                at = i;
                break;
            }
        }
        firstPage.addAll(at, moved);
        HookStatus.bound(FamilyNames.VIDEO_DOWNLOAD, "post menu Download on the first page");
        for (int i = 0; i < moved.size(); i++) HookStatus.counted(FamilyNames.VIDEO_DOWNLOAD, DOWNLOAD_MOVED);
    }

    /**
     * Puts each of [holder]'s lists in the order 3-dot menu order lists (#705): the rows of a listed
     * kind first, in the list's order, the rest after them as Facebook had them. A row moves only
     * within its own list, and the rows of the top card stay where they are.
     */
    private static void order(Object holder, Shape read, List<String> order) throws IllegalAccessException {
        int changed = 0;
        for (Field field : read.lists) {
            Object value = field.get(holder);
            if (!(value instanceof List)) continue;
            @SuppressWarnings("unchecked")
            List<Object> rows = (List<Object>) value;
            List<String> kinds = new ArrayList<>(rows.size());
            for (Object row : rows) kinds.add(orderKind(read, row));
            List<Object> sorted = MenuOrder.sorted(rows, kinds, order);
            if (sorted == null) continue;
            MenuOrder.rewrite(rows, sorted);
            changed++;
        }
        if (changed == 0) return;
        HookStatus.bound(FAMILY, "post menu order");
        for (int i = 0; i < changed; i++) HookStatus.counted(FAMILY, ORDERED);
    }

    /**
     * [row]'s kind for the order: Facebook's kind, or for one of Hushfacebook's own rows the kind it
     * was added as, Playback speed's row by the object Keep the reel speed keeps. Null for any other.
     */
    @Nullable
    private static String orderKind(Shape read, @Nullable Object row) throws IllegalAccessException {
        String kind = read.kind(row);
        if (kind != null) return kind;
        String own = MenuOrder.ownKindOf(row);
        if (own != null) return own;
        return PostMenuSpeed.isRow(row) ? MenuOrder.PLAYBACK_SPEED : null;
    }

    /** How a holder of [holder]'s class is read, worked out once for the class. */
    static Shape shapeOf(Object holder, String metadata, String kindField, String firstPage)
            throws ReflectiveOperationException {
        Shape known = shape;
        if (known != null && known.holder == holder.getClass() && known.metadataName.equals(metadata)
                && known.kindName.equals(kindField) && known.firstPage.getName().equals(firstPage)) {
            return known;
        }
        Shape made = new Shape(holder.getClass(), metadata, kindField, firstPage);
        shape = made;
        return made;
    }

    /** The fields of a holder's class this reads, and how a row's kind is found. */
    static final class Shape {
        final Class<?> holder;
        final String metadataName;
        final String kindName;
        /** The holder's lists of rows. */
        final List<Field> lists = new ArrayList<>();
        /** The holder's fields for one row each, the ones that can be emptied. */
        final List<Field> rows = new ArrayList<>();
        final Field firstPage;
        private final Class<?> metadata;
        private final Field kind;
        /** The field of the row class seen last that holds its metadata, or null when it has none. */
        @Nullable
        private volatile Class<?> rowClass;
        @Nullable
        private volatile Field rowMetadata;

        Shape(Class<?> holder, String metadataName, String kindName, String firstPageName)
                throws ReflectiveOperationException {
            this.holder = holder;
            this.metadataName = metadataName;
            this.kindName = kindName;
            ClassLoader loader = holder.getClassLoader();
            metadata = Class.forName(metadataName, false, loader);
            kind = field(metadata, kindName);
            Field top = null;
            for (Class<?> type = holder; type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    int modifiers = field.getModifiers();
                    Class<?> held = field.getType();
                    if (Modifier.isStatic(modifiers) || held.isPrimitive()) continue;
                    field.setAccessible(true);
                    if (List.class.isAssignableFrom(held)) {
                        lists.add(field);
                        if (field.getName().equals(firstPageName)) top = field;
                    } else if (!Modifier.isFinal(modifiers) && !held.getName().startsWith("java.")) {
                        rows.add(field);
                    }
                }
            }
            if (top == null) throw new NoSuchFieldException(holder.getName() + " holds no list " + firstPageName);
            firstPage = top;
        }

        /** [row]'s kind, the enum constant's name, or null when it has none. */
        @Nullable
        String kind(@Nullable Object row) throws IllegalAccessException {
            if (row == null) return null;
            Field held = metadataOf(row.getClass());
            if (held == null) return null;
            Object meta = held.get(row);
            if (meta == null) return null;
            Object value = kind.get(meta);
            if (!(value instanceof Enum)) return null;
            String name = ((Enum<?>) value).name();
            return KIND.matcher(name).matches() ? name : null;
        }

        @Nullable
        private Field metadataOf(Class<?> type) {
            if (type == rowClass) return rowMetadata;
            Field found = null;
            for (Class<?> at = type; at != null && at != Object.class && found == null; at = at.getSuperclass()) {
                for (Field field : at.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers()) && field.getType() == metadata) {
                        field.setAccessible(true);
                        found = field;
                        break;
                    }
                }
            }
            rowMetadata = found;
            rowClass = type;
            return found;
        }

        private static Field field(Class<?> type, String name) throws NoSuchFieldException {
            for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
                try {
                    Field field = at.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                    // Declared higher up, if anywhere.
                }
            }
            throw new NoSuchFieldException(type.getName() + "." + name);
        }
    }

    /** The kinds the list offers: the ones Facebook has shown, the common ones, then any picked earlier. */
    public static List<String> choices() {
        Set<String> all = new LinkedHashSet<>(parse(Settings.SEEN_POST_MENU_ITEMS.savedValue()));
        all.addAll(COMMON);
        all.addAll(parse(Settings.HIDDEN_POST_MENU_ITEMS.savedValue()));
        return new ArrayList<>(all);
    }

    /** The kinds picked to keep out, as saved. */
    public static Set<String> hidden() {
        return parse(Settings.HIDDEN_POST_MENU_ITEMS.savedValue());
    }

    /** What {@link #hide(Collection)} did with a pick. */
    public enum Hidden {
        SAVED,
        /** The kinds need more than {@link #MAX_HIDDEN_CHARS}. Nothing was saved. */
        NO_ROOM,
        /** The phone didn't keep the write. The old list stands, live and on disk. */
        NOT_STORED
    }

    /**
     * Saves [kinds] as the ones to keep out, dropping anything that isn't a kind. When the kinds need
     * more than {@link #MAX_HIDDEN_CHARS}, it saves nothing and says so, so a picked kind is never lost
     * in silence.
     */
    public static Hidden hide(Collection<String> kinds) {
        String picked = join(kinds);
        String kept = clean(picked);
        if (count(kept) < count(picked)) return Hidden.NO_ROOM;
        return Settings.HIDDEN_POST_MENU_ITEMS.save(kept) ? Hidden.SAVED : Hidden.NOT_STORED;
    }

    /**
     * [saved] as the list of kinds to keep out is stored: each kind once, in order, as far as
     * {@link #MAX_HIDDEN_CHARS} reaches. A kind this build doesn't name is kept like any other, so the
     * rows of a newer Facebook come through a settings file.
     */
    public static String clean(@Nullable String saved) {
        StringBuilder list = new StringBuilder();
        // As written, so a settings file from an older build still reads as clean.
        for (String kind : parse(saved, false)) {
            int length = list.length() == 0 ? kind.length() : list.length() + 1 + kind.length();
            if (length > MAX_HIDDEN_CHARS) break;
            if (list.length() > 0) list.append(',');
            list.append(kind);
        }
        return list.toString();
    }

    /** Whether [list] is a list of kinds to keep out exactly as {@link #clean} stores it. */
    public static boolean isClean(@Nullable String list) {
        return list != null && list.equals(clean(list));
    }

    /** How many kinds [list] names. */
    public static int count(@Nullable String list) {
        return parse(list).size();
    }

    /** What the list calls [kind]: the row's words where they're known, else the kind read out in words. */
    public static String label(String kind) {
        if (isStoryKind(kind)) return storyLabel(kind);
        if (isHoldKind(kind)) return holdLabel(kind);
        switch (kind) {
            case "SEE_MORE": return L10n.t("Interested");
            case "SEE_LESS": return L10n.t("Not interested");
            // A post's menu says Manage your Feed, a reel's More sheet Your algorithm.
            case "TUNE_YOUR_ALGORITHM": return L10n.t("Manage your Feed / Your algorithm");
            case "SAVE": return L10n.t("Save");
            case "REPORT": return L10n.t("Report");
            case "CAST": return L10n.t("Cast");
            case "FAVORITE": return L10n.t("Add to Favorites");
            case "WAIST": return L10n.t("Why am I seeing this post?");
            case "NOTIFY": return L10n.t("Turn on notifications for this post");
            case "COPY_LINK": return L10n.t("Copy link");
            case "HIDE": return L10n.t("Hide post");
            case "SNOOZE": return L10n.t("Snooze");
            case "UNFOLLOW": return L10n.t("Unfollow");
            case "PLAYBACK_SPEED": return L10n.t("Playback speed");
            case "CAPTIONS_AND_TRANSLATIONS": return L10n.t("Captions");
            case "CLEAR_MODE": return L10n.t("Clear mode");
            case "AUTO_ADVANCE": return L10n.t("Scroll to next reel automatically");
            case "TRANSCRIPT": return L10n.t("Transcript");
            case "AUDIO_AND_LANGUAGE": return L10n.t("Audio and language");
            // A reel's More sheet names these rows by other words than its ids (588, 2026-11-21, #475).
            case "BEST_GUESS_POST": return L10n.t("Quality settings");
            case "OTHER": return L10n.t("Request community note");
            case "BUG": return L10n.t("Something went wrong");
            case SKIP_SILENT_PARTS: return L10n.t("Skip silent parts");
            case REMIX: return L10n.t("Remix this reel");
            default: return readable(kind);
        }
    }

    /**
     * What the list calls a story menu [kind], marked as a story's: the row's words for the rows #475
     * named, read off 589's and 590's menu builders, else its icon and number in words, as "Hide 98".
     */
    static String storyLabel(String kind) {
        String row;
        switch (kind) {
            case "STORY_MINUS_CIRCLE_104": row = L10n.t("Not interested"); break;
            case "STORY_SHARE_67": row = L10n.t("Share"); break;
            case "STORY_HIDE_7": row = L10n.t("Mute"); break;
            case "STORY_UNFOLLOW_55": row = L10n.t("Unfollow"); break;
            case "STORY_DOWNLOAD_2": row = L10n.t("Save photo or video"); break;
            case "STORY_REPORT_1": row = L10n.t("Report"); break;
            case "STORY_LINK_35": row = L10n.t("Copy link"); break;
            case "STORY_BUG_31": row = L10n.t("Something went wrong"); break;
            case "STORY_PLUS_CIRCLE_54": row = L10n.t("Create a story"); break;
            default: row = readable(kind.substring(STORY.length())); break;
        }
        return L10n.f("Stories: %1$s", row);
    }

    /** What the list calls a button under a held reel, marked as one (D#763). */
    static String holdLabel(String kind) {
        String name = kind.substring(HOLD.length());
        String row;
        switch (name) {
            case "SAVE": row = L10n.t("Save"); break;
            case "HIDE": row = L10n.t("Hide"); break;
            case "REPORT": row = L10n.t("Report"); break;
            case "SHOW_MORE": row = L10n.t("Interested"); break;
            case "SHOW_LESS": row = L10n.t("Not interested"); break;
            case "CLEAR_MODE": row = L10n.t("Clear mode"); break;
            case "PLAYBACK": row = L10n.t("Playback speed"); break;
            case "QUALITY": row = L10n.t("Quality settings"); break;
            case "CAPTIONS": row = L10n.t("Captions"); break;
            case "REELS_SOUND_SETTING": row = L10n.t("Reels sound"); break;
            case "COPY_TEXT": row = L10n.t("Copy caption"); break;
            default: row = readable(name); break;
        }
        return L10n.f("Long press: %1$s", row);
    }

    /**
     * [kind] in words, as ASK_META_AI reads "Ask meta ai", without an fb_control_type_ wrapping
     * the kind kept (#475): FB_CONTROL_TYPE_VIEW_EDIT_PRIVACY reads "View edit privacy".
     */
    static String readable(String kind) {
        String bare = kind;
        for (String wrap : KIND_WRAPS) {
            if (bare.startsWith(wrap) && bare.length() > wrap.length()) {
                bare = bare.substring(wrap.length());
                break;
            }
        }
        String words = bare.replace('_', ' ').trim().toLowerCase(Locale.ROOT);
        return words.isEmpty() ? kind : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** Writes down the kinds in [kinds] it hadn't yet, up to [SEEN_LIMIT], in the order they came. */
    static void remember(List<String> kinds) {
        Set<String> known = seen;
        if (known == null) known = parse(Settings.SEEN_POST_MENU_ITEMS.savedValue());
        Set<String> grown = null;
        for (String kind : kinds) {
            Set<String> current = grown != null ? grown : known;
            if (current.contains(kind) || current.size() >= SEEN_LIMIT) continue;
            if (grown == null) grown = new LinkedHashSet<>(known);
            grown.add(kind);
        }
        if (grown == null) {
            seen = known;
            return;
        }
        seen = Collections.unmodifiableSet(grown);
        Settings.SEEN_POST_MENU_ITEMS.save(join(grown));
    }

    /** Forgets the cached kinds and holder shape, so the next menu reads them again. Tests only. */
    static void forgetForTests() {
        seen = null;
        shape = null;
        twoStepField = null;
        logged = false;
        reelModels.clear();
        reelIds.clear();
        reelIcons.clear();
        reelModelClass = null;
        reelIdName = null;
        storyFields.clear();
        sheetRows.remove();
    }

    /**
     * The kinds in a saved list, in order, each once, a kind an older build wrote down read as this
     * one names it. Anything that isn't a kind is dropped.
     */
    static Set<String> parse(@Nullable String saved) {
        return parse(saved, true);
    }

    private static Set<String> parse(@Nullable String saved, boolean renamed) {
        Set<String> kinds = new LinkedHashSet<>();
        if (saved == null) return kinds;
        for (String part : saved.split(",")) {
            String kind = part.trim();
            if (KIND.matcher(kind).matches()) kinds.add(renamed && OLD_REMIX.equals(kind) ? REMIX : kind);
        }
        return kinds;
    }

    static String join(Collection<String> kinds) {
        return String.join(",", kinds);
    }
}
