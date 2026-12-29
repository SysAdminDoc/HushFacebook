/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Add friend and Follow on people in search results drawn as native templates (#778).
 *
 * <p>Facebook 589 draws every person in search results, and 591 some of them, as a native template:
 * a tree of the same nodes Bloks uses, each with a template type. A button's tap is an action node
 * kept in the button's attributes, and the action's type says what the tap does: send a friend
 * request, follow, unfollow. The patch reads from the app which types those are (they change with
 * every build) and fills in the three methods below. The child lists the Bloks node class hands out
 * already go through {@link ProfileNotes}, so {@link ProfileButtons#hiddenAs} asks here first, and a
 * node whose tap sends a friend request, or follows or unfollows, is left out of its list while its
 * switch is on. The row around it keeps its own tap, which opens the person.
 *
 * <p>Not every node comes out of a child list: the second S22 pass on 591 still showed Add friend on
 * the People tab with no line logged from here. So the one method that turns any template node into
 * a component asks {@link #leftOut} too, right before it draws the node, and draws nothing for such a
 * button. With Debug logging on, the first template nodes holding an action are named once each.
 *
 * <p>Only the send action counts as Add friend, so Friends, Requested and Respond, which run other
 * actions, stay. Follow and Following both go with the Follow switch.
 */
public final class TemplateButtons {
    /** What a node is, as kept in its {@link BloksFacts} bits. */
    static final int NONE = 0;
    static final int ADD_FRIEND = 1;
    static final int FOLLOW = 2;

    /** How far into actions inside actions a button's tap is read. */
    static final int ACTION_DEPTH = 4;

    /** How many entries of one list attribute are read. */
    static final int LIST_ENTRIES = 32;

    /** How many kinds of template button the Debug log names, each once. */
    static final int NOTED_LIMIT = 24;

    @Nullable
    private static volatile Types types;
    private static volatile boolean logged;

    /** Each kind of template button the Debug log named: its type and the action types its tap runs. */
    private static final Set<String> NOTED = Collections.synchronizedSet(new HashSet<>());

    private TemplateButtons() {
    }

    /**
     * Injection point, in the one method that turns a native template node into a component, right
     * before it asks the component registry (#778): true when [node] is a button whose tap sends a
     * friend request while Add friend on profiles is on, or follows or unfollows while Follow on
     * profiles and Pages is on. The method then draws the empty component it draws for a node marked
     * gone, so the button takes no room, wherever its node came from. Never throws.
     */
    public static boolean leftOut(@Nullable Object node) {
        try {
            if (node == null || !ProfileNotes.SWITCHES.on()) return false;
            int buttons = ProfileButtons.switches() & (ProfileButtons.ADD_FRIEND | ProfileButtons.FOLLOW);
            if (buttons == 0) return false;
            HookStatus.invoked(FamilyNames.PROFILE_NOTES);
            String reason = hiddenAs(node, buttons);
            if (reason == null) return false;
            if (BloksFacts.firstLeftOut(node, BloksFacts.PROFILE_COUNTED, COUNTED)) {
                FeedFilterCounters.removed(ProfileButtons.ROUTE, 1, reason);
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_NOTES, "native template component", failure);
            Logger.printException(() -> "Profile buttons: could not read a native template node", failure);
            return false;
        }
    }

    /** The nodes counted as left out at the component builder, for a node the patch didn't give BloksNode. */
    private static final Map<Object, Boolean> COUNTED = Collections.synchronizedMap(new WeakHashMap<>());

    /** How long without a container drawn ends a burst of them. */
    static final long BURST_GAP_MS = 1_500;

    /** How many bursts of containers the Debug log sums up. */
    static final int BURSTS_LOGGED = 40;

    private static final Object BURST_LOCK = new Object();
    private static long burstStart;
    private static long burstLast;
    private static int burstBloks;
    private static int burstTemplates;
    private static int burstsLogged;

    /**
     * Injection point, in Facebook's native template container (FBNTContainerComponentSpec) right
     * after it asks its model for a Bloks payload (#778): [bloks] is the payload, which the container
     * draws as Bloks, or null, when it draws a native template. With Debug logging on, the containers
     * drawn close together are summed up as one burst, logged when the next burst starts, so opening
     * a screen such as search results shows which way its rows were drawn. Changes nothing and never
     * throws.
     */
    public static void containerDrawn(@Nullable Object bloks) {
        try {
            if (!Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
            String ended = burst(bloks != null, System.currentTimeMillis());
            if (ended != null) Logger.printDebug(() -> "Profile buttons: native template containers " + ended);
        } catch (Throwable failure) {
            Logger.printException(() -> "Profile buttons: could not count a native template container", failure);
        }
    }

    /**
     * Counts one container drawn at [now], as Bloks when [asBloks]: the summary of the burst it ends,
     * when it's the first after a gap of {@link #BURST_GAP_MS}, or null.
     */
    @Nullable
    static String burst(boolean asBloks, long now) {
        synchronized (BURST_LOCK) {
            String ended = null;
            if (burstStart != 0 && now - burstLast > BURST_GAP_MS) {
                if (burstsLogged < BURSTS_LOGGED) {
                    burstsLogged++;
                    ended = "drew " + burstBloks + " as Bloks and " + burstTemplates + " as templates in "
                            + (burstLast - burstStart) + " ms";
                }
                burstStart = 0;
            }
            if (burstStart == 0) {
                burstStart = now;
                burstBloks = 0;
                burstTemplates = 0;
            }
            burstLast = now;
            if (asBloks) burstBloks++;
            else burstTemplates++;
            return ended;
        }
    }

    /** The template types of the friend request action, comma separated. Filled in by the patch. */
    static String addFriendTypes() {
        return "";
    }

    /** The template types of the follow and unfollow actions, comma separated. Filled in by the patch. */
    static String followTypes() {
        return "";
    }

    /** Every template type the app runs as an action, comma separated. Filled in by the patch. */
    static String actionTypes() {
        return "";
    }

    /**
     * What [node] is left out as under [switches] ({@link ProfileButtons}' bits), or null when it
     * stays: {@link ProfileButtons#ADD_FRIEND_REASON} for a button whose tap sends a friend request
     * while the Add friend switch is on, {@link ProfileButtons#FOLLOW_REASON} for one whose tap
     * follows or unfollows while the Follow switch is on.
     */
    @Nullable
    static String hiddenAs(@Nullable Object node, int switches) throws IllegalAccessException {
        if (!(node instanceof TemplateNode)
                || (switches & (ProfileButtons.ADD_FRIEND | ProfileButtons.FOLLOW)) == 0) return null;
        int kind = kindOf(node);
        String reason = null;
        if (kind == ADD_FRIEND && (switches & ProfileButtons.ADD_FRIEND) != 0) reason = ProfileButtons.ADD_FRIEND_REASON;
        if (kind == FOLLOW && (switches & ProfileButtons.FOLLOW) != 0) reason = ProfileButtons.FOLLOW_REASON;
        if (reason != null && !logged) {
            logged = true;
            String why = reason;
            Logger.printDebug(() -> "Profile buttons: left a native template button out (" + why + ")");
        }
        return reason;
    }

    /** Which button [node] is, read once and kept in the node when it can keep it. */
    static int kindOf(Object node) throws IllegalAccessException {
        int facts = BloksFacts.of(node);
        if ((facts & BloksFacts.TEMPLATE_KNOWN) != 0) {
            return (facts >>> BloksFacts.TEMPLATE_SHIFT) & BloksFacts.TEMPLATE_MASK;
        }
        Types known = types();
        int kind = known.empty() ? NONE : read(node, known);
        BloksFacts.add(node, BloksFacts.TEMPLATE_KNOWN | (kind << BloksFacts.TEMPLATE_SHIFT));
        return kind;
    }

    /**
     * Which button [node] is: an action itself is none (an action list inside a tap never loses an
     * entry), and anything else is what the first friend or follow action among its attributes says,
     * looking into actions that hold other actions. A node's children and the rest of its nodes are
     * never looked into, so the row around a button keeps its place.
     */
    private static int read(Object node, Types known) throws IllegalAccessException {
        if (known.action(((TemplateNode) node).hushfacebookTemplateType())) return NONE;
        SparseArray<?> attributes = BloksFacts.attributesOf(node);
        int kind = actionIn(attributes, known, 0);
        note(node, attributes, known, kind);
        return kind;
    }

    /**
     * Names in the Debug log, once each and only the first {@link #NOTED_LIMIT}, a template node
     * holding an action among its attributes: its type, the action types its tap runs, the addresses
     * they send to and whether it's left out, so a device run shows which buttons a screen draws and
     * what their taps do.
     */
    private static void note(Object node, @Nullable SparseArray<?> attributes, Types known, int kind)
            throws IllegalAccessException {
        if (attributes == null || NOTED.size() >= NOTED_LIMIT || !Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
        List<Integer> taps = new ArrayList<>();
        List<String> sends = new ArrayList<>();
        tapsIn(attributes, known, 0, taps, sends);
        if (taps.isEmpty()) return;
        String seen = ((TemplateNode) node).hushfacebookTemplateType() + " taps " + taps
                + (sends.isEmpty() ? "" : " sending " + sends)
                + (kind == NONE ? "" : " (left out while its switch is on)");
        if (NOTED.add(seen)) Logger.printDebug(() -> "Profile buttons: a native template node of type " + seen);
    }

    private static void tapsIn(@Nullable SparseArray<?> attributes, Types known, int depth, List<Integer> taps,
            List<String> sends) throws IllegalAccessException {
        if (attributes == null) return;
        for (int index = 0, size = attributes.size(); index < size && taps.size() < LIST_ENTRIES; index++) {
            Object value = attributes.valueAt(index);
            if (value instanceof List) {
                List<?> entries = (List<?>) value;
                for (int entry = 0, count = Math.min(entries.size(), LIST_ENTRIES); entry < count; entry++) {
                    tapOf(entries.get(entry), known, depth, taps, sends);
                }
            } else {
                tapOf(value, known, depth, taps, sends);
            }
        }
    }

    private static void tapOf(@Nullable Object value, Types known, int depth, List<Integer> taps, List<String> sends)
            throws IllegalAccessException {
        if (!(value instanceof TemplateNode)) return;
        int type = ((TemplateNode) value).hushfacebookTemplateType();
        if (!known.action(type)) return;
        taps.add(type);
        SparseArray<?> inner = BloksFacts.attributesOf(value);
        addressesIn(inner, sends);
        if (depth < ACTION_DEPTH) tapsIn(inner, known, depth + 1, taps, sends);
    }

    /** How many addresses one button's Debug line names. */
    static final int SENDS_LIMIT = 4;

    /**
     * Adds to [sends] each text attribute of an action that reads as an address the tap sends to,
     * as key=address (#778): 591's People rows run Facebook's async action, which posts its
     * "endpoint?payload" attribute, so a device run shows which address sends a friend request.
     */
    static void addressesIn(@Nullable SparseArray<?> attributes, List<String> sends) {
        if (attributes == null) return;
        for (int index = 0, size = attributes.size(); index < size && sends.size() < SENDS_LIMIT; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof String)) continue;
            String address = address((String) value);
            if (address.isEmpty()) continue;
            String named = attributes.keyAt(index) + "=" + address;
            if (!sends.contains(named)) sends.add(named);
        }
    }

    /**
     * [value] up to its "?", with runs of four or more digits masked, or "" when it doesn't read as
     * an address: text with a space, or with neither "/" nor "_", never goes in the log, so a name
     * or what was searched for stays out of it.
     */
    static String address(String value) {
        int query = value.indexOf('?');
        String head = (query >= 0 ? value.substring(0, query) : value).trim();
        if (head.isEmpty() || head.length() > 160 || head.indexOf(' ') >= 0
                || (head.indexOf('/') < 0 && head.indexOf('_') < 0)) return "";
        head = head.replaceAll("[0-9]{4,}", "#");
        return head.length() > 80 ? head.substring(0, 80) : head;
    }

    private static int actionIn(@Nullable SparseArray<?> attributes, Types known, int depth) throws IllegalAccessException {
        if (attributes == null) return NONE;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            int kind;
            if (value instanceof List) {
                kind = NONE;
                List<?> entries = (List<?>) value;
                for (int entry = 0, count = Math.min(entries.size(), LIST_ENTRIES); entry < count && kind == NONE; entry++) {
                    kind = actionKind(entries.get(entry), known, depth);
                }
            } else {
                kind = actionKind(value, known, depth);
            }
            if (kind != NONE) return kind;
        }
        return NONE;
    }

    private static int actionKind(@Nullable Object value, Types known, int depth) throws IllegalAccessException {
        if (!(value instanceof TemplateNode)) return NONE;
        int type = ((TemplateNode) value).hushfacebookTemplateType();
        if (known.addFriend(type)) return ADD_FRIEND;
        if (known.follow(type)) return FOLLOW;
        if (depth >= ACTION_DEPTH || !known.action(type)) return NONE;
        return actionIn(BloksFacts.attributesOf(value), known, depth + 1);
    }

    private static Types types() {
        Types known = types;
        if (known == null) {
            known = new Types(addFriendTypes(), followTypes(), actionTypes());
            types = known;
            if (!known.empty()) HookStatus.bound(FamilyNames.PROFILE_NOTES, "native template buttons");
        }
        return known;
    }

    /** Uses these types instead of the patch's, until {@link #forgetForTests}. */
    static void useTypesForTests(String addFriend, String follow, String actions) {
        types = new Types(addFriend, follow, actions);
    }

    static void forgetForTests() {
        types = null;
        logged = false;
        NOTED.clear();
        COUNTED.clear();
        synchronized (BURST_LOCK) {
            burstStart = 0;
            burstLast = 0;
            burstsLogged = 0;
        }
    }

    /** The template types the patch filled in, each list sorted. */
    private static final class Types {
        private final int[] addFriend;
        private final int[] follow;
        private final int[] actions;

        Types(String addFriend, String follow, String actions) {
            this.addFriend = parse(addFriend);
            this.follow = parse(follow);
            this.actions = parse(actions);
        }

        boolean empty() {
            return addFriend.length == 0 && follow.length == 0;
        }

        boolean addFriend(int type) {
            return Arrays.binarySearch(addFriend, type) >= 0;
        }

        boolean follow(int type) {
            return Arrays.binarySearch(follow, type) >= 0;
        }

        boolean action(int type) {
            return Arrays.binarySearch(actions, type) >= 0 || addFriend(type) || follow(type);
        }

        private static int[] parse(@Nullable String list) {
            if (list == null || list.isEmpty()) return new int[0];
            String[] parts = list.split(",");
            int[] values = new int[parts.length];
            int count = 0;
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    int value = Integer.parseInt(trimmed);
                    values[count++] = value;
                } catch (NumberFormatException skipped) {
                    Logger.printException(() -> "Profile buttons: a native template type isn't a number: " + trimmed, skipped);
                }
            }
            int[] kept = Arrays.copyOf(values, count);
            Arrays.sort(kept);
            return kept;
        }
    }
}
