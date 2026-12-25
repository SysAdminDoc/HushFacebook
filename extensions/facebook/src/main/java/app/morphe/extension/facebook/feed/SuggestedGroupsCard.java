/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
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
 * <p>A joined group's own feed is a third place. It never asks the edge filter either, and besides
 * the card above it can hold the same groups row Home gets as a server-drawn promotion, a
 * {@code CustomizedStory} that no component of Facebook's names. The patch asks
 * {@link #hideInGroupFeed} where that feed picks what draws each unit, and a yes picks nothing, which
 * every caller there already skips.
 *
 * <p>The Groups tab's Discover page is groups to join and nothing else, a page the server lays out
 * whole. With Hide suggested groups in Discover on, {@link #discoverPage} hands the page's section
 * nothing to lay out, which is what it shows before the page has loaded (#625). The Discover
 * subtab draws its "Suggested for you" grid with a component of its own, which asks
 * {@link #hideDiscoverSubtab} first and lays out nothing on a yes.
 *
 * <p>An empty Discover page is still a button at the top of the Groups tab. Hide the Discover button
 * takes Discover's entry out of the sub-tabs the tab is built with ({@link #groupsSubtabs}, #701),
 * and when the tab would have opened on Discover, {@link #groupsLanding} opens it on the first
 * button left.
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

    /** The group feed's route in the feed counters: what kinds of unit it was asked to draw. */
    static final String GROUP_FEED_ROUTE = "Group feed";

    /** Counted each time a joined group's feed draws nothing for a row of suggested groups. */
    static final String GROUP_FEED_HIDDEN = "Group feed suggested groups left out";

    private static final String GROUP_FEED_HOOK = "Group feed suggested groups";

    /** The units a server-drawn card arrives in. Someone's post is a {@code Story}, never one of these. */
    private static final String SERVER_CARD = "CustomizedStory";
    private static final String PROMOTION_CARD = "QuickPromotionNativeTemplateFeedUnit";

    /**
     * What a server-drawn row of groups to join holds in any language: Facebook's own short name for
     * the feature in its tracking, or the address "Discover more groups" opens.
     */
    private static final String[] GROUPS_TO_JOIN = {
            "gysj", "groups_you_should_join", "groupsyoushouldjoin", "groups/discover", "groups_discover",
    };

    /** How many server-drawn cards keep their answer, since the feed asks again on every redraw. */
    private static final int KEPT_ANSWERS = 16;

    private static final ArrayDeque<Answer> ANSWERS = new ArrayDeque<>(KEPT_ANSWERS);

    private static final class Answer {
        final WeakReference<Object> unit;
        final boolean groupsToJoin;

        Answer(Object unit, boolean groupsToJoin) {
            this.unit = new WeakReference<>(unit);
            this.groupsToJoin = groupsToJoin;
        }
    }

    /**
     * Injection point, first thing where a joined group's feed picks what draws [unit] (#347). Never
     * throws.
     *
     * @return true to draw nothing for it, false to let Facebook pick.
     */
    public static boolean hideInGroupFeed(@Nullable Object unit) {
        try {
            HookStatus.invoked(FAMILY);
            if (unit == null || !Utils.settingsReady() || !Settings.HIDE_SUGGESTED_GROUPS.get()) return false;
            String type = FeedFilter.typeName(unit);
            FeedFilterCounters.sawList(GROUP_FEED_ROUTE, 1);
            FeedFilterCounters.sawKind(GROUP_FEED_ROUTE, type == null ? "no type" : type);
            boolean serverCard = SERVER_CARD.equals(type) || PROMOTION_CARD.equals(type);
            if (!FeedFilter.GROUPS_YOU_SHOULD_JOIN_TYPE.equals(type) && !(serverCard && groupsToJoin(unit))) {
                if (serverCard) {
                    // Which card stayed shows in a report, so one this misses can be named.
                    Logger.printDebug(() -> "Group feed: kept a " + type + " qp=" + FeedFilter.promotionId(unit));
                }
                return false;
            }
            HookStatus.bound(FAMILY, GROUP_FEED_HOOK);
            HookStatus.counted(FAMILY, GROUP_FEED_HIDDEN);
            FeedFilterCounters.removed(GROUP_FEED_ROUTE, 1, type);
            Logger.printDebug(() -> "Group feed: left out a " + type + " of suggested groups");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, GROUP_FEED_HOOK, failure);
            Logger.printException(() -> "Group feed: could not check a unit for suggested groups", failure);
            return false;
        }
    }

    /** Whether server-drawn card [unit] is a row of groups to join, read once and then remembered. */
    private static boolean groupsToJoin(Object unit) throws ReflectiveOperationException {
        synchronized (ANSWERS) {
            for (Answer answer : ANSWERS) {
                if (answer.unit.get() == unit) return answer.groupsToJoin;
            }
        }
        boolean found = FeedFilter.GROUPS_PROMOTION_ID.equals(FeedFilter.promotionId(unit)) || namesGroupsToJoin(unit);
        synchronized (ANSWERS) {
            if (ANSWERS.size() >= KEPT_ANSWERS) ANSWERS.removeFirst();
            ANSWERS.addLast(new Answer(unit, found));
        }
        return found;
    }

    /**
     * Whether [unit]'s tree, as it spells itself out, names groups to join. That reader goes to native
     * code, where a released tree crashes past any try block, so one that's gone is never asked.
     */
    private static boolean namesGroupsToJoin(Object unit) throws ReflectiveOperationException {
        Method debugString = PostText.members().debugString;
        if (debugString == null || FeedFilter.released(unit) || !debugString.getDeclaringClass().isInstance(unit)) return false;
        Object debug = debugString.invoke(unit);
        if (!(debug instanceof String)) return false;
        String text = ((String) debug).toLowerCase(Locale.ROOT);
        for (String name : GROUPS_TO_JOIN) {
            if (text.contains(name)) return true;
        }
        return false;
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

    /** Counted each time the Groups tab's buttons are built without Discover. */
    static final String DISCOVER_BUTTON_HIDDEN = "Groups tab Discover button left out";

    private static final String DISCOVER_BUTTON_HOOK = "Groups tab buttons";

    /**
     * The names Facebook gives Discover's sub-tab: the client's own kind for it (GroupsTabSubtabInfo's
     * client subtab type) and its GraphQLGroupsSubTab name, which the client's built-in row uses.
     */
    private static final String DISCOVER_KIND = "DISCOVER";

    private static final String DISCOVER_SUBTAB = "DISCOVER_MAIN";

    /** The words the report's SCREEN FORMS SEEN gives the Groups tab's two rows of sub-tabs (#701). */
    static final String FORM_SERVER_TABS = "server tabs";
    static final String FORM_BUILT_IN_TABS = "built-in tabs";

    /**
     * Injection point, first thing where the Groups tab's sub-tabs are built (#701): the server's
     * list of sub-tab infos, saved or fresh, and the client's own list of sub-tab names when it falls
     * back to its built-in row. With Hide the Discover button on, answers [subtabs] without
     * Discover's entry, so the row at the top of the tab has no Discover button. A list that's only
     * Discover stays whole, since the tab needs one sub-tab to open on. Never throws.
     *
     * @return the sub-tabs to build the tab with.
     */
    @Nullable
    public static List<?> groupsSubtabs(@Nullable List<?> subtabs) {
        try {
            HookStatus.invoked(FAMILY);
            // Which row the tab was built from, with the switch off too.
            if (subtabs != null) HookStatus.screenForm(FamilyNames.SCREEN_GROUPS_TAB, subtabsForm(subtabs));
            if (subtabs == null || !Utils.settingsReady() || !Settings.HIDE_GROUPS_DISCOVER_BUTTON.get()) return subtabs;
            List<Object> kept = withoutDiscover(subtabs);
            if (kept == null) {
                // Which list the row was built from shows in a report: the tab builds it rarely.
                Logger.printDebug(() -> "Groups tab buttons kept as they are: " + describe(subtabs));
                return subtabs;
            }
            HookStatus.bound(FAMILY, DISCOVER_BUTTON_HOOK);
            HookStatus.counted(FAMILY, DISCOVER_BUTTON_HIDDEN);
            Logger.printDebug(() -> "Groups tab Discover button: left out");
            return kept;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, DISCOVER_BUTTON_HOOK, failure);
            Logger.printException(() -> "Groups tab Discover button: could not leave it out", failure);
            return subtabs;
        }
    }

    /**
     * Injection point, in the same place just before {@link #groupsSubtabs}: the identifier of the
     * sub-tab the Groups tab opens on. When that's Discover's and the switch is on, answers the first
     * other sub-tab's, read off its [identifierField], so the tab opens on the first button left.
     * Never throws.
     *
     * @return the identifier of the sub-tab to open on.
     */
    @Nullable
    public static String groupsLanding(@Nullable String landing, @Nullable List<?> subtabs, @Nullable String identifierField) {
        try {
            if (landing == null || subtabs == null || identifierField == null) return landing;
            if (!Utils.settingsReady() || !Settings.HIDE_GROUPS_DISCOVER_BUTTON.get()) return landing;
            List<Object> kept = withoutDiscover(subtabs);
            if (kept == null) return landing;
            for (Object subtab : subtabs) {
                if (subtab == null || containsSame(kept, subtab)) continue;
                if (!landing.equals(identifier(subtab, identifierField))) continue;
                String first = identifier(kept.get(0), identifierField);
                Logger.printDebug(() -> "Groups tab opens on " + first + " instead of Discover");
                return first == null ? landing : first;
            }
            return landing;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, DISCOVER_BUTTON_HOOK, failure);
            Logger.printException(() -> "Groups tab Discover button: could not pick where the tab opens", failure);
            return landing;
        }
    }

    /** The server's sub-tab infos, the client's own sub-tab names, or null for neither or a mix. */
    @Nullable
    static String subtabsForm(List<?> subtabs) {
        boolean names = false;
        boolean infos = false;
        for (Object subtab : subtabs) {
            if (subtab == null) return null;
            if (subtab instanceof String) names = true;
            else infos = true;
        }
        return names == infos ? null : names ? FORM_BUILT_IN_TABS : FORM_SERVER_TABS;
    }

    /** [subtabs] in a line: each sub-tab name, or the kind of each sub-tab info. */
    static String describe(List<?> subtabs) {
        StringBuilder text = new StringBuilder("[");
        for (Object subtab : subtabs) {
            if (text.length() > 1) text.append(", ");
            text.append(subtab == null ? "null" : subtab instanceof String ? (String) subtab : subtab.getClass().getSimpleName());
        }
        return text.append(']').toString();
    }

    /**
     * [subtabs] without Discover's, or null when there's none to leave out or nothing else would be
     * left. A sub-tab name is Discover's when it's "DISCOVER_MAIN" or "DISCOVER"; a sub-tab info is
     * when one of its text fields is, which is its client kind or its legacy sub-tab name. Its label
     * reads "Discover", which never matches.
     */
    @Nullable
    static List<Object> withoutDiscover(List<?> subtabs) throws IllegalAccessException {
        List<Object> kept = new ArrayList<>(subtabs.size());
        for (Object subtab : subtabs) {
            if (!isDiscover(subtab)) kept.add(subtab);
        }
        if (kept.size() == subtabs.size() || kept.isEmpty()) return null;
        return kept;
    }

    private static boolean isDiscover(@Nullable Object subtab) throws IllegalAccessException {
        if (subtab == null) return false;
        if (subtab instanceof String) return isDiscoverName((String) subtab);
        for (Field field : subtab.getClass().getFields()) {
            if (field.getType() != String.class || Modifier.isStatic(field.getModifiers())) continue;
            if (isDiscoverName((String) field.get(subtab))) return true;
        }
        return false;
    }

    private static boolean isDiscoverName(@Nullable String name) {
        return DISCOVER_KIND.equals(name) || DISCOVER_SUBTAB.equals(name);
    }

    @Nullable
    private static String identifier(@Nullable Object subtab, String identifierField) throws ReflectiveOperationException {
        if (subtab == null) return null;
        if (subtab instanceof String) return (String) subtab;
        Object value = subtab.getClass().getField(identifierField).get(subtab);
        return value instanceof String ? (String) value : null;
    }

    private static boolean containsSame(List<Object> list, Object wanted) {
        for (Object item : list) {
            if (item == wanted) return true;
        }
        return false;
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
