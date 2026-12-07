/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.feed.AutoTranslationForTests.CommentTranslation;
import app.morphe.extension.facebook.feed.AutoTranslationForTests.Translatability;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Turn off auto-translation: with the switch on, a post marked AUTO_TRANSLATION reads as
 * SEE_TRANSLATION of the same enum, the reels footer hears that a caption can't be translated by
 * itself, and a comment of any translation type reads as ORIGINAL, each counted. Every other mark,
 * and everything while off or paused, is Facebook's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AutoTranslationTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TURN_OFF_AUTO_TRANSLATION.resetToDefault();
        Settings.HIDE_SEE_TRANSLATION.resetToDefault();
        Settings.TRANSLATE_EVERY_COMMENT.resetToDefault();
        HookStatus.clear();
    }

    /**
     * #638: a comment's See translation link is left out while the switch is on, unless Translate
     * every comment is on too, which taps that link as the comment loads. Paused, it stays.
     */
    @Test
    public void hidingSeeTranslationLeavesTheCommentLinkOut() {
        assertFalse("off, the comment keeps its link", AutoTranslation.hideCommentLink());
        Settings.HIDE_SEE_TRANSLATION.save(true);
        assertTrue("on, the comment's link is left out", AutoTranslation.hideCommentLink());
        Settings.TRANSLATE_EVERY_COMMENT.save(true);
        assertFalse("Translate every comment taps the link, so it stays", AutoTranslation.hideCommentLink());
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 3, 1 found, 0 missing. Counted: "
                + AutoTranslation.COMMENT_LINK_HIDDEN + " 1", statusLine());
        Settings.TRANSLATE_EVERY_COMMENT.save(false);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " hid the comment's link", AutoTranslation.hideCommentLink());
            PauseForTests.resume();
        }
    }

    /** #638: a post Facebook offers to translate gets no link, and one it translated by itself stays translated. */
    @Test
    public void hidingSeeTranslationLeavesTheLinkOut() {
        assertFalse("the switch starts off", Settings.HIDE_SEE_TRANSLATION.get());
        assertSame(Translatability.SEE_TRANSLATION, AutoTranslation.translationType(Translatability.SEE_TRANSLATION));
        Settings.HIDE_SEE_TRANSLATION.save(true);
        assertSame(Translatability.NO_TRANSLATION, AutoTranslation.translationType(Translatability.SEE_TRANSLATION));
        assertSame("a post Facebook translated keeps its See original",
                Translatability.AUTO_TRANSLATION, AutoTranslation.translationType(Translatability.AUTO_TRANSLATION));
        assertSame(Translatability.NO_TRANSLATION, AutoTranslation.translationType(Translatability.NO_TRANSLATION));
        assertSame(Translatability.HIDE_AUTO_TRANSLATION,
                AutoTranslation.translationType(Translatability.HIDE_AUTO_TRANSLATION));
        assertNull(AutoTranslation.translationType(null));
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 6, 1 found, 0 missing. Counted: "
                + AutoTranslation.LINK_HIDDEN + " 1", statusLine());
    }

    /** #638: with both switches on, a post Facebook would translate shows as written with no link. */
    @Test
    public void bothSwitchesShowThePostAsWrittenWithNoLink() {
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        Settings.HIDE_SEE_TRANSLATION.save(true);
        assertSame(Translatability.NO_TRANSLATION, AutoTranslation.translationType(Translatability.AUTO_TRANSLATION));
        assertSame(Translatability.NO_TRANSLATION, AutoTranslation.translationType(Translatability.SEE_TRANSLATION));
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 2, 1 found, 0 missing. Counted: "
                + AutoTranslation.POST_KEPT + " 1, " + AutoTranslation.LINK_HIDDEN + " 2", statusLine());
    }

    /** #638: paused, or with an enum that has no NO_TRANSLATION, the link is Facebook's to draw. */
    @Test
    public void pausedOrWithoutTheConstantTheLinkStays() {
        Settings.HIDE_SEE_TRANSLATION.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertSame("a Hushfacebook paused by " + reason + " hid the link",
                    Translatability.SEE_TRANSLATION, AutoTranslation.translationType(Translatability.SEE_TRANSLATION));
            PauseForTests.resume();
        }
        assertSame(Translations.SEE_TRANSLATION, AutoTranslation.translationType(Translations.SEE_TRANSLATION));
        assertTrue(statusLine(), statusLine().contains("1 missing"));
    }

    /** An enum with the two names the hook reads and no NO_TRANSLATION. */
    private enum Translations {
        AUTO_TRANSLATION,
        SEE_TRANSLATION,
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.AUTO_TRANSLATION + ":")) return line;
        }
        return null;
    }

    @Test
    public void onPostsAndCaptionsKeepTheirOwnLanguage() {
        assertFalse("the switch starts on", Settings.TURN_OFF_AUTO_TRANSLATION.get());
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        assertSame(Translatability.SEE_TRANSLATION, AutoTranslation.translationType(Translatability.AUTO_TRANSLATION));
        assertSame(Translatability.NO_TRANSLATION, AutoTranslation.translationType(Translatability.NO_TRANSLATION));
        assertSame(Translatability.SEE_TRANSLATION, AutoTranslation.translationType(Translatability.SEE_TRANSLATION));
        assertNull(AutoTranslation.translationType(null));
        assertFalse("the footer still asks for a translation", AutoTranslation.captionAutoTranslates(true));
        assertFalse(AutoTranslation.captionAutoTranslates(false));
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 6, 2 found, 0 missing. Counted: "
                + AutoTranslation.POST_KEPT + " 1, " + AutoTranslation.CAPTION_KEPT + " 1", statusLine());
    }

    @Test
    public void onCommentsStartInTheirOwnWords() {
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        assertSame(CommentTranslation.ORIGINAL, AutoTranslation.commentTranslation(CommentTranslation.AUTO_TRANSLATE));
        assertSame(CommentTranslation.ORIGINAL, AutoTranslation.commentTranslation(CommentTranslation.MACHINE_TRANSLATION));
        assertSame("a type this build doesn't know starts translated too when Facebook sent a translation",
                CommentTranslation.ORIGINAL,
                AutoTranslation.commentTranslation(CommentTranslation.UNSET_OR_UNRECOGNIZED_ENUM_VALUE));
        assertSame(CommentTranslation.ORIGINAL, AutoTranslation.commentTranslation(CommentTranslation.ORIGINAL));
        assertNull(AutoTranslation.commentTranslation(null));
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 5, 1 found, 0 missing. Counted: "
                + AutoTranslation.COMMENT_KEPT + " 3", statusLine());
    }

    @Test
    public void offOrPausedCommentsKeepFacebooksTranslation() {
        assertSame(CommentTranslation.AUTO_TRANSLATE, AutoTranslation.commentTranslation(CommentTranslation.AUTO_TRANSLATE));
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertSame("a Hushfacebook paused by " + reason + " kept a comment's own language",
                    CommentTranslation.MACHINE_TRANSLATION,
                    AutoTranslation.commentTranslation(CommentTranslation.MACHINE_TRANSLATION));
            PauseForTests.resume();
        }
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 3, 1 found, 0 missing", statusLine());
    }

    /** #579: a Reels query asks the server for captions as written, and every other variable is left alone. */
    @Test
    public void onReelsQueriesAskForCaptionsAsWritten() {
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        assertSame(Boolean.TRUE, AutoTranslation.queryFlag("skip_ucs_caption_translation", Boolean.FALSE));
        assertSame(Boolean.TRUE, AutoTranslation.queryFlag("skip_ucs_caption_translation", Boolean.TRUE));
        assertSame(Boolean.TRUE, AutoTranslation.queryFlag("skip_ucs_caption_translation", null));
        assertSame(Boolean.FALSE, AutoTranslation.queryFlag("should_fetch_multi_format_content_caption_fragment", Boolean.FALSE));
        assertNull(AutoTranslation.queryFlag("enable_text", null));
        assertSame(Boolean.FALSE, AutoTranslation.queryFlag(null, Boolean.FALSE));
        assertEquals("only the caption variable is reported, once found, each time it was turned on",
                FamilyNames.AUTO_TRANSLATION + ": invoked 3, 1 found, 0 missing. Counted: "
                + AutoTranslation.QUERY_KEPT + " 2", statusLine());
    }

    @Test
    public void offOrPausedReelsQueriesKeepFacebooksValue() {
        assertSame(Boolean.FALSE, AutoTranslation.queryFlag("skip_ucs_caption_translation", Boolean.FALSE));
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertSame("a Hushfacebook paused by " + reason + " asked for captions as written",
                    Boolean.FALSE, AutoTranslation.queryFlag("skip_ucs_caption_translation", Boolean.FALSE));
            PauseForTests.resume();
        }
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 3, 1 found, 0 missing", statusLine());
    }

    @Test
    public void offOrPausedFacebooksTranslationStands() {
        assertSame(Translatability.AUTO_TRANSLATION, AutoTranslation.translationType(Translatability.AUTO_TRANSLATION));
        assertTrue(AutoTranslation.captionAutoTranslates(true));
        Settings.TURN_OFF_AUTO_TRANSLATION.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertSame("a Hushfacebook paused by " + reason + " kept a post's own language",
                    Translatability.AUTO_TRANSLATION, AutoTranslation.translationType(Translatability.AUTO_TRANSLATION));
            assertTrue("a Hushfacebook paused by " + reason + " kept a caption's own language",
                    AutoTranslation.captionAutoTranslates(true));
            PauseForTests.resume();
        }
        assertEquals(FamilyNames.AUTO_TRANSLATION + ": invoked 6, 2 found, 0 missing", statusLine());
    }
}
