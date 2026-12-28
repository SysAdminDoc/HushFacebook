/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.facebook.feed.PostWords;
import app.morphe.extension.facebook.navigation.FacebookTabs;
import app.morphe.extension.facebook.navigation.StartTabRoute;
import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.reels.ReactionHold;
import app.morphe.extension.facebook.reels.StoppedListHold;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.Setting;

/**
 * Comment sheet options: the comment box without its GIF and sticker buttons, Like without the
 * reaction picker a long press opens, every comment's reply thread open from the start, a group
 * post's comments without the Related groups list under them, comments with shop links or your
 * words left out, and a way to Facebook's own setting that hides reaction counts.
 *
 * <p>The comment box draws its buttons through a socket that asks a check of each button, by
 * number, whether it shows. The patch asks {@link #holdsButton} first in that check with the
 * button's name, and a yes answers no for that button. The comment bar under a video in the
 * full-screen viewer builds its sticker and GIF buttons itself, and the patch asks
 * {@link #holdsViewerButtons} once they're built; a yes drops both. What comes after a post's comments is drawn
 * through another socket of the same kind, and the patch asks {@link #holdsBottomContent} first in
 * its check. The few comments under a feed post's buttons come through a third, and the patch asks
 * {@link #holdsPostComments} first in its check. The Dislike button under a comment is built by its
 * own plugin, and the patch asks {@link #holdsCommentDislike} first in that builder; a yes builds
 * nothing, and the socket of a comment's buttons draws the rest of the row as it would without a
 * Dislike. Like in that row is written by one of two plugins, the Like text or the Like button
 * beside the Dislike, both through one method, and the patch asks {@link #holdsCommentLike} first
 * there the same way. Reply in that row has no builder of its own, so the patch asks
 * {@link #holdsCommentReply} first in the check of the socket of a comment's buttons, with the
 * plugin's name, and a yes answers no for either Reply plugin. A commenter's badge (Top fan,
 * Subscriber) is a plugin of the sockets that draw the commenter's name, and the patch asks
 * {@link #hidesCommenterBadge} first in each socket's check when it's asked about that plugin; a
 * yes answers no for the badge. A long press on Like opens the reaction
 * picker through one method, and the patch asks {@link #skipReactionPicker} first there; a yes
 * returns before anything opens. A comment keeps whether its reply thread is open in its state,
 * which starts closed until a tap on View replies opens it. The patch hands
 * {@link #openReplyThreads} that flag as the state is first set up and writes back the answer.
 * An open thread's replies draw a View more replies pager while there's another page, and the
 * patch hands {@link #loadRestOfThread} that pager as it's laid out, which may run the loader its
 * tap runs. A View more replies row reads a flag that makes only its words take a
 * tap, and the patch hands {@link #viewMoreRepliesTextOnly} that flag right after. Each comment is drawn by a section that the patch asks {@link #hidesComment} first, with the
 * comment it draws; a yes draws nothing for it. Facebook has no way to close a thread once it's
 * open, so the patch asks {@link #drawsHideRepliesRow} as one is drawn and on a yes draws a row over
 * it that clears the flag, with {@link #hideRepliesWords} on it.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, the answers are
 * Facebook's own and its code runs as written.
 */
public final class CommentSheetOptions {
    /** The comment box's GIF button, as the socket's name table gives it. */
    public static final String GIF_BUTTON =
            "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.gif.GifAttachmentButtonPlugin";

    /** The comment box's sticker button. */
    public static final String STICKER_BUTTON =
            "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.sticker.StickerAttachmentButtonPlugin";

    /** The comment box's avatar sticker button, in the same name table (#624). */
    public static final String AVATAR_BUTTON =
            "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.avatar.AvatarAttachmentButtonPlugin";

    /** The Related groups list a group post gets under its comments, as its socket's name table gives it. */
    public static final String RELATED_GROUPS =
            "com.facebook.feedback.comments.plugins.bottomcontent.impl.relatedgroups.RelatedGroupsPlugin";

    /** The few comments a feed post shows under its buttons, as that socket's name table gives them (#253). */
    public static final String INLINE_COMMENTS =
            "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithreactivex.InlineCommentWithReactiveXPlugin";

    /** The same inline comments picked by how long the post stayed on screen. */
    public static final String INLINE_COMMENTS_DWELL_TIME =
            "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithdwelltime.InlineCommentWithDwellTimePlugin";

    /** The same inline comments ranked on the phone. */
    public static final String INLINE_COMMENTS_CLIENT_RANKING =
            "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithclientranking.InlineCommentWithClientRankingPlugin";

    /**
     * The comment box under a feed post, which in 584 draws the post's pinned comment above itself
     * (#305, #253), as the same name table gives it.
     */
    public static final String INLINE_COMMENT_COMPOSER =
            "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentcomposer.InlineCommentComposerPlugin";

    /** The same comment box with the comment a post was opened for lifted above it. */
    public static final String INLINE_COMMENT_COMPOSER_HOISTED =
            "com.facebook.feed.plugins.belowufifooter.impl.hoiststoryinlinecommentcomposer.HoistStoryInlineCommentComposerPlugin";

    /** The same comment box for a group that takes anonymous comments, its identity picker included. */
    public static final String INLINE_COMMENT_COMPOSER_ANONYMOUS =
            "com.facebook.feed.plugins.belowufifooter.impl.anoninlinecommentcomposer.AnonInlineCommentComposerPlugin";

    /** The plugin that writes Reply in the row under a comment, as that socket's name table gives it (#447). */
    public static final String REPLY_PLUGIN =
            "com.facebook.feedback.comments.plugins.commentufi.reply.InlineCommentReplyPlugin";

    /** The plugin that draws Reply as a button on public Pages' comments, in the same name table. */
    public static final String REPLY_BUTTON_PLUGIN =
            "com.facebook.feedback.comments.plugins.commentufi.reply.ReplyPlugin";

    /** Every plugin that draws comments, or a comment box with comments above it, under a feed post's buttons. */
    private static final String[] POST_COMMENT_PLUGINS = {
            INLINE_COMMENTS, INLINE_COMMENTS_DWELL_TIME, INLINE_COMMENTS_CLIENT_RANKING,
            INLINE_COMMENT_COMPOSER, INLINE_COMMENT_COMPOSER_HOISTED, INLINE_COMMENT_COMPOSER_ANONYMOUS,
    };

    /** Counted each time a comment's Dislike button is kept out (#241). */
    static final String DOWNVOTE_HIDDEN = "Comment Dislike button kept out";

    /** The member the report names once the Dislike plugin's builder has asked. */
    static final String COMMENT_DISLIKE = "comment dislike";

    /** Counted each time Like is kept out of a comment's row (#241). */
    static final String LIKE_HIDDEN = "Comment Like kept out";

    /** The member the report names once the Like plugin's builder has asked. */
    static final String COMMENT_LIKE = "comment like";

    /** Counted each time Reply is kept out of a comment's row (#447). */
    static final String REPLY_HIDDEN = "Comment Reply kept out";

    /** The member the report names once the socket of a comment's buttons has asked about Reply. */
    static final String COMMENT_REPLY = "comment reply";

    /** Counted each time a badge like Top fan is kept off a commenter's name (#485). */
    static final String BADGE_HIDDEN = "Commenter badge kept out";

    /** The member the report names once a check of a commenter's name has asked about its badge. */
    static final String COMMENTER_BADGE = "commenter badge";

    /** Counted each time a feed post's inline comments are kept out from under its buttons. */
    static final String POST_COMMENTS_HIDDEN = "Comments under a post kept out";

    /** The member the report names once the socket under a post's buttons has asked about its inline comments. */
    static final String POST_COMMENTS = "comments under posts";

    /** Counted under the patch's name each time the GIF or sticker button is kept out of a comment box. */
    static final String BUTTON_HIDDEN = "Comment box button kept out";

    /** Counted each time the Related groups list is kept out from under a post's comments. */
    static final String RELATED_GROUPS_HIDDEN = "Related groups kept out";

    /** Counted each time a long press on Like doesn't open the reaction picker. */
    static final String PICKER_SKIPPED = "Reaction picker kept closed";

    /** Counted each time a comment starts with its reply thread open. */
    static final String THREAD_OPENED = "Reply thread opened";

    /** Counted each time a reply thread's next page is loaded without a tap on View more replies. */
    static final String THREAD_LOADS_IN_FULL = "Reply page loaded without a tap";

    /** Counted each time a View more replies row under replies sent along with a comment is opened without a tap. */
    static final String PREVIEW_LOADED = "Reply preview loaded without a tap";

    /** Counted each time comments behind View hidden comments are loaded without a tap on it. */
    static final String HIDDEN_LOADED = "Hidden comments loaded without a tap";

    /** Counted each time a View more replies row is built to take a tap anywhere on it. */
    static final String WHOLE_ROW_TAPS = "View more replies row takes a tap anywhere";

    /** Counted each time an open reply thread is drawn with a Hide replies row above it. */
    static final String HIDE_ROWS_DRAWN = "Hide replies row drawn";

    /** Counted each time a comment is left out for a link to a shop. */
    static final String SHOP_LINK_HIDDEN = "Comment with a shop link left out";

    /** Counted each time a comment is left out for a phrase from Words to hide. */
    static final String WORDS_HIDDEN = "Comment with your words left out";

    /** Counted each time a comment is left out for not holding the comment search's words. */
    static final String SEARCH_HIDDEN = "Comment without the searched words left out";

    /** Counted each time a count of people typing is answered as nobody. */
    static final String TYPING_HIDDEN = "Incoming typing kept out";

    /** The member the report names once a count of people typing has been through the hook. */
    static final String TYPING = "incoming typing";

    /** Counted each time Facebook's pick of the top-reaction-only row under a comment is answered no. */
    static final String EVERY_REACTION_KEPT = "Comment row with every reaction kept";

    /** The member the report names once Facebook's pick of a comment's reaction row has been through the hook. */
    static final String REACTION_ROW = "comment reaction row";

    /** Counted each time the shared check behind the feed's and the comment list's rows is answered no. */
    static final String EVERY_REACTION_CHECKED = "Comment row check answered with every reaction";

    /** The member the report names once that shared check has been through the hook. */
    static final String REACTION_CHECK = "comment reaction check";

    /** Counted each time the comment list's pick of a row layout is answered with the full row's. */
    static final String EVERY_REACTION_LAID_OUT = "Comment list layout kept with every reaction";

    /** The member the report names once the comment list's row layout has been through the hook. */
    static final String REACTION_LAYOUT = "comment list reaction layout";

    /** Counted each time the older row's cap of one reaction icon beside the count is answered no. */
    static final String EVERY_REACTION_ICON = "Comment row icons kept past one";

    /** The member the report names once that icon cap has been through the hook. */
    static final String REACTION_ICONS = "comment reaction icons";

    /** Counted each time the "new comments" pill's text is answered empty, so the pill never shows. */
    static final String PILL_HIDDEN = "New comments pill kept out";

    /** The member the report names once the "new comments" pill's text has been through the hook. */
    static final String PILL = "new comments pill";

    /** The member the report names once a comment has been drawn through the hook. */
    static final String COMMENTS = "comments";

    /** The member the report names once the comment box's socket has asked about the GIF or sticker button. */
    static final String BUTTONS = "comment box buttons";

    /** The member the report names once the video viewer's comment bar has built its GIF and sticker buttons. */
    static final String VIEWER_BUTTONS = "video viewer comment buttons";

    static final String VIEWER_COMPOSER = "video viewer comment composer";
    static final String COMPOSER_HIDDEN = "Video comment composer hidden";

    /** The member the report names once the Shorts viewer has asked about the comment bar it built (#375). */
    static final String SHORTS_BAR = "Shorts viewer comment bar";

    /** The member the report names once the Shorts viewer's root has handed over the bar its pick got back (#375). */
    static final String PICKED_BAR = "Shorts viewer bar pick";

    /** The member the report names once the Shorts viewer has read a video's band through the hook (#375). */
    static final String VIDEO_HEIGHT = "Shorts viewer video height";

    /** Counted each time that video keeps the height the comment bar's band took off it. */
    static final String FULL_HEIGHT = "Video kept its full height";

    /** Counted each time that video and its seek bar take only part of the band, leaving room for the kept bar and a reel's time. */
    static final String TIME_ROOM = "Video left room for the reel's time";

    /** Counted each time that video keeps the band for UP NEXT and a little more, so the kept time clears the caption (#585). */
    static final String TIME_OVER_UP_NEXT = "Video lifted its caption over the reel's time beside Up next";

    /** Counted when the list gets black behind Up next or the kept seek bar (#585). */
    static final String UP_NEXT_BACKDROP = "Next reel kept out of the bottom band";

    /**
     * How much of the band, in dp, a Shorts viewer video and its seek bar both take while a reel's
     * time stays up (Keep the progress bar with Show a reel's time). Facebook rests the caption on
     * the video's bottom edge less 34 px or on the seek bar's bottom, whichever is higher, and lifts
     * it 35 dp from there while the seek bar shows. The seek bar goes up by its band, and by the nav
     * bar's inset too while the video runs to the bottom edge (S22 588, 2026-11-23). At the full
     * height the seek bar held the caption, and the time row, which Facebook shows only during a drag
     * when the caption is cleared, sat 63 px into the caption's last line. The video alone at 32 dp
     * cleared the caption but dropped the seek bar onto the gesture handle. The band is the nav bar's
     * inset plus 44 dp, so taking 28 dp of it keeps the seek bar 16 dp higher than at the full height
     * on any phone, where it was before.
     */
    static final int TIME_ROOM_BAND_TAKEN_DP = 28;

    /**
     * How much more of the band, in dp, the video keeps than its seek bar while a reel's time stays
     * up. At the same band the time came 13 px into the caption's box, Facebook's spacing under the
     * comment bar, where its featured-comment line pads the gap, but a plain caption's last line
     * touched the time's digits (S22 588, 2026-11-23). The caption moves with the video's edge alone.
     */
    static final int TIME_ROOM_GAP_DP = 8;

    /** The member the report names once the Shorts viewer has placed its seek bar through the hook (#375). */
    static final String SEEK_BAR = "Shorts viewer seek bar";

    /** Counted each time that seek bar goes down to the bottom with the video. */
    static final String SEEK_BAR_LOWERED = "Seek bar moved down with the video";

    /**
     * How far up, in dp, the Shorts viewer puts its seek bar when it shows no bar under the video:
     * the 3 its root uses on 585 where the viewer has no bottom bar.
     */
    static final int NO_BAR_SEEK_BAR_DP = 3;

    /**
     * Whether the Shorts viewer root rendering on this thread dropped its comment bar while Hide the
     * video comment box was on (#375). Each root render starts it over. Its other bars, such as the
     * reply bar under a reel shared in a chat, stay, and so does their band, so the seek bar follows
     * this, not the switch alone.
     *
     * <p>A pick with no bar to begin with leaves it unset. That's the scroller a video tapped in Home
     * opens, whose list gives the video its full height all the same, but on 588 its caption stays
     * where it was as the video grows (S22, 2026-11-23: "Suckers!" at 1937 to 1978 either way). Taken
     * down to {@link #NO_BAR_SEEK_BAR_DP} there, the seek bar only went under the Up next bar and into
     * the gesture strip (#552), so it keeps Facebook's band. In the viewer a reel from Home's shelf
     * opens, where the comment bar is dropped, the caption does come down with the video.
     */
    private static final ThreadLocal<Boolean> shortsBarDropped = new ThreadLocal<>();

    /** The Shorts viewer hooks' lines with Debug logging (#469), each logged only when it changes. */
    private static final int SEEK_BAR_LINE = 0;
    private static final int VIDEO_LINE = 1;
    private static final int ROOT_LINE = 2;
    private static final String[] lastBandLines = new String[3];

    private static void bandLine(int hook, String line) {
        synchronized (lastBandLines) {
            if (line.equals(lastBandLines[hook])) return;
            lastBandLines[hook] = line;
        }
        Logger.printDebug(() -> "Hide the video comment box: " + line);
    }

    /**
     * Facebook's full-screen player screens, where the Shorts viewer a reel from Home's shelf opens
     * runs. The scroller a video tapped in Home opens runs in the main screen, and on 588 its root
     * drops the comment bar too when the video is a reel's (S22, 2026-11-23: "Reel by Elisha Elle",
     * caption at 1663 to 1764 with the bar or without), so a drop alone doesn't say the caption came
     * down (#552).
     */
    public static final Set<String> SHORTS_SCREENS = Set.of(
            "com.facebook.katana.immersiveactivity.ImmersiveActivity",
            "com.facebook.katana.immersiveactivity.ImmersivePortraitActivity");

    /** The class of the screen created or resumed last, or null before the first. */
    @Nullable
    private static volatile String screenInFront;

    /** The screen created or resumed last, held weakly, for {@link UpNextBackdrop}. */
    private static volatile WeakReference<Activity> frontScreen = new WeakReference<>(null);

    /**
     * How long, in milliseconds, an UP NEXT pill seen in the Shorts viewer keeps the band there
     * Facebook's (#585): two weeks.
     */
    static final long UP_NEXT_REMEMBERED_MS = 14L * 24 * 60 * 60 * 1000;

    /** How often, at most, a pill seen again is written down: once a minute. */
    static final long UP_NEXT_NOTED_EVERY_MS = 60_000L;

    /** Whether this build carries the UP NEXT pill's hook, or null to ask the build. A test sets it. */
    @Nullable
    static volatile Boolean upNextPillHookForTests;

    /** The time now, in milliseconds, or null for the clock. A test sets it. */
    @Nullable
    static volatile Long nowForTests;

    /**
     * When Facebook last showed its UP NEXT pill with the Shorts viewer in front, or 0 for never
     * (#585). Hushfacebook's own state, kept while paused and never in a settings file. A class of
     * its own, so nothing here loads a setting before the context is set.
     */
    static final class UpNextSeen {
        static final LongSetting AT = new LongSetting("hushfacebook_up_next_pill_seen", 0L, false, false);

        static {
            Setting.keepWhenPaused(AT);
        }

        private UpNextSeen() {
        }
    }

    private static boolean watchingScreens;

    /**
     * The list uses its viewer's identity. The speed pill gets only the config. Keep weak marks
     * for both, since Facebook can share a cached config across viewers and replace it within a
     * viewer (#375). A new list must not take the last viewer's answer from a shared config.
     */
    private static final List<WeakReference<Object>> barConfigs = new ArrayList<>();

    /** The member the report names once the socket over the comment box has asked about the emoji row (#290). */
    static final String EMOJI_ROW = "emoji row over the comment box";

    /** Counted each time the emoji row is kept out from over the comment box. */
    static final String EMOJI_ROW_HIDDEN = "Comment emoji row kept out";

    /** The member the report names once the comments' params have asked whether the keyboard opens first (#594). */
    static final String KEYBOARD = "keyboard as comments open";

    /** Counted each time comments that would open with the keyboard up are opened with it closed. */
    static final String KEYBOARD_KEPT_CLOSED = "Comments opened with the keyboard closed";

    /** The member the report names once the comments' params have asked whether a post with no comments skips the keyboard (#594). */
    static final String EMPTY_KEYBOARD = "keyboard on posts with no comments";

    /** Counted each time comments are set to keep the keyboard closed even when the post has none yet. */
    static final String EMPTY_KEYBOARD_KEPT_CLOSED = "Comments set to skip the keyboard on posts with none";

    /** The member the report names once a comment sheet has asked whether it opens (#594). */
    static final String TEXT_TAP = "comments opened from a post's text";

    /** Counted each time a tap on a post's text leaves its comments closed. */
    static final String TEXT_TAP_KEPT_CLOSED = "Post text tap kept from opening comments";

    /** The member the report names once the comment box's drawer has opened through the hook (#624). */
    static final String DRAWER = "comment box drawer";

    /** The member the report names once the drawer has asked whether it adds the stickers' page (#624). */
    static final String STICKER_PAGE = "stickers' page in the comment box drawer";

    /** Counted each time the comment box's drawer is built without its stickers' page. */
    static final String STICKER_PAGE_DROPPED = "Comment stickers page left out";

    /** The member the report names once the stickers' page has handed over its frame (#624). */
    static final String EMOJI_PAGE = "plain emoji page";

    /** Counted each time the plain emoji are laid over the stickers' page. */
    static final String EMOJI_PAGE_SHOWN = "Plain emoji shown in place of stickers";

    /**
     * The flyout context the comment sheet opens with on a tap on a feed post's text. Read on 588
     * from Facebook's own log of each sheet it opens (the S22, 2026-11-26): 5 for the post's text,
     * 3 for the Comment button.
     */
    static final int POST_TEXT_CONTEXT = 5;

    /** The member the report names once the comment box has set its background (#344). */
    static final String BOX_LINE = "line over the comment box";

    /** The member the report names once the socket over the comment box has loaded its background (#344). */
    static final String SOCKET_LINE = "line over the emoji row";

    /** Counted each time the line along the top of the comment box, or of the socket over it, is taken off. */
    static final String BOX_LINE_HIDDEN = "Comment box line kept out";

    /** Counted each time a comment box is kept off a post's comments (#479). */
    static final String BOX_HIDDEN = "Comment box kept out";

    /** The comment boxes held gone, so a box that sets its background twice as it's built is held once. */
    private static final Set<View> heldBoxes = Collections.newSetFromMap(new WeakHashMap<>());

    /** The member the report names once the socket under a post's comments has asked about Related groups. */
    static final String BOTTOM = "related groups under comments";

    /** The member the report names once the reaction picker has been asked to open. */
    static final String PICKER = "reaction picker";

    /** The member the report names once a comment's state has been set up. */
    static final String REPLY_THREADS = "reply threads";

    /** The member the report names once a View more replies pager under an open thread has been laid out. */
    static final String REPLY_PAGERS = "reply pagers";

    /** The View more replies row under replies Facebook sent along with their comment. */
    static final String REPLY_PREVIEWS = "reply previews";

    /** The member the report names once a View more replies row has been drawn through the hook. */
    static final String REPLY_ROWS = "View more replies rows";

    /** The member the report names once an open reply thread has asked about its Hide replies row. */
    static final String HIDE_ROWS = "Hide replies rows";

    /**
     * Facebook's own settings, a route its links table carries on 577, 580 and 581. Reaction
     * preferences sits under Preferences there.
     */
    static final String SETTINGS_ROUTE = "fb://settings";

    private static final String FAMILY = FamilyNames.COMMENT_SHEET_OPTIONS;

    /** The comment box the drawer last opened from, which the plain emoji type into (#624). */
    @Nullable
    private static volatile WeakReference<View> drawerBox;

    private CommentSheetOptions() {
    }

    /**
     * The hook, right after Facebook reads how many people are typing a comment on a post. With the
     * switch on it answers zero, so the comment box only hears that nobody is typing; otherwise,
     * and for a count of zero or a throw, it hands back what Facebook read.
     */
    public static int incomingTypers(int typers) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, TYPING);
            if (typers <= 0 || !Utils.settingsReady() || !Settings.HIDE_INCOMING_COMMENT_TYPING.get()) return typers;
            HookStatus.counted(FAMILY, TYPING_HIDDEN);
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "incoming comment typing", failure);
            return typers;
        }
    }

    /**
     * The hook, right after Facebook asks whether the row under a comment should be its newer one,
     * Reply beside the top reaction and its count with Like and the thumbs-down as buttons (#241).
     * With the switch on it answers no, so the row is the one with Like, Reply and every reaction
     * beside the count; otherwise, and for a throw, it hands back what Facebook read.
     */
    public static boolean topReactionOnly(boolean topOnly) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REACTION_ROW);
            if (!topOnly || !Utils.settingsReady() || !Settings.SHOW_EVERY_COMMENT_REACTION.get()) return topOnly;
            HookStatus.counted(FAMILY, EVERY_REACTION_KEPT);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment reaction row", failure);
            return topOnly;
        }
    }

    /**
     * The hook, right after the check that a feed post's inline comment actions, an open post's
     * comment list and several renders around a comment's row share reads whether the row should be
     * the newer one (#241). With the switch on it answers no, the answer the check gives where its
     * surface is left out, so every row it decides keeps Like, Reply and every reaction; otherwise,
     * and for a throw, it hands back what Facebook read.
     */
    public static boolean topReactionCheck(boolean topOnly) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REACTION_CHECK);
            if (!topOnly || !Utils.settingsReady() || !Settings.SHOW_EVERY_COMMENT_REACTION.get()) return topOnly;
            HookStatus.counted(FAMILY, EVERY_REACTION_CHECKED);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REACTION_CHECK, failure);
            return topOnly;
        }
    }

    /**
     * The hook, right after an open post's comment list reads which layout its rows take (#241): 0
     * for the older row, and 1 to 3 for parts of the newer one, where 2 and 3 build it whatever the
     * shared check says. With the switch on it answers 0, the value the list takes where its surface
     * is left out; otherwise, and for 0 or a throw, it hands back what Facebook read.
     */
    public static int topReactionLayout(int layout) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REACTION_LAYOUT);
            if (layout == 0 || !Utils.settingsReady() || !Settings.SHOW_EVERY_COMMENT_REACTION.get()) return layout;
            HookStatus.counted(FAMILY, EVERY_REACTION_LAID_OUT);
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REACTION_LAYOUT, failure);
            return layout;
        }
    }

    /**
     * The hook, right after the older row under a comment reads whether to keep a single reaction
     * icon beside its count (#241). With the switch on it answers no, so the row keeps three icons,
     * as it does where its surface is left out; otherwise, and for a throw, it hands back what
     * Facebook read.
     */
    public static boolean topReactionIcons(boolean oneIcon) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REACTION_ICONS);
            if (!oneIcon || !Utils.settingsReady() || !Settings.SHOW_EVERY_COMMENT_REACTION.get()) return oneIcon;
            HookStatus.counted(FAMILY, EVERY_REACTION_ICON);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REACTION_ICONS, failure);
            return oneIcon;
        }
    }

    /**
     * The hook, right after Facebook writes the "3 new comments" text for the pill that shows while
     * a comment list is open. With the switch on it answers an empty text, and Facebook's own check
     * skips the pill when its text is empty; otherwise, and for a throw, it hands back what
     * Facebook wrote.
     */
    public static String newCommentsPill(String text) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PILL);
            if (text == null || text.isEmpty() || !Utils.settingsReady() || !Settings.HIDE_NEW_COMMENTS_PILL.get()) return text;
            HookStatus.counted(FAMILY, PILL_HIDDEN);
            return "";
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "new comments pill", failure);
            return text;
        }
    }

    /**
     * The hook on the newer pill (#185), right before its builder returns the pill's data. That
     * comment list draws its pill from the data and draws none for a null, which is what the
     * builder's caller already answers when no comment came in. With the switch on it answers
     * null; otherwise, for a null, and for a throw, it hands back what Facebook built.
     */
    @Nullable
    public static Object newCommentsPillData(@Nullable Object data) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PILL);
            if (data == null || !Utils.settingsReady() || !Settings.HIDE_NEW_COMMENTS_PILL.get()) return data;
            HookStatus.counted(FAMILY, PILL_HIDDEN);
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "new comments pill", failure);
            return data;
        }
    }

    /**
     * The hook, first thing in the comment box's check of whether a button shows, handed the
     * button's name. True answers no for the GIF and sticker buttons while Hide GIF and sticker
     * buttons is on, and for the sticker and avatar buttons while Hide stickers in comments is on
     * (#624), though the sticker button stays while Plain emoji in comments is on, since it opens
     * the emoji then. False leaves the check to Facebook, for every other button and otherwise.
     */
    public static boolean holdsButton(@Nullable String plugin) {
        try {
            HookStatus.invoked(FAMILY);
            boolean gif = GIF_BUTTON.equals(plugin);
            boolean sticker = STICKER_BUTTON.equals(plugin);
            boolean avatar = AVATAR_BUTTON.equals(plugin);
            if (!gif && !sticker && !avatar) return false;
            HookStatus.bound(FAMILY, BUTTONS);
            if (!Utils.settingsReady()) return false;
            boolean both = Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.get();
            boolean stickers = Settings.HIDE_COMMENT_STICKERS.get();
            boolean held = gif ? both
                    : sticker ? both || (stickers && !Settings.PLAIN_COMMENT_EMOJI.get())
                    : stickers;
            if (!held) return false;
            HookStatus.counted(FAMILY, BUTTON_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment box button check", failure);
            return false;
        }
    }

    /**
     * The hook, in the comment bar under a video in the full-screen viewer, once it has built its
     * sticker and GIF buttons. That bar is its own component, not the comment box's socket, so
     * {@link #holdsButton} never hears of it. True drops both buttons while the switch is on;
     * false keeps the bar as Facebook built it.
     */
    public static boolean holdsViewerButtons() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, VIEWER_BUTTONS);
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.get()) return false;
            HookStatus.counted(FAMILY, BUTTON_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "video viewer comment bar", failure);
            return false;
        }
    }

    /**
     * The hook, first thing in the check of whether the socket over the comment box shows its emoji
     * row (#290). True answers no while the switch is on, and the box draws without the row; false
     * leaves the check to Facebook. Meta AI's pills, the socket's other plugin, never reach it.
     */
    public static boolean holdsEmojiRow() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, EMOJI_ROW);
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENT_EMOJI_ROW.get()) return false;
            HookStatus.counted(FAMILY, EMOJI_ROW_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment emoji row", failure);
            return false;
        }
    }

    /**
     * The hook, as the params comments open with are built (#594): Facebook's pick of whether the
     * keyboard comes up as the comments first load, which it makes for a Comment tap and for a post
     * with no comments yet. While the switch is on the answer is no, so the comments open with the
     * keyboard closed and a tap on the comment box opens it. Off, paused, or before the settings are
     * ready, Facebook's pick stands.
     */
    public static boolean keyboardOnFirstLoad(boolean show) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, KEYBOARD);
            if (!show || !Utils.settingsReady() || !Settings.KEEP_COMMENT_KEYBOARD_CLOSED.get()) return show;
            HookStatus.counted(FAMILY, KEYBOARD_KEPT_CLOSED);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment keyboard", failure);
            return show;
        }
    }

    /**
     * The hook, as the params comments open with are built (#594): whether the comments skip the
     * keyboard Facebook raises on a post with no comments yet, once they've loaded. That's a second
     * path past {@link #keyboardOnFirstLoad}: the comment fragment focuses the comment box itself
     * when the post has none, unless the params say to skip it. While the switch is on the answer is
     * yes. Off, paused, or before the settings are ready, Facebook's pick stands.
     */
    public static boolean suppressKeyboard(boolean suppress) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, EMPTY_KEYBOARD);
            if (suppress || !Utils.settingsReady() || !Settings.KEEP_COMMENT_KEYBOARD_CLOSED.get()) return suppress;
            HookStatus.counted(FAMILY, EMPTY_KEYBOARD_KEPT_CLOSED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment keyboard on posts with no comments", failure);
            return suppress;
        }
    }

    /**
     * The hook, as the comment box's drawer (stickers, GIFs, camera) opens and reads its box, handed
     * the comment box it opens from (#624). Kept so the plain emoji know where to type. Never throws.
     */
    public static void drawerOpensFrom(@Nullable View box) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, DRAWER);
            drawerBox = box == null ? null : new WeakReference<>(box);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment box drawer", failure);
        }
    }

    /**
     * The hook, as the comment box's drawer adds its pages, handed Facebook's answer to whether it
     * adds the stickers' page, non-zero for yes (#624). While Hide stickers in comments is on and
     * Plain emoji in comments is off the answer is no, and the drawer is built without the stickers
     * the way Facebook builds it when its own flag is off. Plain emoji in comments needs the page,
     * so it keeps it. Off, paused, or before the settings are ready, Facebook's answer stands.
     */
    public static boolean keepsStickerPage(int facebook) {
        boolean keeps = facebook != 0;
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, STICKER_PAGE);
            if (!keeps || !Utils.settingsReady() || !Settings.HIDE_COMMENT_STICKERS.get()
                    || Settings.PLAIN_COMMENT_EMOJI.get()) return keeps;
            HookStatus.counted(FAMILY, STICKER_PAGE_DROPPED);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "stickers' page in the comment box drawer", failure);
            return keeps;
        }
    }

    /**
     * The hook, right before the stickers' page of the comment box's drawer answers its frame
     * (#624). While Plain emoji in comments is on, a grid of plain emoji goes over the whole frame
     * and takes every touch, so no sticker can be reached. A tap on an emoji types it into the
     * comment box the drawer opened from, and the comment still waits for Send: nothing here posts.
     * Off, paused, or before the settings are ready, the page stays Facebook's. Never throws.
     */
    public static void plainEmojiPage(@Nullable View page) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, EMOJI_PAGE);
            if (!(page instanceof ViewGroup) || !Utils.settingsReady() || !Settings.PLAIN_COMMENT_EMOJI.get()) return;
            ViewGroup frame = (ViewGroup) page;
            View grid = PlainEmoji.grid(frame.getContext(), () -> {
                WeakReference<View> box = drawerBox;
                return PlainEmoji.textBox(box == null ? null : box.get());
            });
            frame.addView(grid, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            HookStatus.counted(FAMILY, EMOJI_PAGE_SHOWN);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "plain emoji page", failure);
        }
    }

    /** The comment box the drawer last opened from, for the tests. */
    @Nullable
    static View lastDrawerBox() {
        WeakReference<View> box = drawerBox;
        return box == null ? null : box.get();
    }

    /**
     * The hook, first thing as Facebook opens a comment sheet from the feed (#594), handed the
     * sheet's flyout context: what was tapped to open it. Yes for a tap on a post's text while the
     * switch is on, and the sheet doesn't open, the way Facebook leaves it closed itself when it
     * can't show one. The Comment button, a comment count and everything else open as before. Off,
     * paused, before the settings are ready, or on a failure, the sheet opens.
     *
     * @param flyoutContext the sheet's flyout context, or null when Facebook gave none.
     */
    public static boolean keepsCommentsClosed(@Nullable Integer flyoutContext) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, TEXT_TAP);
            Logger.printDebug(() -> "Comment sheet opening, flyout context " + flyoutContext);
            if (flyoutContext == null || flyoutContext != POST_TEXT_CONTEXT || !Utils.settingsReady()
                    || !Settings.KEEP_COMMENTS_CLOSED_ON_TEXT_TAP.get()) return false;
            HookStatus.counted(FAMILY, TEXT_TAP_KEPT_CLOSED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comments from a post's text", failure);
            return false;
        }
    }

    /**
     * The hook, right after the comment box sets its background as it's built (#344). Facebook
     * draws the box as layers: the line's color filling the whole box, and the box's own color over
     * it, pushed down from the top, so the strip left showing is the line. While the switch is on,
     * the box's layer goes back to the top and the layers under it stop drawing, on this box's own
     * copy of the drawable. Any other background, off, paused, or before the settings are ready,
     * the box stays as Facebook drew it.
     *
     * <p>While Hide the comment box is on (#479), the box is held gone for as long as it lives
     * ({@link #holdGone}), whatever its background.
     */
    public static void flattenCommentBox(@Nullable View box) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, BOX_LINE);
            if (box == null || !Utils.settingsReady()) return;
            if (hides(Settings.HIDE_COMMENT_BOX) && holdGone(box)) HookStatus.counted(FAMILY, BOX_HIDDEN);
            if (!Settings.HIDE_COMMENT_BOX_LINE.get()) return;
            if (flatten(box.getBackground(), "box")) HookStatus.counted(FAMILY, BOX_LINE_HIDDEN);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BOX_LINE, failure);
        }
    }

    /**
     * Whether [setting] is on, or View-only comments is on and [setting] is one of the switches it
     * stands for (#694): Hide Like, Hide Reply and Hide dislike on comments, Hide the comment box,
     * and Hide reactions and Hide Reply on a held comment. False while paused, as each switch is.
     */
    static boolean hides(BooleanSetting setting) {
        if (setting.get()) return true;
        if (!Settings.VIEW_ONLY_COMMENTS.get()) return false;
        return setting == Settings.HIDE_COMMENT_LIKE_BUTTON || setting == Settings.HIDE_COMMENT_REPLY_BUTTON
                || setting == Settings.HIDE_COMMENT_DOWNVOTE_BUTTON || setting == Settings.HIDE_COMMENT_BOX
                || setting == Settings.HIDE_HELD_COMMENT_REACTIONS || setting == Settings.HIDE_HELD_COMMENT_REPLY;
    }

    /**
     * Holds [box] gone for as long as it lives (#479): gone now, and gone again before any frame
     * that would draw it, since Facebook shows the box again on its own (a tap on Reply, a
     * comment posted, the sheet growing). False when this box was already held. Turning the
     * switch off lets go at the next frame, and the box comes back on the next comments built.
     */
    static boolean holdGone(View box) {
        return holdGone(box, Settings.HIDE_COMMENT_BOX, BOX_LINE);
    }

    /**
     * {@link #holdGone(View)} for any view, held while [setting] is on, with a throw counted on
     * [where]. The live video comment bar (#537) is held the same way.
     */
    static boolean holdGone(View box, BooleanSetting setting, String where) {
        if (!heldBoxes.add(box)) return false;
        box.setVisibility(View.GONE);
        BoxHold hold = new BoxHold(box, setting, where);
        box.addOnAttachStateChangeListener(hold);
        if (box.isAttachedToWindow()) hold.onViewAttachedToWindow(box);
        return true;
    }

    /** Puts a held view back to gone before each frame of the window it's in, while its switch is on. */
    private static final class BoxHold implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<View> held;
        private final BooleanSetting setting;
        private final String where;
        @Nullable
        private ViewTreeObserver tree;

        BoxHold(View box, BooleanSetting setting, String where) {
            held = new WeakReference<>(box);
            this.setting = setting;
            this.where = where;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            stop();
            tree = view.getViewTreeObserver();
            tree.addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            stop();
        }

        private void stop() {
            if (tree != null && tree.isAlive()) tree.removeOnPreDrawListener(this);
            tree = null;
        }

        /** False skips a frame that would have drawn the box, and the next one draws without it. */
        @Override
        public boolean onPreDraw() {
            try {
                View box = held.get();
                if (box == null) {
                    stop();
                    return true;
                }
                if (box.getVisibility() == View.GONE || !Utils.settingsReady() || !hides(setting)) return true;
                box.setVisibility(View.GONE);
                return false;
            } catch (Throwable failure) {
                stop();
                HookStatus.threw(FAMILY, where, failure);
                return true;
            }
        }
    }

    /**
     * The hook, right after the socket over the comment box's text field, the one holding the emoji
     * row and Meta AI's pills, loads the drawable it draws behind itself (#344). It's the same
     * layers as the box's, so the line shows along the top of the socket when the socket is there.
     * While the switch is on, the socket's own copy gets the same treatment as the box's; it's
     * handed back either way, and as it came off, paused, before the settings are ready or on a
     * throw.
     */
    @Nullable
    public static Drawable flattenSocketLine(@Nullable Drawable background) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SOCKET_LINE);
            if (background == null || !Utils.settingsReady() || !Settings.HIDE_COMMENT_BOX_LINE.get()) return background;
            if (flatten(background, "socket")) HookStatus.counted(FAMILY, BOX_LINE_HIDDEN);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SOCKET_LINE, failure);
        }
        return background;
    }

    /**
     * Takes the line off [background], a line-colored layer under the top layer pushed down from
     * the top: the top layer goes back to the top and the layers under it stop drawing, on
     * [background]'s own copy. True when it did; any other drawable is left as it is.
     */
    static boolean flatten(@Nullable Drawable background, String whose) {
        if (!(background instanceof LayerDrawable)) {
            Logger.printDebug(() -> "Comment box line: the " + whose + "'s background is "
                    + (background == null ? "nothing" : background.getClass().getName()) + ", left as it is");
            return false;
        }
        LayerDrawable layers = (LayerDrawable) background;
        int top = layers.getNumberOfLayers() - 1;
        if (top < 1 || layers.getLayerInsetTop(top) <= 0) {
            Logger.printDebug(() -> "Comment box line: the " + whose + "'s " + (top + 1) + " layers leave no strip at the top");
            return false;
        }
        layers.mutate();
        layers.setLayerInsetTop(top, 0);
        for (int layer = 0; layer < top; layer++) layers.getDrawable(layer).setAlpha(0);
        return true;
    }

    /**
     * The hook immediately before the full-screen video's comment bar returns its rendered object.
     * True replaces that object with null while Hide the video comment box is on; false preserves
     * Facebook's original render result.
     */
    public static boolean hidesVideoCommentComposer() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, VIEWER_COMPOSER);
            if (!Utils.settingsReady() || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()) return false;
            HookStatus.counted(FAMILY, COMPOSER_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "video viewer comment composer", failure);
            return false;
        }
    }

    /** The hook, first thing in the Shorts viewer root's render (#375): this render hasn't dropped a bar yet. */
    public static void pickingShortsBar() {
        shortsBarDropped.remove();
    }

    /**
     * The hook right before the Shorts viewer a feed video opens in hands back the comment bar it
     * built for the bottom of the screen (#375). True hands back null instead while Hide the video
     * comment box is on, and the video and its seek bar then take the bar's band; false keeps the bar.
     */
    public static boolean dropsShortsCommentBar() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SHORTS_BAR);
            if (!Utils.settingsReady() || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()) return false;
            HookStatus.counted(FAMILY, COMPOSER_HIDDEN);
            shortsBarDropped.set(Boolean.TRUE);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SHORTS_BAR, failure);
            return false;
        }
    }

    /**
     * The hook right after the Shorts viewer's root gets its bottom bar back from the pick (#375),
     * with that bar, null where it shows none or the comment bar was dropped, and the viewer's config.
     * A bar marks the config, so the viewer's videos keep Facebook's band from their next layout on;
     * no bar clears the mark. Whether the seek bar goes down is up to {@link #dropsShortsCommentBar}.
     */
    public static void keptShortsBar(@Nullable Object bar, @Nullable Object config, @Nullable Object viewer) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PICKED_BAR);
            if (config != null) markKeepsBar(config, bar != null);
            if (viewer != null) markKeepsBar(viewer, bar != null);
            if (Utils.settingsReady() && Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()) {
                bandLine(ROOT_LINE, "the viewer's root got " + (bar == null ? "no bar" : "a bar") + " back (dropped "
                        + Boolean.TRUE.equals(shortsBarDropped.get()) + ", config " + (config != null)
                        + ", thread " + Thread.currentThread().getName() + ")");
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, PICKED_BAR, failure);
        }
    }

    /**
     * Called once per Facebook start, from the settings entry's onApplicationCreate, with Comment
     * sheet options in the build: from then on each screen that's created or resumed is the one in
     * front, for {@link #shortsSeekBarBand}.
     */
    public static synchronized void watch(Context context) {
        try {
            if (watchingScreens || !(context instanceof Application)) return;
            ((Application) context).registerActivityLifecycleCallbacks(new Screens());
            watchingScreens = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SEEK_BAR, failure);
        }
    }

    /** Records the class of the screen in front. */
    static void inFront(@Nullable String screen) {
        screenInFront = screen;
    }

    /** Records [screen] as the one in front, or none with null. */
    static void shown(@Nullable Activity screen) {
        frontScreen = new WeakReference<>(screen);
        inFront(screen == null ? null : screen.getClass().getName());
    }

    /** The screen in front, or null before the first one. */
    @Nullable
    static Activity screenInFront() {
        return frontScreen.get();
    }

    /** Asked by a reel's layout when a post can open over Home or another non-video tab. */
    public static boolean reelOverTab() {
        Activity screen = frontScreen.get();
        if (screen == null || !FacebookTabs.MAIN_TAB_ACTIVITY.equals(screen.getClass().getName())) return false;
        String tab = StartTabRoute.shownTab(screen);
        return tab != null && !StartTabRoute.isReelsTab(tab);
    }

    /** Whether the screen in front is a full-screen player, where the Shorts viewer runs. */
    static boolean shortsScreenInFront() {
        String screen = screenInFront;
        return screen != null && SHORTS_SCREENS.contains(screen);
    }

    /**
     * Whether the band stays Facebook's for the UP NEXT pill: in the Shorts viewer, while Hide Up
     * next is off, once the pill has shown there in the last {@link #UP_NEXT_REMEMBERED_MS}.
     * Facebook lays that pill over the comment bar, in its band (S22 588, 2026-11-23: "Add a
     * comment" at 2105 to 2274 under "UP NEXT:" at 2147, the seek bar at 2048 to 2166 above both).
     * Given to the video, the band took the caption down and the seek bar under the pill (#552), so
     * the video, its caption and its seek bar stay where Facebook puts them, with the pill where the
     * comment bar was. Not every account gets the pill, though, and kept for one that never shows,
     * the band left the seek bar over an empty strip (#585). The list sizes the videos before any
     * pill shows, so a pill seen once decides for the viewers after it. A build without the pill's
     * hook (Clean up Reels) can't see one, and keeps the band whenever Hide Up next is off.
     */
    private static boolean bandKeptForUpNext() {
        if (!shortsScreenInFront() || Settings.HIDE_UP_NEXT.get()) return false;
        if (!upNextPillHook()) return true;
        long seen = UpNextSeen.AT.get();
        return seen > 0 && now() - seen < UP_NEXT_REMEMBERED_MS;
    }

    /**
     * Called by Clean up Reels each time Facebook shows its UP NEXT pill rather than Hide Up next
     * hiding it (#585). With a full-screen player in front that's written down, at most once a
     * minute, so the Shorts viewer keeps the band the pill sits in from its next video list on. The
     * pill's container, [pill], is held weakly for {@link UpNextBackdrop}.
     */
    public static void upNextPillShown(@Nullable View pill) {
        try {
            if (pill != null) UpNextBackdrop.pill = new WeakReference<>(pill);
            if (!Utils.settingsReady() || !shortsScreenInFront()) return;
            long now = now();
            long seen = UpNextSeen.AT.get();
            if (seen > 0 && now >= seen && now - seen < UP_NEXT_NOTED_EVERY_MS) return;
            UpNextSeen.AT.save(now);
            if (seen == 0) Logger.printDebug(() -> "Hide the video comment box: Up next shows in the Shorts viewer, so its band stays");
        } catch (Throwable failure) {
            Logger.printException(() -> "Hide the video comment box: could not note the Up next pill", failure);
        }
    }

    /** Whether this build carries the UP NEXT pill's hook, which comes with Clean up Reels. */
    private static boolean upNextPillHook() {
        Boolean forced = upNextPillHookForTests;
        return forced != null ? forced : SettingsStatus.reelDeclutter();
    }

    private static long now() {
        Long forced = nowForTests;
        return forced != null ? forced : System.currentTimeMillis();
    }

    /**
     * Whether the Shorts viewer keeps part of the band ({@link #TIME_ROOM_BAND_TAKEN_DP}) for a kept
     * seek bar, with or without a reel's time over it. With the time off the video once ran to its
     * full height and the bar went down to {@link #NO_BAR_SEEK_BAR_DP} plus the nav bar's inset, so
     * Facebook rested a playing reel's caption on the video's bottom across the bar's line, and the
     * bar sat 50 px higher than with the time on (emulator 588, 2026-12-02, #585). The scroller a
     * video tapped in Home opens leaves the whole band Facebook's, so this counts only with a
     * full-screen player in front.
     */
    private static boolean barRoomKept() {
        return shortsScreenInFront() && Settings.KEEP_PROGRESS_BAR.get();
    }

    /** The band, in dp, the seek bar keeps while {@link #barRoomKept}. */
    static int timeRoomBand(int band) {
        return Math.max(NO_BAR_SEEK_BAR_DP, band - TIME_ROOM_BAND_TAKEN_DP);
    }

    /** The band, in dp, the video keeps while {@link #barRoomKept}: its seek bar's and the gap, at most Facebook's. */
    static int timeRoomVideoBand(int band) {
        return Math.min(band, timeRoomBand(band) + TIME_ROOM_GAP_DP);
    }

    /**
     * The band, in dp, the video keeps while the UP NEXT pill keeps Facebook's band and a kept seek
     * bar shows a reel's time (#585): Facebook's band and {@link #TIME_ROOM_GAP_DP} more. The seek
     * bar and the pill stay in Facebook's band, and with the video's bottom level with the seek
     * bar's band the time drew over the caption's second line (S22 589, 2026-12-06, "0:53 / 3:02"
     * across "Here's what's up"), the 13 px overlap the gap clears where no pill keeps the band. The
     * caption moves up with the video's edge alone.
     */
    static int upNextTimeBand(int band) {
        return band + TIME_ROOM_GAP_DP;
    }

    /**
     * Black under the band the UP NEXT pill or the kept seek bar needs, in place of the next reel
     * (#585). The list takes the band off each reel's row once, before any pill shows, and Facebook
     * draws its comment bar over the top of the next row there. With the bar dropped, a reel without
     * the pill showed the next reel in that band above the navigation buttons, and the pill's reel
     * showed 17 px of it above the pill (S22 589, 2026-12-06: rows of 2012 in a list of 2181). This
     * goes on the list's overlay, which draws over its rows and under what Facebook draws after the
     * list: the seek bar, a reel's time and the pill. It paints only under a reel at rest at the
     * list's top, so the next one slides in as it is during a swipe, and only a band no taller than
     * the one Facebook took off the row plus {@link #SLACK_DP}, so a page that isn't a reel is left
     * alone. Facebook makes the rows off the main thread, so the list is looked for on it, a few times
     * while the viewer lays itself out.
     */
    static final class UpNextBackdrop extends Drawable {
        /** How many times, {@link #LOOK_EVERY_MS} apart, the viewer's list is looked for. */
        static final int LOOKS = 10;
        static final long LOOK_EVERY_MS = 150L;

        /**
         * How much more than the band taken off the row, in dp, the band painted may run: a row grown
         * to three-button navigation is up to 48 dp from it, and a list running behind it more.
         */
        static final int SLACK_DP = 48;

        /** How many view levels down the screen the list is looked for. */
        static final int DEPTH = 24;

        /** A box larger than any list, for the overlay's bounds. */
        private static final int BIG = 1 << 15;

        private static final Map<View, UpNextBackdrop> ON = new WeakHashMap<>();
        private static final AtomicBoolean LOOKING = new AtomicBoolean();

        /** The band, in dp, the list last took off its rows. */
        private static volatile int owedDp;

        /** The UP NEXT pill's container last shown, held weakly. */
        static volatile WeakReference<View> pill = new WeakReference<>(null);

        private final WeakReference<View> list;
        private final int mostPx;
        private final Paint paint = new Paint();
        private final Rect band = new Rect();

        private UpNextBackdrop(View list, int mostPx) {
            this.list = new WeakReference<>(list);
            this.mostPx = mostPx;
            paint.setColor(0xFF000000);
            setBounds(0, 0, BIG, BIG);
        }

        /**
         * Called from {@link #shortsVideoBand} as a list in the Shorts viewer takes [dp] off each row
         * with the comment bar dropped: the list is looked for on the main thread and
         * gets the black once.
         */
        static void owed(int dp) {
            owedDp = dp;
            if (!LOOKING.compareAndSet(false, true)) return;
            Utils.runOnMainThread(() -> look(1));
        }

        private static void look(int tries) {
            boolean done = true;
            try {
                done = attach() || tries >= LOOKS;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, VIDEO_HEIGHT, failure);
            } finally {
                if (done) LOOKING.set(false);
            }
            if (!done) Utils.runOnMainThreadDelayed(() -> look(tries + 1), LOOK_EVERY_MS);
        }

        /** Puts the black on the Shorts viewer's list in the screen in front, true once it's on. */
        static boolean attach() {
            Activity screen = frontScreen.get();
            if (screen == null) return false;
            boolean overTab = !SHORTS_SCREENS.contains(screen.getClass().getName());
            if (overTab && !reelOverTab()) return false;
            Window window = screen.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            if (decor == null) return false;
            // A Home post leaves a second list of the same size behind the player (#758).
            View list = overTab ? overlayList(decor, DEPTH) : tallestList(decor, decor.getHeight() / 2, DEPTH);
            if (list == null) return false;
            int most = Math.round((owedDp + SLACK_DP) * list.getResources().getDisplayMetrics().density);
            synchronized (ON) {
                if (ON.containsKey(list)) return true;
                UpNextBackdrop black = new UpNextBackdrop(list, most);
                ON.put(list, black);
                list.getOverlay().add(black);
            }
            HookStatus.counted(FAMILY, UP_NEXT_BACKDROP);
            Logger.printDebug(() -> "Hide the video comment box: black under the bottom band, up to " + most
                    + " px, in a list of " + list.getHeight());
            return true;
        }

        /** Only the frontmost Reels pager, never Home or another feed behind it. */
        @Nullable
        private static View overlayList(View view, int depth) {
            if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE || depth < 0) return null;
            if (TabBarScrollAway.isReelsList(view) && view.isShown() && view.getHeight() > 0) return view;
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; --i) {
                View list = overlayList(group.getChildAt(i), depth - 1);
                if (list != null) return list;
            }
            return null;
        }

        /** The tallest shown list under [view], within [depth] levels, at least [least] tall, or null. */
        @Nullable
        static View tallestList(View view, int least, int depth) {
            if (!view.isShown()) return null;
            View best = CommentSearch.isList(view) && view.getHeight() >= least ? view : null;
            if (depth <= 0 || !(view instanceof ViewGroup)) return best;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = tallestList(group.getChildAt(i), least, depth - 1);
                if (found != null && (best == null || found.getHeight() > best.getHeight())) best = found;
            }
            return best;
        }

        /**
         * Whether [list] shows a reel at rest at its top that ends short of the list's bottom by 1 to
         * [most] px, with that band, in the list's own coordinates, in [out]. A reel mid-swipe, a page
         * under half the list, a taller band or a pill drawn inside the list leave it be.
         */
        static boolean band(ViewGroup list, int most, Rect out, @Nullable View pill) {
            int top = list.getPaddingTop();
            int bottom = list.getHeight() - list.getPaddingBottom();
            int inner = bottom - top;
            if (inner <= 0) return false;
            View page = null;
            for (int i = 0; i < list.getChildCount() && page == null; i++) {
                View child = list.getChildAt(i);
                int at = child.getTop() + Math.round(child.getTranslationY());
                // A 1 px header can precede the first video opened from a post (#758).
                if (child.getVisibility() == View.VISIBLE && Math.abs(at - top) <= 1
                        && child.getHeight() * 2 >= inner) page = child;
            }
            if (page == null) return false;
            int end = page.getTop() + Math.round(page.getTranslationY()) + page.getHeight();
            int gap = bottom - end;
            if (gap <= 0 || gap > most) return false;
            if (pill != null && pill.isShown() && inside(pill, list)) return false;
            out.set(0, end, list.getWidth(), bottom);
            return true;
        }

        private static boolean inside(View view, View list) {
            for (ViewParent up = view.getParent(); up != null; up = up.getParent()) {
                if (up == list) return true;
            }
            return false;
        }

        @Override
        public void draw(Canvas canvas) {
            try {
                View view = list.get();
                if (!(view instanceof ViewGroup) || !Utils.settingsReady() || Setting.isPaused()
                        || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()
                        || (!barRoomKept() && !bandKeptForUpNext()
                            && !(Settings.KEEP_PROGRESS_BAR.get() && TabBarScrollAway.isReelsList(view) && reelOverTab()))) {
                    return;
                }
                if (band((ViewGroup) view, mostPx, band, pill.get())) canvas.drawRect(band, paint);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, VIDEO_HEIGHT, failure);
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        /** Every list's black off, for a test that starts over. */
        static void forgetForTests() {
            synchronized (ON) {
                for (Map.Entry<View, UpNextBackdrop> each : ON.entrySet()) {
                    if (each.getKey() != null) each.getKey().getOverlay().remove(each.getValue());
                }
                ON.clear();
            }
            LOOKING.set(false);
            owedDp = 0;
            pill = new WeakReference<>(null);
            shown(null);
        }
    }

    /** Keeps the screen in front up to date. */
    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(Activity activity, @Nullable Bundle state) {
            shown(activity);
        }

        @Override
        public void onActivityResumed(Activity activity) {
            shown(activity);
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }

    /**
     * Before the seek bar reads any band height, Facebook chooses whether to reserve the band.
     * When the comment bar was dropped and nothing else needs its room, let Facebook place the
     * scrubber as it does with no bar. Its second layout uses 12 dp instead of 3 (#375).
     */
    public static boolean useShortsBand(boolean reserve) {
        try {
            if (!reserve || !Boolean.TRUE.equals(shortsBarDropped.get()) || !Utils.settingsReady()
                    || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get() || !shortsScreenInFront()
                    || barRoomKept() || bandKeptForUpNext()) return reserve;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SEEK_BAR);
            HookStatus.counted(FAMILY, SEEK_BAR_LOWERED);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SEEK_BAR, failure);
            return reserve;
        }
    }

    /**
     * The hook on each band height, in dp, the Shorts viewer's root places its seek bar and time
     * above (#375). Once this render dropped the comment bar while the switch is on and a full-screen
     * player is in front they go down with the video to {@link #NO_BAR_SEEK_BAR_DP}, where Facebook
     * puts them with no bar, instead of staying over the caption, or to the band the video keeps while
     * the seek bar is kept ({@link #timeRoomBand}). Otherwise the band is Facebook's: a
     * pick with no bar of its own, the scroller a video tapped in Home opens, whose caption stays put
     * with the bar gone or not, and a viewer whose band the UP NEXT pill keeps (#552).
     */
    public static int shortsSeekBarBand(int band) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SEEK_BAR);
            if (!Utils.settingsReady() || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()) return band;
            boolean dropped = Boolean.TRUE.equals(shortsBarDropped.get());
            boolean inFront = shortsScreenInFront();
            boolean upNext = dropped && inFront && bandKeptForUpNext();
            boolean lowers = dropped && inFront && !upNext;
            // In the main screen the video is measured before the comment bar is picked.
            // This later measurement knows if the band was actually left empty (#758).
            if (!inFront && dropped && band > 0 && Settings.KEEP_PROGRESS_BAR.get()
                    && FacebookTabs.MAIN_TAB_ACTIVITY.equals(screenInFront)) {
                UpNextBackdrop.owed(band);
            }
            int given = !lowers ? band : barRoomKept() ? timeRoomBand(band) : NO_BAR_SEEK_BAR_DP;
            bandLine(SEEK_BAR_LINE, "seek bar band " + band + " dp, " + given + " given (bar dropped " + dropped
                    + ", in front " + screenInFront + ", kept for Up next " + upNext + ", bar room " + barRoomKept()
                    + ", thread " + Thread.currentThread().getName() + ")");
            if (lowers) HookStatus.counted(FAMILY, SEEK_BAR_LOWERED);
            return given;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SEEK_BAR, failure);
            return band;
        }
    }

    /**
     * The hook on the band height, in dp, the Shorts viewer's list takes off each video's full height
     * (#375), keyed by the viewer for a list and by config for a speed pill. The list sizes each video
     * before its root has picked a bar. While Hide the video comment box is on, the video keeps
     * its full height and 0 comes back unless the root kept a bar ({@link #keptShortsBar}) or the UP NEXT pill keeps the band
     * ({@link #bandKeptForUpNext}), a little more of it while the kept seek bar shows a reel's time
     * there ({@link #upNextTimeBand}). While the seek bar is kept the video takes only part of it
     * ({@link #barRoomKept}). A list handed no config keeps Facebook's band, and so does the scroller
     * a video tapped in Home opens in the main screen: {@link #shortsSeekBarBand} leaves its seek bar
     * in Facebook's band, and on some phones its caption and side buttons follow the video's bottom,
     * so a video given the band took them down onto the seek bar (#469). A band kept for Up next
     * or the seek bar needs a black backdrop ({@link UpNextBackdrop}), so the next reel Facebook
     * draws there with its comment bar gone doesn't show under a reel at rest (#585).
     */
    public static int shortsVideoBand(int band, @Nullable Object config) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, VIDEO_HEIGHT);
            if (config == null || !Utils.settingsReady() || !Settings.HIDE_VIDEO_COMMENT_COMPOSER.get()) return band;
            if (!shortsScreenInFront()) {
                bandLine(VIDEO_LINE, "video band " + band + " dp kept, no full-screen player in front (in front " + screenInFront + ")");
                return band;
            }
            boolean keeps = keepsBar(config);
            if (!keeps && bandKeptForUpNext() && barRoomKept() && Settings.KEEP_PROGRESS_BAR_TIME.get()) {
                HookStatus.counted(FAMILY, TIME_OVER_UP_NEXT);
                int kept = upNextTimeBand(band);
                bandLine(VIDEO_LINE, "video band " + band + " dp, " + kept + " kept for Up next and the reel's time (in front "
                        + screenInFront + ")");
                UpNextBackdrop.owed(kept);
                return kept;
            }
            if (keeps || bandKeptForUpNext()) {
                bandLine(VIDEO_LINE, "video band " + band + " dp kept (" + (keeps ? "its root kept a bar" : "Up next")
                        + ", in front " + screenInFront + ")");
                if (!keeps) UpNextBackdrop.owed(band);
                return band;
            }
            if (barRoomKept()) {
                HookStatus.counted(FAMILY, TIME_ROOM);
                int kept = timeRoomVideoBand(band);
                bandLine(VIDEO_LINE, "video band " + band + " dp, " + kept + " kept for the seek bar (in front " + screenInFront + ")");
                // Even with Up next hidden, 590 draws the following row in this space (#585).
                if (kept > 0) UpNextBackdrop.owed(kept);
                return kept;
            }
            HookStatus.counted(FAMILY, FULL_HEIGHT);
            bandLine(VIDEO_LINE, "video band " + band + " dp, none kept (in front " + screenInFront + ")");
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, VIDEO_HEIGHT, failure);
            return band;
        }
    }

    /** Keeps whether {@code config}'s root got a bar back, letting go of configs no longer held. */
    private static void markKeepsBar(Object config, boolean keeps) {
        synchronized (barConfigs) {
            boolean held = false;
            for (Iterator<WeakReference<Object>> each = barConfigs.iterator(); each.hasNext(); ) {
                Object kept = each.next().get();
                if (kept == null || (kept == config && !keeps)) each.remove();
                else if (kept == config) held = true;
            }
            if (keeps && !held) barConfigs.add(new WeakReference<>(config));
        }
    }

    /** Whether {@code config}'s root last got a bar back. */
    private static boolean keepsBar(Object config) {
        synchronized (barConfigs) {
            for (WeakReference<Object> each : barConfigs) {
                if (each.get() == config) return true;
            }
            return false;
        }
    }

    /**
     * The hook, first thing in the check of what shows under a post's comments, handed the
     * plugin's name. True answers no for the Related groups list while Hide related groups is on;
     * false leaves the check to Facebook, for every other plugin and otherwise.
     */
    public static boolean holdsBottomContent(@Nullable String plugin) {
        try {
            HookStatus.invoked(FAMILY);
            if (!RELATED_GROUPS.equals(plugin)) return false;
            HookStatus.bound(FAMILY, BOTTOM);
            if (!Utils.settingsReady() || !Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS.get()) return false;
            HookStatus.counted(FAMILY, RELATED_GROUPS_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "under comments check", failure);
            return false;
        }
    }

    /**
     * The hook, first thing in the check of what shows under a feed post's buttons, handed the
     * plugin's name. True answers no for the post's inline comments, and for the comment boxes
     * that draw a pinned or lifted comment above themselves (#305), while Hide comments under
     * posts is on; false leaves the check to Facebook, for Meta AI's summary and every other
     * plugin, and otherwise.
     */
    public static boolean holdsPostComments(@Nullable String plugin) {
        try {
            HookStatus.invoked(FAMILY);
            // Every plugin asked while the switch is on, so a Debug report names the one that drew
            // a preview the switch missed (#253, #305).
            if (Utils.settingsReady() && Settings.HIDE_POST_COMMENT_PREVIEWS.get()) {
                Logger.printDebug(() -> "Under post buttons: " + plugin);
            }
            if (!drawsPostComments(plugin)) return false;
            HookStatus.bound(FAMILY, POST_COMMENTS);
            if (!Utils.settingsReady() || !Settings.HIDE_POST_COMMENT_PREVIEWS.get()) return false;
            HookStatus.counted(FAMILY, POST_COMMENTS_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "under post buttons check", failure);
            return false;
        }
    }

    /** True for a plugin that draws comments under a feed post's buttons, one of [POST_COMMENT_PLUGINS]. */
    static boolean drawsPostComments(@Nullable String plugin) {
        if (plugin == null) return false;
        for (String held : POST_COMMENT_PLUGINS) {
            if (held.equals(plugin)) return true;
        }
        return false;
    }

    /**
     * The hook, first thing where the Dislike plugin builds a comment's Dislike button. True builds
     * nothing while Hide Dislike on comments is on, so the row keeps Like, Reply, the reaction icons
     * and their count as Facebook lays them out next to a Dislike; false leaves the button to
     * Facebook, and otherwise. Answering no for the plugin in the socket's own check instead took
     * the reaction icons with it (#241). Block button on comments wins over it: that button is the
     * Dislike button redrawn, so it's built whenever Block is on (#271).
     */
    public static boolean holdsCommentDislike() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, COMMENT_DISLIKE);
            if (!Utils.settingsReady() || !hides(Settings.HIDE_COMMENT_DOWNVOTE_BUTTON)
                    || Settings.COMMENT_BLOCK_BUTTON.get()) {
                return false;
            }
            HookStatus.counted(FAMILY, DOWNVOTE_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment dislike", failure);
            return false;
        }
    }

    /**
     * The hook, first thing where either Like plugin writes Like in a comment's row. True writes nothing
     * while Hide Like on comments is on, so the row keeps Reply, the reaction icons and their count;
     * false leaves Like to Facebook, and otherwise (#241).
     */
    public static boolean holdsCommentLike() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, COMMENT_LIKE);
            if (!Utils.settingsReady() || !hides(Settings.HIDE_COMMENT_LIKE_BUTTON)) return false;
            HookStatus.counted(FAMILY, LIKE_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, COMMENT_LIKE, failure);
            return false;
        }
    }

    /**
     * The hook, first thing in the check of the buttons under a comment, handed the plugin's name.
     * True answers no for either Reply plugin while Hide Reply on comments is on; false leaves the
     * check to Facebook, for Like, Dislike, the reaction icons and every other plugin, and otherwise
     * (#447). View replies is drawn by a section of its own, so it stays.
     */
    public static boolean holdsCommentReply(@Nullable String plugin) {
        try {
            HookStatus.invoked(FAMILY);
            if (!REPLY_PLUGIN.equals(plugin) && !REPLY_BUTTON_PLUGIN.equals(plugin)) return false;
            HookStatus.bound(FAMILY, COMMENT_REPLY);
            if (!Utils.settingsReady() || !hides(Settings.HIDE_COMMENT_REPLY_BUTTON)) return false;
            HookStatus.counted(FAMILY, REPLY_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, COMMENT_REPLY, failure);
            return false;
        }
    }

    /**
     * The hook, first thing in each check that decides what goes by a commenter's name, asked only
     * when the check is about the badge plugin (#485). True answers no for that badge, Top fan,
     * Subscriber and the rest, while Hide badges like Top fan on comments is on; false leaves it to
     * Facebook. The name, the time and the comment come through other plugins, so they stay.
     */
    public static boolean hidesCommenterBadge() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, COMMENTER_BADGE);
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENTER_BADGES.get()) return false;
            HookStatus.counted(FAMILY, BADGE_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, COMMENTER_BADGE, failure);
            return false;
        }
    }

    /**
     * The hook, first thing where a long press on Like opens the reaction picker. True returns
     * before the picker opens while Like only is on, or while Ignore holds that stop a scroll is on
     * and the long press's finger stopped or dragged the feed (#657); false lets it open, as it
     * does for the tray Hold to react opens.
     */
    public static boolean skipReactionPicker() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PICKER);
            if (!Utils.settingsReady()) return false;
            boolean likeOnly = Settings.LIKE_ONLY.get();
            if (!likeOnly && !Settings.SKIP_HOLD_THAT_STOPS_SCROLL.get()) return false;
            // Hold to react asks for the tray, so the one it opens shows all the same.
            if (ReactionHold.opening()) return false;
            if (!likeOnly) {
                String stopped = StoppedListHold.skipping();
                if (stopped == null) return false;
                HookStatus.counted(FAMILY, StoppedListHold.LIKE_HOLD);
                Logger.printDebug(() -> "Feed post reactions: Facebook's hold on Like skipped, " + stopped);
                return true;
            }
            HookStatus.counted(FAMILY, PICKER_SKIPPED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reaction picker", failure);
            return false;
        }
    }

    /**
     * The hook, as a comment's state is first set up, handed whether its reply thread starts open,
     * which Facebook leaves false. True opens it, the way a tap on View replies does, while Open
     * every reply thread is on; otherwise Facebook's own value comes back. A thread that came back
     * with no replies a moment ago stays closed while {@link MissingReplies} has a web page to offer.
     */
    public static boolean openReplyThreads(boolean open) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REPLY_THREADS);
            boolean cameEmpty = Utils.settingsReady() && MissingReplies.startsEmpty();
            if (open || cameEmpty || !Utils.settingsReady() || !Settings.OPEN_REPLY_THREADS.get()) return open;
            HookStatus.counted(FAMILY, THREAD_OPENED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reply thread", failure);
            return open;
        }
    }

    /**
     * The hook, first thing as the View more replies pager under an open reply thread is laid out,
     * which Facebook does as the pager comes near the screen. The pager keeps the loader its tap
     * runs. While Load whole reply threads is on, that loader runs on the main thread, the way a
     * tap would, so the thread's next page comes in with no tap, and the next pager does the same
     * as the reader scrolls on (#140). It runs once per page, however often the pager is laid out
     * again before the page arrives, and never for a pager under a post's own comments, which
     * stays a tap away. A page that still hasn't come {@link #PAGE_RETRY_MS} later is asked for
     * again when its pager is laid out, {@link #PAGE_TRIES} times in all: a loader that runs before
     * Facebook has the list on screen does nothing and says nothing, which left the row waiting for
     * a tap for good (#740). Off, paused or cold, the pager is left to Facebook.
     *
     * <p>Facebook draws its View hidden comments row with the same pager, its loader marked folded
     * (588 {@code LX/0VmA}'s {@code $isFoldedPager}), and a tap on it loads the hidden comments
     * through that loader like any other page. While Show hidden comments is on, a folded pager's
     * loader runs the same way, under a post's own comments too, so the hidden comments come in
     * as the row is reached (#678). View more comments and the All comments button stay a tap away.
     *
     * <p>Up to 0.24.0 this switch made the list page on by itself instead, but on Facebook 588 a
     * reply list told to do that drops the pager and never loads its next page, so a long thread
     * stopped after its first page with nothing to tap (#536).
     */
    public static void loadRestOfThread(Object pager) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REPLY_PAGERS);
            if (pager == null || !Utils.settingsReady()) return;
            boolean wholeThreads = Settings.LOAD_WHOLE_REPLY_THREADS.get();
            boolean hiddenComments = Settings.SHOW_HIDDEN_COMMENTS.get();
            if (!wholeThreads && !hiddenComments) return;
            Runnable nextPage = nextPage(pager, wholeThreads, hiddenComments);
            if (nextPage == null) return;
            Utils.runOnMainThread(nextPage);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reply pager", failure);
        }
    }

    /** How long a page that was asked for gets to arrive before its pager may ask again. */
    static final long PAGE_RETRY_MS = 3_000;

    /** The most times one page is asked for without a tap. */
    static final int PAGE_TRIES = 3;

    /** The pages whose loader already ran, each by the list it loads on from: when last, and how often. */
    private static final Map<Object, long[]> pagesAsked = new WeakHashMap<>();

    /** Whether the page after {@code list} may be asked for now, noting that it was. */
    private static boolean asksFor(Object list) {
        long now = SystemClock.elapsedRealtime();
        synchronized (pagesAsked) {
            long[] asked = pagesAsked.get(list);
            if (asked == null) {
                pagesAsked.put(list, new long[] {now, 1});
                return true;
            }
            if (asked[1] >= PAGE_TRIES || now - asked[0] < PAGE_RETRY_MS) return false;
            asked[0] = now;
            asked[1]++;
            return true;
        }
    }

    /**
     * The run of {@code pager}'s loader for a thread's next page, or null. The loader is the value
     * of one of the pager's fields: a lambda whose captures keep their names, the list it pages on
     * from in {@code $paginableList}, how deep it sits in {@code $depth} and what it loads the page
     * through in {@code $modelAdapter}, with an {@code invoke()} that loads one page. The pager's
     * other lambda, which logs that it was seen (588 {@code LX/0Vm6}), names the list and depth
     * too but loads nothing, so it has no model adapter. Depth 0 is a post's own comments, which are left to
     * the pager unless it's folded ({@code $isFoldedPager}, View hidden comments) and
     * {@code hiddenComments} is on; a reply thread's pager runs while {@code wholeThreads} or,
     * folded, {@code hiddenComments} is on. Null too while that list's page is on its way
     * ({@link #asksFor}), so a pager laid out again before it arrives asks nothing more. A page it
     * answers is counted.
     */
    @Nullable
    static Runnable nextPage(Object pager, boolean wholeThreads, boolean hiddenComments) throws ReflectiveOperationException {
        for (Class<?> type = pager.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (field.getType().isPrimitive() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                Object loader = field.get(pager);
                if (loader == null) continue;
                java.lang.reflect.Field list = capture(loader.getClass(), "$paginableList");
                java.lang.reflect.Field depth = capture(loader.getClass(), "$depth");
                if (list == null || depth == null || depth.getType() != int.class) continue;
                if (capture(loader.getClass(), "$modelAdapter") == null) continue;
                java.lang.reflect.Method invoke = loader.getClass().getMethod("invoke");
                java.lang.reflect.Field foldedCapture = capture(loader.getClass(), "$isFoldedPager");
                boolean folded = foldedCapture != null && foldedCapture.getType() == boolean.class
                        && foldedCapture.getBoolean(loader);
                boolean hidden = hiddenComments && folded;
                if (!hidden && !(wholeThreads && depth.getInt(loader) >= 1)) return null;
                Object page = list.get(loader);
                if (!asksFor(page == null ? loader : page)) return null;
                HookStatus.counted(FAMILY, hidden ? HIDDEN_LOADED : THREAD_LOADS_IN_FULL);
                return () -> {
                    try {
                        invoke.invoke(loader);
                    } catch (Throwable failure) {
                        HookStatus.threw(FAMILY, "reply page", failure);
                    }
                };
            }
        }
        return null;
    }

    /** The View more replies rows whose tap already ran, each by the listener it runs. */
    private static final Set<Object> previewsOpened = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The hook, first thing as a View more replies row is drawn, handed the row and the class of
     * the listener an open thread gives it. Facebook sends a reply or two along with some comments
     * and draws those as an open thread already, with this row under them instead of the pager
     * {@link #loadRestOfThread} runs. Its tap tells the thread to load the rest, so while Load whole
     * reply threads is on that listener runs on the main thread, once, as a tap would (#740). The
     * same row closed over a comment's replies, View N replies, carries another listener and is
     * left alone: that one is Open every reply thread's.
     */
    public static void loadRestOfPreview(Object row, Class<?> listener) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REPLY_PREVIEWS);
            if (row == null || listener == null || !Utils.settingsReady() || !Settings.LOAD_WHOLE_REPLY_THREADS.get()) return;
            for (java.lang.reflect.Field field : row.getClass().getDeclaredFields()) {
                if (field.getType().isPrimitive() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                Object pressed = field.get(row);
                if (!listener.isInstance(pressed)) continue;
                java.lang.reflect.Method press = press(listener);
                if (press == null) {
                    HookStatus.missingMember(FAMILY, "method", listener.getName(), "tap()");
                    return;
                }
                synchronized (previewsOpened) {
                    if (!previewsOpened.add(pressed)) return;
                }
                HookStatus.counted(FAMILY, PREVIEW_LOADED);
                Utils.runOnMainThread(() -> {
                    try {
                        press.invoke(pressed);
                    } catch (Throwable failure) {
                        HookStatus.threw(FAMILY, "reply preview", failure);
                    }
                });
                return;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reply preview", failure);
        }
    }

    /** The one method {@code listener} declares that takes nothing and answers nothing, or null. */
    @Nullable
    private static java.lang.reflect.Method press(Class<?> listener) {
        java.lang.reflect.Method found = null;
        for (java.lang.reflect.Method method : listener.getDeclaredMethods()) {
            if (method.getParameterTypes().length != 0 || method.getReturnType() != void.class
                    || java.lang.reflect.Modifier.isStatic(method.getModifiers())) continue;
            if (found != null) return null;
            found = method;
        }
        if (found != null) found.setAccessible(true);
        return found;
    }

    /** The field {@code name} that {@code type} declares, opened for reading, or null. */
    @Nullable
    private static java.lang.reflect.Field capture(Class<?> type, String name) {
        try {
            java.lang.reflect.Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException absent) {
            return null;
        }
    }

    /**
     * The hook, as a View more replies row is drawn, handed Facebook's answer to whether only the
     * row's icon and words take a tap (#219). That's a server flag: true for some accounts, which
     * then get a row where a tap past the words does nothing. False, Facebook builds the row with
     * all of it taking the tap. While Tap anywhere on View more replies is on, the answer is false;
     * otherwise, and for a throw, Facebook's own answer comes back.
     */
    public static boolean viewMoreRepliesTextOnly(boolean textOnly) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, REPLY_ROWS);
            if (!textOnly || !Utils.settingsReady() || !Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES.get()) return textOnly;
            HookStatus.counted(FAMILY, WHOLE_ROW_TAPS);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "View more replies row", failure);
            return textOnly;
        }
    }

    /**
     * The hook, as a comment is drawn with its reply thread open, handed what the thread is open
     * for: {@code open}, the comment's reply flag, which a tap on View replies and Open every reply
     * thread set; {@code opensItself}, Facebook's own answer for where the comment sits;
     * {@code localReplies}, replies written on this phone; and {@code keptOpen}, the props' answer
     * for replies the server already sent along (#325). True draws a Hide replies row over the
     * thread. Only a thread the flag alone holds open gets one, because clearing the flag closes no
     * other. Off, paused, before the settings are ready or for a throw, false.
     */
    public static boolean drawsHideRepliesRow(boolean open, boolean opensItself, Collection<?> localReplies, Object keptOpen) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HIDE_ROWS);
            if (!open || opensItself || (localReplies != null && !localReplies.isEmpty())
                    || Boolean.TRUE.equals(keptOpen) || !Utils.settingsReady() || !Settings.HIDE_REPLIES_BUTTON.get()) return false;
            HookStatus.counted(FAMILY, HIDE_ROWS_DRAWN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Hide replies row", failure);
            return false;
        }
    }

    /** The hook, as a Hide replies row picks its words: what it shows and what it reads out. */
    public static String hideRepliesWords() {
        try {
            return L10n.t("Hide replies");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Hide replies words", failure);
            return "Hide replies";
        }
    }

    /**
     * The hook, first thing as a comment is drawn, handed the GraphQLComment it draws. True leaves
     * the comment out, with its replies: while Hide comments with shop links is on and its words
     * link to a shop, or while Hide comments with your words is on and they hold a phrase from
     * Words to hide and none from the keep list, or while the comment search box holds words they
     * aren't in (Show only comments that match). False draws it as Facebook does, and so does
     * anything this can't read.
     */
    public static boolean hidesComment(@Nullable Object comment) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, COMMENTS);
            if (!Utils.settingsReady()) return false;
            boolean links = Settings.HIDE_SHOP_LINK_COMMENTS.get();
            boolean words = Settings.HIDE_COMMENTS_WITH_WORDS.get();
            boolean search = Settings.FILTER_COMMENT_SEARCH.get();
            if (!links && !words && !search) return false;
            String text = CommentText.body(comment);
            // First, so every comment drawn is noted under the search words in use.
            if (search && CommentSearch.filtersOut(comment, text)) {
                HookStatus.counted(FAMILY, SEARCH_HIDDEN);
                return true;
            }
            if (text == null) return false;
            if (links && ShopLinks.holds(text)) {
                HookStatus.counted(FAMILY, SHOP_LINK_HIDDEN);
                return true;
            }
            if (words && PostWords.hidesText(text, Settings.HIDDEN_WORDS.get(), Settings.KEPT_WORDS.get(),
                    Settings.POST_WORDS_WHOLE_WORDS.get())) {
                HookStatus.counted(FAMILY, WORDS_HIDDEN);
                return true;
            }
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment filter", failure);
            return false;
        }
    }

    /** The route to Facebook's own settings, for this package only. */
    static Intent reactionSettingsIntent(Context context) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(SETTINGS_ROUTE)).setPackage(context.getPackageName());
    }

    /**
     * Opens Facebook's own settings from [context], inside the current task when it's an activity.
     * False when this build has no activity for the route or Android refused to start it.
     */
    public static boolean openReactionSettings(Context context) {
        try {
            Intent route = reactionSettingsIntent(context);
            ComponentName destination = route.resolveActivity(context.getPackageManager());
            if (destination == null || !context.getPackageName().equals(destination.getPackageName())) return false;
            route.setComponent(destination);
            if (!(context instanceof Activity)) route.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(route);
            return true;
        } catch (ActivityNotFoundException | SecurityException refused) {
            Logger.printInfo(() -> "Comment sheet options: Facebook's settings didn't open");
            return false;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Comment sheet options: could not open Facebook's settings", failure);
            return false;
        }
    }
}
