/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.text.Layout;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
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

import java.util.EnumSet;

import app.morphe.extension.facebook.feed.HiddenTallyForTests;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The main page's categories share a card per group, and an open section's rows share one card,
 * each inset 18 dp and rounded 14 dp at its top and bottom (HushGram's look). Every row leads with
 * a 24 dp icon a screen reader skips, section titles are small caps in the heading colour, and the
 * switch is a green pill with a round knob.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 37}, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class SettingsCardsTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // Feed tests earlier in the same JVM leave counts in the static tally.
        HiddenTallyForTests.clear();
        // Sections open in place under their rows here, which is what these cards are about.
        Settings.CATEGORY_OWN_PAGE.save(false);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        Settings.CATEGORY_OWN_PAGE.resetToDefault();
        PauseForTests.resume();
        RuntimeEnvironment.setFontScale(1f);
    }

    @Test public void theMainPagesCategoriesShareARoundedCardPerGroup() {
        ScreenColors colors = ScreenColors.current();
        int radius = dp(ScreenColors.CARD_RADIUS_DP);
        int sections = 0;
        for (int at = 0; at < list().getCount(); at++) {
            if (!isSection(at)) continue;
            String name = String.valueOf(item(at).getTitle());
            // The group's name sits over its card, and the next group's name, or the rows that end
            // the page, under it.
            boolean opens = !isSection(at - 1);
            boolean closes = !isSection(at + 1);
            View row = render(at);
            GradientDrawable card = card(row);
            float[] radii = card.getCornerRadii();
            assertEquals(name + " top corners", opens ? radius : 0, radii[0], 0.01);
            assertEquals(name + " top corners", opens ? radius : 0, radii[2], 0.01);
            assertEquals(name + " bottom corners", closes ? radius : 0, radii[4], 0.01);
            assertEquals(name + " bottom corners", closes ? radius : 0, radii[6], 0.01);
            assertEquals(name, colors.card, card.getColor().getDefaultColor());
            Rect drawn = drawn(row);
            assertEquals(name + " is off the cards' line", dp(ScreenColors.CARD_SIDE_DP), drawn.left);
            assertEquals(name + " is off the cards' line", row.getWidth() - dp(ScreenColors.CARD_SIDE_DP), drawn.right);
            assertEquals(name + " top", opens ? dp(4) : -dp(1), drawn.top);
            assertEquals(name + " bottom", closes ? row.getHeight() - dp(4) : row.getHeight(), drawn.bottom);
            assertTrue(name + " is shorter than a touch target", row.getHeight() >= dp(ScreenColors.LINK_ROW_DP));
            assertEquals(name, dp(ScreenColors.LINK_ROW_DP), row.getMinimumHeight());
            TextView title = row.findViewById(android.R.id.title);
            assertEquals(name, sp(ScreenColors.TITLE_SP), title.getTextSize(), 0.01);
            TextView purpose = row.findViewById(android.R.id.summary);
            assertTrue(name + " shows its purpose line", purpose == null || purpose.getVisibility() != View.VISIBLE);
            sections++;
        }
        assertEquals("every section opens from a row on the page", page.sections().size(), sections);
    }

    private static boolean leads(Preference item) {
        return FavoriteSwitchesScreen.ROW.equals(item.getKey()) || SettingsNavigation.RESTART_NOW.equals(item.getKey());
    }

    private boolean isSection(int at) {
        if (at < 0 || at >= list().getCount()) return false;
        String key = item(at).getKey();
        return key != null && key.startsWith("section_");
    }

    @Test public void anOpenSectionsRowsShareOneInsetRoundedCard() {
        ScreenColors colors = ScreenColors.current();
        int cards = 0;
        int rows = 0;
        for (Preference section : page.sections()) {
            String key = "section_" + page.navigation.sectionId(section);
            tap(key);
            int header = position(key);
            // Switches that are on and Restart Facebook lead Pause, backup and diagnostics on a
            // card of their own, closed before its first subheading.
            int start = header;
            while (start + 1 < list().getCount() && leads(item(start + 1))) start++;
            if (start > header) {
                float[] lead = card(render(start)).getCornerRadii();
                assertEquals(section.getTitle() + "'s leading card stays open", dp(ScreenColors.CARD_RADIUS_DP), lead[4], 0.01);
            }
            int end = start + 1;
            while (end < list().getCount() && item(end).getParent() == section) end++;
            assertTrue(section.getTitle() + " opened on nothing", end > start + 1);
            for (int at = start + 1; at < end; at++) {
                Preference item = item(at);
                if (item instanceof SettingsRows.Subheading) continue;
                String name = section.getTitle() + " > " + item.getTitle();
                boolean opens = !(item(at - 1).getParent() == section && !(item(at - 1) instanceof SettingsRows.Subheading));
                boolean closes = !(at + 1 < end && !(item(at + 1) instanceof SettingsRows.Subheading));
                if (opens && closes && item.getClass() == SettingsRows.Row.class && !item.isSelectable()
                        && item.getIcon() == null) {
                    // A plain line alone on its card is a note on the page instead.
                    assertNull(name + " sits on a card of its own", render(at).getBackground());
                    continue;
                }
                View row = render(at);
                GradientDrawable card = card(row);
                float[] radii = card.getCornerRadii();
                assertEquals(name + " top corners", opens ? dp(ScreenColors.CARD_RADIUS_DP) : 0, radii[0], 0.01);
                assertEquals(name + " top corners", opens ? dp(ScreenColors.CARD_RADIUS_DP) : 0, radii[2], 0.01);
                assertEquals(name + " bottom corners", closes ? dp(ScreenColors.CARD_RADIUS_DP) : 0, radii[4], 0.01);
                assertEquals(name + " bottom corners", closes ? dp(ScreenColors.CARD_RADIUS_DP) : 0, radii[6], 0.01);
                assertEquals(name, colors.card, card.getColor().getDefaultColor());
                Rect drawn = drawn(row);
                assertEquals(name + " is off the cards' line", dp(ScreenColors.CARD_SIDE_DP), drawn.left);
                assertEquals(name + " is off the cards' line", row.getWidth() - dp(ScreenColors.CARD_SIDE_DP), drawn.right);
                assertEquals(name + " top", opens ? dp(4) : -dp(1), drawn.top);
                assertEquals(name + " bottom", closes ? row.getHeight() - dp(4) : row.getHeight(), drawn.bottom);
                assertEquals(name, dp(ScreenColors.ROW_DP), row.getMinimumHeight());
                assertEquals(name, dp(ScreenColors.CARD_SIDE_DP + 16), row.getPaddingStart());
                assertEquals(name, dp(ScreenColors.CARD_SIDE_DP + 16), row.getPaddingEnd());
                TextView title = row.findViewById(android.R.id.title);
                if (title != null) assertEquals(name, sp(ScreenColors.TITLE_SP), title.getTextSize(), 0.01);
                if (opens) cards++;
                rows++;
            }
            tap(key);
        }
        assertTrue("too few rows to mean anything: " + rows, rows > 150);
        assertTrue("a section is more than one card, or none: " + cards, cards >= page.sections().size());
    }

    /**
     * With Pinch to zoom off, the first switch under it says to turn it on first and keeps its
     * description behind a plain "?"; the next ones in its card don't say it again. A search still
     * lists the whole line (HushGram's 2026-12-28 settings).
     */
    @Test public void greyedOutRowsSayWhyOnceACard() {
        Settings.PINCH_TO_ZOOM.save(false);
        try {
            dialog.dismiss();
            dialog = SettingsL10nTest.show(controller.get());
            page = SettingsL10nTest.pageOf(dialog);
            tap("section_" + page.navigation.sectionId(sectionHolding(Settings.PINCH_TO_ZOOM_KEEP.key)));
            String why = L10n.f("Turn on %1$s first.", L10n.isolate(SwitchLabels.title(Settings.PINCH_TO_ZOOM)));
            View first = render(position(Settings.PINCH_TO_ZOOM_KEEP.key));
            TextView line = first.findViewById(android.R.id.summary);
            assertEquals(View.VISIBLE, line.getVisibility());
            assertEquals(why, line.getText().toString());
            Drawable end = ((TextView) first.findViewById(android.R.id.title)).getCompoundDrawablesRelative()[2];
            if (end instanceof DescriptionInfo.Beside) end = ((DescriptionInfo.Beside) end).second;
            assertTrue("the description has no \"?\" to sit behind: " + end, end instanceof DescriptionInfo.Mark);
            assertEquals("the \"?\" isn't plain hint grey", ScreenColors.current().hint, ((DescriptionInfo.Mark) end).color);
            for (BooleanSetting next : new BooleanSetting[]{Settings.PINCH_TO_ZOOM_DOUBLE_TAP, Settings.PINCH_TO_ZOOM_DIM,
                    Settings.PINCH_TO_ZOOM_REELS}) {
                TextView again = render(position(next.key)).findViewById(android.R.id.summary);
                assertTrue(next.key + " says why again: " + again.getText(),
                        again.getVisibility() != View.VISIBLE || again.getText().length() == 0);
            }
            assertTrue("search lost the line", String.valueOf(page.findPreference(Settings.PINCH_TO_ZOOM_DIM.key)
                    .getSummary()).endsWith(L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.PINCH_TO_ZOOM)))));
        } finally {
            Settings.PINCH_TO_ZOOM.resetToDefault();
        }
    }

    /**
     * A working row of choices shows its pick at the end of its title's line and what the pick does
     * behind its "?" (HushGram's 2026-12-28 settings); the row keeps its whole line for search.
     */
    @Test public void aChoiceRowShowsItsPickAtTheEndOfItsTitlesLine() {
        int checked = 0;
        for (Preference section : page.sections()) {
            String key = "section_" + page.navigation.sectionId(section);
            tap(key);
            for (int at = position(key) + 1; at < list().getCount() && item(at).getParent() == section; at++) {
                if (!(item(at) instanceof ValueRows.PlainSummaryList) || !item(at).isEnabled()) continue;
                android.preference.ListPreference choices = (android.preference.ListPreference) item(at);
                CharSequence pick = choices.getEntry();
                if (pick == null || pick.length() > RestingRows.VALUE_AT_END_CHARS) continue;
                String name = section.getTitle() + " > " + choices.getTitle();
                View row = render(at);
                TextView title = row.findViewById(android.R.id.title);
                TextView summary = row.findViewById(android.R.id.summary);
                assertEquals(name, pick.toString(), summary.getText().toString());
                assertEquals(name, View.VISIBLE, summary.getVisibility());
                assertTrue(name + ": not at the end", RestingRows.atEnd(summary));
                assertTrue(name + ": not past the title", summary.getLeft() >= title.getRight());
                int textEdge = ((View) title.getParent()).getPaddingStart()
                        + ((ViewGroup.MarginLayoutParams) title.getLayoutParams()).getMarginStart();
                assertEquals(name + ": the title left the row's text edge", textEdge, title.getLeft());
                Drawable end = title.getCompoundDrawablesRelative()[2];
                if (end instanceof DescriptionInfo.Beside) end = ((DescriptionInfo.Beside) end).second;
                assertTrue(name + ": what the pick does has no \"?\"", end instanceof DescriptionInfo.Mark);
                assertTrue(name + ": search lost the line", choices.getSummary().length() > 0);
                checked++;
            }
            tap(key);
        }
        assertTrue("no row of choices to check", checked > 0);
    }

    /** A switch is its name, its "?" and the switch: no leading icon, so the names line up at the card's text edge. */
    @Test public void aSwitchLeadsWithItsNameNotAnIcon() {
        String key = "section_" + page.navigation.sectionId(sectionHolding(Settings.TAP_TO_PLAY.key));
        tap(key);
        assertNull(page.findPreference(Settings.TAP_TO_PLAY.key).getIcon());
        View row = render(position(Settings.TAP_TO_PLAY.key));
        ImageView icon = row.findViewById(android.R.id.icon);
        assertTrue("an icon shows", icon == null || !icon.isShown() || icon.getVisibility() != View.VISIBLE
                || ((View) icon.getParent()).getVisibility() != View.VISIBLE);
    }

    @Test public void aSectionTitleIsASentenceCaseLabelInTheSummaryGrey() {
        page.navigation.search("video");
        ShadowLooper.idleMainLooper();
        int headings = 0;
        for (int at = 0; at < list().getCount(); at++) {
            if (!(item(at) instanceof PreferenceCategory)) continue;
            View row = render(at);
            TextView title = row.findViewById(android.R.id.title);
            String name = String.valueOf(item(at).getTitle());
            assertEquals(name, ScreenColors.current().summary, title.getCurrentTextColor());
            assertEquals(name, sp(ScreenColors.LABEL_SP), title.getTextSize(), 0.01);
            assertEquals(name, 0f, title.getLetterSpacing(), 0.0001f);
            assertFalse(name + " is in capitals", title.isAllCaps());
            assertEquals(name, dp(ScreenColors.CARD_SIDE_DP + 4), row.getPaddingStart());
            assertEquals(name, dp(ScreenColors.LABEL_ABOVE_DP), row.getPaddingTop());
            assertEquals(name, dp(ScreenColors.CARD_SIDE_DP + 4), row.getPaddingEnd());
            assertEquals(name, dp(ScreenColors.LABEL_BELOW_DP), row.getPaddingBottom());
            assertEquals(name + " keeps a row's height", 0, row.getMinimumHeight());
            // A category's row is its title alone; a subheading's title sits in a box of its own.
            View box = (View) title.getParent();
            if (box != null && box != row) {
                assertEquals(name + " keeps the room above its text", 0, box.getPaddingTop());
                assertEquals(name + " keeps the room under its text", 0, box.getPaddingBottom());
            }
            headings++;
        }
        assertTrue("the search found no section", headings > 0);
    }

    /**
     * A plain line a card would hold alone, as the feed's tally, is a grey note on the page. With
     * nothing hidden yet it's that one line, with no "Hidden since Facebook started" over it.
     */
    @Test public void theFeedsTallyIsANoteOnThePageNotACard() {
        tap("section_" + page.navigation.sectionId(sectionHolding(Settings.HIDE_SPONSORED_POSTS.key)));
        int at = -1;
        for (int i = 0; i < list().getCount(); i++) {
            if ("Nothing hidden yet. Scroll Home and come back.".contentEquals(String.valueOf(item(i).getSummary()))) at = i;
        }
        assertTrue("no tally on the feed's page", at >= 0);
        assertNull("a heading over nothing to list", item(at).getTitle());
        View row = render(at);
        assertNull("the tally sits on a card", row.getBackground());
        TextView summary = row.findViewById(android.R.id.summary);
        assertEquals(ScreenColors.current().summary, summary.getCurrentTextColor());
        assertEquals(dp(ScreenColors.CARD_SIDE_DP + 4), row.getPaddingStart());
        assertEquals("the tally touches the tabs' hairline", dp(ScreenColors.NOTE_TOP_DP), row.getPaddingTop());
        View toggle = render(position(Settings.HIDE_SPONSORED_POSTS.key));
        assertNotNull("the switches lost their card", toggle.getBackground());
        // The subheading under it sits as close over its card as a group's name on the main page.
        int label = -1;
        for (int i = 0; i < list().getCount(); i++) {
            if (item(i) instanceof SettingsRows.Subheading && label < 0) label = i;
        }
        assertTrue("no subheading on the feed's page", label >= 0);
        View heading = render(label);
        TextView name = heading.findViewById(android.R.id.title);
        View box = (View) name.getParent();
        assertEquals(0, heading.getMinimumHeight());
        assertTrue("the subheading's title has no box of its own", box != null && box != heading);
        assertEquals("room above the subheading's text", 0, box.getPaddingTop());
        assertEquals("room under the subheading's text", 0, box.getPaddingBottom());
    }

    @Test public void theSwitchIsAGreenPillWithARoundKnob() {
        ScreenColors colors = ScreenColors.current();
        tap("section_" + page.navigation.sectionId(sectionHolding(Settings.TAP_TO_PLAY.key)));
        Switch toggle = render(position(Settings.TAP_TO_PLAY.key)).findViewById(android.R.id.switch_widget);
        assertNotNull(toggle);
        assertEquals(dp(52), toggle.getSwitchMinWidth());
        LayerDrawable track = (LayerDrawable) toggle.getTrackDrawable();
        assertEquals(dp(52), track.getIntrinsicWidth());
        assertEquals(dp(32), track.getIntrinsicHeight());
        assertEquals("the track's ends aren't round", dp(16), ((GradientDrawable) track.getDrawable(0)).getCornerRadius(), 0.5);
        LayerDrawable box = (LayerDrawable) toggle.getThumbDrawable();
        assertEquals(GradientDrawable.OVAL, ((GradientDrawable) box.getDrawable(0)).getShape());
        assertEquals("the knob isn't 4 dp in from the track's edges", dp(32), box.getIntrinsicHeight());
        int[] on = {android.R.attr.state_enabled, android.R.attr.state_checked};
        int[] off = {android.R.attr.state_enabled};
        assertEquals(ScreenColors.SWITCH_ON, toggle.getTrackTintList().getColorForState(on, 0));
        assertEquals(0xFFFFFFFF, toggle.getThumbTintList().getColorForState(on, 0));
        assertEquals(colors.switchOff, toggle.getTrackTintList().getColorForState(off, 0));
        assertEquals(colors.offThumb(), toggle.getThumbTintList().getColorForState(off, 0));
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void atTwiceTheTextSizeTheCardsGrowAroundTheWholeText() {
        controller.close();
        RuntimeEnvironment.setFontScale(2f);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
        Preference section = sectionHolding(Settings.HIDE_SPONSORED_POSTS.key);
        String key = "section_" + page.navigation.sectionId(section);
        assertWhole(render(position(key)));
        tap(key);
        int wrapped = 0;
        int header = position(key);
        for (int at = header + 1; at < list().getCount() && item(at).getParent() == section; at++) {
            if (item(at) instanceof SettingsRows.Subheading) continue;
            View row = render(at);
            assertWhole(row);
            TextView summary = row.findViewById(android.R.id.summary);
            if (summary != null && summary.getLayout() != null && summary.getLayout().getLineCount() > 1) wrapped++;
        }
        assertTrue("nothing wrapped at twice the text size", wrapped > 0);
    }

    /** Every line of [row]'s text is drawn in full, inside the row. */
    private static void assertWhole(View row) {
        int texts = 0;
        for (int which : new int[]{android.R.id.title, android.R.id.summary}) {
            TextView text = row.findViewById(which);
            if (text == null || text.getVisibility() != View.VISIBLE || text.getText().length() == 0) continue;
            texts++;
            Layout layout = text.getLayout();
            assertNotNull(text.getText() + " was never laid out", layout);
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals(text.getText() + " line " + line + " is cut short", 0, layout.getEllipsisCount(line));
            }
            assertTrue(text.getText() + " is taller than its view",
                    layout.getHeight() <= text.getHeight() - text.getTotalPaddingTop() - text.getTotalPaddingBottom() + 1);
            int bottom = text.getHeight();
            for (View at = text; at != row; at = (View) at.getParent()) bottom += at.getTop();
            assertTrue(text.getText() + " runs past the bottom of its row", bottom <= row.getHeight());
        }
        assertTrue("the row drew no text", texts > 0);
    }

    private Preference sectionHolding(String key) {
        Preference row = page.findPreference(key);
        assertNotNull("no row keyed " + key, row);
        for (Preference section : page.sections()) if (row.getParent() == section) return section;
        throw new AssertionError(key + " is in no section");
    }

    /** The row at [position], drawn by the page's own list at the phone's width. */
    private View render(int position) {
        View row = list().getAdapter().getView(position, null, list());
        int width = controller.get().getResources().getDisplayMetrics().widthPixels;
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, width, row.getMeasuredHeight());
        return row;
    }

    private static InsetDrawable inset(View row) {
        Drawable background = row.getBackground();
        if (background instanceof RippleDrawable) background = ((RippleDrawable) background).getDrawable(0);
        assertTrue("no inset card behind the row: " + background, background instanceof InsetDrawable);
        return (InsetDrawable) background;
    }

    /** The surface a row draws its card with. */
    private static GradientDrawable card(View row) {
        Drawable surface = inset(row).getDrawable();
        assertTrue(surface instanceof GradientDrawable);
        return (GradientDrawable) surface;
    }

    /** Where the card is drawn when the row's background fills the row. */
    private static Rect drawn(View row) {
        InsetDrawable inset = inset(row);
        inset.setBounds(0, 0, row.getWidth(), row.getHeight());
        return new Rect(inset.getDrawable().getBounds());
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private Preference item(int position) { return (Preference) list().getItemAtPosition(position); }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(item(i).getKey())) return i;
        }
        throw new AssertionError("no visible row " + key);
    }

    private void tap(String key) {
        int at = position(key);
        View row = list().getAdapter().getView(at, null, list());
        assertTrue(list().performItemClick(row, at, list().getAdapter().getItemId(at)));
        ShadowLooper.idleMainLooper();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }

    private float sp(int value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                controller.get().getResources().getDisplayMetrics());
    }
}
