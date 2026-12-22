/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.feed.PostWords;
import app.morphe.extension.facebook.settings.Settings;

/**
 * Sellers to hide, under Marketplace: the sellers whose listings stay out of the home feed and
 * search. A tile names its seller by number only, so a seller is picked from the listings opened
 * since Facebook started: a listing's own page says the seller's number and name. Those are kept in
 * memory alone. The picked ones are saved, a line each, the number and then the name.
 */
public final class MarketplaceSellers {
    /** The seller of a listing, as search answers and a listing's page name them. */
    static final String SELLER = "marketplace_listing_seller";
    /** What a tile of the home feed says about itself, its seller's number among it. */
    static final String SIGNALS = "csr_signals";
    static final String SELLER_ID = "seller_id";
    static final String NAME = "name";
    /** What a search result is reported by, in base64, with its seller's number in it. */
    static final String REPORTABLE_ID = "reportable_id";

    /** The most sellers remembered from opened listings, the oldest leaving first. */
    static final int MAX_SEEN = 20;
    /** The most sellers that can be picked. */
    public static final int MAX_HIDDEN = 100;
    /**
     * The room the picked sellers take in a settings file, as {@link PostWords#encodedBytes} counts
     * it. It holds {@link #MAX_HIDDEN} of them unless most have long names in letters that take
     * three bytes each. Sellers past it are left out like sellers past the most.
     */
    public static final int MAX_LIST_BYTES = 12 * 1024;
    /** A longer name is cut, so the list stays readable. */
    static final int MAX_NAME = 60;
    private static final int MAX_ID = 24;
    /** How many objects deep a seller is looked for: a listing's page has it five in. */
    private static final int MAX_DEPTH = 8;

    /** The sellers of listings opened lately, name by number, the newest last. Guarded by itself. */
    private static final LinkedHashMap<String, String> SEEN = new LinkedHashMap<>();

    /** A seller: their number, which is their profile's, and the name they had when picked. */
    public static final class Seller {
        public final String id;
        public final String name;

        Seller(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** How saving the picked sellers went. */
    public enum Saved {
        SAVED,
        /** More were picked than the list has room for. Nothing was saved. */
        NO_ROOM,
        /** The phone didn't keep the write. */
        NOT_STORED,
    }

    private MarketplaceSellers() {
    }

    /** The picked sellers, in the order they were picked. */
    public static List<Seller> hidden() {
        return parse(Settings.HIDDEN_MARKETPLACE_SELLERS.savedValue());
    }

    /** The picked sellers' numbers. */
    static Set<String> hiddenIds() {
        Set<String> ids = new HashSet<>();
        for (Seller seller : parse(Settings.HIDDEN_MARKETPLACE_SELLERS.get())) ids.add(seller.id);
        return ids;
    }

    /** Who can be picked: those picked already, then the sellers of listings opened lately, the newest first. */
    public static List<Seller> choices() {
        List<Seller> choices = new ArrayList<>(hidden());
        Set<String> known = new HashSet<>();
        for (Seller seller : choices) known.add(seller.id);
        int newest = choices.size();
        synchronized (SEEN) {
            for (Map.Entry<String, String> seen : SEEN.entrySet()) {
                if (!known.contains(seen.getKey())) choices.add(newest, new Seller(seen.getKey(), seen.getValue()));
            }
        }
        return choices;
    }

    /** Saves [sellers] as the picked ones, or says why it didn't. */
    public static Saved hide(Collection<Seller> sellers) {
        String picked = clean(join(sellers));
        if (count(picked) < sellers.size()) return Saved.NO_ROOM;
        return Settings.HIDDEN_MARKETPLACE_SELLERS.save(picked) ? Saved.SAVED : Saved.NOT_STORED;
    }

    /** [saved] with every line that isn't a seller, and every seller past the most, left out. */
    public static String clean(@Nullable String saved) {
        return join(parse(saved));
    }

    public static boolean isClean(String saved) {
        return clean(saved).equals(saved);
    }

    public static int count(@Nullable String saved) {
        return parse(saved).size();
    }

    static List<Seller> parse(@Nullable String saved) {
        List<Seller> sellers = new ArrayList<>();
        if (saved == null) return sellers;
        Set<String> known = new HashSet<>();
        int bytes = 0;
        for (String line : saved.split("\n")) {
            int space = line.indexOf(' ');
            if (space < 0) continue;
            String id = line.substring(0, space);
            String name = name(line.substring(space + 1));
            if (!isId(id) || name.isEmpty() || !known.add(id)) continue;
            bytes += PostWords.encodedBytes(id + ' ' + name + '\n');
            if (bytes > MAX_LIST_BYTES) break;
            sellers.add(new Seller(id, name));
            if (sellers.size() == MAX_HIDDEN) break;
        }
        return sellers;
    }

    private static String join(Collection<Seller> sellers) {
        StringBuilder lines = new StringBuilder();
        for (Seller seller : sellers) {
            if (lines.length() > 0) lines.append('\n');
            lines.append(seller.id).append(' ').append(seller.name);
        }
        return lines.toString();
    }

    /** Whether [id] is the number Facebook gives a person or Page. */
    private static boolean isId(@Nullable String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID) return false;
        for (int i = 0; i < id.length(); i++) {
            if (id.charAt(i) < '0' || id.charAt(i) > '9') return false;
        }
        return true;
    }

    /** [name] on one line, with single spaces and no longer than {@link #MAX_NAME}. */
    private static String name(String name) {
        StringBuilder line = new StringBuilder();
        boolean gap = false;
        for (int i = 0; i < name.length(); ) {
            int point = name.codePointAt(i);
            i += Character.charCount(point);
            if (Character.isISOControl(point) || Character.isWhitespace(point) || Character.isSpaceChar(point)) {
                gap = line.length() > 0;
                continue;
            }
            if (line.length() + (gap ? 1 : 0) + Character.charCount(point) > MAX_NAME) break;
            if (gap) line.append(' ');
            gap = false;
            line.appendCodePoint(point);
        }
        return line.toString();
    }

    /**
     * Whether [result], an edge, its node or a bare listing, is by one of [sellers]. A tile of the
     * home feed names its seller in {@link #SIGNALS}, a search result in {@link #SELLER}, or on
     * some answers only inside {@link #REPORTABLE_ID}. Found through objects only, so an edge that
     * holds other listings is never judged by theirs.
     */
    static boolean by(Set<String> sellers, String s, MarketplaceSearchAds.Value result) {
        return by(sellers, s, result, 0);
    }

    private static boolean by(Set<String> sellers, String s, MarketplaceSearchAds.Value value, int depth) {
        if (value.kind != '{' || depth > MAX_DEPTH) return false;
        String signalled = string(s, value.member(s, SIGNALS), SELLER_ID);
        if (signalled != null && sellers.contains(signalled)) return true;
        String named = string(s, value.member(s, SELLER), MarketplaceListingAge.ID);
        if (named != null && sellers.contains(named)) return true;
        if (reports(sellers, string(s, value, REPORTABLE_ID))) return true;
        for (MarketplaceSearchAds.Value child : value.items) {
            if (by(sellers, s, child, depth + 1)) return true;
        }
        return false;
    }

    /** Whether one of [sellers] is a whole number inside [reportable], a base64 id as JSON writes it. */
    private static boolean reports(Set<String> sellers, @Nullable String reportable) {
        if (reportable == null) return false;
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(MarketplaceSearchSyntax.Json.unescape(reportable, 0, reportable.length())
                    .replace('-', '+').replace('_', '/'));
        } catch (IllegalArgumentException notBase64) {
            return false;
        }
        String id = new String(bytes, StandardCharsets.ISO_8859_1);
        for (int from = 0; from < id.length(); from++) {
            int to = from;
            while (to < id.length() && id.charAt(to) >= '0' && id.charAt(to) <= '9') to++;
            if (to > from && sellers.contains(id.substring(from, to))) return true;
            from = to;
        }
        return false;
    }

    /**
     * Remembers the seller a payload of a listing's page names, [value] being the payload in [s].
     * Looked for through objects only, since the lists there hold other people's listings.
     */
    static void read(String s, MarketplaceSearchAds.Value value) {
        read(s, value, 0);
    }

    private static void read(String s, MarketplaceSearchAds.Value value, int depth) {
        if (value.kind != '{' || depth > MAX_DEPTH) return;
        MarketplaceSearchAds.Value seller = value.member(s, SELLER);
        String name = string(s, seller, NAME);
        if (name != null) {
            opened(string(s, seller, MarketplaceListingAge.ID),
                    MarketplaceSearchSyntax.Json.unescape(name, 0, name.length()));
        }
        for (MarketplaceSearchAds.Value child : value.items) read(s, child, depth + 1);
    }

    /** The text [object] has under [name], as JSON writes it, or null. */
    @Nullable
    private static String string(String s, @Nullable MarketplaceSearchAds.Value object, String name) {
        if (object == null || object.kind != '{') return null;
        MarketplaceSearchAds.Value value = object.member(s, name);
        return value == null || value.kind != '"' ? null : s.substring(value.start + 1, value.end - 1);
    }

    /** Remembers the seller [id], called [name], from a listing's page. */
    static void opened(@Nullable String id, @Nullable String name) {
        if (!isId(id) || name == null) return;
        String shown = name(name);
        if (shown.isEmpty()) return;
        synchronized (SEEN) {
            SEEN.remove(id);
            SEEN.put(id, shown);
            if (SEEN.size() > MAX_SEEN) SEEN.remove(SEEN.keySet().iterator().next());
        }
    }

    static void forget() {
        synchronized (SEEN) {
            SEEN.clear();
        }
    }
}
