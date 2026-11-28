/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

/**
 * The ages Hide posts older than can be set to (#627). A post Home shows that went up longer ago
 * than the age is hidden, going by the post's own creation time and the phone's clock. Off is the
 * default and hides nothing.
 */
public enum PostAge {
    OFF(0, "off", null),
    TWELVE_HOURS(12L * 60 * 60, "12_hours", "older than 12 hours"),
    ONE_DAY(24L * 60 * 60, "1_day", "older than 1 day"),
    THREE_DAYS(3L * 24 * 60 * 60, "3_days", "older than 3 days"),
    ONE_WEEK(7L * 24 * 60 * 60, "1_week", "older than 1 week");

    /** The oldest a post can be and stay, in seconds. Meaningless for {@link #OFF}, which keeps every post. */
    public final long seconds;

    /** What a settings file holds for this choice. It never changes once written. */
    public final String fileValue;

    /** What the feed report counts a post this age hides under: a shape, never the post. Null for Off. */
    @Nullable
    public final String reason;

    PostAge(long seconds, String fileValue, @Nullable String reason) {
        this.seconds = seconds;
        this.fileValue = fileValue;
        this.reason = reason;
    }

    /**
     * Whether a post that went up at [postedSeconds], in seconds since the epoch, is older than this
     * age at [nowMillis]. A post with no time (0 or less) never is, and neither is one whose time is
     * after the phone's: it counts as new.
     */
    public boolean hides(long postedSeconds, long nowMillis) {
        if (this == OFF || postedSeconds <= 0) return false;
        return nowMillis / 1000L - postedSeconds > seconds;
    }

    /** The choice a settings file names, or null when it names none this build knows. */
    @Nullable
    public static PostAge fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (PostAge age : values()) {
            if (age.fileValue.equals(value)) return age;
        }
        return null;
    }
}
