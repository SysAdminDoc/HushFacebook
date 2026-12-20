/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.text.SpannableStringBuilder;
import android.text.Spanned;

import java.util.ArrayList;
import java.util.List;

/**
 * Which hashtags Hide hashtags in reel captions leaves off a reel's caption (#594).
 *
 * <p>A hashtag is a {@code #} at the start of the caption, after a space or right after an emoji, followed by letters,
 * digits, marks or underscores. Hashtags with only spaces or line breaks between them make a run. A
 * run goes when it ends the caption, fills its lines on its own, or holds two hashtags or more, so a
 * caption's block of tags goes and a tag someone wrote as a word of a sentence ("I love #cars so
 * much") stays. The spaces a run leaves behind go with it, and the rest of the caption keeps its
 * spans: links, mentions and styles stay where they were.
 */
final class ReelHashtags {
    private ReelHashtags() {
    }

    /**
     * [text] without its hashtag runs, or [text] itself when it has none to leave off. A caption
     * with spans comes back as a {@link SpannableStringBuilder} that keeps them.
     */
    static CharSequence without(CharSequence text) {
        return remove(text, cuts(text));
    }

    /** Facebook appends the expand action to the collapsed button's description. */
    static CharSequence withoutLabelTags(CharSequence label) {
        final String action = ", more";
        int end = label.length() - action.length();
        if (end < 1 || !android.text.TextUtils.regionMatches(label, end, action, 0, action.length())) {
            return without(label);
        }
        List<int[]> cuts = cuts(label.subSequence(0, end));
        // If nothing but hashtags preceded the action, omit the separator too.
        if (cuts.size() == 1 && cuts.get(0)[0] == 0 && cuts.get(0)[1] == end) cuts.get(0)[1] += 2;
        return remove(label, cuts);
    }

    private static CharSequence remove(CharSequence text, List<int[]> cuts) {
        if (cuts.isEmpty()) return text;
        if (text instanceof Spanned) {
            SpannableStringBuilder kept = new SpannableStringBuilder(text);
            for (int at = cuts.size() - 1; at >= 0; at--) kept.delete(cuts.get(at)[0], cuts.get(at)[1]);
            return kept;
        }
        StringBuilder kept = new StringBuilder(text);
        for (int at = cuts.size() - 1; at >= 0; at--) kept.delete(cuts.get(at)[0], cuts.get(at)[1]);
        return kept.toString();
    }

    /** How many hashtag runs [text] would lose. */
    static int runsLeftOff(CharSequence text) {
        return cuts(text).size();
    }

    /** The ranges, start inclusive and end exclusive, in order and apart, that leave [text]'s hashtag runs off. */
    static List<int[]> cuts(CharSequence text) {
        List<int[]> cuts = new ArrayList<>();
        if (text == null) return cuts;
        int length = text.length();
        List<int[]> tags = tags(text);
        // A tail like "#birds 💘 #nature 🐦" leaves both emoji in place. Work back
        // once so a tag followed by words is still part of the sentence.
        int tail = length;
        for (int i = tags.size() - 1; i >= 0; i--) {
            int[] tag = tags.get(i);
            if (!onlyDecorations(text, tag[1], tail)) break;
            tail = tag[0];
        }
        int at = 0;
        while (at < tags.size()) {
            int start = tags.get(at)[0];
            int end = tags.get(at)[1];
            int count = 1;
            while (at + count < tags.size() && onlyGaps(text, end, tags.get(at + count)[0])) {
                end = tags.get(at + count)[1];
                count++;
            }
            at += count;

            boolean ends = onlyGaps(text, end, length);
            int before = back(text, start);
            int after = forward(text, end);
            boolean lineStart = before == 0 || text.charAt(before - 1) == '\n';
            boolean lineEnd = after == length || text.charAt(after) == '\n';
            if (ends) {
                // The caption's last words: the run and every space and line break before it go.
                int from = start;
                while (from > 0 && gap(text.charAt(from - 1))) from--;
                cuts.add(new int[]{from, length});
            } else if (lineStart && lineEnd) {
                // Lines of their own: they go with the line break that ends them.
                cuts.add(new int[]{before, after + 1});
            } else if (count >= 2 || start >= tail
                    || (at > count && onlyDecorations(text, tags.get(at - count - 1)[1], start))
                    || (at < tags.size() && onlyDecorations(text, end, tags.get(at)[0]))) {
                // Inside a line: the run goes with the spaces before it, or after it at the line's start.
                cuts.add(lineStart ? new int[]{start, after} : new int[]{before, end});
            }
        }
        return cuts;
    }

    /** Every hashtag in [text], as start and end. */
    private static List<int[]> tags(CharSequence text) {
        List<int[]> tags = new ArrayList<>();
        int length = text.length();
        int at = 0;
        while (at < length) {
            if (text.charAt(at) != '#' || keycapEnd(text, at) > at
                    || (at > 0 && (tags.isEmpty() || tags.get(tags.size() - 1)[1] != at) && !startsTag(text, at))) {
                at++;
                continue;
            }
            int end = at + 1;
            while (end < length) {
                int point = Character.codePointAt(text, end);
                if (!word(point) || keycapEnd(text, end) > end) break;
                end += Character.charCount(point);
            }
            if (end > at + 1) tags.add(new int[]{at, end});
            at = Math.max(end, at + 1);
        }
        return tags;
    }

    /**
     * Whether a hashtag can start at the # at [at], past the caption's start: after a gap, or right after
     * an emoji (with its variation selector, skin tone, joiner or keycap), where Facebook links a tag too.
     * A # after a letter, a digit or a link's slash isn't a tag (D#m7, page#top, example.com/#faq).
     */
    private static boolean startsTag(CharSequence text, int at) {
        char before = text.charAt(at - 1);
        if (gap(before)) return true;
        // An emoji is legal in a URL path. A fragment following it still belongs to the link.
        boolean emojiEnd = before == 0xFE0F || before == 0x200D || before == 0x20E3;
        if (!emojiEnd && word(Character.codePointBefore(text, at))) return false;
        boolean question = "?!？！".indexOf(before) >= 0;
        // A slash in 24/7 or AC/DC is ordinary text. Keep a fragment on a root path,
        // a scheme or a dotted host, even when an emoji comes after the last slash.
        boolean path = false;
        boolean query = false;
        for (int i = at - 1; i >= 0 && !gap(text.charAt(i)); i--) {
            char c = text.charAt(i);
            if (c == '/') {
                if (query || i == 0 || gap(text.charAt(i - 1)) || text.charAt(i - 1) == '/') return false;
                path = true;
            } else if (c == ':' && path) {
                return false;
            } else if (question && "=:&".indexOf(c) >= 0) {
                return false;
            } else if (c == '?' && i < at - 1) {
                query = true;
            } else if (c == '.' && i > 0 && !gap(text.charAt(i - 1))) {
                // A filename or host can have digits before the first letter. A decimal has none.
                for (int k = i + 1; k < at; k++) {
                    if (Character.isLetter(text.charAt(k))) return false;
                    if (!Character.isDigit(text.charAt(k))) break;
                }
            }
        }
        if (emojiEnd || question) return true;
        // Captions often start a run with a dot or bullet pressed against the first tag.
        // Only accept a standalone separator, never the end of a word or URL.
        int start = at;
        while (start > 0 && ".,…".indexOf(text.charAt(start - 1)) >= 0) start--;
        if (start > 0 && text.charAt(start - 1) == '•') return true;
        if (start != at) return start == 0 || gap(text.charAt(start - 1));
        int type = Character.getType(Character.codePointBefore(text, at));
        return type == Character.OTHER_SYMBOL || type == Character.MODIFIER_SYMBOL;
    }

    /** Whether a hashtag goes on past [point]: a letter, a digit, a mark (Thai and Hindi vowel signs) or an underscore. */
    private static boolean word(int point) {
        if (point == '_' || Character.isLetterOrDigit(point)) return true;
        int type = Character.getType(point);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    /** Whether [c] is a space, a line break or a zero-width space, which Facebook captions carry between words. */
    static boolean gap(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x200B || c == 0x2060 || c == 0xFEFF;
    }

    /** An optional emoji selector and the enclosing mark make this a keycap, not tag text. */
    private static int keycapEnd(CharSequence text, int at) {
        char c = text.charAt(at);
        if (c != '#' && c != '*' && (c < '0' || c > '9')) return at;
        int mark = at + 1;
        if (mark < text.length() && text.charAt(mark) == 0xFE0F) mark++;
        return mark < text.length() && text.charAt(mark) == 0x20E3 ? mark + 1 : at;
    }

    private static boolean onlyDecorations(CharSequence text, int from, int to) {
        for (int i = from; i < to; ) {
            int end = keycapEnd(text, i);
            if (end > i) {
                i = end;
                continue;
            }
            int point = Character.codePointAt(text, i);
            if (!gap(text.charAt(i)) && point != 0xFE0F && point != 0x200D && point != 0x20E3
                    && Character.getType(point) != Character.OTHER_SYMBOL
                    && Character.getType(point) != Character.MODIFIER_SYMBOL) return false;
            i += Character.charCount(point);
        }
        return true;
    }

    /** Whether [text] holds only gaps from [from] to [to]. */
    private static boolean onlyGaps(CharSequence text, int from, int to) {
        for (int at = from; at < to; at++) {
            if (!gap(text.charAt(at))) return false;
        }
        return true;
    }

    /** Where the gaps before [at] on its line start. */
    private static int back(CharSequence text, int at) {
        while (at > 0 && text.charAt(at - 1) != '\n' && gap(text.charAt(at - 1))) at--;
        return at;
    }

    /** Where the gaps after [at] on its line end. */
    private static int forward(CharSequence text, int at) {
        while (at < text.length() && text.charAt(at) != '\n' && gap(text.charAt(at))) at++;
        return at;
    }
}
