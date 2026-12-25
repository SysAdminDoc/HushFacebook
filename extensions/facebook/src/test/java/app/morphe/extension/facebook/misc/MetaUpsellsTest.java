/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide Meta upsells: each of the ten switches starts off, and on it answers away only its own
 * promotions, counted. A no stays a no, Kotlin's suspend marker passes the Meta Verified hook
 * untouched, other post buttons, story tools and share targets stay in order, and off or paused every
 * answer is Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MetaUpsellsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /**
     * The ten switches, filled in once the rule has set the context: naming Settings in a static
     * field loads it at class init, before any context, and leaves BaseSettings broken for every
     * test that runs after it in this sandbox.
     */
    private BooleanSetting[] switches;

    /** What Kotlin hands back from a suspend method that hasn't finished, as far as the hook can tell. */
    private static final Object NOT_YET = new Object();

    /** Stands in for Facebook's enum of Create story tools, which names its constants the same way. */
    private enum StoryTool { TEXT_BASE, BOOMERANG, IMAGINE, TRY_IT }

    private static final List<StoryTool> TOOLS = Arrays.asList(StoryTool.values());

    /** Stands in for Facebook's enum of share sheet items, which names its constants the same way. */
    private enum ShareItem { SHARE_NOW, SHARE_TO_HATCH, SHARE_TO_THREADS, OFF_PLATFORM_WHATSAPP, COPY_LINK }

    private static final List<ShareItem> SHARE_ITEMS = Arrays.asList(ShareItem.values());

    /** Stands in for Facebook's enum of Facebook Plus entry points, which names its constants the same way. */
    private enum Entry {
        FB_POST_REELS_UPSELL, FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL, FB_STORY_VIEWER_SHEET_DIAMOND_UPSELL, MSGR_MENU
    }

    /**
     * Stands in for Facebook's Forum interstitial fragment: androidx's Fragment hands out its
     * activity through a public getActivity() the same way.
     */
    public static final class ForumScreen {
        private final Activity activity;

        ForumScreen() {
            this(Robolectric.buildActivity(Activity.class).setup().get());
        }

        ForumScreen(Activity activity) {
            this.activity = activity;
        }

        public Activity getActivity() {
            return activity;
        }
    }

    /** Stands in for a Bloks node, which keeps its attributes in a SparseArray the same way. */
    static final class Node {
        private final SparseArray<Object> attributes = new SparseArray<>();

        Node with(int key, Object value) {
            attributes.put(key, value);
            return this;
        }
    }

    /** Stands in for BloksParseResult: the layout's root node among fields that aren't nodes. */
    static final class Layout {
        private final Object timings = new Object();
        private final Node root;
        private final String mLoggingId = "bloks_layout";

        Layout(Node root) {
            this.root = root;
        }
    }

    private static Node text(String text) {
        return new Node().with(1, text);
    }

    private static Node column(Object... children) {
        return new Node().with(32, Arrays.asList(children));
    }

    private static Node button(String label, String action) {
        return new Node().with(1, label).with(40, action);
    }

    /**
     * The Groups tab's Forum card as a signed-in account saw it on 589 (#636): Forum, Get app, the
     * line under them, a carousel of your groups and Dismiss. [install] is what Get app opens.
     */
    private static Layout tabCard(String install) {
        return new Layout(column(
                column(text("Forum"), button("Get app", "(bk.action.navigation.OpenUrl \"" + install + "\")")),
                text("Dedicated app for going deeper on your groups and interests"),
                column(column(text("Hiking club")), column(text("Sourdough bakers"))),
                button("Dismiss", "(bk.action.core.Dismiss)")));
    }

    private static Layout tabCard() {
        return tabCard("https://forum.facebook.com/install?entrypoint=groups_tab");
    }

    /** The card at the top of a group on 589: its title, its line, Close and Try Forum, English only. */
    private static Layout groupCard() {
        return new Layout(column(
                text("Your groups just got an app"),
                text("Try Forum, a new app from Facebook for the groups and interests you care about most."),
                button("", "(bk.action.core.Close)"),
                button("Try Forum", "(bk.action.core.Open)")));
    }

    /** Another post button the call-to-action selector can show. */
    private static final String OTHER_CTA = "com.facebook.feed.plugins.calltoaction.impl.aistyles.AIStylesPlugin";

    @Before
    public void start() {
        switches = new BooleanSetting[] {Settings.HIDE_EDITS_UPSELLS, Settings.HIDE_THREADS_CROSS_POSTING,
                Settings.HIDE_THREADS_SHARE_BUTTON, Settings.HIDE_MUSE_SHARE_BUTTON, Settings.HIDE_META_VERIFIED_UPSELLS,
                Settings.HIDE_AVATAR_UPSELLS, Settings.HIDE_META_AI_IMAGINE,
                Settings.HIDE_META_AI_POST_BUTTONS, Settings.HIDE_FORUM_OFFER, Settings.HIDE_STORY_SUBSCRIPTION_OFFERS};
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        for (BooleanSetting setting : switches) setting.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.META_UPSELLS + ":")) return line;
        }
        return "";
    }

    /**
     * Whether each part hides, in the switches' order: Edits, Threads cross-posting, Threads in the
     * share sheet, Muse in the share sheet, Meta Verified, avatar stickers, Imagine, the other Meta AI
     * post buttons, the Forum app offer, Facebook Plus in stories.
     */
    private static boolean[] hiding() {
        boolean edits = !MetaUpsells.editsHeader(true) && !MetaUpsells.fetchEditsPill(true)
                && Boolean.FALSE.equals(MetaUpsells.fetchEditsPill(Boolean.TRUE));
        boolean threads = !MetaUpsells.threadsOnboarding(1);
        // One ask for both share switches, so each is counted once a round like the rest.
        List<?> shared = MetaUpsells.shareTargets(SHARE_ITEMS);
        boolean threadsShare = !shared.contains(ShareItem.SHARE_TO_THREADS);
        boolean museShare = !shared.contains(ShareItem.SHARE_TO_HATCH);
        boolean verified = Boolean.FALSE.equals(MetaUpsells.metaVerifiedSheet(Boolean.TRUE))
                && MetaUpsells.metaVerifiedLabel("Meta Verified") == null;
        boolean avatar = MetaUpsells.hidesAvatarUpsell();
        boolean imagine = MetaUpsells.hidesImagineCta(MetaUpsells.IMAGINE_ME_PLUGIN) && !MetaUpsells.imagineCapability(true)
                && !MetaUpsells.storyTools(TOOLS).contains(StoryTool.IMAGINE);
        boolean metaAiButtons = true;
        for (String plugin : MetaUpsells.META_AI_POST_PLUGINS) metaAiButtons &= MetaUpsells.hidesImagineCta(plugin);
        metaAiButtons &= MetaUpsells.hidesDeepDiveBelowCaption();
        ForumScreen screen = new ForumScreen();
        boolean forum = MetaUpsells.forumOfferView(screen, LayoutInflater.from(screen.getActivity())) != null
                & screen.getActivity().isFinishing() & MetaUpsells.hidesForumCard(tabCard());
        boolean storyPlus = MetaUpsells.hidesSubscriptionOffer(Entry.FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL)
                & MetaUpsells.hidesSubscriptionOffer(Entry.FB_STORY_VIEWER_SHEET_DIAMOND_UPSELL);
        return new boolean[] {edits, threads, threadsShare, museShare, verified, avatar, imagine, metaAiButtons, forum,
                storyPlus};
    }

    @Test
    public void everySwitchStartsOffAndFacebookDecides() {
        for (BooleanSetting setting : switches) assertFalse(setting.key + " starts on", setting.get());
        assertTrue(Arrays.toString(hiding()), Arrays.equals(new boolean[10], hiding()));
        assertSame("Create story's tools were copied with the switch off", TOOLS, MetaUpsells.storyTools(TOOLS));
        assertSame("the share sheet's items were copied with the switch off", SHARE_ITEMS, MetaUpsells.shareTargets(SHARE_ITEMS));
        assertEquals("Meta Verified", MetaUpsells.metaVerifiedLabel("Meta Verified"));
        assertEquals(Boolean.TRUE, MetaUpsells.fetchEditsPill(Boolean.TRUE));
    }

    @Test
    public void eachSwitchHidesOnlyItsOwnAndIsCounted() {
        for (int on = 0; on < switches.length; on++) {
            for (BooleanSetting setting : switches) setting.save(setting == switches[on]);
            boolean[] expected = new boolean[10];
            expected[on] = true;
            // Asked once per switch: each ask counts, so the counts below are one round of asks.
            boolean[] hid = hiding();
            assertTrue(switches[on].key + " hid " + Arrays.toString(hid), Arrays.equals(expected, hid));
        }
        String line = statusLine();
        assertTrue(line, line.contains(MetaUpsells.EDITS_HIDDEN + " 3"));
        assertTrue(line, line.contains(MetaUpsells.THREADS_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.VERIFIED_HIDDEN + " 2"));
        assertTrue(line, line.contains(MetaUpsells.AVATAR_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.IMAGINE_HIDDEN + " 3"));
        assertTrue(line, line.contains(MetaUpsells.THREADS_SHARE_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.MUSE_SHARE_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.META_AI_BUTTON_HIDDEN + " 5"));
        assertTrue(line, line.contains(MetaUpsells.CAPTION_DEEP_DIVE_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.FORUM_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.FORUM_CARD_HIDDEN + " 1"));
        assertTrue(line, line.contains(MetaUpsells.STORY_PLUS_HIDDEN + " 2"));
    }

    /**
     * Facebook Plus (#773): only the two places in stories get "no offer". Every other entry point,
     * and anything that isn't one, is left to Facebook's resolver.
     */
    @Test
    public void facebookPlusLeavesOnlyTheOffersInStories() {
        Settings.HIDE_STORY_SUBSCRIPTION_OFFERS.save(true);
        assertTrue(MetaUpsells.hidesSubscriptionOffer(Entry.FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL));
        assertTrue(MetaUpsells.hidesSubscriptionOffer(Entry.FB_STORY_VIEWER_SHEET_DIAMOND_UPSELL));
        assertFalse(MetaUpsells.hidesSubscriptionOffer(Entry.FB_POST_REELS_UPSELL));
        assertFalse(MetaUpsells.hidesSubscriptionOffer(Entry.MSGR_MENU));
        assertFalse("a name that isn't an entry point went",
                MetaUpsells.hidesSubscriptionOffer("FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL"));
        assertFalse(MetaUpsells.hidesSubscriptionOffer(null));
        String line = statusLine();
        assertTrue(line, line.contains(MetaUpsells.STORY_PLUS_HIDDEN + " 2"));
    }

    /**
     * The Edits pill over feed videos (#314) is left out of the request under Clean up Reels'
     * prompts and promos switch too. The Reels composer's Edits header stays the Edits switch's own.
     */
    @Test
    public void theEditsPillRequestAlsoGoesWithTheReelChipsSwitch() {
        try {
            Settings.HIDE_REEL_CHIPS.save(true);
            assertFalse("the chips switch kept the pill in the feed's request", MetaUpsells.fetchEditsPill(true));
            assertEquals("the chips switch kept the pill in the video queries", Boolean.FALSE, MetaUpsells.fetchEditsPill(Boolean.TRUE));
            assertTrue("the chips switch took the composer's Edits header", MetaUpsells.editsHeader(true));
            assertFalse("a request that didn't ask was turned around", MetaUpsells.fetchEditsPill(false));
            SettingsContextRule.withoutContext(() -> assertTrue("the pill went before the settings were ready",
                    MetaUpsells.fetchEditsPill(true)));
            Settings.HIDE_REEL_CHIPS.save(false);
            assertTrue("turning the switch off didn't bring the pill back", MetaUpsells.fetchEditsPill(true));
        } finally {
            Settings.HIDE_REEL_CHIPS.resetToDefault();
        }
    }

    /**
     * #314 on 588: the pill over a feed video is drawn from the video's Edits attribution, so its
     * getter answers none with either switch on, a pill already sent or cached included.
     */
    @Test
    public void theEditsAttributionGoesWithEitherSwitch() {
        try {
            assertFalse("the attribution went with both switches off", MetaUpsells.hidesEditsAttribution());
            Settings.HIDE_EDITS_UPSELLS.save(true);
            assertTrue("the Edits switch kept the attribution", MetaUpsells.hidesEditsAttribution());
            Settings.HIDE_EDITS_UPSELLS.save(false);
            Settings.HIDE_REEL_CHIPS.save(true);
            assertTrue("the chips switch kept the attribution", MetaUpsells.hidesEditsAttribution());
            SettingsContextRule.withoutContext(() -> assertFalse("the attribution went before the settings were ready",
                    MetaUpsells.hidesEditsAttribution()));
            Settings.HIDE_REEL_CHIPS.save(false);
            assertFalse("turning the switch off didn't bring the attribution back", MetaUpsells.hidesEditsAttribution());
        } finally {
            Settings.HIDE_EDITS_UPSELLS.resetToDefault();
            Settings.HIDE_REEL_CHIPS.resetToDefault();
        }
    }

    /**
     * #314 on 588: a Page's timeline builds the "Made with Edits" pill under a video from the pill the
     * server sent, so the builder hands over the pill's type and draws nothing for the Edits one with
     * either switch on. Every other pill stays.
     */
    @Test
    public void onlyTheEditsPillUnderAVideoGoesWithEitherSwitch() {
        try {
            assertFalse("the Edits pill went with both switches off", MetaUpsells.hidesDeepDivePill("edits_app"));
            Settings.HIDE_EDITS_UPSELLS.save(true);
            assertTrue("the Edits switch kept the Edits pill", MetaUpsells.hidesDeepDivePill("edits_app"));
            assertFalse("the Edits switch took the stars pill", MetaUpsells.hidesDeepDivePill("stars"));
            assertFalse("a pill with no type went", MetaUpsells.hidesDeepDivePill(null));
            Settings.HIDE_EDITS_UPSELLS.save(false);
            Settings.HIDE_REEL_CHIPS.save(true);
            assertTrue("the chips switch kept the Edits pill", MetaUpsells.hidesDeepDivePill("edits_app"));
            SettingsContextRule.withoutContext(() -> assertFalse("the Edits pill went before the settings were ready",
                    MetaUpsells.hidesDeepDivePill("edits_app")));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse("a paused Hushfacebook took the Edits pill", MetaUpsells.hidesDeepDivePill("edits_app"));
            PauseForTests.resume();
            Settings.HIDE_REEL_CHIPS.save(false);
            assertFalse("turning the switch off didn't bring the Edits pill back", MetaUpsells.hidesDeepDivePill("edits_app"));
            String line = statusLine();
            assertTrue(line, line.contains(MetaUpsells.EDITS_PILL_HIDDEN + " 2"));
        } finally {
            Settings.HIDE_EDITS_UPSELLS.resetToDefault();
            Settings.HIDE_REEL_CHIPS.resetToDefault();
        }
    }

    @Test
    public void theShareSheetKeepsItsOtherItemsInOrder() {
        Settings.HIDE_THREADS_SHARE_BUTTON.save(true);
        assertEquals("the share sheet's other items moved",
                Arrays.asList(ShareItem.SHARE_NOW, ShareItem.SHARE_TO_HATCH, ShareItem.OFF_PLATFORM_WHATSAPP, ShareItem.COPY_LINK),
                MetaUpsells.shareTargets(SHARE_ITEMS));
        List<ShareItem> without = Arrays.asList(ShareItem.SHARE_NOW, ShareItem.COPY_LINK);
        assertSame("a sheet with no Threads item was copied", without, MetaUpsells.shareTargets(without));
        assertSame(Collections.emptyList(), MetaUpsells.shareTargets(Collections.emptyList()));
        assertNull(MetaUpsells.shareTargets(null));
        assertFalse("a sheet with no Threads item was counted", statusLine().contains(MetaUpsells.THREADS_SHARE_HIDDEN + " 2"));
    }

    @Test
    public void museLeavesTheShareSheetOnItsOwnOrWithThreads() {
        Settings.HIDE_MUSE_SHARE_BUTTON.save(true);
        assertEquals("Muse's switch took more than Muse",
                Arrays.asList(ShareItem.SHARE_NOW, ShareItem.SHARE_TO_THREADS, ShareItem.OFF_PLATFORM_WHATSAPP, ShareItem.COPY_LINK),
                MetaUpsells.shareTargets(SHARE_ITEMS));
        List<ShareItem> noMuse = Arrays.asList(ShareItem.SHARE_NOW, ShareItem.SHARE_TO_THREADS);
        assertSame("a sheet with no Muse item was copied", noMuse, MetaUpsells.shareTargets(noMuse));
        assertFalse("a sheet with no Muse item was counted", statusLine().contains(MetaUpsells.MUSE_SHARE_HIDDEN + " 2"));

        Settings.HIDE_THREADS_SHARE_BUTTON.save(true);
        assertEquals("both switches on left one in or moved the rest",
                Arrays.asList(ShareItem.SHARE_NOW, ShareItem.OFF_PLATFORM_WHATSAPP, ShareItem.COPY_LINK),
                MetaUpsells.shareTargets(SHARE_ITEMS));
        String line = statusLine();
        assertTrue(line, line.contains(MetaUpsells.MUSE_SHARE_HIDDEN + " 2"));
        assertTrue(line, line.contains(MetaUpsells.THREADS_SHARE_HIDDEN + " 1"));
    }

    @Test
    public void imagineLeavesOtherButtonsAndToolsAsTheyWere() {
        Settings.HIDE_META_AI_IMAGINE.save(true);
        assertFalse("another post button got a no", MetaUpsells.hidesImagineCta(OTHER_CTA));
        assertFalse("a missing plugin name got a no", MetaUpsells.hidesImagineCta(null));
        assertEquals("Create story's other tools moved",
                Arrays.asList(StoryTool.TEXT_BASE, StoryTool.BOOMERANG, StoryTool.TRY_IT), MetaUpsells.storyTools(TOOLS));
        List<StoryTool> without = Arrays.asList(StoryTool.TEXT_BASE, StoryTool.TRY_IT);
        assertSame("a list with no Imagine was copied", without, MetaUpsells.storyTools(without));
        assertSame(Collections.emptyList(), MetaUpsells.storyTools(Collections.emptyList()));
        assertNull(MetaUpsells.storyTools(null));
    }

    @Test
    public void theOtherMetaAiButtonsLeaveImagineMeAndEveryOtherButton() {
        Settings.HIDE_META_AI_POST_BUTTONS.save(true);
        for (String plugin : MetaUpsells.META_AI_POST_PLUGINS) assertTrue(plugin + " kept its yes", MetaUpsells.hidesImagineCta(plugin));
        assertFalse("Imagine me got a no from the other switch", MetaUpsells.hidesImagineCta(MetaUpsells.IMAGINE_ME_PLUGIN));
        assertTrue("a business's AI agent button kept its yes",
                MetaUpsells.hidesImagineCta("com.facebook.feed.plugins.calltoaction.impl.bizaiagent.BizAiAgentCtaPlugin"));
        assertTrue("Meta AI's deep dive under a caption kept its model", MetaUpsells.hidesDeepDiveBelowCaption());
        assertFalse("a group invite button got a no",
                MetaUpsells.hidesImagineCta("com.facebook.feed.rows.sections.calltoaction.GroupsInviteFeedStoryCtaPlugin"));
        assertFalse("another post button got a no",
                MetaUpsells.hidesImagineCta("com.facebook.feed.plugins.calltoaction.impl.telluswhy.FeedTellUsWhyCtaPlugin"));
        assertFalse("a missing plugin name got a no", MetaUpsells.hidesImagineCta(null));
        String line = statusLine();
        assertTrue(line, line.contains(MetaUpsells.META_AI_BUTTON_HIDDEN + " 6"));
        assertTrue(line, line.contains(MetaUpsells.CAPTION_DEEP_DIVE_HIDDEN + " 1"));
        assertFalse(line, line.contains(MetaUpsells.IMAGINE_HIDDEN));
    }

    @Test
    public void aNoStaysANoAndTheSuspendMarkerPasses() {
        for (BooleanSetting setting : switches) setting.save(true);
        assertFalse(MetaUpsells.editsHeader(false));
        assertFalse(MetaUpsells.fetchEditsPill(false));
        assertFalse(MetaUpsells.threadsOnboarding(0));
        assertFalse(MetaUpsells.imagineCapability(false));
        assertSame("the eligibility check's not-yet marker was swapped", NOT_YET, MetaUpsells.metaVerifiedSheet(NOT_YET));
        assertEquals(Boolean.FALSE, MetaUpsells.metaVerifiedSheet(Boolean.FALSE));
        assertNull(MetaUpsells.metaVerifiedLabel(null));
        assertFalse("a no was counted", statusLine().contains("Counted"));
        // A gate that had no answer still sends a no, so the server isn't left to pick.
        assertEquals(Boolean.FALSE, MetaUpsells.fetchEditsPill((Boolean) null));
    }

    /**
     * The Forum offer (#636): on, the screen's activity is finished as its close button does and
     * the fragment gets an empty view. Off, or with no activity to finish, or handed something that
     * isn't a fragment, Facebook shows the screen.
     */
    @Test
    public void theForumOfferClosesLikeItsCloseButtonOnlyWhileOn() {
        ForumScreen off = new ForumScreen();
        assertNull(MetaUpsells.forumOfferView(off, LayoutInflater.from(off.getActivity())));
        assertFalse("the switch was off and the screen still closed", off.getActivity().isFinishing());

        Settings.HIDE_FORUM_OFFER.save(true);
        ForumScreen on = new ForumScreen();
        View answer = MetaUpsells.forumOfferView(on, LayoutInflater.from(on.getActivity()));
        assertTrue("no view for the fragment to hold", answer != null);
        assertTrue("the screen's activity is still open", on.getActivity().isFinishing());

        Activity host = Robolectric.buildActivity(Activity.class).setup().get();
        assertNull("a fragment with no activity yet", MetaUpsells.forumOfferView(new ForumScreen(null),
                LayoutInflater.from(host)));
        assertNull("not a fragment", MetaUpsells.forumOfferView(new Object(), LayoutInflater.from(host)));
        assertFalse(host.isFinishing());
        assertNull(MetaUpsells.forumOfferView(null, LayoutInflater.from(host)));
        assertTrue(statusLine(), statusLine().contains(MetaUpsells.FORUM_HIDDEN + " 1"));
    }

    /**
     * The Forum cards (#636): on, the Groups tab's card and the card at the top of a group leave,
     * by the install address, Forum's own scheme or the card's English text. Off, and before the
     * settings are ready, both stay, and a layout asked again follows the switch.
     */
    @Test
    public void theForumCardsLeaveWhileOn() {
        Layout tab = tabCard();
        Layout group = groupCard();
        assertFalse("the tab's card went with the switch off", MetaUpsells.hidesForumCard(tab));
        assertFalse("the group's card went with the switch off", MetaUpsells.hidesForumCard(group));

        Settings.HIDE_FORUM_OFFER.save(true);
        assertTrue("the Groups tab's Forum card stayed", MetaUpsells.hidesForumCard(tab));
        assertTrue("the card at the top of a group stayed", MetaUpsells.hidesForumCard(group));
        Layout german = new Layout(column(text("Forum"), text("Eine eigene App fuer deine Gruppen"),
                button("App holen", "(bk.action.navigation.OpenUrl \"https://forum.facebook.com\\/install\")")));
        assertTrue("a card in another language with the install address stayed", MetaUpsells.hidesForumCard(german));
        Layout scheme = new Layout(column(text("Forum"), button("Oeffnen", "ember://groups/12345")));
        assertTrue("a card opening Forum by its scheme stayed", MetaUpsells.hidesForumCard(scheme));
        SettingsContextRule.withoutContext(() -> assertFalse("a card went before the settings were ready",
                MetaUpsells.hidesForumCard(tabCard())));
        assertTrue(statusLine(), statusLine().contains(MetaUpsells.FORUM_CARD_HIDDEN + " 4"));

        Settings.HIDE_FORUM_OFFER.save(false);
        assertFalse("turning the switch off didn't bring the card back", MetaUpsells.hidesForumCard(tab));
    }

    /**
     * Only the cards leave: a group called Forum, the Menu's top and Also from Meta, which can list
     * Forum, a whole page that mentions it, and anything that isn't a layout all stay.
     */
    @Test
    public void everyOtherLayoutStays() {
        Settings.HIDE_FORUM_OFFER.save(true);
        assertFalse("a group named Forum went", MetaUpsells.hidesForumCard(new Layout(column(
                text("Forum"), text("Photography Forum"), button("Join", "(bk.action.groups.Join \"123\")")))));
        assertFalse("the Menu's top went", MetaUpsells.hidesForumCard(new Layout(column(
                new Node().with(7, "condensed_switcher_profile_test_key"),
                button("Forum", "https://forum.facebook.com/install")))));
        assertFalse("Also from Meta went", MetaUpsells.hidesForumCard(new Layout(column(
                text("Also from Meta"), button("Forum", "fb://forum?entrypoint=fb_bookmark_also_from_meta"),
                button("Get app", "https://forum.facebook.com/install")))));
        Object[] rows = new Object[MetaUpsells.CARD_NODES + 1];
        for (int at = 0; at < rows.length; at++) rows[at] = text("row " + at);
        rows[0] = text("Your groups just got an app");
        assertFalse("a page that mentions Forum went", MetaUpsells.hidesForumCard(new Layout(column(rows))));
        Node loop = new Node();
        loop.with(32, Arrays.asList(loop, text("Forum")));
        assertFalse("a node holding itself went", MetaUpsells.hidesForumCard(new Layout(loop)));
        assertFalse("a layout with no root went", MetaUpsells.hidesForumCard(new Layout(null)));
        assertFalse("something that isn't a layout went", MetaUpsells.hidesForumCard("Try Forum"));
        assertFalse(MetaUpsells.hidesForumCard(null));
        assertFalse(statusLine(), statusLine().contains(MetaUpsells.FORUM_CARD_HIDDEN));
    }

    @Test
    public void pausedEveryAnswerIsFacebooks() {
        for (BooleanSetting setting : switches) setting.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertTrue("a Hushfacebook paused by " + reason + " hid " + Arrays.toString(hiding()),
                    Arrays.equals(new boolean[10], hiding()));
            PauseForTests.resume();
        }
    }

    @Test
    public void theSwitchesTravelWithThePatch() {
        assertEquals(Arrays.asList(switches), PatchFamily.META_UPSELLS.switches);
        assertEquals("Hide Meta upsells", FamilyNames.META_UPSELLS);
    }
}
