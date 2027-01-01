/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Remember Marketplace filters (#805): the price, sort order, condition, date listed and
 * availability picked on one Marketplace search are on again in the next one, after a restart too.
 *
 * <p>Facebook keeps them in the results page alone. A search from the search box goes out in two
 * steps: its first page of results is asked for ahead of time, while the words are being typed or
 * right before the page opens, and then the page's address is opened. The page shows the answer it
 * was handed without comparing it with its address, and reads its filter chips from the address. So
 * the picks go into both, and an address only ever gets what the answer waiting for it was asked
 * with: {@link #request} writes down what each text went out with, and {@link #routeOpened} follows
 * that, even when the switch or the picks have changed since.
 *
 * <p>An address says how its answer was asked for. Facebook keeps an answer it fetched ahead for 15
 * minutes and names its kind in the address of a search that uses it, so there are two lists, one
 * for each kind ({@link #PREFETCHED} and {@link #PRELOADED}). Once an address has been read here it
 * says {@link #FROM_CACHE}, Facebook's own word for an answer that was already loaded. A page that
 * Android rebuilds later asks for its results by itself with the kind its address has, so that word
 * tells such a request from one that's ahead of its address, and it goes out as it came.
 *
 * <p>Results after the first page are asked for with what the first answer was asked with, before
 * any of this, so they follow the same lists. A page searches again on its own once somebody picks
 * or clears a filter, with the surface {@link #PAGE}, and that's where the picks are learned.
 *
 * <p>A recent search with new listings since the last time opens a page that leaves the filters in
 * its address alone: no chip, an empty Filters page. Asked for with filters it showed fewer listings
 * than its row promised, or none, with nothing saying why, so it goes out as it came ({@link #row}).
 *
 * <p>The place, the distance and the delivery choice are left to Facebook, which keeps those itself.
 */
public final class MarketplaceFilterMemory {
    static final String SOURCE = "MarketplaceFilterMemory";
    static final String PREFIX = "Marketplace filters: ";

    private static final String HEAD = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String APP = "MarketplaceSearchAppQuery";
    private static final String PARALLEL = "MarketplaceSearchAppParallelFetchQuery";
    private static final String NEXT_PAGE = "MarketplaceSearchFeedPaginationQuery";

    /** The two pages of search results, as their addresses name them. */
    private static final String ROUTE = "/marketplace_search";
    private static final String COMPOSER_ROUTE = "/marketplace_search_bottom_composer";
    /** Facebook's own scheme as its navigation module puts it in front of an address. */
    private static final String SCHEME = "fb:/";

    /** Where a search says it came from: the search box, a recent search with a badge, a results page. */
    private static final String TYPED = "search_typeahead";
    private static final String BADGED = "badged_recent_search";
    private static final String PAGE = "search";

    /** The two kinds of request that go out ahead of an address, by how the kind's name starts. */
    private static final String PREFETCH = "prefetch";
    private static final String PRELOAD = "preload";
    /** The kinds a recent search is asked for with from its row: while the rows show, and under the finger. */
    private static final String ROWS = "prefetch_nullstate";
    private static final String PRESSED = "preload_onpressin";
    /** The kind an address has when its answer is already there. */
    static final String FROM_CACHE = "preload_cache";

    private static final int MAX_ADDRESS_CHARS = 64 * 1024;
    /** The most texts each list remembers. Facebook asks for a few with each word typed. */
    static final int MAX_TEXTS = 512;
    private static final long DAY = 86_400_000L;

    /** Null asks {@link #inBuild}, which the patch answers. */
    @Nullable
    static volatile Boolean inBuildForTests;

    /** What each text's request went out with, by the kind of the request. */
    private static final Map<String, Filters> PREFETCHED = texts();
    private static final Map<String, Filters> PRELOADED = texts();
    /** Whether the results page on screen has filters on, or null when nothing has said. */
    @Nullable
    private static Boolean shown;

    private MarketplaceFilterMemory() {
    }

    private static Map<String, Filters> texts() {
        return new LinkedHashMap<String, Filters>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Filters> eldest) {
                return size() > MAX_TEXTS;
            }
        };
    }

    /**
     * Whether every address React Native opens comes through {@link #routeOpened}. The patch turns
     * this into true once it hooked them all: a search can't go out with filters its page won't show.
     */
    static boolean inBuild() {
        return false;
    }

    private static boolean installed() {
        Boolean forced = inBuildForTests;
        return forced != null ? forced : inBuild();
    }

    private static boolean on() {
        return Utils.settingsReady() && !HushfacebookPause.isPaused() && Settings.REMEMBER_MARKETPLACE_FILTERS.get();
    }

    /** Forgets what went out and what's shown, as a new process would. */
    static synchronized void forget() {
        PREFETCHED.clear();
        PRELOADED.clear();
        shown = null;
    }

    /**
     * Injection point, where React Native's navigation module is handed the address of a page to
     * open. Answers the address to open: a search from the search box with the filters its answer was
     * asked with, anything else as it came. Never throws.
     */
    @Nullable
    public static String routeOpened(@Nullable String url) {
        MarketplaceFilterTrace.routeOpened(url);
        try {
            if (url == null || !installed()) return url;
            int query = searchQuery(url);
            return query < 0 ? url : opened(url, query, on());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SPONSORED_MARKETPLACE, "Marketplace search filters", failure);
            return url;
        }
    }

    /** Where the parameters of [url] start when it's a page of search results, or -1. */
    private static int searchQuery(String url) {
        int path = url.startsWith(SCHEME) ? SCHEME.length() : 0;
        if (!url.startsWith(ROUTE, path) || url.length() > MAX_ADDRESS_CHARS) return -1;
        int mark = url.indexOf('?', path);
        if (mark < 0) return -1;
        String page = url.substring(path, mark);
        return page.equals(ROUTE) || page.equals(COMPOSER_ROUTE) ? mark + 1 : -1;
    }

    private static synchronized String opened(String url, int query, boolean on) throws UnsupportedEncodingException {
        if (!on && PREFETCHED.isEmpty() && PRELOADED.isEmpty()) return url;
        List<String> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        boolean picked = false;
        for (String part : url.substring(query).split("&", -1)) {
            int equals = part.indexOf('=');
            String name = equals < 0 ? part : part.substring(0, equals);
            String value = equals < 0 ? null : part.substring(equals + 1);
            names.add(name);
            values.add(value);
            picked |= value != null && MarketplaceFilterTrace.pickedInAddress(name, value);
        }
        shown = picked;
        String words = decoded(value(names, values, "query"));
        String surface = decoded(value(names, values, "referralSurface"));
        String kind = decoded(value(names, values, "query_type"));
        Map<String, Filters> asked = asked(kind);
        if (picked || words == null || asked == null || !fromSearchBox(surface)) return url;
        Filters filters = asked.get(key(surface, words));
        // Off, only an answer that already went out with filters still opens with them.
        if (!on && (filters == null || filters.isEmpty())) return url;
        if (filters == null) filters = Filters.NONE;
        shown = !filters.isEmpty();
        set(names, values, "query_type", FROM_CACHE);
        for (Map.Entry<String, String> pick : filters.picks.entrySet()) {
            set(names, values, pick.getKey(), URLEncoder.encode(pick.getValue(), "UTF-8").replace("+", "%20"));
        }
        StringBuilder out = new StringBuilder(url.length() + 128).append(url, 0, query);
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) out.append('&');
            out.append(names.get(i));
            if (values.get(i) != null) out.append('=').append(values.get(i));
        }
        log("opened a search with " + filters.names());
        return out.toString();
    }

    @Nullable
    private static String value(List<String> names, List<String> values, String name) {
        int at = names.indexOf(name);
        return at < 0 ? null : values.get(at);
    }

    private static void set(List<String> names, List<String> values, String name, String value) {
        int at = names.indexOf(name);
        if (at >= 0) {
            values.set(at, value);
        } else {
            names.add(name);
            values.add(value);
        }
    }

    @Nullable
    private static String decoded(@Nullable String value) throws UnsupportedEncodingException {
        return value == null ? null : URLDecoder.decode(value, "UTF-8");
    }

    private static boolean fromSearchBox(@Nullable String surface) {
        return TYPED.equals(surface) || BADGED.equals(surface);
    }

    /** Whether a request of [kind] is for a recent search's row with a badge, whose page shows no filters. */
    private static boolean row(String surface, String kind) {
        return BADGED.equals(surface) && (kind.startsWith(ROWS) || kind.equals(PRESSED));
    }

    /** The list a request or an address of [kind] belongs to, or null when nothing goes out ahead of it. */
    @Nullable
    private static Map<String, Filters> asked(@Nullable String kind) {
        if (kind == null) return null;
        return kind.startsWith(PREFETCH) ? PREFETCHED : kind.startsWith(PRELOAD) ? PRELOADED : null;
    }

    /** A text's name in the lists. Facebook keeps a badged recent search's answer apart, so they do too. */
    private static String key(String surface, String words) {
        return (surface.equals(BADGED) ? "b:" : "t:") + words;
    }

    /**
     * [query], one of Marketplace search's, is about to go out with [body]. Answers the body to send:
     * a search from the search box that goes out ahead of its address with the remembered filters, and
     * the next page of one with the filters its first page had. Everything else as it came, and so is
     * anything that can't be read. Asked before anything else rewrites the search's words.
     */
    static String request(String query, String body) {
        boolean first = query.equals(HEAD) || query.equals(APP) || query.equals(PARALLEL);
        if (!first && !query.equals(NEXT_PAGE)) return body;
        try {
            return installed() ? asked(query, first, body, on(), System.currentTimeMillis()) : body;
        } catch (Exception unreadable) {
            log(query + ": its variables can't be read (" + unreadable.getClass().getSimpleName() + "), it went out as it was.");
            return body;
        }
    }

    private static synchronized String asked(String query, boolean first, String body, boolean on, long now) throws Exception {
        if (!on && PREFETCHED.isEmpty() && PRELOADED.isEmpty()) return body;
        if (body.length() > MarketplaceAdFilter.MAX_BODY_CHARS) return body;
        int[] range = MarketplaceAdFilter.variablesParameter(body);
        MarketplaceAdFilter.Decoded decoded = range == null ? null : MarketplaceAdFilter.Decoded.of(body, range[0], range[1]);
        if (decoded == null) return body;
        String text = new String(decoded.bytes, 0, decoded.length, StandardCharsets.UTF_8);
        MarketplaceSearchAds.Value variables = MarketplaceSearchAds.Parser.whole(text);
        MarketplaceSearchAds.Value params = member(text, variables, "params");
        MarketplaceSearchAds.Value browse = member(text, params, "browse_request_params");
        MarketplaceSearchAds.Value custom = member(text, params, "custom_request_params");
        String surface = string(text, member(text, custom, "referral_surface"));
        String kind = string(text, member(text, custom, "request_type"));
        if (browse == null || browse.kind != '{') return body;
        boolean picked = MarketplaceFilterTrace.pickedInRequest(text, browse);
        if (PAGE.equals(surface)) {
            if (on) learn(query, Filters.inRequest(text, browse), picked);
            shown = picked;
            return body;
        }
        if (FROM_CACHE.equals(kind)) {
            if (first) shown = picked;
            return body;
        }
        String words = string(text, member(text, member(text, params, "bqf"), "query"));
        Map<String, Filters> list = asked(kind);
        if (words == null || list == null || !fromSearchBox(surface)) return body;
        String key = key(surface, words);
        if (first && (!on || row(surface, kind))) {
            // This answer comes without them, whatever an earlier one for the text had.
            list.remove(key);
            return body;
        }
        Filters filters = first ? !picked ? Filters.parse(Settings.MARKETPLACE_FILTERS_KEPT.savedValue()) : Filters.NONE
                : picked ? Filters.NONE : list.get(key);
        // Until the filters are in, the text counts as sent without them.
        if (first) list.put(key, Filters.NONE);
        if (filters == null || filters.isEmpty()) return body;
        browse.replace(filters.into(text, browse, now));
        StringBuilder edited = new StringBuilder(text.length() + 256);
        variables.write(text, edited);
        String sent = body.substring(0, range[0]) + URLEncoder.encode(edited.toString(), "UTF-8") + body.substring(range[1]);
        if (first) list.put(key, filters);
        log(query + " went out with " + filters.names());
        return sent;
    }

    /**
     * A results page searched again with [filters], and with a filter on when [picked]. They're the
     * ones to put back from now on. A search with none on clears them only when the page had some, so
     * a search a page runs for another reason keeps them.
     */
    private static void learn(String query, Filters filters, boolean picked) {
        if (!picked && !Boolean.TRUE.equals(shown)) return;
        String kept = filters.toString();
        if (kept.equals(Settings.MARKETPLACE_FILTERS_KEPT.savedValue())) return;
        Settings.MARKETPLACE_FILTERS_KEPT.save(kept);
        log(query + " changed what's remembered to " + filters.names());
    }

    @Nullable
    private static MarketplaceSearchAds.Value member(String text, @Nullable MarketplaceSearchAds.Value object, String name) {
        return object == null ? null : object.member(text, name);
    }

    @Nullable
    private static String string(String text, @Nullable MarketplaceSearchAds.Value value) {
        return value == null || value.kind != '"' ? null
                : MarketplaceSearchSyntax.Json.unescape(text, value.start + 1, value.end - 1);
    }

    /** Names and counts only: a price somebody picked stays out of the log. */
    private static void log(String line) {
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE, () -> PREFIX + line);
    }

    /** The filters somebody picked, each under its name in an address and with the value it has there. */
    static final class Filters {
        static final Filters NONE = new Filters(new LinkedHashMap<>());

        private static final String MIN_PRICE = "min_price";
        private static final String MAX_PRICE = "max_price";
        private static final String SORT = "sort_by";
        private static final String CONDITION = "item_condition";
        private static final String DAYS = "days_since_listed";
        private static final String AVAILABILITY = "availability";
        private static final String OUT_OF_STOCK = "out of stock";

        /** What each filter's value has to look like, in the order they're written down. */
        private static final Map<String, Pattern> SHAPES = new LinkedHashMap<>();

        static {
            SHAPES.put(MIN_PRICE, Pattern.compile("[0-9]{1,15}"));
            SHAPES.put(MAX_PRICE, Pattern.compile("[0-9]{1,15}"));
            SHAPES.put(SORT, Pattern.compile("[a-z0-9_]{1,40}"));
            SHAPES.put(CONDITION, Pattern.compile("[a-z0-9_]{1,40}(;[a-z0-9_]{1,40}){0,19}"));
            SHAPES.put(DAYS, Pattern.compile("[0-9]{1,3}"));
            SHAPES.put(AVAILABILITY, Pattern.compile(OUT_OF_STOCK));
        }

        final Map<String, String> picks;

        private Filters(Map<String, String> picks) {
            this.picks = picks;
        }

        boolean isEmpty() {
            return picks.isEmpty();
        }

        /** Keeps [value] for the filter [name] when it's one of the shape Facebook gives it. */
        private static void add(Map<String, String> picks, String name, @Nullable String value) {
            Pattern shape = SHAPES.get(name);
            if (value != null && shape != null && shape.matcher(value).matches()) picks.put(name, value);
        }

        /** What {@link #toString} wrote down. A part that isn't a filter of the right shape is dropped. */
        static Filters parse(@Nullable String kept) {
            if (kept == null || kept.isEmpty()) return NONE;
            Map<String, String> picks = new LinkedHashMap<>();
            for (String part : kept.split("&")) {
                int equals = part.indexOf('=');
                if (equals > 0) add(picks, part.substring(0, equals), part.substring(equals + 1));
            }
            return new Filters(picks);
        }

        /** The filters picked in a request's [browse], under the names and with the values of an address. */
        static Filters inRequest(String s, MarketplaceSearchAds.Value browse) {
            Map<String, String> picks = new LinkedHashMap<>();
            add(picks, MIN_PRICE, picked(s, browse, "filter_price_lower_bound"));
            add(picks, MAX_PRICE, picked(s, browse, "filter_price_upper_bound"));
            String sort = picked(s, browse, "commerce_search_sort_by");
            add(picks, SORT, sort == null ? null : sort.toLowerCase(Locale.ROOT));
            MarketplaceSearchAds.Value conditions = browse.member(s, "commerce_search_and_rp_condition");
            if (conditions != null && conditions.kind == '[' && !conditions.items.isEmpty()) {
                List<String> each = new ArrayList<>();
                for (MarketplaceSearchAds.Value condition : conditions.items) {
                    each.add(MarketplaceFilterTrace.scalar(s, condition));
                }
                add(picks, CONDITION, String.join(";", each));
            }
            // The days of the last n days and today, as numbers since 1970, for a listing at most n days old.
            String days = picked(s, browse, "commerce_search_and_rp_ctime_days");
            if (days != null) add(picks, DAYS, Integer.toString(days.split(";").length - 1));
            if ("false".equals(picked(s, browse, "commerce_search_and_rp_available"))) add(picks, AVAILABILITY, OUT_OF_STOCK);
            return new Filters(picks);
        }

        @Nullable
        private static String picked(String s, MarketplaceSearchAds.Value browse, String name) {
            MarketplaceSearchAds.Value value = browse.member(s, name);
            if (value == null) return null;
            String scalar = MarketplaceFilterTrace.scalar(s, value);
            return MarketplaceFilterTrace.picked(name, scalar) ? scalar : null;
        }

        /** [browse], a request with no filter picked, with these in it as Facebook writes them at [now]. */
        String into(String s, MarketplaceSearchAds.Value browse, long now) {
            Map<String, String> fields = new LinkedHashMap<>();
            for (int i = 0; i < browse.items.size(); i++) {
                MarketplaceSearchAds.Value item = browse.items.get(i);
                fields.put(s.substring(browse.names.get(i)[0], browse.names.get(i)[1]), s.substring(item.start, item.end));
            }
            for (Map.Entry<String, String> pick : picks.entrySet()) {
                String value = pick.getValue();
                switch (pick.getKey()) {
                    case MIN_PRICE: fields.put("filter_price_lower_bound", number(value)); break;
                    case MAX_PRICE: fields.put("filter_price_upper_bound", number(value)); break;
                    case SORT: fields.put("commerce_search_sort_by", '"' + value.toUpperCase(Locale.ROOT) + '"'); break;
                    case CONDITION:
                        fields.put("commerce_search_and_rp_condition", "[\"" + value.replace(";", "\",\"") + "\"]");
                        break;
                    case DAYS:
                        fields.put("commerce_search_and_rp_ctime_days", '"' + days(Integer.parseInt(value), now) + '"');
                        break;
                    default:
                        fields.put("commerce_search_and_rp_available", "false");
                        fields.put("commerce_search_and_rp_in_stock_v2", "\"\"");
                }
            }
            StringBuilder out = new StringBuilder(256).append('{');
            for (Map.Entry<String, String> field : fields.entrySet()) {
                if (out.length() > 1) out.append(',');
                out.append('"').append(field.getKey()).append("\":").append(field.getValue());
            }
            return out.append('}').toString();
        }

        /** [digits] as JSON has a number: no zero in front. */
        private static String number(String digits) {
            return Long.toString(Long.parseLong(digits));
        }

        private static String days(int back, long now) {
            long today = Math.floorDiv(now, DAY);
            StringBuilder out = new StringBuilder();
            for (int day = 0; day <= back; day++) {
                if (day > 0) out.append(';');
                out.append(today - day);
            }
            return out.toString();
        }

        /** The names, for the log. */
        String names() {
            return picks.isEmpty() ? "no filters" : String.join(",", picks.keySet());
        }

        /** These as they're kept in the settings: an address's own words, {@code min_price=1000&sort_by=price_ascend}. */
        @Override
        public String toString() {
            StringBuilder out = new StringBuilder();
            for (String name : SHAPES.keySet()) {
                String value = picks.get(name);
                if (value != null) out.append(out.length() > 0 ? "&" : "").append(name).append('=').append(value);
            }
            return out.toString();
        }
    }
}
