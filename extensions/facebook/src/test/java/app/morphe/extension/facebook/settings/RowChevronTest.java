/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.preference.DialogPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.text.Layout;
import android.text.TextDirectionHeuristics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * A row a tap opens something from wears a chevron, so it reads as one by its shape and not only by
 * its title's colour, which was all that set "Licenses" apart from "Version" (WCAG 1.4.1).
 *
 * <p>Laid out on a phone's screen, 411 dp wide, with native text measuring, so a title that wraps at
 * twice the text size wraps here too. Switch rows keep their switch.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class RowChevronTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Every row on the screen whose tap opens a dialog, a file picker, the browser, Android's settings or another page. */
    private static final Set<String> OPENS_SOMETHING = new LinkedHashSet<>(Arrays.asList(
            "Jump to a section", "Text size on the Reels tab", "Switches that are on", "Switches Meta can see", "Pause length", "Pause title", "Break after", "Break length", "Reels before a break", "Posts before a break", "Time per day", "Night hours start", "Night hours end", "Reels in the feed", "Reels that play by themselves", "The Reels tab", "Fewest likes", "Fewest views", "Fewest comments", "Turn gray over", "Sound delay",
            "Everything except Marketplace", "Menu tiles to hide", "Menu tiles before See more", "Menu tile order", "Translate to", "Languages to leave alone", "Languages to keep", "Reactions to leave out of previews", "Reaction face size", "Reaction", "Fold long posts", "Fold long comments", "Fold reel captions",
            "Settings language", "Tab bar position", "Tab bar while scrolling", "Tab order", "Tab to open on", "Feeds opens on", "Home shows", "Group order", "Keep seen posts hidden for", "Where your words work", "Where link posts are hidden", "Where AI posts are hidden", "Words to hide", "Words that keep a post", "People, Pages and sites to hide", "Friends no longer on your list", "Deletes a day", "Your posts to delete", "Delete posts older than", "Reels order", "Story priorities", "Comment order", "Hide reaction counts", "Open comments at", "Recently watched", "Keep watched entries for","Default quality", "Quality on mobile data", "Reels quality", "Stories quality", "Video buffer", "Font file", "Emoji font file", "Home header text", "Header text font", "Emoji after the logo", "Home header picture", "Home feed picture", "Download quality", "Save on", "Save to", "Save folder",
            "Video subfolder", "Photo subfolder",
            "Video file name", "Photo file name", "When you tap Download", "App to send to", "Sellers to hide", "Share sheet items to hide", "Instagram links open in", "Supported links", "Choose which links open here", "Meta App Manager", "Messenger", "Instagram",
            "Quiet hours start", "Quiet hours end", "Lock after", "In-app proxy", "Burn-in guard", "Dim after", "Dim to", "Back to Clean mode", "Show the post date as", "Box darkness",
            "Chat background", "Last chat's background",
            "Friends shown", "Followers shown", "Following shown", "Round picture size",
            "Picture size on posts", "Picture size on comments", "Picture size on reels",
            "Bar opacity", "Blur strength", "Top bar color", "Top bar second color", "Tab bar width", "Tab bar height", "Feed column width", "Refresh rate", "3-dot menu items to hide",
            "Ads in the feed", "Ads on profiles", "Ads in Stories", "Ads in Reels", "Ads in search results",
            "Ads in Marketplace", "Ads in Instant Games", "Usage statistics uploads", "Reel watch history", "Text size", "Accent color", "Badge color", "Messenger badge color", "Logo color", "Selected tab color", "Post text color", "Name color", "Story name color", "Button color", "Count color", "Splash screen logo color","Hide posts with more reactions than", "Hide posts older than",
            "Export settings", "Import settings", "App icon",
            "Export diagnostic report", "Facebook's Whitehat settings", "Mark new settings", "Source code and issues", "Licenses",
            "3-dot menu order for posts", "3-dot menu order for reels"));

    /** Built by the first show(), after a test has set the text size it wants. */
    private ActivityController<Activity> controller;

    @Before
    public void everyPatchIn() throws Exception {
        // A retained export result is intentional. This layout fixture needs the original long summary.
        java.lang.reflect.Field exportState = app.morphe.extension.shared.settings.preference.
                ExportDiagnosticReportPreference.class.getDeclaredField("state");
        exportState.setAccessible(true);
        exportState.set(null, exportState.getType().getEnumConstants()[0]);
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        // Meta App Manager, Messenger and Instagram on the phone put their rows under Supported links,
        // each opening its own page.
        for (String name : Arrays.asList(SupportedLinks.APP_MANAGER, SupportedLinks.MESSENGER, SupportedLinks.INSTAGRAM)) {
            PackageInfo holder = new PackageInfo();
            holder.packageName = name;
            holder.applicationInfo = new ApplicationInfo();
            holder.applicationInfo.packageName = name;
            holder.applicationInfo.enabled = true;
            shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(holder);
        }
    }

    @After
    public void restore() {
        if (controller != null) controller.close();
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        PauseForTests.resume();
        Settings.FONT_SOURCE.resetToDefault();
        Settings.EMOJI_FONT_SOURCE.resetToDefault();
        BaseSettings.SETTINGS_LANGUAGE.resetToDefault();
        RuntimeEnvironment.setFontScale(1f);
    }

    @Test
    public void onlyARowATapOpensSomethingFromWearsAChevron() {
        Set<String> wearing = new LinkedHashSet<>();
        int switches = 0;
        for (View row : rows(show())) {
            Preference preference = item(row);
            ImageView chevron = chevronOf(row);
            if (chevron == null) {
                if (preference instanceof SwitchPreference) {
                    View widget = row.findViewById(android.R.id.switch_widget);
                    assertTrue(preference.getTitle() + " lost its switch", widget instanceof Switch
                            && widget.getVisibility() == View.VISIBLE);
                    switches++;
                }
                continue;
            }
            String title = String.valueOf(preference.getTitle());
            assertFalse(title + " is a section title", preference instanceof PreferenceCategory);
            wearing.add(title);
            assertEquals(title, View.VISIBLE, ((View) chevron.getParent()).getVisibility());
            assertTrue(title, chevron.getDrawable() instanceof ScreenColors.Chevron);
            assertEquals(title + " chevron is read out", View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    chevron.getImportantForAccessibility());
            assertTrue(title + " wears a chevron and has nothing to open", preference instanceof DialogPreference
                    || preference.getOnPreferenceClickListener() != null);
        }
        assertEquals(OPENS_SOMETHING, wearing);
        assertTrue("Licenses and Version still look alike", wearing.contains("Licenses") && !wearing.contains("Version"));
        assertTrue("only " + switches + " switch rows", switches > 10);
    }

    /**
     * Four rows act the moment they're tapped: the paused card turns Hushfacebook back on for the
     * next start, Clear diagnostic data clears it, Check now asks GitHub and says how that went in
     * its own summary, and Use your phone's font takes the picked font away. A chevron there would
     * promise something opens.
     */
    @Test
    public void thePausedCardAndClearActAtOnceAndWearNone() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        // The way back to the phone's font is on the page while a font file is picked.
        Settings.FONT_SOURCE.save("Inter.ttf");
        Settings.EMOJI_FONT_SOURCE.save("Smileys.ttf");
        List<View> rows = rows(show());
        View card = rows.get(0);
        assertTrue(item(card).isSelectable());
        assertNotNull(item(card).getOnPreferenceClickListener());
        assertNull("the paused card wears a chevron", chevronOf(card));
        assertNull("Clear diagnostic data wears a chevron", chevronOf(rowTitled(rows, "Clear diagnostic data")));
        View checkNow = rowTitled(rows, "Check now");
        assertNotNull(item(checkNow).getOnPreferenceClickListener());
        assertNull("Check now wears a chevron", chevronOf(checkNow));
        assertNull("Use your phone's font wears a chevron", chevronOf(rowTitled(rows, "Use your phone's font")));
        assertNull("Remove emoji font file wears a chevron", chevronOf(rowTitled(rows, "Remove emoji font file")));
        assertNull("Return to regular Facebook wears a chevron", chevronOf(rowTitled(rows, "Return to regular Facebook")));
        assertNotNull("Licenses lost its chevron while paused", chevronOf(rowTitled(rows, "Licenses")));
    }

    /** Version and Licenses are one row class, so the list hands one's view to the other. */
    @Test
    public void aRecycledRowTakesItsChevronOffAndPutsItBack() {
        List<View> rows = rows(show());
        View view = rowTitled(rows, "Licenses");
        ListView list = (ListView) view.getParent();
        Preference licenses = item(view);
        Preference version = item(rowTitled(rows, "Version"));
        assertSame(licenses.getClass(), version.getClass());
        ViewGroup frame = view.findViewById(android.R.id.widget_frame);

        assertSame(view, version.getView(view, list));
        assertNull("Version kept the chevron it was handed", chevronOf(view));
        assertEquals("an empty frame still takes room from the text", View.GONE, frame.getVisibility());

        assertSame(view, licenses.getView(view, list));
        assertNotNull(chevronOf(view));
        assertEquals(View.VISIBLE, frame.getVisibility());
        licenses.getView(view, list);
        assertEquals("a second bind added a second chevron", 1, frame.getChildCount());
    }

    @Test
    public void atTwiceTheTextSizeTheChevronStaysInItsCardBesideTheWholeText() {
        RuntimeEnvironment.setFontScale(2f);
        assertPlaced(false);
    }

    @Test
    @Config(qualifiers = "+ar-rXB-ldrtl")
    public void inRightToLeftAtTwiceTheTextSizeTheChevronMirrors() {
        RuntimeEnvironment.setFontScale(2f);
        assertPlaced(true);
    }

    /** Arabic picked under Settings language mirrors the screen on a left-to-right phone (#582). */
    @Test
    public void aPickedRightToLeftLanguageMirrorsTheScreen() {
        BaseSettings.SETTINGS_LANGUAGE.save("ar");
        RuntimeEnvironment.setFontScale(2f);
        assertPlaced(true);
    }

    /** English picked on a right-to-left phone reads left to right (#582). */
    @Test
    @Config(qualifiers = "+ar-rXB-ldrtl")
    public void englishPickedOnARightToLeftPhoneReadsLeftToRight() {
        BaseSettings.SETTINGS_LANGUAGE.save("en");
        RuntimeEnvironment.setFontScale(2f);
        assertPlaced(false);
    }

    /**
     * Every row reads, and lines up, from the right in Arabic. One that starts with "Marketplace" or
     * "Hushfacebook" went by that word and sat on the other side of the screen from the rest.
     */
    @Test
    public void anArabicRowReadsFromTheRightWhateverItStartsWith() {
        BaseSettings.SETTINGS_LANGUAGE.save("ar");
        int named = 0;
        for (View row : rows(show())) {
            for (int id : new int[]{android.R.id.title, android.R.id.summary}) {
                TextView text = row.findViewById(id);
                if (text == null || text.getVisibility() != View.VISIBLE || text.getLayout() == null) continue;
                String words = text.getText().toString();
                if (!TextDirectionHeuristics.ANYRTL_LTR.isRtl(words, 0, words.length())) continue;
                for (int line = 0; line < text.getLayout().getLineCount(); line++) {
                    assertEquals(words, Layout.DIR_RIGHT_TO_LEFT, text.getLayout().getParagraphDirection(line));
                }
                if (!TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(words, 0, words.length())) named++;
            }
        }
        assertTrue("no row starts with a name", named > 0);
    }

    /** A dialog follows the picked language too, and English picked on an Arabic phone reads from the left. */
    @Test
    public void aDialogReadsTheWayItsPageDoes() {
        for (boolean rightToLeft : new boolean[]{true, false}) {
            BaseSettings.SETTINGS_LANGUAGE.save(rightToLeft ? "ar" : "en");
            HushfacebookPreferenceFragment page = (HushfacebookPreferenceFragment) show().getChildFragmentManager()
                    .findFragmentById(SettingsDialog.CONTAINER_ID);
            AlertDialog dialog = page.show(new AlertDialog.Builder(controller.get())
                    .setMessage(L10n.t("Marketplace only")).setPositiveButton(L10n.t("Got it"), null));
            ShadowLooper.idleMainLooper();
            TextView message = dialog.findViewById(android.R.id.message);
            String words = message.getText().toString();
            assertEquals(words, rightToLeft ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR, message.getLayoutDirection());
            assertEquals(words, rightToLeft, message.getTextDirectionHeuristic().isRtl(words, 0, words.length()));
            View buttons = (View) dialog.getButton(AlertDialog.BUTTON_POSITIVE).getParent();
            assertEquals("the buttons with " + words, message.getLayoutDirection(), buttons.getLayoutDirection());
            dialog.dismiss();
        }
    }

    /** An empty box's cursor waits where its hint starts, and what is typed stays on that side. */
    @Test
    public void aTextBoxStartsWhereItsPageDoes() {
        for (boolean rightToLeft : new boolean[]{true, false}) {
            BaseSettings.SETTINGS_LANGUAGE.save(rightToLeft ? "ar" : "en");
            SettingsDialog screen = show();
            // The search box waits behind the bar's button, and only a box on screen takes its page's side.
            openSearch(screen.getView());
            HushfacebookPreferenceFragment page = (HushfacebookPreferenceFragment) screen.getChildFragmentManager()
                    .findFragmentById(SettingsDialog.CONTAINER_ID);
            EditText typed = new EditText(controller.get());
            typed.setId(android.R.id.edit);
            AlertDialog dialog = page.show(new AlertDialog.Builder(controller.get()).setView(typed)
                    .setPositiveButton(L10n.t("Got it"), null));
            ShadowLooper.idleMainLooper();
            for (EditText box : new EditText[]{boxIn(screen.getView()), typed}) {
                for (String words : new String[]{"", "Marketplace"}) {
                    box.setText(words);
                    box.measure(View.MeasureSpec.makeMeasureSpec(dp(300), View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.EXACTLY));
                    box.layout(0, 0, dp(300), dp(48));
                    float start = box.getLayout().getPrimaryHorizontal(0);
                    float end = box.getLayout().getPrimaryHorizontal(words.length());
                    int room = box.getWidth() - box.getTotalPaddingLeft() - box.getTotalPaddingRight();
                    assertEquals("\"" + words + "\" at " + start + " to " + end + " of " + room, rightToLeft,
                            (start + end) / 2 > room / 2f);
                }
            }
            dialog.dismiss();
            screen.dismiss();
            ShadowLooper.idleMainLooper();
        }
    }

    private static void openSearch(View root) {
        View button = searchButton(root, L10n.t("Search settings"));
        assertTrue("no search button in the bar", button != null && button.performClick());
        ShadowLooper.idleMainLooper();
    }

    private static View searchButton(View view, String named) {
        if (view instanceof android.widget.ImageButton
                && named.contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (!(view instanceof ViewGroup)) return null;
        for (int at = 0; at < ((ViewGroup) view).getChildCount(); at++) {
            View found = searchButton(((ViewGroup) view).getChildAt(at), named);
            if (found != null) return found;
        }
        return null;
    }

    private static EditText boxIn(View root) {
        if (root instanceof EditText) return (EditText) root;
        if (!(root instanceof ViewGroup)) return null;
        for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            EditText box = boxIn(((ViewGroup) root).getChildAt(index));
            if (box != null) return box;
        }
        return null;
    }

    @Test
    public void theChevronPointsTheWayItsRowReads() {
        ScreenColors.Chevron chevron = new ScreenColors.Chevron(Color.WHITE, 6);
        chevron.setBounds(0, 0, 48, 72);
        assertTrue(chevron.isAutoMirrored());
        float[] ltr = chevron.points();
        assertTrue("left to right, the tip isn't on the right", ltr[2] > ltr[0] && ltr[2] > ltr[4]);
        assertEquals("the arms aren't even", ltr[1] + ltr[5], 2 * ltr[3], 0.01);
        assertTrue(chevron.setLayoutDirection(View.LAYOUT_DIRECTION_RTL));
        float[] rtl = chevron.points();
        assertTrue("right to left, the tip isn't on the left", rtl[2] < rtl[0] && rtl[2] < rtl[4]);
        assertEquals("not mirrored about its centre", 48 - ltr[2], rtl[2], 0.01);
    }

    /** A row out of reach, such as Import while an export runs, dims its chevron with its text. */
    @Test
    public void aRowOutOfReachDimsItsChevron() {
        SettingsDialog dialog = show();
        Preference importRow = SettingsL10nTest.pageOf(dialog).findPreference("action_import_settings");
        ScreenColors colors = ScreenColors.shown == null ? ScreenColors.DEFAULT : ScreenColors.shown;

        importRow.setEnabled(false);
        ImageView chevron = chevronOf(rowTitled(rows(dialog), "Import settings"));
        assertFalse(chevron.isEnabled());
        assertEquals(ScreenColors.dimmedWhenDisabled(colors.summary).getColorForState(new int[0], 0),
                ((ScreenColors.Chevron) chevron.getDrawable()).currentColor());

        importRow.setEnabled(true);
        chevron = chevronOf(rowTitled(rows(dialog), "Import settings"));
        assertTrue(chevron.isEnabled());
        assertEquals(colors.summary, ((ScreenColors.Chevron) chevron.getDrawable()).currentColor());
    }

    /**
     * Every chevron at [rightToLeft]'s end of its row: inside the row's card, clear of its title and
     * summary, which show in full, and pointing the way the row reads.
     */
    private void assertPlaced(boolean rightToLeft) {
        List<View> rows = rows(show());
        assertEquals(2f, controller.get().getResources().getConfiguration().fontScale, 0f);
        int inset = dp(10);
        List<String> placed = new ArrayList<>();
        for (View row : rows) {
            ImageView chevron = chevronOf(row);
            if (chevron == null) continue;
            String name = String.valueOf(item(row).getTitle());
            placed.add(name);
            int left = leftIn(chevron, row);
            int right = left + chevron.getWidth();
            int top = topIn(chevron, row);
            assertEquals(name, dp(16), chevron.getWidth());
            assertEquals(name, dp(24), chevron.getHeight());
            assertTrue(name + ": the chevron is outside its card, " + left + ".." + right + " of " + row.getWidth(),
                    left >= inset && right <= row.getWidth() - inset);
            assertTrue(name + ": the chevron is outside its row", top >= 0 && top + chevron.getHeight() <= row.getHeight());
            assertEquals(name + ": the chevron is on the wrong end", rightToLeft, left < row.getWidth() / 2);
            for (int id : new int[]{android.R.id.title, android.R.id.summary}) {
                TextView text = row.findViewById(id);
                if (text == null || text.getVisibility() != View.VISIBLE) continue;
                int textLeft = leftIn(text, row);
                int textRight = textLeft + text.getWidth();
                assertTrue(name + ": the chevron sits on \"" + text.getText() + "\"",
                        rightToLeft ? right <= textLeft : textRight <= left);
                assertEquals(name + ": \"" + text.getText() + "\" was cut off", 0, cutOff(text));
            }
            assertEquals(name, rightToLeft ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR,
                    chevron.getDrawable().getLayoutDirection());
            float[] at = ((ScreenColors.Chevron) chevron.getDrawable()).points();
            assertEquals(name + " points the wrong way", rightToLeft, at[2] < at[0]);
        }
        assertEquals("rows with a chevron: " + placed, OPENS_SOMETHING.size(), placed.size());
        // At twice the text size the rows have to wrap, or this proves nothing about wrapping.
        for (View row : rows) {
            if (!"action_export_diagnostic_report".equals(item(row).getKey())) continue;
            TextView summary = row.findViewById(android.R.id.summary);
            assertTrue("nothing wrapped at twice the text size", summary.getLineCount() > 2);
            return;
        }
        throw new AssertionError("no export row");
    }

    private SettingsDialog show() {
        if (controller == null) controller = Robolectric.buildActivity(Activity.class).setup();
        return SettingsL10nTest.show(controller.get());
    }

    /** Every row the list draws, laid out on the phone's width, tall enough that none is left off. */
    private List<View> rows(SettingsDialog dialog) {
        ListView list = dialog.getView().findViewById(android.R.id.list);
        HushfacebookPreferenceFragment page = (HushfacebookPreferenceFragment) dialog.getChildFragmentManager()
                .findFragmentById(SettingsDialog.CONTAINER_ID);
        // Verify every preference row independently of the category shell.
        list.setAdapter(page.getPreferenceScreen().getRootAdapter());
        list.setOnItemClickListener(page.getPreferenceScreen());
        assertNotNull("no list in the dialog", list);
        int width = controller.get().getResources().getDisplayMetrics().widthPixels;
        list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1_000_000, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, width, 1_000_000);
        List<View> rows = new ArrayList<>();
        for (int index = 0; index < list.getChildCount(); index++) rows.add(list.getChildAt(index));
        assertEquals("the list left rows off", list.getAdapter().getCount(), rows.size());
        return rows;
    }

    private static View rowTitled(List<View> rows, String title) {
        for (View row : rows) {
            if (title.contentEquals(String.valueOf(item(row).getTitle()))) return row;
        }
        throw new AssertionError("no row titled " + title);
    }

    private static Preference item(View row) {
        ListView list = (ListView) row.getParent();
        return (Preference) list.getItemAtPosition(list.getPositionForView(row));
    }

    private static ImageView chevronOf(View row) {
        View chevron = row.findViewWithTag(ScreenColors.CHEVRON);
        return chevron instanceof ImageView ? (ImageView) chevron : null;
    }

    private static int leftIn(View view, View row) {
        int x = 0;
        for (View at = view; at != row; at = (View) at.getParent()) x += at.getLeft();
        return x;
    }

    private static int topIn(View view, View row) {
        int y = 0;
        for (View at = view; at != row; at = (View) at.getParent()) y += at.getTop();
        return y;
    }

    /** How many characters [text] leaves off behind an ellipsis. */
    private static int cutOff(TextView text) {
        Layout layout = text.getLayout();
        assertNotNull("\"" + text.getText() + "\" was never laid out", layout);
        int cut = 0;
        for (int line = 0; line < layout.getLineCount(); line++) cut += layout.getEllipsisCount(line);
        return cut;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }
}
