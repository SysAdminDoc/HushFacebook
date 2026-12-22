/*
 * Copyright 2026 HushThreads contributors
 * https://github.com/SysAdminDoc/HushThreads
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.util.TypedValue;
import android.widget.Toast;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/** A toast says all of its message on Android 12 and later, which cut a text toast after two lines. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ToastTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Where an S22 cut its toasts at font scale 1, in text sizes. */
    private static final float S22_LINE = 15.1f;

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        ShadowToast.reset();
    }

    @Test
    public void aMessageOverTwoLinesGoesOutAsTwoToasts() {
        assertEquals(Arrays.asList("Saving the video now...", "To cancel, open Downloads in the Hushfacebook settings."),
                ToastText.parts(context, "Saving the video now... To cancel, open Downloads in the Hushfacebook settings."));
    }

    @Test
    public void sentencesThatFitTogetherShareAToast() {
        String fits = "Font file removed. Restart Facebook to see the change.";
        assertEquals(Collections.singletonList(fits), ToastText.parts(context, fits));
    }

    /** Android 11 and older draw the whole toast, so nothing is split there. */
    @Test
    @Config(sdk = 30)
    public void anOlderPhoneGetsTheWholeMessageAtOnce() {
        String message = "Saving the video now... To cancel, open Downloads in the Hushfacebook settings.";
        assertEquals(Collections.singletonList(message), ToastText.parts(context, message));
    }

    /** With larger text fewer words fit the same toast. */
    @Test
    public void largerTextLeavesLessInEachToast() {
        RuntimeEnvironment.setFontScale(1.5f);
        assertEquals(Arrays.asList("Font file removed.", "Restart Facebook to see the change."),
                ToastText.parts(context, "Font file removed. Restart Facebook to see the change."));
    }

    /** A sentence, or one word, too long for a toast goes on in the next one with nothing dropped. */
    @Test
    public void aSentenceTooLongForOneToastGoesOnInTheNext() {
        String path = String.join("/", Collections.nCopies(30, "Download"));
        for (String message : new String[] {path, "The file pause.txt couldn't be removed from " + path + " just now",
                "One line\nanother line\na third line that would be cut"}) {
            List<String> parts = ToastText.parts(context, message);
            assertTrue(message, parts.size() > 1);
            assertEquals(letters(message), letters(String.join("", parts)));
            for (String part : parts) assertTrue(part, lines(part) <= 2);
        }
    }

    /** The second toast read "stopped waiting.Nothing was changed.": the end of one sentence stuck to the next. */
    @Test
    public void aSentenceThatSharesTheLastToastKeepsItsSpace() {
        List<String> parts = ToastText.parts(context, "The app holding that file is taking too long, so Hushfacebook "
                + "stopped waiting. Nothing was changed.");
        assertEquals(parts.toString(), 2, parts.size());
        assertTrue(parts.toString(), parts.get(1).endsWith("stopped waiting. Nothing was changed."));
    }

    /**
     * Android keeps five of an app's toasts and drops the rest, so with large text the end of a
     * long message never showed. The ones past four wait until one before them is gone.
     */
    @Test
    public void aMessageOfManyToastsShowsAllOfThemInOrder() {
        String message = String.join(" ", Collections.nCopies(7, "This one sentence is long enough for a toast of its own."));
        RuntimeEnvironment.setFontScale(1.3f);
        List<String> parts = ToastText.parts(context, message);
        assertTrue("Android would keep all " + parts.size(), parts.size() > 5);
        ToastText.show(context, message, Toast.LENGTH_LONG);
        ToastText.show(context, "Later", Toast.LENGTH_LONG);
        List<Toast> shown = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getShownToasts();
        List<String> expected = new ArrayList<>(parts);
        expected.add("Later");
        for (int gone = 0; gone < expected.size(); gone++) {
            assertEquals("after " + gone, Math.min(expected.size(), gone + 4), shown.size());
            // Android can say so twice.
            hide(shown.get(gone));
            hide(shown.get(gone));
        }
        List<String> texts = new ArrayList<>();
        for (Toast toast : shown) texts.add(text(toast));
        assertEquals(expected, texts);
    }

    /** Many messages at once don't go on for a minute: one that has begun ends, then only the newest follows. */
    @Test
    public void theNewestMessageTakesThePlaceOfTheOnesWaiting() {
        String longOne = String.join(" ", Collections.nCopies(6, "This one sentence is long enough for a toast of its own."));
        RuntimeEnvironment.setFontScale(1.3f);
        List<String> expected = new ArrayList<>(ToastText.parts(context, longOne));
        assertTrue("it has to start and not end: " + expected.size(), expected.size() > 4);
        ToastText.show(context, longOne, Toast.LENGTH_LONG);
        for (int i = 1; i <= 20; i++) ToastText.show(context, "Saved " + i, Toast.LENGTH_SHORT);
        expected.add("Saved 20");
        List<Toast> shown = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getShownToasts();
        for (int gone = 0; gone < shown.size(); gone++) hide(shown.get(gone));
        List<String> texts = new ArrayList<>();
        for (Toast toast : shown) texts.add(text(toast));
        assertEquals(expected, texts);
    }

    /** Android can drop a toast, and then it's never hidden. What waited behind it still shows. */
    @Test
    public void aDroppedToastDoesNotHoldUpTheRest() {
        for (int i = 0; i < 5; i++) ToastText.show(context, "Toast " + i, Toast.LENGTH_SHORT);
        assertEquals(4, ShadowToast.shownToastCount());
        ShadowLooper.idleMainLooper(9, TimeUnit.SECONDS);
        assertEquals("given up while it could still be up", 4, ShadowToast.shownToastCount());
        ShadowLooper.idleMainLooper(60, TimeUnit.SECONDS);
        assertEquals(5, ShadowToast.shownToastCount());
        assertEquals("Toast 4", ShadowToast.getTextOfLatestToast());
    }

    /** Whatever a toast says, in every language, with large text and Android's Bold text too, it shows whole. */
    @Test
    public void everyToastInEveryLanguageShowsWhole() throws Exception {
        Map<String, List<String>> shown = new TreeMap<>();
        shown.put("en", new ArrayList<>());
        for (String english : ToastLengthTest.toastTexts().keySet()) {
            shown.get("en").add(ToastLengthTest.filled(english, english));
        }
        for (File table : L10nCatalogTest.tableFiles()) {
            String language = L10nCatalogTest.language(table);
            List<String> texts = new ArrayList<>();
            for (Map.Entry<String, String> row : L10nCatalogTest.readTable(language).entrySet()) {
                texts.add(ToastLengthTest.filled(row.getValue(), row.getKey()));
            }
            shown.put(language, texts);
        }
        assertTrue("too few languages to mean anything: " + shown.keySet(), shown.size() > 14);
        List<String> wrong = new ArrayList<>();
        int split = 0;
        for (Map.Entry<String, List<String>> language : shown.entrySet()) {
            RuntimeEnvironment.setQualifiers(qualifier(language.getKey()));
            for (float[] look : new float[][] {{1f, 400}, {1.3f, 400}, {1.5f, 400}, {1f, 700}}) {
                RuntimeEnvironment.setFontScale(look[0]);
                context.getResources().getConfiguration().fontWeightAdjustment = (int) look[1] - 400;
                // From Android 14, 14sp text at font scale 1.5 comes out at 22dp, not 21.
                float larger = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, context.getResources().getDisplayMetrics())
                        / (14 * context.getResources().getDisplayMetrics().density);
                assertTrue("this Android doesn't scale on a curve: " + larger, look[0] < 1.5f || larger > 1.53f);
                String at = language.getKey() + " at " + look[0] + ", weight " + (int) look[1];
                for (String text : language.getValue()) {
                    if (text.trim().isEmpty()) continue;
                    List<String> parts = ToastText.parts(context, text);
                    if (parts.size() > 1) split++;
                    StringBuilder all = new StringBuilder();
                    for (String part : parts) all.append(unmarked(part));
                    if (!letters(text).equals(letters(all.toString()))) wrong.add(at + " lost some of: " + text);
                    // Each toast is a piece of the text as it's written, the spaces inside it included.
                    int from = 0;
                    for (String part : parts) {
                        String words = unmarked(part);
                        int found = text.indexOf(words, from);
                        if (found < 0) wrong.add(at + " changed: " + part);
                        else from = found + words.length();
                    }
                    for (String part : parts) {
                        if (lines(part, larger, (int) look[1]) > 2) wrong.add(at + " cut: " + part);
                    }
                }
            }
        }
        assertTrue(wrong.size() + ": " + wrong.subList(0, Math.min(10, wrong.size())), wrong.isEmpty());
        assertTrue("nothing was long enough to split", split > 100);
    }

    /**
     * Android lays a toast out from the side its first letter reads from. An Arabic one that starts with
     * "Marketplace", or whose second toast starts with "Facebook", had its words out of order.
     */
    @Test
    public void anArabicToastReadsFromTheRightWhateverItStartsWith() throws Exception {
        RuntimeEnvironment.setQualifiers("ar");
        List<String> wrong = new ArrayList<>();
        int whole = 0;
        int later = 0;
        for (float scale : new float[] {1f, 1.15f, 1.3f, 1.5f, 1.8f}) {
            RuntimeEnvironment.setFontScale(scale);
            for (Map.Entry<String, String> row : L10nCatalogTest.readTable("ar").entrySet()) {
                // Filled in, as it's shown: the "d" of a number's placeholder is a letter, the number isn't.
                String text = ToastLengthTest.filled(row.getValue(), row.getKey());
                if (!TextDirectionHeuristics.ANYRTL_LTR.isRtl(text, 0, text.length())) continue;
                List<String> parts = ToastText.parts(context, text);
                for (int i = 0; i < parts.size(); i++) {
                    String part = parts.get(i);
                    if (!rightToLeft(part)) wrong.add(scale + ": " + part);
                    if (part.equals(unmarked(part))) continue;
                    if (i == 0) whole++;
                    else later++;
                }
            }
        }
        assertTrue(wrong.size() + ": " + wrong.subList(0, Math.min(10, wrong.size())), wrong.isEmpty());
        assertTrue("no message starts in another script", whole > 0);
        assertTrue("no second toast starts in another script", later > 0);
    }

    /** Before Android 12 a toast isn't split, and it read from the wrong side all the same. */
    @Test
    @Config(sdk = 30)
    public void anArabicToastOnAnOlderPhoneReadsFromTheRight() throws Exception {
        RuntimeEnvironment.setQualifiers("ar");
        String text = L10nCatalogTest.readTable("ar").get("Marketplace only and Events only are off.");
        assertTrue("it no longer starts with a name: " + text, !rightToLeft(text));
        ToastText.show(context, text, Toast.LENGTH_SHORT);
        assertTrue(rightToLeft(ShadowToast.getTextOfLatestToast()));
        assertEquals(text, unmarked(ShadowToast.getTextOfLatestToast()));
    }

    /** An English message reads from the left when a name in it, its first word or a later toast's, is in Arabic. */
    @Test
    public void anEnglishToastReadsFromTheLeftWhateverItStartsWith() {
        String name = "" + (char) 0x0645 + (char) 0x0631 + (char) 0x064A + (char) 0x0645;
        String first = name + " wrote it.";
        String second = "The post you saved to this phone is back in the list now. " + first;
        for (String message : new String[] {first, second}) {
            List<String> parts = ToastText.parts(context, message);
            String last = parts.get(parts.size() - 1);
            assertEquals(message, message.equals(first) ? 1 : 2, parts.size());
            assertEquals(first, unmarked(last));
            assertTrue(last, !rightToLeft(last));
        }
    }

    /** What the extension says goes through the same split, in order. */
    @Test
    public void aToastShowsEachPart() {
        Utils.showToastLong("The app holding the last settings file still hasn't answered. Try again later.");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, ShadowToast.shownToastCount());
        assertTrue(ShadowToast.showedToast("The app holding the last settings file still hasn't answered."));
        assertEquals("Try again later.", ShadowToast.getTextOfLatestToast());
    }

    /** The resource qualifier of a table's language: "pt-rbr" is "pt-rBR", "in" is "in". */
    private static String qualifier(String language) {
        int region = language.indexOf("-r");
        return region < 0 ? language : language.substring(0, region + 2) + language.substring(region + 2).toUpperCase(java.util.Locale.ROOT);
    }

    /** [part] without the mark in front that says which way it reads. */
    private static String unmarked(String part) {
        return part.charAt(0) == 0x200F || part.charAt(0) == 0x200E ? part.substring(1) : part;
    }

    /** Whether Android lays [text] out from the right, the way a toast's own text view asks. */
    private static boolean rightToLeft(String text) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), new TextPaint(), 10_000).build()
                .getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT;
    }

    private static String letters(String text) {
        return text.replaceAll("\\s+", "");
    }

    /** Tells the app [toast] is gone, the way Android does. */
    private static void hide(Toast toast) {
        List<Toast.Callback> callbacks = ReflectionHelpers.getField(toast, "mCallbacks");
        for (Toast.Callback callback : callbacks) callback.onToastHidden();
    }

    private static String text(Toast toast) {
        // Robolectric keeps the text on its shadow and leaves the toast's own field empty.
        return ReflectionHelpers.getField(Shadows.shadowOf(toast), "text");
    }

    private static int lines(String text) {
        return lines(text, 1f, 400);
    }

    /** The lines [text] takes in a toast as wide as the S22's, drawn [larger] than at font scale 1 in a font of [weight]. */
    private static int lines(String text, float larger, int weight) {
        TextPaint paint = new TextPaint();
        paint.setTextSize(200 * larger);
        if (weight != 400) paint.setTypeface(Typeface.create(Typeface.DEFAULT, weight, false));
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, Math.round(200 * S22_LINE)).build()
                .getLineCount();
    }
}
