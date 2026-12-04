/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.preference.Preference;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;

/**
 * What the home page says and answers to: a line under every section's name saying what it
 * holds, and search words people type for what the settings call something else.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class SettingsHomeTextTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;

    private void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
    }

    @After public void close() {
        if (controller != null) controller.close();
        PatchFamily.inBuildForTests = null;
        PauseForTests.resume();
    }

    /** Every section's row says in a few words what's in it, and no two say the same. */
    @Test public void everySectionHasAShortIntroOfItsOwn() {
        open();
        Set<String> intros = new HashSet<>();
        int sections = 0;
        for (int i = 0; i < list().getCount(); i++) {
            Preference row = item(i);
            if (row.getKey() == null || !row.getKey().startsWith("section_")) continue;
            sections++;
            CharSequence intro = row.getSummary();
            assertFalse(row.getKey() + " has no intro", TextUtils.isEmpty(intro));
            assertTrue(row.getKey() + "'s intro is long: " + intro, intro.length() <= 60);
            assertTrue(row.getKey() + " says what another does: " + intro, intros.add(intro.toString()));
        }
        assertEquals(21, sections);
    }

    @Test public void wordsPeopleTypeFindWhatTheSettingsCallSomethingElse() {
        open();
        assertFinds("navbar", "Tabs and navigation");
        assertFinds("bottom", "Tabs and navigation");
        assertFinds("inbox", "Chats and Messenger");
        assertFinds("advert", "News feed");
        assertFinds("shorts", "Reels and Watch");
        assertFinds("colour", "Appearance");
        assertFinds("auto-play", "Video and audio");
        assertFinds("telemetry", "Privacy");
        assertFinds("alerts", "Notifications");
        // A word's start already counts, from four letters on.
        assertFinds("navi", "Tabs and navigation");
        // The typed word still finds itself where a row uses it.
        assertFinds("sponsored", "News feed");
    }

    /** Shown in German, a typed English word finds the German rows. */
    @Test public void aTypedWordFindsTheShownLanguagesWordToo() {
        RuntimeEnvironment.setQualifiers("+de");
        open();
        assertFinds("navbar", "Tabs and navigation");
        assertFinds("telemetry", "Privacy");
    }

    /** "ads" stands for whole words: a search for adverts doesn't list Downloads, whose name holds the letters. */
    @Test public void aWordStandsInOnlyAtTheStartOfAWord() {
        open();
        search("advert");
        assertFalse("advert found Downloads", titles().contains(L10n.t("Downloads")));
    }

    private void assertFinds(String typed, String section) {
        search(typed);
        List<String> shown = titles();
        assertTrue("\"" + typed + "\" didn't find " + section + ": " + shown, shown.contains(L10n.t(section)));
        assertFalse(shown.contains(L10n.t("No matching settings")));
    }

    private void search(String text) {
        EditText box = findSearch(dialog.getView());
        box.setText("");
        ShadowLooper.idleMainLooper();
        box.setText(text);
        ShadowLooper.idleMainLooper();
    }

    private List<String> titles() {
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) titles.add(String.valueOf(item(i).getTitle()));
        return titles;
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private Preference item(int position) { return (Preference) list().getItemAtPosition(position); }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findSearch(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
