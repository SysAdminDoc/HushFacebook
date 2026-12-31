/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.notifications;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The Notifications tab's own list (#163): a row with an ad's token isn't built while Hide sponsored
 * posts is on. Every row without one is, whatever its kind.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class NotificationTabAdsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The row types 591's factory builds. */
    private static final String[] BUILT = {"NOTIFICATION", "IG_NOTIFICATION", "XFAM_NOTIFICATION",
            "AYMT_PAGES_IG_NOTIFICATION", "BLOKS", "NT_VIEW", "FOLDER", "BUCKET_HEADER"};

    private final Object row = new Object();

    @Before
    public void startClean() {
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** What the patched readers answer for one row. */
    private static NotificationTabAds.Reader reads(Object token, Object type) {
        return new NotificationTabAds.Reader() {
            @Override
            public Object adToken(Object row) {
                return token;
            }

            @Override
            public Object rowType(Object row) {
                return type;
            }
        };
    }

    private boolean hides(Object token, Object type) {
        return NotificationTabAds.hide(row, reads(token, type));
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(NotificationTabAds.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SPONSORED_POSTS + ":")) return line;
        }
        return null;
    }

    @Test
    public void aRowWithAnAdsTokenGoesAndIsCountedByKind() {
        assertFalse(hides(null, "NOTIFICATION"));
        assertTrue(hides("token", "BLOKS"));
        assertEquals(NotificationTabAds.ROUTE + ": 2 lists, 2 items, 1 removed. Last reason: ad_tracking_token. Removed: "
                + "ad_tracking_token 1. Kinds: BLOKS (ad) 1, NOTIFICATION 1", counterLine());
    }

    /** Negative control: no kind goes for being that kind, and an empty token is no token. */
    @Test
    public void everyKindWithoutATokenStays() {
        for (String type : BUILT) {
            assertFalse(type, hides(null, type));
            assertFalse(type + " with an empty token", hides("", type));
        }
        assertFalse("a row with no type", hides(null, null));
        assertFalse("no row", NotificationTabAds.hide(null, reads("token", "BLOKS")));
        assertTrue(counterLine(), counterLine().contains("0 removed"));
    }

    @Test
    public void offOrPausedTheRowStaysAndIsStillCounted() {
        Settings.HIDE_SPONSORED_POSTS.save(false);
        assertFalse(hides("token", "NT_VIEW"));
        Settings.HIDE_SPONSORED_POSTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(hides("token", "NT_VIEW"));
        assertEquals(NotificationTabAds.ROUTE + ": 2 lists, 2 items, 0 removed. Kinds: NT_VIEW (ad) 2", counterLine());
    }

    /** The report names kinds only: nothing the server might send in their place, and never a token. */
    @Test
    public void onlyAConstantNameIsWrittenDown() {
        assertEquals("AYMT_PAGES_IG_NOTIFICATION", NotificationTabAds.kind("AYMT_PAGES_IG_NOTIFICATION"));
        assertEquals(NotificationTabAds.OTHER_TYPE, NotificationTabAds.kind("Anna liked your photo"));
        assertEquals(NotificationTabAds.OTHER_TYPE, NotificationTabAds.kind(""));
        assertEquals(NotificationTabAds.NO_TYPE, NotificationTabAds.kind(null));
        assertTrue(hides("secret-token", "Anna liked your photo"));
        for (String line : FeedFilterCounters.report()) {
            assertFalse(line, line.contains("Anna") || line.contains("secret-token"));
        }
        for (String line : HookStatus.report()) {
            assertFalse(line, line.contains("Anna") || line.contains("secret-token"));
        }
    }

    @Test
    public void theUnpatchedReadersLeaveEveryRow() {
        assertSame(NotificationTabAds.UNPATCHED, NotificationTabAds.adToken(row));
        assertSame(NotificationTabAds.UNPATCHED, NotificationTabAds.rowType(row));
        assertFalse(NotificationTabAds.hide(row));
        assertTrue(statusLine(), statusLine().contains("1 missing"));
        assertTrue(counterLine(), counterLine().contains(NotificationTabAds.NOT_PATCHED + " 1"));
    }

    @Test
    public void aThrowingReaderKeepsTheRow() {
        NotificationTabAds.Reader throwing = new NotificationTabAds.Reader() {
            @Override
            public Object adToken(Object row) {
                throw new IllegalStateException("released tree");
            }

            @Override
            public Object rowType(Object row) {
                return "BLOKS";
            }
        };
        assertFalse(NotificationTabAds.hide(row, throwing));
        assertTrue(statusLine(), statusLine().contains("IllegalStateException"));
    }
}
