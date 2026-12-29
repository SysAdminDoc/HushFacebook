/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.profile.ProfileNotesForTests.Node;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide Message, Add friend and Follow at the top of profiles and Pages (#564). The buttons there are
 * server Bloks, and each one's action reaches Bloks as a GraphQL attribute: the parser hands the map
 * from each attribute's name to its tree to {@link ProfileButtons#attributes}, which reads the tree's
 * {@code profile_action} the way bk.action.HandleProfileAction does, its {@code profile_action_type}
 * and for FRIEND its {@code entity}'s {@code friendship_status}. The child walk in
 * {@link ProfileNotes#children} then leaves out a node whose own scripts name only actions a switch
 * hides. A Page's Like is never hidden, Add friend goes only while a request can go out, and with
 * every switch off nothing is read and nothing changes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProfileButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String[] TYPES = {
            "MESSAGE", "MESSAGE_PAGE", "FRIEND", "FOLLOWING_STATUS", "LIKE", "EDIT_PROFILE", "ADD_FB_STORY",
            "MESSENGER_CONTACT", "CALL", "PROFILE_SHARE", "UNKNOWN", null,
    };

    private static final String[] FRIENDSHIPS = {
            "CAN_REQUEST", "ARE_FRIENDS", "OUTGOING_REQUEST", "INCOMING_REQUEST", "CANNOT_REQUEST", null,
    };

    @Before
    public void startClean() {
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_PROFILE_MESSAGE.resetToDefault();
        Settings.HIDE_PROFILE_ADD_FRIEND.resetToDefault();
        Settings.HIDE_PROFILE_FOLLOW.resetToDefault();
        Settings.HIDE_PROFILE_NOTES.resetToDefault();
        Settings.HIDE_PROFILE_GIFTS.resetToDefault();
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** An attribute tree the way HandleProfileAction gets one: its profile_action holds the type. */
    private static TreeJNI attribute(String type) {
        return new TreeJNI("ProfileActionBarAction").with("profile_action",
                new TreeJNI().with("profile_action_type", type));
    }

    /** A FRIEND attribute whose action's entity, the profile's user, holds the friendship status. */
    private static TreeJNI friend(String friendship) {
        TreeJNI entity = new TreeJNI("User");
        if (friendship != null) entity.with("friendship_status", friendship);
        return new TreeJNI("ProfileActionBarAction").with("profile_action",
                new TreeJNI().with("profile_action_type", "FRIEND").with("entity", entity));
    }

    /** A header button whose tap runs HandleProfileAction on the attribute named [name]. */
    private static Node button(String name) {
        return new Node().with(0x2d, "(deg (dng \"" + name + "\") (dng \"rendered_profile\") (e25 2))")
                .with(0x23, "profile_action_button");
    }

    /** The attributes of one profile's header, by name, in the order the parser keeps them. */
    private static Map<String, Object> header(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) map.put((String) pairs[index], pairs[index + 1]);
        return map;
    }

    private static Map<String, Object> everyButton() {
        return header("message", attribute("MESSAGE"), "friend", friend("CAN_REQUEST"),
                "follow", attribute("FOLLOWING_STATUS"), "like", attribute("LIKE"), "edit", attribute("EDIT_PROFILE"),
                "rendered_profile", new TreeJNI("User").with("name", "Someone"));
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(ProfileButtons.ROUTE + ":")) return line;
        }
        return null;
    }

    private static void switches(boolean message, boolean addFriend, boolean follow) {
        Settings.HIDE_PROFILE_MESSAGE.save(message);
        Settings.HIDE_PROFILE_ADD_FRIEND.save(addFriend);
        Settings.HIDE_PROFILE_FOLLOW.save(follow);
    }

    /** What the reporter asked for, written out on its own so the rule isn't checked against itself. */
    private static boolean asked(String type, String friendship, boolean message, boolean addFriend, boolean follow) {
        if ("MESSAGE".equals(type) || "MESSAGE_PAGE".equals(type)) return message;
        if ("FOLLOWING_STATUS".equals(type)) return follow;
        if ("FRIEND".equals(type)) return addFriend && "CAN_REQUEST".equals(friendship);
        return false;
    }

    @Test
    public void theSwitchesStartOff() {
        assertFalse(Settings.HIDE_PROFILE_MESSAGE.defaultValue);
        assertFalse(Settings.HIDE_PROFILE_ADD_FRIEND.defaultValue);
        assertFalse(Settings.HIDE_PROFILE_FOLLOW.defaultValue);
        assertEquals(0, ProfileButtons.switches());
    }

    /** Every type, every friendship status and every combination of the three switches. */
    @Test
    public void theDecisionForEveryTypeAndSwitch() {
        int checked = 0;
        for (int bits = 0; bits < 8; bits++) {
            boolean message = (bits & 1) != 0;
            boolean addFriend = (bits & 2) != 0;
            boolean follow = (bits & 4) != 0;
            int switches = (message ? ProfileButtons.MESSAGE : 0) | (addFriend ? ProfileButtons.ADD_FRIEND : 0)
                    | (follow ? ProfileButtons.FOLLOW : 0);
            for (String type : TYPES) {
                for (String friendship : FRIENDSHIPS) {
                    String why = ProfileButtons.reasonFor(type, friendship, switches);
                    assertEquals(type + "/" + friendship + " with switches " + bits,
                            asked(type, friendship, message, addFriend, follow), why != null);
                    checked++;
                }
            }
        }
        assertEquals(8 * TYPES.length * FRIENDSHIPS.length, checked);
    }

    @Test
    public void eachReasonNamesItsButton() {
        int all = ProfileButtons.MESSAGE | ProfileButtons.ADD_FRIEND | ProfileButtons.FOLLOW;
        assertEquals(ProfileButtons.MESSAGE_REASON, ProfileButtons.reasonFor("MESSAGE", null, all));
        assertEquals(ProfileButtons.MESSAGE_REASON, ProfileButtons.reasonFor("MESSAGE_PAGE", null, all));
        assertEquals(ProfileButtons.ADD_FRIEND_REASON, ProfileButtons.reasonFor("FRIEND", "CAN_REQUEST", all));
        assertEquals(ProfileButtons.FOLLOW_REASON, ProfileButtons.reasonFor("FOLLOWING_STATUS", null, all));
        assertNull("a Page's Like is never hidden", ProfileButtons.reasonFor("LIKE", null, all));
        assertNull("Friends stays", ProfileButtons.reasonFor("FRIEND", "ARE_FRIENDS", all));
        assertNull("Requested stays", ProfileButtons.reasonFor("FRIEND", "OUTGOING_REQUEST", all));
        assertNull("Respond stays", ProfileButtons.reasonFor("FRIEND", "INCOMING_REQUEST", all));
        assertNull("a friend button whose status can't be read stays", ProfileButtons.reasonFor("FRIEND", null, all));
    }

    /** The tree reads HandleProfileAction makes: profile_action, its type, and FRIEND's entity status. */
    @Test
    public void anActionIsReadTheWayTheHandlerReadsIt() {
        ProfileButtons.Action message = ProfileButtons.actionOf(attribute("MESSAGE"));
        assertEquals("MESSAGE", message.type);
        assertNull(message.friendship);
        ProfileButtons.Action add = ProfileButtons.actionOf(friend("CAN_REQUEST"));
        assertEquals("FRIEND", add.type);
        assertEquals("CAN_REQUEST", add.friendship);
        assertNull("a tree with no profile_action is no button", ProfileButtons.actionOf(new TreeJNI("User")));
        assertNull("a profile_action with no type is no button",
                ProfileButtons.actionOf(new TreeJNI().with("profile_action", new TreeJNI())));
        assertNull("a released tree is never read", ProfileButtons.actionOf(attribute("MESSAGE").releasedTree()));
        assertNull(ProfileButtons.actionOf("not a tree"));
        assertNull(ProfileButtons.actionOf(null));
    }

    @Test
    public void hideMessageLeavesOutOnlyTheMessageButton() {
        switches(true, false, false);
        ProfileButtons.attributes(everyButton());
        Node message = button("message");
        Node friend = button("friend");
        Node follow = button("follow");
        Node like = button("like");
        Node edit = button("edit");
        List<?> kept = ProfileNotes.children(Arrays.asList(message, friend, follow, like, edit));
        assertEquals(Arrays.asList(friend, follow, like, edit), kept);
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Message button. Removed: "
                + "Message button 1", counterLine());
    }

    @Test
    public void hideAddFriendLeavesOutOnlyAddFriend() {
        switches(false, true, false);
        ProfileButtons.attributes(everyButton());
        Node message = button("message");
        Node friend = button("friend");
        Node follow = button("follow");
        Node like = button("like");
        assertEquals(Arrays.asList(message, follow, like), ProfileNotes.children(Arrays.asList(message, friend, follow, like)));
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Add friend button. Removed: "
                + "Add friend button 1", counterLine());
    }

    /** The key 589 and 591 keep a Bloks node's view extensions under, which the patch reads from the app. */
    private static final int EXTENSIONS = 0x85;

    /** An accessibility extension the way 591's search rows give one: its label, its role and a tap action. */
    private static Node extension(String label) {
        return new Node().with(0x23, label).with(0x26, true).with(0x2d, "button")
                .with(0x37, Collections.singletonList(new Node().with(0x23, "click")));
    }

    /** A drawn node holding [extension] among its view extensions and [children] under the default children key. */
    private static Node host(Node extension, Node... children) {
        return new Node().with(0x20, Arrays.asList(children)).with(EXTENSIONS, Collections.singletonList(extension));
    }

    /**
     * #778: on 591 a person's row in search results is drawn as Bloks, and its Add friend names no
     * action or event. What names it is the accessibility extension its node holds, "Add friend"
     * with the button role, and a Page's Follow likewise with "Name, Follow" (S22 passes 9 and 10).
     * Leaving the extension out only took the button's tap and left it drawn, so the node holding
     * it goes, through the one-child wrappers above it, and the row, the name column, Friends, a
     * label that only mentions a button and the extension itself stay.
     */
    @Test
    public void searchRowButtonsGoWithTheNodeHoldingTheirLabel() {
        Node addFriendExtension = extension("Add friend");
        Node addFriendText = new Node().with(0x26, "Add friend");
        Node addFriendHost = host(addFriendExtension, addFriendText);
        // Two wrappers of one child each, the second holding its child alone, the way the S22 drew the pill.
        Node addFriend = new Node().with(0x20, Collections.singletonList(new Node().with(0x20, addFriendHost)));
        Node names = new Node().with(0x20, Arrays.asList(new Node().with(0x26, "Maria Jose"),
                new Node().with(0x26, "UNERMB ciudad ojeda")));
        Node follow = new Node().with(0x20, Collections.singletonList(host(extension("maria, Follow"),
                new Node().with(0x26, "Follow"))));
        Node friends = host(extension("Friends"), new Node().with(0x26, "Friends"));
        Node following = host(extension("maria, Following"), new Node().with(0x26, "Following"));
        Node mention = host(extension("Add friend to see their posts"), new Node().with(0x26, "Add friend"));
        Node noRole = new Node().with(EXTENSIONS, Collections.singletonList(new Node().with(0x23, "Add friend")));
        List<Node> column = Arrays.asList(names, addFriend, follow, friends, following, mention, noRole);
        Node row = host(extension("Maria Jose, UNERMB ciudad ojeda"), new Node(), new Node().with(0x20, column));

        ProfileButtons.useViewExtensionsKeyForTests(EXTENSIONS);
        switches(false, false, false);
        assertEquals("a button went with every switch off", column, ProfileNotes.children(column));
        switches(true, false, false);
        assertEquals("the Message switch took a labelled button", column, ProfileNotes.children(column));
        switches(false, true, false);
        assertEquals(Arrays.asList(names, follow, friends, following, mention, noRole), ProfileNotes.children(column));
        assertEquals("the wrapper's child went too", Collections.emptyList(),
                ProfileNotes.children(Collections.singletonList(addFriendHost)));
        List<Node> extensions = Collections.singletonList(addFriendExtension);
        assertSame("the extension went alone, leaving a button with no tap", extensions, ProfileNotes.children(extensions));
        List<Node> rows = Collections.singletonList(row);
        assertSame("the row holding the button went", rows, ProfileNotes.children(rows));
        switches(false, false, true);
        assertEquals(Arrays.asList(names, addFriend, friends, following, mention, noRole), ProfileNotes.children(column));
        String line = counterLine();
        assertTrue(line, line.startsWith(ProfileButtons.ROUTE + ": 0 lists, 0 items, 3 removed."));
        assertTrue(line, line.contains("Add friend button 2"));
        assertTrue(line, line.contains("Follow button 1"));

        ProfileButtons.forgetForTests();
        ProfileNotes.forgetForTests();
        switches(false, true, true);
        assertEquals("a button went before the patch read the extensions key", column, ProfileNotes.children(column));

        android.util.SparseArray<Object> attributes = new android.util.SparseArray<>();
        attributes.put(0x23, "Add friend");
        attributes.put(0x2d, "(bk.action.bloks.AsyncAction \"com.bloks.www.friending.send_request.async\" (bk.action.i32.Const 7))");
        attributes.put(0x30, Arrays.asList(1, 2));
        attributes.put(0x31, 7);
        assertEquals("X.01In: 0x23=\"Add friend\", 0x2d=\"(bk.action.bloks.AsyncAction \"com.bloks.www.friending.send_r...\", "
                + "0x30=list of 2, 0x31=java.lang.Integer", ProfileButtons.labelledLine("X.01In", attributes));
    }

    @Test
    public void hideFollowLeavesOutOnlyFollowAndThePagesLikeStays() {
        switches(false, false, true);
        ProfileButtons.attributes(everyButton());
        Node message = button("message");
        Node friend = button("friend");
        Node follow = button("follow");
        Node like = button("like");
        assertEquals(Arrays.asList(message, friend, like), ProfileNotes.children(Arrays.asList(message, friend, follow, like)));
    }

    @Test
    public void withEverySwitchOnOnlyTheThreeGoAndAreCountedApart() {
        switches(true, true, true);
        ProfileButtons.attributes(everyButton());
        Node like = button("like");
        Node edit = button("edit");
        List<?> kept = ProfileNotes.children(Arrays.asList(button("message"), button("friend"), like,
                button("follow"), edit));
        assertEquals(Arrays.asList(like, edit), kept);
        String line = counterLine();
        assertTrue(line, line.startsWith(ProfileButtons.ROUTE + ": 0 lists, 0 items, 3 removed."));
        assertTrue(line, line.contains("Message button 1"));
        assertTrue(line, line.contains("Add friend button 1"));
        assertTrue(line, line.contains("Follow button 1"));
    }

    /** On a friend's profile, a sent request and a request to answer, the friend button stays. */
    @Test
    public void friendsRequestedAndRespondStay() {
        switches(true, true, true);
        ProfileButtons.attributes(header("friends", friend("ARE_FRIENDS"), "requested", friend("OUTGOING_REQUEST"),
                "respond", friend("INCOMING_REQUEST"), "unknown", friend(null)));
        List<Node> nodes = Arrays.asList(button("friends"), button("requested"), button("respond"), button("unknown"));
        assertSame(nodes, ProfileNotes.children(nodes));
        assertNull(counterLine());
    }

    /** With every switch off nothing is read, and every list goes back as Facebook made it. */
    @Test
    public void everySwitchOffChangesNothingAndReadsNothing() {
        TreeJNI message = attribute("MESSAGE");
        TreeJNI add = friend("CAN_REQUEST");
        ProfileButtons.attributes(header("message", message, "friend", add, "follow", attribute("FOLLOWING_STATUS")));
        assertEquals("a switched-off rule asks no tree", 0, message.treeReads + add.treeReads);
        List<Node> nodes = Arrays.asList(button("message"), button("friend"), button("follow"));
        assertSame(nodes, ProfileNotes.children(nodes));
        assertNull(counterLine());
        // Turned on later, the next profile opened is read.
        switches(true, true, true);
        ProfileButtons.attributes(header("message", message));
        Node next = button("message");
        assertTrue(ProfileNotes.children(Collections.singletonList(next)).isEmpty());
    }

    /** A node that names a button to hide and one that stays, a row holding both, is kept. */
    @Test
    public void aNodeNamingAButtonThatStaysIsKept() {
        switches(true, true, true);
        ProfileButtons.attributes(everyButton());
        Node row = new Node().with(0x2d, "(e1w (deg (dng \"message\") (e25 0)) (deg (dng \"like\") (e25 1)))");
        Node both = new Node().with(0x2d, "(e1w (deg (dng \"message\") (e25 0)) (deg (dng \"follow\") (e25 1)))");
        List<?> kept = ProfileNotes.children(Arrays.asList(row, both));
        assertEquals(Collections.singletonList(row), kept);
    }

    /** Names that aren't action attributes, and nodes that name nothing, stay. */
    @Test
    public void nodesNamingNoActionStay() {
        switches(true, true, true);
        ProfileButtons.attributes(everyButton());
        List<Object> nodes = Arrays.asList(
                new Node().with(0x2d, "(dng \"rendered_profile\")"),
                new Node().with(0x2d, "(dng \"elsewhere\")"),
                new Node().with(0x24, "Message").with(0x25, "message_button_label"),
                ProfileNotesForTests.picture(),
                "text", 7, null);
        assertSame(nodes, ProfileNotes.children(nodes));
        assertNull(counterLine());
    }

    /** A node holding the action's own tree among its attributes is read straight from it. */
    @Test
    public void aNodeHoldingTheTreeItselfIsReadFromIt() {
        switches(true, false, false);
        Node holder = new Node().with(0x2d, attribute("MESSAGE"));
        Node like = new Node().with(0x2d, attribute("LIKE"));
        assertEquals(Collections.singletonList(like), ProfileNotes.children(Arrays.asList(holder, like)));
    }

    /**
     * A node keeps the actions it named when it was first laid out. Going back to a friend's profile
     * after a stranger's whose attribute had the same name doesn't take the friend's Friends away.
     */
    @Test
    public void aNodeKeepsTheActionsItWasLaidOutWith() {
        switches(false, true, false);
        ProfileButtons.attributes(header("friend", friend("ARE_FRIENDS")));
        Node friends = button("friend");
        List<Node> first = Collections.singletonList(friends);
        assertSame(first, ProfileNotes.children(first));
        ProfileButtons.attributes(header("friend", friend("CAN_REQUEST")));
        Node add = button("friend");
        assertTrue("the stranger's Add friend goes", ProfileNotes.children(Collections.singletonList(add)).isEmpty());
        List<Node> back = Collections.singletonList(friends);
        assertSame("the friend's Friends stays on the way back", back, ProfileNotes.children(back));
    }

    /** A node laid out before its profile's attributes came is read again once they do. */
    @Test
    public void aNodeSeenBeforeItsAttributesIsReadAgain() {
        switches(true, false, false);
        Node early = button("message");
        List<Node> list = Collections.singletonList(early);
        assertSame(list, ProfileNotes.children(list));
        ProfileButtons.attributes(header("message", attribute("MESSAGE")));
        assertTrue(ProfileNotes.children(list).isEmpty());
    }

    @Test
    public void pausedNothingIsHidden() {
        switches(true, true, true);
        ProfileButtons.attributes(everyButton());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Node> nodes = Arrays.asList(button("message"), button("friend"), button("follow"));
        assertSame(nodes, ProfileNotes.children(nodes));
    }

    /** The notes and gift switches keep working beside these, each counted under its own route. */
    @Test
    public void theNoteSwitchStillWorksBesideThem() {
        Settings.HIDE_PROFILE_NOTES.save(true);
        switches(true, false, false);
        ProfileButtons.attributes(everyButton());
        Node picture = ProfileNotesForTests.picture();
        List<?> kept = ProfileNotes.children(Arrays.asList(picture, ProfileNotesForTests.ownBubble(), button("message")));
        assertEquals(Collections.singletonList(picture), kept);
        assertTrue(counterLine(), counterLine().contains("Message button 1"));
    }

    /** A map that throws is recorded and nothing is hidden: the hook fails open. */
    @Test
    public void aMapThatThrowsIsRecordedAndLeftAlone() {
        switches(true, true, true);
        Map<String, Object> broken = new AbstractMap<String, Object>() {
            @Override
            public Set<Entry<String, Object>> entrySet() {
                throw new IllegalStateException("no attributes");
            }

            @Override
            public boolean isEmpty() {
                return false;
            }
        };
        ProfileButtons.attributes(broken);
        String status = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PROFILE_NOTES + ":")) status = line;
        }
        assertTrue(status, status != null && status.contains("threw"));
        List<Node> nodes = Collections.singletonList(button("message"));
        assertSame(nodes, ProfileNotes.children(nodes));
    }

    @Test
    public void emptyMissingAndOddMapsPassThrough() {
        switches(true, true, true);
        ProfileButtons.attributes(null);
        ProfileButtons.attributes(Collections.emptyMap());
        Map<Object, Object> odd = new HashMap<>();
        odd.put(7, attribute("MESSAGE"));
        odd.put("text", "MESSAGE");
        odd.put("none", null);
        ProfileButtons.attributes(odd);
        List<Node> nodes = Collections.singletonList(button("text"));
        assertSame(nodes, ProfileNotes.children(nodes));
    }

    /**
     * The impression event an action bar button logs on 588, copied from a person's profile: the event
     * name, the button's slot, then what the button is ({@code following_status}, {@code sign_up}).
     */
    private static Node impression(String action, int slot) {
        return impression(action, slot, "");
    }

    /** The same event with [metadata] added after the button's slot, the way a status would sit there. */
    private static Node impression(String action, int slot, String metadata) {
        return new Node().with(0x23, "\t(e2f (f43 \"profile_engagement_events\" \"\" (f4k (f4i (dkc \"event_metadata\" "
                        + "\"feature_item\" \"profile_feature\" \"profile_section\" \"viewee_userid\" \"event_type\") "
                        + "(dkc (f4i (dkc \"action_bar_slot\" \"is_primary\") (dkc \"" + slot + "\" \"" + (slot == 1 ? 1 : 0)
                        + "\")" + metadata + ") \"" + action + "\" \"action\" \"action_bar\" 4 \"impression\")) "
                        + "(f6m 6 \"attribution_id_v2\" (eb4 (e1v))))) 1)")
                .with(0x26, "S:aw3q99:403");
    }

    /**
     * An action bar button the way 588 draws it on a person's profile or a Page: its label in the
     * viewer's language, its role, its icon and label below it, and [events] in its event list. Its
     * tap never reaches {@link ProfileButtons#attributes}, so nothing in it names a GraphQL attribute.
     */
    private static Node barButton(String label, Node... events) {
        Node icon = new Node().with(0x49, "i:profile_component_migration:action_bar/p:action_bar_button_icon");
        Node text = new Node().with(0x23, "sans-serif-medium").with(0x26, label).with(0x87, new ArrayList<>());
        return new Node().with(0x23, label).with(0x26, true).with(0x2d, "button")
                .with(0x37, new ArrayList<Object>(Arrays.asList(icon, text)))
                .with(0x87, new ArrayList<Object>(Arrays.asList((Object[]) events)));
    }

    /**
     * #564 on 588: Follow on a person's profile and Following on a Page are told apart by the
     * impression event they log, whatever the label's language. Message and Sign up beside them stay.
     */
    @Test
    public void followIsToldApartByItsImpressionEvent() {
        switches(false, false, true);
        Node follow = barButton("Follow", impression("following_status", 1));
        Node message = barButton("Message");
        List<?> kept = ProfileNotes.children(Arrays.asList(follow, message));
        assertEquals(Collections.singletonList(message), kept);
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Follow button. Removed: "
                + "Follow button 1", counterLine());

        Node following = barButton("Seguindo", impression("following_status", 1));
        Node signUp = barButton("Inscrever-se", impression("sign_up", 2));
        assertEquals(Collections.singletonList(signUp), ProfileNotes.children(Arrays.asList(following, signUp)));
    }

    /** The event can sit under the button's label or icon instead of the button itself. */
    @Test
    public void followIsFoundWithItsEventUnderTheLabel() {
        switches(false, false, true);
        Node text = new Node().with(0x26, "Follow")
                .with(0x87, new ArrayList<Object>(Collections.singletonList(impression("following_status", 1))));
        Node follow = new Node().with(0x23, "Follow").with(0x2d, "button")
                .with(0x37, new ArrayList<Object>(Collections.singletonList(text)));
        assertTrue(ProfileNotes.children(Collections.singletonList(follow)).isEmpty());
    }

    /**
     * Only the button goes: the row that holds it, its label and icon, and the event node itself
     * aren't buttons and stay, and with the Follow switch off the button stays too.
     */
    @Test
    public void onlyTheFollowButtonItselfGoes() {
        switches(false, false, true);
        Node follow = barButton("Follow", impression("following_status", 1));
        Node row = new Node().with(0x37, new ArrayList<Object>(Arrays.asList(follow, barButton("Message"))));
        List<Node> rows = Collections.singletonList(row);
        assertSame("the action bar stays", rows, ProfileNotes.children(rows));
        List<?> below = (List<?>) readAttribute(follow, 0x37);
        assertSame("the label and icon stay", below, ProfileNotes.children(below));
        List<Node> events = Collections.singletonList(impression("following_status", 1));
        assertSame("the event node stays", events, ProfileNotes.children(events));

        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        switches(true, true, false);
        List<Node> buttons = Collections.singletonList(barButton("Follow", impression("following_status", 1)));
        assertSame("Follow stays with its switch off", buttons, ProfileNotes.children(buttons));
    }

    /**
     * An action bar button the way the S22 showed it on 588 (2026-11-29): its role and its click node,
     * and in its event list a number and a compiled handler, never a node.
     */
    private static Node barButtonAt588() {
        Node click = new Node().with(0x23, "click");
        return new Node().with(0x26, true).with(0x2d, "button")
                .with(0x37, new ArrayList<Object>(Collections.singletonList(click)))
                .with(0x87, new ArrayList<Object>(Arrays.asList(7, new Object())));
    }

    /**
     * The node 588 logs [button]'s impression from, three levels above the list holding the button,
     * with a list of its own holding a node with a number, then the event.
     */
    private static Node impressionOwner(Node button, String action, int slot) {
        Node theme = new Node().with(0x23, "\t(e1w (dnk \"uhwz7retb\"))");
        Node holder = new Node().with(0x37, new ArrayList<Object>(Arrays.asList(theme, button)));
        Node layer = new Node().with(0x37, new ArrayList<Object>(Collections.singletonList(holder)));
        Node box = new Node().with(0x37, new ArrayList<Object>(Collections.singletonList(layer)));
        return new Node().with(0x37, new ArrayList<Object>(Collections.singletonList(box)))
                .with(0x99, new ArrayList<Object>(Arrays.asList(new Node().with(0x23, 3L), impression(action, slot))));
    }

    /**
     * #564 on the S22 (588, 2026-11-29): Follow and Following log their impression from a node three
     * levels above the button, never from the button, so the button alone looked like any other. That
     * node goes, the button with it. Sign up beside it, the action bar and everything below stay.
     */
    @Test
    public void followGoesWithTheNodeItsImpressionIsLoggedFrom() {
        switches(false, false, true);
        Node follow = impressionOwner(barButtonAt588(), "following_status", 1);
        Node signUp = impressionOwner(barButtonAt588(), "sign_up", 2);
        List<Node> row = Arrays.asList(follow, signUp);
        assertEquals(Collections.singletonList(signUp), ProfileNotes.children(row));

        List<?> events = (List<?>) readAttribute(follow, 0x99);
        assertSame("the event list stays", events, ProfileNotes.children(events));
        List<?> content = (List<?>) readAttribute(follow, 0x37);
        assertSame("what it holds stays", content, ProfileNotes.children(content));
        List<Node> bars = Collections.singletonList(new Node().with(0x37, new ArrayList<Object>(row)));
        assertSame("the action bar stays", bars, ProfileNotes.children(bars));

        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        switches(true, true, false);
        List<Node> kept = Collections.singletonList(impressionOwner(barButtonAt588(), "following_status", 1));
        assertSame("Follow stays with its switch off", kept, ProfileNotes.children(kept));
    }

    /**
     * #483 on 588: a friend's or a group member's Message button never reaches the GraphQL map either,
     * and logs its impression the way Follow does. It goes with the Message switch in any language,
     * a Page's Message too, and Friends beside it stays.
     */
    @Test
    public void messageIsToldApartByItsImpressionEvent() {
        switches(true, false, false);
        Node message = barButton("Mensagem", impression("message", 2));
        Node friends = barButton("Amigos", impression("friend", 1));
        Node follow = barButton("Follow", impression("following_status", 3));
        assertEquals(Arrays.asList(friends, follow), ProfileNotes.children(Arrays.asList(friends, message, follow)));
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Message button. Removed: "
                + "Message button 1", counterLine());

        Node page = impressionOwner(barButtonAt588(), "message_page", 2);
        Node like = impressionOwner(barButtonAt588(), "like", 1);
        assertEquals(Collections.singletonList(like), ProfileNotes.children(Arrays.asList(like, page)));

        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        switches(false, true, true);
        List<Node> kept = Collections.singletonList(barButton("Message", impression("message", 2)));
        assertSame("Message stays with its switch off", kept, ProfileNotes.children(kept));
    }

    /**
     * #483: Add friend logs its impression as a friend button, like Friends, Requested and Respond do.
     * Only the one whose event names a request it can still send goes, and only with its switch on.
     */
    @Test
    public void addFriendGoesOnlyWhileItSendsARequest() {
        switches(false, true, false);
        Node add = barButton("Adicionar", impression("friend", 1, " (dkc \"friendship_status\" \"CAN_REQUEST\")"));
        Node friends = barButton("Friends", impression("friend", 1, " (dkc \"friendship_status\" \"ARE_FRIENDS\")"));
        Node plain = barButton("Friends", impression("friend", 2));
        Node message = barButton("Message", impression("message", 2));
        assertEquals(Arrays.asList(friends, plain, message),
                ProfileNotes.children(Arrays.asList(add, friends, plain, message)));
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Add friend button. Removed: "
                + "Add friend button 1", counterLine());

        Node named = barButton("Add friend", impression("add_friend", 1));
        assertTrue(ProfileNotes.children(Collections.singletonList(named)).isEmpty());
    }

    /** An event naming two buttons, or a button no switch hides, keeps the node with every switch on. */
    @Test
    public void anEventThatDoesNotNameOneHiddenButtonStays() {
        switches(true, true, true);
        Node both = new Node().with(0x23, "\"profile_engagement_events\" \"message\" \"action\" \"action_bar\" "
                + "\"following_status\" \"action\" \"action_bar\"").with(0x2d, "button");
        Node signUp = barButton("Sign up", impression("sign_up", 2));
        Node unnamed = barButton("Message", new Node().with(0x23, "\"message\" \"action\" \"action_bar\""));
        List<Node> nodes = Arrays.asList(both, signUp, unnamed);
        assertSame(nodes, ProfileNotes.children(nodes));
    }

    private static Object readAttribute(Node node, int key) {
        try {
            java.lang.reflect.Field field = ProfileNotes.attributes(Node.class);
            return ((android.util.SparseArray<?>) field.get(node)).get(key);
        } catch (IllegalAccessException failure) {
            throw new AssertionError(failure);
        }
    }

    /** Only so many names are kept: the oldest go first, and a node naming one that's gone stays. */
    @Test
    public void theOldestNamesAreForgotten() {
        switches(true, false, false);
        ProfileButtons.attributes(header("first", attribute("MESSAGE")));
        for (int index = 0; index < ProfileButtons.MAX_ACTIONS; index++) {
            ProfileButtons.attributes(header("other" + index, attribute("LIKE")));
        }
        List<Node> nodes = Collections.singletonList(button("first"));
        assertSame(nodes, ProfileNotes.children(nodes));
    }

    /**
     * A person in search results (#778): the row's Add friend and its Follow or Following button go
     * to null, the row's own no-button, while their switch is on, and each is counted. The other
     * switch, every switch off, a paused Hushfacebook or settings not yet ready keep the button.
     */
    @Test
    public void searchResultButtonsGoWithTheirSwitch() {
        Object addFriend = new Object();
        Object follow = new Object();
        assertSame("Add friend went with every switch off", addFriend, ProfileButtons.searchAddFriend(addFriend));
        assertSame("Follow went with every switch off", follow, ProfileButtons.searchFollow(follow));
        assertNull("no button at all came back as one", ProfileButtons.searchAddFriend(null));

        switches(true, false, true);
        assertSame("the Follow or Message switch hid Add friend", addFriend, ProfileButtons.searchAddFriend(addFriend));
        assertNull("Follow stayed with its switch on", ProfileButtons.searchFollow(follow));
        switches(true, true, false);
        assertSame("the Add friend or Message switch hid Follow", follow, ProfileButtons.searchFollow(follow));
        assertNull("Add friend stayed with its switch on", ProfileButtons.searchAddFriend(addFriend));
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 2 removed. Last reason: "
                + ProfileButtons.SEARCH_ADD_FRIEND_REASON + ". Removed: " + ProfileButtons.SEARCH_ADD_FRIEND_REASON
                + " 1, " + ProfileButtons.SEARCH_FOLLOW_REASON + " 1", counterLine());

        switches(false, true, true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("a paused Hushfacebook hid Add friend", addFriend, ProfileButtons.searchAddFriend(addFriend));
        assertSame("a paused Hushfacebook hid Follow", follow, ProfileButtons.searchFollow(follow));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("before the settings were ready, Follow went", follow, ProfileButtons.searchFollow(follow)));
        assertNull("resumed, Follow didn't go again", ProfileButtons.searchFollow(follow));
    }
}
