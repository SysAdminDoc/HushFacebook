/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Debug-only: how a Marketplace search opens and what it asks for (#805), one line for each search
 * page React Native opens and one for each query that brings results.
 *
 * <p>{@link MarketplaceFilterMemory} depends on which of the two comes first and on where a search
 * says it came from, and the page behind the search box isn't in the APK (Facebook downloads its
 * code), so only a phone's log can say when that changes. A line holds the names of the parameters, the surface, the request type and which filters
 * are picked. What was searched for, places, ids and every other value stay out of it.
 *
 * <p>Nothing here changes an address or a request.
 */
public final class MarketplaceFilterTrace {
    static final String PREFIX = "Marketplace search: ";
    private static final String SOURCE = "MarketplaceFilterTrace";

    /** What every page of search results' address starts with, after {@link #SCHEME} when it has one. */
    private static final String ROUTE = "/marketplace_search";
    /** Facebook's own scheme as its navigation module puts it in front of an address. */
    private static final String SCHEME = "fb:/";
    private static final int MAX_ADDRESS_CHARS = 64 * 1024;
    private static final int MAX_WORD_CHARS = 64;
    private static final int MAX_NAMES = 128;

    /** An address's filters, and a request's for the same ones. */
    private static final String[] ADDRESS_FILTERS = {
            "min_price", "max_price", "sort_by", "item_condition", "conditions", "days_since_listed", "availability",
    };
    private static final String[] REQUEST_FILTERS = {
            "filter_price_lower_bound", "filter_price_upper_bound", "commerce_search_sort_by",
            "commerce_search_and_rp_condition", "commerce_search_and_rp_ctime_days",
            "commerce_search_and_rp_available", "commerce_search_and_rp_in_stock_v2",
    };
    /** What Facebook sends for a filter nobody picked. A request names all of them every time. */
    private static final Map<String, String> UNPICKED = new HashMap<>();

    static {
        UNPICKED.put("min_price", "0");
        UNPICKED.put("max_price", "214748364700");
        UNPICKED.put("sort_by", "best_match");
        UNPICKED.put("availability", "in%20stock");
        UNPICKED.put("filter_price_lower_bound", "0");
        UNPICKED.put("filter_price_upper_bound", "214748364700");
        UNPICKED.put("commerce_search_sort_by", "best_match");
        UNPICKED.put("commerce_search_and_rp_available", "true");
    }

    private MarketplaceFilterTrace() {
    }

    /**
     * React Native's navigation module was handed [url] to open. Asked before {@link
     * MarketplaceFilterMemory} puts any filter in it, so the line says what Facebook wrote. Never throws.
     */
    static void routeOpened(@Nullable String url) {
        try {
            if (url == null) return;
            int path = url.startsWith(SCHEME) ? SCHEME.length() : 0;
            if (!url.startsWith(ROUTE, path) || !enabled()) return;
            log(opened(url, path));
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SPONSORED_MARKETPLACE, "Marketplace search address", failure);
        }
    }

    /**
     * [query], one of Marketplace search's, is about to go out with [body]. Asked before anything in
     * the body is rewritten, so the line says what Facebook wrote.
     */
    static void request(String query, String body) {
        if (!enabled()) return;
        log("asked " + query + " " + asked(body));
    }

    private static boolean enabled() {
        try {
            return Utils.settingsReady() && BaseSettings.DEBUG.get();
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private static void log(String line) {
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE, () -> PREFIX + line);
    }

    /** The line for [url], whose path starts at [path]. */
    private static String opened(String url, int path) {
        int end = url.indexOf('?', path);
        if (end < 0) end = url.length();
        String page = "opened /" + word(url.substring(path + 1, end));
        if (url.length() > MAX_ADDRESS_CHARS) return page + ", its address is too long to read";
        List<String> names = new ArrayList<>();
        List<String> filters = new ArrayList<>();
        String surface = null;
        String type = null;
        for (int at = end + 1; at < url.length(); ) {
            int next = url.indexOf('&', at);
            if (next < 0) next = url.length();
            int equals = url.indexOf('=', at);
            // A part with no value could be the rest of a text nobody encoded, so it isn't printed.
            boolean named = equals >= 0 && equals < next;
            String name = named ? word(url.substring(at, equals)) : "?";
            names.add(name);
            if (named) {
                String value = url.substring(equals + 1, next);
                if (name.equals("referralSurface")) surface = word(value);
                if (name.equals("query_type")) type = word(value);
                if (pickedInAddress(name, value)) filters.add(name);
            }
            at = next + 1;
        }
        return page + " " + summary(surface, type, filters) + " names=" + list(names);
    }

    /** What [body]'s variables say, or that they couldn't be read. */
    private static String asked(String body) {
        try {
            if (body.length() > MarketplaceAdFilter.MAX_BODY_CHARS) return "unread, its body is too long";
            int[] range = MarketplaceAdFilter.variablesParameter(body);
            MarketplaceAdFilter.Decoded decoded =
                    range == null ? null : MarketplaceAdFilter.Decoded.of(body, range[0], range[1]);
            if (decoded == null) return "unread, it has no variables";
            String text = new String(decoded.bytes, 0, decoded.length, StandardCharsets.UTF_8);
            MarketplaceSearchAds.Value variables = MarketplaceSearchAds.Parser.whole(text);
            MarketplaceSearchAds.Value params = member(text, variables, "params");
            MarketplaceSearchAds.Value browse = member(text, params, "browse_request_params");
            MarketplaceSearchAds.Value custom = member(text, params, "custom_request_params");
            List<String> filters = new ArrayList<>();
            for (String filter : REQUEST_FILTERS) {
                if (pickedInRequest(text, browse, filter)) filters.add(filter);
            }
            return summary(tag(text, custom, "referral_surface"), tag(text, custom, "request_type"), filters)
                    + " names=" + names(text, variables) + " browse=" + names(text, browse) + " custom=" + names(text, custom);
        } catch (Throwable unreadable) {
            return "unread, its variables aren't well formed";
        }
    }

    private static String summary(@Nullable String surface, @Nullable String type, List<String> filters) {
        return "surface=" + (surface == null ? "none" : surface) + " type=" + (type == null ? "none" : type)
                + " filters=" + (filters.isEmpty() ? "none" : list(filters));
    }

    @Nullable
    private static MarketplaceSearchAds.Value member(String text, @Nullable MarketplaceSearchAds.Value object, String name) {
        return object == null ? null : object.member(text, name);
    }

    /** The word [object] holds under [name], or null when it holds nothing there. */
    @Nullable
    private static String tag(String text, @Nullable MarketplaceSearchAds.Value object, String name) {
        MarketplaceSearchAds.Value value = member(text, object, name);
        String scalar = value == null ? "null" : scalar(text, value);
        return scalar.equals("null") ? null : word(scalar);
    }

    /** [value] as the JSON has it, without the quotes of a string. */
    static String scalar(String text, MarketplaceSearchAds.Value value) {
        return value.kind == '"' ? text.substring(value.start + 1, value.end - 1) : text.substring(value.start, value.end);
    }

    /** Whether [value] is one somebody picked for the filter [name]. */
    static boolean picked(String name, String value) {
        return !value.isEmpty() && !value.equals("null") && !value.equals("[]") && !value.equals("{}")
                && !value.equalsIgnoreCase(UNPICKED.get(name));
    }

    /** Whether an address's parameter [name] is a filter, and [value], as the address has it, a picked one. */
    static boolean pickedInAddress(String name, String value) {
        return contains(ADDRESS_FILTERS, name) && picked(name, value);
    }

    /** Whether a request's [browse] has any filter picked. */
    static boolean pickedInRequest(String text, MarketplaceSearchAds.Value browse) {
        for (String filter : REQUEST_FILTERS) {
            if (pickedInRequest(text, browse, filter)) return true;
        }
        return false;
    }

    private static boolean pickedInRequest(String text, @Nullable MarketplaceSearchAds.Value browse, String filter) {
        MarketplaceSearchAds.Value value = member(text, browse, filter);
        return value != null && picked(filter, scalar(text, value));
    }

    /** The names of [object]'s members, or none. */
    private static String names(String text, @Nullable MarketplaceSearchAds.Value object) {
        List<String> names = new ArrayList<>();
        if (object != null) {
            for (int[] at : object.names) names.add(word(text.substring(at[0], at[1])));
        }
        return names.isEmpty() ? "none" : list(names);
    }

    private static String list(List<String> names) {
        int shown = Math.min(names.size(), MAX_NAMES);
        String joined = String.join(",", names.subList(0, shown));
        return shown == names.size() ? joined : joined + ",+" + (names.size() - shown);
    }

    private static boolean contains(String[] names, String name) {
        for (String known : names) {
            if (known.equals(name)) return true;
        }
        return false;
    }

    /**
     * [text] when it's one word of ASCII letters, digits and underscores that isn't a number, as
     * Facebook's own names are, else "?". A search, a place, an id or an address isn't.
     */
    private static String word(String text) {
        if (text.isEmpty() || text.length() > MAX_WORD_CHARS) return "?";
        boolean letter = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean ascii = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
            if (!ascii && !(c >= '0' && c <= '9')) return "?";
            letter |= ascii;
        }
        return letter ? text : "?";
    }
}
