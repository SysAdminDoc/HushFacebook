/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Hide story rings patch asks as a profile picture draws (#397).
 *
 * <p>Facebook draws a ring around someone's picture when they have a story up or are live. A switch
 * each takes it off the pictures at the top of posts, beside comments, and on profiles (with the
 * lists and search results that draw a profile picture the same way). In the feed the picture then
 * opens the profile on a tap, as it does for someone with no story.
 *
 * <p>With View stories anonymously holding views back, Facebook never hears that a story was
 * watched, so a profile picture or a search result kept its blue ring after the story was watched
 * to the end (#666). With Gray out watched stories on too, an unwatched ring on the picture of
 * someone whose stories were all watched here draws as watched, until they post a newer one. Each
 * render tells {@link #ringOwner} whose picture it draws first thing, since the ring hooks come
 * later in the same render.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook draws its own.
 */
public final class StoryRings {
    /** Counted each time a post header's picture is drawn without its ring. */
    static final String FEED_RING_HIDDEN = "feed story ring hidden";

    /** Counted each time a comment's picture is drawn without its ring. */
    static final String COMMENT_RING_HIDDEN = "comment story ring hidden";

    /** Counted each time a profile picture is drawn without its ring. */
    static final String PROFILE_RING_HIDDEN = "profile story ring hidden";

    /** Counted each time a profile picture's unwatched ring is drawn as watched, for a story watched here (#666). */
    static final String PROFILE_RING_WATCHED = "profile story ring watched here";

    /** The ring kind Facebook draws for stories all watched, by its kept name. */
    private static final String SEEN_RING = "STORY_SEEN";

    /** The ring kinds for a story not watched yet, which a watch here turns into {@link #SEEN_RING}. */
    private static final String UNSEEN_RING = "STORY_UNSEEN";

    /** Whose picture the render on this thread draws, as it told {@link #ringOwner}. */
    private static final ThreadLocal<String> OWNER = new ThreadLocal<>();

    private StoryRings() {
    }

    /** Injection point, first thing in each render that tests for a profile ring: the id of whose picture it draws. */
    public static void ringOwner(@Nullable String owner) {
        OWNER.set(owner);
    }

    /**
     * Facebook's answer to whether a post header's picture gets a story or LIVE ring, or false with
     * the feed switch on. Takes an int, since the answer can come from a register typed as one.
     */
    public static boolean feedRing(int shown) {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "feed ring check");
            if (shown == 0) return false;
            if (!Utils.settingsReady() || !Settings.HIDE_FEED_STORY_RINGS.get()) return true;
            HookStatus.counted(FamilyNames.STORY_RINGS, FEED_RING_HIDDEN);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "feed ring check", failure);
            return shown != 0;
        }
    }

    /** Whether a comment's picture skips its story ring, which the comments switch decides. */
    public static boolean hideCommentRing() {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "comment ring");
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENT_STORY_RINGS.get()) return false;
            HookStatus.counted(FamilyNames.STORY_RINGS, COMMENT_RING_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "comment ring", failure);
            return false;
        }
    }

    /**
     * The ring a profile picture is about to draw with, or null, Facebook's own answer for someone
     * with no story, when the profiles switch is on. Otherwise an unwatched ring of someone whose
     * stories were all watched here answers the watched ring (#666).
     */
    public static Object profileRing(Object ring) {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "profile ring");
            if (ring == null || !Utils.settingsReady()) return ring;
            if (Settings.HIDE_PROFILE_STORY_RINGS.get()) {
                HookStatus.counted(FamilyNames.STORY_RINGS, PROFILE_RING_HIDDEN);
                return null;
            }
            Object watched = watchedRing(ring, OWNER.get());
            if (watched != ring) HookStatus.counted(FamilyNames.STORY_RINGS, PROFILE_RING_WATCHED);
            return watched;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "profile ring", failure);
            return ring;
        }
    }

    /**
     * The watched ring of [ring]'s kind when [ring] is an unwatched one, a close friend's included,
     * and [owner]'s stories were all watched here with Gray out watched stories on. [ring] otherwise.
     */
    private static Object watchedRing(Object ring, @Nullable String owner) {
        if (owner == null || !(ring instanceof Enum) || !((Enum<?>) ring).name().startsWith(UNSEEN_RING)) return ring;
        if (!SuggestedStories.grayWatched() || !StorySeen.ownerWatched(owner)) return ring;
        for (Object kind : ((Enum<?>) ring).getDeclaringClass().getEnumConstants()) {
            if (SEEN_RING.equals(((Enum<?>) kind).name())) return kind;
        }
        return ring;
    }
}
