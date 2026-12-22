/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import java.time.Duration;
import java.util.Collections;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Comment sheet options: with its switch on, the comment box's check answers no for the GIF and
 * sticker buttons, each counted, and leaves every other button to Facebook. With Like only on, the
 * reaction picker's method is told to return. With Open every reply thread on, a comment's state
 * starts with its replies open. With Hide related groups on, the check under a post's comments
 * answers no for the Related groups list and leaves every other plugin to Facebook (#101). Off,
 * paused, or before the settings are ready, nothing changes. The
 * row opens Facebook's own settings, in this package only.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class CommentSheetOptionsTest {
    /** Another button the comment box's socket asks about, which always stays. */
    private static final String PHOTO_BUTTON =
            "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.photo.PhotoAttachmentButtonPlugin";

    /** Another plugin the socket under a post's comments asks about, which always stays. */
    private static final String RELATED_CONTENT =
            "com.facebook.feedback.comments.plugins.bottomcontent.impl.relatedcontent.RelatedContentPlugin";

    /** Another plugin the socket under a post's buttons asks about, which always stays. */
    private static final String STORY_CONTEXTUAL_TRAY =
            "com.facebook.feed.plugins.belowufifooter.impl.storycontextualtray.StoryContextualTrayPlugin";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.LIKE_ONLY.resetToDefault();
        Settings.VIEW_ONLY_COMMENTS.resetToDefault();
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.resetToDefault();
        Settings.HIDE_COMMENT_EMOJI_ROW.resetToDefault();
        Settings.KEEP_COMMENT_KEYBOARD_CLOSED.resetToDefault();
        Settings.KEEP_COMMENTS_CLOSED_ON_TEXT_TAP.resetToDefault();
        Settings.HIDE_COMMENT_BOX_LINE.resetToDefault();
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.resetToDefault();
        Settings.HIDE_COMMENT_BOX.resetToDefault();
        Settings.HIDE_LIVE_COMMENT_BAR.resetToDefault();
        Settings.OPEN_REPLY_THREADS.resetToDefault();
        Settings.LOAD_WHOLE_REPLY_THREADS.resetToDefault();
        Settings.SHOW_HIDDEN_COMMENTS.resetToDefault();
        Settings.HIDE_REPLIES_BUTTON.resetToDefault();
        Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES.resetToDefault();
        Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.resetToDefault();
        Settings.HIDE_POST_COMMENT_PREVIEWS.resetToDefault();
        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.resetToDefault();
        Settings.HIDE_COMMENT_LIKE_BUTTON.resetToDefault();
        Settings.HIDE_COMMENT_REPLY_BUTTON.resetToDefault();
        Settings.HIDE_COMMENTER_BADGES.resetToDefault();
        Settings.COMMENT_BLOCK_BUTTON.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.COMMENT_SHEET_OPTIONS + ":")) return line;
        }
        return null;
    }

    @Test
    public void onTheGifAndStickerButtonsAreHeldAndThePickerSkippedEachCounted() {
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        Settings.LIKE_ONLY.save(true);
        assertFalse("the photo button was held", CommentSheetOptions.holdsButton(PHOTO_BUTTON));
        assertFalse("a button with no name was held", CommentSheetOptions.holdsButton(null));
        assertTrue("the GIF button stayed", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        assertTrue("the sticker button stayed", CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));
        assertTrue("the reaction picker opened", CommentSheetOptions.skipReactionPicker());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 5, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.BUTTON_HIDDEN + " 2, " + CommentSheetOptions.PICKER_SKIPPED + " 1", statusLine());
    }

    @Test
    public void onTheVideoViewersCommentBarDropsItsButtonsUnderTheSameSwitch() {
        Settings.LIKE_ONLY.save(true);
        assertFalse("Like only dropped the viewer bar's buttons", CommentSheetOptions.holdsViewerButtons());
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        assertTrue("the viewer bar kept its GIF and sticker buttons", CommentSheetOptions.holdsViewerButtons());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 2, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.BUTTON_HIDDEN + " 1", statusLine());
    }

    @Test
    public void theEmojiRowGoesOnlyUnderItsOwnSwitch() {
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        assertFalse("the button switch dropped the emoji row", CommentSheetOptions.holdsEmojiRow());
        Settings.HIDE_COMMENT_EMOJI_ROW.save(true);
        assertTrue("the emoji row stayed", CommentSheetOptions.holdsEmojiRow());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 2, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.EMOJI_ROW_HIDDEN + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook dropped the emoji row", CommentSheetOptions.holdsEmojiRow());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the emoji row went before the settings were ready",
                CommentSheetOptions.holdsEmojiRow()));
    }

    @Test
    public void theKeyboardStaysClosedOnlyUnderItsOwnSwitch() {
        Settings.HIDE_COMMENT_EMOJI_ROW.save(true);
        assertTrue("the emoji row switch kept the keyboard closed", CommentSheetOptions.keyboardOnFirstLoad(true));
        Settings.KEEP_COMMENT_KEYBOARD_CLOSED.save(true);
        assertFalse("the keyboard still came up", CommentSheetOptions.keyboardOnFirstLoad(true));
        assertFalse("comments that open without the keyboard got it", CommentSheetOptions.keyboardOnFirstLoad(false));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.KEYBOARD_KEPT_CLOSED + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("a paused Hushfacebook kept the keyboard closed", CommentSheetOptions.keyboardOnFirstLoad(true));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertTrue("the keyboard stayed closed before the settings were ready",
                CommentSheetOptions.keyboardOnFirstLoad(true)));
    }

    /**
     * A post with no comments yet (#594): Facebook focuses the comment box once they've loaded
     * unless the params say to skip it, so under the switch they always do. The S22 raised the
     * keyboard there with the switch on, from that second path.
     */
    @Test
    public void onAPostWithNoCommentsTheKeyboardIsSkippedOnlyUnderItsOwnSwitch() {
        Settings.HIDE_COMMENT_EMOJI_ROW.save(true);
        assertFalse("the emoji row switch skipped the keyboard", CommentSheetOptions.suppressKeyboard(false));
        Settings.KEEP_COMMENT_KEYBOARD_CLOSED.save(true);
        assertTrue("the keyboard still came up on a post with no comments", CommentSheetOptions.suppressKeyboard(false));
        assertTrue("comments Facebook already kept closed lost it", CommentSheetOptions.suppressKeyboard(true));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.EMPTY_KEYBOARD_KEPT_CLOSED + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook skipped the keyboard", CommentSheetOptions.suppressKeyboard(false));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the keyboard was skipped before the settings were ready",
                CommentSheetOptions.suppressKeyboard(false)));
    }

    /**
     * A tap on a post's text (#594) opens its comments with flyout context 5 on 588, the Comment
     * button with 3 (the S22, 2026-11-26). Under the switch only the text tap stays closed.
     */
    @Test
    public void onlyATapOnAPostsTextStaysClosedAndOnlyUnderItsOwnSwitch() {
        Settings.KEEP_COMMENT_KEYBOARD_CLOSED.save(true);
        assertFalse("the keyboard switch kept a text tap's comments closed", CommentSheetOptions.keepsCommentsClosed(5));
        Settings.KEEP_COMMENTS_CLOSED_ON_TEXT_TAP.save(true);
        assertTrue("a tap on the post's text still opened comments", CommentSheetOptions.keepsCommentsClosed(5));
        assertFalse("the Comment button stopped opening comments", CommentSheetOptions.keepsCommentsClosed(3));
        assertFalse("a sheet with no context stayed closed", CommentSheetOptions.keepsCommentsClosed(null));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 4, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.TEXT_TAP_KEPT_CLOSED + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook kept a text tap's comments closed", CommentSheetOptions.keepsCommentsClosed(5));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("a text tap's comments stayed closed before the settings were ready",
                CommentSheetOptions.keepsCommentsClosed(5)));
    }

    /** Facebook's top border: the line's color filling the box, the box's color over it, 3 px down. */
    private static LayerDrawable topBorder() {
        LayerDrawable border = new LayerDrawable(new Drawable[] {
                new ColorDrawable(0xFF3E4042), new ColorDrawable(0xFF242526)});
        border.setLayerInsetTop(1, 3);
        return border;
    }

    @Test
    public void theLineOverTheCommentBoxGoesUnderItsOwnSwitchOnThatBoxAlone() {
        View box = new View(RuntimeEnvironment.getApplication());
        LayerDrawable border = topBorder();
        LayerDrawable sibling = (LayerDrawable) border.getConstantState().newDrawable();
        box.setBackground(border);

        Settings.HIDE_COMMENT_EMOJI_ROW.save(true);
        CommentSheetOptions.flattenCommentBox(box);
        assertEquals("the emoji row switch took the line off", 3, border.getLayerInsetTop(1));

        Settings.HIDE_COMMENT_BOX_LINE.save(true);
        CommentSheetOptions.flattenCommentBox(box);
        LayerDrawable flat = (LayerDrawable) box.getBackground();
        assertEquals("the box's layer still starts below the top", 0, flat.getLayerInsetTop(1));
        assertEquals("the line's layer still draws", 0, flat.getDrawable(0).getAlpha());
        assertEquals("the box's own color went", 255, flat.getDrawable(1).getAlpha());
        flat.setBounds(0, 0, 100, 40);
        assertEquals("laid out, the box's color leaves a strip", new Rect(0, 0, 100, 40), flat.getDrawable(1).getBounds());
        assertEquals("a box built from the same drawable lost its line", 3, sibling.getLayerInsetTop(1));
        assertEquals("a box built from the same drawable lost the line's color", 255, sibling.getDrawable(0).getAlpha());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 2, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.BOX_LINE_HIDDEN + " 1", statusLine());
    }

    @Test
    public void theSocketOverTheBoxLosesTheSameLineUnderTheSameSwitch() {
        LayerDrawable border = topBorder();
        assertSame("off, the socket's drawable comes back", border, CommentSheetOptions.flattenSocketLine(border));
        assertEquals("off, the socket kept its line", 3, border.getLayerInsetTop(1));
        assertNull(CommentSheetOptions.flattenSocketLine(null));

        Settings.HIDE_COMMENT_BOX_LINE.save(true);
        LayerDrawable sibling = (LayerDrawable) border.getConstantState().newDrawable();
        assertSame("on, the same drawable comes back", border, CommentSheetOptions.flattenSocketLine(border));
        assertEquals("the socket's layer still starts below the top", 0, border.getLayerInsetTop(1));
        assertEquals("the line's layer still draws", 0, border.getDrawable(0).getAlpha());
        assertEquals("a box built from the same drawable lost its line", 3, sibling.getLayerInsetTop(1));
        ColorDrawable plain = new ColorDrawable(0xFF242526);
        assertSame(plain, CommentSheetOptions.flattenSocketLine(plain));
        assertEquals("a plain background changed", 255, plain.getAlpha());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 4, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.BOX_LINE_HIDDEN + " 1", statusLine());

        LayerDrawable paused = topBorder();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(paused, CommentSheetOptions.flattenSocketLine(paused));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> CommentSheetOptions.flattenSocketLine(paused));
        assertEquals("paused or before the settings, the line went", 3, paused.getLayerInsetTop(1));
    }

    @Test
    public void anyOtherBackgroundPausedOrBeforeTheSettingsTheBoxIsLeftAlone() {
        Settings.HIDE_COMMENT_BOX_LINE.save(true);
        View plain = new View(RuntimeEnvironment.getApplication());
        plain.setBackground(new ColorDrawable(0xFF242526));
        CommentSheetOptions.flattenCommentBox(plain);
        assertEquals("a plain background changed", 255, plain.getBackground().getAlpha());
        CommentSheetOptions.flattenCommentBox(new View(RuntimeEnvironment.getApplication()));
        CommentSheetOptions.flattenCommentBox(null);
        View even = new View(RuntimeEnvironment.getApplication());
        LayerDrawable flush = new LayerDrawable(new Drawable[] {
                new ColorDrawable(0xFF3E4042), new ColorDrawable(0xFF242526)});
        even.setBackground(flush);
        CommentSheetOptions.flattenCommentBox(even);
        assertEquals("layers with no strip at the top lost one", 255, flush.getDrawable(0).getAlpha());

        View box = new View(RuntimeEnvironment.getApplication());
        LayerDrawable border = topBorder();
        box.setBackground(border);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        CommentSheetOptions.flattenCommentBox(box);
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> CommentSheetOptions.flattenCommentBox(box));
        assertEquals("paused or before the settings, the line went", 3, border.getLayerInsetTop(1));
        assertEquals("paused or before the settings, the line's color went", 255, border.getDrawable(0).getAlpha());
        String line = statusLine();
        assertFalse("a box left alone was counted: " + line, line != null && line.contains("Counted"));
    }

    /**
     * Hide the comment box (#479): on, a box built for a post's comments is gone, a frame where
     * Facebook showed it again is skipped with the box gone, and the box's second background call
     * holds it once. Off, paused or detached, the box is Facebook's.
     */
    @Test
    public void theCommentBoxGoesAndStaysGoneUnderItsOwnSwitch() {
        android.app.Activity activity = Robolectric.buildActivity(android.app.Activity.class).setup().get();
        FrameLayout sheet = new FrameLayout(activity);
        activity.setContentView(sheet);

        View kept = new View(activity);
        Settings.HIDE_COMMENT_BOX_LINE.save(true);
        CommentSheetOptions.flattenCommentBox(kept);
        assertEquals("the line's switch hid the box", View.VISIBLE, kept.getVisibility());

        Settings.HIDE_COMMENT_BOX.save(true);
        View box = new View(activity);
        CommentSheetOptions.flattenCommentBox(box);
        CommentSheetOptions.flattenCommentBox(box);
        assertEquals(View.GONE, box.getVisibility());
        sheet.addView(box);
        sheet.addView(kept);
        box.setVisibility(View.VISIBLE);
        assertTrue("a frame drawing the box went ahead", sheet.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.GONE, box.getVisibility());
        assertFalse("a frame without the box was held back", sheet.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals("another view lost its place", View.VISIBLE, kept.getVisibility());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.BOX_HIDDEN + " 1", statusLine());

        Settings.HIDE_COMMENT_BOX.save(false);
        box.setVisibility(View.VISIBLE);
        assertFalse("off, the box was held", sheet.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.VISIBLE, box.getVisibility());

        Settings.HIDE_COMMENT_BOX.save(true);
        sheet.removeView(box);
        box.setVisibility(View.VISIBLE);
        assertFalse("a box taken off the screen was still held", sheet.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.VISIBLE, box.getVisibility());

        View paused = new View(activity);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        CommentSheetOptions.flattenCommentBox(paused);
        PauseForTests.resume();
        View early = new View(activity);
        SettingsContextRule.withoutContext(() -> CommentSheetOptions.flattenCommentBox(early));
        assertEquals("paused, the box went", View.VISIBLE, paused.getVisibility());
        assertEquals("before the settings, the box went", View.VISIBLE, early.getVisibility());
    }

    /**
     * Hide the live video comment bar (#537): on, the bar a live video builds is gone, and a frame
     * where Facebook showed it again is skipped with the bar gone. Off, paused, detached, before the
     * settings or under the comment box's switch, the bar is Facebook's.
     */
    @Test
    public void theLiveCommentBarGoesAndStaysGoneUnderItsOwnSwitch() {
        android.app.Activity activity = Robolectric.buildActivity(android.app.Activity.class).setup().get();
        FrameLayout player = new FrameLayout(activity);
        activity.setContentView(player);

        Settings.HIDE_COMMENT_BOX.save(true);
        View kept = new View(activity);
        LiveCommentBar.barBuilt(kept);
        assertEquals("the comment box's switch hid the live bar", View.VISIBLE, kept.getVisibility());
        Settings.HIDE_COMMENT_BOX.save(false);

        Settings.HIDE_LIVE_COMMENT_BAR.save(true);
        View bar = new View(activity);
        LiveCommentBar.barBuilt(bar);
        LiveCommentBar.barBuilt(null);
        assertEquals(View.GONE, bar.getVisibility());
        player.addView(bar);
        player.addView(kept);
        bar.setVisibility(View.VISIBLE);
        assertTrue("a frame drawing the bar went ahead", player.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.GONE, bar.getVisibility());
        assertFalse("a frame without the bar was held back", player.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals("another view lost its place", View.VISIBLE, kept.getVisibility());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + LiveCommentBar.BAR_HIDDEN + " 1", statusLine());

        Settings.HIDE_LIVE_COMMENT_BAR.save(false);
        bar.setVisibility(View.VISIBLE);
        assertFalse("off, the bar was held", player.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.VISIBLE, bar.getVisibility());

        Settings.HIDE_LIVE_COMMENT_BAR.save(true);
        player.removeView(bar);
        bar.setVisibility(View.VISIBLE);
        assertFalse("a bar taken off the screen was still held", player.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(View.VISIBLE, bar.getVisibility());

        View paused = new View(activity);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        LiveCommentBar.barBuilt(paused);
        PauseForTests.resume();
        View early = new View(activity);
        SettingsContextRule.withoutContext(() -> LiveCommentBar.barBuilt(early));
        assertEquals("paused, the bar went", View.VISIBLE, paused.getVisibility());
        assertEquals("before the settings, the bar went", View.VISIBLE, early.getVisibility());
    }

    @Test
    public void videoCommentComposerUsesItsOwnSwitch() {
        assertFalse("the video comment composer was hidden by default",
                CommentSheetOptions.hidesVideoCommentComposer());
        Settings.LIKE_ONLY.save(true);
        assertFalse("Like only hid the video comment composer",
                CommentSheetOptions.hidesVideoCommentComposer());
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertTrue("the video comment composer stayed visible",
                CommentSheetOptions.hidesVideoCommentComposer());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.COMPOSER_HIDDEN + " 1", statusLine());
    }

    @Test
    public void onEveryReplyThreadStartsOpenAndIsCounted() {
        Settings.OPEN_REPLY_THREADS.save(true);
        assertTrue("a comment started with its replies closed", CommentSheetOptions.openReplyThreads(false));
        assertTrue("a comment started with its replies closed", CommentSheetOptions.openReplyThreads(false));
        assertTrue("a thread Facebook opened was closed", CommentSheetOptions.openReplyThreads(true));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.THREAD_OPENED + " 2", statusLine());
    }

    @Test
    public void onAReplyPagerLoadsItsPageOnceWithoutATapAndIsCounted() {
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        Object page = new Object();
        FakeReplyPager pager = new FakeReplyPager(page, 1);
        CommentSheetOptions.loadRestOfThread(pager);
        assertEquals("the page was loaded off the main thread, where Facebook lays the pager out", 0, pager.runs());
        assertEquals("a reply pager laid out left its page waiting for a tap", 1, pager.layOut());
        assertEquals("a pager laid out again before its page came in asked for it again", 1, pager.layOut());
        assertEquals("a pager drawn again over the same page asked for it again", 0, new FakeReplyPager(page, 1).layOut());
        assertEquals("the thread's next pager left its page waiting for a tap", 1, new FakeReplyPager(2).layOut());
        assertFalse("loading whole threads opened every thread", CommentSheetOptions.openReplyThreads(false));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 6, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.THREAD_LOADS_IN_FULL + " 2", statusLine());
    }

    @Test
    public void aPageThatNeverCameIsAskedForAgainAFewTimesAndNoMore() {
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        Object page = new Object();
        assertEquals("a reply pager laid out left its page waiting for a tap", 1, new FakeReplyPager(page, 1).layOut());
        ShadowSystemClock.advanceBy(Duration.ofMillis(CommentSheetOptions.PAGE_RETRY_MS - 1));
        assertEquals("a page still on its way was asked for again", 0, new FakeReplyPager(page, 1).layOut());
        for (int ask = 2; ask <= CommentSheetOptions.PAGE_TRIES; ask++) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(CommentSheetOptions.PAGE_RETRY_MS));
            assertEquals("a page that never came waited for a tap, ask " + ask, 1, new FakeReplyPager(page, 1).layOut());
        }
        ShadowSystemClock.advanceBy(Duration.ofMillis(CommentSheetOptions.PAGE_RETRY_MS));
        assertEquals("a page that never comes was asked for without end", 0, new FakeReplyPager(page, 1).layOut());
    }

    /** Stands in for the listener an open thread gives its View more replies row (589 {@code LX/0DQK}). */
    public static final class PreviewListener {
        int taps;

        public void Jck() {
            taps++;
        }
    }

    /** Stands in for the listener a closed thread gives the same row (589 {@code LX/0Ceu}). */
    public static final class ClosedListener {
        int taps;

        public void Jck() {
            taps++;
        }
    }

    /** Stands in for the View more replies row (589 {@code LX/0Cev}), which keeps its listener in a field. */
    public static final class ReplyRow {
        public final int count = 3;
        public final String words = "View more replies";
        public final Object listener;

        ReplyRow(Object listener) {
            this.listener = listener;
        }
    }

    private static int previewTaps(PreviewListener listener) {
        CommentSheetOptions.loadRestOfPreview(new ReplyRow(listener), PreviewListener.class);
        shadowOf(Looper.getMainLooper()).idle();
        return listener.taps;
    }

    @Test
    public void onTheRowUnderRepliesSentAlongIsPressedOnceAndCounted() {
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        PreviewListener listener = new PreviewListener();
        CommentSheetOptions.loadRestOfPreview(new ReplyRow(listener), PreviewListener.class);
        assertEquals("the row was pressed off the main thread, where Facebook draws it", 0, listener.taps);
        assertEquals("the rest of a thread Facebook opened itself waited for a tap", 1, previewTaps(listener));
        assertEquals("the row drawn again was pressed again", 1, previewTaps(listener));
        ClosedListener closed = new ClosedListener();
        CommentSheetOptions.loadRestOfPreview(new ReplyRow(closed), PreviewListener.class);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("View N replies on a closed thread was pressed", 0, closed.taps);
        CommentSheetOptions.loadRestOfPreview(null, PreviewListener.class);
        CommentSheetOptions.loadRestOfPreview(new ReplyRow(null), null);
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 6, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.PREVIEW_LOADED + " 1", statusLine());
    }

    @Test
    public void offPausedOrColdTheRowUnderRepliesSentAlongWaitsForATap() {
        Settings.OPEN_REPLY_THREADS.save(true);
        assertEquals("Open every reply thread pressed the row", 0, previewTaps(new PreviewListener()));
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, the row was pressed", 0, previewTaps(new PreviewListener()));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("the row was pressed before the settings were ready", 0, previewTaps(new PreviewListener())));
        assertEquals("on again, the row waited for a tap", 1, previewTaps(new PreviewListener()));
    }

    @Test
    public void thePagerUnderAPostsOwnCommentsOrOneWithoutALoaderWaitsForATap() {
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        assertEquals("the pager under a post's own comments loaded without a tap", 0, new FakeReplyPager(0).layOut());
        CommentSheetOptions.loadRestOfThread(new Object());
        CommentSheetOptions.loadRestOfThread(null);
        String line = statusLine();
        assertFalse("a pager left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertFalse("a pager without a loader threw: " + line, line != null && line.contains("threw"));
    }

    @Test
    public void bothReplySwitchesWorkTogetherAndApart() {
        Settings.OPEN_REPLY_THREADS.save(true);
        assertEquals("Open every reply thread loaded a thread's page without a tap", 0, new FakeReplyPager(1).layOut());
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        assertTrue("with both on, a thread started closed", CommentSheetOptions.openReplyThreads(false));
        assertEquals("with both on, a thread's page waited for a tap", 1, new FakeReplyPager(1).layOut());
        Settings.OPEN_REPLY_THREADS.save(false);
        assertFalse("Load whole reply threads alone opened a thread", CommentSheetOptions.openReplyThreads(false));
        assertEquals("alone, a tapped thread's page waited for a tap", 1, new FakeReplyPager(1).layOut());
    }

    @Test
    public void onAViewMoreRepliesRowTakesATapAnywhereAndIsCounted() {
        Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES.save(true);
        assertFalse("a row Facebook gave words-only taps kept them", CommentSheetOptions.viewMoreRepliesTextOnly(true));
        assertFalse("a row Facebook already lets the whole row take was changed",
                CommentSheetOptions.viewMoreRepliesTextOnly(false));
        assertEquals("tapping anywhere on the row loaded whole threads", 0, new FakeReplyPager(1).layOut());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 3, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.WHOLE_ROW_TAPS + " 1", statusLine());
    }

    @Test
    public void offPausedOrColdAViewMoreRepliesRowKeepsFacebooksAnswer() {
        assertFalse("Tap anywhere on View more replies doesn't start off", Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES.get());
        assertTrue("off, a row's words-only taps were changed", CommentSheetOptions.viewMoreRepliesTextOnly(true));
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        assertTrue("Load whole reply threads changed a row's taps", CommentSheetOptions.viewMoreRepliesTextOnly(true));

        Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertTrue("a Hushfacebook paused by " + reason + " changed a row's taps",
                    CommentSheetOptions.viewMoreRepliesTextOnly(true));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertTrue(
                "a row's taps changed before the settings were ready", CommentSheetOptions.viewMoreRepliesTextOnly(true)));

        String line = statusLine();
        assertFalse("a row left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertFalse("on again after the pause, a row kept words-only taps", CommentSheetOptions.viewMoreRepliesTextOnly(true));
    }

    @Test
    public void offPausedOrColdAThreadsPagerWaitsForATap() {
        assertFalse("Load whole reply threads doesn't start off", Settings.LOAD_WHOLE_REPLY_THREADS.get());
        assertEquals("off, a thread's page loaded without a tap", 0, new FakeReplyPager(1).layOut());

        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertEquals("a Hushfacebook paused by " + reason + " loaded a thread's page without a tap",
                    0, new FakeReplyPager(1).layOut());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertEquals(
                "a thread's page loaded before the settings were ready", 0, new FakeReplyPager(1).layOut()));

        String line = statusLine();
        assertFalse("a pager left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertEquals("on again after the pause, a thread's page waited for a tap", 1, new FakeReplyPager(1).layOut());
    }

    @Test
    public void onAViewHiddenCommentsRowLoadsOnceWithoutATapAndIsCounted() {
        Settings.SHOW_HIDDEN_COMMENTS.save(true);
        Object page = new Object();
        FakeReplyPager hidden = new FakeReplyPager(page, 0, true);
        CommentSheetOptions.loadRestOfThread(hidden);
        assertEquals("hidden comments were loaded off the main thread, where Facebook lays the row out", 0, hidden.runs());
        assertEquals("View hidden comments under a post waited for a tap", 1, hidden.layOut());
        assertEquals("the row laid out again before its comments came in asked for them again", 1, hidden.layOut());
        assertEquals("the row drawn again over the same page asked for it again",
                0, new FakeReplyPager(page, 0, true).layOut());
        assertEquals("hidden replies in a thread waited for a tap", 1, new FakeReplyPager(new Object(), 1, true).layOut());
        assertEquals("View more comments under a post loaded without a tap", 0, new FakeReplyPager(0).layOut());
        assertEquals("View more replies loaded without a tap with only hidden comments on",
                0, new FakeReplyPager(1).layOut());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 7, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.HIDDEN_LOADED + " 2", statusLine());
    }

    @Test
    public void offPausedOrColdAViewHiddenCommentsRowWaitsForATap() {
        assertFalse("Show hidden comments doesn't start off", Settings.SHOW_HIDDEN_COMMENTS.get());
        assertEquals("off, hidden comments loaded without a tap", 0, new FakeReplyPager(new Object(), 0, true).layOut());

        Settings.SHOW_HIDDEN_COMMENTS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertEquals("a Hushfacebook paused by " + reason + " loaded hidden comments without a tap",
                    0, new FakeReplyPager(new Object(), 0, true).layOut());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertEquals(
                "hidden comments loaded before the settings were ready",
                0, new FakeReplyPager(new Object(), 0, true).layOut()));

        String line = statusLine();
        assertFalse("a row left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertEquals("on again after the pause, hidden comments waited for a tap",
                1, new FakeReplyPager(new Object(), 0, true).layOut());
    }

    @Test
    public void loadingWholeThreadsLeavesHiddenCommentsUnderAPostToATap() {
        Settings.LOAD_WHOLE_REPLY_THREADS.save(true);
        assertEquals("Load whole reply threads opened View hidden comments under a post",
                0, new FakeReplyPager(new Object(), 0, true).layOut());
        assertEquals("Load whole reply threads skipped hidden replies in a thread it loads",
                1, new FakeReplyPager(new Object(), 1, true).layOut());
        Settings.SHOW_HIDDEN_COMMENTS.save(true);
        assertEquals("with both on, View hidden comments waited for a tap",
                1, new FakeReplyPager(new Object(), 0, true).layOut());
        assertEquals("with both on, a thread's page waited for a tap", 1, new FakeReplyPager(1).layOut());
    }

    @Test
    public void onOnlyAThreadTheFlagAloneHoldsOpenGetsAHideRepliesRow() {
        Settings.HIDE_REPLIES_BUTTON.save(true);
        assertTrue("a thread a tap opened got no row", CommentSheetOptions.drawsHideRepliesRow(true, false, null, null));
        assertTrue("no replies written here stopped the row",
                CommentSheetOptions.drawsHideRepliesRow(true, false, Collections.emptyList(), Boolean.FALSE));
        assertFalse("a closed thread got a row", CommentSheetOptions.drawsHideRepliesRow(false, false, null, null));
        assertFalse("a thread that opens itself got a row it can't close",
                CommentSheetOptions.drawsHideRepliesRow(true, true, null, null));
        assertFalse("a thread holding a reply written here got a row it can't close",
                CommentSheetOptions.drawsHideRepliesRow(true, false, Collections.singletonList("reply"), null));
        assertFalse("a thread its props keep open got a row it can't close",
                CommentSheetOptions.drawsHideRepliesRow(true, false, null, Boolean.TRUE));

        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 6, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.HIDE_ROWS_DRAWN + " 2", statusLine());
    }

    @Test
    public void offPausedOrColdAnOpenThreadGetsNoHideRepliesRow() {
        assertFalse("Hide replies button doesn't start off", Settings.HIDE_REPLIES_BUTTON.get());
        assertFalse("off, an open thread got a row", CommentSheetOptions.drawsHideRepliesRow(true, false, null, null));

        Settings.HIDE_REPLIES_BUTTON.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " drew a row",
                    CommentSheetOptions.drawsHideRepliesRow(true, false, null, null));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse(
                "a row was drawn before the settings were ready", CommentSheetOptions.drawsHideRepliesRow(true, false, null, null)));

        String line = statusLine();
        assertFalse("a thread left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, an open thread got no row",
                CommentSheetOptions.drawsHideRepliesRow(true, false, null, null));
    }

    @Test
    public void aHideRepliesRowSaysHideReplies() {
        assertEquals("Hide replies", CommentSheetOptions.hideRepliesWords());
    }

    @Test
    public void onRelatedGroupsAreHeldUnderCommentsAndCounted() {
        Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.save(true);
        assertFalse("another plugin under the comments was held", CommentSheetOptions.holdsBottomContent(RELATED_CONTENT));
        assertFalse("a plugin with no name was held", CommentSheetOptions.holdsBottomContent(null));
        assertFalse("the GIF button was held by the check under the comments",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.GIF_BUTTON));
        assertTrue("Related groups stayed", CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        assertTrue("Related groups stayed", CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 5, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.RELATED_GROUPS_HIDDEN + " 2", statusLine());
    }

    @Test
    public void offPausedOrColdRelatedGroupsAreFacebooks() {
        assertFalse("Hide related groups doesn't start off", Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.get());
        assertFalse("off, Related groups were held",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));

        Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held Related groups",
                    CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("Related groups were held before the settings were ready",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS)));

        String line = statusLine();
        assertFalse("a plugin left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, Related groups stayed",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
    }

    @Test
    public void onAPostsInlineCommentsAreHeldUnderItsButtonsAndCounted() {
        Settings.HIDE_POST_COMMENT_PREVIEWS.save(true);
        assertFalse("the story tray under a post was held", CommentSheetOptions.holdsPostComments(STORY_CONTEXTUAL_TRAY));
        assertFalse("Meta AI's summary was held by the comments switch", CommentSheetOptions.holdsPostComments(
                MetaAiSummaries.POST_SUMMARY));
        assertFalse("a plugin with no name was held", CommentSheetOptions.holdsPostComments(null));
        assertFalse("Related groups were held under a post's buttons",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.RELATED_GROUPS));
        assertTrue("the inline comments stayed", CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));
        assertTrue("the dwell time comments stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS_DWELL_TIME));
        assertTrue("the client ranked comments stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS_CLIENT_RANKING));
        // The comment box draws the post's pinned comment above itself, so it goes with them (#305).
        assertTrue("the comment box with its pinned comment stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENT_COMPOSER));
        assertTrue("the comment box with its lifted comment stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENT_COMPOSER_HOISTED));
        assertTrue("the anonymous comment box stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENT_COMPOSER_ANONYMOUS));
        assertFalse("the comments switch held Related groups under the comments",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 11, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.POST_COMMENTS_HIDDEN + " 6", statusLine());
    }

    @Test
    public void offPausedOrColdAPostsInlineCommentsAreFacebooks() {
        assertFalse("Hide comments under posts doesn't start off", Settings.HIDE_POST_COMMENT_PREVIEWS.get());
        assertFalse("off, the inline comments were held",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));
        assertFalse("off, the comment box was held",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENT_COMPOSER));
        Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.save(true);
        assertFalse("Hide related groups held the inline comments",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));

        Settings.HIDE_POST_COMMENT_PREVIEWS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held the inline comments",
                    CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS_DWELL_TIME));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("the inline comments were held before the settings were ready",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS)));

        String line = statusLine();
        assertFalse("a plugin left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the inline comments stayed",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));
    }

    @Test
    public void onACommentsDislikeIsHeldAndCountedWhileTheOtherSocketsStay() {
        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.save(true);
        assertTrue("the dislike stayed", CommentSheetOptions.holdsCommentDislike());
        assertTrue("the dislike stayed on the next comment", CommentSheetOptions.holdsCommentDislike());
        assertFalse("the dislike switch held the inline comments under a post",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));
        assertFalse("the dislike switch held Related groups",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 4, 3 found, 0 missing. Counted: "
                + CommentSheetOptions.DOWNVOTE_HIDDEN + " 2", statusLine());
    }

    /**
     * View-only comments (#694): on, with each part's own switch off, Like, both Reply plugins and the
     * dislike are held under every comment and the comment box goes and stays gone. The rest of the
     * row and the sockets under a post stay, and Block on comments still wins over the dislike. Off
     * or paused, all of it is Facebook's again.
     */
    @Test
    public void viewOnlyCommentsHoldsLikeReplyTheDislikeAndTheCommentBox() {
        Settings.VIEW_ONLY_COMMENTS.save(true);
        assertTrue("Like stayed", CommentSheetOptions.holdsCommentLike());
        assertTrue("Reply stayed", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        assertTrue("the Pages Reply button stayed",
                CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_BUTTON_PLUGIN));
        assertTrue("the dislike stayed", CommentSheetOptions.holdsCommentDislike());
        assertFalse("view-only held the reaction icons",
                CommentSheetOptions.holdsCommentReply("com.facebook.feedback.comments.plugins.commentufi.like.LikePlugin"));
        assertFalse("view-only held the comments under a post",
                CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS));
        assertFalse("view-only held Related groups",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        Settings.COMMENT_BLOCK_BUTTON.save(true);
        assertFalse("view-only took the Block button away", CommentSheetOptions.holdsCommentDislike());
        Settings.COMMENT_BLOCK_BUTTON.save(false);

        android.app.Activity activity = Robolectric.buildActivity(android.app.Activity.class).setup().get();
        FrameLayout sheet = new FrameLayout(activity);
        activity.setContentView(sheet);
        View box = new View(activity);
        CommentSheetOptions.flattenCommentBox(box);
        assertEquals("the comment box stayed", View.GONE, box.getVisibility());
        sheet.addView(box);
        box.setVisibility(View.VISIBLE);
        sheet.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("the comment box came back", View.GONE, box.getVisibility());

        Settings.VIEW_ONLY_COMMENTS.save(false);
        box.setVisibility(View.VISIBLE);
        sheet.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("off, the comment box was held", View.VISIBLE, box.getVisibility());
        assertFalse("off, Like was held", CommentSheetOptions.holdsCommentLike());
        assertFalse("off, Reply was held", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        assertFalse("off, the dislike was held", CommentSheetOptions.holdsCommentDislike());

        Settings.VIEW_ONLY_COMMENTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, Like was held", CommentSheetOptions.holdsCommentLike());
        assertFalse("paused, Reply was held", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        View paused = new View(activity);
        CommentSheetOptions.flattenCommentBox(paused);
        assertEquals("paused, the comment box went", View.VISIBLE, paused.getVisibility());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("Like was held before the settings were ready",
                CommentSheetOptions.holdsCommentLike()));
    }

    @Test
    public void theBlockButtonWinsOverHidingTheDislike() {
        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.save(true);
        Settings.COMMENT_BLOCK_BUTTON.save(true);
        assertFalse("both on, the dislike was held, so there was no Block button", CommentSheetOptions.holdsCommentDislike());
        Settings.COMMENT_BLOCK_BUTTON.save(false);
        assertTrue("Block off again, the dislike stayed", CommentSheetOptions.holdsCommentDislike());
    }

    @Test
    public void onACommentsLikeIsHeldAndCountedWhileTheDislikeIsLeftAlone() {
        Settings.HIDE_COMMENT_LIKE_BUTTON.save(true);
        assertTrue("Like stayed", CommentSheetOptions.holdsCommentLike());
        assertTrue("Like stayed on the next comment", CommentSheetOptions.holdsCommentLike());
        assertFalse("the Like switch held the dislike", CommentSheetOptions.holdsCommentDislike());
        Settings.COMMENT_BLOCK_BUTTON.save(true);
        assertTrue("the Block button brought Like back", CommentSheetOptions.holdsCommentLike());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 4, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.LIKE_HIDDEN + " 3", statusLine());
    }

    @Test
    public void offPausedOrColdACommentsLikeIsFacebooks() {
        assertFalse("Hide Like on comments doesn't start off", Settings.HIDE_COMMENT_LIKE_BUTTON.get());
        assertFalse("off, Like was held", CommentSheetOptions.holdsCommentLike());
        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.save(true);
        assertFalse("Hide dislike on comments held Like", CommentSheetOptions.holdsCommentLike());
        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.save(false);

        Settings.HIDE_COMMENT_LIKE_BUTTON.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held Like",
                    CommentSheetOptions.holdsCommentLike());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("Like was held before the settings were ready",
                CommentSheetOptions.holdsCommentLike()));

        String line = statusLine();
        assertFalse("a plugin left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, Like stayed", CommentSheetOptions.holdsCommentLike());
    }

    @Test
    public void onBothReplyPluginsAreHeldAndCountedWhileTheRestOfTheRowIsFacebooks() {
        Settings.HIDE_COMMENT_REPLY_BUTTON.save(true);
        assertTrue("Reply stayed", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        assertTrue("the Pages Reply button stayed",
                CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_BUTTON_PLUGIN));
        for (String other : new String[] {
                "com.facebook.feedback.comments.plugins.commentufi.like.InlineCommentLikePlugin",
                "com.facebook.feedback.comments.plugins.commentufi.like.LikePlugin",
                "com.facebook.feedback.comments.plugins.commentufi.commentsdownvote.CommentsUFIInlineDownvotePlugin",
                null}) {
            assertFalse("the Reply switch held " + other, CommentSheetOptions.holdsCommentReply(other));
        }
        assertFalse("the Reply switch held Like", CommentSheetOptions.holdsCommentLike());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 7, 2 found, 0 missing. Counted: "
                + CommentSheetOptions.REPLY_HIDDEN + " 2", statusLine());
    }

    @Test
    public void offPausedOrColdACommentsReplyIsFacebooks() {
        assertFalse("Hide Reply on comments doesn't start off", Settings.HIDE_COMMENT_REPLY_BUTTON.get());
        assertFalse("off, Reply was held", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        Settings.HIDE_COMMENT_LIKE_BUTTON.save(true);
        assertFalse("Hide Like on comments held Reply",
                CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        Settings.HIDE_COMMENT_LIKE_BUTTON.save(false);

        Settings.HIDE_COMMENT_REPLY_BUTTON.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held Reply",
                    CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_BUTTON_PLUGIN));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("Reply was held before the settings were ready",
                CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN)));

        String line = statusLine();
        assertFalse("a plugin left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, Reply stayed",
                CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
    }

    @Test
    public void onACommentersBadgeIsHeldAndCountedWhileTheRestOfTheirNameIsFacebooks() {
        Settings.HIDE_COMMENTER_BADGES.save(true);
        assertTrue("the badge after a name stayed", CommentSheetOptions.hidesCommenterBadge());
        assertTrue("the badge over a name stayed", CommentSheetOptions.hidesCommenterBadge());
        assertFalse("the badge switch held Reply", CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN));
        assertFalse("the badge switch held Like", CommentSheetOptions.holdsCommentLike());
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 4, 3 found, 0 missing. Counted: "
                + CommentSheetOptions.BADGE_HIDDEN + " 2", statusLine());
    }

    @Test
    public void offPausedOrColdACommentersBadgeIsFacebooks() {
        assertFalse("Hide badges like Top fan on comments doesn't start off", Settings.HIDE_COMMENTER_BADGES.get());
        assertFalse("off, a badge was held", CommentSheetOptions.hidesCommenterBadge());
        Settings.HIDE_COMMENT_REPLY_BUTTON.save(true);
        Settings.HIDE_COMMENT_LIKE_BUTTON.save(true);
        assertFalse("Hide Reply and Hide Like held a badge", CommentSheetOptions.hidesCommenterBadge());
        Settings.HIDE_COMMENT_REPLY_BUTTON.save(false);
        Settings.HIDE_COMMENT_LIKE_BUTTON.save(false);

        Settings.HIDE_COMMENTER_BADGES.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held a badge", CommentSheetOptions.hidesCommenterBadge());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("a badge was held before the settings were ready",
                CommentSheetOptions.hidesCommenterBadge()));

        String line = statusLine();
        assertFalse("a badge left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the badge stayed", CommentSheetOptions.hidesCommenterBadge());
    }

    @Test
    public void offPausedOrColdACommentsDislikeIsFacebooks() {
        assertFalse("Hide dislike on comments doesn't start off", Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.get());
        assertFalse("off, the dislike was held", CommentSheetOptions.holdsCommentDislike());
        Settings.HIDE_POST_COMMENT_PREVIEWS.save(true);
        assertFalse("Hide comments under posts held the dislike", CommentSheetOptions.holdsCommentDislike());

        Settings.HIDE_COMMENT_DOWNVOTE_BUTTON.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held the dislike",
                    CommentSheetOptions.holdsCommentDislike());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("the dislike was held before the settings were ready",
                CommentSheetOptions.holdsCommentDislike()));

        String line = statusLine();
        assertFalse("a plugin left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the dislike stayed", CommentSheetOptions.holdsCommentDislike());
    }

    @Test
    public void offPausedOrColdTheReplyThreadIsFacebooks() {
        assertFalse("Open every reply thread doesn't start off", Settings.OPEN_REPLY_THREADS.get());
        assertFalse("off, a comment started with its replies open", CommentSheetOptions.openReplyThreads(false));
        assertTrue("off, a thread Facebook opened was closed", CommentSheetOptions.openReplyThreads(true));

        Settings.OPEN_REPLY_THREADS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " opened a reply thread",
                    CommentSheetOptions.openReplyThreads(false));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse(
                "a reply thread was opened before the settings were ready", CommentSheetOptions.openReplyThreads(false)));

        String line = statusLine();
        assertFalse("a thread left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, a comment started with its replies closed",
                CommentSheetOptions.openReplyThreads(false));
    }

    @Test
    public void eachSwitchAnswersOnlyForItsOwnHook() {
        Settings.LIKE_ONLY.save(true);
        assertFalse("Like only held the GIF button", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        assertTrue("Like only left the picker to open", CommentSheetOptions.skipReactionPicker());
        Settings.LIKE_ONLY.save(false);
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        assertFalse("the button switch kept the picker closed", CommentSheetOptions.skipReactionPicker());
        assertFalse("the button switch opened a reply thread", CommentSheetOptions.openReplyThreads(false));
        assertTrue("the button switch left the GIF button", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(false);
        Settings.OPEN_REPLY_THREADS.save(true);
        assertFalse("the reply switch held the GIF button", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        assertFalse("the reply switch kept the picker closed", CommentSheetOptions.skipReactionPicker());
        assertTrue("the reply switch left a thread closed", CommentSheetOptions.openReplyThreads(false));
        assertFalse("the reply switch held Related groups",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
        Settings.OPEN_REPLY_THREADS.save(false);
        Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.save(true);
        assertFalse("the related groups switch held the GIF button",
                CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        assertFalse("the related groups switch kept the picker closed", CommentSheetOptions.skipReactionPicker());
        assertFalse("the related groups switch opened a reply thread", CommentSheetOptions.openReplyThreads(false));
        assertTrue("the related groups switch left Related groups",
                CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS));
    }

    @Test
    public void offOrPausedNothingChanges() {
        assertFalse("Like only doesn't start off", Settings.LIKE_ONLY.get());
        assertFalse("the button switch doesn't start off", Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.get());
        assertFalse("off, the GIF button was held", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
        assertFalse("off, the picker was kept closed", CommentSheetOptions.skipReactionPicker());
        assertFalse("off, the viewer bar lost its buttons", CommentSheetOptions.holdsViewerButtons());

        Settings.LIKE_ONLY.save(true);
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held the sticker button",
                    CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));
            assertFalse("a Hushfacebook paused by " + reason + " kept the picker closed",
                    CommentSheetOptions.skipReactionPicker());
            assertFalse("a Hushfacebook paused by " + reason + " dropped the viewer bar's buttons",
                    CommentSheetOptions.holdsViewerButtons());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertFalse("a button was held before the settings were ready",
                    CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
            assertFalse("the picker was kept closed before the settings were ready",
                    CommentSheetOptions.skipReactionPicker());
            assertFalse("the viewer bar lost its buttons before the settings were ready",
                    CommentSheetOptions.holdsViewerButtons());
        });

        String line = statusLine();
        assertFalse("a hook left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the GIF button stayed",
                CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));
    }

    @Test
    public void theSwitchesNeedNoRestartAndTravelWithTheirFamily() {
        for (app.morphe.extension.shared.settings.BooleanSetting setting : new app.morphe.extension.shared.settings.BooleanSetting[] {
                Settings.LIKE_ONLY, Settings.SKIP_HOLD_THAT_STOPS_SCROLL, Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS,
                Settings.OPEN_REPLY_THREADS, Settings.LOAD_WHOLE_REPLY_THREADS, Settings.MISSING_REPLIES_ON_WEB, Settings.SHOW_HIDDEN_COMMENTS,
                Settings.HIDE_REPLIES_BUTTON, Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS, Settings.HIDE_SHOP_LINK_COMMENTS,
                Settings.HIDE_COMMENTS_WITH_WORDS, Settings.HIDE_INCOMING_COMMENT_TYPING, Settings.HIDE_NEW_COMMENTS_PILL,
                Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES, Settings.HIDE_POST_COMMENT_PREVIEWS,
                Settings.HIDE_COMMENT_DOWNVOTE_BUTTON, Settings.HIDE_COMMENT_LIKE_BUTTON, Settings.HIDE_COMMENT_REPLY_BUTTON,
                Settings.HIDE_COMMENTER_BADGES, Settings.HIDE_COMMENT_EMOJI_ROW, Settings.HIDE_COMMENT_BOX_LINE, Settings.HIDE_COMMENT_BOX,
                Settings.SHOW_EVERY_COMMENT_REACTION, Settings.HIDE_LIVE_COMMENT_BAR}) {
            assertFalse(setting.key + " asks for a restart, but each hook reads it again", setting.rebootApp);
            assertNull(setting.key + " asks before it changes", setting.userDialogMessage);
            assertTrue("Pause and the report don't know " + setting.key,
                    PatchFamily.COMMENT_SHEET_OPTIONS.switches.contains(setting));
        }
    }

    @Test
    public void theRowOpensFacebooksOwnSettingsInThisPackageOnly() {
        Application context = RuntimeEnvironment.getApplication();
        Intent route = CommentSheetOptions.reactionSettingsIntent(context);
        assertEquals(Intent.ACTION_VIEW, route.getAction());
        assertEquals("fb://settings", route.getDataString());
        assertEquals("the route could leave Facebook", context.getPackageName(), route.getPackage());

        assertFalse("a build with no activity for the route said it opened",
                CommentSheetOptions.openReactionSettings(context));
        assertNull(shadowOf(context).getNextStartedActivity());

        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        Intent preferences = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("fb://settings"))
                .setPackage(context.getPackageName());
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(preferences, info);
        assertTrue("the route didn't open", CommentSheetOptions.openReactionSettings(context));
        Intent started = shadowOf(context).getNextStartedActivity();
        assertNotNull(started);
        assertEquals("fb://settings", started.getDataString());
        assertEquals(context.getPackageName() + ".IntentUriHandler", started.getComponent().getClassName());
        assertTrue("an application context started the route outside a task",
                (started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }
}
