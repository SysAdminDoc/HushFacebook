/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/** Badge and logo colors (#263): which colours the picked codes replace, and which codes the rows take. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarkColorsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        Settings.MESSENGER_BADGE_COLOR.resetToDefault();
        MarkColors.messengerBadge(null);
    }

    private static final int FACEBOOK_RED = 0xFFE41E3F;
    private static final int FACEBOOK_BLUE = 0xFF0866FF;

    @Test
    public void aPickedBadgeColorTakesTheBadgeTokenOnly() {
        assertEquals(0xFF2ECC71, MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", "#2ECC71", ""));
        assertEquals("another red keeps Facebook's", FACEBOOK_RED,
                MarkColors.fds(FACEBOOK_RED, "DECORATIVE_ICON_RED", "#2ECC71", ""));
        assertEquals("the logo's pick isn't the badge's", FACEBOOK_RED,
                MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", "", "#2ECC71"));
    }

    @Test
    public void aPickedLogoColorTakesTheWordmarkAndTheLogo() {
        assertEquals(0xFFFF00AA, MarkColors.fds(FACEBOOK_BLUE, "FB_WORDMARK", "", "#FF00AA"));
        assertEquals(0xFFFF00AA, MarkColors.fds(FACEBOOK_BLUE, "FB_LOGO", "", "#FF00AA"));
        assertEquals("a link's blue keeps Facebook's", FACEBOOK_BLUE,
                MarkColors.fds(FACEBOOK_BLUE, "BLUE_LINK", "", "#FF00AA"));
    }

    @Test
    public void blankOrRefusedCodesKeepFacebooksColor() {
        assertEquals(FACEBOOK_RED, MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", "", ""));
        assertEquals(FACEBOOK_RED, MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", null, null));
        assertEquals(FACEBOOK_RED, MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", "green", ""));
        assertEquals(FACEBOOK_RED, MarkColors.fds(FACEBOOK_RED, "NOTIFICATION_BADGE", "#802ECC71", ""));
    }

    @Test
    public void thePickKeepsFacebooksAlpha() {
        assertEquals(0x802ECC71, MarkColors.fds(0x80E41E3F, "NOTIFICATION_BADGE", "#2ECC71", ""));
    }

    /** #297: the selected tab takes the picked code, keeps Facebook's alpha, and a hidden one stays hidden. */
    @Test
    public void aPickedTabColorTakesTheSelectedTab() {
        assertEquals(0xFF2ECC71, MarkColors.tabBarSelected(0xFFF2F4F7, "#2ECC71"));
        assertEquals(0x802ECC71, MarkColors.tabBarSelected(0x80F2F4F7, "#2ECC71"));
        assertEquals(0, MarkColors.tabBarSelected(0, "#2ECC71"));
        assertEquals(0xFFF2F4F7, MarkColors.tabBarSelected(0xFFF2F4F7, ""));
        assertEquals(0xFFF2F4F7, MarkColors.tabBarSelected(0xFFF2F4F7, null));
        assertEquals(0xFFF2F4F7, MarkColors.tabBarSelected(0xFFF2F4F7, "green"));
    }

    private static GradientDrawable badgeFill() {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(FACEBOOK_RED);
        return fill;
    }

    /**
     * #721: the unread count on the Messenger button takes a color of its own. The tabs' badges are
     * the same class drawn from the same token, so the badge the top bar set up for Messenger is the
     * one that changes, and a blank row gives it Facebook's colour back.
     */
    @Test
    public void theMessengerBadgeTakesItsOwnColor() {
        Object messenger = new Object();
        Object tab = new Object();
        GradientDrawable fill = badgeFill();
        GradientDrawable tabFill = badgeFill();
        MarkColors.messengerBadge(messenger);
        Settings.MESSENGER_BADGE_COLOR.save("#2ECC71");

        MarkColors.badgeFill(messenger, fill);
        MarkColors.badgeFill(tab, tabFill);
        assertEquals(0xFF2ECC71, fill.getColor().getDefaultColor());
        assertEquals("a tab's badge keeps its colour", FACEBOOK_RED, tabFill.getColor().getDefaultColor());

        Settings.MESSENGER_BADGE_COLOR.save("");
        MarkColors.badgeFill(messenger, fill);
        assertEquals("blank gives Facebook's colour back", FACEBOOK_RED, fill.getColor().getDefaultColor());
    }

    /**
     * #721 on the newer top bar (the S22's, pass 7): no setup hands the badge over, so the glyph made
     * from the spec named "messenger" is held and its badge is the one painted when the glyph draws it.
     */
    @Test
    public void theNewerBarsMessengerGlyphPaintsTheBadgeItDraws() {
        Object messengerGlyph = new Object();
        Object searchGlyph = new Object();
        Object badge = new Object();
        Object searchBadge = new Object();
        GradientDrawable fill = badgeFill();
        GradientDrawable searchFill = badgeFill();
        Settings.MESSENGER_BADGE_COLOR.save("#2ECC71");
        MarkColors.barButton(searchGlyph, "search");
        MarkColors.barButton(messengerGlyph, "messenger");

        MarkColors.badgeOwner(searchGlyph, searchBadge);
        MarkColors.badgeFill(searchBadge, searchFill);
        MarkColors.badgeOwner(messengerGlyph, badge);
        MarkColors.badgeFill(badge, fill);
        assertEquals(0xFF2ECC71, fill.getColor().getDefaultColor());
        assertEquals("another button's badge keeps its colour", FACEBOOK_RED, searchFill.getColor().getDefaultColor());
    }

    @Test
    public void theMessengerBadgeKeepsFacebooksAlphaAndSharesNothing() {
        Object messenger = new Object();
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(0x80E41E3F);
        Drawable sibling = fill.getConstantState().newDrawable();
        MarkColors.messengerBadge(messenger);
        Settings.MESSENGER_BADGE_COLOR.save("#2ECC71");

        MarkColors.badgeFill(messenger, fill);
        assertEquals(0x802ECC71, fill.getColor().getDefaultColor());
        assertEquals("a drawable made from the same state keeps Facebook's", 0x80E41E3F,
                ((GradientDrawable) sibling).getColor().getDefaultColor());
        MarkColors.badgeFill(messenger, new ColorDrawable(FACEBOOK_RED));
        MarkColors.badgeFill(null, fill);
        MarkColors.badgeFill(messenger, null);
    }

    @Test
    public void theRowsKeepCodesInCapitals() {
        assertEquals("", MarkColors.stored("  "));
        assertEquals("#2ECC71", MarkColors.stored(" 2ecc71 "));
        assertEquals("#2ECC71", MarkColors.stored("#FF2ECC71"));
        assertNull(MarkColors.stored("#802ECC71"));
        assertNull(MarkColors.stored("green"));
        assertNull(MarkColors.problem(""));
        assertNull(MarkColors.problem("#2ECC71"));
        assertNotNull(MarkColors.problem("green"));
        assertNotNull(MarkColors.problem("#802ECC71"));
    }
}
