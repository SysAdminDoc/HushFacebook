/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/**
 * The colored tiles the main page's rows wear, the white glyph on each, and the larger one at the
 * top of a category's page, as HushGram's settings have them (HushGram's CategoryTiles.java). Each
 * category takes the color of what it's about.
 */
final class CategoryTiles {
    /** A row's tile, and how far its glyph sits in from the tile's edge. */
    static final int TILE_DP = 30;
    static final int GLYPH_INSET_DP = 6;
    static final int RADIUS_DP = 8;
    /** The tile at the start of a category's page, the size of the main page's logo. */
    static final int HERO_TILE_DP = SettingsHeader.LOGO_DP;
    static final int HERO_INSET_DP = 10;
    static final int HERO_RADIUS_DP = 12;

    static final int INDIGO = 0xFF6C6AE8;
    static final int PURPLE = 0xFFB661E1;
    static final int GREEN = 0xFF46CC68;
    static final int CYAN = 0xFF44B4E8;
    static final int TEAL = 0xFF42B7CC;
    static final int PINK = 0xFFFF4064;
    static final int RED = 0xFFFF4C42;
    static final int ORANGE = 0xFFFF9E17;
    static final int GREY = 0xFF98989C;

    private CategoryTiles() {
    }

    /** The color of the category drawn with [icon]: privacy and layout indigo, feed cyan, and so on. */
    static int forCategory(String icon) {
        if (SettingsIcons.TELEMETRY.equals(icon)) return INDIGO;
        if (SettingsIcons.FEED.equals(icon) || SettingsIcons.COMMENTS.equals(icon)) return CYAN;
        if (SettingsIcons.SEARCH.equals(icon) || SettingsIcons.MARKETPLACE.equals(icon)
                || SettingsIcons.LINKS.equals(icon) || SettingsIcons.TOOLS.equals(icon)) return TEAL;
        // Meta AI and the promotions, and Stories, take the purple HushGram gives AI and stories.
        if (SettingsIcons.BLOCK.equals(icon) || SettingsIcons.STORIES.equals(icon)) return PURPLE;
        if (SettingsIcons.REELS.equals(icon)) return PINK;
        if (SettingsIcons.PLAYBACK.equals(icon)) return ORANGE;
        if (SettingsIcons.DOWNLOADS.equals(icon) || SettingsIcons.CHATS.equals(icon)
                || SettingsIcons.PAUSE.equals(icon)) return GREEN;
        if (SettingsIcons.NOTIFICATIONS.equals(icon)) return RED;
        if (SettingsIcons.OPENING.equals(icon) || SettingsIcons.PHONE.equals(icon) || SettingsIcons.MENU.equals(icon)
                || SettingsIcons.APPEARANCE.equals(icon) || SettingsIcons.UPDATES.equals(icon)
                || SettingsIcons.PATCHED.equals(icon) || SettingsIcons.ABOUT.equals(icon)) return INDIGO;
        return GREY;
    }

    /** A rounded square of [color] with [radiusDp] corners, as big as the view it's drawn behind. */
    static Drawable tile(Context context, int color, int radiusDp) {
        GradientDrawable tile = new GradientDrawable();
        tile.setColor(color);
        tile.setCornerRadius(radiusDp * context.getResources().getDisplayMetrics().density);
        return tile;
    }

    /** A row's tile. */
    static Drawable tile(Context context, int color) {
        return tile(context, color, RADIUS_DP);
    }
}
