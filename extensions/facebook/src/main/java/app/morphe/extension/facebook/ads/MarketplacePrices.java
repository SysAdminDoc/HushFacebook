/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What a Marketplace listing's price says: that it's free, or that the number only stands in for a
 * price the seller doesn't want to give ($1, $123, $1,234, $1,111, $999,999).
 *
 * <p>Every tile of the home feed and of the home's own units carries {@code listing_price
 * {amount_with_offset, currency}} (S22, 590, 2026-12-22), the amount in the currency's smallest unit
 * as a string of digits: "100" is $1. A price without both, or one that isn't digits, is left alone.
 *
 * <p>Free listings stay in a search that asks for them, whatever the switch says: one with a top
 * price of zero, one for Facebook's free category (the Free stuff shortcut's link) or one with the
 * word free in its text, in any language the settings speak. {@link #searched} reads that off each
 * search as it goes out.
 */
final class MarketplacePrices {
    static final String CURRENCY = "currency";

    /**
     * The currencies whose amounts are whole, no smaller unit: Facebook's own currency table (591
     * {@code LX/0oPO;-><clinit>}) gives these an offset of 1, and TND 1000. All others have 100.
     */
    private static final Set<String> WHOLE = new HashSet<>(Arrays.asList(
            "CLP", "COP", "CRC", "HUF", "ISK", "IDR", "JPY", "KRW", "PYG", "TZS", "TWD", "VND", "IQD", "NTD"));
    private static final String THOUSANDTHS = "TND";

    /** The digits in a row a seller types for want of a price: 123, 1234 and on. */
    private static final String IN_A_ROW = "123456789";

    /** How many ones or digits in a row make a stand-in. 12 and 11 are prices people ask. */
    private static final int FEWEST_DIGITS = 3;

    /** How many nines make one: $99,999 is a car's price, $999,999 nobody's, and a whole currency needs more. */
    private static final int FEWEST_NINES = 6;
    private static final int FEWEST_NINES_WHOLE = 8;

    /** Free as people type it, a word of its own, in the languages the settings speak. */
    private static final Set<String> FREE_WORDS = new HashSet<>(Arrays.asList(
            "free", "gratis", "gratuit", "gratuite", "gratuits", "gratuites", "gratuito", "gratuita", "gratuitos",
            "gratuitas", "gratuiti", "grátis", "kostenlos", "umsonst", "verschenken", "ücretsiz", "bedava",
            "бесплатно", "даром", "безплатно", "безплатен", "безплатна", "مجانا", "مجاني", "مجانية"));

    /** The same where words run together or free is two words. */
    private static final String[] FREE_ANYWHERE = {"무료", "ฟรี", "miễn phí", "免费", "免費"};

    /** What a price says of its listing. */
    enum Kind { REAL, FREE, STAND_IN }

    /** Whether the last search that went out asks for free listings. */
    private static volatile boolean freeAsked;

    private MarketplacePrices() {
    }

    /**
     * What the price of [result], an edge, its node or a bare listing, says. The price is found
     * through objects only, so an edge that holds other listings is never judged by theirs.
     */
    static Kind kind(String s, MarketplaceSearchAds.Value result) {
        MarketplaceSearchAds.Value price = price(s, result, 0);
        if (price == null) return Kind.REAL;
        String amount = string(s, price.member(s, MarketplaceListingAge.AMOUNT));
        String currency = string(s, price.member(s, CURRENCY));
        return amount == null || currency == null ? Kind.REAL : kind(amount, currency);
    }

    /** What [amount] of [currency]'s smallest unit says. */
    static Kind kind(String amount, String currency) {
        if (amount.isEmpty() || amount.length() > 18) return Kind.REAL;
        for (int i = 0; i < amount.length(); i++) {
            if (amount.charAt(i) < '0' || amount.charAt(i) > '9') return Kind.REAL;
        }
        int first = 0;
        while (first < amount.length() && amount.charAt(first) == '0') first++;
        String number = amount.substring(first);
        if (number.isEmpty()) return Kind.FREE;
        String code = currency.toUpperCase(Locale.ROOT);
        boolean whole = WHOLE.contains(code);
        String cents = whole ? "" : THOUSANDTHS.equals(code) ? "000" : "00";
        // $12.34 is a price somebody worked out.
        if (!number.endsWith(cents)) return Kind.REAL;
        number = number.substring(0, number.length() - cents.length());
        return standsIn(number, whole) ? Kind.STAND_IN : Kind.REAL;
    }

    private static boolean standsIn(String number, boolean whole) {
        if (number.equals("1")) return true;
        if (number.length() < FEWEST_DIGITS) return false;
        return IN_A_ROW.startsWith(number) || all(number, '1')
                || number.length() >= (whole ? FEWEST_NINES_WHOLE : FEWEST_NINES) && all(number, '9');
    }

    private static boolean all(String number, char digit) {
        for (int i = 0; i < number.length(); i++) {
            if (number.charAt(i) != digit) return false;
        }
        return true;
    }

    /** The first listing_price object under [value], looking through objects only, or null. */
    @Nullable
    private static MarketplaceSearchAds.Value price(String s, MarketplaceSearchAds.Value value, int depth) {
        if (value.kind != '{' || depth > 6) return null;
        MarketplaceSearchAds.Value price = value.member(s, MarketplaceListingAge.LISTING_PRICE);
        if (price != null && price.kind == '{') return price;
        for (MarketplaceSearchAds.Value child : value.items) {
            MarketplaceSearchAds.Value found = price(s, child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    @Nullable
    private static String string(String s, @Nullable MarketplaceSearchAds.Value value) {
        return value == null || value.kind != '"' ? null : s.substring(value.start + 1, value.end - 1);
    }

    /** Whether the search on screen asks for free listings, as its last request said. */
    static boolean freeAsked() {
        return freeAsked;
    }

    /**
     * Reads what a search asks for off [variables], its request's variables as JSON. A page of
     * results ([results]) that doesn't ask for free listings says so too. A request that can't be
     * read counts as asking, so free listings stay. Answers what the log says of it.
     */
    static String searched(String variables, boolean results) {
        List<String> named = new ArrayList<>();
        boolean asks;
        try {
            MarketplaceSearchAds.Value root = MarketplaceSearchAds.Parser.whole(variables);
            asks = asks(variables, root, "", named);
        } catch (Exception unreadable) {
            asks = true;
            named.add("unreadable");
        }
        if (asks || results) freeAsked = asks;
        return (asks ? "it asks for free listings" : "it doesn't ask for free listings")
                + (named.isEmpty() ? "" : " (" + String.join(", ", named) + ")");
    }

    /**
     * Whether [value], a request's member [name] or something in it, asks for free listings: a top
     * price of zero, the free category by name, or a query text with the word free in it. The price
     * and category members it reads go in [named], by name and by whether they hold zero, free,
     * something else or nothing, never by value.
     */
    private static boolean asks(String s, MarketplaceSearchAds.Value value, String name, List<String> named) {
        if (value.kind == '{' || value.kind == '[') {
            boolean asks = false;
            for (int i = 0; i < value.items.size(); i++) {
                String inner = value.kind == '[' ? name
                        : s.substring(value.names.get(i)[0], value.names.get(i)[1]).toLowerCase(Locale.ROOT);
                asks |= asks(s, value.items.get(i), inner, named);
            }
            return asks;
        }
        String text = value.kind == '"' ? s.substring(value.start + 1, value.end - 1) : s.substring(value.start, value.end);
        if (name.contains("price")) {
            boolean zero = text.equals("0");
            note(named, name, zero ? "zero" : text.isEmpty() || text.equals("null") ? "nothing" : "a price");
            return zero && (name.contains("max") || name.contains("upper"));
        }
        if (name.contains("seo") || name.contains("category") || name.contains("vanity")) {
            boolean free = text.equalsIgnoreCase("free") || text.toLowerCase(Locale.ROOT).endsWith("/free");
            note(named, name, free ? "free" : text.isEmpty() || text.equals("null") ? "nothing" : "something");
            return free;
        }
        return name.contains("query") && value.kind == '"'
                && saysFree(MarketplaceSearchSyntax.Json.unescape(s, value.start + 1, value.end - 1));
    }

    private static void note(List<String> named, String name, String holds) {
        String said = name + "=" + holds;
        if (named.size() < 12 && !named.contains(said)) named.add(said);
    }

    /** Whether [text], what someone searched for, has free in it as a word of its own. */
    static boolean saysFree(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String word : lower.split("[^\\p{L}\\p{M}\\p{N}-]+")) {
            if (FREE_WORDS.contains(word)) return true;
        }
        for (String free : FREE_ANYWHERE) {
            if (lower.contains(free)) return true;
        }
        return false;
    }

    static void forget() {
        freeAsked = false;
    }
}
