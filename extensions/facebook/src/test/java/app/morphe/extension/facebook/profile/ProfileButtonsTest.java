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
}
