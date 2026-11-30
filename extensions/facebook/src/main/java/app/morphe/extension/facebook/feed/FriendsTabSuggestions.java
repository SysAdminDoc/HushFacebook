/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * What the Hide suggested and promoted posts patch asks while Facebook lays out the Friends tab (#600).
 *
 * <p>The Friends tab is one paginated list of rows: a section header ("Friend requests", "People you
 * may know"), then that section's rows, then the next header. Each row is a GraphQL tree that answers
 * its type with {@code getTypeName()}: {@value #HEADER} for a header, {@value #PERSON} for a person
 * Facebook suggests, and other names for friend requests and friends. A header says which section it
 * opens in its {@code type} field, {@value #SECTION_TYPE} for the suggestions. Every time the tab's
 * rows change, the patch hands {@link #rows} the whole list right after the tab reads it, before
 * Facebook's own pass over it, and copies the answer back into an ImmutableList.
 *
 * <p>While Hide "People you may know" in the Friends tab is on, the suggestions' header goes, and so
 * does every row under it up to the next header, as well as any suggested person row anywhere else.
 * The suggestions are the tab's last section and page on without end, so nothing after them is lost.
 * It fails open: with the switch off, a pause, settings that aren't ready, rows it can't read or any
 * failure in here, the tab gets Facebook's list as it came.
 *
 * <p>Two more hooks keep a tab without its suggestions still. A hidden page draws nothing, so the
 * end of the list stays in view and Facebook loads the next page, and the next, under a spinner that
 * never ends: on an account with no friend requests one report had 282 pages loaded and every row
 * hidden. Once the suggestions have started, {@link #paging} hands Facebook's paging the list without
 * a next page. And when every row was hidden, Facebook thinks the tab came back empty and draws its
 * empty screen, "No new requests" with an Upload Contacts button; {@link #hasRows} tells it the tab
 * has rows, so it stays blank under the tab's own header.
 */
public final class FriendsTabSuggestions {
    /** The type name of a section header row. */
    static final String HEADER = "SectionHeaderFriendingTabRow";

    /** The type name of a suggested person's row. */
    static final String PERSON = "PeopleYouMayKnowFriendingTabRow";

    /** The section type a header of the suggestions carries (GraphQLFriendingTabSectionType). */
    static final String SECTION_TYPE = "PEOPLE_YOU_MAY_KNOW";

    /** A tree keys each field by its name's hashCode; a header names its section in "type". */
    static final int SECTION_TYPE_KEY = "type".hashCode();

    /** The tree's kept getters: its GraphQL type, and a String field by key. */
    static final String TYPE_NAME = "getTypeName";
    static final String STRING_FIELD = "getString";

    /** The counter route. */
    static final String ROUTE = "Friends tab";

    /** The Hook status name of the hook. */
    static final String HOOK = "Friends tab rows";

    /** The Hook status name of the hook on the list Facebook's paging is handed. */
    static final String PAGING_HOOK = "Friends tab paging";

    /** The Hook status name of the hook on whether the tab has rows. */
    static final String ROWS_ANSWER_HOOK = "Friends tab has rows";

    /** Counted and logged each time the tab's list was handed to Facebook's paging without a next page. */
    static final String PAGING_STOPPED = "Friends tab: stopped paging at People you may know";

    /** Counted each time the tab was left blank instead of Facebook's empty screen. */
    static final String KEPT_BLANK = "Friends tab: every row hidden, left blank instead of the empty screen";

    /** Distinct debug lines kept, so a tab that pages on doesn't fill the log. */
    private static final int MAX_LOGGED = 24;

    /** The debug lines already written this process. */
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    /** A row class and its two getters, looked up once and kept together. */
    private static final class RowReader {
        final Class<?> type;
        final Method typeName;
        final Method string;

        RowReader(Class<?> type, Method typeName, Method string) {
            this.type = type;
            this.typeName = typeName;
            this.string = string;
        }
    }

    /** The reader of the last row class seen. Facebook builds every row from one tree class. */
    @Nullable
    private static volatile RowReader reader;

    /** Whether the switch hid every row of the last list {@link #rows} was handed. */
    private static volatile boolean everyRowHidden;

    /** A list {@link #paging} was handed and what it answered. */
    private static final class Paged {
        final Object from;
        final Object to;

        Paged(Object from, Object to) {
            this.from = from;
            this.to = to;
        }
    }

    /**
     * The last answer of {@link #paging}. Facebook hands it the same cached list on every build of the
     * tab, and the same list gets the same answer back, not a new copy each time.
     */
    @Nullable
    private static volatile Paged paged;

    private FriendsTabSuggestions() {
    }

    /**
     * Injection point, right after the Friends tab reads its rows, a list of GraphQL trees. Answers
     * [rows] without the People you may know section, or [rows] itself when nothing goes. The patch
     * copies the answer back into an ImmutableList. Never throws.
     */
    @Nullable
    public static List<?> rows(@Nullable List<?> rows) {
        try {
            everyRowHidden = false;
            HookStatus.invoked(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB);
            if (rows == null || rows.isEmpty()) return rows;
            // Ready first: Settings loads every switch, and it can't before the context is set.
            if (!Utils.settingsReady()) return rows;
            boolean hide = Settings.HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW.get();
            boolean debug = BaseSettings.DEBUG.get();
            if (!hide && !debug) return rows;
            List<Object> kept = null;
            Map<String, Integer> kinds = new TreeMap<>();
            boolean underSuggestions = false;
            boolean known = false;
            for (int index = 0; index < rows.size(); index++) {
                Object row = rows.get(index);
                RowReader found = row == null ? null : readerFor(row.getClass());
                if (found == null) return rows;
                Object name = found.typeName.invoke(row);
                String type = name == null ? "null" : name.toString();
                boolean drop;
                if (HEADER.equals(type)) {
                    Object section = found.string.invoke(row, SECTION_TYPE_KEY);
                    underSuggestions = SECTION_TYPE.equals(section);
                    type = HEADER + "(" + section + ")";
                    drop = underSuggestions;
                    known = true;
                } else {
                    if (PERSON.equals(type)) known = true;
                    drop = underSuggestions || PERSON.equals(type);
                }
                Integer seen = kinds.get(type);
                kinds.put(type, seen == null ? 1 : seen + 1);
                if (drop && hide) {
                    if (kept == null) kept = new ArrayList<>(rows.subList(0, index));
                } else if (kept != null) {
                    kept.add(row);
                }
            }
            if (known) HookStatus.bound(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, HOOK);
            FeedFilterCounters.sawList(ROUTE, rows.size());
            int removed = kept == null ? 0 : rows.size() - kept.size();
            if (removed > 0) FeedFilterCounters.removed(ROUTE, removed, SECTION_TYPE);
            log(rows.size(), removed, kinds);
            everyRowHidden = kept != null && kept.isEmpty();
            return kept == null ? rows : kept;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, HOOK, failure);
            return rows;
        }
    }

    /**
     * Injection point, right after the Friends tab's section reads its paginated list from the cache
     * and before it hands the list to Facebook's paging (#600). While Hide "People you may know" in the
     * Friends tab is on and the loaded rows have reached the suggestions, the tab's last section, this
     * answers a copy of the list that says it has no next page, so Facebook stops loading pages the
     * switch hides. Friend requests come before the suggestions, so every one of them is loaded by
     * then. The switch off, a pause, settings that aren't ready, a list that hasn't reached the
     * suggestions or anything unreadable leaves Facebook's list as it is. Never throws.
     *
     * @param list the tab's PaginableList, null when the cache has none.
     * @return the list to page, Facebook's own unless it has reached the suggestions.
     */
    @Nullable
    public static Object paging(@Nullable Object list) {
        try {
            HookStatus.invoked(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB);
            if (list == null || !Utils.settingsReady() || !Settings.HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW.get()) return list;
            Paged last = paged;
            if (last != null && last.from == list) return last.to;
            Object answer = withoutPaging(list);
            paged = new Paged(list, answer);
            HookStatus.bound(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, PAGING_HOOK);
            if (answer != list) {
                HookStatus.counted(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, PAGING_STOPPED);
                Logger.printDebug(() -> PAGING_STOPPED);
            }
            return answer;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, PAGING_HOOK, failure);
            return list;
        }
    }

    /**
     * [list] without its next page when it has one and its loaded rows have reached the suggestions,
     * through PaginableList's own {@code withoutPaging}; otherwise [list] itself.
     */
    static Object withoutPaging(Object list) throws Exception {
        Class<?> type = list.getClass();
        if (!Boolean.TRUE.equals(type.getMethod("hasNextPage").invoke(list))) return list;
        Method underlying = type.getMethod("underlyingList");
        Object loaded = underlying.invoke(list);
        if (!(loaded instanceof List) || !reachesSuggestions((List<?>) loaded)) return list;
        Object copy = type.getMethod("withoutPaging", underlying.getReturnType()).invoke(null, loaded);
        return copy == null ? list : copy;
    }

    /** Whether [rows] holds the suggestions' header or a suggested person. False for a row it can't read. */
    private static boolean reachesSuggestions(List<?> rows) throws Exception {
        for (Object row : rows) {
            RowReader found = row == null ? null : readerFor(row.getClass());
            if (found == null) return false;
            Object name = found.typeName.invoke(row);
            if (PERSON.equals(name)) return true;
            if (HEADER.equals(name) && SECTION_TYPE.equals(found.string.invoke(row, SECTION_TYPE_KEY))) return true;
        }
        return false;
    }

    /**
     * Injection point, where the Friends tab's section tells the tab's screen whether its list has
     * rows (#600), handed Facebook's answer. No rows makes the screen draw its empty screen, "No new
     * requests" with an Upload Contacts button, over the list. While the switch is on and it hid every
     * row of the last list, the tab isn't empty, only hidden, so this answers true and the tab stays
     * blank under its own header. Otherwise, and on any failure, Facebook's answer stands. Never throws.
     *
     * @param facebook whether Facebook's own pass over the rows kept any.
     * @return whether the screen treats the tab as having rows.
     */
    public static boolean hasRows(boolean facebook) {
        try {
            HookStatus.invoked(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB);
            HookStatus.bound(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, ROWS_ANSWER_HOOK);
            if (facebook || !everyRowHidden || !Utils.settingsReady()
                    || !Settings.HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW.get()) return facebook;
            HookStatus.counted(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, KEPT_BLANK);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, ROWS_ANSWER_HOOK, failure);
            return facebook;
        }
    }

    /**
     * The two getters of [type], kept for the next list. Null, with the miss reported, when the row
     * class has no public {@code getTypeName()} or {@code getString(int)}.
     */
    @Nullable
    private static RowReader readerFor(Class<?> type) {
        RowReader known = reader;
        if (known != null && known.type == type) return known;
        Method typeName;
        Method string;
        try {
            typeName = type.getMethod(TYPE_NAME);
            string = type.getMethod(STRING_FIELD, int.class);
        } catch (NoSuchMethodException absent) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_POSTS_FRIENDS_TAB, "method", type.getName(),
                    TYPE_NAME + " or " + STRING_FIELD);
            return null;
        }
        known = new RowReader(type, typeName, string);
        reader = known;
        return known;
    }

    /** One debug line per distinct list shape: how many of each row type, and how many went. Never a name or id. */
    private static void log(int size, int removed, Map<String, Integer> kinds) {
        String line = "Friends tab: " + size + " rows " + kinds + ", " + removed + " hidden";
        if (LOGGED.size() >= MAX_LOGGED || !LOGGED.add(line)) return;
        Logger.printDebug(() -> FamilyNames.SUGGESTED_POSTS + ": " + line);
    }

    /** Forgets the kept reader and the debug lines, as a new Facebook process would start without them. Tests only. */
    static void forget() {
        reader = null;
        everyRowHidden = false;
        paged = null;
        LOGGED.clear();
    }
}
