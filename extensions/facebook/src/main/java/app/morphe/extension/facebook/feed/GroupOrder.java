/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

/**
 * The orders a group's posts can be told to open in, each with the name Facebook's own sort enum
 * and its request give it. {@link #FACEBOOK} names none, which leaves the choice to Facebook.
 *
 * <p>The names are the three rows of a group's own sort menu. Facebook has more, for groups that
 * buy and sell ({@code CHRONOLOGICAL_LISTINGS} and so on) and for a group's media tabs, and those
 * stay what each group picks.
 *
 * <p>Like {@code CommentOrder}, this holds no Android type and reads no setting, and the label a
 * person reads is the settings screen's, in the phone's language.
 */
public enum GroupOrder {
    FACEBOOK(null, "facebook"),
    MOST_RELEVANT("TOP_POSTS", "most_relevant"),
    RECENT_ACTIVITY("RECENT_ACTIVITY", "recent_activity"),
    NEW_POSTS("CHRONOLOGICAL", "new_posts");

    /** What Facebook's sort enum calls this order, or null to take Facebook's choice. */
    @Nullable
    public final String token;

    /** What a settings file holds for this order, and what a log line calls it. It never changes once written. */
    public final String fileValue;

    GroupOrder(@Nullable String token, String fileValue) {
        this.token = token;
        this.fileValue = fileValue;
    }

    /** The order a settings file names, or null when it names none this build knows. */
    @Nullable
    public static GroupOrder fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (GroupOrder order : values()) {
            if (order.fileValue.equals(value)) return order;
        }
        return null;
    }
}
