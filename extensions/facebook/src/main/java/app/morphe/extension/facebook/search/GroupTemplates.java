/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.download.PostDetails;

/**
 * The words a group result shows when the server draws it as a native template (#683): every row of
 * 590's Groups tab, whose search module holds one template view in place of the result the entity
 * card reads. The view's template bundles each carry the template's tree as text, a JSON object
 * with one-letter keys whose string values are what the row draws, its name and the line under it
 * ("Public · 404K members · 90+ posts a day") among them. They're read by the hashes of their
 * GraphQL names through the tree's kept {@code getTreeList(int)} and {@code getString(int)}, as the
 * search screen reads its own template rows ({@link PreSearchSections}). A view whose bundles carry
 * no text is read through the tree's own debug text of everything it holds instead.
 *
 * <p>Every string in that text is read whole, JSON escapes undone, and a string holding JSON of its
 * own (a row's logging data, or the template inside the debug text) is read the same way, a few
 * levels deep. Only strings with a digit in them are kept, one per line, for {@link GroupMembers}.
 */
final class GroupTemplates {
    /** A template view's list of bundles. */
    static final int BUNDLES = "native_template_bundles".hashCode();
    /** A bundle's template tree, as text. */
    static final int TREE = "nt_bundle_tree".hashCode();

    /** How much of one template's text is read at most. */
    static final int MAX_TEXT = 1 << 18;
    /** How many strings are kept from one view at most. */
    static final int MAX_STRINGS = 256;
    /** How many levels of JSON inside a string are read. */
    static final int MAX_DEPTH = 3;

    private GroupTemplates() {
    }

    /** What {@link #read} found in a view: the strings it kept, one per line, how many, and from where. */
    static final class Read {
        final String lines;
        final int strings;
        final boolean fromDebugText;

        Read(String lines, int strings, boolean fromDebugText) {
            this.lines = lines;
            this.strings = strings;
            this.fromDebugText = fromDebugText;
        }
    }

    /**
     * The strings with a digit that the template [view] draws, one per line, or null when the view
     * isn't a live tree or holds no template text. Never throws.
     */
    @Nullable
    static Read read(@Nullable Object view) {
        try {
            if (!PostDetails.isLiveTree(view)) return null;
            List<String> texts = new ArrayList<>();
            List<?> bundles = PostDetails.trees(view, BUNDLES);
            if (bundles != null) {
                for (Object bundle : bundles) {
                    String tree = bundle == null ? null : PostDetails.string(bundle, TREE);
                    if (tree != null && !tree.isEmpty()) texts.add(tree);
                }
            }
            boolean fromDebugText = false;
            if (texts.isEmpty()) {
                String spelled = PreSearchSections.debugText(view);
                if (spelled == null || spelled.isEmpty()) return null;
                texts.add(spelled);
                fromDebugText = true;
            }
            List<String> strings = new ArrayList<>();
            for (String text : texts) collect(text, 0, strings);
            return new Read(String.join("\n", strings), strings.size(), fromDebugText);
        } catch (Throwable failure) {
            return null;
        }
    }

    /**
     * Adds to [out] each string in [text] that has a digit, its escapes undone, reading a string that
     * holds JSON of its own the same way while [depth] allows.
     */
    static void collect(String text, int depth, List<String> out) {
        int length = Math.min(text.length(), MAX_TEXT);
        int at = 0;
        while (at < length && out.size() < MAX_STRINGS) {
            int open = text.indexOf('"', at);
            if (open < 0 || open >= length) return;
            StringBuilder value = new StringBuilder();
            int close = readString(text, open + 1, length, value);
            if (close < 0) return;
            String string = value.toString();
            if (depth < MAX_DEPTH && string.indexOf('"') >= 0) {
                collect(string, depth + 1, out);
            } else if (string.length() <= GroupMembers.MAX_CHARS && hasDigit(string)) {
                out.add(string.replace('\n', ' '));
            }
            at = close + 1;
        }
    }

    /**
     * Reads the JSON string whose text starts at [from] into [value], undoing its escapes, and
     * answers where its closing quote is, or -1 when it doesn't close before [end].
     */
    static int readString(String text, int from, int end, StringBuilder value) {
        int at = from;
        while (at < end) {
            char c = text.charAt(at);
            if (c == '"') return at;
            if (c != '\\') {
                value.append(c);
                at++;
                continue;
            }
            if (at + 1 >= end) return -1;
            char escaped = text.charAt(at + 1);
            switch (escaped) {
                case 'n':
                    value.append('\n');
                    break;
                case 't':
                    value.append('\t');
                    break;
                case 'r':
                    value.append('\r');
                    break;
                case 'b':
                    value.append('\b');
                    break;
                case 'f':
                    value.append('\f');
                    break;
                case 'u':
                    if (at + 6 > end) return -1;
                    int code = hex(text, at + 2);
                    if (code < 0) {
                        value.append(escaped);
                        break;
                    }
                    value.append((char) code);
                    at += 6;
                    continue;
                default:
                    // A quote, a backslash or a slash stands for itself.
                    value.append(escaped);
            }
            at += 2;
        }
        return -1;
    }

    /** The four hex digits at [from] in [text] as a number, or -1 when they aren't. */
    private static int hex(String text, int from) {
        int code = 0;
        for (int at = from; at < from + 4; at++) {
            int digit = Character.digit(text.charAt(at), 16);
            if (digit < 0) return -1;
            code = code * 16 + digit;
        }
        return code;
    }

    private static boolean hasDigit(String string) {
        for (int at = 0; at < string.length(); at++) {
            if (Character.isDigit(string.charAt(at))) return true;
        }
        return false;
    }
}
