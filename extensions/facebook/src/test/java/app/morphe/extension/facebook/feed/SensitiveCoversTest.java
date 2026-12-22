/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

import app.morphe.extension.facebook.feed.SensitiveCoversForTests.Action;
import app.morphe.extension.facebook.feed.SensitiveCoversForTests.Button;
import app.morphe.extension.facebook.feed.SensitiveCoversForTests.Kind;
import app.morphe.extension.facebook.feed.SensitiveCoversForTests.Warning;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Skip sensitive content covers (#768): with the switch on, a post covered for how it looks or
 * sounds shows right away when Facebook offers a way past the cover. Age limits, fact checks, blocks
 * and anything unknown keep theirs, and off or paused every answer is Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SensitiveCoversTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        SensitiveCovers.readForTests(SensitiveCoversForTests.MODEL);
        Settings.SKIP_SENSITIVE_COVERS.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SKIP_SENSITIVE_COVERS.resetToDefault();
        SensitiveCovers.readForTests(null);
        HookStatus.clear();
    }

    private static Warning about(String category) {
        Warning warning = new Warning();
        warning.category = category;
        return warning;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SENSITIVE_COVERS + ":")) return line;
        }
        return "";
    }

    /** The post stays covered, its flags keep their say, and the report says why. */
    private static void assertKept(String what, Warning warning, String why) {
        HookStatus.clear();
        assertEquals(what + " loses its cover", 1, SensitiveCovers.stays(warning));
        assertEquals(what + " loses its flags", 0, SensitiveCovers.mediaSkips(warning));
        assertTrue(what + ": " + statusLine(), statusLine().contains(why + " 2"));
    }

    @Test
    public void theSwitchStartsOffAndNeedsNoRestart() {
        Settings.SKIP_SENSITIVE_COVERS.resetToDefault();
        assertFalse(Settings.SKIP_SENSITIVE_COVERS.get());
        assertFalse(Settings.SKIP_SENSITIVE_COVERS.rebootApp);
        assertTrue(PatchFamily.SENSITIVE_COVERS.switches.contains(Settings.SKIP_SENSITIVE_COVERS));
        assertEquals("off, the cover stays", 1, SensitiveCovers.stays(about("GRAPHIC")));
        assertEquals("off, the flags stay", 0, SensitiveCovers.mediaSkips(about("GRAPHIC")));
        assertFalse(statusLine(), statusLine().contains(SensitiveCovers.LEFT_OFF));
    }

    @Test
    public void aPauseKeepsEveryCover() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(1, SensitiveCovers.stays(about("GRAPHIC")));
        assertEquals(0, SensitiveCovers.mediaSkips(about("GRAPHIC")));
    }

    @Test
    public void aCoverAboutHowAPostLooksOrSoundsIsLeftOff() {
        for (String category : Arrays.asList("GRAPHIC", "SENSITIVE", "CRUEL", "ANIMAL_VIOLENCE", "OBJECTIONABLE",
                "SELF_APPLIED_GRAPHIC_VIOLENCE", "USER_APPLIED", "NEWSWORTHY", "PROFANITY", "SENSITIVE_TEXT", "HATE")) {
            assertEquals(category, 0, SensitiveCovers.stays(about(category)));
            assertEquals(category + "'s older flags", 1, SensitiveCovers.mediaSkips(about(category)));
        }
        assertTrue(statusLine(), statusLine().contains(SensitiveCovers.LEFT_OFF + " 22"));
    }

    @Test
    public void ageLimitsFactChecksAndAnythingUnknownStayCovered() {
        for (String category : Arrays.asList("MATURE_ONLY_14_AND_OVER", "CHILD_ABUSE_NON_SEXUAL", "FALSE_NEWS",
                "BLOCKS", "POLITICAL", "SOMETHING_NEW", "graphic", "", null)) {
            assertKept(String.valueOf(category), about(category), SensitiveCovers.KEPT_CATEGORY);
        }
    }

    @Test
    public void aPostBlockedInACountryStaysCovered() {
        Warning warning = about("SENSITIVE");
        warning.kind = Kind.GEOBLOCK;
        assertKept("a blocked post", warning, SensitiveCovers.KEPT_BLOCKED);
    }

    /** The other kinds only say how big the cover is, and a kind that isn't there says nothing. */
    @Test
    public void theSizeOfACoverDoesntMatter() {
        for (Kind kind : Kind.values()) {
            if (kind == Kind.GEOBLOCK) continue;
            Warning warning = about("SENSITIVE");
            warning.kind = kind;
            assertEquals(kind.name(), 0, SensitiveCovers.stays(warning));
        }
        Warning none = about("SENSITIVE");
        none.kind = null;
        assertEquals("no kind", 0, SensitiveCovers.stays(none));
    }

    @Test
    public void aCoverGoesOnlyWithAButtonPastIt() {
        Warning warning = about("GRAPHIC");
        warning.buttons = Arrays.asList(SensitiveCoversForTests.STANDARDS, SensitiveCoversForTests.SEE_VIDEO);
        assertEquals("See video, after another button", 0, SensitiveCovers.stays(warning));
        warning.buttons = Arrays.asList(null, SensitiveCoversForTests.LEARN_MORE);
        assertEquals("Learn more", 0, SensitiveCovers.stays(warning));

        warning.buttons = Collections.singletonList(SensitiveCoversForTests.STANDARDS);
        assertKept("only the community standards", warning, SensitiveCovers.KEPT_NO_WAY);
        warning.buttons = Collections.emptyList();
        assertKept("no buttons", warning, SensitiveCovers.KEPT_NO_WAY);
        warning.buttons = null;
        assertKept("no list of buttons", warning, SensitiveCovers.KEPT_NO_WAY);
        // Facebook starts its own steps only with both names.
        warning.buttons = Arrays.asList(new Button(Action.OPEN_LINK, "cix_learn_more", null),
                new Button(null, "", "warning_screen"));
        assertKept("half a Learn more", warning, SensitiveCovers.KEPT_NO_WAY);
    }

    /** A build whose model reads differently keeps every cover, and the failure is on the report. */
    @Test
    public void aWarningThatCantBeReadStaysCovered() {
        Warning broken = about("GRAPHIC");
        broken.unreadable = true;
        assertEquals(1, SensitiveCovers.stays(broken));
        assertEquals(0, SensitiveCovers.mediaSkips(broken));
        assertTrue(statusLine(), statusLine().contains("threw java.lang.IllegalStateException"));
        assertEquals("no post", 1, SensitiveCovers.stays(null));
        assertEquals("no media", 0, SensitiveCovers.mediaSkips(null));
        assertEquals("the next post isn't affected", 0, SensitiveCovers.stays(about("GRAPHIC")));
    }

    /** The stubs answer nothing until the patch fills them in, which has to read as no warning known. */
    @Test
    public void withoutThePatchEveryCoverStays() {
        SensitiveCovers.readForTests(null);
        assertKeptUnread(new Object());
    }

    private static void assertKeptUnread(Object holder) {
        assertEquals(1, SensitiveCovers.stays(holder));
        assertEquals(0, SensitiveCovers.mediaSkips(holder));
        assertTrue(statusLine(), statusLine().contains(SensitiveCovers.KEPT_UNREAD + " 1"));
    }

    /** One post's answer is its own: the flags of a post with no warning stay after a skipped one. */
    @Test
    public void aSkippedPostDoesntAnswerForTheNextOne() {
        assertEquals(1, SensitiveCovers.mediaSkips(about("GRAPHIC")));
        assertEquals("media with no warning", 0, SensitiveCovers.mediaSkips(new Object()));
        assertEquals("a fact check", 0, SensitiveCovers.mediaSkips(about("FALSE_NEWS")));
    }
}
