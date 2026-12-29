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

import android.util.SparseArray;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Add friend and Follow on people in search results drawn as native templates (#778). A button
 * there is a template node whose tap is an action node among its attributes; the child lists
 * {@link ProfileNotes#children} reads leave out a button whose tap sends a friend request while the
 * Add friend switch is on, and one whose tap follows or unfollows while the Follow switch is on. The
 * row around the button, the person's own tap, other buttons and the actions themselves stay.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class TemplateButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Template types as the patch would fill them in (591 and 589 read these three; the rest are made up). */
    private static final int SEND_REQUEST = 49792;
    private static final int CANCEL_REQUEST = 49790;
    private static final int FOLLOW = 122;
    private static final int UNFOLLOW = 123;
    private static final int OPEN_PROFILE = 40001;
    private static final int RUN_ALL = 40002;
    private static final int BUTTON = 100;
    private static final int TEXT = 101;
    private static final int ROW = 102;

    /** Attribute keys, made up the same way. */
    private static final int ON_TAP = 0x2a;
    private static final int CHILDREN = 0x20;
    private static final int ACTIONS = 0x24;

    /** Stands in for a node class the patch reached: attributes, facts and a template type. */
    static final class TemplateStandIn implements BloksNode, TemplateNode {
        private final SparseArray<Object> attributes = new SparseArray<>();
        private final int type;
        private int facts;

        TemplateStandIn(int type) {
            this.type = type;
        }

        TemplateStandIn with(int key, Object value) {
            attributes.put(key, value);
            return this;
        }

        @Override
        public SparseArray<?> hushfacebookAttributes() {
            return attributes;
        }

        @Override
        public int hushfacebookFacts() {
            return facts;
        }

        @Override
        public void hushfacebookSetFacts(int facts) {
            this.facts = facts;
        }

        @Override
        public int hushfacebookTemplateType() {
            return type;
        }
    }

    private static TemplateStandIn button(int action) {
        return new TemplateStandIn(BUTTON).with(CHILDREN, new TemplateStandIn(TEXT)).with(ON_TAP, new TemplateStandIn(action));
    }

    @Before
    public void startClean() {
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
        TemplateButtons.useTypesForTests(String.valueOf(SEND_REQUEST), FOLLOW + "," + UNFOLLOW,
                SEND_REQUEST + "," + CANCEL_REQUEST + "," + FOLLOW + "," + UNFOLLOW + "," + OPEN_PROFILE + "," + RUN_ALL);
    }

    @After
    public void restore() {
        Settings.HIDE_PROFILE_ADD_FRIEND.resetToDefault();
        Settings.HIDE_PROFILE_FOLLOW.resetToDefault();
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    @Test
    public void addFriendLeavesTheSendButtonOutAndTheRowAndOtherButtonsStay() {
        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        TemplateStandIn addFriend = button(SEND_REQUEST);
        TemplateStandIn requested = button(CANCEL_REQUEST);
        TemplateStandIn follow = button(FOLLOW);
        TemplateStandIn name = new TemplateStandIn(TEXT);
        assertEquals(Arrays.asList(name, requested, follow),
                ProfileNotes.children(Arrays.asList(name, addFriend, requested, follow)));

        // The row holds the button among its children and opens the person on a tap: it stays.
        TemplateStandIn row = new TemplateStandIn(ROW).with(CHILDREN, Arrays.asList(name, addFriend))
                .with(ON_TAP, new TemplateStandIn(OPEN_PROFILE));
        List<?> rows = Arrays.asList(row, new TemplateStandIn(ROW));
        assertSame(rows, ProfileNotes.children(rows));
    }

    @Test
    public void followLeavesFollowAndFollowingOutEvenInsideAnotherAction() throws Exception {
        Settings.HIDE_PROFILE_FOLLOW.save(true);
        TemplateStandIn follow = button(FOLLOW);
        TemplateStandIn following = new TemplateStandIn(BUTTON).with(ON_TAP,
                new TemplateStandIn(RUN_ALL).with(ACTIONS, Arrays.asList(new TemplateStandIn(OPEN_PROFILE), new TemplateStandIn(UNFOLLOW))));
        TemplateStandIn addFriend = button(SEND_REQUEST);
        assertEquals(Arrays.asList(addFriend), ProfileNotes.children(Arrays.asList(follow, addFriend, following)));
        assertEquals(ProfileButtons.FOLLOW_REASON, TemplateButtons.hiddenAs(follow, ProfileButtons.FOLLOW));
        assertNull(TemplateButtons.hiddenAs(follow, ProfileButtons.ADD_FRIEND));
    }

    /**
     * 591's People rows tap Facebook's async action, which posts an "endpoint?payload" attribute
     * (#778, the S22's third pass). The Debug line names where each tap sends, up to its "?" and with
     * long digit runs masked, and leaves out text that reads as a name or a search.
     */
    @Test
    public void theDebugLineNamesWhereATapSendsWithoutNamesOrIds() {
        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            int endpoint = 0x25;
            TemplateStandIn async = new TemplateStandIn(RUN_ALL)
                    .with(endpoint, "/nt/friending/send/?profile_id=100012345678")
                    .with(0x30, "Maria Subia").with(0x31, "maria")
                    .with(ACTIONS, Arrays.asList(new TemplateStandIn(OPEN_PROFILE).with(endpoint, "/profile/100012345678/")));
            assertFalse("a tap the patch has no type for went", TemplateButtons.leftOut(new TemplateStandIn(BUTTON).with(ON_TAP, async)));
            List<String> lines = new java.util.ArrayList<>();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.msg != null && item.msg.contains("a native template node of type")) lines.add(item.msg);
            }
            assertEquals(1, lines.size());
            assertTrue(lines.get(0), lines.get(0).endsWith("a native template node of type " + BUTTON + " taps ["
                    + RUN_ALL + ", " + OPEN_PROFILE + "] sending [37=/nt/friending/send/, 37=/profile/#/]"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    @Test
    public void anActionInAListOfActionsIsNeverLeftOut() {
        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        Settings.HIDE_PROFILE_FOLLOW.save(true);
        List<?> actions = Arrays.asList(new TemplateStandIn(OPEN_PROFILE), new TemplateStandIn(SEND_REQUEST), new TemplateStandIn(FOLLOW));
        assertSame(actions, ProfileNotes.children(actions));
    }

    @Test
    public void withTheSwitchesOffOrNoTypesNothingIsLeftOut() {
        List<?> buttons = Arrays.asList(button(SEND_REQUEST), button(FOLLOW));
        assertSame(buttons, ProfileNotes.children(buttons));

        // A build the patch filled nothing in for: the switches on, every button stays.
        TemplateButtons.useTypesForTests("", "", "");
        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        Settings.HIDE_PROFILE_FOLLOW.save(true);
        List<?> fresh = Arrays.asList(button(SEND_REQUEST), button(FOLLOW));
        assertSame(fresh, ProfileNotes.children(fresh));
    }

    @Test
    public void aLeftOutButtonCountsUnderItsSwitch() {
        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        ProfileNotes.children(Arrays.asList(new TemplateStandIn(TEXT), button(SEND_REQUEST)));
        String line = null;
        for (String report : FeedFilterCounters.report()) {
            if (report.startsWith(ProfileButtons.ROUTE + ":")) line = report;
        }
        assertEquals(ProfileButtons.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Add friend button. Removed: "
                + "Add friend button 1", line);
    }

    /**
     * A button drawn without coming out of a child list (#778, the second S22 pass on 591): the one
     * method turning a template node into a component asks {@link TemplateButtons#leftOut} right
     * before drawing it. True for a button whose tap sends a friend request, three actions deep too;
     * false for the row around it, Requested, Follow with only Add friend on, and anything while the
     * switch is off.
     */
    @Test
    public void theComponentBuilderLeavesOutAButtonNoListHandedOut() {
        assertFalse("a button went with the switch off", TemplateButtons.leftOut(button(SEND_REQUEST)));

        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        TemplateStandIn addFriend = button(SEND_REQUEST);
        assertTrue("Add friend stayed", TemplateButtons.leftOut(addFriend));
        TemplateStandIn deep = new TemplateStandIn(BUTTON).with(ON_TAP, new TemplateStandIn(RUN_ALL).with(ACTIONS,
                Arrays.asList(new TemplateStandIn(RUN_ALL).with(ACTIONS, Arrays.asList(new TemplateStandIn(OPEN_PROFILE),
                        new TemplateStandIn(RUN_ALL).with(ACTIONS, Arrays.asList(new TemplateStandIn(SEND_REQUEST))))))));
        assertTrue("a friend request three actions deep stayed", TemplateButtons.leftOut(deep));

        TemplateStandIn row = new TemplateStandIn(ROW).with(CHILDREN, Arrays.asList(new TemplateStandIn(TEXT), addFriend))
                .with(ON_TAP, new TemplateStandIn(OPEN_PROFILE));
        assertFalse("the row went", TemplateButtons.leftOut(row));
        assertFalse("Requested went", TemplateButtons.leftOut(button(CANCEL_REQUEST)));
        assertFalse("Follow went with only Add friend on", TemplateButtons.leftOut(button(FOLLOW)));
        assertFalse("nothing went", TemplateButtons.leftOut(null));
        assertFalse("a node that isn't a template went", TemplateButtons.leftOut(new Object()));
    }

    /**
     * People in search results on 591 reached no rule here (#778, the S22's third pass), so two Debug
     * probes say where they go: each burst of native template containers is summed up, as Bloks or as
     * templates, when the next one starts, and a node no rule reads whose own text is a button's is
     * named once, without the other text it holds.
     */
    @Test
    public void theDebugProbesSumUpContainersAndNameAnUnreadButton() throws Exception {
        assertNull("the first container ended a burst", TemplateButtons.burst(true, 10_000));
        assertNull("one a second later ended it", TemplateButtons.burst(true, 11_000));
        assertNull(TemplateButtons.burst(false, 11_200));
        assertEquals("drew 2 as Bloks and 1 as templates in 1200 ms", TemplateButtons.burst(true, 13_000));

        Settings.HIDE_PROFILE_ADD_FRIEND.save(true);
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            int label = 0x30;
            TemplateStandIn addFriend = new TemplateStandIn(BUTTON).with(label, "Add friend").with(0x31, "Maria Subia");
            assertNull("a button no rule reads went", ProfileButtons.hiddenAs(addFriend, ProfileButtons.switches()));
            assertNull("a row went", ProfileButtons.hiddenAs(new TemplateStandIn(ROW).with(label, "Maria Subia"),
                    ProfileButtons.switches()));
            assertNull("the same button went", ProfileButtons.hiddenAs(addFriend, ProfileButtons.switches()));
            List<String> lines = new java.util.ArrayList<>();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.msg != null && item.msg.contains("a node no rule reads holds")) lines.add(item.msg);
            }
            assertEquals(lines.toString(), 1, lines.size());
            assertTrue(lines.get(0), lines.get(0).endsWith("a node no rule reads holds key " + label + " \"Add friend\" ("
                    + TemplateStandIn.class.getName() + ", 2 attributes)"));

            java.util.Map<String, Object> trees = new java.util.LinkedHashMap<>();
            trees.put("search_result_friending_button", new Object());
            trees.put("search_result_subtitle", new Object());
            ProfileButtons.attributes(trees);
            List<String> named = new java.util.ArrayList<>();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.msg != null && item.msg.contains("an attribute no rule reads is")) named.add(item.msg);
            }
            assertEquals(named.toString(), 1, named.size());
            assertTrue(named.get(0), named.get(0).endsWith(
                    "an attribute no rule reads is attribute search_result_friending_button (java.lang.Object)"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }
}
