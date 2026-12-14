/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.menu.MenuBloks;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The cost of the hooks on the Bloks node class's child getters (#727, discussion #719): they run for
 * every Bloks list in the app, so a node the patch gave {@link BloksNode} is read without reflection,
 * once, and a list that's neither the Menu nor a profile comes back as the same list. Every switch
 * that makes those hooks read nodes is on here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class BloksChildHooksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /**
     * A node the way the patched node class is: its attributes in a SparseArray field, so the old
     * reflective read still finds them, plus what {@link BloksNode} adds. Counts its attribute reads.
     */
    static final class PatchedNode implements BloksNode {
        private final SparseArray<Object> attributes = new SparseArray<>();
        private int facts;
        int reads;

        PatchedNode with(int key, Object value) {
            attributes.put(key, value);
            return this;
        }

        @Override
        public SparseArray<?> hushfacebookAttributes() {
            reads++;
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
    }

    private static PatchedNode column(Object... children) {
        return new PatchedNode().with(32, Arrays.asList(children));
    }

    @Before
    public void startClean() {
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
        Settings.HIDE_PROFILE_NOTES.save(true);
        Settings.HIDE_PROFILE_GIFTS.save(true);
        Settings.HIDE_PROFILE_MESSAGE.save(true);
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        Settings.HIDE_MENU_TAB_BADGE.save(true);
    }

    @After
    public void restore() {
        Settings.HIDE_PROFILE_NOTES.resetToDefault();
        Settings.HIDE_PROFILE_GIFTS.resetToDefault();
        Settings.HIDE_PROFILE_MESSAGE.resetToDefault();
        Settings.HIDE_MENU_CREATE_PAGE.resetToDefault();
        Settings.HIDE_MENU_SHORTCUTS.resetToDefault();
        Settings.HIDE_MENU_TAB_BADGE.resetToDefault();
        ProfileNotes.forgetForTests();
        ProfileButtons.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** A feed post's Bloks card: a header, a text and a row of buttons, three levels deep. */
    private static List<Object> feedCard(List<PatchedNode> all) {
        PatchedNode like = new PatchedNode().with(36, "(bk.action.fb.Like)").with(38, "Like");
        PatchedNode share = new PatchedNode().with(36, "(bk.action.fb.Share)").with(38, "Share");
        PatchedNode row = column(like, share).with(59, "row");
        PatchedNode header = new PatchedNode().with(38, "A friend").with(41, Collections.singletonList(row));
        PatchedNode text = new PatchedNode().with(38, "What a day").with(45, 12);
        all.addAll(Arrays.asList(like, share, row, header, text));
        return new ArrayList<>(Arrays.asList(header, text, row));
    }

    private static int reads(List<PatchedNode> nodes) {
        int reads = 0;
        for (PatchedNode node : nodes) reads += node.reads;
        return reads;
    }

    @Test
    public void aListThatIsNeitherTheMenuNorAProfileComesBackWithoutReflection() {
        List<PatchedNode> nodes = new ArrayList<>();
        List<Object> card = feedCard(nodes);

        assertSame(card, MenuBloks.children(card));
        assertSame(card, ProfileNotes.children(card));
        assertEquals("a patched node read by reflection", 0, ProfileNotes.lookupsForTests());
        int firstPass = reads(nodes);
        assertTrue("the first pass read the nodes", firstPass > 0);

        for (int pass = 0; pass < 3; pass++) {
            assertSame(card, MenuBloks.children(card));
            assertSame(card, ProfileNotes.children(card));
        }
        assertEquals("a patched node read by reflection", 0, ProfileNotes.lookupsForTests());
        assertEquals("each node's answer is kept by the node", firstPass, reads(nodes));
    }

    @Test
    public void theMenuStillLosesCreatePageBesideTheProfileRow() {
        PatchedNode profileRow = new PatchedNode().with(36, "condensed_switcher_profile_test_key");
        PatchedNode profile = column(profileRow).with(59, "profile");
        PatchedNode createPage = column(new PatchedNode().with(36, "condensed_switcher_create_another_profile_key")
                .with(38, "Create Facebook Page"));
        List<Object> switcher = Arrays.asList(profile, createPage);

        for (int pass = 0; pass < 2; pass++) {
            List<?> kept = MenuBloks.children(switcher);
            assertEquals("pass " + pass, Collections.singletonList(profile), kept);
        }
        assertEquals("a patched node read by reflection", 0, ProfileNotes.lookupsForTests());
        int reads = profileRow.reads + profile.reads + createPage.reads;
        MenuBloks.children(switcher);
        assertEquals("each node's answer is kept by the node", reads, profileRow.reads + profile.reads + createPage.reads);
    }

    @Test
    public void aProfileStillLosesItsNoteBubbleAndGiftButton() {
        PatchedNode picture = new PatchedNode().with(0x23, "profile_picture").with(0x31, 42);
        PatchedNode bubble = new PatchedNode().with(0x2d,
                "(bk.action.bloks.AsyncAction \"com.bloks.www.bloks.profile.note.self_note.tap_action.async\")");
        PatchedNode gift = new PatchedNode().with(0x2d,
                "(bk.action.fb.OpenUrl \"fb://gift/sendinterstitial/?recipient=4&entry_point=profile\")");
        List<Object> top = Arrays.asList(picture, bubble, gift);

        for (int pass = 0; pass < 2; pass++) {
            assertEquals("pass " + pass, Collections.singletonList(picture), ProfileNotes.children(top));
        }
        assertEquals("a patched node read by reflection", 0, ProfileNotes.lookupsForTests());
        int reads = picture.reads + bubble.reads + gift.reads;
        ProfileNotes.children(top);
        assertEquals("each node's answer is kept by the node", reads, picture.reads + bubble.reads + gift.reads);
    }

    /**
     * S22 pass 30: with every switch off, a hook on these getters costs one kept read. The switches
     * are read once and kept until one of them changes; while paused, nothing is kept.
     */
    @Test
    public void aHooksSwitchesAreReadOnceUntilOneChanges() {
        boolean[] on = {false};
        BloksFacts.Switches switches = new BloksFacts.Switches(() -> on[0]);
        for (int ask = 0; ask < 3; ask++) assertFalse(switches.on());
        assertEquals("read once while nothing changed", 1, switches.readsForTests());
        on[0] = true;
        assertFalse("kept until a switch says it changed", switches.on());
        switches.changed();
        assertTrue(switches.on());
        assertTrue(switches.on());
        assertEquals(2, switches.readsForTests());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        try {
            switches.changed();
            switches.on();
            switches.on();
            assertEquals("paused, nothing is kept", 4, switches.readsForTests());
        } finally {
            PauseForTests.resume();
        }
    }

    /** S22 pass 30: patched nodes left out on every layout pass are counted once, in the Menu and on a profile. */
    @Test
    public void aPatchedNodeLeftOutOnEveryPassIsCountedOnce() {
        PatchedNode profile = column(new PatchedNode().with(36, "condensed_switcher_profile_test_key"));
        PatchedNode createPage = column(new PatchedNode().with(36, "condensed_switcher_create_another_profile_key"));
        PatchedNode picture = new PatchedNode().with(0x23, "profile_picture");
        PatchedNode bubble = new PatchedNode().with(0x2d,
                "(bk.action.bloks.AsyncAction \"com.bloks.www.bloks.profile.note.self_note.tap_action.async\")");
        for (int pass = 0; pass < 3; pass++) {
            assertEquals(Collections.singletonList(profile), MenuBloks.children(Arrays.asList(profile, createPage)));
            assertEquals(Collections.singletonList(picture), ProfileNotes.children(Arrays.asList(picture, bubble)));
        }
        String menu = null;
        String notes = null;
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith("Menu Bloks:")) menu = line;
            if (line.startsWith(ProfileNotes.ROUTE + ":")) notes = line;
        }
        assertTrue(menu, menu != null && menu.contains(" 1 removed."));
        assertTrue(notes, notes != null && notes.contains(" 1 removed."));
    }

    @Test
    public void aNodeTheBuildDidNotPatchIsStillReadByReflection() {
        ProfileNotesForTests.Node bubble = ProfileNotesForTests.ownBubble();
        ProfileNotesForTests.Node picture = ProfileNotesForTests.picture();
        List<?> kept = ProfileNotes.children(Arrays.asList(picture, bubble));
        assertEquals(Collections.singletonList(picture), kept);
        assertTrue("an unpatched node was read some other way", ProfileNotes.lookupsForTests() > 0);
        assertFalse(kept.contains(bubble));
    }
}
