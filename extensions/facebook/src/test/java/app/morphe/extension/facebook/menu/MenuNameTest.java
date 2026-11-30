/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.SparseArray;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.font.OwnFont;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Issue #605: with a big font, a name at the top of the Menu came out as "John", "Michae" and "l",
 * since "Michael" was wider than the column it sits in. The name is read from the Menu's Bloks view
 * as 588 builds it, and a layout of exactly that name whose widest word doesn't fit gets a paint just
 * small enough for it, through the stand-in Facebook's layouts go through.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MenuNameTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String NAME = "John Michael";

    /** Stands in for the Bloks node class: its attributes in a SparseArray, keyed the way Bloks keys them. */
    static final class Node {
        private final SparseArray<Object> attributes = new SparseArray<>();

        Node with(int key, Object value) {
            attributes.put(key, value);
            return this;
        }
    }

    /** The node for a bookmark as 588's Menu switcher holds it, your timeline's when [type] says so. */
    private static Node bookmark(String name, String type) {
        return new Node().with(36, name).with(40, "user").with(41, "Application")
                .with(42, "{\"bmid\":61577214883363,\"bookmark_type\":\"" + type + "\",\"content_type\":null,"
                        + "\"display_style\":\"bookmarks_one_row_nt_switcher\"}")
                .with(43, "61577214883363").with(45, "").with(46, 0);
    }

    /** The list holding a bookmark the way 588 has it: the bookmark in list 35 of a node beside its address. */
    private static List<Object> menuList(Node bookmark) {
        Node entry = new Node().with(35, Collections.singletonList(bookmark)).with(38, "fb://profile/");
        return Arrays.asList(new Node().with(36, "profile_engagement"), entry);
    }

    @Before
    @After
    public void clean() {
        PauseForTests.resume();
        MenuName.forgetForTests();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.MENU_PROMOTIONS + ":")) return line;
        }
        return "";
    }

    private static TextPaint paint() {
        TextPaint paint = new TextPaint();
        paint.setTextSize(60);
        return paint;
    }

    private static StaticLayout laidOut(String text, TextPaint paint, int width) {
        return OwnFont.build(OwnFont.obtain(text, 0, text.length(), paint, width));
    }

    private static List<String> lines(StaticLayout layout) {
        String[] lines = new String[layout.getLineCount()];
        for (int line = 0; line < lines.length; line++) {
            lines[line] = layout.getText().subSequence(layout.getLineStart(line), layout.getLineEnd(line)).toString().trim();
        }
        return Arrays.asList(lines);
    }

    @Test
    public void theMenuGivesYourNameFromYourTimelinesBookmark() {
        MenuBloks.children(menuList(bookmark("Someone Else", "type_other_profile")));
        assertNull("another profile's bookmark", MenuName.nameForTests());

        MenuBloks.children(menuList(bookmark(NAME, "type_self_timeline")));
        assertEquals(NAME, MenuName.nameForTests());

        Node deep = new Node().with(32, Collections.singletonList(new Node().with(32, Collections.singletonList(
                new Node().with(32, Collections.singletonList(new Node().with(32, Collections.singletonList(
                        bookmark("Too Deep", "type_self_timeline")))))))));
        MenuBloks.children(Collections.singletonList(deep));
        assertEquals("a list more than three nodes up leaves it to the lists nearer", NAME, MenuName.nameForTests());
    }

    @Test
    public void yourNameWrapsBetweenItsWordsWhenOneOfThemIsWiderThanTheLine() {
        TextPaint paint = paint();
        int width = Math.round(MenuName.widestWord(NAME, 0, NAME.length(), paint) * 0.8f);
        assertEquals("Facebook's own layout breaks Michael", 3, laidOut(NAME, paint, width).getLineCount());

        MenuBloks.children(menuList(bookmark(NAME, "type_self_timeline")));
        StaticLayout layout = laidOut(NAME, paint, width);
        assertEquals(Arrays.asList("John", "Michael"), lines(layout));
        TextPaint used = layout.getPaint();
        assertNotSame("a copy, so Facebook's paint keeps its size", paint, used);
        assertEquals(60f, paint.getTextSize(), 0f);
        assertTrue("smaller: " + used.getTextSize(), used.getTextSize() < 60f && used.getTextSize() >= 60f * MenuName.SMALLEST);
        assertTrue("Michael fits", MenuName.widestWord(NAME, 0, NAME.length(), used) <= width);
        assertTrue(statusLine(), statusLine().contains(MenuName.KEPT_WHOLE));
    }

    @Test
    public void anythingElseKeepsFacebooksPaint() {
        MenuBloks.children(menuList(bookmark(NAME, "type_self_timeline")));
        TextPaint paint = paint();
        int narrow = Math.round(MenuName.widestWord(NAME, 0, NAME.length(), paint) * 0.8f);
        int wide = Math.round(MenuName.widestWord(NAME, 0, NAME.length(), paint) * 1.2f);

        assertSame("every word fits", paint, MenuName.paint(NAME, 0, NAME.length(), paint, wide));
        assertSame("other text", paint, MenuName.paint("John Michaels", 0, 13, paint, narrow));
        assertSame("your name inside other text", paint, MenuName.paint("Hi John Michael", 0, 15, paint, narrow));
        assertSame("no width", paint, MenuName.paint(NAME, 0, NAME.length(), paint, 0));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", paint, MenuName.paint(NAME, 0, NAME.length(), paint, narrow));
        PauseForTests.resume();
        assertNotSame("on again after the pause", paint, MenuName.paint(NAME, 0, NAME.length(), paint, narrow));
    }

    @Test
    public void aWordFarTooWideStopsAtTheSmallestShare() {
        MenuBloks.children(menuList(bookmark(NAME, "type_self_timeline")));
        TextPaint paint = paint();
        int tiny = Math.round(MenuName.widestWord(NAME, 0, NAME.length(), paint) * 0.3f);
        TextPaint used = MenuName.paint(NAME, 0, NAME.length(), paint, tiny);
        assertEquals(60f * MenuName.SMALLEST, used.getTextSize(), 0.01f);
    }
}
