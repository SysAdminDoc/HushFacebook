/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The "Suggested for you" groups card, its row of groups to join and "Discover more groups" under
 * it, for Hide suggested groups (#347).
 *
 * <p>On Home the card is a feed unit the edge filter takes out. The Groups tab's feed is built
 * another way and never reaches that filter, so the card showed up there a few posts down. Home's
 * card and the Groups tab's in-feed copy are drawn by one component, whose layout already answers
 * nothing when it has no groups to show. The patch asks {@link #hide()} first thing in that layout,
 * and while the switch is on the layout gives that same empty answer.
 *
 * <p>The Groups tab also closes its feed with a block of its own, and that block draws its
 * "Suggested for you" row with another component, which never reaches the first one. The patch asks
 * {@link #hideDiscoverRow()} first thing there. Each answer counts under its own name, so a
 * diagnostic shows which of the two a card came through.
 *
 * <p>The Groups tab's Discover page is groups to join and nothing else, a page the server lays out
 * whole. With Hide suggested groups in Discover on, {@link #discoverPage} hands the page's section
 * nothing to lay out, which is what it shows before the page has loaded (#625). The Discover
 * subtab draws its "Suggested for you" grid with a component of its own, which asks
 * {@link #hideDiscoverSubtab} first and lays out nothing on a yes.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, the card is Facebook's
 * own.
 */
public final class SuggestedGroupsCard {
    /** Counted under the patch's name each time the card lays out as nothing. */
    static final String HIDDEN = "Suggested groups card left out";

    /** Counted each time the Groups tab's own "Suggested for you" row lays out as nothing. */
    static final String DISCOVER_ROW_HIDDEN = "Groups tab suggested groups left out";

    private static final String FAMILY = FamilyNames.SUGGESTED_POSTS;

    private static final String HOOK = "suggested groups card";

    private static final String DISCOVER_ROW_HOOK = "Groups tab suggested groups row";

    /** Counted each time the Groups tab's Discover page lays out empty. */
    static final String DISCOVER_PAGE_HIDDEN = "Groups tab Discover page left empty";

    private static final String DISCOVER_PAGE_HOOK = "Groups tab Discover page";

    /** Counted each time the Groups tab's Discover subtab lays out as nothing. */
    static final String DISCOVER_SUBTAB_HIDDEN = "Groups tab Discover subtab left empty";

    private static final String DISCOVER_SUBTAB_HOOK = "Groups tab Discover subtab";

    private SuggestedGroupsCard() {
    }

    /**
     * Injection point, first thing in the suggested groups card's layout. Never throws.
     *
     * @return true for no card, false to lay it out as Facebook would.
     */
    public static boolean hide() {
        return decide(HOOK, HIDDEN, "Suggested groups card");
    }

    /**
     * Injection point, first thing in the layout of the "Suggested for you" row the Groups tab
     * closes its feed with. Never throws.
     *
     * @return true for no row, false to lay it out as Facebook would.
     */
    public static boolean hideDiscoverRow() {
        return decide(Settings.HIDE_SUGGESTED_GROUPS, DISCOVER_ROW_HOOK, DISCOVER_ROW_HIDDEN, "Groups tab suggested groups");
    }

    /**
     * Injection point, where the section of the Groups tab's Discover page reads the page it lays out
     * (#625). Never throws.
     *
     * @return null for a page with nothing to lay out, else [page] as Facebook read it.
     */
    @Nullable
    public static Object discoverPage(@Nullable Object page) {
        if (page == null) return null;
        return decide(Settings.HIDE_GROUPS_DISCOVER, DISCOVER_PAGE_HOOK, DISCOVER_PAGE_HIDDEN,
                "Groups tab Discover page") ? null : page;
    }

    /**
     * Injection point, first thing in the layout of the Groups tab's Discover subtab, its
     * "Suggested for you" grid of groups to join (#625). Never throws.
     *
     * @return true for a subtab with nothing laid out, false to lay it out as Facebook would.
     */
    public static boolean hideDiscoverSubtab() {
        return decide(Settings.HIDE_GROUPS_DISCOVER, DISCOVER_SUBTAB_HOOK, DISCOVER_SUBTAB_HIDDEN,
                "Groups tab Discover subtab");
    }

    private static boolean decide(String hook, String counted, String what) {
        return decide(Settings.HIDE_SUGGESTED_GROUPS, hook, counted, what);
    }

    private static boolean decide(BooleanSetting setting, String hook, String counted, String what) {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !setting.get()) {
                Logger.printDebug(() -> what + ": kept");
                return false;
            }
            HookStatus.bound(FAMILY, hook);
            HookStatus.counted(FAMILY, counted);
            Logger.printDebug(() -> what + ": left out");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, hook, failure);
            Logger.printException(() -> what + ": could not read its switch", failure);
            return false;
        }
    }
}
