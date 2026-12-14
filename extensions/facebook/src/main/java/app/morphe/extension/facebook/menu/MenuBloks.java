/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.profile.BloksFacts;
import app.morphe.extension.facebook.profile.BloksNode;
import app.morphe.extension.facebook.profile.ProfileNotes;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Hide Menu promotions patch asks each time a Bloks node hands out its children (#445).
 *
 * <p>On some accounts Facebook draws the top of its Menu as one Bloks view, its server-sent layout:
 * the profile card, Create Facebook Page under it, then Your shortcuts. Every Bloks node keeps its
 * attributes in a SparseArray, as {@link ProfileNotes} reads them, and the patch hands every list the
 * node class's child getters return to {@link #children}, and every attribute the node's attribute
 * walk hands a visitor to {@link #visited}. 586's renderer reaches the profile card's lists only
 * through that walk. No title names the parts, but strings inside them do: the test key of the
 * profile row, the test key of the Create Facebook Page row, and the addresses Your shortcuts loads
 * its tiles from and each tile opens.
 *
 * <p>A child leaves a list only when something below it names a hidden part, nothing below it names
 * the profile row, and a child beside it holds the profile row. On 586 that's the Create Facebook Page
 * card next to the profile row in the switcher, and the Your shortcuts section next to the profile
 * section in the Menu's top column. A list higher up holds the profile row and the hidden part in one
 * child and stays whole, and a list lower down has no profile row in it, so the profile card and the
 * rest of the Menu draw as before. A node's answer is kept by the node, since the getters and the walk
 * run on every layout pass, about 600 times a second while the Menu scrolls (S22 pass 30), and so is
 * whether it was counted, so a part left out on every pass is counted and logged once. With every
 * switch off a list only goes past {@link MenuName#read}, and the hook isn't counted as run.
 *
 * <p>The number by your name at the top of the Menu, which counts what's new on your other profiles
 * (#605), is a native template node in the same view, with no text naming it either. Beside it sit
 * the nodes that log it as it shows, one of them an {@code fb_badging_event} for the
 * {@code menu_profile} position and one the switcher's own {@code mini_switcher_ep_badge_count}. The
 * dot on the same arrow by your name at the top of your own profile comes the same way, in the
 * header the server draws there, and not from the native arrow {@code TabBadges.switcherCount}
 * reaches. While Hide the Menu tab badge is on, a node holding the switcher's count logger, or a
 * badging event for a spot whose name says profile, in its own lists leaves whatever list it's in,
 * however short. A badge logged for any other spot, a shortcut or a row in the switcher's sheet,
 * stays.
 *
 * <p>Every list also goes past {@link MenuName#read}, which keeps your name from the same view so a
 * big font doesn't break a word of it (#605).
 *
 * <p>It fails open: every switch off, a pause, settings that aren't ready, or any failure in here,
 * and the list goes back as Facebook made it.
 */
public final class MenuBloks {
    /** The test key of the profile row at the top of the Menu, which every hidden part sits beside. */
    static final String PROFILE_ROW = "condensed_switcher_profile_test_key";

    /** The test key of the Create Facebook Page row. */
    static final String CREATE_PAGE = "condensed_switcher_create_another_profile_key";

    /** What Your shortcuts' placeholder loads its tiles from, and what each tile opens. */
    static final String[] SHORTCUTS = {
            "/product_engagement/load_shortcuts",
            "/product_engagement/shortcuts_bottom_sheet",
    };

    /** The counter route: the parts of the Menu's Bloks view left out. */
    static final String ROUTE = "Menu Bloks";

    /** What a left-out Create Facebook Page card is counted under. */
    static final String CREATE_PAGE_HIDDEN = "Create Facebook Page";

    /**
     * What the nodes beside the badge on the arrow by your name hold (#605): the name of the event
     * one logs as the badge shows, the field naming the badge's spot in that event's fields, and
     * the word every spot on that arrow has in its name ({@code menu_profile} at the top of the
     * Menu, {@code profile_page} on your profile).
     */
    static final String BADGE_EVENT = "fb_badging_event";
    static final String BADGE_POSITION = "\"badge_position\":\"";
    static final String PROFILE_SPOT = "profile";

    /** The event the account switcher logs its own count on the arrow under. */
    static final String SWITCHER_COUNT = "mini_switcher_ep_badge_count";

    /** What a left-out badge by your name is counted under. */
    static final String PROFILE_BADGE_HIDDEN = "badge by your name";

    /** The Hook status name of the hook. */
    static final String HOOK = "Menu Bloks children";

    /** How far below a list's child its strings are read. */
    static final int DEPTH = 40;

    /** What a node holds somewhere at or below it, as bits. */
    static final int HOLDS_PROFILE_ROW = 1;
    static final int HOLDS_CREATE_PAGE = 2;
    static final int HOLDS_SHORTCUTS = 4;

    /** Each node's bits, for a node the patch didn't give {@link BloksNode}. Bloks nodes keep Object's identity equality, so this is by node. */
    private static final Map<Object, Integer> HOLDS = Collections.synchronizedMap(new WeakHashMap<>());

    /** Whether each node is the badge by your name, by node the same way. */
    private static final Map<Object, Boolean> BADGES = Collections.synchronizedMap(new WeakHashMap<>());

    /** The nodes counted as left out, for a node the patch didn't give {@link BloksNode}. */
    private static final Map<Object, Boolean> COUNTED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Whether any switch this hook hides something for is on: the badge by your name, Create Facebook Page, Your shortcuts. */
    public static final BloksFacts.Switches SWITCHES = new BloksFacts.Switches(() ->
            Settings.HIDE_MENU_TAB_BADGE.get() || Settings.HIDE_MENU_CREATE_PAGE.get() || Settings.HIDE_MENU_SHORTCUTS.get());

    private MenuBloks() {
    }

    /**
     * Injection point, right after a Bloks node's attribute walk reads each attribute, before its
     * visitor gets it: the attribute, or a list attribute without a hidden part of the Menu. Never
     * throws.
     */
    public static Object visited(@Nullable Object value) {
        return value instanceof List ? children((List<?>) value) : value;
    }

    /**
     * Injection point, before every return of the Bloks node class's child getters: the list the
     * getter would return, or the same list without a hidden part of the Menu. Never throws.
     */
    public static List<?> children(@Nullable List<?> list) {
        try {
            if (list == null || list.isEmpty() || !Utils.settingsReady()) return list;
            MenuName.read(list);
            if (!SWITCHES.on()) return list;
            HookStatus.invoked(FamilyNames.MENU_PROMOTIONS);
            List<?> shown = Settings.HIDE_MENU_TAB_BADGE.get() ? withoutProfileBadge(list) : list;
            if (shown.size() < 2) return shown;
            int hidden = (Settings.HIDE_MENU_CREATE_PAGE.get() ? HOLDS_CREATE_PAGE : 0)
                    | (Settings.HIDE_MENU_SHORTCUTS.get() ? HOLDS_SHORTCUTS : 0);
            if (hidden == 0) return shown;
            int size = shown.size();
            int[] holds = new int[size];
            boolean profileRow = false;
            for (int index = 0; index < size; index++) {
                holds[index] = holds(shown.get(index), 0);
                if ((holds[index] & HOLDS_PROFILE_ROW) != 0) profileRow = true;
            }
            if (!profileRow) return shown;
            List<Object> kept = null;
            for (int index = 0; index < size; index++) {
                int part = (holds[index] & HOLDS_PROFILE_ROW) == 0 ? holds[index] & hidden : 0;
                if (part != 0) {
                    if (kept == null) kept = new ArrayList<>(shown.subList(0, index));
                    HookStatus.bound(FamilyNames.MENU_PROMOTIONS, HOOK);
                    if (BloksFacts.firstLeftOut(shown.get(index), BloksFacts.MENU_COUNTED, COUNTED)) {
                        String reason = (part & HOLDS_CREATE_PAGE) != 0 ? CREATE_PAGE_HIDDEN : MenuSections.SHORTCUTS_HIDDEN;
                        FeedFilterCounters.removed(ROUTE, 1, reason);
                        Logger.printDebug(() -> "Menu Bloks: left out " + reason);
                    }
                } else if (kept != null) {
                    kept.add(shown.get(index));
                }
            }
            return kept == null ? shown : kept;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MENU_PROMOTIONS, HOOK, failure);
            Logger.printException(() -> "Menu Bloks: could not read a Bloks node's children", failure);
            return list;
        }
    }

    /**
     * The bits [value] holds: a string by what it names, a Bloks node by everything below it. A node
     * the patch reached keeps its bits itself; another node's go in a map.
     */
    static int holds(@Nullable Object value, int depth) throws IllegalAccessException {
        if (value instanceof String) return names((String) value);
        if (value == null || depth > DEPTH || value instanceof Number || value instanceof Boolean) return 0;
        if (value instanceof BloksNode) {
            int facts = ((BloksNode) value).hushfacebookFacts();
            if ((facts & BloksFacts.HOLDS_KNOWN) != 0) return (facts >>> BloksFacts.HOLDS_SHIFT) & BloksFacts.HOLDS_MASK;
            int holds = holdsBelow(((BloksNode) value).hushfacebookAttributes(), depth);
            BloksFacts.add(value, BloksFacts.HOLDS_KNOWN | (holds << BloksFacts.HOLDS_SHIFT));
            return holds;
        }
        Field field = ProfileNotes.attributes(value.getClass());
        if (field == null) return 0;
        Integer known = HOLDS.get(value);
        if (known != null) return known;
        int holds = holdsBelow((SparseArray<?>) field.get(value), depth);
        HOLDS.put(value, holds);
        return holds;
    }

    /** The bits a node at [depth] holds through its [attributes]. */
    private static int holdsBelow(@Nullable SparseArray<?> attributes, int depth) throws IllegalAccessException {
        int holds = 0;
        if (attributes != null) {
            for (int index = 0, size = attributes.size(); index < size; index++) {
                Object attribute = attributes.valueAt(index);
                if (attribute instanceof List) {
                    List<?> items = (List<?>) attribute;
                    for (int at = 0, count = items.size(); at < count; at++) {
                        holds |= holds(items.get(at), depth + 1);
                    }
                } else {
                    holds |= holds(attribute, depth + 1);
                }
            }
        }
        return holds;
    }

    /** The bits one string names. */
    static int names(String text) {
        int names = 0;
        if (text.equals(PROFILE_ROW)) names |= HOLDS_PROFILE_ROW;
        if (text.equals(CREATE_PAGE)) names |= HOLDS_CREATE_PAGE;
        for (String address : SHORTCUTS) {
            if (text.contains(address)) {
                names |= HOLDS_SHORTCUTS;
                break;
            }
        }
        return names;
    }

    /**
     * [list] without the badge on the arrow by your name, at the top of the Menu or of your profile,
     * or [list] itself when it holds none. That badge is a node of its own, often the only child of
     * its list, so the list can come back empty.
     */
    static List<?> withoutProfileBadge(List<?> list) throws IllegalAccessException {
        List<Object> kept = null;
        for (int index = 0, size = list.size(); index < size; index++) {
            Object child = list.get(index);
            if (isProfileBadge(child)) {
                if (kept == null) kept = new ArrayList<>(list.subList(0, index));
                HookStatus.bound(FamilyNames.MENU_PROMOTIONS, HOOK);
                if (BloksFacts.firstLeftOut(child, BloksFacts.MENU_COUNTED, COUNTED)) {
                    FeedFilterCounters.removed(ROUTE, 1, PROFILE_BADGE_HIDDEN);
                    Logger.printDebug(() -> "Menu Bloks: left out the " + PROFILE_BADGE_HIDDEN);
                }
            } else if (kept != null) {
                kept.add(child);
            }
        }
        return kept == null ? list : kept;
    }

    /**
     * Whether [node] is the badge by your name: one of the nodes in its own lists logs
     * {@link #SWITCHER_COUNT}, or {@link #BADGE_EVENT} for a spot named with {@link #PROFILE_SPOT}.
     * That logging node, its siblings and whatever holds the badge further up aren't it, so each of
     * those stays.
     */
    static boolean isProfileBadge(@Nullable Object node) throws IllegalAccessException {
        if (node instanceof BloksNode) {
            int facts = ((BloksNode) node).hushfacebookFacts();
            if ((facts & BloksFacts.BADGE_KNOWN) != 0) return (facts & BloksFacts.BADGE) != 0;
            boolean badge = holdsTheProfileBadge(((BloksNode) node).hushfacebookAttributes());
            BloksFacts.add(node, BloksFacts.BADGE_KNOWN | (badge ? BloksFacts.BADGE : 0));
            return badge;
        }
        SparseArray<?> attributes = BloksFacts.attributesOf(node);
        if (attributes == null) return false;
        Boolean known = BADGES.get(node);
        if (known != null) return known;
        boolean badge = holdsTheProfileBadge(attributes);
        BADGES.put(node, badge);
        return badge;
    }

    /** Whether one of the nodes in a node's own lists, its [attributes], logs the badge by your name. */
    private static boolean holdsTheProfileBadge(@Nullable SparseArray<?> attributes) throws IllegalAccessException {
        if (attributes == null) return false;
        boolean badge = false;
        for (int index = 0, size = attributes.size(); index < size && !badge; index++) {
            Object attribute = attributes.valueAt(index);
            if (!(attribute instanceof List)) continue;
            List<?> items = (List<?>) attribute;
            for (int at = 0, count = items.size(); at < count && !badge; at++) {
                badge = logsTheProfileBadge(items.get(at));
            }
        }
        return badge;
    }

    private static boolean logsTheProfileBadge(@Nullable Object node) throws IllegalAccessException {
        SparseArray<?> attributes = BloksFacts.attributesOf(node);
        if (attributes == null) return false;
        boolean event = false;
        boolean position = false;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object attribute = attributes.valueAt(index);
            if (!(attribute instanceof String)) continue;
            String text = (String) attribute;
            if (text.equals(SWITCHER_COUNT)) return true;
            if (text.equals(BADGE_EVENT)) event = true;
            else if (namesAProfileSpot(text)) position = true;
        }
        return event && position;
    }

    /** Whether [fields], a logging node's JSON, puts its badge in a spot whose name holds {@link #PROFILE_SPOT}. */
    static boolean namesAProfileSpot(String fields) {
        int at = fields.indexOf(BADGE_POSITION);
        if (at < 0) return false;
        int start = at + BADGE_POSITION.length();
        int end = fields.indexOf('"', start);
        return end > start && fields.substring(start, end).contains(PROFILE_SPOT);
    }

    /** Forgets every node's answer, for tests. */
    static void forgetForTests() {
        HOLDS.clear();
        BADGES.clear();
        COUNTED.clear();
        SWITCHES.changed();
        MenuName.forgetForTests();
    }
}
