/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.feed.GenAiReelFilter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hide reels with few likes on the Reels tab (#693): a reel whose story says it has fewer likes than
 * the Fewest likes row comes off its page and its section, in Clean up Reels' page and section
 * filters ({@link FollowedReels}). The count is the one Facebook's own reel buttons show, the story's
 * {@code feedback.unified_reactors.count}, read the way Sort loaded reels reads it ({@link
 * NewestReels#likes}). Views aren't offered: the Reels tab's stories don't carry a play count (none of
 * 111 did on a phone). A reel with no story, or one whose story doesn't carry the count, stays,
 * counted on {@link #ROUTE} under what the read found.
 */
public final class ReelLikes {
    /** The route each reel read is counted on, while the switch is on. */
    static final String ROUTE = "Hide reels with few likes";

    /** What a read found, for the report. */
    static final String FEW = "fewer likes than set";
    static final String ENOUGH = "enough likes";
    static final String NO_COUNT = "no like count";

    /** The Fewest likes row left blank. */
    public static final int DEFAULT_FLOOR = 100;

    /** The most the row takes, six digits. */
    public static final int MAX_FLOOR = 999_999;

    /** How many likes a reel's story has, or a negative number when it doesn't say. */
    interface Likes {
        long of(Object story);
    }

    private static final int FEEDBACK = "feedback".hashCode();
    private static final int UNIFIED_REACTORS = "unified_reactors".hashCode();
    private static final int COUNT = "count".hashCode();

    /** The story's own reaction count, the path Facebook's reel buttons read. */
    static final Likes PATCHED = story -> PostDetails.count(
            PostDetails.tree(PostDetails.tree(story, FEEDBACK), UNIFIED_REACTORS), COUNT);

    private ReelLikes() {
    }

    /** The switch. Off, unreadable, or asked before the settings are ready, reels stay. */
    static boolean switchedOn() {
        try {
            return Utils.settingsReady() && Settings.HIDE_FEW_LIKE_REELS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "few likes switch read", failure);
            return false;
        }
    }

    /**
     * The fewest likes a reel keeps, from the Fewest likes row's digits: {@link #DEFAULT_FLOOR} for
     * a blank row or anything that isn't a number from 1 to {@link #MAX_FLOOR}.
     */
    public static int floor(@Nullable String saved) {
        if (saved == null) return DEFAULT_FLOOR;
        String digits = saved.trim();
        if (digits.isEmpty() || digits.length() > 6) return DEFAULT_FLOOR;
        for (int at = 0; at < digits.length(); at++) {
            if (digits.charAt(at) < '0' || digits.charAt(at) > '9') return DEFAULT_FLOOR;
        }
        int floor = Integer.parseInt(digits);
        return floor < 1 ? DEFAULT_FLOOR : floor;
    }

    /** The floor saved now. */
    static int floor() {
        return floor(Settings.REEL_LIKE_FLOOR.get());
    }

    /** Whether [kind] takes the reel off. */
    static boolean hides(String kind) {
        return FEW.equals(kind);
    }

    /** Whether the item comes off its page, counted on {@link #ROUTE} under what the read found. */
    static boolean drops(@Nullable Object item, String modelClassName, Likes likes, int floor) {
        String kind = kindOf(item, modelClassName, likes, floor);
        FeedFilterCounters.sawList(ROUTE, 1);
        FeedFilterCounters.sawKind(ROUTE, kind);
        if (!hides(kind)) return false;
        FeedFilterCounters.removed(ROUTE, 1, kind);
        return true;
    }

    /** What one item counts as, by its story's like count against [floor]. Never throws. */
    static String kindOf(@Nullable Object item, String modelClassName, Likes likes, int floor) {
        Object story;
        try {
            story = GenAiReelFilter.reelStory(item, modelClassName);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel story reader", failure);
            return ReelLanguages.READ_FAILED;
        }
        if (story == null) return ReelLanguages.NO_STORY;
        long count;
        try {
            count = likes.of(story);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel like count", failure);
            return ReelLanguages.READ_FAILED;
        }
        if (count < 0) return NO_COUNT;
        return count < floor ? FEW : ENOUGH;
    }
}
