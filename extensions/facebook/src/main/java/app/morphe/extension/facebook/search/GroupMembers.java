/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * The member count a group's search result shows in its line under the name (#683): "Public ·
 * 12K members · 10+ posts a day". Facebook sends no number for it, only that text, written in the
 * app's language with its own short forms ("1,2 Tsd. Mitglieder", "1.2万位成员", "สมาชิก 1.2 หมื่น
 * คน"). The line is cut at its dots, the part naming members in one of the languages Hushfacebook
 * speaks is found, and the number next to that word is read with the short form after it.
 *
 * <p>A line with no such part, or no number beside the word, has no count ({@link #NONE}), and the
 * row it belongs to keeps its place.
 */
final class GroupMembers {
    /** What {@link #count} answers for a line that shows no member count. */
    static final long NONE = -1;

    /** Lines longer than this aren't a result's line under its name, and are skipped. */
    static final int MAX_CHARS = 400;

    /** How one language writes a member count: the word for members, and its short forms. */
    static final class Language {
        final String tag;
        final String[] words;
        final String[] shortForms;
        final long[] times;

        Language(String tag, String[] words, String[] shortForms, long[] times) {
            this.tag = tag;
            this.words = words;
            this.shortForms = shortForms;
            this.times = times;
        }
    }

    private static final long THOUSAND = 1_000L;
    private static final long TEN_THOUSAND = 10_000L;
    private static final long HUNDRED_THOUSAND = 100_000L;
    private static final long MILLION = 1_000_000L;
    private static final long HUNDRED_MILLION = 100_000_000L;
    private static final long BILLION = 1_000_000_000L;

    private static String[] words(String... words) {
        return words;
    }

    private static long[] times(long... times) {
        return times;
    }

    /**
     * Each language's words in lower case, the short forms longest first so "mil" is tried before
     * "mi". English goes first, and each language is tried in turn until one reads a count.
     */
    static final Language[] LANGUAGES = {
            new Language("en", words("member"),
                    words("k", "m", "b"), times(THOUSAND, MILLION, BILLION)),
            new Language("ar", words("عضو", "أعضاء", "اعضاء"),
                    words("مليار", "ملايين", "مليون", "آلاف", "ألف", "الف", "k", "m"),
                    times(BILLION, MILLION, MILLION, THOUSAND, THOUSAND, THOUSAND, THOUSAND, MILLION)),
            new Language("bg", words("член"),
                    words("млрд", "млн", "хил"), times(BILLION, MILLION, THOUSAND)),
            new Language("de", words("mitglied"),
                    words("tsd", "mio", "mrd"), times(THOUSAND, MILLION, BILLION)),
            new Language("es", words("miembro"),
                    words("mill", "mil", "k", "m"), times(MILLION, THOUSAND, THOUSAND, MILLION)),
            new Language("fr", words("membre"),
                    words("md", "k", "m"), times(BILLION, THOUSAND, MILLION)),
            new Language("in", words("anggota"),
                    words("ribu", "juta", "rb", "jt", "k", "m"), times(THOUSAND, MILLION, THOUSAND, MILLION, THOUSAND, BILLION)),
            // "membro", one member, is Portuguese's word too, and means the same count in both.
            new Language("it", words("membri"),
                    words("mila", "mln", "mld", "k", "m"), times(THOUSAND, MILLION, BILLION, THOUSAND, MILLION)),
            new Language("ko", words("멤버", "회원"),
                    words("천", "만", "억"), times(THOUSAND, TEN_THOUSAND, HUNDRED_MILLION)),
            new Language("pt-BR", words("membros", "membro"),
                    words("mil", "mi", "bi", "k"), times(THOUSAND, MILLION, BILLION, THOUSAND)),
            new Language("ru", words("участник", "участниц"),
                    words("млрд", "млн", "тыс"), times(BILLION, MILLION, THOUSAND)),
            new Language("th", words("สมาชิก"),
                    words("หมื่น", "แสน", "ล้าน", "พัน", "k", "m"),
                    times(TEN_THOUSAND, HUNDRED_THOUSAND, MILLION, THOUSAND, THOUSAND, MILLION)),
            new Language("tr", words("üye"),
                    words("milyon", "bin", "mn", "mr", "b"), times(MILLION, THOUSAND, MILLION, BILLION, THOUSAND)),
            new Language("vi", words("thành viên"),
                    words("nghìn", "ngàn", "triệu", "tỷ", "tr", "k", "n", "t"),
                    times(THOUSAND, THOUSAND, MILLION, BILLION, MILLION, THOUSAND, THOUSAND, BILLION)),
            new Language("zh-CN", words("成员"),
                    words("千", "万", "亿"), times(THOUSAND, TEN_THOUSAND, HUNDRED_MILLION)),
            new Language("zh-TW", words("成員"),
                    words("千", "萬", "億"), times(THOUSAND, TEN_THOUSAND, HUNDRED_MILLION)),
    };

    /** What cuts a result's line into its parts: Facebook's middle dot, a bullet and a bar. */
    private static final char[] CUTS = {(char) 0xB7, (char) 0x2022, '|'};

    private GroupMembers() {
    }

    /**
     * The member count [lines] show, or {@link #NONE} when none shows one. The patch hands over
     * every line under a result's name, one per line of the text, and the first line that shows a
     * count gives it. A line longer than {@link #MAX_CHARS} is skipped on its own, so a long line
     * of the group's description can't hide the count on another. Never throws.
     */
    static long count(@Nullable CharSequence lines) {
        if (lines == null) return NONE;
        try {
            String text = lines.toString();
            int start = 0;
            for (int at = 0; at <= text.length(); at++) {
                if (at < text.length() && text.charAt(at) != '\n') continue;
                long count = countLine(text.substring(start, at));
                if (count != NONE) return count;
                start = at + 1;
            }
            return NONE;
        } catch (Throwable failure) {
            return NONE;
        }
    }

    /** The member count one line shows, or {@link #NONE}: each part between its dots in turn. */
    private static long countLine(String line) {
        if (line.isEmpty() || line.length() > MAX_CHARS) return NONE;
        String text = line.toLowerCase(Locale.ROOT);
        int start = 0;
        for (int at = 0; at <= text.length(); at++) {
            if (at < text.length() && !isCut(text.charAt(at))) continue;
            long count = countInPart(text.substring(start, at));
            if (count != NONE) return count;
            start = at + 1;
        }
        return NONE;
    }

    private static boolean isCut(char c) {
        for (char cut : CUTS) {
            if (c == cut) return true;
        }
        return false;
    }

    /** The count one part of the line shows in the first language whose word for members it holds. */
    private static long countInPart(String part) {
        for (Language language : LANGUAGES) {
            for (String word : language.words) {
                int at = part.indexOf(word);
                if (at < 0) continue;
                long count = countBeside(part, at, at + word.length(), language);
                if (count != NONE) return count;
            }
        }
        return NONE;
    }

    /**
     * The number right beside the word for members in [part], which runs from [wordStart] to
     * [wordEnd]: the one just before it, or else the one just after it (Korean and Thai put it
     * after). Only spaces, a "+" or the dot of a short form may come between, or a counter word
     * ({@link #COUNTER_WORDS}), so "2 friends are members" shows no count.
     */
    private static long countBeside(String part, int wordStart, int wordEnd, Language language) {
        int at = 0;
        while (at < part.length()) {
            if (!Character.isDigit(part.charAt(at))) {
                at++;
                continue;
            }
            int[] end = new int[1];
            long number = number(part, at, end, language);
            if (number != NONE) {
                if (end[0] <= wordStart && onlyGap(part, end[0], wordStart)) return number;
                if (at >= wordEnd && onlyGap(part, wordEnd, at)) return number;
            }
            at = Math.max(end[0], at + 1);
        }
        return NONE;
    }

    /** What Chinese puts between a count and the word for members: "1.2万位成员". */
    static final String[] COUNTER_WORDS = {"位", "名"};

    /** Whether [part] holds nothing between [from] and [to] but spaces, a "+", a dot or a counter word. */
    private static boolean onlyGap(String part, int from, int to) {
        StringBuilder left = new StringBuilder();
        for (int at = from; at < to; at++) {
            char c = part.charAt(at);
            if (isSpace(c) || Character.isWhitespace(c) || c == '+' || c == '.') continue;
            left.append(c);
        }
        if (left.length() == 0) return true;
        for (String counter : COUNTER_WORDS) {
            if (counter.contentEquals(left)) return true;
        }
        return false;
    }

    /**
     * The number that starts at [start] in [part], times its short form when one follows. [end]
     * gets where it stops. A separator followed by three digits groups thousands ("1,234",
     * "1.234", "12 345"); one followed by one or two digits marks the decimals ("1,2 Tsd.",
     * "1.2K"). {@link #NONE} when it can't be read.
     */
    static long number(String part, int start, int[] end, Language language) {
        long whole = 0;
        long fraction = 0;
        long scale = 1;
        int digitsInGroup = 0;
        boolean inFraction = false;
        int at = start;
        while (at < part.length()) {
            char c = part.charAt(at);
            if (Character.isDigit(c)) {
                int digit = Character.digit(c, 10);
                if (digit < 0) break;
                if (inFraction) {
                    fraction = fraction * 10 + digit;
                    scale *= 10;
                } else {
                    whole = whole * 10 + digit;
                }
                digitsInGroup++;
                if (whole > BILLION * 10 || scale > 1_000) {
                    end[0] = at + 1;
                    return NONE;
                }
                at++;
                continue;
            }
            if (inFraction || !isSeparator(c)) break;
            int digitsAfter = 0;
            while (at + 1 + digitsAfter < part.length() && Character.isDigit(part.charAt(at + 1 + digitsAfter))) {
                digitsAfter++;
            }
            if (digitsAfter == 0) break;
            if (digitsAfter == 3) {
                digitsInGroup = 0;
                at++;
                continue;
            }
            // A space only groups thousands: "12 5" is two numbers, not twelve and a half.
            if (digitsAfter > 2 || !isDecimalMark(c)) break;
            inFraction = true;
            at++;
        }
        end[0] = at;
        long times = 1;
        int after = at;
        while (after < part.length() && isSpace(part.charAt(after))) after++;
        for (int index = 0; index < language.shortForms.length; index++) {
            String shortForm = language.shortForms[index];
            if (!part.startsWith(shortForm, after)) continue;
            int next = after + shortForm.length();
            if (next < part.length() && needsBreak(shortForm) && Character.isLetter(part.charAt(next))) continue;
            times = language.times[index];
            end[0] = next;
            break;
        }
        if (times == 1 && fraction != 0) return NONE;
        return whole * times + fraction * times / scale;
    }

    private static boolean isSeparator(char c) {
        return c == '.' || c == ',' || c == '\'' || c == (char) 0x66B || c == (char) 0x66C || isSpace(c);
    }

    private static boolean isDecimalMark(char c) {
        return c == '.' || c == ',' || c == (char) 0x66B;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == (char) 0xA0 || c == (char) 0x202F || c == (char) 0x2009 || c == (char) 0x200F
                || c == (char) 0x200E;
    }

    /** Whether a short form has to end at a word's end: not one written in Han, Hangul or Thai, which run on. */
    private static boolean needsBreak(String shortForm) {
        Character.UnicodeScript script = Character.UnicodeScript.of(shortForm.codePointAt(0));
        return script != Character.UnicodeScript.HAN && script != Character.UnicodeScript.HANGUL
                && script != Character.UnicodeScript.THAI;
    }
}
