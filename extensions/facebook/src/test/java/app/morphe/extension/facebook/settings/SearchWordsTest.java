/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.shared.settings.preference.SettingsSearch;

/** The settings search's words: what a typed word finds, and how often a row's text is read. */
public class SearchWordsTest {
    /** A capital E with an acute accent, as French writes it. */
    private static final int E_ACUTE = 0x00C9;

    @Before
    @After
    public void forget() {
        SearchWords.forgetForTests();
    }

    private static boolean finds(String typed, CharSequence... texts) {
        return SearchWords.holdsAll(SearchWords.needs(SettingsSearch.terms(typed)), texts);
    }

    /**
     * #612: every letter typed in the settings search read every row's texts again and normalized
     * each one again on the main thread, accents and all, and typing lagged. Now a text is
     * normalized the first time the search reads it, each later letter finds it done, and the
     * answers are the same: an accent still comes off, and a word no text holds still finds nothing.
     */
    @Test
    public void eachTextIsNormalizedOnceHoweverManyLettersAreTyped() {
        String title = "Hide See translation on posts";
        String accented = new String(Character.toChars(E_ACUTE)) + "cran d'accueil";
        for (String typed : new String[]{"h", "hi", "hid", "hide", "hide s", "hide se"}) {
            assertTrue(typed + " found nothing", finds(typed, title, accented));
        }
        assertEquals("texts normalized", 2, SearchWords.madeForTests());

        assertTrue("the accent wasn't taken off", finds("ecran", title, accented));
        assertFalse("a word in neither text was found", finds("hide reels", title, accented));
        assertEquals("texts normalized", 2, SearchWords.madeForTests());
    }
}
