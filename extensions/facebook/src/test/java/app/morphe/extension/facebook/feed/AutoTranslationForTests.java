/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

/** Asks the translation hooks the way Facebook's post model, reels footer and comment body do. */
public final class AutoTranslationForTests {
    private AutoTranslationForTests() {
    }

    /** A stand-in for Facebook's GraphQLTranslatabilityType, whose constants keep their names. */
    public enum Translatability {
        UNSET_OR_UNRECOGNIZED_ENUM_VALUE,
        AUTO_TRANSLATION,
        HIDE_AUTO_TRANSLATION,
        NO_TRANSLATION,
        SEE_TRANSLATION,
    }

    /** A stand-in for the comment's translation type, in 585's order, whose constants keep their names. */
    public enum CommentTranslation {
        UNSET_OR_UNRECOGNIZED_ENUM_VALUE,
        AUTO_TRANSLATE,
        MACHINE_TRANSLATION,
        ORIGINAL,
    }

    /** True when a comment Facebook auto-translated is handed back as one shown as written. */
    public static boolean keepsTheComment() {
        return AutoTranslation.commentTranslation(CommentTranslation.AUTO_TRANSLATE) == CommentTranslation.ORIGINAL;
    }

    /**
     * True when a post marked for automatic translation is handed back in its own words: as one to
     * translate on request, or with no link at all while Hide See translation is on too.
     */
    public static boolean keepsThePost() {
        Enum<?> type = AutoTranslation.translationType(Translatability.AUTO_TRANSLATION);
        return type == Translatability.SEE_TRANSLATION || type == Translatability.NO_TRANSLATION;
    }

    /** True when a post Facebook offers to translate is handed back with no See translation link (#638). */
    public static boolean hidesTheLink() {
        return AutoTranslation.translationType(Translatability.SEE_TRANSLATION) == Translatability.NO_TRANSLATION;
    }

    /** True when the reels footer is told a caption it would translate can't be. */
    public static boolean keepsTheCaption() {
        return !AutoTranslation.captionAutoTranslates(true);
    }

    /** True when a Reels query asks the server for its captions as written (#579). */
    public static boolean asksForCaptionsAsWritten() {
        return Boolean.TRUE.equals(AutoTranslation.queryFlag("skip_ucs_caption_translation", Boolean.FALSE));
    }
}
