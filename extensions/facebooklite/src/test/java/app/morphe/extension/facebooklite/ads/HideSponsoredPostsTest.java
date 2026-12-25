/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.ads;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.facebooklite.settings.LiteSettings;
import app.morphe.extension.facebooklite.settings.LiteSettingsForTests;

import org.junit.After;
import org.junit.Test;

public class HideSponsoredPostsTest {
    private static final int SPONSORED = 5;

    @After
    public void switchesBackToDefaults() {
        LiteSettingsForTests.reset();
    }

    @Test
    public void anAdIsHidden() {
        assertTrue(HideSponsoredPosts.hide("5", SPONSORED));
    }

    @Test
    public void theCategoryIsReadAsANumberTheWayLiteReadsIt() {
        assertTrue(HideSponsoredPosts.hide("05", SPONSORED));
        assertTrue(HideSponsoredPosts.hide("+5", SPONSORED));
    }

    @Test
    public void everyOtherCategoryStays() {
        for (int category = 0; category < 20; category++) {
            if (category == SPONSORED) continue;
            assertFalse("category " + category, HideSponsoredPosts.hide(Integer.toString(category), SPONSORED));
        }
    }

    @Test
    public void theNumberComesFromThePatchNotTheExtension() {
        assertTrue(HideSponsoredPosts.hide("7", 7));
        assertFalse(HideSponsoredPosts.hide("5", 7));
    }

    @Test
    public void adsStayWhenTheSwitchIsOff() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_SPONSORED, false);
        assertFalse(HideSponsoredPosts.hide("5", SPONSORED));
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_SPONSORED, true);
        assertTrue(HideSponsoredPosts.hide("5", SPONSORED));
    }

    @Test
    public void aUnitWithNoUsableCategoryStays() {
        assertFalse(HideSponsoredPosts.hide(null, SPONSORED));
        assertFalse(HideSponsoredPosts.hide("", SPONSORED));
        assertFalse(HideSponsoredPosts.hide("SPONSORED", SPONSORED));
        assertFalse(HideSponsoredPosts.hide(" 5", SPONSORED));
    }
}
