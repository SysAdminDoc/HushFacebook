/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings.pictures;

import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.HEIGHT;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.NAVIGATION;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.STATUS;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.TAB_BAR;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.TOP_BAR;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.WIDTH;

import androidx.annotation.Nullable;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import app.morphe.extension.facebook.settings.pictures.PicturePair.Phone;
import app.morphe.extension.shared.L10n;

/**
 * The settings rows whose help sheet shows a picture of what they change, by setting key, and the sketch each one
 * draws. Keys are written out rather than taken from the settings class, so this file loads on its own; a test
 * checks each one is a real row on its page.
 * <p>
 * To add a sketch:
 * <ol>
 * <li>Write a method {@code static void name(Phone p, boolean on)} that draws one frame: the setting off when
 * {@code on} is false (or the first end of a choice's range), on when it's true (or the other end). Keep it short;
 * a frame that looks like a screen the kit already draws calls that ({@link Phone#home}, {@link Phone#reel},
 * {@link Phone#comments}, {@link Phone#menu}). A row that hides or adds one part of a post, a comment, a story, a
 * reel or a feed video is one line through {@link FeedSketches}, {@link StorySketches} or {@link ReelSketches};
 * the look's sketches live in {@link GlassSketches}.</li>
 * <li>Draw in screen units: the screen is {@link Phone#WIDTH} by {@link Phone#HEIGHT} (84 by 168) with (0, 0) at
 * its top left, the status bar the top {@link Phone#STATUS}, the gesture area the bottom
 * {@link Phone#NAVIGATION}, Facebook's top bar {@link Phone#TOP_BAR} and its tab bar {@link Phone#TAB_BAR} tall.
 * Anything past the screen's edge is cut off. Simple shapes only, and no text: blocks, lines of text, circles,
 * rings and the kit's bars. Blur is faked with {@link Phone#frost}, {@link Phone#glass} and
 * {@link Phone#glow}.</li>
 * <li>Draw the part the setting changes in {@code p.accent} (or {@code p.soft} for a changed surface, or
 * {@link Phone#tint} over what's drawn) and everything else in the quiet {@code p.block}, {@code p.bar} and
 * {@code p.line}. Off and on must differ somewhere a reader can see.</li>
 * <li>Add one line to the table below: {@link #toggle} for a switch, whose frames are labeled Off and On, or
 * {@link #choice} for a list or a typed value with the labels of the two ends it shows.</li>
 * </ol>
 * The frames mirror themselves right to left and follow the page's dark, light and black looks, so a sketch does
 * neither.
 */
public final class Sketches {
    /** Draws one frame of a sketch on [phone]: the setting [on], or off. */
    public interface Drawer {
        void draw(Phone phone, boolean on);
    }

    /** A row's sketch, and what its two frames are called when they aren't Off and On. */
    public static final class Sketch {
        public final Drawer drawer;
        /** The first frame's label, or null for Off. */
        @Nullable public final Supplier<CharSequence> off;
        /** The second frame's label, or null for On. */
        @Nullable public final Supplier<CharSequence> on;

        public Sketch(Drawer drawer, @Nullable Supplier<CharSequence> off, @Nullable Supplier<CharSequence> on) {
            this.drawer = drawer;
            this.off = off;
            this.on = on;
        }
    }

    private static final Map<String, Sketch> BY_KEY = new LinkedHashMap<>();

    static {
        // Tabs and navigation.
        toggle("hushfacebook_phone_layout_big_screens", GlassSketches::phoneLayout);
        choice("action_tab_bar_position", Sketches::tabBarPosition,
                () -> L10n.t("At the top"), () -> L10n.t("At the bottom"));
        choice("action_tab_bar_scrolling", Sketches::tabBarScrolling,
                () -> L10n.t("Hides while scrolling"), () -> L10n.t("Stays on screen"));
        toggle("hushfacebook_hide_reels_tab_bar", ReelSketches::reelsTabBar);
        toggle("hushfacebook_hide_tab_bar_line", Sketches::tabBarLine);
        toggle("hushfacebook_tab_bar_in_groups", Sketches::tabBarInGroups);
        toggle("hushfacebook_search_tab", Sketches::searchTab);
        toggle("hushfacebook_keep_top_bar", Sketches::keepTopBar);
        toggle("hushfacebook_hide_facebook_logo", topBarPart(0));
        toggle("hushfacebook_hide_top_bar", Sketches::hideTopBar);
        toggle("hushfacebook_hide_create_button", topBarPart(1));
        toggle("hushfacebook_hide_search_button", topBarPart(2));
        toggle("hushfacebook_hide_messenger_button", topBarPart(3));
        toggle("hushfacebook_hide_messenger_count", Sketches::messengerCount);
        toggle("hushfacebook_hide_feeds_tab", hideTab(-1));
        toggle("hushfacebook_hide_friends_tab", hideTab(Phone.FRIENDS));
        toggle("hushfacebook_hide_marketplace_tab", hideTab(Phone.MARKETPLACE));
        toggle("hushfacebook_hide_groups_tab", hideTab(Phone.GROUPS));
        toggle("hushfacebook_hide_gaming_tab", hideTab(-1));
        toggle("hushfacebook_hide_events_tab", hideTab(-1));
        toggle("hushfacebook_hide_dating_tab", hideTab(-1));
        toggle("hushfacebook_hide_professional_dashboard_tab", hideTab(-1));
        toggle("hushfacebook_hide_saved_tab", hideTab(-1));
        toggle("hushfacebook_hide_ad_center_tab", hideTab(-1));
        toggle("hushfacebook_hide_create_tab", hideTab(-1));
        toggle("hushfacebook_hide_explore_tab", hideTab(-1));
        toggle("hushfacebook_hide_jobs_tab", hideTab(-1));
        toggle("hushfacebook_hide_reels_tab", hideTab(Phone.VIDEO));
        toggle("hushfacebook_hide_home_tab_badge", hideBadge(Phone.HOME, true));
        toggle("hushfacebook_hide_friends_tab_badge", hideBadge(Phone.FRIENDS, true));
        toggle("hushfacebook_hide_marketplace_tab_badge", hideBadge(Phone.MARKETPLACE, true));
        toggle("hushfacebook_hide_notifications_tab_badge", hideBadge(Phone.NOTIFICATIONS, true));
        toggle("hushfacebook_hide_menu_tab_badge", hideBadge(Phone.MENU, true));
        toggle("hushfacebook_hide_groups_tab_badge", hideBadge(Phone.GROUPS, true));
        toggle("hushfacebook_hide_other_tab_badges", hideBadge(-1, true));
        toggle("hushfacebook_hide_reels_tab_dot", hideBadge(Phone.VIDEO, false));
        toggle("hushfacebook_hide_app_icon_count", Sketches::appIconCount);
        // Appearance: text, colors and dark mode.
        choice("hushfacebook_text_size", GlassSketches::textSize, () -> L10n.t("Facebook's choice"), () -> percent(130));
        toggle("hushfacebook_material_you", GlassSketches::materialYou);
        choice("hushfacebook_accent_color", GlassSketches::accentColor, Sketches::facebooks, Sketches::custom);
        choice("hushfacebook_badge_color", GlassSketches::badgeColor, Sketches::facebooks, Sketches::custom);
        choice("hushfacebook_logo_color", GlassSketches::logoColor, Sketches::facebooks, Sketches::custom);
        choice("hushfacebook_tab_color", GlassSketches::tabColor, Sketches::facebooks, Sketches::custom);
        toggle("hushfacebook_force_dark_mode", GlassSketches::forceDarkMode);
        toggle("hushfacebook_amoled_black", GlassSketches::amoledBlack);
        choice("hushfacebook_amoled_background", GlassSketches::amoledBackground, Sketches::facebooks, Sketches::custom);
        choice("hushfacebook_amoled_light_background", GlassSketches::lightBackground, Sketches::facebooks, Sketches::custom);
        toggle("hushfacebook_amoled_flat_cards", GlassSketches::flatCards);
        toggle("hushfacebook_amoled_feed_gaps", GlassSketches::feedGaps);
        // Appearance: bars and the tab bar.
        toggle("hushfacebook_translucent_bars", GlassSketches::seeThroughBars);
        choice("hushfacebook_see_through_opacity", GlassSketches::barOpacity, () -> percent(30), () -> percent(90));
        choice("hushfacebook_see_through_blur", GlassSketches::barBlur, () -> percent(0), () -> percent(100));
        toggle("hushfacebook_feed_behind_status_bar", GlassSketches::feedBehindStatusBar);
        choice("hushfacebook_top_bar_color", GlassSketches.topBarColor(false), Sketches::facebooks, Sketches::custom);
        choice("hushfacebook_top_bar_second_color", GlassSketches.topBarColor(true), Sketches::facebooks, Sketches::custom);
        toggle("hushfacebook_rounded_tab_bar", GlassSketches::roundedTabBar);
        choice("hushfacebook_tab_bar_width", GlassSketches::tabBarWidth, () -> percent(60), () -> percent(100));
        choice("hushfacebook_tab_bar_height", GlassSketches::tabBarHeight, () -> percent(50), () -> percent(120));
        toggle("hushfacebook_glass_tab_bar", GlassSketches::glassTabBar);
        toggle("hushfacebook_slide_tab_bar", GlassSketches::slideTabBar);
        toggle("hushfacebook_hide_status_bar", GlassSketches::hideStatusBar);
        toggle("hushfacebook_reels_below_camera", GlassSketches::reelsBelowCamera);
        toggle("hushfacebook_center_feed_big_screens", GlassSketches::centerFeed);
        toggle("hushfacebook_light_reels_tab_bars", GlassSketches::lightReelsBars);
        toggle("hushfacebook_light_tab_bar_in_dark_mode", GlassSketches::lightTabBarInDark);
        toggle("hushfacebook_hide_data_mode_banner", GlassSketches::banner);
        toggle("hushfacebook_hide_free_mode_banner", GlassSketches::banner);
        // Appearance: Home's header and the settings' own look.
        toggle("action_choose_header_picture", GlassSketches.header(0));
        choice("action_use_hushfacebook_logo", GlassSketches.header(1), Sketches::facebooks,
                () -> L10n.t("Hushfacebook logo"));
        toggle("action_choose_home_feed_picture", GlassSketches.header(2));
        toggle("hushfacebook_settings_category_own_page", GlassSketches::categoryOwnPage);
        toggle("hushfacebook_settings_category_grid", GlassSketches::categoryGrid);
        toggle("hushfacebook_settings_descriptions_behind_info", GlassSketches::descriptionsBehindInfo);
        // News feed: Home's top and the parts of a post.
        toggle("hushfacebook_hide_sponsored_posts", FeedSketches::sponsoredPosts);
        toggle("hushfacebook_hide_promoted_posts", FeedSketches::sponsoredPosts);
        toggle("hushfacebook_hide_home_composer", FeedSketches::homeComposer);
        toggle("hushfacebook_hide_reels_row_title", FeedSketches::reelsRowTitle);
        toggle("hushfacebook_hide_feeds_header", FeedSketches::feedsHeader);
        toggle("hushfacebook_hide_commission_label", FeedSketches.hide((post, color) -> post.commission = color));
        toggle("hushfacebook_hide_post_subscribe_link", FeedSketches.hide((post, color) -> post.subscribe = color));
        toggle("hushfacebook_hide_post_join_button", FeedSketches.hide((post, color) -> post.join = color));
        toggle("hushfacebook_hide_post_x", FeedSketches.hide((post, color) -> post.close = color));
        toggle("hushfacebook_hide_post_counts", FeedSketches.hide((post, color) -> post.counts = color));
        toggle("hushfacebook_show_post_comment_button", FeedSketches.show((post, color) -> post.comment = color));
        toggle("hushfacebook_hide_post_reactions", FeedSketches.hide((post, color) -> post.faces = color));
        choice("hushfacebook_reaction_face_size", FeedSketches::reactionFaceSize, Sketches::facebooks, () -> percent(175));
        toggle("hushfacebook_reactions_on_like_button", FeedSketches::reactionsOnLike);
        toggle("hushfacebook_hide_reaction_bubbles", FeedSketches.hide((post, color) -> post.bubble = color));
        toggle("hushfacebook_hide_reactor_names", FeedSketches.hide((post, color) -> post.reactors = color));
        toggle("hushfacebook_hide_feed_profile_pictures", FeedSketches.hide((post, color) -> post.avatar = color));
        toggle("hushfacebook_square_profile_pictures", FeedSketches::squarePictures);
        choice("hushfacebook_post_picture_size", FeedSketches::postPictureSize, () -> dp(24), () -> dp(64));
        toggle("hushfacebook_hide_meta_ai_questions", FeedSketches.hide((post, color) -> post.questions = color));
        toggle("hushfacebook_hide_meta_ai_post_buttons", FeedSketches.hide((post, color) -> post.metaAi = color));
        toggle("hushfacebook_post_save_button", FeedSketches.show((post, color) -> post.save = color));
        toggle("hushfacebook_post_download_button", FeedSketches.show((post, color) -> post.download = color));
        toggle("hushfacebook_hide_post_like_button", FeedSketches.hide((post, color) -> post.like = color));
        toggle("hushfacebook_hide_post_comment_button", FeedSketches.hide((post, color) -> post.comment = color));
        toggle("hushfacebook_hide_post_repost_button", FeedSketches.hide((post, color) -> post.repost = color));
        toggle("hushfacebook_hide_post_share_button", FeedSketches.hide((post, color) -> post.share = color));
        toggle("hushfacebook_hide_post_send_button", FeedSketches.hide((post, color) -> post.send = color));
        toggle("hushfacebook_hide_post_stars_button", FeedSketches.hide((post, color) -> post.stars = color));
        toggle("hushfacebook_hide_post_save_button", FeedSketches.hide((post, color) -> post.save = color));
        toggle("hushfacebook_hide_post_send_message", FeedSketches.hide((post, color) -> post.sendMessage = color));
        toggle("hushfacebook_hide_post_songs", FeedSketches.hide((post, color) -> post.songs = color));
        toggle("hushfacebook_hide_post_comment_previews", FeedSketches.hide((post, color) -> post.previews = color));
        toggle("hushfacebook_bold_post_times", FeedSketches::boldTimes);
        choice("hushfacebook_fold_post_text", FeedSketches::foldPosts, Sketches::facebooks, () -> lines(2));
        toggle("hushfacebook_plain_post_text", FeedSketches::plainText);
        toggle("hushfacebook_show_full_names", FeedSketches::fullNames);
        toggle("hushfacebook_translate_post_link", FeedSketches.show((post, color) -> post.link = color));
        toggle("hushfacebook_hide_see_translation", FeedSketches.hide((post, color) -> post.link = color));
        toggle("hushfacebook_photo_carousel", FeedSketches::photoCarousel);
        toggle("hushfacebook_rounded_feed_media", FeedSketches::roundedMedia);
        toggle("hushfacebook_skip_sensitive_covers", FeedSketches::sensitiveCover);
        toggle("hushfacebook_frosted_post_menu", FeedSketches::frostedPostMenu);
        // Profiles.
        toggle("hushfacebook_hide_profile_notes", FeedSketches.hideOnProfile(0));
        toggle("hushfacebook_hide_profile_gifts", FeedSketches.hideOnProfile(1));
        toggle("hushfacebook_hide_profile_add_friend", FeedSketches.hideOnProfile(2));
        toggle("hushfacebook_hide_profile_message", FeedSketches.hideOnProfile(3));
        toggle("hushfacebook_hide_profile_follow", FeedSketches.hideOnProfile(4));
        // Stories.
        toggle("hushfacebook_hide_create_story", StorySketches::createStory);
        toggle("hushfacebook_gray_watched_stories", StorySketches::grayWatched);
        toggle("hushfacebook_stories_tray_circles", StorySketches::trayCircles);
        choice("hushfacebook_stories_tray_size", StorySketches::traySize, () -> dp(40), () -> dp(80));
        toggle("hushfacebook_dim_story_names", StorySketches::dimNames);
        toggle("hushfacebook_mark_stories_seen", StorySketches.show((story, color) -> story.eye = color));
        toggle("hushfacebook_story_play_button", StorySketches.show((story, color) -> story.play = color));
        toggle("hushfacebook_hide_story_credits", StorySketches.hide((story, color) -> story.credits = color));
        toggle("hushfacebook_hide_story_reply_suggestions", StorySketches.hide((story, color) -> story.suggestions = color));
        toggle("hushfacebook_hide_story_subscribe", StorySketches.hide((story, color) -> story.subscribe = color));
        toggle("hushfacebook_hide_story_follow", StorySketches.hide((story, color) -> story.follow = color));
        toggle("hushfacebook_hide_story_reply_bar", StorySketches.hide((story, color) -> story.reply = color));
        toggle("hushfacebook_story_progress_bar", StorySketches.show((story, color) -> story.bottomBar = color));
        toggle("hushfacebook_story_flat_slide", StorySketches::flatSlide);
        toggle("hushfacebook_show_story_time", StorySketches.show((story, color) -> story.time = color));
        toggle("hushfacebook_hide_feed_story_rings", StorySketches::feedStoryRings);
        toggle("hushfacebook_hide_comment_story_rings", StorySketches::commentStoryRings);
        toggle("hushfacebook_hide_profile_story_rings", FeedSketches::profileStoryRings);
        toggle("hushfacebook_story_seek_bar", StorySketches.show((story, color) -> story.seek = color));
        toggle("hushfacebook_story_seek_bar_fade", StorySketches::seekBarFade);
        toggle("hushfacebook_story_seek_bar_times", StorySketches.show((story, color) -> {
            story.seek = story.name;
            story.seekTimes = color;
        }));
        toggle("hushfacebook_pinch_to_zoom_dim", StorySketches::pinchDim);
        // Comments.
        toggle("hushfacebook_hide_meta_ai_summaries", FeedSketches.hideInComments((comments, color) -> comments.summary = color));
        toggle("hushfacebook_hide_comment_reaction_preview", FeedSketches.hideInComments((comments, color) -> comments.faces = color));
        toggle("hushfacebook_hide_comment_reaction_counts", FeedSketches.hideInComments((comments, color) -> comments.count = color));
        toggle("hushfacebook_hide_comment_profile_pictures", FeedSketches.hideInComments((comments, color) -> comments.photo = color));
        choice("hushfacebook_comment_picture_size", FeedSketches::commentPictureSize, () -> dp(24), () -> dp(48));
        choice("hushfacebook_fold_comments", FeedSketches::foldComments, Sketches::facebooks, () -> lines(1));
        toggle("hushfacebook_hide_comment_gif_sticker_buttons",
                FeedSketches.hideInComments((comments, color) -> comments.gifButtons = color));
        toggle("hushfacebook_hide_comment_emoji_row", FeedSketches.hideInComments((comments, color) -> comments.emojiRow = color));
        toggle("hushfacebook_hide_comment_box_line", FeedSketches.hideInComments((comments, color) -> comments.boxLine = color));
        toggle("hushfacebook_hide_comment_box", FeedSketches.hideInComments((comments, color) -> comments.box = color));
        toggle("hushfacebook_hide_video_comment_composer", FeedSketches.hideInComments((comments, color) -> comments.box = color));
        toggle("hushfacebook_hide_live_comment_bar", Sketches::liveCommentBar);
        toggle("hushfacebook_hide_replies_button", FeedSketches.hideInComments((comments, color) -> comments.replies = color));
        toggle("hushfacebook_hide_comment_downvote_button",
                FeedSketches.hideInComments((comments, color) -> comments.downvote = color));
        toggle("hushfacebook_hide_comment_like_button", FeedSketches.hideInComments((comments, color) -> comments.like = color));
        toggle("hushfacebook_hide_comment_reply_button", FeedSketches.hideInComments((comments, color) -> comments.reply = color));
        toggle("hushfacebook_hide_commenter_badges", FeedSketches.hideInComments((comments, color) -> comments.badge = color));
        toggle("hushfacebook_comment_block_button", FeedSketches::commentBlockButton);
        toggle("hushfacebook_reactor_block_button", FeedSketches::reactorBlockButton);
        toggle("hushfacebook_hide_incoming_comment_typing", FeedSketches.hideInComments((comments, color) -> comments.typing = color));
        toggle("hushfacebook_hide_new_comments_pill", FeedSketches.hideInComments((comments, color) -> comments.newPill = color));
        toggle("hushfacebook_show_every_comment_reaction", FeedSketches::everyCommentReaction);
        toggle("hushfacebook_search_comments", FeedSketches.showInComments((comments, color) -> comments.search = color));
        choice("hushfacebook_comments_height", FeedSketches::commentsHeight,
                () -> L10n.t("Facebook's height"), () -> L10n.t("Full height"));
        toggle("hushfacebook_view_only_comments", FeedSketches::viewOnlyComments);
        // Reels: the top, the buttons down the side and the lines at the bottom.
        toggle("hushfacebook_hide_reel_chips", ReelSketches.hide((reel, color) -> reel.chips = color));
        toggle("hushfacebook_hide_reel_search_pill", ReelSketches.hide((reel, color) -> reel.searchPill = color));
        toggle("hushfacebook_hide_reels_tab_title", ReelSketches.hide((reel, color) -> reel.title = color));
        toggle("hushfacebook_hide_viewer_back_button", ReelSketches.hide((reel, color) -> reel.back = color));
        toggle("hushfacebook_hide_viewer_top_buttons", ReelSketches.hide((reel, color) -> reel.topButtons = color));
        toggle("hushfacebook_reels_minutes", ReelSketches.show((reel, color) -> reel.minutes = color));
        toggle("hushfacebook_reel_cast_button", ReelSketches.show((reel, color) -> reel.cast = color));
        toggle("hushfacebook_hide_reel_sound_button", ReelSketches.hide((reel, color) -> reel.sound = color));
        toggle("hushfacebook_reel_speaker_above_menu", ReelSketches::speakerAboveMenu);
        toggle("hushfacebook_hide_reel_counts", ReelSketches.hide((reel, color) -> reel.counts = color));
        toggle("hushfacebook_hide_reel_like_button", ReelSketches.hide((reel, color) -> reel.like = color));
        toggle("hushfacebook_hide_reel_comment_button", ReelSketches.hide((reel, color) -> reel.comment = color));
        toggle("hushfacebook_show_reel_comment_button", ReelSketches.show((reel, color) -> reel.comment = color));
        toggle("hushfacebook_hide_reel_repost_button", ReelSketches.hide((reel, color) -> reel.repost = color));
        toggle("hushfacebook_hide_reel_share_button", ReelSketches.hide((reel, color) -> reel.share = color));
        toggle("hushfacebook_hide_reel_save_button", ReelSketches.hide((reel, color) -> reel.save = color));
        toggle("hushfacebook_hide_reel_whatsapp_button", ReelSketches.hide((reel, color) -> reel.whatsapp = color));
        toggle("hushfacebook_show_reel_download_button", ReelSketches.show((reel, color) -> reel.download = color));
        toggle("hushfacebook_reel_clean_button", ReelSketches.show((reel, color) -> reel.clean = color));
        toggle("hushfacebook_reel_clean_mode", ReelSketches::cleanMode);
        toggle("hushfacebook_reel_clean_exit_faint", ReelSketches::cleanExitFaint);
        toggle("hushfacebook_hide_video_button_circles", ReelSketches::buttonCircles);
        toggle("hushfacebook_long_video_buttons", ReelSketches::longVideoButtons);
        toggle("hushfacebook_hide_reel_follow_button", ReelSketches.hide((reel, color) -> reel.follow = color));
        toggle("hushfacebook_hide_video_subscribe_button", ReelSketches.hide((reel, color) -> reel.subscribe = color));
        toggle("hushfacebook_hide_reel_social_footer", ReelSketches.hide((reel, color) -> reel.social = color));
        toggle("hushfacebook_show_reel_post_date", ReelSketches.show((reel, color) -> reel.date = color));
        toggle("hushfacebook_reel_post_date_after_caption", ReelSketches::dateAfterCaption);
        toggle("hushfacebook_hide_reel_new_for_you", ReelSketches.hide((reel, color) -> reel.newForYou = color));
        toggle("hushfacebook_hide_reel_audio_line", ReelSketches.hide((reel, color) -> reel.audio = color));
        toggle("hushfacebook_hide_reel_ai_label", ReelSketches.hide((reel, color) -> reel.aiLabel = color));
        toggle("hushfacebook_hide_reel_support_label", ReelSketches.hide((reel, color) -> reel.support = color));
        toggle("hushfacebook_hide_reel_hashtags", ReelSketches.hide((reel, color) -> reel.hashtags = color));
        toggle("hushfacebook_hide_slow_connection_message", ReelSketches.hide((reel, color) -> reel.slow = color));
        toggle("hushfacebook_hide_up_next", ReelSketches.hide((reel, color) -> reel.upNext = color));
        toggle("hushfacebook_hide_reel_fullscreen_pill", ReelSketches.hide((reel, color) -> reel.fullScreen = color));
        toggle("hushfacebook_hide_skip_seconds", ReelSketches.hide((reel, color) -> reel.skip = color));
        toggle("hushfacebook_hide_2x_lock_hint", ReelSketches.hide((reel, color) -> reel.lockHint = color));
        toggle("hushfacebook_hide_2x_popups", ReelSketches.hide((reel, color) -> reel.popup = color));
        // Reels: how a reel fills the screen and how its words look.
        choice("hushfacebook_reels_text_size", ReelSketches::textSize, Sketches::facebooks, () -> percent(130));
        toggle("hushfacebook_burn_in_guard", ReelSketches::burnIn);
        choice("hushfacebook_burn_in_level", ReelSketches::burnIn, () -> percent(100), () -> percent(30));
        toggle("hushfacebook_gray_reels", ReelSketches::grayReels);
        toggle("hushfacebook_fill_reels", ReelSketches::fillReels);
        toggle("hushfacebook_fill_every_reel", ReelSketches::fillReels);
        toggle("hushfacebook_hide_reel_profile_pictures", ReelSketches.hide((reel, color) -> reel.avatar = color));
        toggle("hushfacebook_square_reel_profile_pictures", ReelSketches::squarePictures);
        choice("hushfacebook_reel_picture_size", ReelSketches::pictureSize, () -> dp(20), () -> dp(48));
        toggle("hushfacebook_show_full_reel_captions", ReelSketches::fullCaptions);
        choice("hushfacebook_fold_reel_captions", ReelSketches::foldCaptions, Sketches::facebooks, () -> lines(1));
        toggle("hushfacebook_show_full_reel_names", ReelSketches::fullNames);
        toggle("hushfacebook_dim_open_reel_captions", ReelSketches::dimOpenCaptions);
        toggle("hushfacebook_dim_folded_reel_captions", ReelSketches::dimFoldedCaptions);
        toggle("hushfacebook_dim_reel_names", ReelSketches::dimNames);
        toggle("hushfacebook_soft_text_boxes", ReelSketches::softBoxes);
        choice("hushfacebook_text_box_darkness", ReelSketches::boxDarkness, () -> percent(25), () -> percent(80));
        toggle("hushfacebook_profile_reels_sort_buttons", ReelSketches::profileSortButtons);
        toggle("hushfacebook_saved_collections_az", ReelSketches::collections);
        toggle("hushfacebook_keep_progress_bar", ReelSketches::keepProgressBar);
        toggle("hushfacebook_keep_progress_bar_time", ReelSketches::keepProgressBarTime);
        toggle("hushfacebook_keep_reel_overlay", ReelSketches::keepOverlay);
        // Feed videos.
        toggle("hushfacebook_hide_feed_video_buttons", ReelSketches.hideOnVideo((video, color) -> video.buttons = color));
        toggle("hushfacebook_hide_video_skip_buttons", ReelSketches.hideOnVideo((video, color) -> video.skip = color));
        toggle("hushfacebook_video_speaker_above_play", ReelSketches::speakerAbovePlay);
        toggle("hushfacebook_dim_feed_video_names", Sketches::dimFeedVideoNames);
        toggle("hushfacebook_uncropped_feed_reels", ReelSketches::uncroppedFeedReels);
        toggle("hushfacebook_inline_feed_video_controls", ReelSketches.showOnVideo((video, color) -> video.controls = color));
        toggle("hushfacebook_feed_video_full_player_button", ReelSketches.showOnVideo((video, color) -> video.fullPlayer = color));
        toggle("hushfacebook_feed_video_full_player_corner", ReelSketches::fullPlayerCorner);
        toggle("hushfacebook_feed_video_skip_buttons", ReelSketches.showOnVideo((video, color) -> video.skip = color));
        toggle("hushfacebook_feed_video_tap_shows_pause", ReelSketches.showOnVideo((video, color) -> video.pause = color));
        toggle("hushfacebook_feed_video_speed_button", ReelSketches.showOnVideo((video, color) -> video.speed = color));
        toggle("hushfacebook_feed_video_cast_button", ReelSketches.showOnVideo((video, color) -> video.cast = color));
        toggle("hushfacebook_pip_button", ReelSketches.showOnVideo((video, color) -> video.pip = color));
        toggle("hushfacebook_background_play_button", ReelSketches.showOnVideo((video, color) -> video.background = color));
        toggle("hushfacebook_feed_video_seek_bar", ReelSketches.showOnVideo((video, color) -> video.seek = color));
        toggle("hushfacebook_feed_video_seek_bar_fade", ReelSketches::seekBarFade);
        toggle("hushfacebook_feed_video_seek_bar_lower", ReelSketches::seekBarLower);
        toggle("hushfacebook_feed_video_seek_bar_edge", ReelSketches::seekBarEdge);
        toggle("hushfacebook_feed_video_seek_bar_thin", ReelSketches::seekBarThin);
        toggle("hushfacebook_feed_video_seek_bar_times", ReelSketches.showOnVideo((video, color) -> {
            video.seek = video.name;
            video.times = color;
        }));
        toggle("hushfacebook_feed_video_seek_bar_length", ReelSketches::seekBarLength);
        toggle("hushfacebook_feed_video_seek_bar_times_together", ReelSketches::seekBarTimesTogether);
        toggle("hushfacebook_center_full_screen_videos", ReelSketches::centerFullScreen);
        // Chats, the menu, search and Marketplace.
        toggle("hushfacebook_hide_chat_notes_tray", FeedSketches::chatNotesTray);
        toggle("hushfacebook_hide_chat_meta_ai_button", FeedSketches::chatMetaAiButton);
        choice("hushfacebook_chat_background_color", FeedSketches::chatBackground, Sketches::facebooks, Sketches::custom);
        toggle("hushfacebook_saved_shortcut", FeedSketches.menuTile(1));
        toggle("hushfacebook_watch_history_shortcut", FeedSketches.menuTile(3));
        toggle("hushfacebook_likes_shortcut", FeedSketches.menuTile(5));
        toggle("hushfacebook_recently_watched_menu_row", FeedSketches.menuRow(1));
        toggle("hushfacebook_settings_menu_row", FeedSketches.menuRow(3));
        choice("hushfacebook_menu_tiles_shown", FeedSketches::menuTilesShown, Sketches::facebooks, () -> number(8));
        toggle("hushfacebook_search_date_range", FeedSketches::searchDateRange);
        toggle("hushfacebook_search_posts_tab", FeedSketches.searchTab(false));
        toggle("hushfacebook_search_videos_tab", FeedSketches.searchTab(false));
        toggle("hushfacebook_hide_meta_ai_search_tab", FeedSketches.searchTab(true));
        toggle("hushfacebook_search_saved_button", FeedSketches::searchSavedButton);
        toggle("hushfacebook_marketplace_filters_button", FeedSketches::marketplaceFilters);
        toggle("hushfacebook_marketplace_listing_date", FeedSketches::listingDate);
        toggle("hushfacebook_hide_marketplace_feed", FeedSketches::marketplaceFeed);
        toggle("hushfacebook_show_seller_view_profile", FeedSketches::sellerViewProfile);
        toggle("hushfacebook_remove_listing_gap", FeedSketches::listingGap);
        toggle("hushfacebook_hide_blocked_list_pictures", FeedSketches::blockedListPictures);
        toggle("hushfacebook_blocked_list_count", FeedSketches::blockedListCount);
        toggle("hushfacebook_black_around_photos", FeedSketches::photoBackground);
        toggle("hushfacebook_copy_text_lens", FeedSketches::copyText);
    }

    private Sketches() {
    }

    private static void toggle(String key, Drawer drawer) {
        BY_KEY.put(key, new Sketch(drawer, null, null));
    }

    private static void choice(String key, Drawer drawer, Supplier<CharSequence> first, Supplier<CharSequence> second) {
        BY_KEY.put(key, new Sketch(drawer, first, second));
    }

    /** [key]'s sketch, or null for a row without one. */
    @Nullable
    public static Sketch of(@Nullable String key) {
        return key == null ? null : BY_KEY.get(key);
    }

    /** Every key with a sketch, in the table's order. */
    public static Set<String> keys() {
        return Collections.unmodifiableSet(BY_KEY.keySet());
    }

    /** [value] percent, written the way the language writes a percentage. */
    static CharSequence percent(int value) {
        return NumberFormat.getPercentInstance(L10n.locale()).format(value / 100.0);
    }

    /** [value] in the language's digits. */
    static CharSequence number(int value) {
        return NumberFormat.getIntegerInstance(L10n.locale()).format(value);
    }

    /** A size of [value] dp, as the size rows take it. */
    static CharSequence dp(int value) {
        return number(value) + " dp";
    }

    /** [count] lines, as the fold rows name them. */
    static CharSequence lines(int count) {
        return L10n.quantity(count, "%1$d line", "%1$d lines", count);
    }

    /** What a row's first choice is called when it leaves the look to Facebook. */
    static CharSequence facebooks() {
        return L10n.t("Facebook's choice");
    }

    /** What a color row's other end is called. */
    static CharSequence custom() {
        return L10n.t("Custom color");
    }

    // Tabs and navigation.

    /** Home's tab bar at the top under the top bar, then at the bottom. */
    private static void tabBarPosition(Phone p, boolean on) {
        if (!on) {
            p.statusBar(false);
            p.topBar(STATUS);
            p.tabBar(STATUS + TOP_BAR, true);
            p.feed(STATUS + TOP_BAR + TAB_BAR + 2, HEIGHT);
            return;
        }
        p.homeTabsBelow();
        p.tabBar(HEIGHT - NAVIGATION - TAB_BAR, true);
    }

    /** Scrolled down, the bottom tab bar gone, then still there. */
    private static void tabBarScrolling(Phone p, boolean on) {
        p.statusBar(false);
        p.feed(STATUS, HEIGHT - NAVIGATION);
        if (on) p.tabBar(HEIGHT - NAVIGATION - TAB_BAR, true);
        else p.rect(0, HEIGHT - NAVIGATION - 1, WIDTH, HEIGHT - NAVIGATION, 0, p.accent);
        p.navigationBar(false);
    }

    /** The bottom tab bar with a line along its top, then without it. */
    private static void tabBarLine(Phone p, boolean on) {
        p.homeTabsBelow();
        if (!on) p.rect(0, HEIGHT - NAVIGATION - TAB_BAR, WIDTH, HEIGHT - NAVIGATION - TAB_BAR + 1.2f, 0, p.accent);
    }

    /** A group's page without the tab bar, then with it along the bottom. */
    private static void tabBarInGroups(Phone p, boolean on) {
        p.statusBar(false);
        p.circle(6, STATUS + 5, 2, p.line);
        p.rect(0, STATUS + 10, WIDTH, STATUS + 40, 0, p.block);
        p.rect(5, STATUS + 44, 50, STATUS + 48, 2, p.line);
        p.text(5, STATUS + 53, 30, p.block);
        float bottom = on ? HEIGHT - NAVIGATION - TAB_BAR : HEIGHT;
        p.feed(STATUS + 60, bottom);
        if (on) p.tabBar(bottom, true);
        p.navigationBar(false);
    }

    /** Search as a button in the top bar, then as a tab before the last one. */
    private static void searchTab(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS, p.line, p.line, on ? 0 : p.accent, p.line);
        float top = STATUS + TOP_BAR;
        p.rect(0, top, WIDTH, top + TAB_BAR, 0, p.bar);
        int[] tabs = on ? new int[]{0, 1, 2, 3, 4, Phone.SEARCH, 5} : Phone.ALL_TABS;
        p.tabs(0, WIDTH, top + TAB_BAR / 2f, tabs, p.line, Phone.SEARCH, p.accent);
        p.feed(top + TAB_BAR + 2, HEIGHT);
    }

    /** Scrolled down, the top bar slid away, then still there. */
    private static void keepTopBar(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS;
        if (on) {
            p.rect(0, top, WIDTH, top + TOP_BAR, 0, p.soft);
            p.topBar(top, p.accent, p.accent, p.accent, p.accent);
            top += TOP_BAR;
        }
        p.tabBar(top, false);
        p.feed(top + TAB_BAR, HEIGHT);
    }

    /** The whole top bar in the accent, then gone, with the tabs and the feed moving up into its place. */
    private static void hideTopBar(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS;
        if (!on) {
            p.topBar(top, p.accent, p.accent, p.accent, p.accent);
            top += TOP_BAR;
        }
        p.tabBar(top, false);
        p.feed(top + TAB_BAR + 2, HEIGHT);
    }

    /** One part of the top bar in the accent, then gone: the wordmark, Create, Search or Messenger. */
    private static Drawer topBarPart(int part) {
        return (p, on) -> {
            int[] colors = {p.line, p.line, p.line, p.line};
            colors[part] = on ? 0 : p.accent;
            p.statusBar(false);
            p.topBar(STATUS, colors[0], colors[1], colors[2], colors[3]);
            p.tabBar(STATUS + TOP_BAR, false);
            p.feed(STATUS + TOP_BAR + TAB_BAR + 2, HEIGHT);
        };
    }

    /** The count on the Messenger button, then the button alone. */
    private static void messengerCount(Phone p, boolean on) {
        p.home(HEIGHT);
        if (!on) p.badge(79, STATUS + 3, p.accent);
    }

    /**
     * The tab bar with [tab] in the accent, then without it. A tab of Facebook's six is one of them; any other
     * joins them before Menu, drawn as its icon where Facebook has one, else a plain dot.
     */
    private static Drawer hideTab(int tab) {
        return (p, on) -> {
            p.statusBar(false);
            p.topBar(STATUS);
            List<Integer> tabs = new ArrayList<>();
            for (int each : Phone.ALL_TABS) if (!(on && each == tab)) tabs.add(each);
            boolean own = tab >= 0 && tab < Phone.ALL_TABS.length;
            if (!own && !on) tabs.add(tabs.size() - 1, tab);
            float top = STATUS + TOP_BAR;
            p.rect(0, top, WIDTH, top + TAB_BAR, 0, p.bar);
            float slot = WIDTH / tabs.size();
            for (int at = 0; at < tabs.size(); at++) {
                int each = tabs.get(at);
                int color = each == tab ? p.accent : p.line;
                float center = slot * (at + 0.5f);
                if (each < 0) p.circle(center, top + TAB_BAR / 2f, 1.8f, color);
                else p.tab(each, center, top + TAB_BAR / 2f, color);
            }
            p.feed(top + TAB_BAR + 2, HEIGHT);
        };
    }

    /**
     * A red count on [tab] drawn in the accent, then the tab without it; a small dot instead of a count when not
     * [count]. Groups and the other tabs join Facebook's six.
     */
    private static Drawer hideBadge(int tab, boolean count) {
        return (p, on) -> {
            p.statusBar(false);
            p.topBar(STATUS);
            int[] tabs = {Phone.HOME, Phone.VIDEO, Phone.FRIENDS, Phone.GROUPS, Phone.MARKETPLACE, Phone.NOTIFICATIONS,
                    Phone.MENU};
            float top = STATUS + TOP_BAR;
            p.rect(0, top, WIDTH, top + TAB_BAR, 0, p.bar);
            p.tabs(0, WIDTH, top + TAB_BAR / 2f, tabs, p.line, -1, 0);
            p.feed(top + TAB_BAR + 2, HEIGHT);
            if (on) return;
            float slot = WIDTH / tabs.length;
            for (int at = 0; at < tabs.length; at++) {
                boolean marked = tab < 0 ? at == 1 || at == 4 : tabs[at] == tab;
                if (!marked) continue;
                float centerX = slot * (at + 0.5f) + 3;
                if (count) p.rect(centerX - 2, top + 1, centerX + 3, top + 5, 2, p.accent);
                else p.circle(centerX, top + 2.5f, 1.2f, p.accent);
            }
        };
    }

    /** Facebook's icon on the home screen with its count, then without it. */
    private static void appIconCount(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.bar);
        p.statusBar(false);
        for (int row = 0; row < 5; row++) {
            for (int column = 0; column < 4; column++) {
                float centerX = 12 + column * 20;
                float centerY = 24 + row * 24;
                boolean facebook = row == 1 && column == 1;
                p.rect(centerX - 6, centerY - 6, centerX + 6, centerY + 6, 4, facebook ? Phone.FACEBOOK_BLUE : p.block);
                p.text(centerX - 5, centerY + 10, 10, p.line);
                if (facebook && !on) p.circle(centerX + 6, centerY - 6, 3, p.accent);
            }
        }
        p.navigationBar(false);
    }

    /** A live video with its comment bar along the bottom, then without it. */
    private static void liveCommentBar(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.block);
        p.statusBar(false);
        p.rect(4, STATUS + 3, 16, STATUS + 8, 1.5f, Phone.FACEBOOK_RED);
        for (float row = 96; row < 132; row += 9) {
            p.circle(7, row, 2.4f, p.bar);
            p.text(12, row, 34, p.line);
        }
        if (!on) {
            p.outline(4, HEIGHT - NAVIGATION - 13, 64, HEIGHT - NAVIGATION - 4, 4.5f, 0.9f, p.accent);
            p.circle(72, HEIGHT - NAVIGATION - 8.5f, 2.4f, p.accent);
            p.circle(79, HEIGHT - NAVIGATION - 8.5f, 2.4f, p.accent);
        }
        p.navigationBar(false);
    }

    /** A feed video's name bright, then dimmed. */
    private static void dimFeedVideoNames(Phone p, boolean on) {
        ReelSketches.Video video = new ReelSketches.Video(p);
        video.name = on ? p.soft : p.accent;
        ReelSketches.video(p, video);
    }
}
