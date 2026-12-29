/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.preference.Preference;
import android.preference.TwoStatePreference;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ListAdapter;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import app.morphe.extension.facebook.settings.pictures.PicturePair;
import app.morphe.extension.facebook.settings.pictures.Sketches;
import app.morphe.extension.facebook.theme.TonePalette;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;

/**
 * The help sheet's pictures of what a visual setting changes: each one is a real row on its page with a "?" that
 * opens it, every sketch draws in each look with its two frames different, right to left mirrors it, and a
 * sketch that fails leaves the sheet as it was.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class SettingPicturesTest {
    private static final String DESCRIPTION = "Home's feed runs behind the status bar at the top of the screen.";

    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void prepare() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        SettingPictures.forgetFailuresForTests();
    }

    @After public void close() {
        if (dialog != null) dialog.dismissAllowingStateLoss();
        if (controller != null) controller.close();
        ShadowAlertDialog.reset();
        PatchFamily.inBuildForTests = null;
        HeaderPicturePreference.logoForTests = null;
        Settings.MATERIAL_YOU.resetToDefault();
        app.morphe.extension.facebook.theme.MaterialYouForTests.forget();
        ScreenColors.shown = null;
        Settings.DESCRIPTIONS_BEHIND_INFO.resetToDefault();
        SettingPictures.forgetFailuresForTests();
        PauseForTests.resume();
    }

    private void openList() {
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
        page.navigation.showAsList(true);
        ShadowLooper.idleMainLooper();
    }

    /** [position]'s row drawn by the page's own adapter at the phone's width. */
    private View render(ListAdapter adapter, int position) {
        View row = adapter.getView(position, null, new FrameLayout(controller.get()));
        row.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, 780, row.getMeasuredHeight());
        return row;
    }

    private static boolean press(TextView title, float x) {
        long now = SystemClock.uptimeMillis();
        float y = title.getHeight() / 2f;
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        boolean taken = title.dispatchTouchEvent(down);
        title.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        return taken;
    }

    private static boolean badged(TextView title) {
        Drawable end = title.getCompoundDrawablesRelative()[2];
        return end instanceof DescriptionInfo.Mark || end instanceof DescriptionInfo.Beside;
    }

    /**
     * With the descriptions shown under the titles: each sketched row is a real setting on its page with a "?"
     * that opens its picture over its text, and the other switches stay as they were.
     */
    @Test public void everyPictureIsARealRowOnItsPageWithAQuestionMarkThatOpensIt() {
        Settings.DESCRIPTIONS_BEHIND_INFO.save(false);
        // Every row a full build has: Material You's switch, switched off so the AMOLED rows it
        // hides while on show too, and the logo row the settings patch's drawable brings, which the
        // test app lacks.
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        Settings.MATERIAL_YOU.save(false);
        app.morphe.extension.facebook.theme.MaterialYouForTests.forget();
        HeaderPicturePreference.logoForTests = android.R.drawable.star_big_on;
        openList();
        ListAdapter adapter = page.navigation;
        Set<String> found = new TreeSet<>();
        Set<String> opened = new TreeSet<>();
        int plain = 0;
        for (int position = 0; position < adapter.getCount(); position++) {
            if (!(adapter.getItem(position) instanceof Preference)) continue;
            Preference row = (Preference) adapter.getItem(position);
            String key = row.getKey();
            if (key == null || row.getTitle() == null) continue;
            if (!SettingPictures.has(key)) {
                if (!(row instanceof TwoStatePreference) || TextUtils.isEmpty(row.getSummary())) continue;
                // A greyed-out switch says what to turn on first and keeps its description behind its ?.
                if (RestingRows.waitsOn(row) != null) continue;
                TextView name = render(adapter, position).findViewById(android.R.id.title);
                assertFalse(row.getTitle() + " has no picture, so no ? with the lines shown", badged(name));
                plain++;
                continue;
            }
            if (!key.startsWith("action_")) assertNotNull(key + " is a setting", Setting.getSettingFromPath(key));
            found.add(key);
            View view = render(adapter, position);
            TextView name = view.findViewById(android.R.id.title);
            TextView summary = view.findViewById(android.R.id.summary);
            assertTrue(row.getTitle() + " has its ?", badged(name));
            BooleanSetting waits = RestingRows.waitsOn(row);
            if (waits != null && row instanceof TwoStatePreference) {
                // Greyed out: it says what to turn on first, unless a row above it in its card already did.
                assertTrue(row.getTitle() + " says why it rests, or a row above it does", summary.getVisibility() != View.VISIBLE
                        || summary.getText().toString().startsWith(RestingRows.line(waits)));
            } else if (!TextUtils.isEmpty(row.getSummary())) {
                assertEquals(row.getTitle() + " keeps its line under the title", View.VISIBLE, summary.getVisibility());
            }
            assertFalse("the start of the title is the row's", DescriptionInfo.onMark(name, 1));
            assertTrue(row.getTitle() + "'s ? takes the tap", press(name, name.getWidth() - 2));
            ShadowLooper.idleMainLooper();
            AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(row.getTitle() + "'s ? opens the sheet", sheet);
            // A greyed-out switch's row already says what to turn on, so its sheet holds the description alone.
            CharSequence text = row instanceof SettingsRows.Toggle && RestingRows.waitsOn(row) != null
                    ? ((SettingsRows.Toggle) row).description() : row.getSummary();
            assertSheet(sheet, row.getTitle().toString(), row instanceof TwoStatePreference ? text.toString() : null);
            sheet.dismiss();
            ShadowAlertDialog.reset();
            opened.add(key);
        }
        Set<String> missing = new TreeSet<>(Sketches.keys());
        missing.removeAll(found);
        assertEquals("every picture's row is on a page", new TreeSet<>(), missing);
        assertEquals("every picture opens from its row's ?", new TreeSet<>(Sketches.keys()), opened);
        assertTrue("only " + plain + " plain switches checked", plain > 20);
    }

    /** The sheet [sheet] for a row titled [title]: its picture between the title and [text], or no text. */
    private static void assertSheet(AlertDialog sheet, String title, String text) {
        assertEquals(title, HelpSheet.title(sheet).getText().toString());
        View picture = HelpSheet.picture(sheet);
        assertNotNull(title + "'s sheet shows its picture", picture);
        assertTrue(picture instanceof PicturePair);
        assertEquals(View.VISIBLE, picture.getVisibility());
        String said = String.valueOf(picture.getContentDescription());
        assertTrue(title + "'s picture is described: " + said, said.startsWith("Picture: " + title + ", "));
        assertTrue(said.contains(", then "));
        TextView body = HelpSheet.text(sheet);
        ViewGroup column = (ViewGroup) picture.getParent();
        assertSame("the picture sits in the sheet with the text", column, body.getParent());
        assertTrue("under the title", column.indexOfChild(HelpSheet.title(sheet)) < column.indexOfChild(picture));
        assertTrue("over the text", column.indexOfChild(picture) < column.indexOfChild(body));
        if (text == null) {
            assertEquals(title + ": a row of choices has no text of its own", View.GONE, body.getVisibility());
        } else {
            assertEquals(View.VISIBLE, body.getVisibility());
            assertEquals(text, body.getText().toString());
        }
    }

    private FrameLayout parent() {
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        FrameLayout parent = new FrameLayout(controller.get());
        controller.get().setContentView(parent);
        return parent;
    }

    private static View bound(Preference row, FrameLayout parent, CharSequence description, String key) {
        View view = row.getView(null, parent);
        DescriptionInfo.bind(view, description, row.getSummary(), key, AlertDialog.Builder::show);
        view.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
        return view;
    }

    /** Behind the "?" or not, a sketched switch keeps it, with the picture over the text; a search shows none. */
    @Test public void aSketchedSwitchKeepsItsQuestionMarkEitherWay() {
        FrameLayout parent = parent();
        String key = Settings.FEED_BEHIND_STATUS_BAR.key;
        Preference row = HushfacebookPreferenceFragment.toggle(controller.get(), Settings.FEED_BEHIND_STATUS_BAR,
                "Feed behind the status bar", DESCRIPTION);
        row.setPersistent(false);

        Settings.DESCRIPTIONS_BEHIND_INFO.save(false);
        View shown = bound(row, parent, row.getSummary(), key);
        assertTrue("a ? with the descriptions shown", badged(shown.findViewById(android.R.id.title)));
        assertEquals(View.VISIBLE, shown.findViewById(android.R.id.summary).getVisibility());

        Settings.DESCRIPTIONS_BEHIND_INFO.save(true);
        View behind = bound(row, parent, row.getSummary(), key);
        TextView title = behind.findViewById(android.R.id.title);
        assertTrue(badged(title));
        assertEquals("the description goes behind it", View.GONE, behind.findViewById(android.R.id.summary).getVisibility());
        assertTrue(press(title, title.getWidth() - 2));
        ShadowLooper.idleMainLooper();
        AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
        assertSheet(sheet, "Feed behind the status bar", DESCRIPTION);
        assertEquals("Picture: Feed behind the status bar, Off, then On",
                HelpSheet.picture(sheet).getContentDescription().toString());
        PicturePair pair = (PicturePair) HelpSheet.picture(sheet);
        assertEquals("Off", pair.firstLabel().getText().toString());
        assertEquals("On", pair.secondLabel().getText().toString());
        sheet.dismiss();

        // A search passes neither the description nor the key.
        Settings.DESCRIPTIONS_BEHIND_INFO.save(false);
        View searched = bound(row, parent, null, null);
        assertFalse("a search shows the row as Android drew it", badged(searched.findViewById(android.R.id.title)));
        assertEquals(View.VISIBLE, searched.findViewById(android.R.id.summary).getVisibility());
    }

    /** A greyed-out sketched row keeps its "?", and its title takes the tap that opens the picture. */
    @Test public void aGreyedOutSketchedRowStillOpensItsPicture() {
        FrameLayout parent = parent();
        String key = Settings.FEED_BEHIND_STATUS_BAR.key;
        Preference row = HushfacebookPreferenceFragment.toggle(controller.get(), Settings.FEED_BEHIND_STATUS_BAR,
                "Feed behind the status bar", DESCRIPTION);
        row.setPersistent(false);
        row.setEnabled(false);
        View view = bound(row, parent, null, key);
        TextView title = view.findViewById(android.R.id.title);
        assertTrue("a greyed-out row keeps its ?", badged(title));
        assertEquals("its line stays in sight", View.VISIBLE, view.findViewById(android.R.id.summary).getVisibility());
        assertTrue(press(title, title.getWidth() - 2));
        ShadowLooper.idleMainLooper();
        AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("the ? opens the sheet while greyed", sheet);
        assertSheet(sheet, "Feed behind the status bar", DESCRIPTION);
        sheet.dismiss();
    }

    /** A row with no picture: no "?" with the descriptions shown, and its sheet is the title and the text. */
    @Test public void aRowWithNoPictureIsAsBefore() {
        FrameLayout parent = parent();
        assertFalse(SettingPictures.has(Settings.KEEP_POST_DATES.key));
        assertFalse(SettingPictures.has(null));
        Preference row = HushfacebookPreferenceFragment.toggle(controller.get(), Settings.KEEP_POST_DATES,
                "Keep post dates", DESCRIPTION);
        row.setPersistent(false);
        Settings.DESCRIPTIONS_BEHIND_INFO.save(false);
        View view = bound(row, parent, row.getSummary(), Settings.KEEP_POST_DATES.key);
        TextView title = view.findViewById(android.R.id.title);
        assertFalse("no ?", badged(title));
        assertNotEquals(DescriptionInfo.TAG, title.getTag());
        assertEquals(View.VISIBLE, view.findViewById(android.R.id.summary).getVisibility());

        AlertDialog sheet = DescriptionInfo.show(AlertDialog.Builder::show, controller.get(), "Keep post dates",
                DESCRIPTION, Settings.KEEP_POST_DATES.key);
        assertNull("no picture", HelpSheet.picture(sheet));
        assertEquals(DESCRIPTION, HelpSheet.text(sheet).getText().toString());
        assertEquals(View.VISIBLE, HelpSheet.text(sheet).getVisibility());
        assertEquals("Got it", HelpSheet.gotIt(sheet).getText().toString());
        sheet.dismiss();
        AlertDialog plain = DescriptionInfo.show(AlertDialog.Builder::show, controller.get(), "Keep post dates",
                DESCRIPTION);
        assertNull("the old way in shows none", HelpSheet.picture(plain));
        plain.dismiss();
    }

    /** [sketch]'s frame, [on] or off, as a phone 168 px wide. */
    private static Bitmap frame(Sketches.Sketch sketch, boolean on, PicturePair.Palette palette,
                                PicturePair.Icons icons) {
        int width = 168;
        int height = Math.round(PicturePair.phoneHeight(width));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        PicturePair.drawPhone(new Canvas(bitmap), new RectF(0, 0, width, height), sketch, on, palette, icons);
        return bitmap;
    }

    private static int differing(Bitmap a, Bitmap b) {
        int count = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                if (distance(a.getPixel(x, y), b.getPixel(x, y)) > 24) count++;
            }
        }
        return count;
    }

    private static int distance(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b))
                + Math.abs(Color.blue(a) - Color.blue(b));
    }

    /** A stand-in for Facebook's tab icons, so the icon path is drawn too. */
    private static PicturePair.Icons fakeIcons() {
        return names -> {
            GradientDrawable icon = new GradientDrawable();
            icon.setShape(GradientDrawable.OVAL);
            icon.setColor(Color.BLACK);
            icon.setSize(24, 24);
            return icon;
        };
    }

    private static View laidOut(View view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
        return view;
    }

    private static Bitmap drawn(View view, int background) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(background);
        view.draw(canvas);
        return bitmap;
    }

    /** The settings' looks: the black page, the light page, and the Material You palettes dark and light. */
    private static Map<String, ScreenColors> looks() {
        Map<String, ScreenColors> looks = new LinkedHashMap<>();
        looks.put("black", ScreenColors.DEFAULT);
        looks.put("light", ScreenColors.fixedLight());
        looks.put("you-dark", ScreenColors.of(TonePalette.fallback(), false));
        looks.put("you-light", ScreenColors.of(TonePalette.fallback(), true));
        return looks;
    }

    /**
     * Every sketch in each of the page's looks, with Facebook's icons and without: it draws, its frames differ,
     * and the pair as the sheet shows it is saved under build/pictures to look at.
     */
    @Test public void everySketchDrawsInEveryLookAndItsFramesDiffer() throws Exception {
        controller = Robolectric.buildActivity(Activity.class).setup();
        File folder = new File("build/pictures");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        assertTrue("a picture for every visual row", Sketches.keys().size() >= 200);
        List<String> same = new ArrayList<>();
        for (String key : Sketches.keys()) {
            Sketches.Sketch sketch = Sketches.of(key);
            assertNotNull(key, sketch);
            for (Map.Entry<String, ScreenColors> look : looks().entrySet()) {
                PicturePair.Palette palette = SettingPictures.palette(look.getValue());
                for (PicturePair.Icons icons : new PicturePair.Icons[]{null, fakeIcons()}) {
                    Bitmap off = frame(sketch, false, palette, icons);
                    Bitmap on = frame(sketch, true, palette, icons);
                    int changed = differing(off, on);
                    if (changed < 20) same.add(key + " in " + look.getKey() + ": " + changed + " px");
                }
                ScreenColors.shown = look.getValue();
                View pair = SettingPictures.view(controller.get(), key, key);
                assertNotNull(key, pair);
                Bitmap picture = drawn(laidOut(pair, 2 * PicturePair.HALF_DP * 3), look.getValue().card);
                assertFalse(key + " drew in " + look.getKey(), ((PicturePair) pair).failed());
                if (!look.getKey().equals("black") && !look.getKey().equals("light")) continue;
                try (FileOutputStream png = new FileOutputStream(new File(folder, key + "-" + look.getKey() + ".png"))) {
                    assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, png));
                }
            }
        }
        assertEquals("off and on look the same", new ArrayList<>(), same);
    }

    /** The changed part is the accent, and everything around it takes the look's own colors. */
    @Test public void thePictureTakesTheLooksColors() {
        for (Map.Entry<String, ScreenColors> look : looks().entrySet()) {
            ScreenColors colors = look.getValue();
            PicturePair.Palette palette = SettingPictures.palette(colors);
            assertEquals(look.getKey(), colors.accent | 0xff000000, palette.accent);
            assertEquals(look.getKey(), colors.background | 0xff000000, palette.screen);
            assertNotEquals("quiet blocks show on the screen", palette.screen, palette.block);
            assertNotEquals(palette.block, palette.accent);
            assertTrue(look.getKey() + ": text lines are louder than blocks",
                    Math.abs(luminance(palette.line) - luminance(palette.screen))
                            > Math.abs(luminance(palette.block) - luminance(palette.screen)));
        }
        assertTrue("a light screen is light", luminance(SettingPictures.palette(ScreenColors.fixedLight()).screen)
                > luminance(SettingPictures.palette(ScreenColors.DEFAULT).screen));
    }

    /** With Facebook's blue as the accent in use, the accent's picture still shows a change. */
    @Test public void theAccentsPictureAlwaysChanges() {
        assertNotEquals(PicturePair.Phone.FACEBOOK_BLUE, SettingPictures.pickedAccent());
    }

    private static double luminance(int color) {
        return 0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color);
    }

    /** Right to left, the pair reads the other way: what's on the left in LTR is on the right. */
    @Test public void rightToLeftMirrorsThePicture() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        controller.get().getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        String key = Settings.POST_PICTURE_SIZE.key;
        ScreenColors.shown = ScreenColors.DEFAULT;
        int width = 2 * PicturePair.HALF_DP * 3;
        PicturePair ltr = (PicturePair) SettingPictures.view(controller.get(), key, "Picture size on posts");
        PicturePair rtl = (PicturePair) SettingPictures.view(controller.get(), key, "Picture size on posts");
        FrameLayout left = new FrameLayout(controller.get());
        FrameLayout right = new FrameLayout(controller.get());
        left.addView(ltr);
        right.addView(rtl);
        right.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        laidOut(left, width);
        laidOut(right, width);
        assertEquals(View.LAYOUT_DIRECTION_RTL, rtl.frames().getLayoutDirection());
        Bitmap a = drawn(ltr.frames(), ScreenColors.DEFAULT.card);
        Bitmap b = drawn(rtl.frames(), ScreenColors.DEFAULT.card);
        int mirrored = 0;
        int same = 0;
        int total = a.getWidth() * a.getHeight();
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                if (distance(a.getPixel(x, y), b.getPixel(a.getWidth() - 1 - x, y)) > 48) mirrored++;
                if (distance(a.getPixel(x, y), b.getPixel(x, y)) > 48) same++;
            }
        }
        assertTrue("the right to left frames are the mirror image: " + mirrored + " of " + total + " px differ",
                mirrored < total / 100);
        assertTrue("and not the same picture: " + same + " px differ", same > total / 100);
        assertTrue("Off's label is on the right", rtl.firstLabel().getLeft() > rtl.secondLabel().getLeft());
        assertTrue(ltr.firstLabel().getLeft() < ltr.secondLabel().getLeft());
    }

    /** A sketch that throws is reported once and hidden; the sheet still shows. */
    @Test public void aSketchThatFailsHidesItselfAndTheSheetStays() {
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        List<Throwable> heard = new ArrayList<>();
        Sketches.Sketch broken = new Sketches.Sketch((phone, on) -> {
            throw new IllegalStateException("a sketch that fails");
        }, null, null);
        PicturePair pair = new PicturePair(controller.get(), broken, SettingPictures.palette(ScreenColors.DEFAULT),
                null, "Off", "On", "Picture: broken, Off, then On", heard::add);
        FrameLayout holder = new FrameLayout(controller.get());
        holder.addView(pair);
        laidOut(holder, 2 * PicturePair.HALF_DP * 3);
        drawn(holder, Color.BLACK);
        assertTrue(pair.failed());
        assertEquals(1, heard.size());
        // It hides once it's on a window, as in the sheet, where what it posts runs.
        controller.get().setContentView(holder);
        ShadowLooper.idleMainLooper();
        assertEquals("the picture hides", View.GONE, pair.getVisibility());
        pair.frames().draw(new Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)));
        assertEquals("and doesn't try again", 1, heard.size());

        AlertDialog sheet = DescriptionInfo.show(AlertDialog.Builder::show, controller.get(),
                "Feed behind the status bar", DESCRIPTION, Settings.FEED_BEHIND_STATUS_BAR.key);
        assertNotNull(sheet);
        assertTrue(sheet.isShowing());
        assertEquals(DESCRIPTION, HelpSheet.text(sheet).getText().toString());
        sheet.dismiss();
    }
}
