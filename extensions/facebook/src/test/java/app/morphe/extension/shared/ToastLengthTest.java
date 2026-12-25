/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every toast fits two lines of a narrow phone ({@link NarrowPhone}), in English and in every
 * table. Android 12 and later cut a toast to two lines, so a longer one loses its end.
 *
 * <p>A toast's text is read three ways: the L10n text inside a toast call or a file's own toast
 * wrapper, the L10n text in the methods that build a toast's text, and a short list of texts a
 * variable carries to the call. A placeholder is filled with a long value, a count of 999 or a
 * 20-letter name, unless the text's own values are known to be shorter.
 */
public class ToastLengthTest {
    /** The calls that show a toast. */
    private static final String TOAST = "\\b(?:showToastShort|showToastLong|showToast|makeText|(?:Feedback|ToastText)\\s*\\.\\s*show)\\s*\\(";

    /** A file's own way to show a toast: a call to one of these there carries the toast's text. */
    private static final Map<String, List<String>> WRAPPERS = names(
            "ShareToChats.java", "toast",
            "ReelPhoto.java", "couldNot",
            "ReelBatch.java", "end stop",
            "SettingsBackupPreference.java", "watch",
            "HushfacebookPreferenceFragment.java", "openLinkPage",
            "MessengerLinkCheck.java", "show");

    /** Wrappers handed the English itself, which they look up: every literal in the call is a toast's text. */
    private static final Map<String, List<String>> RAW_WRAPPERS = names("ReelPhoto.java", "couldNot");

    /** Methods that build a toast's text: all the L10n text in their bodies is one. */
    private static final Map<String, List<String>> TEXT_METHODS = names(
            "AbstractPreferenceFragment.java",
            "preferenceChangeRecoveredMessage preferenceChangeRecoveryFailedMessage showRestartDialog",
            "ShareToChats.java", "note",
            "MessengerLinkCheck.java", "run",
            "MediaDownload.java", "message refusedMessage failureText",
            "FeedEndHint.java", "message",
            "FriendList.java", "toast",
            "AppPages.java", "markAllReadMessage notificationSoundMessage",
            "DeleteOwnPostsScreen.java", "endToast",
            "OldPostsCleanup.java", "startToast firstOnToast",
            "SeenPosts.java", "clearedMessage",
            "FontFilePreference.java", "pickedMessage refusal",
            "HeaderPicturePreference.java", "refusal",
            "SupportedLinks.java", "notOpened otherHolderNotOpened",
            "SettingsBackupPreference.java", "refusal write");

    /** Toast text a variable carries to the call, where neither reading reaches it. */
    private static final List<String> CARRIED = Arrays.asList(
            // FriendList: the first copy of the list.
            "Saved a list of %1$d friends to spot who drops off.",
            // FontFilePreference: a font file cleared.
            "Emoji font cleared. Restart Facebook to apply it.",
            "Font cleared. Restart Facebook to apply it.",
            "Couldn't go back to your phone's emoji. Try again.",
            "Couldn't go back to your phone's font. Try again.",
            // HeaderPicturePreference: a picture picked or removed.
            "%1$s now shows behind your feed.",
            "%1$s selected. Restart Facebook.",
            "Feed picture removed.",
            "Header picture removed. Restart Facebook.",
            "Couldn't remove the feed picture. Try again.",
            "Couldn't remove the header picture. Try again.",
            // RouteShortcut: a shortcut row this build can't open.
            "Free stuff isn't available in this build.",
            "Likes and reactions isn't available in this build.",
            "Saved isn't available in this build.",
            "Watch history isn't available in this build.",
            // ReelQueue: a reel that wasn't queued.
            "Already in the reel queue",
            "That reel is already saved",
            "The reel queue is full. Try again when it's shorter.",
            // SettingsBackupPreference: export, reset and undo.
            "Couldn't save the settings file. Try again.",
            "Settings reset. Undo the reset puts yours back.",
            "Your settings are back as before the reset.");

    /** A long name: what a placeholder for a name, a file or a folder is filled with. */
    static final String NAME = "Maximiliano Whitmore";

    /** Texts whose values are known to be short, and those values. */
    private static final Map<String, List<String>> VALUES = new HashMap<>();

    static {
        // Each read answers "answered", "no answer" or "failed (...)".
        VALUES.put("Opt-out read: %1$s. Triggered read: %2$s.", Arrays.asList("no answer", "no answer"));
        // HushfacebookPreferenceFragment.PROXY_EXAMPLE.
        VALUES.put("Type a proxy as host:port, like %1$s.", Collections.singletonList("127.0.0.1:10808"));
        // A picture size.
        VALUES.put("Saved at %2$s, under 512 MB, to %1$s", Arrays.asList(NAME, "1080p"));
        VALUES.put("Saved to the gallery at %1$s, under 512 MB", Collections.singletonList("1080p"));
        VALUES.put("Saved at %2$s, not %3$s, to %1$s", Arrays.asList(NAME, "1080p", "1080p"));
        VALUES.put("Saved to the gallery at %1$s, not %2$s", Arrays.asList("1080p", "1080p"));
        // LogBufferManager names the folder a report went to, a letter longer than the long name.
        VALUES.put("Full report saved to %1$s", Collections.singletonList("Download/Hushfacebook"));
    }

    private static final Pattern L10N_CALL = Pattern.compile("\\bL10n\\s*\\.\\s*(?:t|f|quantity)\\s*\\(");
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:(\\d+)\\$)?([a-zA-Z])");
    private static final Pattern DECLARED = Pattern.compile("\\b(?:void|String|boolean|static)\\s+$");

    @Test
    public void theWrapCanSayNo() {
        assertEquals(3, NarrowPhone.lines("This list needs more room than it has. Shorten it, then save again.", 28));
        assertEquals(2, NarrowPhone.lines("This list is too long. Shorten it, then save again.", 28));
        assertEquals("a word wider than a line breaks", 2, NarrowPhone.lines("abcdefghijklmnopqrstuvwxyz0123", 28));
        assertEquals("fourteen CJK letters fill a line", 1, NarrowPhone.lines(repeat(0x8BBE, 14), 28));
        assertEquals("CJK breaks between letters, each two columns", 3, NarrowPhone.lines(repeat(0x8BBE, 29), 28));
        assertEquals("Thai breaks between letters", 2, NarrowPhone.lines("ok " + repeat(0x0E01, 50), 28));
        assertEquals("a combining mark takes no room", 1, NarrowPhone.lines(repeat(0x0E01, 14) + repeat(0x0E34, 14), 28));
        assertEquals("a count is 999, a name 20 letters", "Copied 999 photos to Maximiliano Whitmore",
                filled("Copied %1$d photos to %2$s", null));
        assertEquals("no answer, no answer.", filled("%1$s, %2$s.", "Opt-out read: %1$s. Triggered read: %2$s."));
        assertTrue(problem("en", "Short.", "Short.") == null);
        assertTrue(problem("en", "x", "Saved to %1$s, and the rest of it is far too long") != null);
    }

    @Test
    public void everyToastFitsTwoLinesOfANarrowPhoneInEveryLanguage() throws IOException {
        Map<String, Set<String>> toasts = toastTexts();
        assertTrue("the reading found too few toasts to mean anything: " + toasts.size(), toasts.size() > 150);
        List<String> problems = new ArrayList<>();
        Map<String, Integer> wide = new TreeMap<>();
        for (String english : toasts.keySet()) {
            String said = problem("en", english, english);
            if (said != null) {
                problems.add(said);
                wide.merge("en", 1, Integer::sum);
            }
        }
        for (File table : L10nCatalogTest.tableFiles()) {
            String language = L10nCatalogTest.language(table);
            Map<String, String> rows = L10nCatalogTest.readTable(language);
            for (String english : toasts.keySet()) {
                boolean found = false;
                boolean tooWide = false;
                for (Map.Entry<String, String> row : rows.entrySet()) {
                    String key = row.getKey();
                    if (!key.equals(english) && !key.startsWith(english + "|")) continue;
                    found = true;
                    String said = problem(language, english, row.getValue());
                    if (said != null) {
                        problems.add(said);
                        tooWide = true;
                    }
                }
                if (!found) problems.add(language + " lacks " + english);
                if (tooWide) wide.merge(language, 1, Integer::sum);
            }
        }
        assertEquals(problems.size() + " toasts run past two lines (" + wide + ")", Collections.emptyList(), problems);
    }

    /** The lists above still name what the code holds, so none of them can quietly stop counting. */
    @Test
    public void everyListedToastIsStillInTheCode() throws IOException {
        Map<String, String> files = new HashMap<>();
        Set<String> keys = new TreeSet<>();
        for (Path path : L10nCatalogTest.sources()) {
            String name = path.getFileName().toString();
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
            byte[] kind = L10nCatalogTest.classify(text);
            keys.addAll(l10nLiterals(text, kind, 0, text.length()));
            if (WRAPPERS.containsKey(name) || TEXT_METHODS.containsKey(name)) {
                assertTrue("two sources named " + name, files.put(name, text) == null);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String name : WRAPPERS.keySet()) if (!files.containsKey(name)) missing.add("no file " + name);
        for (Map.Entry<String, List<String>> file : TEXT_METHODS.entrySet()) {
            String text = files.get(file.getKey());
            if (text == null) {
                missing.add("no file " + file.getKey());
                continue;
            }
            byte[] kind = L10nCatalogTest.classify(text);
            for (String method : file.getValue()) {
                if (bodies(text, kind, method).isEmpty()) missing.add("no method " + method + " in " + file.getKey());
            }
        }
        for (String carried : CARRIED) if (!keys.contains(carried)) missing.add("no longer in the code: " + carried);
        assertEquals(Collections.emptyList(), missing);
    }

    // ---- Reading -------------------------------------------------------------------------

    /** Every toast's English, each with where it was read. */
    static Map<String, Set<String>> toastTexts() throws IOException {
        Map<String, Set<String>> found = new TreeMap<>();
        for (Path path : L10nCatalogTest.sources()) {
            String name = path.getFileName().toString();
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
            byte[] kind = L10nCatalogTest.classify(text);
            List<String> wrappers = WRAPPERS.getOrDefault(name, Collections.emptyList());
            List<String> raw = RAW_WRAPPERS.getOrDefault(name, Collections.emptyList());
            String calls = TOAST + (wrappers.isEmpty() ? "" : "|(?<![.\\w])(?:" + String.join("|", wrappers) + ")\\s*\\(");
            Matcher call = Pattern.compile(calls).matcher(text);
            while (call.find()) {
                if (kind[call.start()] != L10nCatalogTest.CODE) continue;
                if (DECLARED.matcher(text.substring(Math.max(0, call.start() - 40), call.start())).find()) continue;
                int open = call.end() - 1;
                int close = L10nCatalogTest.closing(text, kind, open);
                if (close < 0) continue;
                String called = call.group().replaceAll("[\\s(]+$", "");
                List<String> literals = raw.contains(called)
                        ? L10nCatalogTest.literalsIn(text, kind, open + 1, close, null)
                        : l10nLiterals(text, kind, open + 1, close);
                for (String literal : literals) {
                    if (prose(literal)) found.computeIfAbsent(literal, key -> new TreeSet<>()).add(name);
                }
            }
            for (String method : TEXT_METHODS.getOrDefault(name, Collections.emptyList())) {
                for (int[] body : bodies(text, kind, method)) {
                    for (String literal : l10nLiterals(text, kind, body[0], body[1])) {
                        if (prose(literal)) found.computeIfAbsent(literal, key -> new TreeSet<>()).add(name + "#" + method);
                    }
                }
            }
        }
        for (String carried : CARRIED) found.computeIfAbsent(carried, key -> new TreeSet<>()).add("carried");
        return found;
    }

    /** The literals inside each L10n call between [start] and [end]. */
    private static List<String> l10nLiterals(String text, byte[] kind, int start, int end) {
        List<String> found = new ArrayList<>();
        Matcher call = L10N_CALL.matcher(text);
        call.region(start, end);
        while (call.find()) {
            if (kind[call.start()] != L10nCatalogTest.CODE) continue;
            int close = L10nCatalogTest.closing(text, kind, call.end() - 1);
            if (close > 0) found.addAll(L10nCatalogTest.literalsIn(text, kind, call.end(), close, null));
        }
        return found;
    }

    /** Each body of a method named [method] (overloads too), from its brace to the one closing it. */
    private static List<int[]> bodies(String text, byte[] kind, String method) {
        List<int[]> found = new ArrayList<>();
        Matcher declared = Pattern.compile("[\\w<>\\[\\]?]+\\s+" + Pattern.quote(method) + "\\s*\\(").matcher(text);
        while (declared.find()) {
            if (kind[declared.start()] != L10nCatalogTest.CODE || declared.group().matches("(?:return|new|else)\\b[\\s\\S]*")) {
                continue;
            }
            int parameters = L10nCatalogTest.closing(text, kind, declared.end() - 1);
            if (parameters < 0) continue;
            int brace = parameters + 1;
            // Past blanks, comments and a throws clause.
            while (brace < text.length() && (kind[brace] != L10nCatalogTest.CODE
                    || (text.charAt(brace) != '{' && text.charAt(brace) != ';' && text.charAt(brace) != ')'))) {
                if (kind[brace] == L10nCatalogTest.CODE && !Character.isWhitespace(text.charAt(brace))
                        && !text.startsWith("throws", brace) && !Character.isJavaIdentifierPart(text.charAt(brace))
                        && text.charAt(brace) != ',' && text.charAt(brace) != '.') {
                    break;
                }
                brace++;
            }
            if (brace >= text.length() || text.charAt(brace) != '{') continue;
            int depth = 0;
            for (int at = brace; at < text.length(); at++) {
                if (kind[at] != L10nCatalogTest.CODE) continue;
                if (text.charAt(at) == '{') depth++;
                if (text.charAt(at) == '}' && --depth == 0) {
                    found.add(new int[]{brace, at});
                    break;
                }
            }
        }
        return found;
    }

    /** Words for a reader: three letters in a row once the placeholders are gone. */
    private static boolean prose(String literal) {
        return Pattern.compile("\\p{L}{3}").matcher(PLACEHOLDER.matcher(literal).replaceAll("")).find();
    }

    // ---- Checking ------------------------------------------------------------------------

    /** What's wrong with [shown], the [language] text of [english], or null when it fits. */
    static String problem(String language, String english, String shown) {
        String full = filled(shown, english);
        int lines = NarrowPhone.lines(full, NarrowPhone.COLUMNS);
        return lines <= NarrowPhone.LINES ? null : language + " (" + lines + " lines): " + full;
    }

    /** [text] with each placeholder filled: [english]'s known values, else 999 or a 20-letter name. */
    static String filled(String text, String english) {
        List<String> given = english == null ? null : VALUES.get(english);
        Matcher placeholder = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        int next = 0;
        while (placeholder.find()) {
            int index = placeholder.group(1) != null ? Integer.parseInt(placeholder.group(1)) - 1 : next;
            next++;
            String value = given != null && index < given.size() ? given.get(index)
                    : placeholder.group(2).equals("d") ? "999" : NAME;
            placeholder.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        placeholder.appendTail(out);
        return out.toString();
    }

    private static Map<String, List<String>> names(String... fileAndNames) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (int at = 0; at < fileAndNames.length; at += 2) {
            map.put(fileAndNames[at], Arrays.asList(fileAndNames[at + 1].split(" ")));
        }
        return map;
    }

    private static String repeat(int codePoint, int times) {
        StringBuilder out = new StringBuilder();
        for (int at = 0; at < times; at++) out.appendCodePoint(codePoint);
        return out.toString();
    }
}
