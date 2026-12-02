/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import androidx.annotation.Nullable;

/**
 * What Hold to react gives (#454): the reaction tray to pick from, by sliding to one or letting go
 * and tapping one, the tray to slide to one only, or one reaction straight away. {@link #key} is the
 * reaction's own number, the id Facebook's FeedbackReaction carries (588's default reaction table,
 * LX/03mT: Like 1, Love 2, Wow 3, Haha 4, Sad 7, Angry 8, Care 16). It names the reaction in every
 * language and wherever the tray puts it (#607): a right-to-left tray lists them the other way round,
 * and a tray can hold more than the seven.
 */
public enum HoldReaction {
    PICK("pick", 0),
    /** The tray, picked from by sliding only: letting go anywhere but on a reaction closes it. */
    SLIDE("slide", 0),
    LIKE("like", 1),
    LOVE("love", 2),
    CARE("care", 16),
    HAHA("haha", 4),
    WOW("wow", 3),
    SAD("sad", 7),
    ANGRY("angry", 8);

    /** What a settings file holds for this choice. It never changes once written. */
    public final String fileValue;
    /** The reaction's FeedbackReaction id, Like being 1, or 0 for the tray itself. */
    final int key;

    HoldReaction(String fileValue, int key) {
        this.fileValue = fileValue;
        this.key = key;
    }

    /** Whether the hold opens the tray to pick from, rather than giving one reaction. */
    public boolean picks() {
        return key == 0;
    }

    /** The reaction whose FeedbackReaction id is [key], or null for one this build has no choice for. */
    @Nullable
    static HoldReaction ofKey(int key) {
        if (key == 0) return null;
        for (HoldReaction reaction : values()) {
            if (reaction.key == key) return reaction;
        }
        return null;
    }

    /** The choice a settings file names, or null when it names none this build knows. */
    @Nullable
    public static HoldReaction fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (HoldReaction reaction : values()) {
            if (reaction.fileValue.equals(value)) return reaction;
        }
        return null;
    }
}
