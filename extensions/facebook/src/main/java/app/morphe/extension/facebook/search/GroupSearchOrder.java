/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Sort group search results (#683): the groups with the most members first. Facebook's server
 * sends search results a page at a time as you scroll. A group's member count comes only as the
 * text of the line under its name ({@link GroupMembers}).
 *
 * <p>Every page of search results goes through the hook in its constructor
 * ({@link SearchResultsPage}), after the filters, and is put in order there. Facebook then adds the
 * page's rows to the end of its one list of results for the search, and draws that whole list
 * again. Right after it adds them, {@link #merged} puts the groups in order across pages (#715):
 * every group past the furthest row the list has had on screen, the end of the page before
 * included, goes in order with the new page's. A row that has been on screen never moves, so
 * nothing jumps under your finger, and a bigger group arriving late goes ahead of the ones you
 * haven't reached yet but after the ones you've seen. The list says what it has on screen through
 * its viewport callback ({@link #shown}), as the index of its last row on screen. Facebook draws
 * at least one row for each of the list's rows, before and between them its own (headers, ads),
 * so that index is never short of the list's row it stands for, and a row on screen is never
 * taken for one past it.
 *
 * <p>Only group results move, each into a place another group result held, so people, posts,
 * headers and the rest stay where they are. A group whose line shows no count keeps its place
 * too, and the counted groups go in order around it. Groups with the same count keep Facebook's
 * order.
 *
 * <p>It fails open: switch off, a pause, settings that aren't ready, fewer than two counted groups
 * to sort, a list that hasn't said what it has on screen yet, or any failure in here, and the
 * rows keep Facebook's order.
 */
public final class GroupSearchOrder {
    /** What reads a module of a page: the patch's stub, or a test's stand-in. */
    interface Reader {
        /** The lines under a group result's name, or null when [module] isn't a group result. */
        @Nullable
        CharSequence line(@Nullable Object module);
    }

    static final String FAMILY = FamilyNames.GROUP_SEARCH_ORDER;

    /** What the report counts: each page put in order, each group result read, and those with no count. */
    static final String SORTED = "Group results pages put in order";
    /** Counted each time a page's groups went in order among rows of the list not yet on screen (#715). */
    static final String ACROSS_PAGES = "Group results put in order across pages";
    static final String GROUPS = "Group results read";
    static final String NO_COUNT = "Group results with no member count";

    /** Counted for each group result read off the native template the server drew it as (#683, 590's Groups tab). */
    static final String TEMPLATES = "Group results read from templates";
    /** Counted for each such group whose template view held no text to read. */
    static final String NO_TEMPLATE = "Group results with no template text";

    /** The result role of a search module holding one group, as the Groups tab's modules have it. */
    static final String GROUP_ROLE = "ENTITY_GROUPS";

    static final Reader PATCHED = GroupSearchOrder::groupLine;

    /** A results list, held weakly so a closed search goes, and the furthest of its rows that has been on screen. */
    private static final class Shown {
        final WeakReference<List<?>> list;
        int furthest;

        Shown(List<?> list, int furthest) {
            this.list = new WeakReference<>(list);
            this.furthest = furthest;
        }
    }

    /**
     * The results lists that said what they had on screen, newest last. Found by the list itself,
     * not by what it holds: two searches can hold the same rows. Each search tab has a list of its
     * own, so a few are plenty, and the oldest goes first.
     */
    private static final List<Shown> SHOWN = new ArrayList<>();
    static final int LISTS = 8;

    /** Whether a template group with no member count was logged yet, so the log says it once per run. */
    private static volatile boolean loggedNoCount;

    private GroupSearchOrder() {
    }

    /**
     * Called by the page hook after the filters ({@link SearchResultsPage}), with the page's
     * modules and its name. Null keeps the list as it is; otherwise the same modules with the group
     * results in member order. Never throws.
     */
    @Nullable
    public static List<Object> sorted(@Nullable List<?> modules, @Nullable String page) {
        return sortedBy(modules, PATCHED);
    }

    /** {@link #sorted(List, String)} with the reader passed in, so a test can stand in for it. */
    @Nullable
    static List<Object> sortedBy(@Nullable List<?> modules, Reader reader) {
        try {
            HookStatus.invoked(FAMILY);
            if (modules == null || modules.size() < 2 || !Utils.settingsReady()) return null;
            if (!Settings.SORT_GROUP_SEARCH.get()) return null;
            Ordered ordered = ordered(modules, reader, "group results page");
            if (ordered == null) return null;
            HookStatus.counted(FAMILY, SORTED);
            Logger.printDebug(() -> "Group search order: put " + ordered.groups + " group results in member order");
            return ordered.rows;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "group results page", failure);
            Logger.printException(() -> "Group search order: could not sort a page of search results", failure);
            return null;
        }
    }

    /**
     * Injection point, first thing in the results list's viewport callback, which Facebook calls
     * when the rows on screen change: the list, and the index of its last row on screen, boxed as
     * the callback gets it. Keeps the furthest for each list. Recorded whatever the switch says, so
     * turning it on in the middle of a search still knows what you've seen. Never throws.
     */
    public static void shown(@Nullable List<?> rows, @Nullable Object lastShown) {
        try {
            if (rows == null || !(lastShown instanceof Integer)) return;
            int last = (Integer) lastShown;
            if (last < 0) return;
            synchronized (SHOWN) {
                Shown entry = entryFor(rows);
                if (entry != null) {
                    if (last > entry.furthest) entry.furthest = last;
                    return;
                }
                if (SHOWN.size() >= LISTS) SHOWN.remove(0);
                SHOWN.add(new Shown(rows, last));
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "results list on screen", failure);
        }
    }

    /** What [rows] said it had on screen, dropping lists that are gone. Holds SHOWN's lock. */
    @Nullable
    private static Shown entryFor(List<?> rows) {
        Shown found = null;
        for (int at = SHOWN.size() - 1; at >= 0; at--) {
            List<?> list = SHOWN.get(at).list.get();
            if (list == null) {
                SHOWN.remove(at);
            } else if (list == rows) {
                found = SHOWN.get(at);
            }
        }
        return found;
    }

    /**
     * Injection point, in the results list right after Facebook adds a page's rows to its end:
     * the list, which it draws whole from next. Puts the group results past the furthest row the
     * list has had on screen in member order, in place. Never throws.
     */
    public static void merged(@Nullable List<Object> rows) {
        mergedBy(rows, PATCHED);
    }

    /** {@link #merged(List)} with the reader passed in, so a test can stand in for it. */
    static void mergedBy(@Nullable List<Object> rows, Reader reader) {
        try {
            HookStatus.invoked(FAMILY);
            if (rows == null || !Utils.settingsReady() || !Settings.SORT_GROUP_SEARCH.get()) return;
            int from;
            synchronized (SHOWN) {
                Shown entry = entryFor(rows);
                // A list that hasn't said what it has on screen could have any of its rows there.
                if (entry == null) return;
                from = entry.furthest + 1;
            }
            if (rows.size() - from < 2) return;
            Ordered ordered = ordered(rows.subList(from, rows.size()), reader, "results list");
            if (ordered == null) return;
            for (int at = 0; at < ordered.rows.size(); at++) {
                if (rows.get(from + at) != ordered.rows.get(at)) rows.set(from + at, ordered.rows.get(at));
            }
            HookStatus.counted(FAMILY, ACROSS_PAGES);
            final int after = from;
            Logger.printDebug(() -> "Group search order: put " + ordered.groups + " group results past row " + after
                    + " in member order across pages");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "results list", failure);
            Logger.printException(() -> "Group search order: could not sort the results list", failure);
        }
    }

    /** Rows with their counted groups in member order, and how many groups were counted. */
    private static final class Ordered {
        final List<Object> rows;
        final int groups;

        Ordered(List<Object> rows, int groups) {
            this.rows = rows;
            this.groups = groups;
        }
    }

    /**
     * [modules] with their counted group results in member order, or null when fewer than two have
     * a count or they're in order already. [where] names the hook for the report.
     */
    @Nullable
    private static Ordered ordered(List<?> modules, Reader reader, String where) {
        List<Integer> places = new ArrayList<>();
        List<Long> counts = new ArrayList<>();
        for (int index = 0; index < modules.size(); index++) {
            CharSequence line = reader.line(modules.get(index));
            if (line == null) continue;
            HookStatus.counted(FAMILY, GROUPS);
            long count = GroupMembers.count(line);
            if (count == GroupMembers.NONE) {
                HookStatus.counted(FAMILY, NO_COUNT);
                continue;
            }
            places.add(index);
            counts.add(count);
        }
        if (places.size() < 2) return null;
        List<Integer> order = new ArrayList<>();
        for (int at = 0; at < places.size(); at++) order.add(at);
        // A stable sort, so groups with the same count keep Facebook's order.
        order.sort((one, two) -> Long.compare(counts.get(two), counts.get(one)));
        boolean moved = false;
        for (int at = 0; at < order.size(); at++) {
            if (order.get(at) != at) moved = true;
        }
        HookStatus.bound(FAMILY, where);
        if (!moved) return null;
        ArrayList<Object> sorted = new ArrayList<>(modules);
        for (int at = 0; at < order.size(); at++) {
            sorted.set(places.get(at), modules.get(places.get(order.get(at))));
        }
        return new Ordered(sorted, places.size());
    }

    /**
     * Injection point, filled in by Sort group search results: the lines under a group result's
     * name, one per line of the text, or null when [module] isn't a module holding one group
     * result. The patch replaces this body with the reads Facebook's search results converter
     * makes for a group's row, whose classes change every build. Until then nothing is a group
     * result, so no page moves.
     */
    public static CharSequence groupLine(Object module) {
        return null;
    }

    /**
     * Injection point, called by the patch's {@link #groupLine} for a search module none of its other
     * reads took, with the module's result [role] and its list of native template [views]. 590's
     * Groups tab draws every group that way, one module each (#683, device pass 32): the server
     * sends the row as a native template, and its words, member count included, are only in the
     * template's text ({@link GroupTemplates}). Answers the strings that text shows, one per line,
     * for a module whose role is a group's ({@link #GROUP_ROLE}, or one ending in it) holding exactly
     * one view; null for any other module, so nothing else is read as a group. Never throws.
     */
    @Nullable
    public static CharSequence templateLine(@Nullable Object role, @Nullable Object views) {
        try {
            if (!isGroupRole(role) || !(views instanceof List) || ((List<?>) views).size() != 1) return null;
            GroupTemplates.Read read = GroupTemplates.read(((List<?>) views).get(0));
            if (read == null) {
                HookStatus.counted(FAMILY, NO_TEMPLATE);
                return null;
            }
            HookStatus.counted(FAMILY, TEMPLATES);
            if (!loggedNoCount && GroupMembers.count(read.lines) == GroupMembers.NONE) {
                loggedNoCount = true;
                final int strings = read.strings;
                final String from = read.fromDebugText ? "its debug text" : "its template";
                Logger.printDebug(() -> "Group search order: a group result drawn from a template shows no member count in "
                        + strings + " strings read from " + from);
            }
            return read.lines;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "group result template", failure);
            return null;
        }
    }

    /** Whether [role], a search module's role constant, is a single group's. */
    static boolean isGroupRole(@Nullable Object role) {
        if (!(role instanceof Enum)) return false;
        String name = ((Enum<?>) role).name();
        return name.equals(GROUP_ROLE) || name.endsWith("_" + GROUP_ROLE);
    }
}
