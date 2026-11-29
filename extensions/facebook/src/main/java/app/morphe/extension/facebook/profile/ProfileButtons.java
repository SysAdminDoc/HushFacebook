/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hide Message, Add friend and Follow at the top of profiles and Pages (#564).
 *
 * <p>Those buttons are server Bloks, and nothing on the drawn node says which button it is: the label
 * is in the viewer's language, and a tap runs bk.action.HandleProfileAction on a GraphQL tree. That
 * tree's {@code profile_action} holds the type the handler switches on, {@code profile_action_type}
 * (MESSAGE, FRIEND, FOLLOWING_STATUS, LIKE and some forty more), and for FRIEND its {@code entity}
 * holds the {@code friendship_status}, CAN_REQUEST while Add friend sends a request.
 *
 * <p>The trees come with the layout as its GraphQL attributes. Facebook's parser turns them into a map
 * from each attribute's name to its tree, which the layout's scripts read by name, and the patch
 * hands that map to {@link #attributes} before the parser returns it. While a switch is on, each
 * tree is read the way the handler reads it and its name is kept with what it is. When
 * {@link ProfileNotes#children} later walks the profile's nodes, a node whose own string attributes
 * quote only the names of actions a switch hides is left out; one that also names an action that
 * stays, a row holding a Like or Friends among them, is kept. A node holding such a tree among its
 * attributes is read from the tree itself.
 *
 * <p>On 588 the Follow and Following buttons of a person's profile and a Page never reach that map.
 * Each of those buttons holds the role {@code button}, and an impression event a level or two below
 * it logs {@code profile_engagement_events} for its action bar slot, naming {@code following_status}
 * the way a Page's Sign up names {@code sign_up}. A node with the role and that event is left out as
 * a Follow button while its switch is on, whatever language its label is in.
 *
 * <p>A node keeps the actions it named when it was first laid out, so going back to a friend's
 * profile after a stranger's whose attribute had the same name reads the friend's. A Page's Like is
 * never hidden, and Friends, Requested and Respond stay.
 *
 * <p>It fails open: switches off, a pause, settings that aren't ready, a tree that can't be read, or
 * any failure in here, and everything stays as Facebook made it.
 */
public final class ProfileButtons {
    /** The diagnostic counter route: the buttons left out. */
    static final String ROUTE = "Profile buttons";

    /** What a left-out node is counted under. */
    static final String MESSAGE_REASON = "Message button";
    static final String ADD_FRIEND_REASON = "Add friend button";
    static final String FOLLOW_REASON = "Follow button";

    /** The switches, as bits. */
    static final int MESSAGE = 1;
    static final int ADD_FRIEND = 2;
    static final int FOLLOW = 4;

    /** The action types the handler switches on, by their GraphQL enum names. */
    static final String MESSAGE_TYPE = "MESSAGE";
    static final String MESSAGE_PAGE_TYPE = "MESSAGE_PAGE";
    static final String FRIEND_TYPE = "FRIEND";
    static final String FOLLOW_TYPE = "FOLLOWING_STATUS";

    /** The friendship status while Add friend sends a request. */
    static final String CAN_REQUEST = "CAN_REQUEST";

    /** The GraphQL fields the handler reads, keyed the way the tree keys them: by the name's Java hash. */
    static final int PROFILE_ACTION = "profile_action".hashCode();
    static final int PROFILE_ACTION_TYPE = "profile_action_type".hashCode();
    static final int ENTITY = "entity".hashCode();
    static final int FRIENDSHIP_STATUS = "friendship_status".hashCode();

    /** How many attribute names are kept; the oldest go first. */
    static final int MAX_ACTIONS = 512;

    /** The longest attribute name a script's quotes are looked up by. */
    private static final int MAX_NAME = 120;

    /**
     * What the impression event of the Follow or Following button in a profile's action bar names on
     * 588: the event, then the button's feature, its section and the event's name.
     */
    static final String ENGAGEMENT_EVENTS = "\"profile_engagement_events\"";
    static final String FOLLOW_IMPRESSION = "\"following_status\" \"action\" \"action_bar\"";

    /** The role a button's own attributes hold, whatever the label's language. */
    static final String BUTTON_ROLE = "button";

    /** How many levels below a button its impression event is looked for, and how many nodes at most. */
    static final int IMPRESSION_DEPTH = 2;
    private static final int IMPRESSION_NODES = 64;

    /** Whether each node is a Follow button or logs its impression. Bloks nodes are never changed once built. */
    private static final Map<Object, Boolean> FOLLOW_BUTTONS = Collections.synchronizedMap(new WeakHashMap<>());

    /** One header action as the handler would read it: its type and, for FRIEND, the friendship status. */
    static final class Action {
        final String type;
        @Nullable final String friendship;

        Action(String type, @Nullable String friendship) {
            this.type = type;
            this.friendship = friendship;
        }
    }

    /** What a node named when it was last read, and how many names were known then. */
    private static final class Bound {
        final int generation;
        final Action[] actions;

        Bound(int generation, Action[] actions) {
            this.generation = generation;
            this.actions = actions;
        }
    }

    private static final Action[] NONE = new Action[0];

    /** The attribute names that hold an action, the newest last. */
    private static final Map<String, Action> ACTIONS = Collections.synchronizedMap(
            new LinkedHashMap<String, Action>(64, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Action> eldest) {
                    return size() > MAX_ACTIONS;
                }
            });

    /** One more each time a name is added, so a node that named none is read again. */
    private static final AtomicInteger GENERATION = new AtomicInteger();

    /** Each node's actions. Bloks nodes keep Object's identity equality, so this is by node. */
    private static final Map<Object, Bound> BOUND = Collections.synchronizedMap(new WeakHashMap<>());

    private ProfileButtons() {
    }

    /**
     * Injection point, right before Facebook's Bloks GraphQL parser returns the map from each
     * attribute's name to its tree: the names holding a profile action are kept with what the action
     * is, while one of the switches is on. Never throws, and never changes the map.
     */
    public static void attributes(@Nullable Map<?, ?> attributes) {
        try {
            if (attributes == null || attributes.isEmpty()) return;
            if (!Utils.settingsReady()) return;
            if (switches() == 0) return;
            int found = 0;
            for (Map.Entry<?, ?> entry : attributes.entrySet()) {
                Object name = entry.getKey();
                if (!(name instanceof String)) continue;
                Action action = actionOf(entry.getValue());
                if (action == null) continue;
                if (ACTIONS.put((String) name, action) == null) GENERATION.incrementAndGet();
                found++;
            }
            if (found == 0) return;
            HookStatus.bound(FamilyNames.PROFILE_NOTES, "profile action attributes");
            int read = found;
            Logger.printDebug(() -> "Profile buttons: read " + read + " profile action(s)");
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_NOTES, "GraphQL attributes", failure);
            Logger.printException(() -> "Profile buttons: could not read the GraphQL attributes", failure);
        }
    }

    /** The switches that are on, as bits. */
    static int switches() {
        return (Settings.HIDE_PROFILE_MESSAGE.get() ? MESSAGE : 0)
                | (Settings.HIDE_PROFILE_ADD_FRIEND.get() ? ADD_FRIEND : 0)
                | (Settings.HIDE_PROFILE_FOLLOW.get() ? FOLLOW : 0);
    }

    /**
     * What an action of [type] is left out as under [switches], or null when it stays: Message and a
     * Page's Message with the Message switch, Follow with the Follow switch, and FRIEND with the Add
     * friend switch only while [friendship] is CAN_REQUEST. Every other type stays, a Page's Like
     * among them.
     */
    @Nullable
    static String reasonFor(@Nullable String type, @Nullable String friendship, int switches) {
        if (type == null) return null;
        switch (type) {
            case MESSAGE_TYPE:
            case MESSAGE_PAGE_TYPE:
                return (switches & MESSAGE) != 0 ? MESSAGE_REASON : null;
            case FOLLOW_TYPE:
                return (switches & FOLLOW) != 0 ? FOLLOW_REASON : null;
            case FRIEND_TYPE:
                return (switches & ADD_FRIEND) != 0 && CAN_REQUEST.equals(friendship) ? ADD_FRIEND_REASON : null;
            default:
                return null;
        }
    }

    /**
     * The action [tree] holds, read the way HandleProfileAction reads it: its {@code profile_action},
     * that action's {@code profile_action_type}, and for FRIEND the action's {@code entity}'s
     * {@code friendship_status}. Null for anything else, a released tree included.
     */
    @Nullable
    static Action actionOf(@Nullable Object tree) {
        Object action = PostDetails.tree(tree, PROFILE_ACTION);
        if (action == null) return null;
        String type = PostDetails.string(action, PROFILE_ACTION_TYPE);
        if (type == null || type.isEmpty()) return null;
        String friendship = FRIEND_TYPE.equals(type)
                ? PostDetails.string(PostDetails.tree(action, ENTITY), FRIENDSHIP_STATUS)
                : null;
        return new Action(type, friendship);
    }

    /**
     * What [node] is left out as under [switches], or null when it stays: when its own attributes
     * name at least one action and a switch hides every one of them, or, naming none, when it's a
     * Follow or Following button or the node that logs its impression, by
     * {@link #logsAFollowImpression}. Asked by
     * {@link ProfileNotes#children} for each child.
     */
    @Nullable
    static String hiddenAs(@Nullable Object node, int switches) throws IllegalAccessException {
        if (node == null || switches == 0) return null;
        Action[] actions = actionsOf(node);
        if (actions.length == 0) {
            return (switches & FOLLOW) != 0 && logsAFollowImpression(node) ? FOLLOW_REASON : null;
        }
        String reason = null;
        for (Action action : actions) {
            String why = reasonFor(action.type, action.friendship, switches);
            if (why == null) return null;
            if (reason == null) reason = why;
        }
        return reason;
    }

    /**
     * The actions [node]'s own attributes name. A node that named some keeps them; one that named
     * none is read again once more names are known.
     */
    private static Action[] actionsOf(Object node) throws IllegalAccessException {
        Field field = ProfileNotes.attributes(node.getClass());
        if (field == null) return NONE;
        int generation = GENERATION.get();
        Bound known = BOUND.get(node);
        if (known != null && (known.actions.length > 0 || known.generation == generation)) return known.actions;
        Action[] actions = actionsNamedBy((SparseArray<?>) field.get(node));
        BOUND.put(node, new Bound(generation, actions));
        if (actions.length > 0) HookStatus.bound(FamilyNames.PROFILE_NOTES, node.getClass().getName() + "#" + field.getName());
        return actions;
    }

    /**
     * The actions [attributes] name: each quoted name in a string attribute that is a known action
     * attribute, and each attribute that is an action's own tree. Every pair of neighboring quotes is
     * tried, so an escaped quote earlier in a script doesn't hide a name after it.
     */
    static Action[] actionsNamedBy(@Nullable SparseArray<?> attributes) {
        if (attributes == null) return NONE;
        List<Action> found = null;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            Action action = null;
            if (value instanceof String) {
                String text = (String) value;
                int open = text.indexOf('"');
                while (open >= 0) {
                    int close = text.indexOf('"', open + 1);
                    if (close < 0) break;
                    int length = close - open - 1;
                    if (length > 0 && length <= MAX_NAME) {
                        Action named = ACTIONS.get(text.substring(open + 1, close));
                        if (named != null) {
                            if (found == null) found = new ArrayList<>(2);
                            found.add(named);
                        }
                    }
                    open = close;
                }
            } else if (value != null && !(value instanceof Number) && !(value instanceof Boolean)
                    && PostDetails.isLiveTree(value)) {
                action = actionOf(value);
            }
            if (action != null) {
                if (found == null) found = new ArrayList<>(2);
                found.add(action);
            }
        }
        return found == null ? NONE : found.toArray(NONE);
    }

    /**
     * Whether [node] is the Follow or Following button of a profile's action bar on 588, whose tap
     * never reaches {@link #attributes}, or the node holding it that logs its impression. 588 logs
     * that impression from a node three levels above the button, in a list of that node's own
     * (S22, 2026-11-29), so that node goes and takes the button with it. A node holding the button
     * role whose event, on it or up to {@link #IMPRESSION_DEPTH} levels below it, names
     * {@link #FOLLOW_IMPRESSION} goes too. The action bar holds that node in a list but names no
     * event in one of its own, and the event node names it in its own attributes, so both stay.
     */
    static boolean logsAFollowImpression(Object node) throws IllegalAccessException {
        Boolean known = FOLLOW_BUTTONS.get(node);
        if (known != null) return known;
        SparseArray<?> attributes = attributesOf(node);
        int[] budget = {IMPRESSION_NODES};
        boolean follow = attributes != null && (listsAFollowImpression(attributes, budget)
                || holdsTheButtonRole(attributes) && namesAFollowImpression(attributes, IMPRESSION_DEPTH, budget));
        FOLLOW_BUTTONS.put(node, follow);
        if (follow) {
            HookStatus.bound(FamilyNames.PROFILE_NOTES, node.getClass().getName() + " follow impression");
            Logger.printDebug(() -> "Profile buttons: a Follow button told apart by its impression event");
        }
        return follow;
    }

    @Nullable
    private static SparseArray<?> attributesOf(@Nullable Object node) throws IllegalAccessException {
        if (node == null || node instanceof String || node instanceof Number || node instanceof Boolean) return null;
        Field field = ProfileNotes.attributes(node.getClass());
        return field == null ? null : (SparseArray<?>) field.get(node);
    }

    /** Whether a list in [attributes] holds a node whose own attributes name a Follow impression. */
    private static boolean listsAFollowImpression(SparseArray<?> attributes, int[] budget) throws IllegalAccessException {
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof List)) continue;
            List<?> items = (List<?>) value;
            for (int at = 0, count = items.size(); at < count; at++) {
                SparseArray<?> item = attributesOf(items.get(at));
                if (item == null) continue;
                if (budget[0]-- <= 0) return false;
                if (namesAFollowImpression(item, 0, budget)) return true;
            }
        }
        return false;
    }

    private static boolean holdsTheButtonRole(SparseArray<?> attributes) {
        for (int index = 0, size = attributes.size(); index < size; index++) {
            if (BUTTON_ROLE.equals(attributes.valueAt(index))) return true;
        }
        return false;
    }

    /**
     * Whether a string in [attributes] is a profile engagement event naming the Follow button, or
     * one in a node up to [depth] levels below, through list and node attributes alike, reading no
     * more nodes than [budget] holds.
     */
    private static boolean namesAFollowImpression(SparseArray<?> attributes, int depth, int[] budget)
            throws IllegalAccessException {
        int size = attributes.size();
        for (int index = 0; index < size; index++) {
            Object value = attributes.valueAt(index);
            if (value instanceof String) {
                String text = (String) value;
                if (text.contains(FOLLOW_IMPRESSION) && text.contains(ENGAGEMENT_EVENTS)) return true;
            }
        }
        if (depth == 0) return false;
        for (int index = 0; index < size; index++) {
            Object value = attributes.valueAt(index);
            if (value instanceof List) {
                List<?> items = (List<?>) value;
                for (int at = 0, count = items.size(); at < count; at++) {
                    if (namesAFollowImpressionBelow(items.get(at), depth, budget)) return true;
                }
            } else if (namesAFollowImpressionBelow(value, depth, budget)) {
                return true;
            }
        }
        return false;
    }

    private static boolean namesAFollowImpressionBelow(@Nullable Object node, int depth, int[] budget)
            throws IllegalAccessException {
        SparseArray<?> below = attributesOf(node);
        if (below == null || budget[0]-- <= 0) return false;
        return namesAFollowImpression(below, depth - 1, budget);
    }

    /** Forgets every name and node, for tests. */
    static void forgetForTests() {
        ACTIONS.clear();
        BOUND.clear();
        FOLLOW_BUTTONS.clear();
        GENERATION.set(0);
    }
}
