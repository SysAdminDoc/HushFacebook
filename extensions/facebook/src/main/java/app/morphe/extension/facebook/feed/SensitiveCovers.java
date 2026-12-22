/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Shows a photo or video right away where Facebook covers it with a warning someone can tap through
 * (#768).
 *
 * <p>The feed, Watch, Reels, stories and the players all ask one check whether a post's media
 * carries a warning. As that check is about to say yes, {@link #stays} looks at the warning, and a
 * no leaves the post uncovered everywhere at once. A second check adds older flags the same post
 * still carries, so it asks {@link #mediaSkips} first.
 *
 * <p>Only a cover about how a post looks or sounds goes ({@link #SKIPPED}), and only when Facebook
 * offers a way past it: a button that shows the post, or one that opens Facebook's own "Learn more"
 * steps. The rest keep their covers: age limits, fact checks and voting notes, posts blocked in a
 * country, anything about a child's abuse, and any category this build has never heard of.
 *
 * <p>It fails open: with the switch off, Hushfacebook paused, the settings not ready yet, or a
 * failure in here, both checks answer as Facebook has them.
 */
public final class SensitiveCovers {
    private static final String FAMILY = FamilyNames.SENSITIVE_COVERS;

    /** Counted each time a cover was left off, and each time one stayed, by why. */
    static final String LEFT_OFF = "Cover left off";
    static final String KEPT_CATEGORY = "Cover kept for what it's about";
    static final String KEPT_BLOCKED = "Cover kept, blocked in this country";
    static final String KEPT_NO_WAY = "Cover kept, no button past it";
    static final String KEPT_UNREAD = "Cover kept, its warning couldn't be read";

    /**
     * The warnings that are about how a post looks or sounds, by the names Facebook's server gives
     * them (its own app parses the same names into an enum). OBJECTIONABLE is the one Facebook's
     * app labels "Sexual". Left out on purpose: MATURE_ONLY_14_AND_OVER is an age limit, and
     * CHILD_ABUSE_NON_SEXUAL, the fact checks and BLOCKS aren't a matter of taste.
     */
    static final Set<String> SKIPPED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "GRAPHIC", "SENSITIVE", "CRUEL", "ANIMAL_VIOLENCE", "OBJECTIONABLE", "SELF_APPLIED_GRAPHIC_VIOLENCE",
            "USER_APPLIED", "NEWSWORTHY", "PROFANITY", "SENSITIVE_TEXT", "HATE")));

    /** The kind of cover a country's order puts up, and the button action that shows the post. */
    private static final String GEOBLOCK = "GEOBLOCK";
    private static final String SHOW_CONTENT = "SHOW_CONTENT";

    /** Distinct debug lines kept, so a feed of covered posts doesn't fill the log. */
    private static final int MAX_LOGGED = 32;
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    /** Set while {@link #mediaSkips} asks Facebook's check about one post, and told when its cover goes. */
    private static final ThreadLocal<boolean[]> ASKING = new ThreadLocal<>();

    /** Facebook's warning model, read through the stubs the patch fills in, or a test's stand-in. */
    interface Model {
        boolean covered(Object media);

        @Nullable
        Object warning(Object holder);

        @Nullable
        String category(Object warning);

        @Nullable
        Object kind(Object warning);

        @Nullable
        Object buttons(Object warning);

        @Nullable
        Object action(Object button);

        @Nullable
        String trigger(Object button);

        @Nullable
        String element(Object button);
    }

    private static final Model FACEBOOK = new Model() {
        @Override
        public boolean covered(Object media) {
            return isCovered(media);
        }

        @Override
        public Object warning(Object holder) {
            return warningOf(holder);
        }

        @Override
        public String category(Object warning) {
            return categoryOf(warning);
        }

        @Override
        public Object kind(Object warning) {
            return kindOf(warning);
        }

        @Override
        public Object buttons(Object warning) {
            return buttonsOf(warning);
        }

        @Override
        public Object action(Object button) {
            return actionOf(button);
        }

        @Override
        public String trigger(Object button) {
            return triggerOf(button);
        }

        @Override
        public String element(Object button) {
            return elementOf(button);
        }
    };

    private static volatile Model model = FACEBOOK;

    private SensitiveCovers() {
    }

    /** A pause answers the switch off. */
    private static boolean on() {
        return Utils.settingsReady() && Settings.SKIP_SENSITIVE_COVERS.get();
    }

    /**
     * Injection point, where Facebook's check answers that a post has a warning. {@code holder} is
     * the object it found the warning on. Returns 1 to keep the cover, 0 to leave the post
     * uncovered. Never throws.
     */
    public static int stays(@Nullable Object holder) {
        try {
            HookStatus.invoked(FAMILY);
            if (!on() || holder == null) return 1;
            HookStatus.bound(FAMILY, "a post's warning");
            if (!skips(model, holder)) return 1;
            boolean[] asking = ASKING.get();
            if (asking != null) asking[0] = true;
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "a post's warning", failure);
            return 1;
        }
    }

    /**
     * Injection point, first in the check that adds a post's older flags to its warning. Returns 1
     * when the post has a warning that was skipped, so its flags don't cover it either, and 0 to
     * let Facebook's check run. Never throws.
     */
    public static int mediaSkips(@Nullable Object media) {
        try {
            HookStatus.invoked(FAMILY);
            if (!on() || media == null) return 0;
            HookStatus.bound(FAMILY, "a post's older flags");
            boolean[] skipped = {false};
            ASKING.set(skipped);
            try {
                model.covered(media);
            } finally {
                ASKING.remove();
            }
            return skipped[0] ? 1 : 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "a post's older flags", failure);
            return 0;
        }
    }

    /** Whether the warning on {@code holder} is one to leave off, counted and logged either way. */
    private static boolean skips(Model model, Object holder) {
        Object warning = model.warning(holder);
        if (warning == null) return decided(false, KEPT_UNREAD, null, null);
        String category = model.category(warning);
        String kind = nameOf(model.kind(warning));
        if (category == null || !SKIPPED.contains(category)) return decided(false, KEPT_CATEGORY, category, kind);
        if (GEOBLOCK.equals(kind)) return decided(false, KEPT_BLOCKED, category, kind);
        if (!hasWayPast(model, model.buttons(warning))) return decided(false, KEPT_NO_WAY, category, kind);
        return decided(true, LEFT_OFF, category, kind);
    }

    /**
     * Whether one of the cover's buttons gets someone past it: it shows the post itself, or it
     * starts Facebook's own steps, which needs both names its app sends. A button that only opens a
     * page, such as the community standards, isn't a way past.
     */
    private static boolean hasWayPast(Model model, @Nullable Object buttons) {
        if (!(buttons instanceof List)) return false;
        for (Object button : (List<?>) buttons) {
            if (button == null) continue;
            if (SHOW_CONTENT.equals(nameOf(model.action(button)))) return true;
            if (isText(model.trigger(button)) && isText(model.element(button))) return true;
        }
        return false;
    }

    private static boolean isText(@Nullable String text) {
        return text != null && !text.isEmpty();
    }

    @Nullable
    private static String nameOf(@Nullable Object constant) {
        return constant instanceof Enum ? ((Enum<?>) constant).name() : null;
    }

    private static boolean decided(boolean skipped, String why, @Nullable String category, @Nullable String kind) {
        HookStatus.counted(FAMILY, why);
        String line = why + ": " + category + ", " + kind;
        if (LOGGED.size() < MAX_LOGGED && LOGGED.add(line)) Logger.printDebug(() -> FAMILY + ": " + line);
        return skipped;
    }

    /** Reads the warning through {@code stand}, or Facebook's own model again for null. For tests. */
    static void readForTests(@Nullable Model stand) {
        model = stand == null ? FACEBOOK : stand;
        LOGGED.clear();
        ASKING.remove();
    }

    // Filled in by the patch. Each calls the getter Facebook's build names differently every release,
    // on an object that build handed over, so none is asked about anything else.

    /** Whether Facebook's check finds a warning on a GraphQLMedia. It asks {@link #stays} on its way. */
    public static boolean isCovered(Object media) {
        return false;
    }

    /** The warning on the object {@link #stays} is handed. */
    public static Object warningOf(Object holder) {
        return null;
    }

    /** The warning's category, such as GRAPHIC. */
    public static String categoryOf(Object warning) {
        return null;
    }

    /** The kind of cover, an enum of Facebook's. */
    public static Object kindOf(Object warning) {
        return null;
    }

    /** The cover's buttons, a list. */
    public static Object buttonsOf(Object warning) {
        return null;
    }

    /** What a button does, an enum of Facebook's. */
    public static Object actionOf(Object button) {
        return null;
    }

    /** The first of the two names a button starts Facebook's own steps with. */
    public static String triggerOf(Object button) {
        return null;
    }

    /** The second of the two names a button starts Facebook's own steps with. */
    public static String elementOf(Object button) {
        return null;
    }
}
