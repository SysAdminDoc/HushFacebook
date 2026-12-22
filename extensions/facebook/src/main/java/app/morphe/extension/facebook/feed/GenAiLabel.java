/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * The rule follows the Facebook 573 AI filter of FroggoMorphePatches
 * (https://github.com/SapitoSucio/FroggoMorphePatches, GPL-3.0) in what it hides. Its code
 * isn't here: that filter names 573's obfuscated members, and this reads kept ones.
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;

/**
 * Whether a feed unit carries the flag Facebook sets on a post its own detection found to be made
 * with AI: {@code ai_generated_detected_info.was_detected_as_ai_generated} on a GraphQLStory. It is
 * the flag Facebook's AI label in the post header reads.
 *
 * <p>Only a definite true hides anything (see {@link StoryFlag}). A post its creator labeled as
 * AI, and Facebook didn't detect, carries its own flag on another model:
 * {@code ai_generated_self_disclosure_info.was_self_disclosed_as_ai_generated}. The same header
 * label shows on that flag alone, and {@link #SELF_LABEL} reads it for the opt-in switch that hides
 * those posts too. Without that switch they stay.
 */
public final class GenAiLabel {
    /** The GraphQL names. See the patch's Fingerprints.kt for how the keys were read. */
    static final String DETECTED_INFO_FIELD = "ai_generated_detected_info";
    static final String DETECTED_INFO_TYPE = "XFBAIGeneratedDetectedInfo";
    static final String DETECTED_FLAG = "was_detected_as_ai_generated";

    static final StoryFlag FLAG = new StoryFlag(FamilyNames.AI_DETECTED_POSTS, "GenAI", "GenAI info",
            DETECTED_INFO_FIELD, DETECTED_INFO_TYPE, DETECTED_FLAG);

    /** A tree model keys a field by its name's hash code. */
    static final int DETECTED_FLAG_KEY = FLAG.flagKey;

    /** A tree model is tagged with the first four bytes of its GraphQL type name's MD5. */
    static final int DETECTED_INFO_TYPE_TAG = FLAG.modelTypeTag;

    static final StoryFlag.Accessor PATCHED = GenAiLabel::detectedInfo;

    /** The creator's own AI label. See the patch's Fingerprints.kt for how the keys were read. */
    static final String SELF_DISCLOSURE_INFO_FIELD = "ai_generated_self_disclosure_info";
    static final String SELF_DISCLOSURE_INFO_TYPE = "XFBAIGeneratedSelfDisclosureInfo";
    static final String SELF_DISCLOSED_FLAG = "was_self_disclosed_as_ai_generated";

    static final StoryFlag SELF_LABEL = new StoryFlag(FamilyNames.AI_DETECTED_POSTS, "Creator AI label",
            "creator AI label info", SELF_DISCLOSURE_INFO_FIELD, SELF_DISCLOSURE_INFO_TYPE, SELF_DISCLOSED_FLAG);

    static final int SELF_DISCLOSED_FLAG_KEY = SELF_LABEL.flagKey;
    static final int SELF_DISCLOSURE_INFO_TYPE_TAG = SELF_LABEL.modelTypeTag;

    static final StoryFlag.Accessor SELF_LABEL_PATCHED = GenAiLabel::selfDisclosureInfo;

    /**
     * In 589 and 590 the feed menu reads a separate disclosure from the story, beside its actors.
     * The first flag gates the ai_creator_row menu item. The second is the is_page value passed
     * to the ai_creator_disclosure sheet. The first two field names aren't in the client.
     */
    private static final int CREATOR_DISCLOSURE = 0x641add47;
    private static final int SHOW_DISCLOSURE = 0x631b6320;
    private static final int IS_PAGE = "is_page".hashCode();

    static String pageReason(Object unit) {
        Class<?> story = StoryFlag.members().story;
        if (story == null || !story.isInstance(unit)) return null;
        Object disclosure = PostDetails.tree(unit, CREATOR_DISCLOSURE);
        return Boolean.TRUE.equals(PostDetails.flag(disclosure, SHOW_DISCLOSURE))
                && Boolean.TRUE.equals(PostDetails.flag(disclosure, IS_PAGE)) ? AI_PAGE : null;
    }

    /** What a creator's own label and a Page Facebook labels are counted under outside the feed (#769). */
    static final String CREATOR_LABEL = "creator label";
    static final String AI_PAGE = "AI-generated Page";

    /** Whether one of the two AI switches for posts is on: the detected one, or the one that adds labels. */
    static boolean switchedOn() {
        return Settings.HIDE_AI_DETECTED_POSTS.get() || Settings.HIDE_AI_LABELLED_POSTS.get();
    }

    /**
     * What the two switches make of [post] outside the News feed (#769), read the way the feed's own
     * rule reads it: Facebook's detected flag, then the creator's and the Page's label while the
     * second switch is on, then the same on the post a share wraps.
     */
    static String postKind(@Nullable Object post) {
        return postKind(post, PostText.ATTACHED, PATCHED,
                Settings.HIDE_AI_LABELLED_POSTS.get() ? SELF_LABEL_PATCHED : null);
    }

    /** {@link #postKind(Object)} with the accessors passed in; [label] is null to leave labels alone. */
    static String postKind(@Nullable Object post, StoryFlag.Accessor attached, StoryFlag.Accessor detected,
            @Nullable StoryFlag.Accessor label) {
        String own = ownKind(post, detected, label);
        if (hidesKind(own)) return own;
        Object wrapped = PostText.wrappedStory(post, attached);
        if (wrapped == null) return own;
        String shared = ownKind(wrapped, detected, label);
        return hidesKind(shared) ? FeedFilter.SHARED + shared : own;
    }

    private static String ownKind(@Nullable Object story, StoryFlag.Accessor detected, @Nullable StoryFlag.Accessor label) {
        StoryFlag.Outcome outcome = FLAG.read(story, detected);
        if (!outcome.hides && label != null) {
            if (SELF_LABEL.read(story, label).hides) return CREATOR_LABEL;
            if (pageReason(story) != null) return AI_PAGE;
        }
        return FLAG.reason(outcome);
    }

    /** Whether a post of [kind], as {@link #postKind} names it, goes. */
    static boolean hidesKind(@Nullable String kind) {
        if (kind == null) return false;
        String own = kind.startsWith(FeedFilter.SHARED) ? kind.substring(FeedFilter.SHARED.length()) : kind;
        return own.equals(FLAG.reason(StoryFlag.Outcome.FLAGGED)) || own.equals(CREATOR_LABEL) || own.equals(AI_PAGE);
    }

    private GenAiLabel() {
    }

    /**
     * Injection point, filled in by the patch: the story's {@code ai_generated_detected_info}
     * model, or null when it has none. The patch replaces this body with a call to GraphQLStory's
     * accessor, whose name changes every build. Only a GraphQLStory may be passed.
     */
    public static Object detectedInfo(Object story) {
        return StoryFlag.NOT_PATCHED;
    }

    /**
     * Injection point, filled in by the patch: the story's {@code ai_generated_self_disclosure_info}
     * model, or null when it has none. Like {@link #detectedInfo}, the patch replaces this body with
     * a call to GraphQLStory's renamed accessor. Only a GraphQLStory may be passed.
     */
    public static Object selfDisclosureInfo(Object story) {
        return StoryFlag.NOT_PATCHED;
    }
}
