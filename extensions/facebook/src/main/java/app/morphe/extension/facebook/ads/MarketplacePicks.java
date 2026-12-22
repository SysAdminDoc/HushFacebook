/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which listings the switches under Marketplace take out one by one, everything else staying: those
 * that only ship (D#31), those from eBay (#699), those whose price only stands in for one, free ones,
 * those by a seller picked to hide, and those whose title holds one of the feed's own words to hide.
 * Made once as an answer starts, so a switch flipped halfway through one doesn't take out half a list.
 */
final class MarketplacePicks {
    /** Why a listing that can only be shipped was taken out, as the counter and the log tell it (D#31). */
    static final String SHIPS_ONLY = "listings that only ship";

    /** Why a listing Facebook brought in from eBay was taken out, as the counter and the log tell it (#699). */
    static final String FROM_EBAY = "eBay listings";

    /** Why a listing with a stand-in for a price was taken out, as the counter and the log tell it. */
    static final String STAND_IN_PRICE = "listings with a made-up price";

    /** Why a free listing was taken out, as the counter and the log tell it. */
    static final String FREE = "free listings";

    /** Why a listing with a word to hide in its title was taken out, as the counter and the log tell it. */
    static final String WORDS = "listings with your words";

    /** Why a listing by a picked seller was taken out, as the counter and the log tell it. */
    static final String SELLERS = "listings from sellers you hid";

    private static final Set<String> REASONS = new HashSet<>(Arrays.asList(
            SHIPS_ONLY, FROM_EBAY, STAND_IN_PRICE, FREE, WORDS, SELLERS));

    /** Says whether a listing's title takes the listing out. */
    interface Titles {
        boolean hides(String title);
    }

    static final MarketplacePicks NONE = new MarketplacePicks(false, false, false, false, null,
            Collections.emptySet());

    final boolean shipping;
    final boolean ebay;
    final boolean standInPrices;
    final boolean free;
    @Nullable final Titles words;
    /** The numbers of the sellers to hide. */
    final Set<String> sellers;

    MarketplacePicks(boolean shipping, boolean ebay, boolean standInPrices, boolean free, @Nullable Titles words,
            Set<String> sellers) {
        this.shipping = shipping;
        this.ebay = ebay;
        this.standInPrices = standInPrices;
        this.free = free;
        this.words = words;
        this.sellers = sellers;
    }

    /** Whether any listing can come out. */
    boolean any() {
        return shipping || ebay || standInPrices || free || words != null || !sellers.isEmpty();
    }

    /** Whether [why] is one of the reasons {@link #why} gives, which are their own counters' names. */
    static boolean reason(String why) {
        return REASONS.contains(why);
    }

    /** Why [result], an edge, its node or a bare listing, comes out, or null when it stays. */
    @Nullable
    String why(String s, MarketplaceSearchAds.Value result) {
        if (ebay && MarketplaceSearchAds.fromEbay(s, result)) return FROM_EBAY;
        if (shipping && MarketplaceSearchAds.shipsOnly(s, result)) return SHIPS_ONLY;
        if (!sellers.isEmpty() && MarketplaceSellers.by(sellers, s, result)) return SELLERS;
        if (standInPrices || free) {
            MarketplacePrices.Kind price = MarketplacePrices.kind(s, result);
            if (standInPrices && price == MarketplacePrices.Kind.STAND_IN) return STAND_IN_PRICE;
            if (free && price == MarketplacePrices.Kind.FREE) return FREE;
        }
        if (words != null) {
            String title = MarketplaceSearchSyntax.title(s, result);
            if (title != null && words.hides(title)) return WORDS;
        }
        return null;
    }

    /** What comes out, for the log's line on an answer: "eBay listings, free listings". */
    String describe() {
        List<String> out = new ArrayList<>();
        if (shipping) out.add(SHIPS_ONLY);
        if (ebay) out.add(FROM_EBAY);
        if (standInPrices) out.add(STAND_IN_PRICE);
        if (free) out.add(FREE);
        if (words != null) out.add(WORDS);
        if (!sellers.isEmpty()) out.add(SELLERS);
        return String.join(", ", out);
    }
}
