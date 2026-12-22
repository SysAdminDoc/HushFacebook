/*
 * Copyright 2026 HushThreads contributors
 * https://github.com/SysAdminDoc/HushThreads
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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

    /** Whatever a toast says, in every language and at a larger font size too, it shows whole. */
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
            for (float scale : new float[] {1f, 1.3f}) {
                RuntimeEnvironment.setFontScale(scale);
                for (String text : language.getValue()) {
                    if (text.trim().isEmpty()) continue;
                    List<String> parts = ToastText.parts(context, text);
                    if (parts.size() > 1) split++;
                    if (!letters(text).equals(letters(String.join("", parts)))) wrong.add(language.getKey() + " lost some of: " + text);
                    for (String part : parts) {
                        if (lines(part, scale) > 2) wrong.add(language.getKey() + " at " + scale + " cut: " + part);
                    }
                }
            }
        }
        assertTrue(wrong.size() + ": " + wrong.subList(0, Math.min(10, wrong.size())), wrong.isEmpty());
        assertTrue("nothing was long enough to split", split > 100);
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

    private static String letters(String text) {
        return text.replaceAll("\\s+", "");
    }

    private static int lines(String text) {
        return lines(text, 1f);
    }

    /** The lines [text] takes in a toast as wide as the S22's, at font size [scale]. */
    private static int lines(String text, float scale) {
        TextPaint paint = new TextPaint();
        paint.setTextSize(200 * scale);
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, Math.round(200 * S22_LINE)).build()
                .getLineCount();
    }
}
