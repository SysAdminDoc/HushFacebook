/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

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

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The rows your profile's three-dot menu gets (#564): with a switch on, a row whose type is the Meta
 * Verified offer's or Turn on professional mode's is left out, every other row stays where Facebook
 * put it, and a row whose type can't be read stays. The types come from the stub the patch fills,
 * played here by {@link ProfileMenu#typesForTests}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProfileMenuTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Object edit = new Object();
    private final Object verified = new Object();
    private final Object professional = new Object();
    private final Object copyLink = new Object();
    private final Object metaVerified = new Object();
    private final Object turnOff = new Object();
    private final Object upsell = new Object();
    private final Object unread = new Object();

    @Before
    public void startClean() {
        FeedFilterCounters.clear();
        HookStatus.clear();
        IdentityHashMap<Object, String> types = new IdentityHashMap<>();
        types.put(edit, "EDIT_PROFILE");
        types.put(verified, "META_ONE");
        types.put(professional, "PROFESSIONAL_MODE_ONBOARDING");
        types.put(copyLink, "COPY_PROFILE_LINK");
        types.put(metaVerified, "META_VERIFIED");
        types.put(turnOff, "PROFESSIONAL_MODE_ROLLBACK");
        types.put(upsell, "PROFESSIONAL_MODE_ONBOARDING_UPSELL");
        ProfileMenu.typesForTests = types;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_PROFILE_MENU_VERIFIED.resetToDefault();
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.resetToDefault();
        ProfileMenu.typesForTests = null;
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private List<Object> menu() {
        return Arrays.asList(edit, verified, professional, unread, copyLink, metaVerified, turnOff, upsell, null);
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(ProfileMenu.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PROFILE_NOTES + ":")) return line;
        }
        return null;
    }

    @Test
    public void bothSwitchesStartOffAndOffTheMenuIsFacebooks() {
        assertFalse(Settings.HIDE_PROFILE_MENU_VERIFIED.defaultValue);
        assertFalse(Settings.HIDE_PROFILE_MENU_PROFESSIONAL.defaultValue);
        List<Object> rows = menu();
        assertSame(rows, ProfileMenu.rows(rows));
        assertNull(counterLine());
        assertTrue(statusLine(), statusLine().startsWith(FamilyNames.PROFILE_NOTES + ": invoked 1"));
    }

    @Test
    public void theVerifiedSwitchLeavesOutOnlyTheMetaVerifiedRows() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        assertEquals(Arrays.asList(edit, professional, unread, copyLink, turnOff, upsell, null), ProfileMenu.rows(menu()));
        assertEquals(ProfileMenu.ROUTE + ": 0 lists, 0 items, 2 removed. Last reason: " + ProfileMenu.VERIFIED_REASON
                + ". Removed: " + ProfileMenu.VERIFIED_REASON + " 2", counterLine());
    }

    @Test
    public void theProfessionalSwitchLeavesOutTurnOnButKeepsTurnOff() {
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.save(true);
        assertEquals(Arrays.asList(edit, verified, unread, copyLink, metaVerified, turnOff, null), ProfileMenu.rows(menu()));
        assertEquals(ProfileMenu.ROUTE + ": 0 lists, 0 items, 2 removed. Last reason: " + ProfileMenu.PROFESSIONAL_REASON
                + ". Removed: " + ProfileMenu.PROFESSIONAL_REASON + " 2", counterLine());
    }

    @Test
    public void bothSwitchesTogether() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.save(true);
        assertEquals(Arrays.asList(edit, unread, copyLink, turnOff, null), ProfileMenu.rows(menu()));
        String line = counterLine();
        assertTrue(line, line.contains("4 removed"));
        assertTrue(line, line.contains(ProfileMenu.VERIFIED_REASON + " 2"));
        assertTrue(line, line.contains(ProfileMenu.PROFESSIONAL_REASON + " 2"));
    }

    /** Negative control: a menu with nothing to leave out is handed back as it came, the same list. */
    @Test
    public void aMenuWithNothingToHideIsHandedBackAsItIs() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.save(true);
        List<Object> rows = Arrays.asList(edit, copyLink, turnOff, unread);
        assertSame(rows, ProfileMenu.rows(rows));
        assertNull("nothing removed, nothing counted", counterLine());
    }

    /** Before the patch fills the stub, or on rows it can't read, every row stays. */
    @Test
    public void rowsWhoseTypeCantBeReadStay() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.save(true);
        ProfileMenu.typesForTests = null;
        List<Object> rows = menu();
        assertSame(rows, ProfileMenu.rows(rows));
    }

    @Test
    public void pausedTheMenuIsFacebooks() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        Settings.HIDE_PROFILE_MENU_PROFESSIONAL.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Object> rows = menu();
        assertSame(rows, ProfileMenu.rows(rows));
    }

    @Test
    public void emptyAndMissingListsPassThrough() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        assertNull(ProfileMenu.rows(null));
        List<Object> empty = Collections.emptyList();
        assertSame(empty, ProfileMenu.rows(empty));
    }

    /** A list that throws is recorded and handed back: the hook fails open. */
    @Test
    public void aFailureHandsTheListBack() {
        Settings.HIDE_PROFILE_MENU_VERIFIED.save(true);
        List<Object> broken = new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new IllegalStateException("no row " + index);
            }

            @Override
            public int size() {
                return 1;
            }
        };
        assertSame(broken, ProfileMenu.rows(broken));
        assertTrue(statusLine(), statusLine().contains("threw"));
    }
}
