/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Hide profile notes patch asks each time a Bloks node hands out its children.
 *
 * <p>Facebook draws the top of a profile with Bloks, its server-sent layout. Every Bloks node keeps
 * its attributes in a SparseArray, and the note bubble on the profile picture is a node like any
 * other: on 584 it's the last of the three children stacked over the picture. What tells it apart
 * is a script in its own attributes. Its tap action names
 * {@code com.bloks.www.bloks.profile.note.self_note.tap_action.async} on your own profile, and the
 * action that loads a bubble's content names
 * {@code com.bloks.www.bloks.profile.async.fetch.note_bubble}. The patch hands every list the node
 * class's child getters return to {@link #children}, and while the switch is on that answers the
 * list without those nodes, so Facebook never draws the bubble or loads its content.
 *
 * <p>The Send a gift button on someone else's profile (#576) goes the same way under its own switch.
 * Its node is told apart by what its own scripts open: one of Facebook's gift addresses, a Bloks
 * app whose name holds "gift", or a name holding both "profile" and "gift", the way the note
 * bubble's names its entry point. That button never showed on the accounts this was written
 * against, so what it opens is read from the gift addresses 588 knows, and every node left out is
 * counted under {@link #GIFT_REASON} and logged with what it named.
 *
 * <p>The Message, Add friend and Follow buttons at the top of profiles and Pages (#564) go the same
 * way under switches of their own, told apart by {@link ProfileButtons} from the type of the action
 * their scripts run.
 *
 * <p>Only a node's own string attributes are read, never the ones of its children, so a node that
 * holds the bubble somewhere below it, the profile picture's stack among them, is kept. A node's
 * answer is kept by the node, since the getters run on every layout pass, about 600 times a second
 * while a profile or the Menu scrolls (S22 pass 30), and so is whether it was counted, so a node left
 * out on every pass is counted and logged once. With every switch off the hook hands the list back
 * after one read ({@link #SWITCHES}) and isn't counted as run.
 *
 * <p>It fails open: switches off, a pause, settings that aren't ready, or any failure in here, and
 * the list goes back as Facebook made it.
 */
public final class ProfileNotes {
    /** The diagnostic counter route: the note nodes left out. */
    static final String ROUTE = "Profile notes";

    /** What a node's string attribute names when the node is a note bubble or loads one. */
    static final String[] MARKERS = {
            "com.bloks.www.bloks.profile.note.",
            "com.bloks.www.bloks.profile.async.fetch.note_bubble",
    };

    /** What a left-out node is counted under. */
    static final String REASON = "note bubble";

    /** What a node's string attribute names when the node sends a gift: Facebook's gift addresses. */
    static final String[] GIFT_ROUTES = {
            "fb://gift/",
            "/gifts/start",
    };

    /** A Bloks app whose name holds "gift", or a quoted name holding both "profile" and "gift". */
    static final Pattern GIFT_ACTION = Pattern.compile(
            "com\\.bloks\\.www\\.[\\w.]*gift|\"(?=[a-z_.]*profile)(?=[a-z_.]*gift)[a-z_.]+\"",
            Pattern.CASE_INSENSITIVE);

    /** What a left-out gift button is counted under. */
    static final String GIFT_REASON = "gift button";

    /** What a node is, as bits. */
    static final int NOTE = 1;
    static final int GIFT = 2;

    /** Each class's attribute field, or {@link #NO_FIELD} for a class that has none. */
    private static final Map<Class<?>, Object> ATTRIBUTES = new ConcurrentHashMap<>();
    private static final Object NO_FIELD = new Object();

    /** The test seam: each ask for a class's attribute field, the way into reading a node by reflection. */
    private static int lookups;

    /** Each node's bits, for a node the patch didn't give {@link BloksNode}. Bloks nodes keep Object's identity equality, so this is by node. */
    private static final Map<Object, Integer> KINDS = Collections.synchronizedMap(new WeakHashMap<>());

    /** The nodes counted as left out, for a node the patch didn't give {@link BloksNode}. */
    private static final Map<Object, Boolean> COUNTED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Whether any switch this hook reads is on: the note, the gift, and the three {@link ProfileButtons} read. */
    public static final BloksFacts.Switches SWITCHES = new BloksFacts.Switches(() ->
            Settings.HIDE_PROFILE_NOTES.get() || Settings.HIDE_PROFILE_GIFTS.get() || ProfileButtons.switches() != 0);

    private ProfileNotes() {
    }

    /**
     * Injection point, before every return of the Bloks node class's child getters: the list the
     * getter would return, or the same list without its note bubble, its gift button, or the
     * Message, Add friend and Follow buttons {@link ProfileButtons} reads, each while its switch is
     * on. Never throws.
     */
    public static List<?> children(@Nullable List<?> list) {
        try {
            if (!SWITCHES.on() || list == null || list.isEmpty()) return list;
            HookStatus.invoked(FamilyNames.PROFILE_NOTES);
            int hidden = (Settings.HIDE_PROFILE_NOTES.get() ? NOTE : 0) | (Settings.HIDE_PROFILE_GIFTS.get() ? GIFT : 0);
            int buttons = ProfileButtons.switches();
            if (hidden == 0 && buttons == 0) return list;
            int size = list.size();
            List<Object> kept = null;
            int notes = 0;
            int gifts = 0;
            int messages = 0;
            int friends = 0;
            int follows = 0;
            for (int index = 0; index < size; index++) {
                Object child = list.get(index);
                int kind = hidden == 0 ? 0 : kindOf(child) & hidden;
                String button = kind == 0 ? ProfileButtons.hiddenAs(child, buttons) : null;
                if (kind != 0 || button != null) {
                    if (kept == null) kept = new ArrayList<>(list.subList(0, index));
                    if (!BloksFacts.firstLeftOut(child, BloksFacts.PROFILE_COUNTED, COUNTED)) continue;
                    if ((kind & NOTE) != 0) notes++;
                    else if (kind != 0) gifts++;
                    else if (ProfileButtons.MESSAGE_REASON.equals(button)) messages++;
                    else if (ProfileButtons.ADD_FRIEND_REASON.equals(button)) friends++;
                    else follows++;
                } else if (kept != null) {
                    kept.add(child);
                }
            }
            if (kept == null) return list;
            if (notes > 0) FeedFilterCounters.removed(ROUTE, notes, REASON);
            if (gifts > 0) FeedFilterCounters.removed(ROUTE, gifts, GIFT_REASON);
            if (messages > 0) FeedFilterCounters.removed(ProfileButtons.ROUTE, messages, ProfileButtons.MESSAGE_REASON);
            if (friends > 0) FeedFilterCounters.removed(ProfileButtons.ROUTE, friends, ProfileButtons.ADD_FRIEND_REASON);
            if (follows > 0) FeedFilterCounters.removed(ProfileButtons.ROUTE, follows, ProfileButtons.FOLLOW_REASON);
            int leftNotes = notes;
            int leftGifts = gifts;
            int leftButtons = messages + friends + follows;
            if (leftNotes + leftGifts + leftButtons > 0) {
                Logger.printDebug(() -> "Profile notes: left out " + leftNotes + " note bubble node(s), "
                        + leftGifts + " gift button node(s) and " + leftButtons + " profile button node(s)");
            }
            return kept;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_NOTES, "Bloks children", failure);
            Logger.printException(() -> "Profile notes: could not read a Bloks node's children", failure);
            return list;
        }
    }

    /** Whether [node] is a Bloks node whose own string attributes name a note bubble. */
    static boolean isNote(@Nullable Object node) throws IllegalAccessException {
        return (kindOf(node) & NOTE) != 0;
    }

    /**
     * What [node] is, as bits: {@link #NOTE} when its own string attributes name a note bubble,
     * {@link #GIFT} when they name a gift. 0 for anything else, a child that isn't a node included.
     */
    static int kindOf(@Nullable Object node) throws IllegalAccessException {
        if (node == null || node instanceof String || node instanceof Number || node instanceof Boolean) return 0;
        if (node instanceof BloksNode) {
            int facts = ((BloksNode) node).hushfacebookFacts();
            if ((facts & BloksFacts.KIND_KNOWN) != 0) return (facts >>> BloksFacts.KIND_SHIFT) & BloksFacts.KIND_MASK;
            int kind = kindFrom(((BloksNode) node).hushfacebookAttributes(), node, "hushfacebookAttributes");
            BloksFacts.add(node, BloksFacts.KIND_KNOWN | (kind << BloksFacts.KIND_SHIFT));
            return kind;
        }
        Field field = attributes(node.getClass());
        if (field == null) return 0;
        Integer known = KINDS.get(node);
        if (known != null) return known;
        int kind = kindFrom((SparseArray<?>) field.get(node), node, field.getName());
        KINDS.put(node, kind);
        return kind;
    }

    /** What a node is by its [attributes], read through [where]. */
    private static int kindFrom(@Nullable SparseArray<?> attributes, Object node, String where) {
        int kind = namesANote(attributes) ? NOTE : 0;
        String gift = giftNamedBy(attributes);
        if (kind == 0 && gift != null) kind = GIFT;
        if (kind != 0) HookStatus.bound(FamilyNames.PROFILE_NOTES, node.getClass().getName() + "#" + where);
        if (kind == GIFT) Logger.printDebug(() -> "Profile notes: a gift button names " + gift);
        return kind;
    }

    /** The first of [attributes]' string values that names a gift, cut to 200 characters, or null. */
    @Nullable
    static String giftNamedBy(@Nullable SparseArray<?> attributes) {
        if (attributes == null) return null;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof String)) continue;
            String text = (String) value;
            boolean named = GIFT_ACTION.matcher(text).find();
            for (String route : GIFT_ROUTES) {
                named |= text.contains(route);
            }
            if (named) return text.length() > 200 ? text.substring(0, 200) : text;
        }
        return null;
    }

    /** Whether one of [attributes]' string values holds a marker. */
    static boolean namesANote(@Nullable SparseArray<?> attributes) {
        if (attributes == null) return false;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof String)) continue;
            String text = (String) value;
            for (String marker : MARKERS) {
                if (text.contains(marker)) return true;
            }
        }
        return false;
    }

    /** [type]'s SparseArray field, its own or a superclass's, or null when it has none. */
    @Nullable
    public static Field attributes(Class<?> type) {
        lookups++;
        Object known = ATTRIBUTES.get(type);
        if (known == null) {
            known = NO_FIELD;
            search:
            for (Class<?> owner = type; owner != null && owner != Object.class; owner = owner.getSuperclass()) {
                for (Field field : owner.getDeclaredFields()) {
                    if (field.getType() != SparseArray.class || Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    known = field;
                    break search;
                }
            }
            ATTRIBUTES.put(type, known);
        }
        return known == NO_FIELD ? null : (Field) known;
    }

    /** How many times a hook asked for a class's attribute field, for tests. Not exact across threads. */
    static int lookupsForTests() {
        return lookups;
    }

    /** Forgets every class and node answer, for tests. */
    static void forgetForTests() {
        ATTRIBUTES.clear();
        KINDS.clear();
        COUNTED.clear();
        SWITCHES.changed();
        lookups = 0;
    }
}
