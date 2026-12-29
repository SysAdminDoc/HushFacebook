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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;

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
 * <p>On 588 the action bar buttons of a person's profile and a Page never reach that map: Follow and
 * Following (#564), and Message and Add friend on a friend's or a group member's profile (#483).
 * Each of those buttons holds the role {@code button}, and an impression event near it logs
 * {@code profile_engagement_events} for its action bar slot, naming the button by the handler's type
 * in lower case: {@code following_status}, {@code message}, {@code friend}, a Page's Sign up
 * {@code sign_up}. A node with that event is left out while the button's switch is on, whatever
 * language its label is in, and a friend button only while its event says it can send a request.
 *
 * <p>On 591 the people and Pages in search results are rows drawn as Bloks, and their Add friend and
 * Follow name no action or event at all (#778). What names them is the accessibility extension each
 * button's node holds among its view extensions, the list every Bloks node keeps under one key
 * (read from the app by the patch) and turns into binders after layout: its label is "Add friend",
 * or "Name, Follow" on a Page, and its role is {@code button}. Leaving that extension out only took
 * the button's role and tap and left it drawn (S22 pass 10), so the node holding it goes instead,
 * and with it the one-child wrappers above it, so the row keeps no empty pill.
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

    /** The event a button in a profile's action bar logs its impression with on 588. */
    static final String ENGAGEMENT_EVENTS = "\"profile_engagement_events\"";

    /** What that event names after the button's slot: the button, then its feature and section. */
    static final Pattern ACTION_BAR_ITEM = Pattern.compile("\"([a-z_]+)\" \"action\" \"action_bar\"");

    /** The buttons the event names that a switch hides. */
    static final String FOLLOW_ITEM = "following_status";
    static final String MESSAGE_ITEM = "message";
    static final String MESSAGE_PAGE_ITEM = "message_page";
    static final String FRIEND_ITEM = "friend";
    static final String ADD_FRIEND_ITEM = "add_friend";

    /** How many action bar buttons Debug logging names in a run, and how much of each event. */
    static final int ITEMS_LOGGED = 24;
    private static final int EXCERPT = 400;
    private static final AtomicInteger ITEMS_SEEN = new AtomicInteger();

    /** The role a button's own attributes hold, whatever the label's language. */
    static final String BUTTON_ROLE = "button";

    /** How many levels below a button its impression event is looked for, and how many nodes at most. */
    static final int IMPRESSION_DEPTH = 2;
    private static final int IMPRESSION_NODES = 64;

    /** The impression event each node logs as an action bar button, empty for none. Bloks nodes are never changed once built. */
    private static final Map<Object, String> IMPRESSIONS = Collections.synchronizedMap(new WeakHashMap<>());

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
                if (action == null) {
                    noteUnreadAttribute((String) name, entry.getValue());
                    continue;
                }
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

    /** What a button left out of a person's row in search results is counted under (#778). */
    static final String SEARCH_ADD_FRIEND_REASON = "Add friend in search results";
    static final String SEARCH_FOLLOW_REASON = "Follow in search results";

    private static volatile boolean searchLogged;

    /**
     * The hook, in the row search results draw a person with, right after the row builds its Add
     * friend button, which it does only while a request can go out (#778). With the Add friend switch
     * on it answers null, the button the row has when the server sends none, so the row is drawn
     * without one. Friends, Requested and Respond are other buttons and never come here. Otherwise
     * the button comes back.
     */
    @Nullable
    public static Object searchAddFriend(@Nullable Object button) {
        return searchButton(button, Settings.HIDE_PROFILE_ADD_FRIEND, SEARCH_ADD_FRIEND_REASON);
    }

    /**
     * The hook, in the same row, right after it builds its Follow or its Following button. With the
     * Follow switch on it answers null, as {@link #searchAddFriend} does.
     */
    @Nullable
    public static Object searchFollow(@Nullable Object button) {
        return searchButton(button, Settings.HIDE_PROFILE_FOLLOW, SEARCH_FOLLOW_REASON);
    }

    @Nullable
    private static Object searchButton(@Nullable Object button, BooleanSetting setting, String reason) {
        try {
            if (button == null) return null;
            HookStatus.invoked(FamilyNames.PROFILE_NOTES);
            HookStatus.bound(FamilyNames.PROFILE_NOTES, "search result buttons");
            if (!Utils.settingsReady() || !setting.get()) return button;
            FeedFilterCounters.removed(ROUTE, 1, reason);
            if (!searchLogged) {
                searchLogged = true;
                Logger.printDebug(() -> "Profile buttons: left a button out of a person in search results (" + reason + ")");
            }
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_NOTES, "search result buttons", failure);
            return button;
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
     * name at least one action and a switch hides every one of them, or, naming none, when it's an
     * action bar button or the node that logs its impression, by {@link #impressionOf}, and a switch
     * hides the button its event names, or when it holds a hidden button's accessibility extension,
     * by {@link #heldButton}. Asked by {@link ProfileNotes#children} for each child.
     */
    @Nullable
    static String hiddenAs(@Nullable Object node, int switches) throws IllegalAccessException {
        if (node == null || switches == 0) return null;
        // #778: a native template's button, by the action its tap runs.
        String template = TemplateButtons.hiddenAs(node, switches);
        if (template != null) return template;
        int generation = GENERATION.get();
        // A node the patch reached keeps that it names nothing, until more action names are known.
        if (BloksFacts.plainAt(BloksFacts.of(node), generation)) return null;
        Action[] actions = actionsOf(node);
        if (actions.length == 0) {
            String event = impressionOf(node);
            if (event == null) {
                SparseArray<?> attributes = attributesOf(node);
                int[] level = {0};
                SparseArray<?> extension = heldButton(attributes, switches, level);
                String held = extension == null ? null : reasonForLabel(extension, switches);
                if (held != null) {
                    noteHolder(node, attributes, extension, level[0], held);
                    return held;
                }
                BloksFacts.plainAt(node, generation);
                noteUnread(node);
            }
            return event == null ? null : reasonForEvent(event, switches);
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
     * The labels a person's Add friend and a Page's Follow carry in search results on 591, where
     * each row is drawn as Bloks and the button's node names no action or event a rule here reads
     * (S22 passes 9 and 10, 2026-12-29). Facebook sends the label from its server in the account's
     * language and keeps no copy in the app, so these match an English Facebook only.
     */
    static final String ADD_FRIEND_LABEL = "add friend";
    static final String FOLLOW_LABEL = "follow";

    /**
     * The attribute the accessibility extensions of 591's search rows hold their label in (S22 pass
     * 10), where the binder of bk.components.AndroidNativeAccessibilityExtension reads the content
     * description a screen reader says for the node holding it: "Add friend" on a person's button,
     * "Name, Follow" on a Page's.
     */
    static final int HOST_LABEL = 0x23;

    /** The longest label read: a Page's name, a comma and the button's. */
    static final int MAX_LABEL = 200;

    /**
     * What a button whose accessibility label in [attributes] is the button's is left out as under
     * [switches], or null when it stays: Add friend with the Add friend switch (the label shows only
     * while a request can go out, so Friends, Requested and Respond stay), Follow with the Follow
     * switch. The label, or its part after the last comma, which on a Page follows the Page's name,
     * must be the whole button's, so a label that only mentions one stays, and so does Following.
     */
    @Nullable
    static String reasonForLabel(@Nullable SparseArray<?> attributes, int switches) {
        Object value = attributes == null ? null : attributes.get(HOST_LABEL);
        if (!(value instanceof String) || ((String) value).length() > MAX_LABEL) return null;
        String label = ((String) value).toLowerCase(Locale.ROOT);
        label = label.substring(label.lastIndexOf(',') + 1).trim();
        if (ADD_FRIEND_LABEL.equals(label)) return reasonFor(FRIEND_TYPE, CAN_REQUEST, switches);
        if (FOLLOW_LABEL.equals(label)) return reasonFor(FOLLOW_TYPE, null, switches);
        return null;
    }

    /** What {@link #knownExtensionsKey} holds until {@link #viewExtensionsKey} is first asked. */
    private static final int KEY_UNREAD = Integer.MIN_VALUE;

    private static volatile int knownExtensionsKey = KEY_UNREAD;

    /**
     * The attribute key every Bloks node keeps its view extensions under: the list the node class
     * reads right before "Trying to apply View attributes to a Drawable Node is not yet supported"
     * and binds to the drawn view, an accessibility extension among them (0x85 on 589 and 591).
     * Filled in by the patch; -1 when it isn't, and then no node is read for one.
     */
    static int viewExtensionsKey() {
        return -1;
    }

    /** {@link #viewExtensionsKey}, asked once. */
    private static int extensionsKey() {
        int key = knownExtensionsKey;
        if (key == KEY_UNREAD) {
            key = viewExtensionsKey();
            knownExtensionsKey = key;
        }
        return key;
    }

    /** Uses [key] as the view extensions key instead of the patch's, until {@link #forgetForTests}. */
    static void useViewExtensionsKeyForTests(int key) {
        knownExtensionsKey = key;
    }

    /** How many levels below a node {@link #heldButton} looks, each through a node holding one other node. */
    static final int HOLDER_DEPTH = 3;

    /** How many entries of one list {@link #heldButton} reads. */
    static final int HOLDER_ENTRIES = 64;

    /**
     * The attributes of the accessibility extension of a button a switch hides, held among the view
     * extensions of [attributes]' node, or of the one node below it, down to {@link #HOLDER_DEPTH}
     * levels, each level reached through a node that holds no other node outside its view
     * extensions (#778). [level] gets how many levels below the extension sat. A person's Add friend
     * in 591's search results is a node holding that extension under two wrappers of one child
     * each, so the outermost wrapper goes with everything in it, and the row beside it, which holds
     * the name column too, stays. The extension needs the {@code button} role and the button's
     * label, by {@link #reasonForLabel}. Null when there's none, or when the patch didn't read the
     * key.
     */
    @Nullable
    static SparseArray<?> heldButton(@Nullable SparseArray<?> attributes, int switches, int[] level)
            throws IllegalAccessException {
        int key = extensionsKey();
        if (key < 0) return null;
        for (int depth = 0; attributes != null; depth++) {
            SparseArray<?> extension = buttonExtensionIn(attributes.get(key), switches);
            if (extension != null) {
                level[0] = depth;
                return extension;
            }
            if (depth == HOLDER_DEPTH) return null;
            attributes = attributesOf(onlyNodeBelow(attributes, key));
        }
        return null;
    }

    /** The attributes of the first extension in [extensions], a list or one node, that is a hidden button's. */
    @Nullable
    private static SparseArray<?> buttonExtensionIn(@Nullable Object extensions, int switches)
            throws IllegalAccessException {
        if (extensions instanceof List) {
            List<?> items = (List<?>) extensions;
            for (int at = 0, count = Math.min(items.size(), HOLDER_ENTRIES); at < count; at++) {
                SparseArray<?> extension = buttonExtensionIn(items.get(at), switches);
                if (extension != null) return extension;
            }
            return null;
        }
        SparseArray<?> extension = attributesOf(extensions);
        if (extension == null || !holdsTheButtonRole(extension)) return null;
        return reasonForLabel(extension, switches) == null ? null : extension;
    }

    /**
     * The one node [attributes] hold outside the view extensions under [skip], alone or in a list,
     * or null when they hold none, more than one, or a list too long to read.
     */
    @Nullable
    private static Object onlyNodeBelow(SparseArray<?> attributes, int skip) {
        Object only = null;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            if (attributes.keyAt(index) == skip) continue;
            Object value = attributes.valueAt(index);
            if (value instanceof List) {
                List<?> items = (List<?>) value;
                if (items.size() > HOLDER_ENTRIES) return null;
                for (int at = 0, count = items.size(); at < count; at++) {
                    Object item = items.get(at);
                    if (!BloksFacts.isNode(item)) continue;
                    if (only != null) return null;
                    only = item;
                }
            } else if (BloksFacts.isNode(value)) {
                if (only != null) return null;
                only = value;
            }
        }
        return only;
    }

    /** How many nodes left out for the extension they hold {@link #noteHolder} logs with every attribute. */
    static final int LABELLED_LOGGED = 6;

    /** How much of each string attribute {@link #labelledLine} shows. */
    static final int LABELLED_EXCERPT = 60;

    private static final AtomicInteger LABELLED_SEEN = new AtomicInteger();

    /**
     * With Debug logging on, the first {@link #LABELLED_LOGGED} nodes left out for a button's
     * accessibility extension are logged with each attribute's key and what it holds, theirs and
     * the extension's, and how far below them it sat, so a report shows which node went and a key
     * that names the button in every language (#778).
     */
    private static void noteHolder(Object node, @Nullable SparseArray<?> attributes, SparseArray<?> extension,
            int level, String reason) {
        if (!BaseSettings.DEBUG.get() || LABELLED_SEEN.getAndIncrement() >= LABELLED_LOGGED) return;
        String line = labelledLine(node.getClass().getName(), attributes) + "; its button's extension "
                + (level == 0 ? "is its own" : level + " level(s) below") + ", " + labelledLine("extension", extension);
        Logger.printDebug(() -> "Profile buttons: left a button out by its label (" + reason + "), " + line);
    }

    /** What {@link #noteHolder} logs for a node of class [type] with [attributes]. */
    static String labelledLine(String type, @Nullable SparseArray<?> attributes) {
        StringBuilder line = new StringBuilder(type).append(':');
        if (attributes == null) return line.append(" no attributes").toString();
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            line.append(" 0x").append(Integer.toHexString(attributes.keyAt(index))).append('=');
            if (value instanceof String) {
                String text = (String) value;
                line.append('"').append(text.length() > LABELLED_EXCERPT ? text.substring(0, LABELLED_EXCERPT) + "..." : text).append('"');
            } else if (value instanceof List) {
                line.append("list of ").append(((List<?>) value).size());
            } else {
                line.append(value == null ? "null" : value.getClass().getName());
            }
            if (index < size - 1) line.append(',');
        }
        return line.toString();
    }

    /** How many nodes no rule reads that name a button {@link #noteUnread} logs, each once. */
    static final int UNREAD_LOGGED = 24;

    /** How much of an attribute {@link #noteUnread} logs. */
    static final int UNREAD_EXCERPT = 120;

    /** What a node's own string attribute holds when it may be a friend or follow button (#778). */
    static final Pattern BUTTON_WORDS = Pattern.compile(
            "(?i)^\\s*(add friend|follow|following)\\s*$|add_friend|friend_request|can_request|can_subscribe|subscribe_status");

    /** The lines {@link #noteUnread} logged. */
    private static final Set<String> UNREAD = Collections.synchronizedSet(new HashSet<>());

    /**
     * With Debug logging on, names a node that no rule here reads but whose own string attributes
     * look like a friend or follow button: its class, the attribute's key and what it holds, once
     * each and only the first {@link #UNREAD_LOGGED}. People in search results on 591 keep Add friend
     * and Follow with no line from any rule (#778), so a device run shows what those buttons hold.
     */
    static void noteUnread(Object node) throws IllegalAccessException {
        if (UNREAD.size() >= UNREAD_LOGGED || !Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
        String line = unreadLine(node.getClass().getName(), attributesOf(node));
        if (line != null && UNREAD.size() < UNREAD_LOGGED && UNREAD.add(line)) {
            Logger.printDebug(() -> "Profile buttons: a node no rule reads holds " + line);
        }
    }

    /** What an attribute's name holds when its tree may be a friend or follow button's (#778). */
    static final Pattern BUTTON_NAMES = Pattern.compile("(?i)friend|follow|subscri");

    /**
     * With Debug logging on, names a GraphQL attribute whose name looks like a friend or follow
     * button's but whose tree holds no profile action this class reads: the name and what the tree
     * says it is, once each, sharing {@link #UNREAD_LOGGED} with {@link #noteUnread}. If search
     * results on 591 hand their buttons over this way (#778), a device run shows under which names.
     */
    static void noteUnreadAttribute(String name, @Nullable Object tree) {
        if (UNREAD.size() >= UNREAD_LOGGED || !BaseSettings.DEBUG.get() || !BUTTON_NAMES.matcher(name).find()) return;
        String line = "attribute " + name + " (" + typeOf(tree) + ")";
        if (UNREAD.add(line)) Logger.printDebug(() -> "Profile buttons: an attribute no rule reads is " + line);
    }

    /** A tree's GraphQL type name when it tells one, else its class's name, or "none". */
    static String typeOf(@Nullable Object tree) {
        if (tree == null) return "none";
        try {
            Object type = tree.getClass().getMethod("getTypeName").invoke(tree);
            if (type instanceof String && !((String) type).isEmpty()) return (String) type;
        } catch (ReflectiveOperationException notATree) {
            // Not a tree that names its type: its class says what it is.
        }
        return tree.getClass().getName();
    }

    /** What {@link #noteUnread} logs for a node of class [type] with [attributes], or null when none look like a button. */
    @Nullable
    static String unreadLine(String type, @Nullable SparseArray<?> attributes) {
        if (attributes == null) return null;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof String)) continue;
            String text = (String) value;
            Matcher matcher = BUTTON_WORDS.matcher(text);
            if (!matcher.find()) continue;
            int from = Math.max(0, matcher.start() - UNREAD_EXCERPT / 2);
            String excerpt = text.substring(from, Math.min(text.length(), from + UNREAD_EXCERPT));
            return "key " + attributes.keyAt(index) + " \"" + excerpt + "\" (" + type + ", " + size + " attributes)";
        }
        return null;
    }

    /**
     * The actions [node]'s own attributes name. A node that named some keeps them; one that named
     * none is read again once more names are known.
     */
    private static Action[] actionsOf(Object node) throws IllegalAccessException {
        boolean patched = node instanceof BloksNode;
        Field field = patched ? null : ProfileNotes.attributes(node.getClass());
        if (!patched && field == null) return NONE;
        int generation = GENERATION.get();
        Bound known = BOUND.get(node);
        if (known != null && (known.actions.length > 0 || known.generation == generation)) return known.actions;
        SparseArray<?> attributes = patched ? ((BloksNode) node).hushfacebookAttributes() : (SparseArray<?>) field.get(node);
        Action[] actions = actionsNamedBy(attributes);
        // A node the patch reached keeps a none itself (hiddenAs), so only an answer goes in the map.
        if (!patched || actions.length > 0) BOUND.put(node, new Bound(generation, actions));
        if (actions.length > 0) {
            HookStatus.bound(FamilyNames.PROFILE_NOTES,
                    node.getClass().getName() + "#" + (patched ? "hushfacebookAttributes" : field.getName()));
        }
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
     * What a node whose impression event is [event] is left out as under [switches], or null when it
     * stays: the one button the event names, decided as {@link #reasonFor} decides its type. A friend
     * button goes only while its event says it can send a request, so Friends, Requested and Respond
     * stay. An event naming no button, or two, stays too.
     */
    @Nullable
    static String reasonForEvent(String event, int switches) {
        String item = itemOf(event);
        if (item == null) return null;
        switch (item) {
            case FOLLOW_ITEM:
                return reasonFor(FOLLOW_TYPE, null, switches);
            case MESSAGE_ITEM:
            case MESSAGE_PAGE_ITEM:
                return reasonFor(MESSAGE_TYPE, null, switches);
            case ADD_FRIEND_ITEM:
                return reasonFor(FRIEND_TYPE, CAN_REQUEST, switches);
            case FRIEND_ITEM:
                return reasonFor(FRIEND_TYPE, namesARequest(event) ? CAN_REQUEST : null, switches);
            default:
                return null;
        }
    }

    /** The one button [event] names after its slot, or null when it names none or more than one. */
    @Nullable
    static String itemOf(String event) {
        Matcher matcher = ACTION_BAR_ITEM.matcher(event);
        String item = null;
        while (matcher.find()) {
            String found = matcher.group(1);
            if (item != null && !item.equals(found)) return null;
            item = found;
        }
        return item;
    }

    private static boolean namesARequest(String event) {
        return event.contains(CAN_REQUEST) || event.contains("can_request");
    }

    /**
     * The impression event [node] logs as a button of a profile's action bar on 588, whose tap never
     * reaches {@link #attributes}, or null. 588 logs that impression from a node three levels above
     * the button, in a list of that node's own (S22, 2026-11-29), so that node goes and takes the
     * button with it. A node holding the button role whose event, on it or up to
     * {@link #IMPRESSION_DEPTH} levels below it, names an action bar button goes too. The action bar
     * holds that node in a list but names no event in one of its own, and the event node names it in
     * its own attributes, so both stay. With Debug logging on, the first {@link #ITEMS_LOGGED}
     * buttons found are logged with their event, so a report shows what each profile's buttons are.
     */
    @Nullable
    static String impressionOf(Object node) throws IllegalAccessException {
        String known = IMPRESSIONS.get(node);
        if (known != null) return known.isEmpty() ? null : known;
        SparseArray<?> attributes = attributesOf(node);
        int[] budget = {IMPRESSION_NODES};
        String event = null;
        if (attributes != null) {
            event = listedImpression(attributes, budget);
            if (event == null && holdsTheButtonRole(attributes)) {
                event = namedImpression(attributes, IMPRESSION_DEPTH, budget);
            }
        }
        // A node the patch reached keeps a none itself (hiddenAs), so only an event goes in the map.
        if (event != null || !(node instanceof BloksNode)) IMPRESSIONS.put(node, event == null ? "" : event);
        if (event != null) {
            HookStatus.bound(FamilyNames.PROFILE_NOTES, node.getClass().getName() + " action bar impression");
            if (ITEMS_SEEN.getAndIncrement() < ITEMS_LOGGED) {
                String item = itemOf(event);
                int from = Math.max(0, event.indexOf(ENGAGEMENT_EVENTS));
                String excerpt = event.substring(from, Math.min(event.length(), from + EXCERPT));
                Logger.printDebug(() -> "Profile buttons: an action bar button logs "
                        + (item == null ? "no one button" : item) + ": " + excerpt);
            }
        }
        return event;
    }

    @Nullable
    private static SparseArray<?> attributesOf(@Nullable Object node) throws IllegalAccessException {
        return BloksFacts.attributesOf(node);
    }

    /** The impression event a node in one of [attributes]' lists names in its own attributes, or null. */
    @Nullable
    private static String listedImpression(SparseArray<?> attributes, int[] budget) throws IllegalAccessException {
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object value = attributes.valueAt(index);
            if (!(value instanceof List)) continue;
            List<?> items = (List<?>) value;
            for (int at = 0, count = items.size(); at < count; at++) {
                SparseArray<?> item = attributesOf(items.get(at));
                if (item == null) continue;
                if (budget[0]-- <= 0) return null;
                String event = namedImpression(item, 0, budget);
                if (event != null) return event;
            }
        }
        return null;
    }

    private static boolean holdsTheButtonRole(SparseArray<?> attributes) {
        for (int index = 0, size = attributes.size(); index < size; index++) {
            if (BUTTON_ROLE.equals(attributes.valueAt(index))) return true;
        }
        return false;
    }

    /**
     * The first string in [attributes] that is a profile engagement event naming an action bar
     * button, or one in a node up to [depth] levels below, through list and node attributes alike,
     * reading no more nodes than [budget] holds. Null when there's none.
     */
    @Nullable
    private static String namedImpression(SparseArray<?> attributes, int depth, int[] budget)
            throws IllegalAccessException {
        int size = attributes.size();
        for (int index = 0; index < size; index++) {
            Object value = attributes.valueAt(index);
            if (value instanceof String) {
                String text = (String) value;
                if (text.contains(ENGAGEMENT_EVENTS) && ACTION_BAR_ITEM.matcher(text).find()) return text;
            }
        }
        if (depth == 0) return null;
        for (int index = 0; index < size; index++) {
            Object value = attributes.valueAt(index);
            String event = null;
            if (value instanceof List) {
                List<?> items = (List<?>) value;
                for (int at = 0, count = items.size(); at < count && event == null; at++) {
                    event = namedImpressionBelow(items.get(at), depth, budget);
                }
            } else {
                event = namedImpressionBelow(value, depth, budget);
            }
            if (event != null) return event;
        }
        return null;
    }

    @Nullable
    private static String namedImpressionBelow(@Nullable Object node, int depth, int[] budget)
            throws IllegalAccessException {
        SparseArray<?> below = attributesOf(node);
        if (below == null || budget[0]-- <= 0) return null;
        return namedImpression(below, depth - 1, budget);
    }

    /** Forgets every name and node, for tests. */
    static void forgetForTests() {
        ACTIONS.clear();
        BOUND.clear();
        IMPRESSIONS.clear();
        ITEMS_SEEN.set(0);
        GENERATION.set(0);
        searchLogged = false;
        UNREAD.clear();
        LABELLED_SEEN.set(0);
        knownExtensionsKey = KEY_UNREAD;
        TemplateButtons.forgetForTests();
    }
}
