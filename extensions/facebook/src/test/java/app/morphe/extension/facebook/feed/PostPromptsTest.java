/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Hide post prompts: with the switch on, a story the bumper predicate says has a bumper is answered
 * as one without, and counted; a story without one keeps Facebook's no. Off or paused, Facebook's
 * yes stands.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PostPromptsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_POST_PROMPTS.resetToDefault();
        Settings.HIDE_POST_FOLLOW_LINK.resetToDefault();
        Settings.HIDE_POST_SUBSCRIBE_LINK.resetToDefault();
        Settings.HIDE_POST_JOIN_BUTTON.resetToDefault();
        Settings.HIDE_POST_X.resetToDefault();
        Settings.HIDE_POST_COUNTS.resetToDefault();
        Settings.HIDE_POST_REACTIONS.resetToDefault();
        Settings.HIDE_COMMENT_REACTIONS.resetToDefault();
        Settings.HIDE_COMMENT_REACTION_COUNTS.resetToDefault();
        Settings.HIDE_REACTION_BUBBLES.resetToDefault();
        Settings.HIDE_REACTOR_NAMES.resetToDefault();
        Settings.SHOW_POST_COMMENT_BUTTON.resetToDefault();
        HookStatus.clear();
    }

    /**
     * A post whose author turned comments off or limited who can comment answers no to "can you
     * comment", which leaves its Comment button out (#299). With the switch on, that no becomes a
     * yes and the status line counts it. A post you can comment on keeps its yes either way, and
     * off, paused or before the settings are ready the no stays.
     */
    @Test
    public void aPostYouCantCommentOnKeepsItsCommentButtonOnlyWithTheSwitchOn() {
        assertFalse(Settings.SHOW_POST_COMMENT_BUTTON.defaultValue);
        assertFalse("asked as each footer is built, so no restart", Settings.SHOW_POST_COMMENT_BUTTON.rebootApp);
        assertFalse("off, a post you can't comment on got the button", PostPrompts.showsCommentButton(false));
        assertTrue("off, a post you can comment on lost the button", PostPrompts.showsCommentButton(true));

        Settings.SHOW_POST_COMMENT_BUTTON.save(true);
        assertTrue("on, a post you can't comment on has no button", PostPrompts.showsCommentButton(false));
        assertTrue("on, a post you can comment on lost the button", PostPrompts.showsCommentButton(true));
        assertTrue(String.valueOf(statusLine()), statusLine().contains(PostPrompts.COMMENT_KEPT + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, a post you can't comment on got the button", PostPrompts.showsCommentButton(false));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse(
                "before the settings were ready, a post you can't comment on got the button",
                PostPrompts.showsCommentButton(false)));
        Settings.SHOW_POST_COMMENT_BUTTON.save(false);
        assertFalse(PostPrompts.showsCommentButton(false));
    }

    /** Stands in for Facebook's footer item enum: obfuscated names, the server's name from toString. */
    enum FooterItem {
        A("REACT"), B("COMMENT"), C("SHARE"), D("SEND");

        private final String serverValue;

        FooterItem(String serverValue) {
            this.serverValue = serverValue;
        }

        @Override
        public String toString() {
            return serverValue;
        }
    }

    /**
     * #299: a post can come with its buttons named by the server, and on one you can't comment on
     * that list has no Comment. With the switch on, Comment goes back right after Like; off, or on a
     * post you can comment on, or a list with Comment or without Like, it's the very same list.
     */
    @Test
    public void aSentButtonListWithoutCommentGetsItBackAfterLikeOnlyWithTheSwitchOn() {
        List<FooterItem> sent = Arrays.asList(FooterItem.A, FooterItem.C, FooterItem.D);
        assertSame("off, the sent list changed", sent, PostPrompts.withCommentButton(sent, false));

        Settings.SHOW_POST_COMMENT_BUTTON.save(true);
        assertEquals(Arrays.asList(FooterItem.A, FooterItem.B, FooterItem.C, FooterItem.D),
                PostPrompts.withCommentButton(sent, false));
        assertEquals(Arrays.asList(FooterItem.A, FooterItem.C, FooterItem.D), sent);
        assertTrue(String.valueOf(statusLine()), statusLine().contains(PostPrompts.COMMENT_KEPT + " 1"));

        assertSame("a post you can comment on changed", sent, PostPrompts.withCommentButton(sent, true));
        List<FooterItem> withComment = Arrays.asList(FooterItem.A, FooterItem.B, FooterItem.C);
        assertSame("a list with Comment changed", withComment, PostPrompts.withCommentButton(withComment, false));
        List<FooterItem> noLike = Arrays.asList(FooterItem.C, FooterItem.D);
        assertSame("a list without Like changed", noLike, PostPrompts.withCommentButton(noLike, false));
        assertNull(PostPrompts.withCommentButton(null, false));
        List<Object> strangers = Arrays.asList("REACT", "SHARE");
        assertSame("a list that isn't the enum changed", strangers, PostPrompts.withCommentButton(strangers, false));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the sent list changed", sent, PostPrompts.withCommentButton(sent, false));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame(
                "before the settings were ready, the sent list changed", sent, PostPrompts.withCommentButton(sent, false)));

        // The builder's start hands over the post's answer and its returns use it once.
        PostPrompts.footerPost(false);
        assertEquals(Arrays.asList(FooterItem.A, FooterItem.B, FooterItem.C, FooterItem.D), PostPrompts.withCommentButton(sent));
        assertSame("a second list reused the last post's answer", sent, PostPrompts.withCommentButton(sent));
        PostPrompts.footerPost(true);
        assertSame("a post you can comment on changed", sent, PostPrompts.withCommentButton(sent));
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.POST_PROMPTS + ":")) return line;
        }
        return null;
    }

    @Test
    public void aBumperIsAnsweredAwayAndNoBumperStaysNo() {
        assertTrue("the switch doesn't start on", Settings.HIDE_POST_PROMPTS.get());
        assertFalse("a post kept its bumper", PostPrompts.keep(true));
        assertFalse("a post without a bumper got one", PostPrompts.keep(false));
        assertEquals(FamilyNames.POST_PROMPTS + ": invoked 2, 1 found, 0 missing. Counted: "
                + PostPrompts.HIDDEN + " 1", statusLine());
    }

    @Test
    public void offOrPausedTheBumperStays() {
        Settings.HIDE_POST_PROMPTS.save(false);
        assertTrue(PostPrompts.keep(true));
        assertFalse(PostPrompts.keep(false));
        Settings.HIDE_POST_PROMPTS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertTrue("a Hushfacebook paused by " + reason + " hid a bumper", PostPrompts.keep(true));
            PauseForTests.resume();
        }
    }

    /**
     * The Subscribe link: the switch starts off, so the title plugin's yes stays a yes. Turned on, a
     * yes becomes a no, a no stays a no, and the count and the status line say so.
     */
    @Test
    public void theSubscribeLinkStaysUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_POST_SUBSCRIBE_LINK.get());
        assertTrue(PostPrompts.showFollowLink(true));
        assertFalse(PostPrompts.showFollowLink(false));

        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        assertTrue("the Follow switch hid a Subscribe link", PostPrompts.showFollowLink(true));

        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        assertFalse("a header kept its Subscribe link", PostPrompts.showFollowLink(true));
        assertFalse(PostPrompts.showFollowLink(false));
        assertTrue("the status line doesn't count the hidden link", statusLine().contains(PostPrompts.SUBSCRIBE_HIDDEN + " 1"));
    }

    /**
     * #778: the Follow after a commenter's name in a group post's or a Page's comments goes with the
     * Follow switch. Off, the picker's answer stands either way; on, a yes becomes no and is counted,
     * and a no stays no. The Subscribe switch doesn't reach it.
     */
    @Test
    public void aCommentsFollowGoesWithTheFollowSwitch() {
        assertTrue("a comment lost its Follow with the switch off", PostPrompts.showCommentFollow(true));
        assertFalse(PostPrompts.showCommentFollow(false));
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        assertTrue("the Subscribe switch hid a comment's Follow", PostPrompts.showCommentFollow(true));

        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        assertFalse("a comment kept its Follow", PostPrompts.showCommentFollow(true));
        assertFalse(PostPrompts.showCommentFollow(false));
        assertTrue("the status line doesn't count the hidden Follow",
                statusLine().contains(PostPrompts.COMMENT_FOLLOW_HIDDEN + " 1"));
    }

    /**
     * The Follow link (#434): when the subscribe check says no, the plugin picker looks for a Follow,
     * Follow back or Following text, and that goes only while the Follow switch is on.
     */
    @Test
    public void theFollowLinkStaysUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_POST_FOLLOW_LINK.get());
        assertFalse(PostPrompts.showFollowLink(false));
        assertFalse("the picker lost its Follow text with the switch off", PostPrompts.hideFollowRoute());

        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        assertFalse(PostPrompts.showFollowLink(false));
        assertFalse("the Subscribe switch hid a Follow link", PostPrompts.hideFollowRoute());

        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        assertFalse(PostPrompts.showFollowLink(false));
        assertTrue("a header kept its Follow link", PostPrompts.hideFollowRoute());
        assertTrue("the status line doesn't count the hidden link", statusLine().contains(PostPrompts.FOLLOW_HIDDEN + " 1"));
    }

    /**
     * A header whose Subscribe link the switch held back doesn't get a Follow link in its place,
     * even with the Follow switch off, and the next header is asked afresh.
     */
    @Test
    public void aHeldSubscribeLinkIsntSwappedForAFollowLink() {
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        assertFalse(PostPrompts.showFollowLink(true));
        assertTrue("the picker offered a Follow text in place of the held Subscribe link", PostPrompts.hideFollowRoute());
        assertFalse("the held answer reached the next header", PostPrompts.hideFollowRoute());

        assertFalse(PostPrompts.showFollowLink(true));
        assertFalse("a header without Subscribe kept the earlier header's answer", PostPrompts.showFollowLink(false));
        assertFalse("a header Facebook offered no Subscribe lost its Follow text", PostPrompts.hideFollowRoute());
    }

    @Test
    public void theJoinButtonStaysUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_POST_JOIN_BUTTON.get());
        assertFalse("the header was cut with the switch off", PostPrompts.hideJoinButton());
        Settings.HIDE_POST_JOIN_BUTTON.save(true);
        assertTrue("the header kept its Join button", PostPrompts.hideJoinButton());
        assertTrue("the status line doesn't count the hidden button", statusLine().contains(PostPrompts.JOIN_HIDDEN + " 1"));
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        Settings.HIDE_POST_JOIN_BUTTON.save(false);
        assertFalse("the follow switch hid the Join button", PostPrompts.hideJoinButton());
    }

    @Test
    public void theJoinGroupBarFollowsTheJoinSwitch() {
        assertFalse("the bar was cut with the switch off", PostPrompts.hideVideoJoinBar());
        Settings.HIDE_POST_JOIN_BUTTON.save(true);
        assertTrue("a group's video kept its Join group bar", PostPrompts.hideVideoJoinBar());
        assertTrue("the status line doesn't count the hidden bar", statusLine().contains(PostPrompts.JOIN_BAR_HIDDEN + " 1"));
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        Settings.HIDE_POST_JOIN_BUTTON.save(false);
        assertFalse("the follow switch hid the Join group bar", PostPrompts.hideVideoJoinBar());
    }

    /** A group reel's Join or Joined button follows the Join switch: off it stays, on it goes, paused it's back (#649). */
    @Test
    public void aGroupReelsJoinButtonFollowsTheJoinSwitch() {
        assertEquals("the reel's button went with the switch off", 1, PostPrompts.reelJoinButton(1));
        assertEquals("a reel Facebook gives no button got one", 0, PostPrompts.reelJoinButton(0));
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        assertEquals("the follow switch hid the reel's button", 1, PostPrompts.reelJoinButton(1));

        Settings.HIDE_POST_JOIN_BUTTON.save(true);
        assertEquals("a group reel kept its Join button", 0, PostPrompts.reelJoinButton(1));
        assertEquals("a reel Facebook gives no button got one", 0, PostPrompts.reelJoinButton(0));
        assertTrue("the status line doesn't count the reel's button", statusLine().contains(PostPrompts.REEL_JOIN_HIDDEN + " 1"));
        assertFalse("the reel's button counted as a header's", statusLine().contains(PostPrompts.JOIN_HIDDEN));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook hid the reel's button", 1, PostPrompts.reelJoinButton(1));
    }

    /** The X: starts off, so Facebook's yes stands; on, a yes becomes a no; paused, the yes is back. */
    @Test
    public void theXStaysUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_POST_X.get());
        assertTrue("the X went with the switch off", PostPrompts.showPostX(1));
        assertFalse(PostPrompts.showPostX(0));

        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        Settings.HIDE_POST_JOIN_BUTTON.save(true);
        assertTrue("another post switch hid the X", PostPrompts.showPostX(true));

        Settings.HIDE_POST_X.save(true);
        assertFalse("a post kept its X", PostPrompts.showPostX(1));
        assertFalse("a post without an X got one", PostPrompts.showPostX(false));
        assertTrue("the status line doesn't count the hidden X", statusLine().contains(PostPrompts.POST_X_HIDDEN + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("a paused Hushfacebook hid the X", PostPrompts.showPostX(true));
    }

    /** The Reels row's X follows the same switch: off it stays, on it goes, paused it's back. */
    @Test
    public void theReelsRowXFollowsThePostXSwitch() {
        assertTrue("the Reels row lost its X with the switch off", PostPrompts.showReelsRowX(1));
        assertFalse("a Reels row that can't be hidden got an X", PostPrompts.showReelsRowX(0));

        Settings.HIDE_POST_X.save(true);
        assertFalse("the Reels row kept its X", PostPrompts.showReelsRowX(1));
        assertFalse(PostPrompts.showReelsRowX(false));
        assertTrue("the status line doesn't count the Reels row's X",
                statusLine().contains(PostPrompts.REELS_ROW_X_HIDDEN + " 1"));
        assertFalse("the Reels row's X counted as a post's", statusLine().contains(PostPrompts.POST_X_HIDDEN));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("a paused Hushfacebook hid the Reels row's X", PostPrompts.showReelsRowX(true));
    }

    @Test
    public void pausedTheJoinButtonStays() {
        Settings.HIDE_POST_JOIN_BUTTON.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook hid the Join button", PostPrompts.hideJoinButton());
        assertFalse("a paused Hushfacebook hid the Join group bar", PostPrompts.hideVideoJoinBar());
    }

    /** The switches are independent: none of their hooks answers for another. */
    @Test
    public void thePromptsSwitchAndTheFollowSwitchesDontShareAnAnswer() {
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        Settings.HIDE_POST_PROMPTS.save(false);
        assertTrue("the follow switches hid a bumper", PostPrompts.keep(true));
        assertFalse(PostPrompts.showFollowLink(true));
        Settings.HIDE_POST_FOLLOW_LINK.save(false);
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(false);
        Settings.HIDE_POST_PROMPTS.save(true);
        assertFalse(PostPrompts.keep(true));
        assertTrue("the prompts switch hid a Subscribe link", PostPrompts.showFollowLink(true));
        assertFalse(PostPrompts.showFollowLink(false));
        assertFalse("the prompts switch hid a Follow link", PostPrompts.hideFollowRoute());
    }

    @Test
    public void pausedTheFollowAndSubscribeLinksStay() {
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertTrue("a Hushfacebook paused by " + reason + " hid the Subscribe link", PostPrompts.showFollowLink(true));
            assertFalse("a Hushfacebook paused by " + reason + " hid the Follow link", PostPrompts.hideFollowRoute());
            PauseForTests.resume();
        }
    }

    /** The subscribe hook hands Facebook's answer over as an int too. */
    @Test
    public void theSubscribeEntrysIntReadsNonZeroAsYes() {
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(true);
        assertFalse(PostPrompts.showFollowLink(1));
        assertFalse(PostPrompts.showFollowLink(0));
        Settings.HIDE_POST_SUBSCRIBE_LINK.save(false);
        assertTrue(PostPrompts.showFollowLink(1));
        assertFalse(PostPrompts.showFollowLink(0));
    }

    /**
     * A collab post's or a partnership ad's own " . Follow" text (#396): Facebook's text until the
     * switch is on, then an empty text of the same kind, so a span-carrying builder stays one.
     */
    @Test
    public void theCollabFollowTextEmptiesOnlyWithTheSwitchOn() {
        android.text.SpannableStringBuilder follow = new android.text.SpannableStringBuilder(" . Follow");
        assertEquals(follow, PostPrompts.followText(follow));

        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        CharSequence hidden = PostPrompts.followText(follow);
        assertEquals("a collab header kept its Follow text", 0, hidden.length());
        assertTrue("the empty text lost its span type", hidden instanceof android.text.Spannable);
        assertEquals("the plugin's own text was changed", " . Follow", follow.toString());
        assertNull(PostPrompts.followText(null));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook hid the collab Follow text", follow, PostPrompts.followText(follow));
        PauseForTests.resume();
    }

    /**
     * The counts (#180): the switch starts off, so the count builder writes Facebook's number. On,
     * the builder is told to give its zero answer, the empty text that leaves the word on the
     * button, and the status line counts it. Off again, the number is back.
     */
    @Test
    public void theCountsStayUntilTheirSwitchIsOn() {
        assertFalse("the switch doesn't start on", Settings.HIDE_POST_COUNTS.get());
        assertFalse("a count went with the switch off", PostPrompts.hidePostCounts());

        Settings.HIDE_POST_COUNTS.save(true);
        assertTrue("a count stayed with the switch on", PostPrompts.hidePostCounts());
        assertTrue("the status line doesn't count the hidden count",
                statusLine().contains(PostPrompts.COUNTS_HIDDEN + " 1"));

        Settings.HIDE_POST_COUNTS.save(false);
        assertFalse("turning the switch off didn't bring the count back", PostPrompts.hidePostCounts());
    }

    @Test
    public void pausedTheCountsStay() {
        Settings.HIDE_POST_COUNTS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " hid a count", PostPrompts.hidePostCounts());
            PauseForTests.resume();
        }
        assertTrue("resumed, the count didn't go again", PostPrompts.hidePostCounts());
    }

    /** The counts switch answers for nothing else, and the other two don't answer for it. */
    @Test
    public void theCountsSwitchSharesNoAnswer() {
        Settings.HIDE_POST_COUNTS.save(true);
        Settings.HIDE_POST_PROMPTS.save(false);
        assertTrue("the counts switch hid a bumper", PostPrompts.keep(true));
        assertTrue("the counts switch hid a Follow link", PostPrompts.showFollowLink(true));
        Settings.HIDE_POST_COUNTS.save(false);
        Settings.HIDE_POST_PROMPTS.save(true);
        Settings.HIDE_POST_FOLLOW_LINK.save(true);
        assertFalse("the other switches hid a count", PostPrompts.hidePostCounts());
    }

    /** The reaction preview (#158): off draws it, on leaves it undrawn, off again brings it back. */
    @Test
    public void theReactionPreviewIsDrawnUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start on", Settings.HIDE_POST_REACTIONS.get());
        assertFalse("a preview went with the switch off", PostPrompts.hideReactionPreview());

        Settings.HIDE_POST_REACTIONS.save(true);
        assertTrue("a preview stayed with the switch on", PostPrompts.hideReactionPreview());
        assertTrue("the status line doesn't count the hidden preview",
                statusLine().contains(PostPrompts.REACTIONS_HIDDEN + " 1"));

        Settings.HIDE_POST_REACTIONS.save(false);
        assertFalse("turning the switch off didn't bring the preview back", PostPrompts.hideReactionPreview());
    }

    @Test
    public void pausedTheReactionPreviewIsDrawn() {
        Settings.HIDE_POST_REACTIONS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " hid the preview", PostPrompts.hideReactionPreview());
            PauseForTests.resume();
        }
        assertTrue("resumed, the preview didn't go again", PostPrompts.hideReactionPreview());
    }

    /** Short counts (#721): K, M and B, the decimal cut, never rounded up, and dropped when it's 0. */
    @Test
    public void aShortCountCutsToOneDecimalOrNone() {
        Locale us = Locale.US;
        assertNull("a count under 1,000 was shortened", PostPrompts.shortCount(999, false, us));
        assertEquals("1K", PostPrompts.shortCount(1000, false, us));
        assertEquals("1K", PostPrompts.shortCount(1050, false, us));
        assertEquals("1.2K", PostPrompts.shortCount(1234, false, us));
        assertEquals("1K", PostPrompts.shortCount(1234, true, us));
        assertEquals("2K", PostPrompts.shortCount(2000, false, us));
        assertEquals("2.9K", PostPrompts.shortCount(2999, false, us));
        assertEquals("2K", PostPrompts.shortCount(2999, true, us));
        assertEquals("4.1K", PostPrompts.shortCount(4100, false, us));
        assertEquals("43.8K", PostPrompts.shortCount(43878, false, us));
        assertEquals("43K", PostPrompts.shortCount(43878, true, us));
        assertEquals("999.9K", PostPrompts.shortCount(999_999, false, us));
        assertEquals("1.2M", PostPrompts.shortCount(1_234_567, false, us));
        assertEquals("1M", PostPrompts.shortCount(1_234_567, true, us));
        assertEquals("2.1B", PostPrompts.shortCount(2_100_000_000L, false, us));
        assertEquals("a German phone's decimal comma", "43,8K", PostPrompts.shortCount(43878, false, Locale.GERMANY));
        assertEquals("999K", PostPrompts.shortCount(999_000, true, us));
    }

    /** The count builder's number (#721): Facebook's until the switch is on, and Facebook's again paused. */
    @Test
    public void aPostsCountsReadShortOnlyWithTheSwitch() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            assertEquals("43,878", PostPrompts.postCountNumber(43878, "43,878"));
            Settings.SHORT_POST_COUNTS.save(true);
            assertEquals("43.8K", PostPrompts.postCountNumber(43878, "43,878"));
            assertEquals("a count under 1,000 isn't Facebook's", "999", PostPrompts.postCountNumber(999, "999"));
            assertNull(PostPrompts.postCountNumber(43878, null));
            Settings.SHORT_POST_COUNTS_WHOLE.save(true);
            assertEquals("43K", PostPrompts.postCountNumber(43878, "43,878"));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, the count was shortened", "43,878", PostPrompts.postCountNumber(43878, "43,878"));
            PauseForTests.resume();
            Settings.SHORT_POST_COUNTS.save(false);
            assertEquals("the decimal switch alone shortened it", "43,878", PostPrompts.postCountNumber(43878, "43,878"));
        } finally {
            Locale.setDefault(before);
        }
    }

    /**
     * The bling bar paints ten segments, and only the reaction ones go with the switch (#721): the
     * comment, share and view counts beside them stay. Bits 0 to 2 are 591's token pile, social
     * sentence and reactors count; 5 and 6 its comments and shares counts.
     */
    @Test
    public void theBlingBarKeepsItsCommentAndShareCountsWithTheReactionsHidden() {
        int reactions = 0b111;
        for (int segment = 0; segment < 10; segment++) {
            assertFalse("segment " + segment + " went with the switch off", PostPrompts.blingBarSegment(reactions, segment));
        }

        Settings.HIDE_POST_REACTIONS.save(true);
        for (int segment = 0; segment < 3; segment++) {
            assertTrue("reaction segment " + segment + " stayed with the switch on", PostPrompts.blingBarSegment(reactions, segment));
        }
        for (int segment = 3; segment < 10; segment++) {
            assertFalse("segment " + segment + " (comments 5, shares 6, views 7) went with the reactions",
                    PostPrompts.blingBarSegment(reactions, segment));
        }
        assertFalse("an index past the bits was hidden", PostPrompts.blingBarSegment(reactions, 40));
        assertFalse("a negative index was hidden", PostPrompts.blingBarSegment(reactions, -1));
        assertFalse("a bar with no reaction bits hid a segment", PostPrompts.blingBarSegment(0, 0));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, a reaction segment went", PostPrompts.blingBarSegment(reactions, 0));
        PauseForTests.resume();
    }

    /**
     * Keep the reaction count (#721): with Hide the reaction preview on posts on, the post's count stays
     * wherever Facebook draws it, the bling bar's count segment included, while its faces, its names
     * line and a "Sam and 55 others" summary stay hidden. Off, the count goes with the faces (#483), and
     * on its own it changes nothing.
     */
    @Test
    public void keepTheReactionCountLeavesTheCountWithTheFacesHidden() {
        int bar = 0b111 | (0b100 << PostPrompts.COUNT_SEGMENT);
        Settings.HIDE_POST_REACTIONS.save(true);
        assertTrue("the count segment stayed with only the Hide switch on", PostPrompts.blingBarSegment(bar, 2));
        assertNull("the count stayed with only the Hide switch on", PostPrompts.reactionCount("56"));

        Settings.KEEP_REACTION_COUNT.save(true);
        assertTrue("the faces came back", PostPrompts.blingBarSegment(bar, 0));
        assertTrue("the names line came back", PostPrompts.blingBarSegment(bar, 1));
        assertFalse("the bar's count segment went", PostPrompts.blingBarSegment(bar, 2));
        assertTrue("a count segment no bit names came back", PostPrompts.blingBarSegment(0b111, 2));
        assertFalse("the comments count went", PostPrompts.blingBarSegment(bar, 5));
        assertEquals("the count beside the Like button went", "56", PostPrompts.reactionCount("56"));
        assertEquals("a short count went", "1.2K", PostPrompts.reactionCount("1.2K"));
        assertNull("the names came back with the count", PostPrompts.reactionCount("Sam and 55 others"));
        assertNull("a name came back", PostPrompts.reactionCount("Sam"));
        assertEquals("the FDS bar's count went", "15", PostPrompts.blingBarCount("15"));
        assertEquals("a search card's count went", "13", PostPrompts.searchReactionCount("13"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the faces went", PostPrompts.blingBarSegment(bar, 0));
        PauseForTests.resume();

        Settings.HIDE_POST_REACTIONS.save(false);
        assertFalse("Keep the reaction count alone hid the faces", PostPrompts.blingBarSegment(bar, 0));
        assertEquals("Keep the reaction count alone changed the count", "56", PostPrompts.reactionCount("56"));
    }

    /**
     * The friend bubbles over a post's media (#483): off Facebook draws them, on the row answers
     * null, the other reaction switches leave them alone, and a paused Hushfacebook draws them.
     */
    @Test
    public void theFriendBubblesStayUntilTheirSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_REACTION_BUBBLES.get());
        assertFalse("the bubbles went with the switch off", PostPrompts.hideReactionBubbles());

        Settings.HIDE_POST_REACTIONS.save(true);
        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertFalse("another reaction switch hid the bubbles", PostPrompts.hideReactionBubbles());

        Settings.HIDE_REACTION_BUBBLES.save(true);
        assertTrue("the bubbles stayed with the switch on", PostPrompts.hideReactionBubbles());
        assertTrue("the status line doesn't count the hidden bubbles",
                statusLine().contains(PostPrompts.BUBBLES_HIDDEN + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook hid the bubbles", PostPrompts.hideReactionBubbles());
        PauseForTests.resume();

        Settings.HIDE_REACTION_BUBBLES.save(false);
        assertFalse("turning the switch off didn't bring the bubbles back", PostPrompts.hideReactionBubbles());
    }

    /**
     * The line naming who reacted to a post (#483): off Facebook draws it, on both checks answer no,
     * the other reaction switches leave it alone, and a paused Hushfacebook draws it.
     */
    @Test
    public void theReactorLineStaysUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start off", Settings.HIDE_REACTOR_NAMES.get());
        assertFalse("the line went with the switch off", PostPrompts.hideReactorNames());

        Settings.HIDE_POST_REACTIONS.save(true);
        Settings.HIDE_REACTION_BUBBLES.save(true);
        assertFalse("another reaction switch hid the line", PostPrompts.hideReactorNames());

        Settings.HIDE_REACTOR_NAMES.save(true);
        assertTrue("the line stayed with the switch on", PostPrompts.hideReactorNames());
        assertTrue("the status line doesn't count the hidden line",
                statusLine().contains(PostPrompts.REACTORS_HIDDEN + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook hid the line", PostPrompts.hideReactorNames());
        PauseForTests.resume();

        Settings.HIDE_REACTOR_NAMES.save(false);
        assertFalse("turning the switch off didn't bring the line back", PostPrompts.hideReactorNames());
    }

    /** A comment's reaction faces answer to their own switch (#158): off draws them, on leaves them undrawn. */
    @Test
    public void aCommentsReactionPreviewIsDrawnUntilItsSwitchIsOn() {
        assertFalse("the switch doesn't start on", Settings.HIDE_COMMENT_REACTIONS.get());
        assertFalse("a comment preview went with the switch off", PostPrompts.hideReactionPreview(true));

        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertTrue("a comment preview stayed with the switch on", PostPrompts.hideReactionPreview(true));
        assertTrue("the status line doesn't count the hidden comment preview",
                statusLine().contains(PostPrompts.COMMENT_REACTIONS_HIDDEN + " 1"));

        Settings.HIDE_COMMENT_REACTIONS.save(false);
        assertFalse("turning the switch off didn't bring the preview back", PostPrompts.hideReactionPreview(true));
    }

    @Test
    public void pausedACommentsReactionPreviewIsDrawn() {
        Settings.HIDE_COMMENT_REACTIONS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " hid the comment preview",
                    PostPrompts.hideReactionPreview(true));
            PauseForTests.resume();
        }
        assertTrue("resumed, the comment preview didn't go again", PostPrompts.hideReactionPreview(true));
    }

    /**
     * A comment's reaction count answers to its own switch (#483): on, its length comes back 0 so
     * Facebook takes its no-count branch, and the status line counts it. A post's count, an empty
     * count and the faces' own switch leave the length alone.
     */
    @Test
    public void aCommentsReactionCountGoesOnlyWithItsSwitchOn() {
        assertFalse("the switch doesn't start on", Settings.HIDE_COMMENT_REACTION_COUNTS.get());
        assertFalse("asked as each comment is drawn, so no restart", Settings.HIDE_COMMENT_REACTION_COUNTS.rebootApp);
        assertEquals("a comment's count went with the switch off", 12, PostPrompts.commentReactionCount(12, true));

        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertEquals("the faces' switch took the count", 12, PostPrompts.commentReactionCount(12, true));
        Settings.HIDE_COMMENT_REACTIONS.save(false);

        Settings.HIDE_COMMENT_REACTION_COUNTS.save(true);
        assertEquals("a comment's count stayed with the switch on", 0, PostPrompts.commentReactionCount(12, true));
        assertTrue("the status line doesn't count the hidden comment count",
                statusLine().contains(PostPrompts.COMMENT_COUNT_HIDDEN + " 1"));
        assertEquals("a post's count went", 56, PostPrompts.commentReactionCount(56, false));
        assertEquals("an empty count changed", 0, PostPrompts.commentReactionCount(0, true));
        assertTrue("an empty count was counted as hidden",
                statusLine().contains(PostPrompts.COMMENT_COUNT_HIDDEN + " 1"));

        Settings.HIDE_COMMENT_REACTION_COUNTS.save(false);
        assertEquals("turning the switch off didn't bring the count back", 12, PostPrompts.commentReactionCount(12, true));
    }

    @Test
    public void pausedACommentsReactionCountStays() {
        Settings.HIDE_COMMENT_REACTION_COUNTS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertEquals("a Hushfacebook paused by " + reason + " hid a comment's count",
                    12, PostPrompts.commentReactionCount(12, true));
            PauseForTests.resume();
        }
        assertEquals("resumed, the comment's count didn't go again", 0, PostPrompts.commentReactionCount(12, true));
    }

    /** The post switch and the comment switch each answer for their own surface only. */
    @Test
    public void thePostAndCommentSwitchesDontShareAnAnswer() {
        Settings.HIDE_POST_REACTIONS.save(true);
        assertTrue("the post switch didn't hide a post's faces", PostPrompts.hideReactionPreview(false));
        assertTrue("the no-argument entry (the bling bar) ignored the post switch", PostPrompts.hideReactionPreview());
        assertFalse("the post switch hid a comment's faces", PostPrompts.hideReactionPreview(true));
        Settings.HIDE_POST_REACTIONS.save(false);
        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertFalse("the comment switch hid a post's faces", PostPrompts.hideReactionPreview(false));
        assertFalse("the comment switch hid the bling bar", PostPrompts.hideReactionPreview());
        assertTrue("the comment switch didn't hide a comment's faces", PostPrompts.hideReactionPreview(true));
    }

    /**
     * The flag the lambda leaves before the factory comes back once, to the take right after it, and
     * a take with nothing left reads as a post's faces.
     */
    @Test
    public void aStashedCommentFlagIsTakenOnce() {
        assertFalse("a take with nothing stashed read as a comment", PostPrompts.takeCommentFaces());
        PostPrompts.stashCommentFaces(true);
        assertTrue("the comment flag didn't come back", PostPrompts.takeCommentFaces());
        assertFalse("the comment flag came back twice", PostPrompts.takeCommentFaces());
        PostPrompts.stashCommentFaces(true);
        PostPrompts.stashCommentFaces(false);
        assertFalse("a later post's stash didn't replace a comment's", PostPrompts.takeCommentFaces());
    }

    /**
     * The count beside a post's faces (#158) answers to the post switch: off it's Facebook's text,
     * on it's null and counted, and a text Facebook left empty, or none, comes back as it was.
     */
    @Test
    public void theReactionCountIsShownUntilThePostSwitchIsOn() {
        assertEquals("a count went with the switch off", "56", PostPrompts.reactionCount("56"));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertNull("a count stayed with the switch on", PostPrompts.reactionCount("56"));
        assertNull("the summary line stayed with the switch on", PostPrompts.reactionCount("Sam and 55 others"));
        assertTrue("the status line doesn't count the hidden counts",
                statusLine().contains(PostPrompts.COUNT_HIDDEN + " 2"));
        assertEquals("an empty text was counted or changed", "", PostPrompts.reactionCount(""));
        assertEquals("no text at all was changed", null, PostPrompts.reactionCount(null));
        assertTrue("an empty text was counted", statusLine().contains(PostPrompts.COUNT_HIDDEN + " 2"));

        Settings.HIDE_COMMENT_REACTIONS.save(true);
        Settings.HIDE_POST_REACTIONS.save(false);
        assertEquals("the comment switch hid a post's count", "56", PostPrompts.reactionCount("56"));
    }

    /**
     * The count in the bling bar Facebook draws with FDS, beside the faces the post switch already
     * hides (#483), answers to the same switch: on it's an empty text and counted, so the bar keeps
     * its comments, shares and views with nothing where the count was. Off, with only the comment
     * switch, paused or before the settings are ready it's Facebook's text, and a text Facebook left
     * empty, or none, comes back as it was.
     */
    @Test
    public void theBlingBarCountGoesWithThePostSwitch() {
        assertEquals("a count went with the switch off", "15", PostPrompts.blingBarCount("15"));
        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertEquals("the comment switch hid a post's count", "15", PostPrompts.blingBarCount("15"));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertEquals("a count stayed with the switch on", "", PostPrompts.blingBarCount("15"));
        assertEquals("a long count stayed with the switch on", "", PostPrompts.blingBarCount("1.3K"));
        assertTrue("the status line doesn't count the hidden counts",
                statusLine().contains(PostPrompts.COUNT_HIDDEN + " 2"));
        assertEquals("an empty text was changed", "", PostPrompts.blingBarCount(""));
        assertNull("no text at all was changed", PostPrompts.blingBarCount(null));
        assertTrue("an empty text was counted", statusLine().contains(PostPrompts.COUNT_HIDDEN + " 2"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook hid the count", "15", PostPrompts.blingBarCount("15"));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("before the settings were ready, the count went", "15", PostPrompts.blingBarCount("15")));
        assertEquals("resumed, the count didn't go again", "", PostPrompts.blingBarCount("15"));
    }

    /**
     * The count under a post card in search results (#778) answers to the post reactions switch:
     * on it's null and counted on its own line, so the card leaves the item out; off, with only the
     * counts or comment switch, paused or before the settings are ready it's Facebook's text, and a
     * text Facebook left empty, or none, comes back as it was.
     */
    @Test
    public void theSearchResultCountGoesWithThePostReactionsSwitch() {
        assertEquals("a count went with the switch off", "13", PostPrompts.searchReactionCount("13"));
        Settings.HIDE_POST_COUNTS.save(true);
        Settings.HIDE_COMMENT_REACTIONS.save(true);
        assertEquals("another switch hid a search post's count", "13", PostPrompts.searchReactionCount("13"));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertNull("a count stayed with the switch on", PostPrompts.searchReactionCount("13"));
        assertNull("a long count stayed with the switch on", PostPrompts.searchReactionCount("1.2K"));
        assertTrue(String.valueOf(statusLine()), statusLine().contains(PostPrompts.SEARCH_COUNT_HIDDEN + " 2"));
        assertEquals("an empty text was changed", "", PostPrompts.searchReactionCount(""));
        assertNull("no text at all was changed", PostPrompts.searchReactionCount(null));
        assertTrue("an empty text was counted", statusLine().contains(PostPrompts.SEARCH_COUNT_HIDDEN + " 2"));
        assertFalse("a search post's count was counted as a feed post's",
                statusLine().contains(PostPrompts.COUNT_HIDDEN + " "));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook hid the count", "13", PostPrompts.searchReactionCount("13"));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("before the settings were ready, the count went", "13", PostPrompts.searchReactionCount("13")));
        assertNull("resumed, the count didn't go again", PostPrompts.searchReactionCount("13"));
    }

    /**
     * The thumbs-up count over a video tile in search results (#778): with the post reactions switch
     * on the tile's overlay is null and counted with the search cards, Keep the reaction count keeps
     * it, and off, paused or before the settings are ready it's Facebook's own overlay.
     */
    @Test
    public void theSearchTileOverlayGoesWithThePostReactionsSwitch() {
        Object overlay = new Object();
        assertSame("an overlay went with the switch off", overlay, PostPrompts.searchTileCount(overlay));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertNull("an overlay stayed with the switch on", PostPrompts.searchTileCount(overlay));
        assertNull("no overlay at all was changed", PostPrompts.searchTileCount(null));
        assertTrue(String.valueOf(statusLine()), statusLine().contains(PostPrompts.SEARCH_COUNT_HIDDEN + " 1"));

        Settings.KEEP_REACTION_COUNT.save(true);
        assertSame("Keep the reaction count lost the overlay", overlay, PostPrompts.searchTileCount(overlay));
        Settings.KEEP_REACTION_COUNT.save(false);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("a paused Hushfacebook hid the overlay", overlay, PostPrompts.searchTileCount(overlay));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("before the settings were ready, the overlay went", overlay, PostPrompts.searchTileCount(overlay)));
        assertNull("resumed, the overlay didn't go again", PostPrompts.searchTileCount(overlay));
    }

    /**
     * The reaction count under the Like icon down the side of a full-screen video (#721): with the
     * post reactions switch on it's zero and counted with the posts' counts, Keep the reaction count
     * keeps it, and off, paused or before the settings are ready it's Facebook's own count.
     */
    @Test
    public void theSideColumnReactionCountGoesWithThePostReactionsSwitch() {
        assertEquals("the count went with the switch off", 5100, PostPrompts.sideColumnReactionCount(5100));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertEquals("the count stayed with the switch on", 0, PostPrompts.sideColumnReactionCount(5100));
        assertEquals("no count at all was changed", 0, PostPrompts.sideColumnReactionCount(0));
        assertTrue(String.valueOf(statusLine()), statusLine().contains(PostPrompts.COUNT_HIDDEN + " 1"));

        Settings.KEEP_REACTION_COUNT.save(true);
        assertEquals("Keep the reaction count lost the count", 5100, PostPrompts.sideColumnReactionCount(5100));
        Settings.KEEP_REACTION_COUNT.save(false);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook hid the count", 5100, PostPrompts.sideColumnReactionCount(5100));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("before the settings were ready, the count went", 5100, PostPrompts.sideColumnReactionCount(5100)));
        assertEquals("resumed, the count didn't go again", 0, PostPrompts.sideColumnReactionCount(5100));
    }

    @Test
    public void pausedOrBeforeTheSettingsAreReadyTheReactionCountIsShown() {
        Settings.HIDE_POST_REACTIONS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertEquals("a Hushfacebook paused by " + reason + " hid the count", "56", PostPrompts.reactionCount("56"));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() ->
                assertEquals("before the settings were ready, the count went", "56", PostPrompts.reactionCount("56")));
        assertNull("resumed, the count didn't go again", PostPrompts.reactionCount("56"));
    }

    /** The reactions switch answers for nothing else, and the counts switch doesn't answer for it. */
    @Test
    public void theReactionSwitchSharesNoAnswer() {
        Settings.HIDE_POST_REACTIONS.save(true);
        Settings.HIDE_POST_PROMPTS.save(false);
        assertTrue("the reactions switch hid a bumper", PostPrompts.keep(true));
        assertTrue("the reactions switch hid a Follow link", PostPrompts.showFollowLink(true));
        assertFalse("the reactions switch hid a count", PostPrompts.hidePostCounts());
        Settings.HIDE_POST_REACTIONS.save(false);
        Settings.HIDE_POST_COUNTS.save(true);
        assertFalse("the counts switch hid the preview", PostPrompts.hideReactionPreview());
        assertEquals("the counts switch hid the count beside the faces", "56", PostPrompts.reactionCount("56"));
    }

    /** The patch hands Facebook's answer over as an int, since a boolean method may return one. */
    @Test
    public void thePatchsIntEntryReadsNonZeroAsYes() {
        assertFalse("a bumper handed over as 1 stayed", PostPrompts.keep(1));
        assertFalse(PostPrompts.keep(0));
        Settings.HIDE_POST_PROMPTS.save(false);
        assertTrue("with the switch off, 1 lost Facebook's yes", PostPrompts.keep(1));
        assertFalse(PostPrompts.keep(0));
    }
}
