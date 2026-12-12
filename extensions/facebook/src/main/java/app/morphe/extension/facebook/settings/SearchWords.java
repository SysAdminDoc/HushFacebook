/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.preference.SettingsSearch;

/**
 * Words people type for what the settings call something else. "navbar" found nothing, since the
 * page says Tab bar. A typed word also finds the settings' own word, in English and in the language
 * the screen shows, and still finds itself wherever a row uses it.
 */
final class SearchWords {
    private SearchWords() {}

    /** [english] is how the settings say it (a translated text), [typed] the words people use for it, lowercase. */
    private static final class Same {
        final String english;
        final String[] typed;

        Same(String english, String... typed) {
            this.english = english;
            this.typed = typed;
        }
    }

    private static final Same[] SAME = {
            new Same("Tab bar", "navigation", "nav", "navbar", "bottom", "toolbar", "tabbar"),
            new Same("Chats and Messenger", "dm", "dms", "inbox", "direct", "pm"),
            new Same("Appearance", "theme", "night", "dark", "style", "skin"),
            new Same("Colors and theme", "colour"),
            new Same("ads", "advert", "advertisement", "advertising", "sponsored", "promoted", "promo"),
            new Same("Notifications", "alert", "push", "notif"),
            new Same("Downloads", "saver", "grab", "rip", "downloader", "dl"),
            new Same("Video and audio", "autoplay", "auto-play", "mute", "volume"),
            new Same("Reels and Watch", "shorts", "clips", "tiktok"),
            new Same("News feed", "timeline", "home", "wall"),
            new Same("Privacy", "tracking", "telemetry", "analytics", "spy", "incognito", "ghost", "stealth"),
            new Same("Stories", "story"),
            new Same("Pause, backup and diagnostics", "log", "logs", "bug", "crash", "debug"),
            new Same("Marketplace", "shop", "shopping", "buy", "sell", "selling", "store"),
            new Same("Lock Facebook", "password", "passcode", "biometric", "fingerprint"),
            new Same("Updates", "upgrade"),
            // Words people used for a row in issues and posts, where the row says it another way.
            new Same("Hide the video comment box", "bar", "composer"),
            new Same("Hide the comment box", "bar", "composer"),
            new Same("App icon in recent apps", "recents"),
            new Same("Top bar second color", "gradient"),
            new Same("View stories anonymously", "anonymity"),
            new Same("Hide Meta Verified offers", "subscription"),
            new Same("Menu tiles to hide", "subscription"),
            new Same("Menu", "hamburger"),
            new Same("Seek bar on feed videos", "seekbar", "scrubber"),
            new Same("Seek bar on stories", "seekbar", "scrubber"),
            new Same("Times on the seek bar", "timestamp"),
            new Same("Times on the story seek bar", "timestamp"),
            new Same("Emoji font file", "smiley", "emoticon"),
            new Same("Ask before liking a post", "confirm", "confirmation"),
            new Same("Ask before liking a reel", "confirm", "confirmation"),
            new Same("Ask before liking a comment", "confirm", "confirmation"),
            new Same("Ask before following from a post", "confirm", "confirmation"),
            new Same("Ask before following from a reel", "confirm", "confirmation"),
            new Same("Ask before adding or following from a profile", "confirm", "confirmation"),
            new Same("Ask before reacting to a story", "confirm", "confirmation"),
            new Same("Ask before downloading", "confirm", "confirmation"),
            new Same("Switches that are on", "trash"),
            new Same("Settings language", "english", "arabic", "bulgarian", "german", "spanish", "french",
                    "indonesian", "italian", "korean", "portuguese", "russian", "thai", "turkish", "vietnamese",
                    "chinese"),
            new Same("Loop stories", "rewatch"),
            new Same("Drag along the bottom edge", "lift", "rise"),
            new Same("Gray out watched stories", "grey", "greyed"),
            new Same("Show Reels in gray", "grey", "greyed"),
            new Same("Hide reels with few likes", "criteria", "minimum"),
            new Same("Hide posts from groups you're not in", "unfollowed"),
            new Same("Hide \"Suggested for you\" posts", "unfollowed"),
            new Same("Hide stories from Pages", "friend", "friends"),
            // #715: feed videos that play where they are instead of opening the viewer on a tap.
            new Same("Tap shows a pause button on feed videos", "fullscreen", "viewer", "inline"),
            // #715: a profile's intro is what people call its bio.
            new Same("Select text Facebook doesn't copy", "bio"),
    };

    /**
     * For each search term, every text that answers it: first the term itself, then for a word in
     * the table the settings' words for it. A typed word counts when the term is that word, or from
     * four letters on the start of it, so "navi" already finds the Tab bar. A plural with no word of
     * its own goes by its singular ("alerts", "colours").
     */
    static String[][] needs(List<String> terms) {
        String[][] needs = new String[terms.size()][];
        for (int i = 0; i < needs.length; i++) {
            String term = terms.get(i);
            Set<String> any = new LinkedHashSet<>();
            any.add(term);
            if (!addSame(term, any)) {
                String singular = singular(term);
                if (singular != null) addSame(singular, any);
            }
            needs[i] = any.toArray(new String[0]);
        }
        return needs;
    }

    /**
     * Whether [texts] answer every term, each through any of its words. The term itself may sit
     * anywhere in a text, as before. A settings word only counts at the start of a word, so the
     * "ads" a search for adverts stands for doesn't find Downloads. Thai and Chinese don't put
     * spaces between words, so there any place counts.
     */
    static boolean holdsAll(String[][] needs, CharSequence... texts) {
        if (needs.length == 0) return true;
        String[] read = new String[texts == null ? 0 : texts.length];
        for (int i = 0; i < read.length; i++) read[i] = normalized(texts[i]);
        for (String[] any : needs) {
            if (!holdsOne(read, any)) return false;
        }
        return true;
    }

    /**
     * The texts the search has read, as {@link SettingsSearch#normalized} gives them. Each letter
     * typed searches every row again, about six texts for each of over a thousand rows, a section's
     * name once for every row in it, and normalizing them all again made a new string of each and,
     * in a language with accents or another script, decomposed every letter, on the main thread
     * as the person typed (#612). The texts hardly change, so each is normalized once.
     */
    private static final Map<String, String> NORMALIZED = new HashMap<>();
    /** How many it keeps before it starts over, well past every row's texts in one language. */
    static final int MOST_KEPT = 16384;
    /** How many texts were normalized rather than found done, for a test. */
    private static int made;

    /** [text] as the search compares it, normalized the first time the search reads it. */
    static String normalized(@Nullable CharSequence text) {
        if (text == null) return "";
        String key = text.toString();
        synchronized (NORMALIZED) {
            String done = NORMALIZED.get(key);
            if (done != null) return done;
        }
        String done = SettingsSearch.normalized(key);
        synchronized (NORMALIZED) {
            if (NORMALIZED.size() >= MOST_KEPT) NORMALIZED.clear();
            NORMALIZED.put(key, done);
            made++;
        }
        return done;
    }

    /** How many texts were normalized rather than found done, for a test. */
    static int madeForTests() {
        synchronized (NORMALIZED) {
            return made;
        }
    }

    /** Forgets every text normalized, for a test. */
    static void forgetForTests() {
        synchronized (NORMALIZED) {
            NORMALIZED.clear();
            made = 0;
        }
    }

    private static boolean holdsOne(String[] texts, String[] any) {
        for (String text : texts) {
            if (text.contains(any[0])) return true;
        }
        for (int i = 1; i < any.length; i++) {
            for (String text : texts) {
                if (startsAWord(text, any[i])) return true;
            }
        }
        return false;
    }

    static boolean startsAWord(String text, String word) {
        if (!spaced(word.charAt(0))) return text.contains(word);
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            if (at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1))) return true;
        }
        return false;
    }

    /** Thai, and the Chinese, Japanese and Korean blocks from 0x2E80 on, read with no spaces to go by. */
    private static boolean spaced(char first) {
        return !(first >= 0x0E00 && first <= 0x0E7F) && first < 0x2E80;
    }

    private static boolean addSame(String term, Set<String> any) {
        boolean added = false;
        for (Same same : SAME) {
            if (!applies(term, same.typed)) continue;
            add(any, SettingsSearch.normalized(same.english));
            add(any, SettingsSearch.normalized(L10n.t(same.english)));
            added = true;
        }
        return added;
    }

    private static boolean applies(String term, String[] typed) {
        for (String word : typed) {
            if (word.equals(term) || term.length() >= 4 && word.startsWith(term)) return true;
        }
        return false;
    }

    private static void add(Set<String> any, String word) {
        String trimmed = word.trim();
        if (!trimmed.isEmpty()) any.add(trimmed);
    }

    private static String singular(String term) {
        if (term.length() > 4 && term.endsWith("ies")) return term.substring(0, term.length() - 3) + "y";
        if (term.length() > 4 && term.endsWith("s")) return term.substring(0, term.length() - 1);
        return null;
    }
}
