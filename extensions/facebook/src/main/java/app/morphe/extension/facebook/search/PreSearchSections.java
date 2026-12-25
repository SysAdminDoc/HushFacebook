/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import androidx.annotation.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.feed.FeedFilter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * The rows on the search screen before anything is typed (#80): the For you section leaves while
 * Hide For you in search is on, People you may know while its own switch is on, and with Debug
 * logging on every row is named.
 *
 * <p>Facebook draws each row from a server-built entry. The patch hands over each entry's node and
 * the module tree read off it as the row is drawn, and draws the module this answers, an empty row
 * for null. Facebook 584 tests the node for null before it reads the module, so there the patch hands
 * over the node alone, and a null node is drawn as the same empty row. The For you section, the searches Facebook suggests with a Refresh button, is one entry
 * whose node is a {@link #NULL_STATE_NODE} and whose {@code rendered_modules} string, which Facebook
 * hands its own performance logger, names {@link #FOR_YOU_MODULE} (583 on the S22, 2026-10-20).
 * People you may know is an entry of the same node type whose string names
 * {@link #PEOPLE_YOU_MAY_KNOW_MODULE} (a reporter's Debug log, 583, 2026-10-22), and it leaves while
 * Hide "People you may know" in search is on. The grid of reels Facebook suggests there is an entry of
 * the same node type too, whose string names SEARCH_HEADER and Null_State_Reels_Grid, and it leaves
 * while Hide suggested reels in search is on: a module name whose parts, read in any case, name reels
 * and a grid ({@link #reelsGrid}). Neither name is a string in 589's or 590's dex, so like For you's
 * they come from the server, and the only places those builds read a node of this type are the
 * paginated list's entry and the null-state query's (2026-12-14). Recent searches don't come through
 * here, and nor do the reels among typed search results, which Facebook's reels search
 * ({@code FB_SHORTS_REELS_GLOBAL_SERP}) fetches on its own.
 *
 * <p>The section draws only the entries after the first page. Facebook can draw that first page
 * itself, straight into the list (its "nullstate_nt_head_network" builder), and on some accounts every
 * row comes that way (#285), so the patch hands those nodes to {@link #headNode} too, where a null
 * node leaves the entry out. Facebook's older null-state query reads nodes of the same type, and its
 * entries come through {@link #queryNode} the same way. The Debug line ends with which builder handed
 * the node over: {@link #FROM_LIST}, {@link #FROM_HEAD} or {@link #FROM_QUERY}.
 *
 * <p>The query's nodes carry no {@code rendered_modules} (a reporter's 0.20.0 log, #285). Their
 * native template still names its module in each row's logging data, after a {@code module_name}
 * key (the S22's For you template, 585, 2026-11-03, names TRENDING_QUERY_SUGGESTION there), so a
 * node without the string is matched by the module names its template carries, and its Debug line
 * lists them as {@code template_modules}.
 *
 * <p>Not every query row has that key: on the S22 the Visited entities row names VISITED_ENTITIES
 * only as a value deeper in its template (585, 2026-11-05), and a reporter's For you and People you
 * may know stayed with nothing but RECENT_SEARCH and one unnamed row in the log (#80, 0.21.0). A node
 * whose template names no module is matched by {@link #FOR_YOU_MODULE} or
 * {@link #PEOPLE_YOU_MAY_KNOW_MODULE} standing whole anywhere in its template, and its Debug line lists
 * the constants the template carries as {@code template_names}, so two unnamed rows no longer log as
 * one line.
 *
 * <p>A reporter's For you and People you may know still stayed on 586 (#80, 0.22.0), logged as a query
 * row with no template the patch could read at all. A node like that is matched the same way through
 * the tree's own debug text of everything it holds, a {@code module_name} key first, and its Debug
 * line lists what that text names as {@code debug_names}.
 *
 * <p>With Debug logging on, this logs the GraphQL type names of the node and the module, read through
 * {@link FeedFilter#typeName}'s checks, and the module names. Only names survive: a type or module
 * name that isn't letters, underscores and at most four digits is logged as "other", so no id, title
 * or search text gets out. Each distinct line is logged once, up to {@link #MAX_SHAPES}, and after
 * that no entry is read for the log.
 *
 * <p>Some accounts get the whole screen as one page the server draws, which none of those builders
 * sees (#600, a reporter's 588 report with both switches on and Debug logging on had no line from
 * here at all). Where Facebook picks that page, {@link #serverPage} answers in its place, so with
 * either switch on the screen is built from rows.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, the module or node is
 * Facebook's own.
 */
public final class PreSearchSections {
    static final int MAX_SHAPES = 32;
    static final int MAX_MODULES = 8;
    private static final int MAX_NAME = 64;
    private static final int MAX_DIGITS = 4;
    static final String PREFIX = "Search screen before typing: ";
    /** A tree keys a field by its name's hashCode. */
    private static final int RENDERED_MODULES = "rendered_modules".hashCode();
    private static final int TEMPLATES_VIEW = "native_templates_view".hashCode();
    private static final int TEMPLATE_BUNDLES = "native_template_bundles".hashCode();
    private static final int TEMPLATE_TREE = "nt_bundle_tree".hashCode();
    /** A module name in a template's logging data: the {@code module_name} key, its quotes and colon, the name. */
    private static final Pattern TEMPLATE_MODULE = Pattern.compile("module_name[^A-Za-z0-9_]{1,40}([A-Z][A-Z0-9_]*)(?![A-Za-z0-9_])");
    /** A constant in a template, the way the server names modules and row kinds: capitals and digits joined by underscores, read whole. */
    private static final Pattern TEMPLATE_CONSTANT = Pattern.compile("(?<![A-Za-z0-9_])[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+(?![A-Za-z0-9_])");
    /** How many distinct constants are read off one node's templates at most. */
    static final int MAX_TEMPLATE_NAMES = 256;
    /** The tree's own spelled-out text of everything it holds, kept public on Facebook's JNI tree. */
    private static final String DEBUG_TEXT = "toExpensiveHumanReadableDebugString";
    /** How much of a node's debug text is read at most. */
    static final int MAX_DEBUG_TEXT = 1 << 18;

    /** The node type of the For you and People you may know entries. */
    static final String NULL_STATE_NODE = "SearchNullStateNativeTemplatesResult";
    /** The module name the For you entry's node lists in its {@code rendered_modules}. */
    static final String FOR_YOU_MODULE = "TRENDING_QUERY_SUGGESTION";
    /** The module name the People you may know entry's node lists in its {@code rendered_modules}. */
    static final String PEOPLE_YOU_MAY_KNOW_MODULE = "PEOPLE_YOU_MAY_KNOW";
    /** Counted under the patch's name each time the For you entry is drawn empty. */
    static final String HIDDEN = "Search screen drawn without For you";
    /** Counted under the patch's name each time the People you may know entry is drawn empty. */
    static final String HIDDEN_PEOPLE = "Search screen drawn without People you may know";
    /** The module name the suggested reels grid's node lists in its {@code rendered_modules}, after SEARCH_HEADER. */
    static final String REELS_GRID_MODULE = "Null_State_Reels_Grid";
    /** Counted under the patch's name each time the suggested reels grid is drawn empty. */
    static final String HIDDEN_REELS = "Search screen drawn without suggested reels";
    /**
     * A name in a template or the debug text that could be a module's in any case: a letter, then
     * letters and digits joined by underscores, read whole. Only matched, never logged.
     */
    private static final Pattern ANY_CASE_NAME = Pattern.compile("(?<![A-Za-z0-9_])[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)+(?![A-Za-z0-9_])");

    /** Counted and logged each time the list is handed to Facebook without a next page (#235). */
    static final String PAGING_STOPPED = "Search screen: stopped paging, every loaded row hidden";

    /** Facebook's kept paginated list, whose withoutPaging copies 590's list too. */
    private static final String PAGINABLE_LIST = "com.facebook.graphservice.interfaces.PaginableList";

    /** Counted each time the search screen was built from its own rows, not as one page the server drew (#600). */
    static final String OWN_ROWS_KEPT = "Search screen built from its own rows, not one server page";

    /** The hook where Facebook picks how its search screen is built, in the family's status line. */
    static final String PAGE_HOOK = "search screen page";

    /** How the Debug line names the builder that handed a node over. */
    static final String FROM_LIST = "list";
    static final String FROM_HEAD = "head";
    static final String FROM_QUERY = "query";

    private static final String FAMILY = FamilyNames.SUGGESTED_POSTS;
    private static final String HOOK = "search screen entry";

    private static final ConcurrentHashMap<Class<?>, Object> STRING_READERS = new ConcurrentHashMap<>();
    /** How a node Facebook wraps instead of building as a tree is read, by class, or false. */
    private static final ConcurrentHashMap<Class<?>, Object> LIGHT_READERS = new ConcurrentHashMap<>();
    /** What the Debug log calls such a node, which has no type name of its own. */
    static final String LIGHT_NODE = "wrapped";

    /** The words the report's SCREEN FORMS SEEN gives each form of the search screen (#774). */
    static final String FORM_SERVER_PAGE = "server page";
    static final String FORM_TYPED = "typed rows";
    static final String FORM_WRAPPED = "wrapped rows";
    private static final Set<String> shapes = new HashSet<>();
    private static boolean budgetNoticed;
    /** Set once the budget is spent, so later entries aren't read at all. */
    private static volatile boolean full;
    /**
     * The diagnostic clear the logged lines belong to. A clear empties the report, so every line
     * logs again after one: Facebook builds the search screen once at start, and a report taken after
     * a clear otherwise had no line for it (#285).
     */
    private static long shapesGeneration = -1;

    private PreSearchSections() {
    }

    /**
     * Injection point, in the pre-search section's item case, right after the module tree is read
     * off an entry's node. Logs both with Debug logging on, then answers the module to draw. Never throws.
     *
     * @param node   the entry's node, never null where the patch calls this.
     * @param module the module tree the row is drawn from, null when Facebook draws an empty row.
     * @return the module tree to draw, null for Facebook's empty row.
     */
    @Nullable
    public static Object entry(@Nullable Object node, @Nullable Object module) {
        form(node);
        log(node, module, true, null);
        return hides(node, module != null) ? null : module;
    }

    /**
     * Injection point in 584's item case, right after an entry's node is read and before Facebook
     * tests it for null and reads its module. Logs the node with Debug logging on, then answers the
     * node to draw. Never throws.
     *
     * @param node the entry's node, null when Facebook draws an empty row.
     * @return the node to draw, null for Facebook's empty row.
     */
    @Nullable
    public static Object node(@Nullable Object node) {
        return byNode(node, FROM_LIST);
    }

    /**
     * Injection point in the head builder (#285), right after it reads an entry's node and before
     * Facebook tests it for null. The head draws the first page of entries straight into the list,
     * never through the section, and skips an entry whose node is null. Never throws.
     *
     * @param node the entry's node, null when Facebook skips the entry.
     * @return the node to draw, null to skip the entry.
     */
    @Nullable
    public static Object headNode(@Nullable Object node) {
        return byNode(node, FROM_HEAD);
    }

    /**
     * Injection point in the null-state query's entry reader (#285), right after it reads an entry's
     * node as a {@link #NULL_STATE_NODE} and before Facebook tests it for null. That query's entries
     * are drawn straight into the list, and an entry whose node is null is left out. Never throws.
     *
     * @param node the entry's node, null when Facebook leaves the entry out.
     * @return the node to draw, null to leave the entry out.
     */
    @Nullable
    public static Object queryNode(@Nullable Object node) {
        return byNode(node, FROM_QUERY);
    }

    /**
     * Injection point in the section's build, right after it reads its paginated list and before it
     * hands the list to Facebook's paging (#235). A hidden row is drawn with no height, so a list whose
     * every row is hidden keeps its end in view, loads the next page, gets the same hidden rows back
     * and loops with a spinner under "No recent searches". While a hide switch is on and every row
     * loaded so far is hidden, this answers a copy of the list that says it has no next page. Any
     * visible row, every switch off, Hushfacebook paused or anything unreadable leaves Facebook's
     * list as it is. Never throws.
     *
     * @param list     the paginated list, null when the section has none.
     * @param accessor the name of the entry's no-argument node accessor, as the patch read it.
     * @return the list to page, Facebook's own unless every row of it is hidden.
     */
    @Nullable
    public static Object list(@Nullable Object list, @Nullable String accessor) {
        try {
            HookStatus.invoked(FAMILY);
            if (list == null || accessor == null || !Utils.settingsReady()) return list;
            boolean forYou = Settings.HIDE_SEARCH_FOR_YOU.get();
            boolean people = Settings.HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW.get();
            boolean reels = Settings.HIDE_SEARCH_REELS.get();
            Object stopped = withoutPaging(list, accessor, forYou, people, reels);
            if (stopped == list) return list;
            HookStatus.bound(FAMILY, HOOK);
            HookStatus.counted(FAMILY, PAGING_STOPPED);
            Logger.printDebug(() -> PAGING_STOPPED);
            return stopped;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return list;
        }
    }

    /**
     * Injection point where Facebook picks how the search screen before typing is built (#600),
     * handed Facebook's answer to whether it comes as one page the server draws whole. That page
     * holds For you and People you may know with nothing the app can tell apart, so on accounts
     * that get it neither switch reached them. While any of the three switches is on this answers
     * false, and Facebook builds the screen from its own rows, the ones the switches reach. All off,
     * settings not ready, or a failure, and Facebook's answer stands. Never throws.
     *
     * @param served whether Facebook would build the screen as one server-drawn page.
     * @return whether it does.
     */
    public static boolean serverPage(boolean served) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PAGE_HOOK);
            if (served) HookStatus.screenForm(FamilyNames.SCREEN_SEARCH, FORM_SERVER_PAGE);
            if (!served || !Utils.settingsReady()) return served;
            if (!Settings.HIDE_SEARCH_FOR_YOU.get() && !Settings.HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW.get()
                    && !Settings.HIDE_SEARCH_REELS.get()) {
                return served;
            }
            HookStatus.counted(FAMILY, OWN_ROWS_KEPT);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, PAGE_HOOK, failure);
            return served;
        }
    }

    /**
     * [list] itself, or a copy without paging when it has a next page, has rows, and every row is
     * one a switch hides (an entry with no node is drawn empty too). Reads nothing with all three off.
     */
    static Object withoutPaging(Object list, String accessor, boolean forYou, boolean people, boolean reels) throws Exception {
        if (!forYou && !people && !reels) return list;
        Class<?> type = list.getClass();
        if (!Boolean.TRUE.equals(type.getMethod("hasNextPage").invoke(list))) return list;
        Method rows = type.getMethod("underlyingList");
        Object loaded = rows.invoke(list);
        if (!(loaded instanceof List) || ((List<?>) loaded).isEmpty()) return list;
        for (Object entry : (List<?>) loaded) {
            if (entry == null) continue;
            Object node = entry.getClass().getMethod(accessor).invoke(entry);
            if (node != null && hidden(node, forYou, people, reels) == null) return list;
        }
        Object copy = copier(type, rows.getReturnType()).invoke(null, loaded);
        return type.isInstance(copy) ? copy : list;
    }

    /**
     * The static withoutPaging that copies a list of [type] without its paging. Through 589 the
     * section's list is a PaginableList, which has its own. 590 keeps the Kotlin class PaginableList
     * extends there instead, which has none, so PaginableList's own makes the copy: one of those is
     * one of [type] too, which [withoutPaging] checks before handing it back.
     */
    private static Method copier(Class<?> type, Class<?> rows) throws Exception {
        try {
            return type.getMethod("withoutPaging", rows);
        } catch (NoSuchMethodException missing) {
            return Class.forName(PAGINABLE_LIST, false, type.getClassLoader()).getMethod("withoutPaging", rows);
        }
    }

    private static Object byNode(@Nullable Object node, String from) {
        if (node != null) {
            form(node);
            log(node, null, false, from);
        }
        return hides(node, node != null) ? null : node;
    }

    /**
     * Tells the report which form of row [node] is: one with a type name, one 591 wraps without one
     * (#774), or neither. Never throws.
     */
    private static void form(@Nullable Object node) {
        if (node == null) return;
        try {
            HookStatus.screenForm(FamilyNames.SCREEN_SEARCH, FeedFilter.typeName(node) != null ? FORM_TYPED
                    : lightModules(node) != null ? FORM_WRAPPED : null);
        } catch (Throwable unreadable) {
            HookStatus.screenForm(FamilyNames.SCREEN_SEARCH, null);
        }
    }

    /** Whether a row that would be drawn from the node is one a switch hides. Counts it when it is. */
    private static boolean hides(@Nullable Object node, boolean drawn) {
        try {
            HookStatus.invoked(FAMILY);
            if (!drawn || !Utils.settingsReady()) return false;
            String hidden = hidden(node, Settings.HIDE_SEARCH_FOR_YOU.get(), Settings.HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW.get(),
                    Settings.HIDE_SEARCH_REELS.get());
            if (hidden == null) return false;
            HookStatus.bound(FAMILY, HOOK);
            HookStatus.counted(FAMILY, hidden);
            Logger.printDebug(() -> hidden + ", an empty row in its place");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }

    /**
     * What the node's entry is, as the line it's counted under, when its switch is on: its type, and
     * its module names, read whole, from its template when it has no {@code rendered_modules}, and
     * when the template names none, the module's name standing whole anywhere in it. Null for any
     * other entry, and nothing is read with all three off.
     */
    @Nullable
    static String hidden(@Nullable Object node, boolean forYou, boolean people, boolean reels) {
        if (!forYou && !people && !reels) return null;
        if (!NULL_STATE_NODE.equals(FeedFilter.typeName(node))) {
            String light = lightModules(node);
            return light == null ? null : byModules(light, forYou, people, reels);
        }
        String rendered = renderedModules(node);
        if (rendered != null) return byModules(rendered, forYou, people, reels);
        String hidden;
        String spelled = null;
        String modules = templateModules(node);
        if (modules != null) {
            hidden = byModules(modules, forYou, people, false);
        } else {
            // No module_name key either: the name can sit elsewhere in the template (#80).
            Set<String> names = templateNames(node);
            // No template to read at all: the node's own debug text still names the row (#80, 586).
            if (names.isEmpty()) {
                spelled = debugText(node);
                names = debugNames(spelled);
            }
            hidden = forYou && names.contains(FOR_YOU_MODULE) ? HIDDEN
                    : people && names.contains(PEOPLE_YOU_MAY_KNOW_MODULE) ? HIDDEN_PEOPLE : null;
        }
        // The reels grid's name isn't in capitals, so neither read above can hold it: its own read finds it.
        if (hidden == null && reels && namesReelsGrid(node, spelled)) hidden = HIDDEN_REELS;
        return hidden;
    }

    /** The line a row whose module names are [modules], comma-separated, is counted under while its switch is on, or null. */
    @Nullable
    private static String byModules(String modules, boolean forYou, boolean people, boolean reels) {
        for (String name : modules.split(",")) {
            String module = name.trim();
            if (forYou && FOR_YOU_MODULE.equals(module)) return HIDDEN;
            if (people && PEOPLE_YOU_MAY_KNOW_MODULE.equals(module)) return HIDDEN_PEOPLE;
            if (reels && reelsGrid(module)) return HIDDEN_REELS;
        }
        return null;
    }

    /**
     * Whether [module] names the grid of reels Facebook suggests before anything is typed: its parts
     * between underscores, read in any case, hold REEL or REELS and GRID, as {@link #REELS_GRID_MODULE}'s
     * do. A row of reel searches ("RECENT_REELS_SEARCHES") has no GRID and stays.
     */
    static boolean reelsGrid(@Nullable String module) {
        if (module == null) return false;
        boolean reel = false;
        boolean grid = false;
        for (String part : module.split("_")) {
            String word = part.toUpperCase(Locale.ROOT);
            if (word.equals("REEL") || word.equals("REELS")) reel = true;
            if (word.equals("GRID")) grid = true;
        }
        return reel && grid;
    }

    /**
     * Whether a node with no {@code rendered_modules} names the reels grid anywhere in its templates,
     * or, when it has none to read, in its debug text: a name read whole, in any case, that
     * {@link #reelsGrid} takes. [spelled] is the debug text when it was already read, null when not.
     */
    private static boolean namesReelsGrid(Object node, @Nullable String spelled) {
        List<String> templates = templates(node);
        for (String template : templates) {
            if (holdsReelsGrid(template)) return true;
        }
        if (!templates.isEmpty()) return false;
        return holdsReelsGrid(spelled != null ? spelled : debugText(node));
    }

    /** Whether [text] holds a name, read whole in any case, that {@link #reelsGrid} takes. */
    private static boolean holdsReelsGrid(@Nullable String text) {
        if (text == null) return false;
        Matcher found = ANY_CASE_NAME.matcher(text);
        while (found.find()) {
            if (reelsGrid(found.group())) return true;
        }
        return false;
    }

    /**
     * Logs the node, and the module unless {@code moduleRead} is false (584 hands over the node
     * alone), and which of Facebook's builders handed it over when {@code from} names one.
     */
    private static void log(@Nullable Object node, @Nullable Object module, boolean moduleRead, @Nullable String from) {
        if (!enabled()) return;
        startOverIfCleared();
        if (full) return;
        try {
            String nodeType = FeedFilter.typeName(node);
            // A node whose type can't be read may be released, and its strings aren't asked.
            String light = nodeType == null ? lightModules(node) : null;
            if (light != null) nodeType = LIGHT_NODE;
            String modules = light != null ? names(light) : nodeType == null ? "unread" : modules(node);
            String moduleName = !moduleRead ? "" : " module=" + (module == null ? "none" : name(FeedFilter.typeName(module)));
            String template = "";
            if (NULL_STATE_NODE.equals(nodeType) && renderedModules(node) == null) {
                String named = templateModules(node);
                template = " template_modules=" + (named == null ? "none" : names(named));
                Set<String> constants = named == null ? templateNames(node) : Collections.emptySet();
                if (!constants.isEmpty()) template += " template_names=" + names(String.join(",", constants));
                String text = named == null && constants.isEmpty() ? debugText(node) : null;
                if (text != null) {
                    Set<String> spelled = debugNames(text);
                    template += " debug_names=" + (spelled.isEmpty() ? "none" : names(String.join(",", spelled)));
                }
            }
            String source = from == null ? "" : " from=" + from;
            record("node=" + name(nodeType) + moduleName + " rendered_modules=" + modules + template + source);
        } catch (Throwable unreadable) {
            record("unreadable entry");
        }
    }

    private static boolean enabled() {
        try {
            return Utils.settingsReady() && BaseSettings.DEBUG.get();
        } catch (Throwable unavailable) {
            return false;
        }
    }

    /** The node's module names, comma-separated, "none" when it has none, or "unread". */
    private static String modules(Object node) {
        Object found = STRING_READERS.computeIfAbsent(node.getClass(), PreSearchSections::stringReader);
        if (!(found instanceof Method)) return "unread";
        Object value;
        try {
            value = ((Method) found).invoke(node, RENDERED_MODULES);
        } catch (Throwable failure) {
            return "unread";
        }
        if (!(value instanceof String)) return "none";
        return names((String) value);
    }

    /**
     * The {@code rendered_modules} string of a node Facebook wraps instead of building as a tree
     * (#774). 591 can answer such a wrapper, picked by the server: it has no {@code getTypeName()} and
     * no keyed readers, only the accessors of the interface it shares with the tree, and the one that
     * answers a string is {@code rendered_modules} (arm64 and armv7 LX/0cEV;->GiI, the store-less
     * build LX/10FM;->Gio). Null for a tree, or for a wrapper with no such accessor or several.
     */
    @Nullable
    static String lightModules(@Nullable Object node) {
        if (node == null) return null;
        Object found = LIGHT_READERS.computeIfAbsent(node.getClass(), PreSearchSections::lightReader);
        if (!(found instanceof Method)) return null;
        try {
            return (String) ((Method) found).invoke(node);
        } catch (Throwable failure) {
            return null;
        }
    }

    /** The one string accessor {@code type}'s interfaces declare, or false for a tree, none or several. */
    private static Object lightReader(Class<?> type) {
        try {
            type.getMethod("getTypeName");
            return Boolean.FALSE;
        } catch (NoSuchMethodException light) {
            // Not a tree, so its interface is all there is to read it by.
        }
        Method only = null;
        for (Class<?> from = type; from != null; from = from.getSuperclass()) {
            for (Class<?> face : from.getInterfaces()) {
                for (Method method : face.getMethods()) {
                    if (method.getReturnType() != String.class || method.getParameterTypes().length != 0) continue;
                    if (only != null && !only.getName().equals(method.getName())) return Boolean.FALSE;
                    only = method;
                }
            }
        }
        return only == null ? Boolean.FALSE : only;
    }

    /** The node's {@code rendered_modules} string as Facebook stores it, null when it has none or can't be read. */
    @Nullable
    private static String renderedModules(Object node) {
        Object found = STRING_READERS.computeIfAbsent(node.getClass(), PreSearchSections::stringReader);
        if (!(found instanceof Method)) return null;
        try {
            Object value = ((Method) found).invoke(node, RENDERED_MODULES);
            return value instanceof String ? (String) value : null;
        } catch (Throwable failure) {
            return null;
        }
    }

    /**
     * The module names the node's own template logs its rows under, comma-separated in the order they
     * first show, at most one past {@link #MAX_MODULES}. Null when the node isn't live, has no
     * template, or its template names no module.
     */
    @Nullable
    static String templateModules(Object node) {
        Set<String> names = new LinkedHashSet<>();
        for (String template : templates(node)) {
            Matcher found = TEMPLATE_MODULE.matcher(template);
            while (names.size() <= MAX_MODULES && found.find()) names.add(found.group(1));
        }
        return names.isEmpty() ? null : String.join(",", names);
    }

    /**
     * The constants the node's templates carry anywhere, in the order they first show, each one a
     * {@link #name}, at most {@link #MAX_TEMPLATE_NAMES}. Empty when the node isn't live or has no
     * template.
     */
    static Set<String> templateNames(Object node) {
        Set<String> names = new LinkedHashSet<>();
        for (String template : templates(node)) {
            Matcher found = TEMPLATE_CONSTANT.matcher(template);
            while (names.size() < MAX_TEMPLATE_NAMES && found.find()) {
                String constant = found.group();
                if (!"other".equals(name(constant))) names.add(constant);
            }
        }
        return names;
    }

    /**
     * The node's whole tree as Facebook spells it out, at most {@link #MAX_DEBUG_TEXT} characters of
     * it. Null when the node isn't live or the text can't be read. A reporter's For you and People you
     * may know rows on 586 carried no template bundle the patch could read (#80), and this text holds
     * whatever the row is drawn from.
     */
    @Nullable
    static String debugText(@Nullable Object node) {
        if (!PostDetails.isLiveTree(node)) return null;
        try {
            Object text = node.getClass().getMethod(DEBUG_TEXT).invoke(node);
            if (!(text instanceof String)) return null;
            String spelled = (String) text;
            return spelled.length() > MAX_DEBUG_TEXT ? spelled.substring(0, MAX_DEBUG_TEXT) : spelled;
        } catch (Throwable unreadable) {
            return null;
        }
    }

    /**
     * The module names in a node's debug [text]: those after a {@code module_name} key when it has
     * any, taken at their word, and otherwise every constant standing whole in it, each one a
     * {@link #name}. Empty for null.
     */
    static Set<String> debugNames(@Nullable String text) {
        Set<String> names = new LinkedHashSet<>();
        if (text == null) return names;
        Matcher keyed = TEMPLATE_MODULE.matcher(text);
        while (names.size() <= MAX_MODULES && keyed.find()) names.add(keyed.group(1));
        if (!names.isEmpty()) return names;
        Matcher found = TEMPLATE_CONSTANT.matcher(text);
        while (names.size() < MAX_TEMPLATE_NAMES && found.find()) {
            String constant = found.group();
            if (!"other".equals(name(constant))) names.add(constant);
        }
        return names;
    }

    /** The text of each of the node's templates, empty when it has none or isn't live. */
    private static List<String> templates(Object node) {
        Object view = PostDetails.tree(node, TEMPLATES_VIEW);
        List<?> bundles = view == null ? null : PostDetails.trees(view, TEMPLATE_BUNDLES);
        List<String> templates = new ArrayList<>();
        if (bundles == null) return templates;
        for (Object bundle : bundles) {
            String template = bundle == null ? null : PostDetails.string(bundle, TEMPLATE_TREE);
            if (template != null) templates.add(template);
        }
        return templates;
    }

    /** Module names for the log, each through {@link #name}, at most {@link #MAX_MODULES} of them. */
    private static String names(String value) {
        String[] parts = value.split(",", MAX_MODULES + 1);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < parts.length && i < MAX_MODULES; i++) names.add(name(parts[i].trim()));
        if (parts.length > MAX_MODULES) names.add("more");
        return String.join(",", names);
    }

    private static Object stringReader(Class<?> type) {
        try {
            Method method = type.getMethod("getCachedNullableString", int.class);
            return method.getReturnType() == String.class ? method : Boolean.FALSE;
        } catch (Throwable none) {
            return Boolean.FALSE;
        }
    }

    /** [name] when it's a name: a letter, then letters, digits and underscores, at most four digits. */
    static String name(@Nullable String name) {
        if (name == null) return "unreadable";
        if (name.isEmpty() || name.length() > MAX_NAME || !Character.isLetter(name.charAt(0))) return "other";
        int digits = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= '0' && c <= '9') {
                if (++digits > MAX_DIGITS) return "other";
            } else if (c != '_' && !(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')) {
                return "other";
            }
        }
        return name;
    }

    /** Forgets what was logged once a diagnostic clear started a new report. */
    private static void startOverIfCleared() {
        long current = HookStatus.generation();
        synchronized (shapes) {
            if (shapesGeneration == current) return;
            shapesGeneration = current;
            shapes.clear();
            budgetNoticed = false;
            full = false;
        }
    }

    private static void record(String shape) {
        synchronized (shapes) {
            if (shapes.contains(shape)) return;
            if (shapes.size() >= MAX_SHAPES) {
                if (budgetNoticed) return;
                budgetNoticed = true;
                full = true;
                shape = "more rows than the log keeps";
            } else {
                shapes.add(shape);
            }
        }
        String line = shape;
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, "PreSearchSections", () -> PREFIX + line);
    }

    /** Forgets what was logged, for tests. */
    static void forget() {
        synchronized (shapes) {
            shapes.clear();
            budgetNoticed = false;
            full = false;
        }
    }
}
