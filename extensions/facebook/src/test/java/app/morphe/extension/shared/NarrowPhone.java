/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared;

/**
 * A toast on a narrow phone: two lines of 28 columns. The S22 fits 34, and Android 12 and later
 * cut a toast to two lines, so a longer one loses its end.
 *
 * <p>A CJK or Hangul letter takes two columns and a combining mark none. Text wraps at spaces,
 * and Thai and CJK also between letters, the way Android breaks them.
 */
public final class NarrowPhone {
    /** Columns a line holds on a narrow phone. */
    public static final int COLUMNS = 28;

    /** Lines a toast shows before Android cuts it. */
    public static final int LINES = 2;

    private NarrowPhone() {
    }

    /** Whether [text] fits a toast on a narrow phone. */
    public static boolean fits(String text) {
        return lines(text, COLUMNS) <= LINES;
    }

    /**
     * The lines [text] takes at [width] columns. A word goes on the next line when it doesn't fit
     * the rest of this one, and breaks between letters only when it's wider than a line, or when
     * it's Thai or CJK, which break anywhere.
     */
    public static int lines(String text, int width) {
        int lines = 1;
        int used = 0;
        for (String word : text.trim().split(" +")) {
            int wide = columns(word);
            if (used == 0 && wide <= width) {
                used = wide;
                continue;
            }
            if (used > 0 && used + 1 + wide <= width) {
                used += 1 + wide;
                continue;
            }
            if (used > 0 && breaksAnywhere(word) && used + 1 < width) {
                used++;
            } else if (used > 0) {
                lines++;
                used = 0;
            }
            for (int at = 0; at < word.length(); at = word.offsetByCodePoints(at, 1)) {
                int letter = columnsOf(word.codePointAt(at));
                if (used + letter > width) {
                    lines++;
                    used = 0;
                }
                used += letter;
            }
        }
        return lines;
    }

    private static int columns(String word) {
        int wide = 0;
        for (int at = 0; at < word.length(); at = word.offsetByCodePoints(at, 1)) wide += columnsOf(word.codePointAt(at));
        return wide;
    }

    private static boolean breaksAnywhere(String word) {
        for (int at = 0; at < word.length(); at = word.offsetByCodePoints(at, 1)) {
            int letter = word.codePointAt(at);
            if (wide(letter) || Character.UnicodeScript.of(letter) == Character.UnicodeScript.THAI) return true;
        }
        return false;
    }

    private static int columnsOf(int codePoint) {
        int type = Character.getType(codePoint);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK) return 0;
        return wide(codePoint) ? 2 : 1;
    }

    private static boolean wide(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HANGUL
                || script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA
                || (codePoint >= 0x3000 && codePoint <= 0x303F) || (codePoint >= 0xFF00 && codePoint <= 0xFF60);
    }
}
