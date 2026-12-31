/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import app.morphe.extension.facebook.feed.ReactionFaceSize;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.media.VideoStarts;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.GmsCore;
import app.morphe.extension.facebook.misc.ViewerAccount;
import app.morphe.extension.facebook.notifications.PushDiagnostics;
import app.morphe.extension.facebook.reels.BurnInGuard;
import app.morphe.extension.facebook.reels.BurnInMode;
import app.morphe.extension.facebook.reels.ReelLikes;
import app.morphe.extension.facebook.theme.MaterialYouTheme;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Every patch in this source, and what Pause does to it.
 *
 * <p>Pause and safe mode work through the switches: while either is on, every feature switch
 * answers off and the hook behind it takes Facebook's own path. The hook's code is still there,
 * only its answer changes, and Debug logging keeps its saved value. An edit made when you patched
 * has no switch to ask: a neutered method or a disabled manifest component stays in until you
 * patch again. The reel sidebar's Download button and the story menu's Save item were edits like
 * that until each asked its switch before it goes in, and the video menu's item asks its own the
 * same way. Some patches are both, so each one says which of its parts stay.
 *
 * <p>The settings screen and the diagnostic report read this list, so they can't disagree about
 * it. A family is found in this build by the name of its {@link SettingsStatus} method, the same
 * name the patch uses to switch that method on.
 */
public enum PatchFamily {
    SPONSORED_POSTS(FamilyNames.SPONSORED_POSTS, "sponsoredPosts", null,
            Settings.HIDE_SPONSORED_POSTS, Settings.HIDE_PROMOTED_POSTS),
    SUGGESTED_POSTS(FamilyNames.SUGGESTED_POSTS, "suggestedPosts", null,
            Settings.HIDE_SUGGESTED_POSTS, Settings.HIDE_SUGGESTED_FOR_YOU, Settings.HIDE_PEOPLE_YOU_MAY_KNOW,
            Settings.HIDE_SUGGESTED_GROUPS, Settings.HIDE_GROUPS_DISCOVER, Settings.HIDE_GROUPS_DISCOVER_BUTTON,
            Settings.HIDE_GROUP_POSTS_NOT_JOINED, Settings.HIDE_GROUP_POSTS,
            Settings.HIDE_STORIES_YOU_MIGHT_LIKE,
            Settings.HIDE_FEED_MEMORIES, Settings.HIDE_FEED_FRIEND_REQUESTS, Settings.HIDE_FRIENDS_LOCATIONS,
            Settings.HIDE_NOTIFICATION_POST_FOOTER, Settings.HIDE_FIND_FRIENDS_CARD, Settings.HIDE_SEARCH_FOR_YOU,
            Settings.HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW, Settings.HIDE_SEARCH_REELS, Settings.HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW,
            Settings.HIDE_RELATED_POSTS),
    STORIES_TRAY(FamilyNames.STORIES_TRAY, "storiesTray", null,
            Settings.HIDE_TOP_STORIES_TRAY, Settings.HIDE_STORIES_BETWEEN_POSTS, Settings.HIDE_HOME_COMPOSER),
    FEED_REELS(FamilyNames.FEED_REELS, "feedReels", null,
            Settings.HIDE_FEED_REELS, Settings.HIDE_REELS_ROW_TITLE),
    RETURN_REFRESH(FamilyNames.RETURN_REFRESH, "returnRefresh", null,
            Settings.BLOCK_RETURN_REFRESH, Settings.RETURN_REFRESH_NO_LIMIT, Settings.BACK_KEEPS_HOME,
            Settings.HIDE_BACK_REMINDER, Settings.BACK_LEAVES_FACEBOOK),
    AI_DETECTED_POSTS(FamilyNames.AI_DETECTED_POSTS, "aiDetectedPosts", null,
            Settings.HIDE_AI_DETECTED_POSTS, Settings.HIDE_AI_LABELLED_POSTS, Settings.AI_POSTS_ON_FEED,
            Settings.AI_POSTS_IN_GROUPS, Settings.AI_POSTS_ON_TIMELINES, Settings.AI_POSTS_IN_SEARCH,
            Settings.HIDE_AI_DETECTED_REELS,
            Settings.HIDE_META_AI_FEED_UNITS, Settings.HIDE_AI_CHARACTER_POSTS),
    POST_WORDS(FamilyNames.POST_WORDS, "postWords", null,
            Settings.HIDE_POSTS_WITH_WORDS, Settings.POST_WORDS_WHOLE_WORDS, Settings.POST_WORDS_IN_PICTURES,
            Settings.POST_WORDS_ON_FEED,
            Settings.POST_WORDS_ON_REELS, Settings.POST_WORDS_IN_GROUPS, Settings.POST_WORDS_ON_TIMELINES,
            Settings.POST_WORDS_IN_SEARCH, Settings.HIDE_POSTS_FROM_SOURCES, Settings.SOURCES_IN_GROUPS,
            Settings.HIDE_PHOTO_POSTS, Settings.HIDE_VIDEO_POSTS, Settings.HIDE_LINK_POSTS,
            Settings.LINK_POSTS_ON_FEED, Settings.LINK_POSTS_ON_REELS, Settings.LINK_POSTS_IN_GROUPS,
            Settings.LINK_POSTS_ON_TIMELINES, Settings.LINK_POSTS_IN_SEARCH, Settings.HIDE_BACKGROUND_POSTS, Settings.HIDE_REPOSTS, Settings.HIDE_PAGE_POSTS,
            Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS, Settings.ONLY_FRIENDS_POSTS, Settings.HIDE_OTHER_LANGUAGES),
    POST_PROMPTS(FamilyNames.POST_PROMPTS, "postPrompts", null,
            Settings.HIDE_POST_PROMPTS, Settings.HIDE_POST_FOLLOW_LINK, Settings.HIDE_POST_SUBSCRIBE_LINK,
            Settings.HIDE_POST_JOIN_BUTTON, Settings.HIDE_POST_X,
            Settings.HIDE_POST_COUNTS, Settings.SHORT_POST_COUNTS, Settings.SHORT_POST_COUNTS_WHOLE,
            Settings.HIDE_POST_REACTIONS, Settings.KEEP_REACTION_COUNT, Settings.HIDE_COMMENT_REACTIONS,
            Settings.HIDE_COMMENT_REACTION_COUNTS, Settings.REACTIONS_ON_LIKE_BUTTON, Settings.LIKE_FACE_WITHOUT_COUNT, Settings.HIDE_REACTION_BUBBLES, Settings.HIDE_REACTOR_NAMES,
            Settings.SHOW_POST_COMMENT_BUTTON),
    PROFILE_PICTURES(FamilyNames.PROFILE_PICTURES, "profilePictures", null,
            Settings.HIDE_FEED_PROFILE_PICTURES, Settings.HIDE_COMMENT_PROFILE_PICTURES,
            Settings.SQUARE_PROFILE_PICTURES, Settings.HIDE_REEL_PROFILE_PICTURES,
            Settings.SQUARE_REEL_PROFILE_PICTURES),
    SEEN_POSTS(FamilyNames.SEEN_POSTS, "seenPosts", null,
            Settings.HIDE_SEEN_POSTS, Settings.SEEN_POSTS_COME_BACK_ONCE, Settings.SEEN_POSTS_IN_REELS,
            Settings.SEEN_POSTS_SWIPED_REELS, Settings.BREAK_AFTER_POSTS),
    META_AI_QUESTIONS(FamilyNames.META_AI_QUESTIONS, "metaAiQuestions", null,
            Settings.HIDE_META_AI_QUESTIONS),
    POST_DATES(FamilyNames.POST_DATES, "postDates", null,
            Settings.KEEP_POST_DATES, Settings.HIDE_POST_SONGS, Settings.BOLD_POST_TIMES),
    FULL_POST_TEXT(FamilyNames.FULL_POST_TEXT, "fullPostText", null,
            Settings.SHOW_FULL_POST_TEXT, Settings.SHOW_FULL_REEL_CAPTIONS, Settings.DIM_OPEN_REEL_CAPTIONS,
            Settings.DIM_FOLDED_REEL_CAPTIONS, Settings.DIM_REEL_NAMES, Settings.DIM_FEED_VIDEO_NAMES,
            Settings.SHOW_FULL_NAMES, Settings.SHOW_FULL_REEL_NAMES, Settings.DIM_STORY_NAMES, Settings.SOFT_TEXT_BOXES, Settings.PLAIN_POST_TEXT),
    /** Set by its lists, posts, comments and reel captions, which start at Facebook's own fold (#497, #506). */
    FOLD_LONG_TEXT(FamilyNames.FOLD_LONG_TEXT, "foldLongText", Settings.FOLD_POST_TEXT),
    TRANSLATE_POSTS(FamilyNames.TRANSLATE_POSTS, "translatePosts", null,
            Settings.TRANSLATE_POST_LINK, Settings.TRANSLATE_POSTS_BY_THEMSELVES),
    WHO_SHARED(FamilyNames.WHO_SHARED, "whoShared", null,
            Settings.SEE_WHO_SHARED),
    PHOTO_CAROUSEL(FamilyNames.PHOTO_CAROUSEL, "photoCarousel", null,
            Settings.PHOTO_CAROUSEL, Settings.ROUNDED_FEED_MEDIA),
    SENSITIVE_COVERS(FamilyNames.SENSITIVE_COVERS, "sensitiveCovers", null,
            Settings.SKIP_SENSITIVE_COVERS),
    AUTO_TRANSLATION(FamilyNames.AUTO_TRANSLATION, "autoTranslation", null,
            Settings.TURN_OFF_AUTO_TRANSLATION, Settings.HIDE_SEE_TRANSLATION, Settings.TRANSLATE_EVERY_COMMENT),
    FEEDS_HEADER(FamilyNames.FEEDS_HEADER, "feedsHeader", null,
            Settings.HIDE_FEEDS_HEADER),
    SPONSORED_STORIES(FamilyNames.SPONSORED_STORIES, "sponsoredStories", null,
            Settings.HIDE_SPONSORED_STORIES),
    SUGGESTED_STORIES(FamilyNames.SUGGESTED_STORIES, "suggestedStories", null,
            Settings.HIDE_SUGGESTED_STORIES, Settings.HIDE_CONTACT_IMPORT_CARD, Settings.HIDE_STORY_PROMPTS,
            Settings.HIDE_CREATE_STORY, Settings.HIDE_PAGE_STORIES, Settings.HIDE_PEOPLE_STORIES,
            Settings.HIDE_SEEN_STORIES, Settings.SEEN_STORIES_LAST,
            Settings.KEEP_STORY_ORDER, Settings.KEEP_STORIES_PLACE,
            Settings.SHOW_ONLY_WATCHED_STORIES, Settings.HIDE_PASSED_STORIES, Settings.GRAY_WATCHED_STORIES),
    STORY_AUTO_ADVANCE(FamilyNames.STORY_AUTO_ADVANCE, "storyAutoAdvance", null,
            Settings.BLOCK_STORY_AUTO_ADVANCE, Settings.LOOP_STORIES),
    STORY_SEEN(FamilyNames.STORY_SEEN, "storySeen", null,
            Settings.VIEW_STORIES_ANONYMOUSLY, Settings.MARK_STORIES_SEEN),
    STORY_UPLOAD_HD(FamilyNames.STORY_UPLOAD_HD, "storyUploadHd", null,
            Settings.UPLOAD_STORIES_IN_HD, Settings.UPLOAD_STORY_PHOTOS_IN_HD),
    PHOTO_UPLOAD_HD(FamilyNames.PHOTO_UPLOAD_HD, "photoUploadHd", null,
            Settings.UPLOAD_PHOTOS_IN_HD),
    STORY_MUSIC_LENGTH(FamilyNames.STORY_MUSIC_LENGTH, "storyMusicLength", null,
            Settings.LONGER_STORY_MUSIC),
    STORIES_TRAY_CIRCLES(FamilyNames.STORIES_TRAY_CIRCLES, "storiesTrayCircles", null,
            Settings.STORIES_TRAY_CIRCLES),
    STORY_TAPS(FamilyNames.STORY_TAPS, "storyTaps", null,
            Settings.STORY_PLAY_BUTTON, Settings.STORY_DOUBLE_TAP),
    STORY_VIEWER_CLEANUP(FamilyNames.STORY_VIEWER_CLEANUP, "storyViewerCleanup", null,
            Settings.HIDE_STORY_CREDITS, Settings.HIDE_STORY_REPLY_SUGGESTIONS, Settings.HIDE_STORY_SUBSCRIBE,
            Settings.HIDE_STORY_FOLLOW, Settings.HIDE_STORY_REPLY_BAR, Settings.HIDE_STORY_UP_NEXT,
            Settings.HIDE_STORY_INTEREST_PROMPT,
            Settings.HIDE_STORY_CREATE_CARDS, Settings.STORY_PROGRESS_BAR, Settings.STORY_FLAT_SLIDE,
            Settings.SHOW_STORY_TIME),
    STORY_RINGS(FamilyNames.STORY_RINGS, "storyRings", null,
            Settings.HIDE_FEED_STORY_RINGS, Settings.HIDE_COMMENT_STORY_RINGS, Settings.HIDE_PROFILE_STORY_RINGS),
    PINCH_TO_ZOOM(FamilyNames.PINCH_TO_ZOOM, "pinchToZoom", null,
            Settings.PINCH_TO_ZOOM, Settings.PINCH_TO_ZOOM_KEEP, Settings.PINCH_TO_ZOOM_DOUBLE_TAP,
            Settings.PINCH_TO_ZOOM_DIM, Settings.PINCH_TO_ZOOM_LIVE, Settings.PINCH_TO_ZOOM_REELS,
            Settings.PINCH_TO_ZOOM_KEEP_REELS),
    SPONSORED_REELS(FamilyNames.SPONSORED_REELS, "sponsoredReels", "Part of the Reels ad blocking",
            Settings.HIDE_SPONSORED_REELS),
    SPONSORED_SEARCH(FamilyNames.SPONSORED_SEARCH, "sponsoredSearch", null,
            Settings.HIDE_SPONSORED_SEARCH_RESULTS),
    SPONSORED_PROFILE_POSTS(FamilyNames.SPONSORED_PROFILE_POSTS, "sponsoredProfilePosts", null,
            Settings.HIDE_SPONSORED_PROFILE_POSTS),
    PROFILE_NOTES(FamilyNames.PROFILE_NOTES, "profileNotes", null,
            Settings.HIDE_PROFILE_NOTES, Settings.HIDE_PROFILE_GIFTS, Settings.HIDE_PROFILE_MESSAGE,
            Settings.HIDE_PROFILE_ADD_FRIEND, Settings.HIDE_PROFILE_FOLLOW, Settings.HIDE_PROFILE_MENU_VERIFIED,
            Settings.HIDE_PROFILE_MENU_PROFESSIONAL),
    LOCAL_PROFILE_COUNTS(FamilyNames.LOCAL_PROFILE_COUNTS, "localProfileCounts", null,
            Settings.LOCAL_PROFILE_COUNTS, Settings.LOCAL_PROFILE_BADGE),
    FRIEND_LIST(FamilyNames.FRIEND_LIST, "friendList", null,
            Settings.FRIEND_LIST_WATCH),
    DELETE_OWN_POSTS(FamilyNames.DELETE_OWN_POSTS, "deleteOwnPosts", null,
            Settings.DELETE_OWN_POSTS, Settings.DELETE_OLD_POSTS),
    POST_ACTION_BUTTONS(FamilyNames.POST_ACTION_BUTTONS, "postActionButtons", null,
            Settings.POST_SAVE_BUTTON, Settings.POST_SAVE_COUNT, Settings.POST_DOWNLOAD_BUTTON, Settings.HIDE_POST_LIKE_BUTTON,
            Settings.HIDE_POST_COMMENT_BUTTON, Settings.HIDE_POST_REPOST_BUTTON, Settings.HIDE_POST_SHARE_BUTTON,
            Settings.HIDE_POST_SEND_BUTTON, Settings.HIDE_POST_STARS_BUTTON, Settings.HIDE_POST_SAVE_BUTTON,
            Settings.HIDE_POST_SEND_MESSAGE, Settings.IGNORE_POST_ROW_TAPS, Settings.POST_BUTTON_ICONS,
            Settings.POST_BUTTON_ICONS_ONLY),
    SPONSORED_MARKETPLACE(FamilyNames.SPONSORED_MARKETPLACE, "sponsoredMarketplace", null,
            Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS, Settings.MARKETPLACE_ADVANCED_SEARCH,
            Settings.MARKETPLACE_FILTERS_BUTTON, Settings.REMEMBER_MARKETPLACE_FILTERS,
            Settings.MARKETPLACE_LISTING_DATE, Settings.HIDE_MARKETPLACE_FEED,
            Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS, Settings.HIDE_EBAY_MARKETPLACE_LISTINGS,
            Settings.HIDE_MADE_UP_MARKETPLACE_PRICES, Settings.HIDE_FREE_MARKETPLACE_LISTINGS,
            Settings.MARKETPLACE_WORDS),
    GAME_ADS(FamilyNames.GAME_ADS, "gameAds", null,
            Settings.BLOCK_GAME_ADS, Settings.ANSWER_REWARDED_GAME_ADS),
    AFFILIATE_LINKS(FamilyNames.AFFILIATE_LINKS, "affiliateLinks", null,
            Settings.HIDE_AFFILIATE_LINKS, Settings.HIDE_COMMISSION_LABEL),
    REEL_DECLUTTER(FamilyNames.REEL_DECLUTTER, "reelDeclutter", null,
            Settings.HIDE_REEL_CHIPS, Settings.HIDE_REEL_FOLLOW_BUTTON, Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON,
            Settings.HIDE_REEL_SOCIAL_FOOTER, Settings.HIDE_REEL_THREADS_CARDS, Settings.HIDE_REEL_POST_CARDS,
            Settings.FOLLOWED_REELS_ONLY, Settings.HIDE_FEW_LIKE_REELS, Settings.HIDE_REEL_PHOTO_POSTS,
            Settings.REEL_CLEAN_MODE, Settings.REEL_CLEAN_BUTTON, Settings.REEL_CLEAN_EXIT_FAINT, Settings.PLAY_REELS_ONCE,
            Settings.ORIGINAL_AUDIO, Settings.HIDE_REEL_SEARCH_PILL, Settings.HIDE_VIEWER_TOP_BUTTONS, Settings.HIDE_REELS_TAB_TITLE,
            Settings.HIDE_VIEWER_BACK_BUTTON, Settings.BURN_IN_STAY_DIM, Settings.BURN_IN_TAP_BACK, Settings.BURN_IN_FADE,
            Settings.GRAY_REELS, Settings.REELS_MINUTES, Settings.HIDE_REEL_COUNTS,
            Settings.SHORT_REEL_COUNTS, Settings.SHORT_REEL_COUNTS_WHOLE, Settings.REEL_BUTTON_ROW, Settings.REEL_BUTTON_ACCENT,
            Settings.HIDE_REEL_SAVE_BUTTON, Settings.HIDE_REEL_WHATSAPP_BUTTON, Settings.HIDE_REEL_LIKE_BUTTON,
            Settings.HIDE_REEL_COMMENT_BUTTON, Settings.HIDE_REEL_REPOST_BUTTON, Settings.HIDE_REEL_SHARE_BUTTON,
            Settings.SHOW_REEL_COMMENT_BUTTON, Settings.LONG_VIDEO_BUTTONS,
            Settings.SHOW_REEL_POST_DATE, Settings.REEL_POST_DATE_AFTER_CAPTION, Settings.HIDE_REEL_NEW_FOR_YOU,
            Settings.HIDE_REEL_SOUND_BUTTON, Settings.REEL_SPEAKER_ABOVE_MENU, Settings.HIDE_REEL_AUDIO_LINE, Settings.HIDE_REEL_AI_LABEL,
            Settings.HIDE_REEL_SUPPORT_LABEL,
            Settings.HIDE_VIDEO_BUTTON_CIRCLES, Settings.HIDE_VIDEO_SKIP_BUTTONS, Settings.VIDEO_SPEAKER_ABOVE_PLAY,
            Settings.HIDE_REEL_HASHTAGS,
            Settings.HIDE_SLOW_CONNECTION_MESSAGE, Settings.HIDE_UP_NEXT, Settings.HIDE_REEL_FULLSCREEN_PILL, Settings.HIDE_FEED_VIDEO_BUTTONS,
            Settings.FEED_VIDEOS_ALONE, Settings.SHARED_REELS_ALONE, Settings.HIDE_SHARED_REEL_FRIEND_SHEET,
            Settings.WATCH_AGAIN_IN_PLACE,
            Settings.SAVED_VIDEOS_IN_PLAYER, Settings.SAVED_COLLECTIONS_AZ,
            Settings.SAVED_VIDEOS_IN_ORDER, Settings.SAVED_VIDEOS_STAY_ON_END,
            Settings.SAVED_POSTS_IN_ROW, Settings.SAVED_POSTS_SLIDE, Settings.FEED_REELS_ROW_IN_ORDER, Settings.SKIP_STILL_WATCHING,
            Settings.FILL_REELS, Settings.FILL_EVERY_REEL, Settings.REEL_AMBIENT, Settings.PINCH_HIDE_REEL_DETAILS, Settings.PLAY_FEED_REELS_WHOLE,
            Settings.UNCROPPED_FEED_REELS, Settings.REELS_BEHIND_TAB_BAR),
    REEL_PROMPTS(FamilyNames.REEL_PROMPTS, "reelPrompts", null,
            Settings.HIDE_REEL_PROMPTS),
    REEL_WATCH_HISTORY(FamilyNames.REEL_WATCH_HISTORY, "reelWatchHistory", null,
            Settings.DONT_SEND_REEL_WATCH_HISTORY, Settings.WATCH_LIVES_UNCOUNTED),
    NEWEST_REELS_FIRST(FamilyNames.NEWEST_REELS_FIRST, "newestReelsFirst", null,
            Settings.NEWEST_REELS_FIRST, Settings.PROFILE_REELS_MOST_VIEWED, Settings.PROFILE_REELS_SORT_BUTTONS),
    DOUBLE_TAP_LIKE(FamilyNames.DOUBLE_TAP_LIKE, "doubleTapLike", null,
            Settings.TURN_OFF_DOUBLE_TAP_LIKE),
    ASK_BEFORE_LIKE(FamilyNames.ASK_BEFORE_LIKE, "askBeforeLike", null,
            Settings.ASK_BEFORE_LIKING_POSTS, Settings.ASK_BEFORE_LIKING_REELS, Settings.ASK_BEFORE_LIKING_COMMENTS,
            Settings.ASK_BEFORE_FOLLOWING_POSTS, Settings.ASK_BEFORE_FOLLOWING_REELS,
            Settings.ASK_BEFORE_FOLLOWING_PROFILES, Settings.ASK_BEFORE_REACTING_TO_STORIES),
    DOUBLE_TAP_SKIP(FamilyNames.DOUBLE_TAP_SKIP, "doubleTapSkip", null,
            Settings.DOUBLE_TAP_SKIP, Settings.HIDE_SKIP_SECONDS),
    TAP_SHOWS_CONTROLS(FamilyNames.TAP_SHOWS_CONTROLS, "tapShowsControls", null,
            Settings.TAP_SHOWS_CONTROLS),
    REEL_GESTURES(FamilyNames.REEL_GESTURES, "reelGestures", null,
            Settings.DOUBLE_TAP_OPENS_COMMENTS, Settings.LONG_PRESS_OPENS_COMMENTS, Settings.DOUBLE_TAP_FEED_COMMENTS,
            Settings.SELECT_POST_TEXT, Settings.SELECT_HELD_TEXT, Settings.HOLD_PHOTO_TO_REACT, Settings.HOLD_VIDEO_TO_REACT),
    KEEP_REEL_SPEED(FamilyNames.KEEP_REEL_SPEED, "keepReelSpeed", null,
            Settings.KEEP_REEL_SPEED, Settings.KEEP_VIDEO_SPEED, Settings.SLOWER_REEL_SPEEDS,
            Settings.FASTER_REEL_SPEEDS, Settings.SPEED_ON_REPLAYS, Settings.POST_MENU_SPEED,
            Settings.POST_MENU_SPEED_ON_TOP),
    REEL_HOLD(FamilyNames.HOLD_REEL_FOR_2X, "reelHold", null,
            Settings.HOLD_REEL_FOR_2X, Settings.HOLD_REEL_RIGHT_EDGE, Settings.HOLD_REEL_LOCK, Settings.HOLD_FEED_VIDEO_FOR_2X,
            Settings.HOLD_STORY_FOR_2X, Settings.HIDE_2X_LOCK_HINT, Settings.HIDE_2X_POPUPS),
    DEFAULT_COMMENT_ORDER(FamilyNames.DEFAULT_COMMENT_ORDER, "defaultCommentOrder", null,
            Settings.DEFAULT_COMMENT_ORDER, Settings.COMMENT_ORDER_IN_POST_MENU),
    META_AI_SUMMARIES(FamilyNames.META_AI_SUMMARIES, "metaAiSummaries", null,
            Settings.HIDE_META_AI_SUMMARIES),
    COMMENT_SHEET_OPTIONS(FamilyNames.COMMENT_SHEET_OPTIONS, "commentSheetOptions", null,
            Settings.LIKE_ONLY, Settings.VIEW_ONLY_COMMENTS, Settings.SKIP_HOLD_THAT_STOPS_SCROLL, Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS,
            Settings.PLAIN_COMMENT_EMOJI,
            Settings.HIDE_COMMENT_STICKERS, Settings.OPEN_REPLY_THREADS,
            Settings.LOAD_WHOLE_REPLY_THREADS, Settings.MISSING_REPLIES_ON_WEB, Settings.SHOW_HIDDEN_COMMENTS,
            Settings.HIDE_REPLIES_BUTTON,
            Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS,
            Settings.HIDE_SHOP_LINK_COMMENTS, Settings.HIDE_COMMENTS_WITH_WORDS,
            Settings.HIDE_INCOMING_COMMENT_TYPING, Settings.HIDE_NEW_COMMENTS_PILL, Settings.SHOW_EVERY_COMMENT_REACTION,
            Settings.HIDE_VIDEO_COMMENT_COMPOSER, Settings.HIDE_LIVE_COMMENT_BAR, Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES,
            Settings.HIDE_POST_COMMENT_PREVIEWS, Settings.HIDE_COMMENT_DOWNVOTE_BUTTON,
            Settings.HIDE_COMMENT_LIKE_BUTTON, Settings.HIDE_COMMENT_REPLY_BUTTON, Settings.HIDE_COMMENTER_BADGES,
            Settings.HIDE_COMMENT_EMOJI_ROW, Settings.HIDE_HELD_COMMENT_REACTIONS, Settings.HIDE_HELD_COMMENT_REPLY,
            Settings.HIDE_HELD_COMMENT_COPY, Settings.HIDE_HELD_COMMENT_REPORT, Settings.HIDE_HELD_COMMENT_HIDE,
            Settings.HIDE_HELD_COMMENT_SHARE, Settings.HIDE_HELD_COMMENT_EDIT_HISTORY,
            Settings.KEEP_COMMENT_KEYBOARD_CLOSED,
            Settings.KEEP_COMMENTS_CLOSED_ON_TEXT_TAP, Settings.HIDE_COMMENT_BOX_LINE,
            Settings.HIDE_COMMENT_BOX,
            Settings.COMMENT_BLOCK_BUTTON, Settings.REACTOR_BLOCK_BUTTON, Settings.HOLD_REACTOR_PICTURE, Settings.TAP_REACTOR_PICTURE,
            Settings.POST_MENU_BLOCK, Settings.FILTER_COMMENT_SEARCH),
    // Open comments at is a list, Facebook's height, full or half (#179); the rest are switches.
    FULL_HEIGHT_COMMENTS(FamilyNames.FULL_HEIGHT_COMMENTS, "fullHeightComments", Settings.COMMENTS_HEIGHT,
            new BooleanSetting[]{Settings.PAUSE_REELS_UNDER_COMMENTS, Settings.TAP_REELS_ABOVE_COMMENTS,
                    Settings.SEARCH_COMMENTS}),
    TAG_SUGGESTIONS(FamilyNames.TAG_SUGGESTIONS, "tagSuggestions", null,
            Settings.TAG_SUGGESTIONS_ONLY_AFTER_AT),
    TAP_TO_PLAY(FamilyNames.TAP_TO_PLAY, "tapToPlay", null,
            Settings.TAP_TO_PLAY, Settings.TAP_TO_PLAY_REELS_AFTER_FIRST, Settings.TAP_TO_PLAY_STORIES, Settings.TAP_TO_PLAY_SEARCH,
            Settings.KEEP_REELS_PLAYING_UNDER_MENU, Settings.INLINE_FEED_VIDEO_CONTROLS,
            Settings.FEED_VIDEO_CAST_BUTTON, Settings.FEED_VIDEO_SEEK_BAR, Settings.FEED_VIDEO_SEEK_BAR_FADE,
            Settings.FEED_VIDEO_SEEK_BAR_LOWER, Settings.FEED_VIDEO_SEEK_BAR_EDGE, Settings.FEED_VIDEO_SEEK_BAR_TIMES,
            Settings.FEED_VIDEO_SEEK_BAR_LENGTH, Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER, Settings.FEED_VIDEO_SEEK_BAR_THIN, Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG,
            Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS,
            Settings.FEED_VIDEO_FULL_PLAYER_BUTTON, Settings.FEED_VIDEO_FULL_PLAYER_CORNER,
            Settings.FEED_VIDEO_SKIP_BUTTONS, Settings.FEED_VIDEO_DOUBLE_TAP_SKIP, Settings.FEED_VIDEO_TAP_SHOWS_PAUSE,
            Settings.FEED_VIDEO_SPEED_BUTTON,
            Settings.CENTER_FULL_SCREEN_VIDEOS, Settings.STORY_SEEK_BAR, Settings.STORY_SEEK_BAR_FADE,
            Settings.STORY_SEEK_BAR_TIMES),
    RESUME_LONG_VIDEOS(FamilyNames.RESUME_LONG_VIDEOS, "resumeLongVideos", null,
            Settings.RESUME_LONG_VIDEOS, Settings.RECENTLY_WATCHED, Settings.RECENTLY_WATCHED_MENU_ROW,
            Settings.BREAK_AFTER_REELS, Settings.BREAK_REELS_LONGER),
    FRAME_STEP(FamilyNames.FRAME_STEP, "frameStep", null,
            Settings.FRAME_STEP),
    PLAYBACK_QUALITY(FamilyNames.PLAYBACK_QUALITY, "defaultPlaybackQuality", null,
            Settings.DEFAULT_PLAYBACK_QUALITY),
    PICTURE_IN_PICTURE(FamilyNames.PICTURE_IN_PICTURE, "pictureInPicture", null,
            Settings.PICTURE_IN_PICTURE, Settings.PICTURE_IN_PICTURE_FROM_MENU, Settings.PICTURE_IN_PICTURE_BUTTON,
            Settings.NEXT_REEL_IN_WINDOW),
    BACKGROUND_PLAY(FamilyNames.BACKGROUND_PLAY, "backgroundPlay", null,
            Settings.KEEP_PLAYING_IN_BACKGROUND, Settings.NEXT_REEL_IN_BACKGROUND, Settings.BACKGROUND_PLAY_BUTTON),
    HDR_BRIGHTNESS(FamilyNames.HDR_BRIGHTNESS, "turnOffHdrBrightness", null,
            Settings.TURN_OFF_HDR_BRIGHTNESS, Settings.PREFER_SDR_RENDITIONS, Settings.AV1_COLOR_RANGE,
            Settings.DRAW_VIDEOS_WITH_THE_SCREEN),
    SKIP_SILENCE(FamilyNames.SKIP_SILENCE, "skipSilentParts", null,
            Settings.SKIP_SILENT_PARTS),
    /** Set by its list, which starts at Facebook's choice (#526). */
    VIDEO_BUFFER(FamilyNames.VIDEO_BUFFER, "videoBuffer", Settings.VIDEO_BUFFER),
    AUDIO_DELAY(FamilyNames.AUDIO_DELAY, "audioDelay", null,
            Settings.AUDIO_DELAY),
    KEEP_FEED_VIDEOS_MUTED(FamilyNames.KEEP_FEED_VIDEOS_MUTED, "keepFeedVideosMuted", null,
            Settings.KEEP_FEED_VIDEOS_MUTED, Settings.MUTE_STORIES, Settings.RESTORE_FEED_SOUND),
    PROGRESS_BAR(FamilyNames.PROGRESS_BAR, "keepProgressBar", null,
            Settings.KEEP_PROGRESS_BAR, Settings.KEEP_PROGRESS_BAR_TIME, Settings.KEEP_PROGRESS_BAR_TIME_BESIDE,
            Settings.KEEP_REEL_OVERLAY, Settings.TAP_TO_SEEK),
    SYSTEM_FONT(FamilyNames.SYSTEM_FONT, "systemFont", null,
            Settings.USE_SYSTEM_FONT),
    SYSTEM_EMOJI(FamilyNames.SYSTEM_EMOJI, "systemEmoji", null,
            Settings.USE_SYSTEM_EMOJI),
    HAPTICS(FamilyNames.HAPTICS, "turnOffHaptics", null,
            Settings.TURN_OFF_HAPTICS),
    CARRIER_BANNERS(FamilyNames.CARRIER_BANNERS, "carrierBanners", null,
            Settings.HIDE_DATA_MODE_BANNER, Settings.HIDE_FREE_MODE_BANNER),
    SCREEN_TRANSITIONS(FamilyNames.SCREEN_TRANSITIONS, "turnOffScreenTransitions", null,
            Settings.TURN_OFF_SCREEN_TRANSITIONS, Settings.BLACK_AROUND_PHOTOS),
    // No switch: the typed text is the choice, and Pause makes it read blank, Facebook's wordmark.
    HEADER_TEXT(FamilyNames.HEADER_TEXT, "headerText", Settings.HEADER_TEXT),
    // A pause leaves the home screen icon as it was picked, like the one Morphe drew; App icon in
    // recent apps goes back to Facebook's logo.
    APP_ICON(FamilyNames.APP_ICON, "appIcon", FamilyNames.APP_ICON, Settings.APP_ICON_IN_RECENTS),
    EXTERNAL_BROWSER(FamilyNames.EXTERNAL_BROWSER, "externalBrowser", null,
            Settings.OPEN_LINKS_EXTERNALLY, Settings.HOLD_LINK_HISTORY),
    SANITIZE_SHARING_LINKS(FamilyNames.SANITIZE_SHARING_LINKS, "sanitizeSharingLinks", null,
            Settings.SANITIZE_SHARING_LINKS, Settings.SHARE_POST_OWN_LINK),
    UPDATE_PROMPTS(FamilyNames.UPDATE_PROMPTS, "updatePrompts", null,
            Settings.STOP_UPDATE_PROMPTS),
    STORY_DOWNLOAD(FamilyNames.STORY_DOWNLOAD, "storyDownload", null,
            Settings.DOWNLOAD_STORIES, Settings.SAVE_STORY_PHOTOS),
    REEL_DOWNLOAD(FamilyNames.REEL_DOWNLOAD, "reelDownload", null,
            Settings.DOWNLOAD_REELS, Settings.SHOW_REEL_DOWNLOAD_BUTTON, Settings.REEL_CAST_BUTTON,
            Settings.REEL_NOT_INTERESTED_BUTTON,
            Settings.COPY_REEL_CAPTION, Settings.QUEUE_REEL_SAVES),
    VIDEO_DOWNLOAD(FamilyNames.VIDEO_DOWNLOAD, "videoDownload", null,
            Settings.DOWNLOAD_VIDEOS, Settings.CLIPBOARD_DOWNLOAD, Settings.POST_MENU_DOWNLOAD_FIRST,
            Settings.OPEN_IN_ANOTHER_APP),
    PHOTO_DOWNLOAD(FamilyNames.PHOTO_DOWNLOAD, "photoDownload", null,
            Settings.DOWNLOAD_PHOTOS, Settings.POST_MENU_PHOTO_SAVE, Settings.POST_MENU_PHOTO_SEARCH,
            Settings.COPY_TEXT_LENS,
            Settings.MARKETPLACE_PHOTO_SAVE, Settings.COPY_FEED_PHOTOS, Settings.FULL_SIZE_PHOTOS),
    // Not a media download: it only picks the folder Facebook's own file download goes to, so it
    // reads none of DOWNLOAD_SWITCHES and stays out of DOWNLOADS.
    FILE_DOWNLOADS(FamilyNames.FILE_DOWNLOADS, "fileDownloads", null,
            Settings.SAVE_FILES_TO_DOWNLOADS),
    START_TAB(FamilyNames.START_TAB, "startTab", null,
            Settings.OPEN_ON_CHOSEN_TAB),
    FOLLOWING_HOME(FamilyNames.FOLLOWING_HOME, "followingHome", null,
            Settings.FOLLOWING_FEED_HOME),
    MARKETPLACE_ONLY(FamilyNames.MARKETPLACE_ONLY, "marketplaceOnly", null,
            Settings.MARKETPLACE_ONLY, Settings.EVENTS_ONLY, Settings.MARKETPLACE_QUIET_NOTIFICATIONS,
            Settings.MARKETPLACE_SKIP_FEED_PREFETCH),
    SELLER_VIEW_PROFILE(FamilyNames.SELLER_VIEW_PROFILE, "sellerViewProfile", null,
            Settings.SHOW_SELLER_VIEW_PROFILE),
    LISTING_GAP(FamilyNames.LISTING_GAP, "listingGap", null,
            Settings.REMOVE_LISTING_GAP),
    REELS_TAB(FamilyNames.REELS_TAB, "reelsTab", null,
            Settings.HIDE_REELS_TAB),
    REELS_TAB_DOT(FamilyNames.REELS_TAB_DOT, "reelsTabDot", null,
            Settings.HIDE_REELS_TAB_DOT),
    TAB_BADGES(FamilyNames.TAB_BADGES, "tabBadges", null,
            Settings.HIDE_HOME_TAB_BADGE, Settings.HIDE_FRIENDS_TAB_BADGE, Settings.HIDE_MARKETPLACE_TAB_BADGE,
            Settings.HIDE_NOTIFICATIONS_TAB_BADGE, Settings.HIDE_MENU_TAB_BADGE, Settings.HIDE_GROUPS_TAB_BADGE,
            Settings.HIDE_OTHER_TAB_BADGES, Settings.HIDE_TAB_SPARKLES, Settings.HIDE_APP_ICON_COUNT),
    HIDDEN_TABS(FamilyNames.HIDDEN_TABS, "hiddenTabs", null,
            Settings.HIDE_FEEDS_TAB, Settings.HIDE_FRIENDS_TAB, Settings.HIDE_MARKETPLACE_TAB, Settings.HIDE_GROUPS_TAB,
            Settings.HIDE_GAMING_TAB, Settings.HIDE_EVENTS_TAB, Settings.HIDE_DATING_TAB,
            Settings.HIDE_PROFESSIONAL_DASHBOARD_TAB, Settings.HIDE_SAVED_TAB, Settings.HIDE_AD_CENTER_TAB,
            Settings.HIDE_CREATE_TAB, Settings.HIDE_EXPLORE_TAB, Settings.HIDE_JOBS_TAB),
    BOTTOM_TAB_BAR(FamilyNames.BOTTOM_TAB_BAR, "bottomTabBar", null,
            Settings.BOTTOM_TAB_BAR, Settings.TOP_TAB_BAR, Settings.TAB_BAR_SCROLL_AWAY, Settings.KEEP_TAB_BAR,
            Settings.KEEP_TOP_BAR,
            Settings.PHONE_LAYOUT_ON_BIG_SCREENS, Settings.TABLET_LAYOUT_ON_BIG_SCREENS, Settings.TRANSLUCENT_BARS, Settings.FEED_BEHIND_STATUS_BAR,
            Settings.ROUNDED_TAB_BAR, Settings.GLASS_TAB_BAR, Settings.SLIDE_TAB_BAR,
            Settings.HIDE_STATUS_BAR, Settings.REELS_BELOW_CAMERA,
            Settings.CENTER_FEED_ON_BIG_SCREENS, Settings.LIGHT_REELS_TAB_BARS, Settings.LIGHT_TAB_BAR_IN_DARK_MODE,
            Settings.HIDE_REELS_TAB_BAR, Settings.HIDE_TAB_BAR_LINE,
            Settings.TAB_BAR_IN_GROUPS, Settings.PROFILE_TAB_ACTIVITY_LOG, Settings.HOME_TAB_SETTINGS, Settings.HOME_TAB_POST_AGE, Settings.HIDE_MESSENGER_BUTTON, Settings.HIDE_MESSENGER_COUNT, Settings.HIDE_FACEBOOK_LOGO, Settings.HIDE_TOP_BAR,
            Settings.HIDE_CREATE_BUTTON, Settings.HIDE_SEARCH_BUTTON, Settings.SEARCH_TAB, Settings.SEARCH_TAB_KEYBOARD_ON_TAP,
            Settings.SEARCH_TAB_CLASSIC_ICON, Settings.CLASSIC_TABS, Settings.CLASSIC_TABS_KEEP_PROFILE,
            Settings.SEARCH_WITH_PICTURE),
    FORCE_DARK_MODE(FamilyNames.FORCE_DARK_MODE, "forceDarkMode", null,
            Settings.FORCE_DARK_MODE, Settings.READABLE_PICKERS),
    MESSENGER_CARD(FamilyNames.MESSENGER_CARD, "messengerCard", null,
            Settings.HIDE_GET_MESSENGER_CARD),
    CHAT_LIST(FamilyNames.CHAT_LIST, "chatListCleanup", null,
            Settings.HIDE_CHAT_NOTES_TRAY, Settings.HIDE_CHAT_PROMOTIONS, Settings.HIDE_CHAT_META_AI_BUTTON),
    MESSENGER_ICON(FamilyNames.MESSENGER_ICON, "messengerIcon", null,
            Settings.OPEN_MESSENGER_APP, Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER, Settings.OPEN_CHATS_IN_MESSENGER),
    MENU_PROMOTIONS(FamilyNames.MENU_PROMOTIONS, "menuPromotions", null,
            Settings.HIDE_MENU_UPGRADES, Settings.HIDE_MENU_ALSO_FROM_META, Settings.HIDE_MENU_HELP,
            Settings.HIDE_MENU_SHORTCUTS, Settings.HIDE_MENU_CREATE_PAGE, Settings.KEEP_MENU_SETTINGS_EXPANDED,
            Settings.HIDE_MENU_MUSE, Settings.HIDE_MENU_META_AI, Settings.OPEN_MENU_SEE_MORE),
    META_UPSELLS(FamilyNames.META_UPSELLS, "metaUpsells", null,
            Settings.HIDE_EDITS_UPSELLS, Settings.HIDE_THREADS_CROSS_POSTING, Settings.HIDE_THREADS_SHARE_BUTTON,
            Settings.HIDE_MUSE_SHARE_BUTTON, Settings.HIDE_META_VERIFIED_UPSELLS, Settings.HIDE_AVATAR_UPSELLS, Settings.HIDE_META_AI_IMAGINE,
            Settings.HIDE_META_AI_POST_BUTTONS, Settings.HIDE_FORUM_OFFER, Settings.HIDE_STORY_SUBSCRIPTION_OFFERS),
    SHARE_SHEET_ITEMS(FamilyNames.SHARE_SHEET_ITEMS, "shareSheetItems", Settings.HIDDEN_SHARE_ITEMS,
            new BooleanSetting[]{Settings.HIDE_SHARE_GROUP_BUTTONS, Settings.HIDE_SHARE_PEOPLE_ROW}),
    POST_MENU_ITEMS(FamilyNames.POST_MENU_ITEMS, "postMenuItems", Settings.HIDDEN_POST_MENU_ITEMS,
            new BooleanSetting[]{Settings.FULL_POST_MENU, Settings.FROSTED_POST_MENU}),
    META_AI_SEARCH(FamilyNames.META_AI_SEARCH, "metaAiSearch", null,
            Settings.HIDE_META_AI_IN_SEARCH),
    SEARCH_HISTORY(FamilyNames.SEARCH_HISTORY, "searchHistory", null,
            Settings.DONT_SAVE_SEARCH_HISTORY, Settings.DONT_SAVE_PROFILE_VISITS),
    SEARCH_DATE_RANGE(FamilyNames.SEARCH_DATE_RANGE, "searchDateRange", null,
            Settings.SEARCH_DATE_RANGE),
    SEARCH_POSTS_TAB(FamilyNames.SEARCH_POSTS_TAB, "searchPostsTab", null,
            Settings.SEARCH_POSTS_TAB, Settings.SEARCH_VIDEOS_TAB, Settings.HIDE_META_AI_SEARCH_TAB),
    SEARCH_SAVED_BUTTON(FamilyNames.SEARCH_SAVED_BUTTON, "searchSavedButton", null,
            Settings.SEARCH_SAVED_BUTTON),
    SEARCH_INSIDE_PROFILES(FamilyNames.SEARCH_INSIDE_PROFILES, "searchInsideProfiles", null,
            Settings.SEARCH_INSIDE_PROFILES),
    DEFAULT_GROUP_ORDER(FamilyNames.DEFAULT_GROUP_ORDER, "defaultGroupOrder", null,
            Settings.DEFAULT_GROUP_ORDER),
    GROUP_SEARCH_ORDER(FamilyNames.GROUP_SEARCH_ORDER, "groupSearchOrder", null,
            Settings.SORT_GROUP_SEARCH),
    ANALYTICS_UPLOADS(FamilyNames.ANALYTICS_UPLOADS, "analyticsUploads", null,
            Settings.HOLD_ANALYTICS_UPLOADS, Settings.HOLD_CAMERA_ROLL_PROCESSING, Settings.HOLD_MOTION_SENSORS,
            Settings.REMOVE_PHOTO_METADATA),
    SCREENSHOTS(FamilyNames.SCREENSHOTS, "allowScreenshots", null,
            Settings.ALLOW_SCREENSHOTS),
    SCREENSHOT_DETECTION(FamilyNames.SCREENSHOT_DETECTION, "screenshotDetection", null,
            Settings.BLOCK_SCREENSHOT_DETECTION),
    LOCATION_PROMPTS(FamilyNames.LOCATION_PROMPTS, "locationPrompts", null,
            Settings.SKIP_LOCATION_PROMPTS),
    TYPING_INDICATOR(FamilyNames.TYPING_INDICATOR, "typingIndicator", null,
            Settings.HIDE_CHAT_TYPING, Settings.HIDE_COMMENT_TYPING),
    READ_RECEIPTS(FamilyNames.READ_RECEIPTS, "readReceipts", null,
            Settings.HIDE_READ_RECEIPTS),
    APPEAR_OFFLINE(FamilyNames.APPEAR_OFFLINE, "appearOffline", null,
            Settings.APPEAR_OFFLINE),
    ORIGINAL_CHAT_MEDIA(FamilyNames.ORIGINAL_CHAT_MEDIA, "originalChatMedia", null,
            Settings.ORIGINAL_CHAT_MEDIA),
    SHARE_TO_CHATS(FamilyNames.SHARE_TO_CHATS, "shareToChats", null,
            Settings.SHARE_TO_CHATS),
    // No switch: color codes pick the colors, and Pause makes them read blank, so chats keep Facebook's own.
    CHAT_BACKGROUND(FamilyNames.CHAT_BACKGROUND, "chatBackground", Settings.CHAT_BACKGROUND_COLOR),
    PROMO_NOTIFICATIONS(FamilyNames.PROMO_NOTIFICATIONS, "promoNotifications", null,
            Settings.BLOCK_TRENDING_VIDEO_NOTIFICATIONS, Settings.BLOCK_MEMORY_NOTIFICATIONS,
            Settings.BLOCK_BIRTHDAY_NOTIFICATIONS, Settings.BLOCK_HIGHLIGHT_NOTIFICATIONS,
            Settings.BLOCK_PEOPLE_YOU_MAY_KNOW_NOTIFICATIONS, Settings.BLOCK_NEARBY_NOTIFICATIONS,
            Settings.BLOCK_ACCOUNT_SETUP_NOTIFICATIONS, Settings.BLOCK_GROUP_ACTIVITY_NOTIFICATIONS,
            Settings.BLOCK_EVENT_NOTIFICATIONS, Settings.BLOCK_LIVE_VIDEO_NOTIFICATIONS,
            Settings.BLOCK_REACTION_NOTIFICATIONS, Settings.NOTIFICATION_QUIET_HOURS),
    AD_PREFETCH(FamilyNames.AD_PREFETCH, "adPrefetch", "No ads downloaded in advance"),
    AD_TELEMETRY(FamilyNames.AD_TELEMETRY, "adTelemetry", "No ad tracking"),
    AUDIENCE_NETWORK(FamilyNames.AUDIENCE_NETWORK, "audienceNetwork", "No Facebook ads in other apps"),
    // Written into the APK; its switch puts Facebook's dark gray back at the next start (#704), but a
    // pause keeps it as saved. Pause takes Black cards back to near black and the lines away.
    AMOLED_THEME(FamilyNames.AMOLED_THEME, "amoledTheme", FamilyNames.AMOLED_THEME, Settings.AMOLED_BLACK,
            Settings.AMOLED_FLAT_CARDS, Settings.AMOLED_FEED_GAPS),
    // Written into the APK too, but its switch puts Facebook's colours back at the next start (D#527), and Pause with it.
    MATERIAL_YOU_THEME(FamilyNames.MATERIAL_YOU_THEME, "materialYouTheme", null, Settings.MATERIAL_YOU),
    // No switch: a list picks the accent, and Pause makes it read Facebook's blue, so nothing stays in.
    // Accent color on verified marks colors nothing without an accent picked (#721).
    ACCENT_COLOR(FamilyNames.ACCENT_COLOR, "accentColor", Settings.ACCENT_COLOR,
            new BooleanSetting[]{Settings.ACCENT_VERIFIED_BADGE}),
    // No switch: three color codes pick the colors, and Pause makes them read Facebook's own.
    MARK_COLORS(FamilyNames.MARK_COLORS, "markColors", Settings.BADGE_COLOR),
    // No switch either: six color codes, each blank for Facebook's own, and Pause makes them read it (#721).
    TEXT_COLORS(FamilyNames.TEXT_COLORS, "textColors", Settings.POST_TEXT_COLOR),
    RESTORE_TRUST(FamilyNames.RESTORE_TRUST, "restoreTrust", "Patched Meta apps work with this one"),
    // Runs while the application is built, before a switch can be read, and keeps Facebook starting.
    TRANSLATED_START(FamilyNames.TRANSLATED_START, "translatedStart", "Start-up fix for x86 phones"),
    // A manifest can't be switched at run time: the permissions are renamed in the APK, and Facebook's
    // code has to keep using the names this install holds whether or not Hushfacebook is paused.
    INSTALL_BESIDE_META_APPS(FamilyNames.INSTALL_BESIDE_META_APPS, "installBesideMetaApps",
            "Meta's apps can install beside this one"),
    // The version code is in the manifest, and Facebook's reads of it have to keep answering the
    // real one whether or not Hushfacebook is paused.
    PLAY_STORE_UPDATES(FamilyNames.PLAY_STORE_UPDATES, "playStoreUpdates", "Version number Google Play sees"),
    // The manifest and Facebook's own code name microG-RE in place of Play services, so push keeps
    // coming through it whether or not Hushfacebook is paused.
    GMS_CORE(FamilyNames.GMS_CORE, "gmsCore", FamilyNames.GMS_CORE),
    // The package name is in the manifest, so the copy stays a copy whether or not Hushfacebook is paused.
    CLONE_INSTALL(FamilyNames.CLONE_INSTALL, "cloneInstall", FamilyNames.CLONE_INSTALL),
    // The share target is declared in the manifest, so it stays in Android's share menu while paused (#111).
    OPEN_IN_FACEBOOK(FamilyNames.OPEN_IN_FACEBOOK, "openInFacebook", FamilyNames.OPEN_IN_FACEBOOK),
    // The settings entry's own way in, like the logo long press and the launcher shortcut, which
    // stay reachable while paused because the settings screen is where a pause is lifted.
    MENU_SETTINGS_ROW(FamilyNames.MENU_SETTINGS_ROW, "menuSettingsRow", FamilyNames.MENU_SETTINGS_ROW);

    /** The patch's name in Morphe Manager. */
    public final String patchName;

    /** The {@link SettingsStatus} method the patch switches on. */
    final String statusMethod;

    /**
     * What of this patch stays in while Hushfacebook is paused, or null when nothing does: the
     * same name its row on Set when you patched has, so the two pages never call one thing two
     * names. On Pause it's one line of a list, followed by its patch's name in brackets unless
     * it is that name. Never a near copy of the name ("Hushfacebook row in the Menu (Hushfacebook
     * in the Menu)"): it's either the name or words of its own.
     * The English is also a key of {@link L10n}: the screen shows it translated, and the report
     * keeps it in English.
     */
    @Nullable
    public final String staysWhilePaused;

    /** The switches Pause turns off for this patch. Empty when it has none. */
    public final List<BooleanSetting> switches;

    /**
     * For a patch a list picks rather than a switch: the list setting, which Pause makes read its
     * default, Facebook as it ships. Null for the rest.
     */
    @Nullable
    public final Setting<?> choice;

    /**
     * The switches of the settings entry itself, which no family owns: every build with this screen
     * carries them. These are the release check, the Saved, Watch history, Likes and reactions, Stories,
     * Free stuff and settings shortcuts, the logo press and Menu row that open the settings, Lock Facebook, the crash file,
     * Close Facebook when you leave it, the Opening pause, Take breaks and its snooze, the two looks of this
     * screen (tiles, descriptions behind an "i"). Pause turns them off like a family's switches, so
     * the screen draws them above the Pause row with the rest, but for Lock Facebook, the three ways
     * into the settings and the two looks, which a pause leaves as they are.
     */
    static final List<BooleanSetting> ENTRY_SWITCHES = Collections.unmodifiableList(
            java.util.Arrays.asList(Settings.CHECK_FOR_RELEASES, Settings.SAVED_SHORTCUT,
                    Settings.WATCH_HISTORY_SHORTCUT, Settings.LIKES_SHORTCUT, Settings.STORIES_SHORTCUT,
                    Settings.FREE_STUFF_SHORTCUT,
                    Settings.SETTINGS_SHORTCUT, Settings.SETTINGS_LOGO_PRESS,
                    Settings.SETTINGS_MENU_ROW, Settings.CATEGORY_GRID, Settings.CATEGORY_OWN_PAGE, Settings.DESCRIPTIONS_BEHIND_INFO,
                    Settings.APP_LOCK,
                    Settings.SAVE_CRASH_FILE, Settings.CLOSE_WHEN_LEFT, Settings.OPENING_PAUSE,
                    Settings.TAKE_BREAKS, Settings.BREAK_SNOOZE, Settings.BREAK_LOCK, Settings.BREAK_FADE, Settings.BREAK_DAILY,
                    Settings.BREAK_TODAY_READOUT, Settings.BREAK_NIGHT,
                    Settings.HIDE_BLOCKED_LIST_PICTURES,
                    Settings.CANCEL_SENT_REQUESTS,
                    Settings.BLOCKED_LIST_COUNT));

    /**
     * The switches the download patches share and none of them owns: each shapes what every
     * save picks, a story's, a reel's or a feed video's, so it's on the screen under Downloads
     * whenever one of them is in the build. Today that's saves other apps can open, converting to
     * keep the full size, quiet saves, choosing the quality on each save, and asking first.
     * Pause turns them off like a family's switches, and a paused Facebook makes no Hushfacebook
     * saves anyway.
     */
    static final List<BooleanSetting> DOWNLOAD_SWITCHES = Collections.unmodifiableList(
            java.util.Arrays.asList(Settings.DOWNLOAD_COMPATIBLE, Settings.DOWNLOAD_CONVERT, Settings.DOWNLOAD_QUIET,
                    Settings.DOWNLOAD_QUALITY_ASK, Settings.ASK_BEFORE_DOWNLOAD));

    /** The families whose saves read {@link #DOWNLOAD_SWITCHES}. */
    static final Set<PatchFamily> DOWNLOADS = Collections.unmodifiableSet(
            EnumSet.of(STORY_DOWNLOAD, REEL_DOWNLOAD, VIDEO_DOWNLOAD, PHOTO_DOWNLOAD));

    /**
     * The patches Morphe Manager leaves out of its default selection. Each one goes in when you
     * patch with no switch to leave Facebook as it ships: the two themes rewrite dark mode's colours,
     * and Disable Play Store updates raises the version number, which a Root Mount install can't
     * take and every later build has to keep. GmsCore support stops Facebook asking Google Play
     * services, so it's only for phones with microG-RE. Clone install makes a second Facebook under
     * another package name, which only someone who wants two needs. Everything else is in the default
     * selection, with any switch a patch brought in from this list starting off.
     */
    private static final EnumSet<PatchFamily> OPT_IN =
            EnumSet.of(AMOLED_THEME, MATERIAL_YOU_THEME, PLAY_STORE_UPDATES, GMS_CORE, CLONE_INSTALL);

    /**
     * The patches Morphe Manager selects by default. One of them left out is the usual answer to a
     * report of ads or suggestions that still show (#29, #35), so the overview and the report name
     * the ones a build lacks. PatchFamilyTest holds this to the "use" flags in patches-list.json, so
     * a new patch fails it until patches-list.json and {@link #OPT_IN} agree on it.
     */
    static final Set<PatchFamily> DEFAULT_SELECTION = Collections.unmodifiableSet(EnumSet.complementOf(OPT_IN));

    /** The families a test says this build carries, instead of asking {@link SettingsStatus}. */
    @Nullable
    static volatile Set<PatchFamily> inBuildForTests;

    PatchFamily(String patchName, String statusMethod, @Nullable String staysWhilePaused,
                BooleanSetting... switches) {
        this.patchName = patchName;
        this.statusMethod = statusMethod;
        this.staysWhilePaused = staysWhilePaused;
        this.switches = Collections.unmodifiableList(Arrays.asList(switches));
        this.choice = null;
    }

    PatchFamily(String patchName, String statusMethod, Setting<?> choice) {
        this(patchName, statusMethod, choice, new BooleanSetting[0]);
    }

    /**
     * A family set by its list that also has switches. The switches come as an array, not varargs,
     * so a call passing null as its third argument still picks the constructor for switches alone.
     */
    PatchFamily(String patchName, String statusMethod, Setting<?> choice, BooleanSetting[] switches) {
        this.patchName = patchName;
        this.statusMethod = statusMethod;
        this.staysWhilePaused = null;
        this.switches = Collections.unmodifiableList(Arrays.asList(switches.clone()));
        this.choice = choice;
    }

    /** Whether this patch was selected for this build. */
    public boolean inBuild() {
        Set<PatchFamily> forced = inBuildForTests;
        if (forced != null) return forced.contains(this);
        try {
            return Boolean.TRUE.equals(SettingsStatus.class.getMethod(statusMethod).invoke(null));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Logger.printException(() -> "Could not ask whether " + patchName + " is in this build", failure);
            return false;
        }
    }

    /** The families this build carries, in declaration order. */
    public static Set<PatchFamily> inThisBuild() {
        Set<PatchFamily> found = EnumSet.noneOf(PatchFamily.class);
        for (PatchFamily family : values()) {
            if (family.inBuild()) found.add(family);
        }
        return found;
    }

    /** The names of the default patches this build doesn't carry, in declaration order. */
    static List<String> missingDefaults(Set<PatchFamily> inBuild) {
        List<String> names = new ArrayList<>();
        for (PatchFamily family : values()) {
            if (DEFAULT_SELECTION.contains(family) && !inBuild.contains(family)) names.add(family.patchName);
        }
        return names;
    }

    /**
     * What of these families stays in while Hushfacebook is paused, in the phone's language, or
     * null when a pause turns every one of them off: a line saying why, one line per item, and
     * how to rule one out.
     *
     * <p>Each item is followed by its patch's name in brackets, the name Morphe Manager lists it
     * under, which stays English there, unless the item is that name. "Part of the Reels ad
     * blocking" is found in Manager as Hide sponsored reels, and nothing in its own words says so.
     */
    @Nullable
    static String staysWhilePausedSummary(Set<PatchFamily> inBuild) {
        List<String> lines = new ArrayList<>();
        for (PatchFamily family : values()) {
            if (inBuild.contains(family) && family.staysWhilePaused != null) {
                String item = "• " + L10n.t(family.staysWhilePaused);
                if (!family.staysWhilePaused.equals(family.patchName)) item += " (" + L10n.isolate(family.patchName) + ")";
                lines.add(item);
            }
        }
        if (lines.isEmpty()) return null;
        // Joined before the call: every literal inside an L10n call is read as text to translate.
        String list = String.join("\n", lines);
        return L10n.quantity(lines.size(),
                "Set when you patched, so Pause can't turn it off:\n%1$s\nTo rule it out, patch again and leave out "
                        + "its patch.",
                "Set when you patched, so Pause can't turn these off:\n%1$s\nTo rule one out, patch again and leave "
                        + "out its patch.",
                list);
    }

    /**
     * One line per family in this build, saying whether a switch runs it, what the switch is set
     * to and what stays in while paused, then the switches every download shares when a download
     * patch is in, then the families this build doesn't carry, and which of those Morphe Manager
     * selects by default.
     */
    static List<String> reportLines(Set<PatchFamily> inBuild, boolean paused) {
        List<String> lines = new ArrayList<>();
        List<String> absent = new ArrayList<>();
        for (PatchFamily family : values()) {
            if (inBuild.contains(family)) lines.add(family.reportLine(paused));
            else absent.add(family.patchName);
        }
        if (!Collections.disjoint(inBuild, DOWNLOADS)) lines.add(downloadSwitchesLine(paused));
        if (!absent.isEmpty()) lines.add("not in this build: " + String.join(", ", absent));
        List<String> defaults = missingDefaults(inBuild);
        if (!defaults.isEmpty()) lines.add("left out of Manager's default selection: " + String.join(", ", defaults));
        return lines;
    }

    /**
     * The shared download switches as saved. They shape a save rather than run a hook, so the line
     * says what each is set to and never that downloads are off.
     */
    private static String downloadSwitchesLine(boolean paused) {
        StringBuilder line = new StringBuilder("Every download patch: ");
        if (paused) line.append("off while paused (saved ");
        for (int i = 0; i < DOWNLOAD_SWITCHES.size(); i++) {
            if (i > 0) line.append(", ");
            BooleanSetting setting = DOWNLOAD_SWITCHES.get(i);
            line.append(setting.key).append(setting.savedValue() ? "=on" : "=off");
        }
        if (paused) line.append(')');
        return line.toString();
    }

    /**
     * "on", "disabled by its switch" or "disabled while paused", then the saved switches. A
     * family with independent switches is on while either is. Options need their main switch. A
     * family set by its list says so, with its switches saved beside the list. The AMOLED theme
     * follows its own switch alone, paused or not, its other switches being options on it.
     */
    private String reportLine(boolean paused) {
        StringBuilder line = new StringBuilder(patchName).append(": ");
        if (choice != null) {
            StringBuilder saved = new StringBuilder(choice.key).append('=').append(choice.savedValue());
            // Fold long text has two more lists, for comments (#497) and reel captions (#506).
            if (this == FOLD_LONG_TEXT) {
                saved.append(", ").append(Settings.FOLD_COMMENTS.key).append('=').append(Settings.FOLD_COMMENTS.savedValue());
                saved.append(", ").append(Settings.FOLD_REEL_CAPTIONS.key).append('=')
                        .append(Settings.FOLD_REEL_CAPTIONS.savedValue());
            }
            // Post menu items has a second list, 3-dot menu order (#705).
            if (this == POST_MENU_ITEMS) {
                saved.append(", ").append(Settings.MENU_ORDER.key).append('=').append(Settings.MENU_ORDER.savedValue());
            }
            // Text and splash colors has five more color codes (#721).
            if (this == TEXT_COLORS) {
                for (Setting<?> code : moreTextColors()) saved.append(", ").append(code.key).append('=').append(code.savedValue());
            }
            for (BooleanSetting setting : switches) {
                saved.append(", ").append(setting.key).append(setting.savedValue() ? "=on" : "=off");
            }
            return line.append(paused ? "disabled while paused (saved " + saved + ")" : "set by its list (" + saved + ")")
                    .toString();
        }
        if (switches.isEmpty()) {
            line.append("no switch, stays in while paused: ").append(staysWhilePaused);
            // Which MicroG the build talks to, and whether the phone has it (#782).
            if (this == GMS_CORE) {
                line.append("; ").append(GmsCore.readiness(Utils.settingsReady() ? Utils.getContext() : null));
            }
            return line.toString();
        }
        boolean anyOn = anySwitchOn();
        // The theme runs while paused and with its other switches off: they only flatten the cards and
        // draw the lines. Its own switch gives Facebook's dark gray back, paused or not (#704).
        if (this == AMOLED_THEME) {
            line.append(!Settings.AMOLED_BLACK.savedValue() ? "disabled by its switch ("
                    : paused ? "on, its other switches off while paused (saved " : "on (");
        } else {
            line.append(paused ? "disabled while paused (saved " : anyOn ? "on (" : "disabled by its switch (");
        }
        for (int i = 0; i < switches.size(); i++) {
            if (i > 0) line.append(", ");
            BooleanSetting setting = switches.get(i);
            // Burn-in guard's two lists and its Dim to percent, which no switch holds, sit before its switch (#288, #523).
            if (setting == Settings.BURN_IN_STAY_DIM) {
                line.append(Settings.BURN_IN_GUARD.key).append('=').append(Settings.BURN_IN_GUARD.savedValue()).append(", ")
                        .append(Settings.BURN_IN_WAIT.key).append('=').append(Settings.BURN_IN_WAIT.savedValue()).append(", ")
                        .append(Settings.BURN_IN_LEVEL.key).append('=')
                        .append(BurnInGuard.levelPercent(Settings.BURN_IN_LEVEL.savedValue())).append(", ");
            }
            line.append(setting.key).append(setting.savedValue() ? "=on" : "=off");
            // How the post date is worded follows its switch (#357).
            if (setting == Settings.SHOW_REEL_POST_DATE) {
                line.append(", ").append(Settings.REEL_POST_DATE_STYLE.key).append('=')
                        .append(Settings.REEL_POST_DATE_STYLE.savedValue());
            }
            // When a reel goes back into Clean mode follows Clean mode's two switches (#519).
            if (setting == Settings.REEL_CLEAN_BUTTON) {
                line.append(", ").append(Settings.REEL_CLEAN_RETURN.key).append('=')
                        .append(Settings.REEL_CLEAN_RETURN.savedValue());
            }
            // What a hold gives follows its two switches, once after the second (#454).
            if (setting == Settings.HOLD_VIDEO_TO_REACT) {
                line.append(", ").append(Settings.HOLD_REACTION.key).append('=')
                        .append(Settings.HOLD_REACTION.savedValue());
            }
            // The reactions left out of the previews and the faces' size follow the reaction switches (#721).
            if (setting == Settings.KEEP_REACTION_COUNT) {
                line.append(", ").append(Settings.PREVIEW_LEFT_OUT_REACTIONS.key).append('=')
                        .append(Settings.PREVIEW_LEFT_OUT_REACTIONS.savedValue());
                line.append(", ").append(Settings.REACTION_FACE_SIZE.key).append('=')
                        .append(Settings.REACTION_FACE_SIZE.savedValue());
            }
        }
        // Whether a picture is behind the Home feed, never its name, and the top bar's colors,
        // which no switch holds (#672, #671).
        if (this == BOTTOM_TAB_BAR) {
            line.append(", ").append(Settings.HOME_FEED_PICTURE.key).append('=')
                    .append(Settings.HOME_FEED_PICTURE.savedValue().isEmpty() ? "" : "set");
            line.append(", ").append(Settings.TOP_BAR_COLOR.key).append('=').append(Settings.TOP_BAR_COLOR.savedValue())
                    .append(", ").append(Settings.TOP_BAR_SECOND_COLOR.key).append('=')
                    .append(Settings.TOP_BAR_SECOND_COLOR.savedValue());
        }
        line.append(')');
        if (staysWhilePaused != null) line.append("; stays in while paused: ").append(staysWhilePaused);
        return line.toString();
    }

    /**
     * Whether this family runs as its switches are saved: one of them on, as its [PATCHES] line
     * reads "on", or its list off Facebook's own. The AMOLED theme follows its own switch. False
     * for a family with no switch, which runs as it was patched.
     */
    boolean switchedOn() {
        if (choice != null) {
            if (!Objects.equals(choice.savedValue(), choice.defaultValue)) return true;
            if (this == TEXT_COLORS) {
                for (Setting<?> code : moreTextColors()) {
                    if (!Objects.equals(code.savedValue(), code.defaultValue)) return true;
                }
                return false;
            }
            // Accent color on verified marks colors nothing without an accent picked (#721).
            if (this == ACCENT_COLOR) return false;
            for (BooleanSetting setting : switches) {
                if (setting.savedValue()) return true;
            }
            return false;
        }
        if (switches.isEmpty()) return false;
        if (this == AMOLED_THEME) return Settings.AMOLED_BLACK.savedValue();
        return anySwitchOn();
    }

    /** Whether a switch that runs this family is on, an option counting only with its main switch. */
    private boolean anySwitchOn() {
        boolean anyOn = false;
        for (BooleanSetting setting : switches) anyOn |= setting.savedValue();
        // Options cannot enable these families without their main switch.
        if (this == MARKETPLACE_ONLY) anyOn = Settings.MARKETPLACE_ONLY.savedValue() || Settings.EVENTS_ONLY.savedValue();
        if (this == REEL_DOWNLOAD) anyOn = Settings.DOWNLOAD_REELS.savedValue() || Settings.COPY_REEL_CAPTION.savedValue()
                || Settings.REEL_CAST_BUTTON.savedValue() || Settings.REEL_NOT_INTERESTED_BUTTON.savedValue();
        if (this == VIDEO_DOWNLOAD) anyOn = Settings.DOWNLOAD_VIDEOS.savedValue() || Settings.OPEN_IN_ANOTHER_APP.savedValue();
        if (this == TAP_TO_PLAY) anyOn = Settings.TAP_TO_PLAY.savedValue() || Settings.INLINE_FEED_VIDEO_CONTROLS.savedValue()
                || Settings.FEED_VIDEO_CAST_BUTTON.savedValue() || Settings.FEED_VIDEO_SEEK_BAR.savedValue()
                || Settings.FEED_VIDEO_FULL_PLAYER_BUTTON.savedValue() || Settings.FEED_VIDEO_SKIP_BUTTONS.savedValue()
                || Settings.FEED_VIDEO_DOUBLE_TAP_SKIP.savedValue() || Settings.FEED_VIDEO_TAP_SHOWS_PAUSE.savedValue()
                || Settings.FEED_VIDEO_SPEED_BUTTON.savedValue() || Settings.CENTER_FULL_SCREEN_VIDEOS.savedValue()
                || Settings.KEEP_REELS_PLAYING_UNDER_MENU.savedValue();
        // The time switch starts on, and does nothing without the bar kept; Tap the bar to seek works alone.
        if (this == PROGRESS_BAR) anyOn = Settings.KEEP_PROGRESS_BAR.savedValue() || Settings.TAP_TO_SEEK.savedValue();
        if (this == PROMO_NOTIFICATIONS) {
            anyOn = false;
            for (BooleanSetting setting : switches) {
                if (setting != Settings.NOTIFICATION_QUIET_HOURS) anyOn |= setting.savedValue();
            }
        }
        // Burn-in guard runs by its list; Stay dim when I tap, Tap the video to bring them back and Smooth fade
        // do nothing with the guard off (#288, #523).
        if (this == REEL_DECLUTTER) {
            anyOn = Settings.BURN_IN_GUARD.savedValue() != BurnInMode.OFF
                    || ReelLikes.optionalFloor(Settings.REEL_VIEW_FLOOR.savedValue()) > 0
                    || ReelLikes.optionalFloor(Settings.REEL_COMMENT_FLOOR.savedValue()) > 0;
            for (BooleanSetting setting : switches) {
                if (setting != Settings.BURN_IN_STAY_DIM && setting != Settings.BURN_IN_TAP_BACK
                        && setting != Settings.BURN_IN_FADE && setting != Settings.SHORT_REEL_COUNTS_WHOLE) {
                    anyOn |= setting.savedValue();
                }
            }
        }
        // Leaving out the decimal shortens nothing without Short counts on posts, and the reactions
        // left out of the previews and the faces' size run by their rows with every switch off (#721).
        if (this == POST_PROMPTS) {
            anyOn = !Settings.PREVIEW_LEFT_OUT_REACTIONS.savedValue().isEmpty()
                    || ReactionFaceSize.percentOf(Settings.REACTION_FACE_SIZE.savedValue()) != ReactionFaceSize.DEFAULT_PERCENT;
            for (BooleanSetting setting : switches) {
                if (setting != Settings.SHORT_POST_COUNTS_WHOLE) anyOn |= setting.savedValue();
            }
        }
        // The places an AI switch works in hide nothing on their own (#769).
        if (this == AI_DETECTED_POSTS) {
            anyOn = Settings.HIDE_AI_DETECTED_POSTS.savedValue() || Settings.HIDE_AI_LABELLED_POSTS.savedValue()
                    || Settings.HIDE_AI_DETECTED_REELS.savedValue() || Settings.HIDE_META_AI_FEED_UNITS.savedValue()
                    || Settings.HIDE_AI_CHARACTER_POSTS.savedValue();
        }
        if (this == POST_WORDS) {
            anyOn = Settings.HIDE_POSTS_WITH_WORDS.savedValue() || Settings.HIDE_POSTS_FROM_SOURCES.savedValue()
                    || Settings.HIDE_PHOTO_POSTS.savedValue() || Settings.HIDE_VIDEO_POSTS.savedValue()
                    || Settings.HIDE_LINK_POSTS.savedValue() || Settings.HIDE_BACKGROUND_POSTS.savedValue()
                    || Settings.HIDE_REPOSTS.savedValue() || Settings.HIDE_PAGE_POSTS.savedValue()
                    || Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS.savedValue()
                    || Settings.ONLY_FRIENDS_POSTS.savedValue() || Settings.HIDE_OTHER_LANGUAGES.savedValue();
        }
        // Top bar color runs by its color codes, and Home feed picture by its picture, with every
        // switch of the family off (#671, #672).
        if (this == BOTTOM_TAB_BAR) {
            anyOn |= !Settings.TOP_BAR_COLOR.savedValue().isEmpty() || !Settings.HOME_FEED_PICTURE.savedValue().isEmpty();
        }
        return anyOn;
    }

    /**
     * Registers the [PATCHES] report section, and tells Hook status which families no pause
     * reaches, so a paused export marks only the ones a switch runs. Registering twice keeps one.
     */
    public static void registerDiagnostics() {
        LogBufferManager.registerReportSection(REPORT);
        LogBufferManager.registerReportSection(NEVER_RAN);
        LogBufferManager.registerReportSection(SupportedLinks.REPORT);
        LogBufferManager.registerReportSection(LastScreen.REPORT);
        LogBufferManager.registerReportSection(ScreenLog.REPORT);
        LogBufferManager.registerReportSection(SCREEN_FORMS);
        LogBufferManager.registerReportSection(BurnInGuard.REPORT);
        LogBufferManager.registerReportSection(MaterialYouTheme.REPORT);
        LogBufferManager.registerReportSection(SeenPosts.REPORT);
        LogBufferManager.registerReportSection(ViewerAccount.REPORT);
        LogBufferManager.registerReportSection(AppLock.REPORT);
        LogBufferManager.registerReportSection(PushDiagnostics.REPORT);
        LogBufferManager.registerReportSection(NetworkUsage.REPORT);
        LogBufferManager.registerReportSection(VideoStarts.REPORT);
        for (PatchFamily family : values()) {
            // The theme's hooks run paused too: only Black cards and the lines step back, and its own
            // switch keeps what was saved (#704).
            if ((family.switches.isEmpty() && family.choice == null) || family == AMOLED_THEME) {
                HookStatus.runsWhilePaused(family.patchName);
            }
        }
    }

    /** Text and splash colors' codes besides its post text's, which is its [choice] (#721). */
    private static List<Setting<?>> moreTextColors() {
        return Arrays.asList(Settings.NAME_COLOR, Settings.STORY_NAME_COLOR, Settings.BUTTON_COLOR,
                Settings.COUNT_COLOR, Settings.SPLASH_LOGO_COLOR);
    }

    /** The [PATCHES] section of the diagnostic report. */
    static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override
        public String title() {
            return "PATCHES";
        }

        @Override
        public List<String> lines() {
            return reportLines(inThisBuild(), HushfacebookPause.isPaused());
        }
    };

    /**
     * The families in this build with a switch on whose hooks never ran this session under any name
     * they report with, or "none" (#774, #772, #701, #778). Families left out of the build aren't
     * in it, and neither is one that runs with no switch. Paused, every switch reads off, so it
     * says that instead.
     */
    static List<String> neverRanLines(Set<PatchFamily> inBuild, boolean paused) {
        if (paused) return Collections.singletonList("paused: every switch takes Facebook's own path, so none is listed");
        List<String> names = new ArrayList<>();
        for (PatchFamily family : values()) {
            if (inBuild.contains(family) && family.switchedOn() && !HookStatus.ran(family.patchName)) {
                names.add(family.patchName);
            }
        }
        return names.isEmpty() ? Collections.singletonList("none") : names;
    }

    /**
     * Beside [HOOK STATUS], which lists only the families a hook has named: the switched-on ones no
     * hook of theirs ran for. A screen not opened yet looks the same as a hook that no longer finds
     * its place, so it says where to look, not what's broken.
     */
    static final LogBufferManager.ReportSection NEVER_RAN = new LogBufferManager.ReportSection() {
        @Override
        public String title() {
            return "ON, NEVER RAN THIS SESSION";
        }

        @Override
        public List<String> lines() {
            return neverRanLines(inThisBuild(), HushfacebookPause.isPaused());
        }
    };

    /** The screens whose form tells reports apart, in the order of those reports. */
    static final List<String> SCREENS = Collections.unmodifiableList(Arrays.asList(FamilyNames.SCREEN_SEARCH,
            FamilyNames.SCREEN_SENT_REQUESTS, FamilyNames.SCREEN_GROUPS_TAB, FamilyNames.SCREEN_TOP_BAR_LOGO,
            FamilyNames.SCREEN_TAB_BAR));

    /**
     * Which form of each of those screens this account was served, in the words its owner gives each
     * form, unknown for one it didn't recognize, and none seen for a screen not reached. Kept with
     * Debug logging off, where the owners' own lines aren't.
     */
    static final LogBufferManager.ReportSection SCREEN_FORMS = new LogBufferManager.ReportSection() {
        @Override
        public String title() {
            return "SCREEN FORMS SEEN";
        }

        @Override
        public List<String> lines() {
            List<String> lines = new ArrayList<>();
            for (String screen : SCREENS) {
                String forms = HookStatus.screenForms(screen);
                lines.add(screen + ": " + (forms.isEmpty() ? noFormSeen(screen) : forms));
            }
            return lines;
        }

        @Override
        public boolean isAppState() {
            return true;
        }
    };

    /**
     * What the report says for [screen] when no form of it was seen: none seen, and for Sent
     * requests with Review sent requests off, that the page is only read while that switch is on.
     */
    static String noFormSeen(String screen) {
        if (FamilyNames.SCREEN_SENT_REQUESTS.equals(screen) && !SentRequests.enabled())
            return "none seen, read only while Review sent requests is on";
        return "none seen";
    }
}
