/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.ref.WeakReference;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import app.morphe.extension.facebook.feed.TypedFeedUnit;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * The Reels clean-up hooks: the chip filter keeps every chip it doesn't know and the order of the
 * rest, the Follow and footer hooks answer their switches, and every one of them takes Facebook's
 * path when paused, before the settings are ready, switched off, or when it fails.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelDeclutterTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String REMIX = "XFBFBShortsRemixAttribution";
    private static final String STARS = "XFBFBShortsSendStarsAttribution";
    private static final String SONG = "XFBFBShortsSoundtrackTitle";
    private static final String LOCATION = "XFBFBShortsLocationAttribution";

    /** The patch is in Morphe Manager's default selection with its switches off; these tests turn them on. */
    @Before
    public void turnTheSwitchOn() {
        Settings.HIDE_REEL_CHIPS.save(true);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(true);
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_REEL_CHIPS.resetToDefault();
        Settings.HIDE_REEL_FOLLOW_BUTTON.resetToDefault();
        Settings.HIDE_REEL_SOCIAL_FOOTER.resetToDefault();
        Settings.HIDE_REEL_COUNTS.resetToDefault();
        Settings.HIDE_REEL_SAVE_BUTTON.resetToDefault();
        Settings.HIDE_REEL_WHATSAPP_BUTTON.resetToDefault();
        Settings.HIDE_REEL_LIKE_BUTTON.resetToDefault();
        Settings.HIDE_REEL_COMMENT_BUTTON.resetToDefault();
        Settings.HIDE_REEL_REPOST_BUTTON.resetToDefault();
        Settings.HIDE_REEL_SHARE_BUTTON.resetToDefault();
        Settings.SHOW_REEL_COMMENT_BUTTON.resetToDefault();
        Settings.SHOW_REEL_POST_DATE.resetToDefault();
        Settings.REEL_POST_DATE_AFTER_CAPTION.resetToDefault();
        Settings.HIDE_REEL_NEW_FOR_YOU.resetToDefault();
        Settings.REEL_POST_DATE_STYLE.resetToDefault();
        Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.resetToDefault();
        Settings.HIDE_REEL_SOUND_BUTTON.resetToDefault();
        Settings.REEL_SPEAKER_ABOVE_MENU.resetToDefault();
        ReelDeclutter.sideSpeaker(null);
        Settings.HIDE_REEL_AUDIO_LINE.resetToDefault();
        Settings.HIDE_REEL_AI_LABEL.resetToDefault();
        Settings.HIDE_REEL_SUPPORT_LABEL.resetToDefault();
        Settings.HIDE_SLOW_CONNECTION_MESSAGE.resetToDefault();
        Settings.HIDE_UP_NEXT.resetToDefault();
        Settings.HIDE_REEL_FULLSCREEN_PILL.resetToDefault();
        Settings.HIDE_FEED_VIDEO_BUTTONS.resetToDefault();
        Settings.HIDE_SHARED_REEL_FRIEND_SHEET.resetToDefault();
        Settings.SHARED_REELS_ALONE.resetToDefault();
        Settings.FEED_VIDEOS_ALONE.resetToDefault();
        Settings.PLAY_FEED_REELS_WHOLE.resetToDefault();
        Settings.LONG_VIDEO_BUTTONS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        ReelDeclutter.forgetLoggedForTests();
        ReelDeclutter.authorDateMissingForTests = false;
    }

    private static TypedFeedUnit chip(String type) {
        return new TypedFeedUnit(type);
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    /** The patch is in Morphe Manager's default selection, so all three switches start off. */
    @Test
    public void everySwitchStartsOff() {
        assertFalse(Settings.HIDE_REEL_CHIPS.defaultValue);
        assertFalse(Settings.HIDE_REEL_FOLLOW_BUTTON.defaultValue);
        assertFalse(Settings.HIDE_REEL_SOCIAL_FOOTER.defaultValue);
    }

    /**
     * Every type the switch names goes, and nothing else: the song line, a location, a type
     * Facebook adds later and a chip whose type can't be read all stay, in the order they came.
     */
    @Test
    public void onlyTheNamedChipsGoAndTheRestKeepTheirOrder() {
        List<Object> chips = new ArrayList<>();
        for (String hidden : ReelDeclutter.HIDDEN_CHIPS) chips.add(chip(hidden));
        TypedFeedUnit song = chip(SONG);
        TypedFeedUnit location = chip(LOCATION);
        TypedFeedUnit future = chip("XFBFBShortsSomethingNewAttribution");
        TypedFeedUnit.Unreadable unreadable = new TypedFeedUnit.Unreadable();
        chips.add(1, song);
        chips.add(4, location);
        chips.add(future);
        chips.add(0, unreadable);

        Object[] kept = ReelDeclutter.filterChips(Collections.unmodifiableList(chips));
        assertArrayEquals(new Object[]{unreadable, song, location, future}, kept);
        assertEquals(8, ReelDeclutter.HIDDEN_CHIPS.length);
    }

    /** Each hidden type on its own, so a name dropped from the list fails here by name. */
    @Test
    public void eachNamedChipGoesOnItsOwn() {
        for (String hidden : ReelDeclutter.HIDDEN_CHIPS) {
            TypedFeedUnit song = chip(SONG);
            assertArrayEquals(hidden, new Object[]{song},
                    ReelDeclutter.filterChips(Arrays.asList(chip(hidden), song)));
        }
    }

    /** A list with nothing to drop is Facebook's own: null tells the patch to keep it. */
    @Test
    public void aListWithNothingToDropIsLeftAsItCame() {
        assertNull(ReelDeclutter.filterChips(Arrays.asList(chip(SONG), chip(LOCATION))));
        assertNull(ReelDeclutter.filterChips(Collections.emptyList()));
        assertNull("not a list", ReelDeclutter.filterChips(new Object()));
        assertNull(ReelDeclutter.filterChips(null));
    }

    /** Facebook's list can't hold null, and neither can the one rebuilt from the answer. */
    @Test
    public void aListHoldingNullIsLeftAsItCame() {
        assertNull(ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), null)));
    }

    @Test
    public void switchedOffEveryChipStays() {
        Settings.HIDE_REEL_CHIPS.save(false);
        assertNull(ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(STARS))));
        assertEquals(ReelDeclutter.CHIPS_ROUTE + ": 1 lists, 2 items, 0 removed", line(ReelDeclutter.CHIPS_ROUTE));
    }

    /**
     * The audio line (#200), "Original audio" or a song: the chips switch leaves it, and its own
     * switch takes it out alone, the other chips staying in the order they came. A reel with only
     * the line gets an empty list, which the footer draws as nothing. Paused, it stays.
     */
    @Test
    public void theAudioLineGoesOnlyWhileItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_AUDIO_LINE.defaultValue);
        assertEquals(SONG, ReelDeclutter.SOUNDTRACK_CHIP);
        TypedFeedUnit remix = chip(REMIX);
        TypedFeedUnit song = chip(SONG);
        TypedFeedUnit location = chip(LOCATION);
        assertNull("the chips switch took the audio line", ReelDeclutter.filterChips(Arrays.asList(song, location)));

        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertArrayEquals("the audio line switch took another chip", new Object[]{remix, location},
                ReelDeclutter.filterChips(Arrays.asList(remix, song, location)));
        assertArrayEquals(new Object[0], ReelDeclutter.filterChips(Collections.singletonList(song)));
        Settings.HIDE_REEL_CHIPS.save(true);
        assertArrayEquals(new Object[]{location}, ReelDeclutter.filterChips(Arrays.asList(remix, song, location)));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("the audio line went while paused", ReelDeclutter.filterChips(Arrays.asList(song, location)));
        PauseForTests.resume();
        Settings.HIDE_REEL_AUDIO_LINE.save(false);
        assertArrayEquals("turning the switch off didn't bring the audio line back", new Object[]{song, location},
                ReelDeclutter.filterChips(Arrays.asList(remix, song, location)));
    }

    /**
     * A reel's "AI info" label (#574) leaves its attributions only while its own switch is on: the
     * chips switch leaves it, every other attribution stays in the order it came, and it comes back
     * paused, before the settings are ready and once the switch is off again.
     */
    @Test
    public void theAiLabelLeavesTheAttributionsOnlyWhileItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_AI_LABEL.defaultValue);
        TypedFeedUnit ai = chip(ReelDeclutter.AI_LABEL_ATTRIBUTION);
        TypedFeedUnit song = chip(SONG);
        TypedFeedUnit location = chip(LOCATION);
        TypedFeedUnit.Unreadable unreadable = new TypedFeedUnit.Unreadable();
        assertNull("the chips switch took the AI label", ReelDeclutter.filterAiLabel(Arrays.asList(song, ai, location)));

        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_AI_LABEL.save(true);
        assertArrayEquals(new Object[]{unreadable, song, location},
                ReelDeclutter.filterAiLabel(Arrays.asList(unreadable, song, ai, location)));
        assertArrayEquals(new Object[0], ReelDeclutter.filterAiLabel(Collections.singletonList(ai)));
        assertNull("a reel without the label got a new list", ReelDeclutter.filterAiLabel(Arrays.asList(song, location)));
        assertNull(ReelDeclutter.filterAiLabel(Collections.emptyList()));
        assertNull("not a list", ReelDeclutter.filterAiLabel(new Object()));
        assertNull(ReelDeclutter.filterAiLabel(null));
        assertNull("a null model got dropped", ReelDeclutter.filterAiLabel(Arrays.asList(ai, null)));
        assertEquals(ReelDeclutter.AI_LABEL_ROUTE + ": 2 lists, 5 items, 2 removed. Last reason: "
                        + ReelDeclutter.AI_LABEL_ATTRIBUTION + ". Removed: " + ReelDeclutter.AI_LABEL_ATTRIBUTION + " 2",
                line(ReelDeclutter.AI_LABEL_ROUTE));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("the AI label went while paused", ReelDeclutter.filterAiLabel(Arrays.asList(song, ai)));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertNull("the AI label went before the settings were ready",
                ReelDeclutter.filterAiLabel(Arrays.asList(song, ai))));
        Settings.HIDE_REEL_AI_LABEL.save(false);
        assertNull("turning the switch off didn't bring the AI label back", ReelDeclutter.filterAiLabel(Arrays.asList(song, ai)));
    }

    /**
     * The "Show your support" label under a reel's caption is the Stars attribution (#689). With its
     * own switch on it leaves the chip list and the attribution lists, while every other chip stays,
     * the promos the chips switch would take included, and the AI label stays unless its own switch
     * is on too. It comes back paused, before the settings are ready and once the switch is off again.
     */
    @Test
    public void theSupportLabelLeavesTheChipsAndAttributionsOnlyWhileItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_SUPPORT_LABEL.defaultValue);
        assertEquals("XFBFBShortsSendStarsAttribution", ReelDeclutter.SUPPORT_LABEL_ATTRIBUTION);
        TypedFeedUnit stars = chip(ReelDeclutter.SUPPORT_LABEL_ATTRIBUTION);
        TypedFeedUnit ai = chip(ReelDeclutter.AI_LABEL_ATTRIBUTION);
        TypedFeedUnit remix = chip(REMIX);
        TypedFeedUnit song = chip(SONG);
        TypedFeedUnit.Unreadable unreadable = new TypedFeedUnit.Unreadable();
        Settings.HIDE_REEL_CHIPS.save(false);
        assertNull("the support label went with its switch off", ReelDeclutter.filterChips(Arrays.asList(song, stars)));
        assertNull("the support label went with its switch off", ReelDeclutter.filterAiLabel(Arrays.asList(song, stars)));

        Settings.HIDE_REEL_SUPPORT_LABEL.save(true);
        try {
            assertArrayEquals(new Object[]{unreadable, remix, song},
                    ReelDeclutter.filterChips(Arrays.asList(unreadable, remix, stars, song)));
            assertArrayEquals(new Object[]{unreadable, song, ai},
                    ReelDeclutter.filterAiLabel(Arrays.asList(unreadable, stars, song, ai)));
            assertNull("a reel without the label got a new list", ReelDeclutter.filterAiLabel(Arrays.asList(song, ai)));
            assertNull("a null model got dropped", ReelDeclutter.filterAiLabel(Arrays.asList(stars, null)));
            Settings.HIDE_REEL_AI_LABEL.save(true);
            assertArrayEquals(new Object[]{song}, ReelDeclutter.filterAiLabel(Arrays.asList(stars, song, ai)));
            assertEquals(ReelDeclutter.SUPPORT_LABEL_ROUTE + ": 2 lists, 7 items, 2 removed. Last reason: "
                            + ReelDeclutter.SUPPORT_LABEL_ATTRIBUTION + ". Removed: " + ReelDeclutter.SUPPORT_LABEL_ATTRIBUTION + " 2",
                    line(ReelDeclutter.SUPPORT_LABEL_ROUTE));
            assertEquals(ReelDeclutter.AI_LABEL_ROUTE + ": 1 lists, 3 items, 1 removed. Last reason: "
                            + ReelDeclutter.AI_LABEL_ATTRIBUTION + ". Removed: " + ReelDeclutter.AI_LABEL_ATTRIBUTION + " 1",
                    line(ReelDeclutter.AI_LABEL_ROUTE));
            Settings.HIDE_REEL_AI_LABEL.save(false);

            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertNull("the support label went while paused", ReelDeclutter.filterChips(Arrays.asList(song, stars)));
            assertNull("the support label went while paused", ReelDeclutter.filterAiLabel(Arrays.asList(song, stars)));
            PauseForTests.resume();
            SettingsContextRule.withoutContext(() -> {
                assertNull("the support label went before the settings were ready", ReelDeclutter.filterChips(Arrays.asList(song, stars)));
                assertNull("the support label went before the settings were ready", ReelDeclutter.filterAiLabel(Arrays.asList(song, stars)));
            });
        } finally {
            Settings.HIDE_REEL_SUPPORT_LABEL.resetToDefault();
        }
        assertNull("turning the switch off didn't bring the support label back", ReelDeclutter.filterChips(Arrays.asList(song, stars)));
        assertNull("turning the switch off didn't bring the support label back", ReelDeclutter.filterAiLabel(Arrays.asList(song, stars)));
    }

    /**
     * The line under a reel's author words the GenAI attribution itself (#574): on the S22 a Reels tab
     * reel showed "AI content" there, left of the sound line, with every attribution list filtered.
     * The words go only while the switch is on, and they stay paused, before the settings are ready and
     * once the switch is off again.
     */
    @Test
    public void theAiLabelsWordsUnderTheAuthorGoOnlyWhileItsSwitchIsOn() {
        assertEquals("the chips switch took the AI label's words", "AI content", ReelDeclutter.aiLabelWords("AI content"));
        Settings.HIDE_REEL_AI_LABEL.save(true);
        assertNull(ReelDeclutter.aiLabelWords("AI content"));
        assertNull("no words stayed none", ReelDeclutter.aiLabelWords(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("the AI label's words went while paused", "AI info", ReelDeclutter.aiLabelWords("AI info"));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertEquals("the AI label's words went before the settings were ready",
                "AI info", ReelDeclutter.aiLabelWords("AI info")));
        Settings.HIDE_REEL_AI_LABEL.save(false);
        assertEquals("turning the switch off didn't bring the AI label's words back", "AI info",
                ReelDeclutter.aiLabelWords("AI info"));
        assertEquals(ReelDeclutter.AI_WORDS_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: "
                        + ReelDeclutter.AI_LABEL_ATTRIBUTION + ". Removed: " + ReelDeclutter.AI_LABEL_ATTRIBUTION + " 1",
                line(ReelDeclutter.AI_WORDS_ROUTE));
    }

    /**
     * The "AI content" button on the line under a reel's author is built from the reel's own AI
     * fields, not its attributions (#574): on the S22 the over-Home scroller's reel kept it with every
     * attribution list filtered. It goes only while the switch is on, and it stays paused, before the
     * settings are ready and once the switch is off again. A reel without one has nothing to leave out.
     */
    @Test
    public void theAiLabelButtonUnderTheAuthorGoesOnlyWhileItsSwitchIsOn() {
        Object button = new Object();
        assertFalse("the chips switch took the AI label button", ReelDeclutter.hideAiLabelButton(button));
        Settings.HIDE_REEL_AI_LABEL.save(true);
        assertTrue(ReelDeclutter.hideAiLabelButton(button));
        assertFalse("no button needed leaving out", ReelDeclutter.hideAiLabelButton(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the AI label button went while paused", ReelDeclutter.hideAiLabelButton(button));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the AI label button went before the settings were ready",
                ReelDeclutter.hideAiLabelButton(button)));
        Settings.HIDE_REEL_AI_LABEL.save(false);
        assertFalse("turning the switch off didn't bring the AI label button back", ReelDeclutter.hideAiLabelButton(button));
        assertEquals(ReelDeclutter.AI_BUTTON_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: "
                        + ReelDeclutter.AI_LABEL_ATTRIBUTION + ". Removed: " + ReelDeclutter.AI_LABEL_ATTRIBUTION + " 1",
                line(ReelDeclutter.AI_BUTTON_ROUTE));
    }

    /**
     * The Reels tab's own audio line row (#200) is drawn until the switch is on, then not, and it
     * comes back paused, before the settings are ready and once the switch is off again. The chips
     * switch alone doesn't touch it.
     */
    @Test
    public void theReelsTabAudioLineIsDrawnUntilItsSwitchIsOn() {
        assertFalse("the chips switch took the Reels tab audio line", ReelDeclutter.hideAudioLine(null));
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertTrue(ReelDeclutter.hideAudioLine(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the audio line went while paused", ReelDeclutter.hideAudioLine(null));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the audio line went before the settings were ready",
                ReelDeclutter.hideAudioLine(null)));
        Settings.HIDE_REEL_AUDIO_LINE.save(false);
        assertFalse("turning the switch off didn't bring the audio line back", ReelDeclutter.hideAudioLine(null));
        assertEquals(ReelDeclutter.AUDIO_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.AUDIO_LINE
                + ". Removed: " + ReelDeclutter.AUDIO_LINE + " 1. Kinds: " + ReelDeclutter.AUDIO_LINE + " 5",
                line(ReelDeclutter.AUDIO_ROUTE));
    }

    /**
     * "Made with Edits" under a caption (#314) goes with the chips switch, which already hides the
     * Edits chip, and comes back paused, before the settings are ready and once the switch is off.
     * The audio line switch doesn't touch it.
     */
    @Test
    public void theEditsLineGoesWithTheChipsSwitch() {
        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertFalse("the audio line switch took the Edits line", ReelDeclutter.hideEditsLabel());
        Settings.HIDE_REEL_CHIPS.save(true);
        assertTrue(ReelDeclutter.hideEditsLabel());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the Edits line went while paused", ReelDeclutter.hideEditsLabel());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the Edits line went before the settings were ready",
                ReelDeclutter.hideEditsLabel()));
        Settings.HIDE_REEL_CHIPS.save(false);
        assertFalse("turning the switch off didn't bring the Edits line back", ReelDeclutter.hideEditsLabel());
        assertEquals(ReelDeclutter.EDITS_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.EDITS_LABEL
                + ". Removed: " + ReelDeclutter.EDITS_LABEL + " 1. Kinds: " + ReelDeclutter.EDITS_LABEL + " 5",
                line(ReelDeclutter.EDITS_ROUTE));
    }

    /**
     * The "Made with Edits" pill over a feed video (#314) goes with the same chips switch as the
     * caption line, under a route of its own, and comes back paused, before the settings are ready
     * and once the switch is off.
     */
    @Test
    public void theEditsPillGoesWithTheChipsSwitch() {
        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertFalse("the audio line switch took the Edits pill", ReelDeclutter.hideEditsPill());
        Settings.HIDE_REEL_CHIPS.save(true);
        assertTrue(ReelDeclutter.hideEditsPill());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the Edits pill went while paused", ReelDeclutter.hideEditsPill());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the Edits pill went before the settings were ready",
                ReelDeclutter.hideEditsPill()));
        Settings.HIDE_REEL_CHIPS.save(false);
        assertFalse("turning the switch off didn't bring the Edits pill back", ReelDeclutter.hideEditsPill());
        assertEquals(ReelDeclutter.EDITS_PILL_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.EDITS_PILL
                + ". Removed: " + ReelDeclutter.EDITS_PILL + " 1. Kinds: " + ReelDeclutter.EDITS_PILL + " 5",
                line(ReelDeclutter.EDITS_PILL_ROUTE));
    }

    /** A chips switch that can't be read draws the Edits line, and the report names the hook. */
    @Test
    public void anEditsLineSwitchThatCantBeReadDrawsTheLine() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_CHIPS);
        try {
            assertFalse(ReelDeclutter.hideEditsLabel());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_CHIPS);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.EDITS_LABEL + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /** A Reels tab audio line switch that can't be read draws the line, and the report names the hook. */
    @Test
    public void aReelsTabAudioLineSwitchThatCantBeReadDrawsTheLine() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_AUDIO_LINE);
        try {
            assertFalse(ReelDeclutter.hideAudioLine(null));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_AUDIO_LINE);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.AUDIO_LINE + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /**
     * A stalled video's slow connection message (#222) shows until its switch is on, then not, and it
     * comes back paused, before the settings are ready and once the switch is off again.
     */
    @Test
    public void theSlowConnectionMessageShowsUntilItsSwitchIsOn() {
        assertFalse(Settings.HIDE_SLOW_CONNECTION_MESSAGE.defaultValue);
        assertFalse("the other Reels switches took the message", ReelDeclutter.hideSlowConnectionMessage());
        Settings.HIDE_SLOW_CONNECTION_MESSAGE.save(true);
        assertTrue(ReelDeclutter.hideSlowConnectionMessage());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the message went while paused", ReelDeclutter.hideSlowConnectionMessage());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the message went before the settings were ready",
                ReelDeclutter.hideSlowConnectionMessage()));
        Settings.HIDE_SLOW_CONNECTION_MESSAGE.save(false);
        assertFalse("turning the switch off didn't bring the message back", ReelDeclutter.hideSlowConnectionMessage());
        assertEquals(ReelDeclutter.SLOW_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.SLOW_MESSAGE
                + ". Removed: " + ReelDeclutter.SLOW_MESSAGE + " 1. Kinds: " + ReelDeclutter.SLOW_MESSAGE + " 5",
                line(ReelDeclutter.SLOW_ROUTE));
    }

    /**
     * A wide video's Fullscreen pill (#394) draws until its switch is on, then not, and it comes back
     * paused, before the settings are ready and once the switch is off again.
     */
    @Test
    public void theFullscreenPillDrawsUntilItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_FULLSCREEN_PILL.defaultValue);
        assertFalse("the other Reels switches took the pill", ReelDeclutter.hideFullscreenPill());
        Settings.HIDE_REEL_FULLSCREEN_PILL.save(true);
        assertTrue(ReelDeclutter.hideFullscreenPill());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the pill went while paused", ReelDeclutter.hideFullscreenPill());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the pill went before the settings were ready",
                ReelDeclutter.hideFullscreenPill()));
        Settings.HIDE_REEL_FULLSCREEN_PILL.save(false);
        assertFalse("turning the switch off didn't bring the pill back", ReelDeclutter.hideFullscreenPill());
        assertEquals(ReelDeclutter.FULLSCREEN_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.FULLSCREEN_PILL
                + ". Removed: " + ReelDeclutter.FULLSCREEN_PILL + " 1. Kinds: " + ReelDeclutter.FULLSCREEN_PILL + " 5",
                line(ReelDeclutter.FULLSCREEN_ROUTE));
    }

    /**
     * A feed or search video's full-screen and picture-in-picture buttons (#478) stay until their
     * switch is on, then not, and they come back paused, before the settings are ready and once the
     * switch is off again. The Reels pill's switch doesn't take them.
     */
    @Test
    public void theFeedVideoButtonsStayUntilTheirSwitchIsOn() {
        assertFalse(Settings.HIDE_FEED_VIDEO_BUTTONS.defaultValue);
        Settings.HIDE_REEL_FULLSCREEN_PILL.save(true);
        assertFalse("the pill's switch took the full-screen button", ReelDeclutter.hideFeedVideoFullscreen());
        assertFalse("the pill's switch took the PiP button", ReelDeclutter.hideFeedVideoPip());
        Settings.HIDE_FEED_VIDEO_BUTTONS.save(true);
        assertTrue(ReelDeclutter.hideFeedVideoFullscreen());
        assertTrue(ReelDeclutter.hideFeedVideoPip());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the full-screen button went while paused", ReelDeclutter.hideFeedVideoFullscreen());
        assertFalse("the PiP button went while paused", ReelDeclutter.hideFeedVideoPip());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("a button went before the settings were ready",
                ReelDeclutter.hideFeedVideoPip()));
        Settings.HIDE_FEED_VIDEO_BUTTONS.save(false);
        assertFalse("turning the switch off didn't bring the buttons back", ReelDeclutter.hideFeedVideoFullscreen());
        assertEquals(ReelDeclutter.FEED_VIDEO_ROUTE + ": 8 lists, 8 items, 2 removed. Last reason: " + ReelDeclutter.FEED_VIDEO_PIP
                + ". Removed: " + ReelDeclutter.FEED_VIDEO_FULLSCREEN + " 1, " + ReelDeclutter.FEED_VIDEO_PIP + " 1. Kinds: "
                + ReelDeclutter.FEED_VIDEO_FULLSCREEN + " 4, " + ReelDeclutter.FEED_VIDEO_PIP + " 4",
                line(ReelDeclutter.FEED_VIDEO_ROUTE));
    }

    /** A feed video buttons switch that can't be read leaves the buttons, and the report names the hook. */
    @Test
    public void aFeedVideoButtonsSwitchThatCantBeReadLeavesTheButtons() {
        SettingReadsForTests.breakReads(Settings.HIDE_FEED_VIDEO_BUTTONS);
        try {
            assertFalse(ReelDeclutter.hideFeedVideoPip());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_FEED_VIDEO_BUTTONS);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.FEED_VIDEO_PIP + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /**
     * The Add friend sheet over a reel a non-friend shared (#486) opens until its switch is on, then
     * not, and it opens again paused, before the settings are ready and once the switch is off again.
     * Open shared reels on their own doesn't keep it closed.
     */
    @Test
    public void theSharedReelFriendSheetOpensUntilItsSwitchIsOn() {
        assertFalse(Settings.HIDE_SHARED_REEL_FRIEND_SHEET.defaultValue);
        Settings.SHARED_REELS_ALONE.save(true);
        assertFalse("Open shared reels on their own kept the sheet closed", ReelDeclutter.hideSharedReelFriendSheet());
        Settings.HIDE_SHARED_REEL_FRIEND_SHEET.save(true);
        assertTrue(ReelDeclutter.hideSharedReelFriendSheet());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the sheet was kept closed while paused", ReelDeclutter.hideSharedReelFriendSheet());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the sheet was kept closed before the settings were ready",
                ReelDeclutter.hideSharedReelFriendSheet()));
        Settings.HIDE_SHARED_REEL_FRIEND_SHEET.save(false);
        assertFalse("turning the switch off didn't let the sheet open", ReelDeclutter.hideSharedReelFriendSheet());
        assertEquals(ReelDeclutter.FRIEND_SHEET_ROUTE + ": 5 lists, 5 items, 1 removed. Last reason: " + ReelDeclutter.FRIEND_SHEET
                + ". Removed: " + ReelDeclutter.FRIEND_SHEET + " 1. Kinds: " + ReelDeclutter.FRIEND_SHEET + " 5",
                line(ReelDeclutter.FRIEND_SHEET_ROUTE));
    }

    /** A shared reel friend sheet switch that can't be read lets the sheet open, and the report names the hook. */
    @Test
    public void aSharedReelFriendSheetSwitchThatCantBeReadLetsTheSheetOpen() {
        SettingReadsForTests.breakReads(Settings.HIDE_SHARED_REEL_FRIEND_SHEET);
        try {
            assertFalse(ReelDeclutter.hideSharedReelFriendSheet());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_SHARED_REEL_FRIEND_SHEET);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.FRIEND_SHEET + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /** A Fullscreen pill switch that can't be read draws the pill, and the report names the hook. */
    @Test
    public void aFullscreenPillSwitchThatCantBeReadDrawsThePill() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_FULLSCREEN_PILL);
        try {
            assertFalse(ReelDeclutter.hideFullscreenPill());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_FULLSCREEN_PILL);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.FULLSCREEN_PILL + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /**
     * The UP NEXT bar under a video opened from the feed (#367) gets its video until the switch is on:
     * then the lookup is skipped and the videos are handed out empty. Both come back paused, before
     * the settings are ready and once the switch is off again.
     */
    @Test
    public void upNextGetsItsVideoUntilItsSwitchIsOn() {
        assertFalse(Settings.HIDE_UP_NEXT.defaultValue);
        assertFalse("the other Reels switches took the lookup", ReelDeclutter.skipUpNextFetch());
        assertFalse("the other Reels switches took the videos", ReelDeclutter.hideUpNextVideos());
        assertFalse("the other Reels switches took the room", ReelDeclutter.skipUpNextRoom());
        Settings.HIDE_UP_NEXT.save(true);
        assertTrue(ReelDeclutter.skipUpNextFetch());
        assertTrue(ReelDeclutter.hideUpNextVideos());
        assertTrue(ReelDeclutter.skipUpNextRoom());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the lookup went while paused", ReelDeclutter.skipUpNextFetch());
        assertFalse("the videos went while paused", ReelDeclutter.hideUpNextVideos());
        assertFalse("the room went while paused", ReelDeclutter.skipUpNextRoom());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertFalse("the lookup went before the settings were ready", ReelDeclutter.skipUpNextFetch());
            assertFalse("the videos went before the settings were ready", ReelDeclutter.hideUpNextVideos());
            assertFalse("the room went before the settings were ready", ReelDeclutter.skipUpNextRoom());
        });
        Settings.HIDE_UP_NEXT.save(false);
        assertFalse("turning the switch off didn't bring the lookup back", ReelDeclutter.skipUpNextFetch());
        assertFalse("turning the switch off didn't bring the videos back", ReelDeclutter.hideUpNextVideos());
        assertFalse("turning the switch off didn't bring the room back", ReelDeclutter.skipUpNextRoom());
        assertEquals(ReelDeclutter.UP_NEXT_ROUTE + ": 15 lists, 15 items, 3 removed. Last reason: "
                        + ReelDeclutter.UP_NEXT_ROOM + ". Removed: " + ReelDeclutter.UP_NEXT_FETCH + " 1, "
                        + ReelDeclutter.UP_NEXT_ROOM + " 1, " + ReelDeclutter.UP_NEXT_VIDEOS + " 1. Kinds: "
                        + ReelDeclutter.UP_NEXT_FETCH + " 5, " + ReelDeclutter.UP_NEXT_ROOM + " 5, "
                        + ReelDeclutter.UP_NEXT_VIDEOS + " 5",
                line(ReelDeclutter.UP_NEXT_ROUTE));
    }

    /** An Up next switch that can't be read keeps the lookup and its videos, and the report names the hook. */
    @Test
    public void anUpNextSwitchThatCantBeReadKeepsTheVideo() {
        SettingReadsForTests.breakReads(Settings.HIDE_UP_NEXT);
        try {
            assertFalse(ReelDeclutter.skipUpNextFetch());
            assertFalse(ReelDeclutter.hideUpNextVideos());
            assertFalse(ReelDeclutter.skipUpNextRoom());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_UP_NEXT);
        }
        String missing = HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString();
        for (String kind : new String[] {ReelDeclutter.UP_NEXT_FETCH, ReelDeclutter.UP_NEXT_VIDEOS, ReelDeclutter.UP_NEXT_ROOM}) {
            assertTrue(missing, missing.contains("a working '" + kind + "' hook (it threw "
                    + NullPointerException.class.getName() + ")"));
        }
    }

    /**
     * Open feed videos on their own keeps a feed video to itself when it ends too (#681): its UP NEXT
     * lookup, videos and room go as with Hide Up next, so the end screen has nothing to play next.
     * The Shorts viewer's UP NEXT pill stays Hide Up next's, Open shared reels on their own lines up
     * what it always did, and paused or before the settings are ready Facebook's Up next comes back.
     */
    @Test
    public void feedVideosOnTheirOwnLineUpNothingToPlayNext() {
        assertFalse(Settings.FEED_VIDEOS_ALONE.defaultValue);
        Settings.SHARED_REELS_ALONE.save(true);
        assertFalse("the shared reels switch took the lookup", ReelDeclutter.skipUpNextFetch());
        assertFalse("the shared reels switch took the videos", ReelDeclutter.hideUpNextVideos());
        assertFalse("the shared reels switch took the room", ReelDeclutter.skipUpNextRoom());
        Settings.SHARED_REELS_ALONE.resetToDefault();
        Settings.FEED_VIDEOS_ALONE.save(true);
        assertTrue("a feed video on its own still looked up what plays next", ReelDeclutter.skipUpNextFetch());
        assertTrue("a feed video on its own still handed its end screen a next video", ReelDeclutter.hideUpNextVideos());
        assertTrue("a feed video on its own still kept room for Up next", ReelDeclutter.skipUpNextRoom());
        assertFalse("the Shorts viewer's pill went with the feed switch", ReelDeclutter.hideUpNextPill(null, 1, 1, 2));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the lookup went while paused", ReelDeclutter.skipUpNextFetch());
        assertFalse("the videos went while paused", ReelDeclutter.hideUpNextVideos());
        assertFalse("the room went while paused", ReelDeclutter.skipUpNextRoom());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertFalse("the lookup went before the settings were ready", ReelDeclutter.skipUpNextFetch());
            assertFalse("the videos went before the settings were ready", ReelDeclutter.hideUpNextVideos());
        });
        Settings.FEED_VIDEOS_ALONE.save(false);
        assertFalse("turning the switch off didn't bring the lookup back", ReelDeclutter.skipUpNextFetch());
        assertFalse("turning the switch off didn't bring the videos back", ReelDeclutter.hideUpNextVideos());
        assertFalse("turning the switch off didn't bring the room back", ReelDeclutter.skipUpNextRoom());
    }

    /**
     * A tile of the feed's Reels row (#228) keeps Facebook's clip and end until its switch is on, then
     * skips the clip and plays to the end, and both come back paused, before the settings are ready
     * and once the switch is off again. A check that already said no stays no either way.
     */
    @Test
    public void feedReelTilesPlayWholeOnlyWithTheSwitchOn() {
        assertFalse(Settings.PLAY_FEED_REELS_WHOLE.defaultValue);
        assertFalse("asked as each tile is drawn, so no restart", Settings.PLAY_FEED_REELS_WHOLE.rebootApp);
        assertTrue(ReelDeclutter.allowsPreviewClip(true));
        assertFalse(ReelDeclutter.allowsPreviewClip(false));
        assertEquals(1000, ReelDeclutter.previewClipEnd(1000));
        Settings.PLAY_FEED_REELS_WHOLE.save(true);
        assertFalse(ReelDeclutter.allowsPreviewClip(true));
        assertFalse(ReelDeclutter.allowsPreviewClip(false));
        assertEquals(ReelDeclutter.NO_END, ReelDeclutter.previewClipEnd(1000));
        assertEquals(ReelDeclutter.NO_END, ReelDeclutter.previewClipEnd(4500));
        assertEquals("a tile with no end isn't counted as changed", ReelDeclutter.NO_END,
                ReelDeclutter.previewClipEnd(ReelDeclutter.NO_END));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("the clip went while paused", ReelDeclutter.allowsPreviewClip(true));
        assertEquals("the end went while paused", 1000, ReelDeclutter.previewClipEnd(1000));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertTrue("the clip went before the settings were ready", ReelDeclutter.allowsPreviewClip(true));
            assertEquals("the end went before the settings were ready", 1000, ReelDeclutter.previewClipEnd(1000));
        });
        Settings.PLAY_FEED_REELS_WHOLE.save(false);
        assertTrue("turning the switch off didn't bring the clip back", ReelDeclutter.allowsPreviewClip(true));
        assertEquals(1000, ReelDeclutter.previewClipEnd(1000));
        assertEquals("every tile counts at its end, the clip check only as a kind", ReelDeclutter.PREVIEW_ROUTE
                + ": 7 lists, 7 items, 2 removed. Last reason: " + ReelDeclutter.PREVIEW_END
                + ". Removed: " + ReelDeclutter.PREVIEW_END + " 2. Kinds: " + ReelDeclutter.PREVIEW_CLIP + " 7, "
                + ReelDeclutter.PREVIEW_END + " 6, " + ReelDeclutter.PREVIEW_NO_END + " 1",
                line(ReelDeclutter.PREVIEW_ROUTE));
    }

    /**
     * A reel with comments turned off (#299) keeps Facebook's no until the switch is on, then gets
     * the Comment button, and the no comes back paused, before the settings are ready, once the
     * switch is off again and when it can't be read. A yes stays yes throughout.
     */
    @Test
    public void theCommentButtonShowsWithCommentsOffOnlyWithTheSwitchOn() {
        assertFalse(Settings.SHOW_REEL_COMMENT_BUTTON.defaultValue);
        assertFalse("asked as each reel's sidebar is built, so no restart", Settings.SHOW_REEL_COMMENT_BUTTON.rebootApp);
        assertTrue(ReelDeclutter.showsCommentButton(true));
        assertFalse(ReelDeclutter.showsCommentButton(false));
        Settings.SHOW_REEL_COMMENT_BUTTON.save(true);
        assertTrue(ReelDeclutter.showsCommentButton(false));
        assertTrue(ReelDeclutter.showsCommentButton(true));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the button showed while paused", ReelDeclutter.showsCommentButton(false));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("the button showed before the settings were ready", ReelDeclutter.showsCommentButton(false)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_COMMENT_BUTTON);
        try {
            assertFalse("a switch that can't be read showed the button", ReelDeclutter.showsCommentButton(false));
            assertTrue(ReelDeclutter.showsCommentButton(true));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_COMMENT_BUTTON);
        }
        Settings.SHOW_REEL_COMMENT_BUTTON.save(false);
        assertFalse("turning the switch off didn't take the button away", ReelDeclutter.showsCommentButton(false));
        assertTrue(ReelDeclutter.showsCommentButton(true));
    }

    /** Button kinds as Facebook's side column names them. */
    enum ButtonKind { DOTS_3_HORIZONTAL, LIKE, COMMENT, SHARE, BOOKMARK }

    /**
     * Facebook presets a long video's side column (#525) to the three dots alone. With the switch on,
     * a preset without Like, Comment, Share or Save is set aside (null) so the builder makes its
     * usual list. A preset holding any of them, no preset, and the switch off or paused keep it.
     */
    @Test
    public void aLongVideosThreeDotsPresetIsSetAsideOnlyWithTheSwitchOn() {
        assertFalse(Settings.LONG_VIDEO_BUTTONS.defaultValue);
        assertFalse("asked as each side column is built, so no restart", Settings.LONG_VIDEO_BUTTONS.rebootApp);
        java.util.List<ButtonKind> dots = java.util.Collections.singletonList(ButtonKind.DOTS_3_HORIZONTAL);
        assertSame("off, the preset was set aside", dots, ReelDeclutter.presetButtons(dots));
        assertTrue("off, the report doesn't say the three dots came alone: " + HookStatus.report(),
                HookStatus.report().toString().contains(ReelDeclutter.PRESET_KEPT + " 1"));
        java.util.List<ButtonKind> full = java.util.Arrays.asList(ButtonKind.LIKE, ButtonKind.DOTS_3_HORIZONTAL);
        assertSame(full, ReelDeclutter.presetButtons(full));
        assertTrue("a preset with its buttons was counted as three dots alone: " + HookStatus.report(),
                HookStatus.report().toString().contains(ReelDeclutter.PRESET_KEPT + " 1"));

        Settings.LONG_VIDEO_BUTTONS.save(true);
        assertNull(ReelDeclutter.presetButtons(dots));
        assertTrue(HookStatus.report().toString(),
                HookStatus.report().toString().contains(ReelDeclutter.PRESET_SET_ASIDE + " 1"));
        for (ButtonKind kept : new ButtonKind[] {ButtonKind.LIKE, ButtonKind.COMMENT, ButtonKind.SHARE, ButtonKind.BOOKMARK}) {
            java.util.List<ButtonKind> preset = java.util.Arrays.asList(ButtonKind.DOTS_3_HORIZONTAL, kept);
            assertSame("a preset with " + kept + " was set aside", preset, ReelDeclutter.presetButtons(preset));
        }
        assertNull(ReelDeclutter.presetButtons(null));
        Object notAList = new Object();
        assertSame(notAList, ReelDeclutter.presetButtons(notAList));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the preset was set aside", dots, ReelDeclutter.presetButtons(dots));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame("the preset was set aside before the settings were ready",
                dots, ReelDeclutter.presetButtons(dots)));
        Settings.LONG_VIDEO_BUTTONS.save(false);
        assertSame(dots, ReelDeclutter.presetButtons(dots));
    }

    /**
     * On some accounts Facebook gives the first reel opened from Saved a player plugin that leaves its
     * name, caption and buttons out until it ends (#525). With the switch on, the plugin is set aside
     * (null) and Facebook uses its usual one. Off or paused it stays, and the report counts it, so the
     * next one says whether this is why they were missing.
     */
    @Test
    public void theFirstReelsHeldBackOverlayIsSetAsideOnlyWithTheSwitchOn() {
        Object plugin = new Object();
        assertSame("off, the plugin was set aside", plugin, ReelDeclutter.firstReelOverlay(plugin));
        String report = HookStatus.report().toString();
        assertTrue("off, the report doesn't say Facebook held the overlay back: " + report,
                report.contains(ReelDeclutter.FIRST_OVERLAY_HELD + " 1"));
        assertFalse(report, report.contains(ReelDeclutter.FIRST_OVERLAY_SHOWN));

        Settings.LONG_VIDEO_BUTTONS.save(true);
        assertNull("on, the overlay is still held back", ReelDeclutter.firstReelOverlay(plugin));
        report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelDeclutter.FIRST_OVERLAY_SHOWN + " 1"));
        assertTrue(report, report.contains(ReelDeclutter.FIRST_OVERLAY_HELD + " 1"));
        assertNull("no plugin, and one was made up", ReelDeclutter.firstReelOverlay(null));
        assertTrue("a reel with no such plugin was counted: " + HookStatus.report(),
                HookStatus.report().toString().contains(ReelDeclutter.FIRST_OVERLAY_SHOWN + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the plugin was set aside", plugin, ReelDeclutter.firstReelOverlay(plugin));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame("the plugin was set aside before the settings were ready",
                plugin, ReelDeclutter.firstReelOverlay(plugin)));
        SettingReadsForTests.breakReads(Settings.LONG_VIDEO_BUTTONS);
        try {
            assertSame("a switch that can't be read set the plugin aside", plugin, ReelDeclutter.firstReelOverlay(plugin));
        } finally {
            SettingReadsForTests.mend(Settings.LONG_VIDEO_BUTTONS);
        }
        Settings.LONG_VIDEO_BUTTONS.save(false);
        assertSame(plugin, ReelDeclutter.firstReelOverlay(plugin));
    }

    /**
     * A reel's side column draws many times (#525). The report counts each reel's first draw as with
     * or before its feedback state, and once more when a column first drawn before it gets it. A
     * draw with no story id, or before the settings are ready, counts nothing.
     */
    @Test
    public void eachReelsSideColumnIsCountedOnceAsDrawnWithOrBeforeItsFeedback() {
        Object feedback = new Object();
        ReelDeclutter.sideColumnDrawn("first saved reel", null);
        ReelDeclutter.sideColumnDrawn("first saved reel", null);
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelDeclutter.COLUMN_BEFORE_FEEDBACK + " 1"));
        assertFalse(report, report.contains(ReelDeclutter.COLUMN_FEEDBACK_LATE));
        assertFalse(report, report.contains(ReelDeclutter.COLUMN_WITH_FEEDBACK));

        ReelDeclutter.sideColumnDrawn("first saved reel", feedback);
        ReelDeclutter.sideColumnDrawn("first saved reel", feedback);
        ReelDeclutter.sideColumnDrawn("first saved reel", null);
        ReelDeclutter.sideColumnDrawn("first saved reel", feedback);
        report = HookStatus.report().toString();
        assertTrue("the feedback state's coming wasn't counted once: " + report,
                report.contains(ReelDeclutter.COLUMN_FEEDBACK_LATE + " 1"));
        assertTrue(report, report.contains(ReelDeclutter.COLUMN_BEFORE_FEEDBACK + " 1"));
        assertFalse("a later draw was counted as a first one: " + report, report.contains(ReelDeclutter.COLUMN_WITH_FEEDBACK));

        ReelDeclutter.sideColumnDrawn("next reel", feedback);
        ReelDeclutter.sideColumnDrawn("next reel", null);
        ReelDeclutter.sideColumnDrawn("next reel", feedback);
        ReelDeclutter.sideColumnDrawn(null, null);
        SettingsContextRule.withoutContext(() -> ReelDeclutter.sideColumnDrawn("early reel", null));
        report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelDeclutter.COLUMN_WITH_FEEDBACK + " 1"));
        assertTrue("a column drawn with its state was counted again: " + report,
                report.contains(ReelDeclutter.COLUMN_FEEDBACK_LATE + " 1"));
        assertTrue("a draw without a story or before the settings were counted: " + report,
                report.contains(ReelDeclutter.COLUMN_BEFORE_FEEDBACK + " 1"));

        for (int reel = 0; reel <= ReelDeclutter.COLUMNS_MAX; reel++) ReelDeclutter.sideColumnDrawn("reel " + reel, feedback);
        ReelDeclutter.sideColumnDrawn("reel 0", feedback);
        assertTrue("the oldest reel wasn't let go: " + HookStatus.report(),
                HookStatus.report().toString().contains(ReelDeclutter.COLUMN_WITH_FEEDBACK + " " + (ReelDeclutter.COLUMNS_MAX + 3)));
    }

    /**
     * A reel's post date (#296) keeps the server's no until the switch is on, then shows, and the no
     * comes back paused, before the settings are ready, once the switch is off again and when it
     * can't be read. A yes stays yes throughout.
     */
    @Test
    public void thePostDateShowsOnlyWithTheSwitchOn() {
        assertFalse(Settings.SHOW_REEL_POST_DATE.defaultValue);
        assertFalse("asked as each reel's footer is built, so no restart", Settings.SHOW_REEL_POST_DATE.rebootApp);
        assertTrue(ReelDeclutter.showsPostDate(true, null));
        assertFalse(ReelDeclutter.showsPostDate(false, null));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertTrue(ReelDeclutter.showsPostDate(false, null));
        assertTrue(ReelDeclutter.showsPostDate(true, null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the date showed while paused", ReelDeclutter.showsPostDate(false, null));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("the date showed before the settings were ready", ReelDeclutter.showsPostDate(false, null)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_POST_DATE);
        try {
            assertFalse("a switch that can't be read showed the date", ReelDeclutter.showsPostDate(false, null));
            assertTrue(ReelDeclutter.showsPostDate(true, null));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_POST_DATE);
        }
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertFalse("turning the switch off didn't take the date away", ReelDeclutter.showsPostDate(false, null));
        assertTrue(ReelDeclutter.showsPostDate(true, null));
    }

    /**
     * #503: Facebook's own date after a reel's caption keeps the server's answer until the post date
     * is on, then stays out so the date shows under the author only, and comes back paused, before
     * the settings are ready, once the switch is off and when it can't be read. A no stays no.
     */
    @Test
    public void theCaptionDateStaysOutWhileThePostDateShows() {
        assertTrue("the caption date went with the switch off", ReelDeclutter.captionDateShows(true));
        assertFalse(ReelDeclutter.captionDateShows(false));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertFalse("the date showed under the caption as well as under the author", ReelDeclutter.captionDateShows(true));
        assertFalse(ReelDeclutter.captionDateShows(false));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("the caption date went while paused", ReelDeclutter.captionDateShows(true));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertTrue("the caption date went before the settings were ready", ReelDeclutter.captionDateShows(true)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_POST_DATE);
        try {
            assertTrue("a switch that can't be read took the caption date", ReelDeclutter.captionDateShows(true));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_POST_DATE);
        }
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertTrue("turning the switch off didn't bring the caption date back", ReelDeclutter.captionDateShows(true));
    }

    /**
     * #490: Facebook only draws its date row after an open caption, so with Post date after the
     * caption on a closed caption had no date anywhere. With that switch and the post date on, a
     * closed caption counts as open for the row. An open caption stays open, and with either switch
     * off, paused, before the settings are ready or when the switch can't be read, a closed caption
     * gets no row.
     */
    @Test
    public void aClosedCaptionGetsTheDateRowWhileTheDateGoesAfterIt() {
        assertTrue(ReelDeclutter.captionDateOpen(true));
        assertFalse("a closed caption got a date row with both switches off", ReelDeclutter.captionDateOpen(false));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertFalse("a closed caption got a date row while the date shows under the author", ReelDeclutter.captionDateOpen(false));
        Settings.REEL_POST_DATE_AFTER_CAPTION.save(true);
        assertTrue("a closed caption still had no row for the date", ReelDeclutter.captionDateOpen(false));
        assertTrue(ReelDeclutter.captionDateOpen(true));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a closed caption got a date row while paused", ReelDeclutter.captionDateOpen(false));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("a closed caption got a date row before the settings were ready", ReelDeclutter.captionDateOpen(false)));
        SettingReadsForTests.breakReads(Settings.REEL_POST_DATE_AFTER_CAPTION);
        try {
            assertFalse("a switch that can't be read dated a closed caption", ReelDeclutter.captionDateOpen(false));
            assertTrue("a switch that can't be read closed an open caption", ReelDeclutter.captionDateOpen(true));
        } finally {
            SettingReadsForTests.mend(Settings.REEL_POST_DATE_AFTER_CAPTION);
        }
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertFalse("turning the date off still dated a closed caption", ReelDeclutter.captionDateOpen(false));
    }

    /**
     * Facebook 590 draws no date line under a reel's author, so there the date goes after the caption
     * with Post date after the caption off too: the caption keeps its date row, a closed caption gets
     * one, and the reason-alone flag stays Facebook's. With the date off, nothing changes. A build
     * that has the line keeps the date under the author.
     */
    @Test
    public void withNoLineUnderTheAuthorTheDateGoesAfterTheCaption() {
        ReelDeclutter.authorDateMissingForTests = true;
        try {
            Settings.SHOW_REEL_POST_DATE.save(true);
            assertFalse("the date was under an author line the build doesn't have", ReelDeclutter.dateUnderAuthor());
            assertTrue("the caption date stayed out with no line under the author", ReelDeclutter.captionDateShows(true));
            assertTrue("a caption the server left undated stayed undated", ReelDeclutter.captionDateShows(false));
            assertTrue("a closed caption had no row for the date", ReelDeclutter.captionDateOpen(false));
            assertTrue("the reason-alone flag was turned down for a date that isn't on the line", ReelDeclutter.reasonAlone(true));
            Settings.SHOW_REEL_POST_DATE.save(false);
            assertTrue("the caption date went with the switch off", ReelDeclutter.captionDateShows(true));
            assertFalse("the date switch off still dated a closed caption", ReelDeclutter.captionDateOpen(false));
        } finally {
            ReelDeclutter.authorDateMissingForTests = false;
        }
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertTrue("a build with the line lost the date under the author", ReelDeclutter.dateUnderAuthor());
        assertFalse("a build with the line dated the caption as well", ReelDeclutter.captionDateShows(true));
    }

    /**
     * #490: Post date after the caption moves the date to Facebook's row after a reel's caption,
     * away from the song and the labels that crowd the line under the author. With it and the post
     * date on, that row shows on every reel with a caption and the line under that reel's author is
     * Facebook's own again: no date, the song first and scrolling, the reason free to take the line,
     * New for you where Facebook puts it, and Hide the audio line on reels hiding the whole line.
     * With the post date off, paused, or once it's off again, it changes nothing.
     */
    @Test
    public void thePostDateMovesAfterTheCaptionWithItsSwitch() {
        assertFalse(Settings.REEL_POST_DATE_AFTER_CAPTION.defaultValue);
        assertFalse("asked as each reel's caption and footer are built, so no restart",
                Settings.REEL_POST_DATE_AFTER_CAPTION.rebootApp);
        String song = "Some Band" + ReelDeclutter.DOT + "Original audio";
        TreeJNI story = new TreeJNI().with("creation_time", System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60)
                .with("message", new TreeJNI().with("text", "Sunset at the lake"));

        Settings.REEL_POST_DATE_AFTER_CAPTION.save(true);
        assertFalse("the caption date showed with the post date off", ReelDeclutter.captionDateShows(false));
        assertTrue(ReelDeclutter.captionDateShows(true));
        assertTrue(ReelDeclutter.showsPostDate(true, story));
        assertFalse(ReelDeclutter.showsPostDate(false, story));

        Settings.SHOW_REEL_POST_DATE.save(true);
        assertTrue("the date didn't show after the caption", ReelDeclutter.captionDateShows(false));
        assertTrue(ReelDeclutter.captionDateShows(true));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_AFTER_CAPTION));
        assertFalse("the date showed under the author as well", ReelDeclutter.showsPostDate(true, story));
        assertFalse(ReelDeclutter.showsPostDate(false, story));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_MOVED_OFF_AUTHOR));
        assertSame("the song got the date in front of it as well", song, ReelDeclutter.audioLineText(song, story));
        assertTrue("the song held still for a date it doesn't carry", ReelDeclutter.audioLineScrolls(1));
        assertTrue("the reason lost its line to a date that isn't on it", ReelDeclutter.reasonAlone(true));
        assertEquals("New for you moved for a date that isn't on the line", "[nfy, date, song]", slotted(0));
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertTrue("the audio line was drawn for a date that isn't on it", ReelDeclutter.hideAudioLine(story));
        Settings.HIDE_REEL_AUDIO_LINE.save(false);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the caption date showed while paused", ReelDeclutter.captionDateShows(false));
        assertTrue("the date under the author went while paused", ReelDeclutter.showsPostDate(true, story));
        PauseForTests.resume();

        Settings.REEL_POST_DATE_AFTER_CAPTION.save(false);
        assertFalse("turning it off left the date after the caption", ReelDeclutter.captionDateShows(true));
        assertTrue("turning it off didn't bring the date back under the author", ReelDeclutter.showsPostDate(false, story));
        assertEquals("3 weeks ago" + ReelDeclutter.DOT + song, ReelDeclutter.audioLineText(song, story));
    }

    /**
     * #706: with Show the post date on reels and Post date after the caption both on, a reel with no
     * caption showed its date twice on the S22 (pass 27: two of six reels, MikeKris Cramer and Walking
     * With Hope), under the author and again in the row Facebook draws after the caption, which every
     * caption gets now, an empty one too ({@link ReelDeclutter#captionDateOpen}). Every reel's date
     * goes after its caption: the line under the author leaves it out with a caption or without one,
     * a caption of spaces too, so the song, the reason, New for you and a hidden audio line go as they
     * do for a captioned reel. With the date under the author, or the post date off, a caption
     * changes nothing either.
     */
    @Test
    public void aReelWithNoCaptionShowsItsDateOnceAfterTheCaption() {
        String song = "Some Band" + ReelDeclutter.DOT + "Original audio";
        long posted = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        TreeJNI bare = new TreeJNI().with("creation_time", posted);
        TreeJNI blank = new TreeJNI().with("creation_time", posted).with("message", new TreeJNI().with("text", "   "));
        TreeJNI captioned = new TreeJNI().with("creation_time", posted)
                .with("message", new TreeJNI().with("text", "Sunset at the lake"));

        Settings.SHOW_REEL_POST_DATE.save(true);
        Settings.REEL_POST_DATE_AFTER_CAPTION.save(true);
        assertTrue("an empty caption got no row for the date", ReelDeclutter.captionDateOpen(false));
        assertTrue(ReelDeclutter.captionDateShows(false));
        for (TreeJNI story : new TreeJNI[]{bare, blank, captioned}) {
            assertFalse("the date under the author showed beside the caption's", ReelDeclutter.showsPostDate(true, story));
            assertFalse("and where the server left it out", ReelDeclutter.showsPostDate(false, story));
            assertSame("the song carried a second date", song, ReelDeclutter.audioLineText(song, story));
            assertTrue("the song held still for a date it doesn't carry", ReelDeclutter.audioLineScrolls(1));
            assertTrue("the reason kept a date the line doesn't show", ReelDeclutter.reasonAlone(true));
            assertEquals("[nfy, date, song]", slotted(0));
            Settings.HIDE_REEL_AUDIO_LINE.save(true);
            assertTrue("the hidden line was drawn for a date that goes after the caption", ReelDeclutter.hideAudioLine(story));
            Settings.HIDE_REEL_AUDIO_LINE.save(false);
        }

        Settings.REEL_POST_DATE_AFTER_CAPTION.save(false);
        for (TreeJNI story : new TreeJNI[]{bare, captioned}) {
            assertTrue(ReelDeclutter.showsPostDate(false, story));
            assertEquals("3 weeks ago" + ReelDeclutter.DOT + song, ReelDeclutter.audioLineText(song, story));
            assertFalse(ReelDeclutter.audioLineScrolls(1));
        }
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertFalse(ReelDeclutter.showsPostDate(false, bare));
        assertSame(song, ReelDeclutter.audioLineText(song, bare));
        assertTrue(ReelDeclutter.audioLineScrolls(1));
    }

    /**
     * A reel's recommendation reason took the whole line under the author when Facebook's flag said so,
     * date included, so one reel showed its date and the next didn't (#496). With the switch on the
     * flag reads no and the date stays; off, paused, before the settings are ready and when the switch
     * can't be read, Facebook's flag stands. A no stays no throughout.
     */
    @Test
    public void aRecommendationReasonKeepsTheDateOnlyWithTheSwitchOn() {
        assertTrue("the reason took the line with the switch off", ReelDeclutter.reasonAlone(true));
        assertFalse(ReelDeclutter.reasonAlone(false));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertFalse("the reason still took the date's line", ReelDeclutter.reasonAlone(true));
        assertFalse(ReelDeclutter.reasonAlone(false));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("the reason lost its line while paused", ReelDeclutter.reasonAlone(true));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertTrue("the reason lost its line before the settings were ready", ReelDeclutter.reasonAlone(true)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_POST_DATE);
        try {
            assertTrue("a switch that can't be read kept the date", ReelDeclutter.reasonAlone(true));
            assertFalse(ReelDeclutter.reasonAlone(false));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_POST_DATE);
        }
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertTrue("turning the switch off didn't give the reason its line back", ReelDeclutter.reasonAlone(true));
    }

    /**
     * "New for you", the reason Facebook picked a reel, went in at the top of the line under the
     * author, so it showed first and the date only once the line turned over (#520). With Hide New
     * for you on reels it's left out, with the date on and the hide off it goes last, and otherwise,
     * paused, before the settings are ready or with a switch that can't be read it goes where
     * Facebook put it.
     */
    @Test
    public void newForYouGoesWhereTheSwitchesSay() {
        assertFalse(Settings.HIDE_REEL_NEW_FOR_YOU.defaultValue);
        assertFalse("asked as each reel's footer is built, so no restart", Settings.HIDE_REEL_NEW_FOR_YOU.rebootApp);
        assertEquals("[nfy, date, song]", slotted(0));
        assertEquals("[date, nfy, song]", slotted(1));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertEquals("the date still came after New for you", "[date, song, nfy]", slotted(0));
        assertEquals("[date, song, nfy]", slotted(2));
        Settings.HIDE_REEL_NEW_FOR_YOU.save(true);
        assertEquals("New for you stayed on the line", "[date, song]", slotted(0));
        Settings.SHOW_REEL_POST_DATE.save(false);
        assertEquals("[date, song]", slotted(1));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("New for you went missing while paused", "[nfy, date, song]", slotted(0));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("New for you went missing before the settings were ready", "[nfy, date, song]", slotted(0)));
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_NEW_FOR_YOU);
        try {
            assertEquals("a switch that can't be read hid New for you", "[nfy, date, song]", slotted(0));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_NEW_FOR_YOU);
        }
        Settings.HIDE_REEL_NEW_FOR_YOU.save(false);
        assertEquals("turning the switch off didn't bring New for you back", "[nfy, date, song]", slotted(0));
    }

    /**
     * With New for you hidden, Facebook's flag that leaves the reason alone on the line reads no, or
     * the line would lose the date and every other label for a reason that isn't drawn (#520).
     */
    @Test
    public void aHiddenNewForYouNeverTakesTheLineAlone() {
        Settings.HIDE_REEL_NEW_FOR_YOU.save(true);
        assertFalse("the hidden reason still took the line", ReelDeclutter.reasonAlone(true));
        assertFalse(ReelDeclutter.reasonAlone(false));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("the reason lost its line while paused", ReelDeclutter.reasonAlone(true));
        PauseForTests.resume();
        Settings.HIDE_REEL_NEW_FOR_YOU.save(false);
        assertTrue(ReelDeclutter.reasonAlone(true));
    }

    private static String slotted(int at) {
        List<Object> line = new ArrayList<>(Arrays.asList("date", "song"));
        ReelDeclutter.slotNewForYou(line, at, "nfy");
        return line.toString();
    }

    private static final long NOW = 1793620800_000L; // 2026-11-02 12:00 UTC
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    /**
     * A reel older than Facebook's server switches allow got no date at all (#357). With the switch
     * on it now reads how long ago, and The date gives the day it was posted, with the year only for
     * an earlier one. Facebook's own words stay with How long ago, and a time that can't be a post's
     * keeps whatever Facebook had.
     */
    @Test
    public void anOldReelGetsItsPostDateWorded() {
        long threeWeeks = NOW / 1000 - 21L * 24 * 60 * 60;
        assertEquals("3 weeks ago", ReelDeclutter.postDate(null, threeWeeks, NOW, ReelDateStyle.AGO, true, Locale.US, UTC));
        assertNull("the switch off kept Facebook's blank", ReelDeclutter.postDate(null, threeWeeks, NOW, ReelDateStyle.AGO, false, Locale.US, UTC));
        // #424: Facebook words an older reel as the day itself, so with the switch on How long ago
        // words every date. Off, the line is Facebook's own.
        assertEquals("3 weeks ago", ReelDeclutter.postDate("Oct 12", threeWeeks, NOW, ReelDateStyle.AGO, true, Locale.US, UTC));
        assertEquals("Oct 12", ReelDeclutter.postDate("Oct 12", threeWeeks, NOW, ReelDateStyle.AGO, false, Locale.US, UTC));
        assertEquals("2 days ago", ReelDeclutter.postDate("2d", NOW / 1000 - 2L * 24 * 60 * 60, NOW, ReelDateStyle.AGO, true, Locale.US, UTC));
        assertEquals("1 year ago", ReelDeclutter.postDate(null, 1760281200L, NOW, ReelDateStyle.AGO, true, Locale.US, UTC));

        assertEquals("Oct 12", ReelDeclutter.postDate("2d", 1791817200L, NOW, ReelDateStyle.DATE, true, Locale.US, UTC));
        assertEquals("Oct 12", ReelDeclutter.postDate(null, 1791817200L, NOW, ReelDateStyle.DATE, false, Locale.US, UTC));
        assertEquals("Oct 12, 2025", ReelDeclutter.postDate(null, 1760281200L, NOW, ReelDateStyle.DATE, true, Locale.US, UTC));
        assertEquals("the day in the phone's own time zone", "Oct 11",
                ReelDeclutter.postDate(null, 1791770400L, NOW, ReelDateStyle.DATE, true, Locale.US, TimeZone.getTimeZone("America/New_York")));
        assertEquals("12. Okt.", ReelDeclutter.postDate(null, 1791817200L, NOW, ReelDateStyle.DATE, true, Locale.GERMANY, UTC));

        for (long impossible : new long[]{0, -5, NOW / 1000 + 3600}) {
            assertNull(ReelDeclutter.postDate(null, impossible, NOW, ReelDateStyle.DATE, true, Locale.US, UTC));
            assertEquals("2d", ReelDeclutter.postDate("2d", impossible, NOW, ReelDateStyle.AGO, true, Locale.US, UTC));
        }
        assertEquals("a clock a few seconds behind isn't the future", "Nov 2",
                ReelDeclutter.postDate(null, NOW / 1000 + 30, NOW, ReelDateStyle.DATE, true, Locale.US, UTC));
    }

    /** The hook words the date from the saved list, counts it once, and hands Facebook's words back paused. */
    @Test
    public void thePostDateHookFollowsTheList() {
        long threeWeeks = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        assertEquals(ReelDateStyle.AGO, Settings.REEL_POST_DATE_STYLE.defaultValue);
        assertFalse("asked as each reel's date is worded, so no restart", Settings.REEL_POST_DATE_STYLE.rebootApp);
        assertNull("off by default, Facebook's blank stays", ReelDeclutter.postDateText(null, threeWeeks));
        assertEquals("2d", ReelDeclutter.postDateText("2d", threeWeeks));
        assertNull(line(ReelDeclutter.DATE_ROUTE));

        Settings.SHOW_REEL_POST_DATE.save(true);
        assertEquals("3 weeks ago", ReelDeclutter.postDateText(null, threeWeeks));
        assertEquals("kept Facebook's day itself next to its 2d (#424)", "3 weeks ago", ReelDeclutter.postDateText("Oct 12", threeWeeks));
        Settings.REEL_POST_DATE_STYLE.save(ReelDateStyle.DATE);
        String day = ReelDeclutter.postDateText("2d", threeWeeks);
        assertNotNull(day);
        assertFalse(day, day.contains("ago") || day.equals("2d"));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_WORDED));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("the date was reworded while paused", "2d", ReelDeclutter.postDateText("2d", threeWeeks));
        assertNull(ReelDeclutter.postDateText(null, threeWeeks));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("reworded before the settings were ready", "2d", ReelDeclutter.postDateText("2d", threeWeeks)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_POST_DATE);
        try {
            assertEquals("a failing read reworded the date", "2d", ReelDeclutter.postDateText("2d", threeWeeks));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_POST_DATE);
        }
    }

    /**
     * #706: Facebook words the date after a reel's caption its own way, "October 19" past a week, so
     * with the date moved there one reel read "October 19" and the rest "N days ago". While the post
     * date is on, that row reads the way the date style says, like the line under the author.
     */
    @Test
    public void theDateAfterACaptionFollowsTheDateStyle() {
        long threeWeeks = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        assertEquals("Facebook's words went with the post date off", "October 19",
                ReelDeclutter.captionDateText("October 19", threeWeeks));
        assertNull(ReelDeclutter.captionDateText(null, threeWeeks));
        Settings.REEL_POST_DATE_STYLE.save(ReelDateStyle.DATE);
        assertEquals("the date style alone reworded Facebook's row", "October 19",
                ReelDeclutter.captionDateText("October 19", threeWeeks));
        assertNull(line(ReelDeclutter.DATE_ROUTE));

        Settings.REEL_POST_DATE_STYLE.save(ReelDateStyle.AGO);
        Settings.SHOW_REEL_POST_DATE.save(true);
        Settings.REEL_POST_DATE_AFTER_CAPTION.save(true);
        assertEquals("the caption's date kept Facebook's day among the others' ago", "3 weeks ago",
                ReelDeclutter.captionDateText("October 19", threeWeeks));
        assertEquals("a blank row stayed blank", "3 weeks ago", ReelDeclutter.captionDateText(null, threeWeeks));
        assertEquals("the same words as under the author", ReelDeclutter.postDateText("October 19", threeWeeks),
                ReelDeclutter.captionDateText("October 19", threeWeeks));
        Settings.REEL_POST_DATE_STYLE.save(ReelDateStyle.DATE);
        String day = ReelDeclutter.captionDateText("1 day ago", threeWeeks);
        assertNotNull(day);
        assertFalse(day, day.contains("ago") || day.equals("October 19"));
        assertEquals("the same day as under the author", ReelDeclutter.postDateText("2d", threeWeeks), day);
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_CAPTION_WORDED));
        assertEquals("a time that can't be right reworded the row", "October 19", ReelDeclutter.captionDateText("October 19", 0));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("the row was reworded while paused", "October 19", ReelDeclutter.captionDateText("October 19", threeWeeks));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertEquals("reworded before the settings were ready", "October 19",
                ReelDeclutter.captionDateText("October 19", threeWeeks)));
        SettingReadsForTests.breakReads(Settings.SHOW_REEL_POST_DATE);
        try {
            assertEquals("a failing read reworded the row", "October 19", ReelDeclutter.captionDateText("October 19", threeWeeks));
        } finally {
            SettingReadsForTests.mend(Settings.SHOW_REEL_POST_DATE);
        }
    }

    /**
     * On a reel with a song the Reels tab draws the song's line where the date would go (#357), so the
     * date goes in front of it, worded the same way. A time that can't be a post's, a story that holds
     * none or isn't a live tree, the switch off, a pause and unready settings all keep the song line.
     */
    @Test
    public void theDateGoesInFrontOfTheSongLine() {
        String song = "Some Band" + ReelDeclutter.DOT + "Original audio";
        long threeWeeks = NOW / 1000 - 21L * 24 * 60 * 60;
        assertEquals("3 weeks ago" + ReelDeclutter.DOT + song,
                ReelDeclutter.audioLine(song, threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        assertEquals("Oct 12" + ReelDeclutter.DOT + song,
                ReelDeclutter.audioLine(song, 1791817200L, NOW, ReelDateStyle.DATE, Locale.US, UTC));
        for (ReelDateStyle style : ReelDateStyle.values()) {
            assertSame(song, ReelDeclutter.audioLine(song, 0, NOW, style, Locale.US, UTC));
            assertSame(song, ReelDeclutter.audioLine(song, NOW / 1000 + 3600, NOW, style, Locale.US, UTC));
        }

        long posted = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        TreeJNI story = new TreeJNI().with("creation_time", posted);
        assertSame("off by default, the song line stays", song, ReelDeclutter.audioLineText(song, story));
        assertNull(line(ReelDeclutter.DATE_ROUTE));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertEquals("3 weeks ago" + ReelDeclutter.DOT + song, ReelDeclutter.audioLineText(song, story));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_ON_SONG));
        assertSame("a story with no time", song, ReelDeclutter.audioLineText(song, new TreeJNI()));
        assertSame("a story that isn't a tree", song, ReelDeclutter.audioLineText(song, "story"));
        assertSame("no story", song, ReelDeclutter.audioLineText(song, null));
        TreeJNI released = new TreeJNI().with("creation_time", posted).releasedTree();
        assertSame("a released story", song, ReelDeclutter.audioLineText(song, released));
        assertFalse("the released story was read", released.readAfterRelease);
        assertNull("no line stays no line", ReelDeclutter.audioLineText(null, story));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("dated while paused", song, ReelDeclutter.audioLineText(song, story));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("dated before the settings were ready", song, ReelDeclutter.audioLineText(song, story)));
    }

    /**
     * The Reels tab's audio line is where the post date goes (#357), so hiding the line took the date
     * with it: a reel with "Original audio" showed its name and caption and no date (#496, S22 588,
     * 2026-11-24). While the date's switch is on the line stays with the date alone on it, the song
     * still left off. Date off, paused or unready settings: the line goes or stays the way it did.
     */
    @Test
    public void aHiddenAudioLineKeepsThePostDateAlone() {
        String song = "JulesScenery" + ReelDeclutter.DOT + "Original audio";
        long threeWeeks = NOW / 1000 - 21L * 24 * 60 * 60;
        assertEquals("3 weeks ago", ReelDeclutter.dateAlone(threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        assertEquals("Oct 12", ReelDeclutter.dateAlone(1791817200L, NOW, ReelDateStyle.DATE, Locale.US, UTC));
        for (ReelDateStyle style : ReelDateStyle.values()) {
            assertEquals("no time, no song either", "", ReelDeclutter.dateAlone(0, NOW, style, Locale.US, UTC));
            assertEquals("a time to come", "", ReelDeclutter.dateAlone(NOW / 1000 + 3600, NOW, style, Locale.US, UTC));
        }

        long posted = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        TreeJNI story = new TreeJNI().with("creation_time", posted);
        Settings.HIDE_REEL_AUDIO_LINE.save(true);
        assertTrue("the date off, the line goes as before", ReelDeclutter.hideAudioLine(null));
        assertSame(song, ReelDeclutter.audioLineText(song, story));

        Settings.SHOW_REEL_POST_DATE.save(true);
        assertFalse("the line went and took the date with it", ReelDeclutter.hideAudioLine(null));
        assertEquals("the song stayed on the line", "3 weeks ago", ReelDeclutter.audioLineText(song, story));
        assertEquals("a story with no time showed the song", "", ReelDeclutter.audioLineText(song, new TreeJNI()));
        assertTrue(line(ReelDeclutter.AUDIO_ROUTE),
                line(ReelDeclutter.AUDIO_ROUTE).contains(ReelDeclutter.AUDIO_LINE_DATE_ONLY + " 2"));

        Settings.HIDE_REEL_AUDIO_LINE.save(false);
        assertEquals("the line shown, the date goes in front of the song", "3 weeks ago" + ReelDeclutter.DOT + song,
                ReelDeclutter.audioLineText(song, story));
        Settings.HIDE_REEL_AUDIO_LINE.save(true);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the line went while paused", ReelDeclutter.hideAudioLine(null));
        assertSame("the song left off while paused", song, ReelDeclutter.audioLineText(song, story));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertFalse("the line went before the settings were ready", ReelDeclutter.hideAudioLine(null));
            assertSame("the song left off before the settings were ready", song, ReelDeclutter.audioLineText(song, story));
        });
    }

    /**
     * The song chip scrolls its line sideways, which carried the date in front of the song out of
     * sight (#503). While the date's switch is on the chip holds still; off, paused or before the
     * settings are ready it scrolls the way Facebook asked, and a chip that wasn't going to scroll
     * never starts.
     */
    @Test
    public void aDatedSongLineHoldsStill() {
        assertTrue("off by default, the line scrolls", ReelDeclutter.audioLineScrolls(1));
        assertFalse(ReelDeclutter.audioLineScrolls(0));
        assertNull(line(ReelDeclutter.DATE_ROUTE));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertFalse("the date shows, the line holds still", ReelDeclutter.audioLineScrolls(1));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_SONG_STILL));
        assertFalse("any non-zero flag is yes", ReelDeclutter.audioLineScrolls(-1));
        assertFalse("a still chip stays still", ReelDeclutter.audioLineScrolls(0));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("held still while paused", ReelDeclutter.audioLineScrolls(1));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertTrue("held still before the settings were ready", ReelDeclutter.audioLineScrolls(1)));
    }

    /**
     * The line under a reel's author flips between its rows, the date first, so the date gave way to
     * a location or "New for you" after a few seconds (#503). While the date's switch is on and the
     * date row the helper answered is among the rows, the line gets that row alone. Rows that are only
     * equal to it, a single row, a footer with no date row kept, the switch off, a pause and unready
     * settings keep the rows, and the kept row is used up once the rows come by.
     */
    @Test
    public void theLineUnderTheAuthorHoldsOnTheDate() {
        Object date = new SameAsEveryRow();
        Object location = new Object();
        Object newForYou = new Object();
        List<Object> rows = new ArrayList<>(Arrays.asList(date, location, newForYou));

        ReelDeclutter.footerDateRow(date);
        assertSame("off by default, the rows stay", rows, ReelDeclutter.footerRows(rows));
        assertNull(line(ReelDeclutter.DATE_ROUTE));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertSame("no date row kept", rows, ReelDeclutter.footerRows(rows));
        ReelDeclutter.footerDateRow(date);
        List<Object> held = ReelDeclutter.footerRows(rows);
        assertEquals("the date row alone", Collections.singletonList(date), held);
        assertSame(date, held.get(0));
        assertEquals("Facebook's rows aren't touched", 3, rows.size());
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_HELD));
        assertSame("the kept row is used up", rows, ReelDeclutter.footerRows(rows));

        ReelDeclutter.footerDateRow(date);
        List<Object> later = new ArrayList<>(Arrays.asList(location, date));
        assertSame("found wherever it sits", date, ReelDeclutter.footerRows(later).get(0));

        ReelDeclutter.footerDateRow(new SameAsEveryRow());
        assertSame("a row only equal to the date's", rows, ReelDeclutter.footerRows(rows));
        ReelDeclutter.footerDateRow(null);
        assertSame("a helper that drew no date", rows, ReelDeclutter.footerRows(rows));
        ReelDeclutter.footerDateRow(date);
        List<Object> one = new ArrayList<>(Collections.singletonList(date));
        assertSame("a single row already holds", one, ReelDeclutter.footerRows(one));
        ReelDeclutter.footerDateRow(date);
        assertNull("no rows stay no rows", ReelDeclutter.footerRows(null));

        ReelDeclutter.footerDateRow(date);
        for (int i = 0; i < ReelDeclutter.FOOTER_DATES_KEPT * 3; i++) ReelDeclutter.footerDateRow(new Object());
        assertSame("only the newest few rows are kept", rows, ReelDeclutter.footerRows(rows));
        ReelDeclutter.footerDateRow(date);
        for (int i = 0; i < ReelDeclutter.FOOTER_DATES_KEPT - 1; i++) ReelDeclutter.footerDateRow(new Object());
        assertSame("and those are", date, ReelDeclutter.footerRows(rows).get(0));

        ReelDeclutter.footerDateRow(date);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("held while paused", rows, ReelDeclutter.footerRows(rows));
        PauseForTests.resume();
        ReelDeclutter.footerDateRow(date);
        SettingsContextRule.withoutContext(() ->
                assertSame("held before the settings were ready", rows, ReelDeclutter.footerRows(rows)));
    }

    /** A row equal to every other, so only the date row itself can be the one held. */
    private static final class SameAsEveryRow {
        @Override
        public boolean equals(Object other) {
            return other instanceof SameAsEveryRow;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    /**
     * A group's video in the full-screen viewer shows the group's name over the poster's and no date
     * line (#520), so the date goes after the poster's name, worded the same way. A blank name, a time
     * that can't be a post's, a story that holds none, the switch off, a pause and unready settings
     * all keep the name.
     */
    @Test
    public void theDateGoesAfterAGroupVideosPoster() {
        String poster = "Ana Lima";
        long threeWeeks = NOW / 1000 - 21L * 24 * 60 * 60;
        assertEquals(poster + ReelDeclutter.DOT + "3 weeks ago",
                ReelDeclutter.groupPoster(poster, threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        assertEquals(poster + ReelDeclutter.DOT + "Oct 12",
                ReelDeclutter.groupPoster(poster, 1791817200L, NOW, ReelDateStyle.DATE, Locale.US, UTC));
        assertSame("a blank name", "", ReelDeclutter.groupPoster("", threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        for (ReelDateStyle style : ReelDateStyle.values()) {
            assertSame(poster, ReelDeclutter.groupPoster(poster, 0, NOW, style, Locale.US, UTC));
            assertSame(poster, ReelDeclutter.groupPoster(poster, NOW / 1000 + 3600, NOW, style, Locale.US, UTC));
        }

        long posted = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        TreeJNI story = new TreeJNI().with("creation_time", posted);
        assertSame("off by default, the name stays", poster, ReelDeclutter.groupPosterText(poster, story));
        assertNull(line(ReelDeclutter.DATE_ROUTE));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertEquals(poster + ReelDeclutter.DOT + "3 weeks ago", ReelDeclutter.groupPosterText(poster, story));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_BESIDE_POSTER));
        assertSame("a story with no time", poster, ReelDeclutter.groupPosterText(poster, new TreeJNI()));
        assertSame("a story that isn't a tree", poster, ReelDeclutter.groupPosterText(poster, "story"));
        assertSame("no story", poster, ReelDeclutter.groupPosterText(poster, null));
        assertNull("no name stays no name", ReelDeclutter.groupPosterText(null, story));
        assertSame("a blank name stays blank", "", ReelDeclutter.groupPosterText("", story));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("dated while paused", poster, ReelDeclutter.groupPosterText(poster, story));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("dated before the settings were ready", poster, ReelDeclutter.groupPosterText(poster, story)));
    }

    /**
     * A reel without sound has no song line, and its soundtrack's "Reel has no sound" label takes that
     * spot (#496), so the date goes in front of that label, and of no other attribution's. The story
     * the soundtrack's own helper was handed on the way in dates its label once, and a story that
     * holds no time, no attribution, the switch off and a pause all keep the label as it was.
     */
    @Test
    public void theDateGoesInFrontOfASilentReelsSoundLabel() {
        String silent = "Reel has no sound";
        long threeWeeks = NOW / 1000 - 21L * 24 * 60 * 60;
        assertEquals("3 weeks ago" + ReelDeclutter.DOT + silent,
                ReelDeclutter.soundLabel(silent, SONG, threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        assertEquals("Oct 12" + ReelDeclutter.DOT + silent,
                ReelDeclutter.soundLabel(silent, SONG, 1791817200L, NOW, ReelDateStyle.DATE, Locale.US, UTC));
        assertSame("another attribution's label", "Spokane, Washington",
                ReelDeclutter.soundLabel("Spokane, Washington", LOCATION, threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));
        assertSame("an attribution whose type can't be read", silent,
                ReelDeclutter.soundLabel(silent, null, threeWeeks, NOW, ReelDateStyle.AGO, Locale.US, UTC));

        long posted = System.currentTimeMillis() / 1000 - 21L * 24 * 60 * 60;
        TreeJNI story = new TreeJNI().with("creation_time", posted);
        TypedFeedUnit sound = chip(SONG);
        assertSame("off by default, the label stays", silent, ReelDeclutter.soundLabelText(silent, sound, story));
        assertNull(line(ReelDeclutter.DATE_ROUTE));
        Settings.SHOW_REEL_POST_DATE.save(true);
        assertEquals("3 weeks ago" + ReelDeclutter.DOT + silent, ReelDeclutter.soundLabelText(silent, sound, story));
        assertTrue(line(ReelDeclutter.DATE_ROUTE), line(ReelDeclutter.DATE_ROUTE).contains(ReelDeclutter.DATE_ON_SOUND));
        assertSame("a location's label", "Spokane", ReelDeclutter.soundLabelText("Spokane", chip(LOCATION), story));
        assertSame("no attribution", silent, ReelDeclutter.soundLabelText(silent, null, story));
        assertSame("a story with no time", silent, ReelDeclutter.soundLabelText(silent, sound, new TreeJNI()));
        assertSame("no story", silent, ReelDeclutter.soundLabelText(silent, sound, null));
        assertNull("no label stays no label", ReelDeclutter.soundLabelText(null, sound, story));

        ReelDeclutter.soundStory(story);
        assertEquals("the kept story", "3 weeks ago" + ReelDeclutter.DOT + silent, ReelDeclutter.soundTickerText(silent, sound));
        assertSame("kept for one label only", silent, ReelDeclutter.soundTickerText(silent, sound));
        ReelDeclutter.soundStory(null);
        assertSame("nothing kept", silent, ReelDeclutter.soundTickerText(silent, sound));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("dated while paused", silent, ReelDeclutter.soundLabelText(silent, sound, story));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertSame("dated before the settings were ready", silent, ReelDeclutter.soundLabelText(silent, sound, story)));
    }

    /**
     * A video author's Subscribe pill (#291) goes only with the switch on, from the viewer's row and
     * from a shared row's slot. A Follow pill stays, a slot takes the builder's note once, and the
     * pill comes back paused, before the settings are ready and when the switch can't be read.
     */
    @Test
    public void theSubscribePillGoesOnlyWithTheSwitchOn() {
        assertFalse(Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.defaultValue);
        assertFalse("asked as each row is built, so no restart", Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.rebootApp);
        Object slot = new Object();
        assertTrue(ReelDeclutter.showAuthorPill(true, true));
        ReelDeclutter.noteAuthorPill(true);
        assertSame(slot, ReelDeclutter.authorPillSlot(slot));
        assertEquals("the row's own Subscribe with the switch off", 1, ReelDeclutter.authorPillAnswer(true));
        assertEquals("the row's own Follow with the switch off", 0, ReelDeclutter.authorPillAnswer(false));

        Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.save(true);
        assertEquals("the row kept its own Subscribe", -1, ReelDeclutter.authorPillAnswer(true));
        assertEquals("the row lost its own Follow", 0, ReelDeclutter.authorPillAnswer(false));
        assertFalse("the row built the Subscribe pill", ReelDeclutter.showAuthorPill(true, true));
        assertTrue("the row lost its Follow pill", ReelDeclutter.showAuthorPill(false, true));
        assertFalse("a row with no pill got one", ReelDeclutter.showAuthorPill(false, false));
        assertFalse(ReelDeclutter.showAuthorPill(true, false));
        ReelDeclutter.noteAuthorPill(true);
        assertNull("the slot kept the Subscribe pill", ReelDeclutter.authorPillSlot(slot));
        assertSame("the note outlived its slot", slot, ReelDeclutter.authorPillSlot(slot));
        ReelDeclutter.noteAuthorPill(false);
        assertSame("the slot lost its Follow pill", slot, ReelDeclutter.authorPillSlot(slot));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("the pill went while paused", ReelDeclutter.showAuthorPill(true, true));
        assertEquals("the row's own pill went while paused", 1, ReelDeclutter.authorPillAnswer(true));
        ReelDeclutter.noteAuthorPill(true);
        assertSame("the slot emptied while paused", slot, ReelDeclutter.authorPillSlot(slot));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertTrue("the pill went before the settings were ready", ReelDeclutter.showAuthorPill(true, true)));
        SettingReadsForTests.breakReads(Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON);
        try {
            assertTrue("a switch that can't be read hid the pill", ReelDeclutter.showAuthorPill(true, true));
            ReelDeclutter.noteAuthorPill(true);
            assertSame("a switch that can't be read emptied the slot", slot, ReelDeclutter.authorPillSlot(slot));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON);
        }
        Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.save(false);
        assertTrue("turning the switch off didn't bring the pill back", ReelDeclutter.showAuthorPill(true, true));
    }

    /**
     * The fan-subscription pill some Pages get always says Subscribe, so its slot empties with the
     * switch on, and with no note from a builder. It comes back with the switch off, paused, and
     * when the switch can't be read.
     */
    @Test
    public void theFanSubscribePillGoesWithTheSwitchOn() {
        Object slot = new Object();
        assertSame("the fan pill went with the switch off", slot, ReelDeclutter.fanPillSlot(slot));
        Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.save(true);
        assertNull("the slot kept the fan pill", ReelDeclutter.fanPillSlot(slot));
        ReelDeclutter.noteAuthorPill(false);
        assertNull("a Follow note from the shared builder kept the fan pill", ReelDeclutter.fanPillSlot(slot));
        assertSame("the fan slot took the shared builder's note", slot, ReelDeclutter.authorPillSlot(slot));
        assertEquals(ReelDeclutter.SUBSCRIBE_ROUTE + ": 4 lists, 4 items, 2 removed. Last reason: " + ReelDeclutter.SUBSCRIBE
                + ". Removed: " + ReelDeclutter.SUBSCRIBE + " 2. Kinds: " + ReelDeclutter.SUBSCRIBE + " 3, "
                + ReelDeclutter.FOLLOW + " 1", line(ReelDeclutter.SUBSCRIBE_ROUTE));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("the fan pill went while paused", slot, ReelDeclutter.fanPillSlot(slot));
        PauseForTests.resume();
        SettingReadsForTests.breakReads(Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON);
        try {
            assertSame("a switch that can't be read emptied the fan slot", slot, ReelDeclutter.fanPillSlot(slot));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON);
        }
    }

    /** The report counts each pill under its kind and the Subscribe pills it took away. */
    @Test
    public void theReportCountsBothPillsAndTheSubscribeOnesTaken() {
        Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON.save(true);
        assertTrue(ReelDeclutter.showAuthorPill(false, true));
        assertFalse(ReelDeclutter.showAuthorPill(true, true));
        assertEquals(ReelDeclutter.SUBSCRIBE_ROUTE + ": 2 lists, 2 items, 1 removed. Last reason: " + ReelDeclutter.SUBSCRIBE
                + ". Removed: " + ReelDeclutter.SUBSCRIBE + " 1. Kinds: " + ReelDeclutter.FOLLOW + " 1, "
                + ReelDeclutter.SUBSCRIBE + " 1", line(ReelDeclutter.SUBSCRIBE_ROUTE));
    }

    /** A whole reel switch that can't be read keeps Facebook's clip and end, and the report names the hook. */
    @Test
    public void aFeedReelSwitchThatCantBeReadKeepsTheClip() {
        SettingReadsForTests.breakReads(Settings.PLAY_FEED_REELS_WHOLE);
        try {
            assertTrue(ReelDeclutter.allowsPreviewClip(true));
            assertFalse(ReelDeclutter.allowsPreviewClip(false));
            assertEquals(1000, ReelDeclutter.previewClipEnd(1000));
        } finally {
            SettingReadsForTests.mend(Settings.PLAY_FEED_REELS_WHOLE);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.PREVIEW_CLIP + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /** A slow connection message switch that can't be read shows the message, and the report names the hook. */
    @Test
    public void aSlowConnectionSwitchThatCantBeReadShowsTheMessage() {
        SettingReadsForTests.breakReads(Settings.HIDE_SLOW_CONNECTION_MESSAGE);
        try {
            assertFalse(ReelDeclutter.hideSlowConnectionMessage());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_SLOW_CONNECTION_MESSAGE);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.SLOW_MESSAGE + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /** An audio line switch that can't be read keeps Facebook's list, and the report names the hook. */
    @Test
    public void anAudioLineSwitchThatCantBeReadKeepsFacebooksList() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_AUDIO_LINE);
        try {
            assertNull(ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(SONG))));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_AUDIO_LINE);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working 'reel chips' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /** A list that throws while it's read is kept, and the report names the hook that threw. */
    @Test
    public void aListThatThrowsIsKeptAndReported() {
        List<Object> broken = new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new IllegalStateException("released");
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertNull(ReelDeclutter.filterChips(broken));
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working 'reel chips' hook (it threw java.lang.IllegalStateException)"));
    }

    /** The report counts every list and chip type seen, and each chip taken out under its type. */
    @Test
    public void theReportCountsEachChipTypeSeenAndRemoved() {
        ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(SONG)));
        ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(STARS), new TypedFeedUnit.Unreadable()));
        assertEquals(ReelDeclutter.CHIPS_ROUTE + ": 2 lists, 5 items, 3 removed. Last reason: " + STARS
                + ". Removed: " + REMIX + " 2, " + STARS + " 1. Kinds: " + REMIX + " 2, " + STARS + " 1, " + SONG
                + " 1, " + ReelDeclutter.UNREADABLE + " 1", line(ReelDeclutter.CHIPS_ROUTE));
        assertTrue(String.join("\n", HookStatus.report()),
                HookStatus.report().contains(FamilyNames.REEL_DECLUTTER + ": invoked 2, 0 found, 0 missing"));
    }

    /**
     * Facebook's Follow check answers no while the switch is on, so the author row is built with no
     * Follow button, on the Reels tab as anywhere else. The report counts the check under its kind.
     */
    @Test
    public void theFollowCheckAnswersNoWhileTheSwitchIsOn() {
        assertTrue(ReelDeclutter.hideFollowButton());
        assertEquals(ReelDeclutter.FOLLOW_ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: " + ReelDeclutter.FOLLOW
                + ". Removed: " + ReelDeclutter.FOLLOW + " 1. Kinds: " + ReelDeclutter.FOLLOW + " 1",
                line(ReelDeclutter.FOLLOW_ROUTE));
        assertTrue(String.join("\n", HookStatus.report()),
                HookStatus.report().contains(FamilyNames.REEL_DECLUTTER + ": invoked 1, 0 found, 0 missing"));
    }

    /** The mutation control: off, Facebook's own check runs, and only the asking is counted. */
    @Test
    public void switchedOffFacebooksFollowCheckRuns() {
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        assertFalse(ReelDeclutter.hideFollowButton());
        assertEquals(ReelDeclutter.FOLLOW_ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: " + ReelDeclutter.FOLLOW + " 1",
                line(ReelDeclutter.FOLLOW_ROUTE));
    }

    /**
     * One switch runs both of the row's hooks: the Follow check, and the getter that removes the
     * Following button an author you already follow gets. Each is counted under its own kind, so a
     * report says which of them Facebook asked.
     */
    @Test
    public void bothFollowButtonsGoWhileTheSwitchIsOn() {
        assertTrue(ReelDeclutter.hideFollowButton());
        assertTrue(ReelDeclutter.hideFollowingButton());
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        assertFalse(ReelDeclutter.hideFollowButton());
        assertFalse(ReelDeclutter.hideFollowingButton());
        assertEquals(ReelDeclutter.FOLLOW_ROUTE + ": 4 lists, 4 items, 2 removed. Last reason: " + ReelDeclutter.FOLLOWING
                + ". Removed: " + ReelDeclutter.FOLLOW + " 1, " + ReelDeclutter.FOLLOWING + " 1. Kinds: "
                + ReelDeclutter.FOLLOW + " 2, " + ReelDeclutter.FOLLOWING + " 2", line(ReelDeclutter.FOLLOW_ROUTE));
    }

    /**
     * A Follow switch that can't be read leaves both of Facebook's answers alone, and the report
     * names each hook that threw. The read fails after the call is counted, which stands in for
     * anything that can throw there.
     */
    @Test
    public void aFollowSwitchThatCantBeReadLeavesFacebooksAnswers() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_FOLLOW_BUTTON);
        try {
            assertFalse(ReelDeclutter.hideFollowButton());
            assertFalse(ReelDeclutter.hideFollowingButton());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_FOLLOW_BUTTON);
        }
        String threw = " hook (it threw " + NullPointerException.class.getName() + ")";
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.FOLLOW + "'" + threw,
                        "a working '" + ReelDeclutter.FOLLOWING + "'" + threw),
                HookStatus.missing(FamilyNames.REEL_DECLUTTER));
        assertTrue("the Follow hook didn't come back once its switch could be read", ReelDeclutter.hideFollowButton());
    }

    /** The search pill switch starts off, builds the pill while off, and answers the empty component while on. */
    @Test
    public void theSearchPillIsBuiltUntilItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_SEARCH_PILL.defaultValue);
        assertFalse(ReelDeclutter.hideSearchPill());
        Settings.HIDE_REEL_SEARCH_PILL.save(true);
        try {
            assertTrue(ReelDeclutter.hideSearchPill());
        } finally {
            Settings.HIDE_REEL_SEARCH_PILL.resetToDefault();
        }
        assertEquals(ReelDeclutter.SEARCH_ROUTE + ": 2 lists, 2 items, 1 removed. Last reason: " + ReelDeclutter.SEARCH_PILL
                + ". Removed: " + ReelDeclutter.SEARCH_PILL + " 1. Kinds: " + ReelDeclutter.SEARCH_PILL + " 2",
                line(ReelDeclutter.SEARCH_ROUTE));
    }

    /**
     * The same switch takes the prompt away from over a reel's comments (#197): handed back while
     * off, null while on, and a sheet with no prompt stays without one and isn't counted.
     */
    @Test
    public void theCommentSearchPromptGoesWithTheSearchPillSwitch() {
        Object prompt = new Object();
        assertSame(prompt, ReelDeclutter.commentSearchPrompt(prompt));
        Settings.HIDE_REEL_SEARCH_PILL.save(true);
        try {
            assertNull(ReelDeclutter.commentSearchPrompt(prompt));
            assertNull(ReelDeclutter.commentSearchPrompt(null));
        } finally {
            Settings.HIDE_REEL_SEARCH_PILL.resetToDefault();
        }
        assertSame("the prompt didn't come back once the switch was off", prompt,
                ReelDeclutter.commentSearchPrompt(prompt));
        assertEquals(ReelDeclutter.SEARCH_ROUTE + ": 3 lists, 3 items, 1 removed. Last reason: "
                        + ReelDeclutter.COMMENT_SEARCH_PILL + ". Removed: " + ReelDeclutter.COMMENT_SEARCH_PILL
                        + " 1. Kinds: " + ReelDeclutter.COMMENT_SEARCH_PILL + " 3",
                line(ReelDeclutter.SEARCH_ROUTE));
    }

    /**
     * And the search bar over a reel opened from a profile, with its send button (#201): each part
     * comes back while off, paused and before the settings are ready, null while on, and a part
     * Facebook didn't build stays missing and isn't counted.
     */
    @Test
    public void theSearchBarGoesWithTheSearchPillSwitch() {
        Object bar = new Object();
        Object send = new Object();
        assertSame(bar, ReelDeclutter.searchBarPart(bar));
        Settings.HIDE_REEL_SEARCH_PILL.save(true);
        assertNull(ReelDeclutter.searchBarPart(bar));
        assertNull(ReelDeclutter.searchBarPart(send));
        assertNull(ReelDeclutter.searchBarPart(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("the search bar went while paused", bar, ReelDeclutter.searchBarPart(bar));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame("the send button went before the settings were ready",
                send, ReelDeclutter.searchBarPart(send)));
        Settings.HIDE_REEL_SEARCH_PILL.save(false);
        assertSame("the search bar didn't come back once the switch was off", bar, ReelDeclutter.searchBarPart(bar));
        assertEquals(ReelDeclutter.SEARCH_ROUTE + ": 6 lists, 6 items, 2 removed. Last reason: "
                        + ReelDeclutter.SEARCH_BAR + ". Removed: " + ReelDeclutter.SEARCH_BAR
                        + " 2. Kinds: " + ReelDeclutter.SEARCH_BAR + " 6",
                line(ReelDeclutter.SEARCH_ROUTE));
    }

    /** A search pill switch that can't be read keeps the search bar, and the report names the hook. */
    @Test
    public void aSearchBarSwitchThatCantBeReadKeepsTheBar() {
        Object bar = new Object();
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_SEARCH_PILL);
        try {
            assertSame(bar, ReelDeclutter.searchBarPart(bar));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_SEARCH_PILL);
        }
        assertTrue(HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString(), HookStatus.missing(FamilyNames.REEL_DECLUTTER)
                .contains("a working '" + ReelDeclutter.SEARCH_BAR + "' hook (it threw " + NullPointerException.class.getName() + ")"));
    }

    /**
     * The sidebar counts (#180): the switch starts off, so every button keeps its text. On, a text
     * holding a number becomes one zero-width space, which keeps the text row and so the icons'
     * places, while a word, a missing text and an empty one stay as they came. Off again, the
     * numbers are back.
     */
    @Test
    public void theReelCountsStayUntilTheirSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_COUNTS.defaultValue);
        assertEquals("1.2K", ReelDeclutter.countText("1.2K"));

        Settings.HIDE_REEL_COUNTS.save(true);
        String hidden = ReelDeclutter.countText("1.2K");
        assertEquals(ReelDeclutter.NO_COUNT, hidden);
        assertEquals("the hidden count isn't one character", 1, hidden.length());
        assertEquals("the hidden count isn't a zero-width space", 0x200B, hidden.charAt(0));
        assertEquals(ReelDeclutter.NO_COUNT, ReelDeclutter.countText("0"));
        assertEquals(ReelDeclutter.NO_COUNT, ReelDeclutter.countText("12 M"));
        // A count in Eastern Arabic digits, as Arabic shows them.
        assertEquals(ReelDeclutter.NO_COUNT, ReelDeclutter.countText(String.valueOf((char) 0x0661) + (char) 0x0662));
        assertEquals("a word lost its text", "Share", ReelDeclutter.countText("Share"));
        assertEquals("Like", ReelDeclutter.countText("Like"));
        assertEquals("", ReelDeclutter.countText(""));
        assertNull("a missing text got one", ReelDeclutter.countText(null));
        assertEquals(ReelDeclutter.COUNTS_ROUTE + ": 4 lists, 4 items, 4 removed. Last reason: " + ReelDeclutter.COUNT
                + ". Removed: " + ReelDeclutter.COUNT + " 4. Kinds: " + ReelDeclutter.COUNT + " 4",
                line(ReelDeclutter.COUNTS_ROUTE));

        Settings.HIDE_REEL_COUNTS.save(false);
        assertEquals("turning the switch off didn't bring the count back", "1.2K", ReelDeclutter.countText("1.2K"));
    }

    /**
     * Short counts on reels (#721): a whole number Facebook writes, grouped or not, reads 43.8K, or
     * 43K with the decimal dropped, which also cuts the decimal off a count Facebook shortened
     * itself. Words, small counts and odd texts stay, and Hide counts on reels wins.
     */
    @Test
    public void aReelsWholeNumbersReadShortWithTheSwitch() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            assertEquals("43,878", ReelDeclutter.countText("43,878"));
            Settings.SHORT_REEL_COUNTS.save(true);
            assertEquals("43.8K", ReelDeclutter.countText("43,878"));
            assertEquals("43.8K", ReelDeclutter.countText("43878"));
            assertEquals("a German grouping", "43.8K", ReelDeclutter.countText("43.878"));
            assertEquals("a narrow space grouping", "1.2M", ReelDeclutter.countText("1\u202F234\u202F567"));
            assertEquals("Eastern Arabic digits", "43.8K", ReelDeclutter.countText("\u0664\u0663\u0668\u0667\u0668"));
            assertEquals("Facebook's own short count changed", "43.8K", ReelDeclutter.countText("43.8K"));
            assertEquals("a small count changed", "999", ReelDeclutter.countText("999"));
            assertEquals("a word changed", "Share", ReelDeclutter.countText("Share"));
            assertEquals("not a grouping", "4,38", ReelDeclutter.countText("4,38"));
            assertNull(ReelDeclutter.countText(null));

            Settings.SHORT_REEL_COUNTS_WHOLE.save(true);
            assertEquals("43K", ReelDeclutter.countText("43,878"));
            assertEquals("Facebook's decimal kept", "43K", ReelDeclutter.countText("43.8K"));
            assertEquals("Facebook's spaced decimal kept", "43 K", ReelDeclutter.countText("43,8 K"));
            assertEquals("a count with no decimal changed", "43K", ReelDeclutter.countText("43K"));

            Settings.HIDE_REEL_COUNTS.save(true);
            assertEquals("Hide counts on reels didn't win", ReelDeclutter.NO_COUNT, ReelDeclutter.countText("43,878"));
            Settings.HIDE_REEL_COUNTS.save(false);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, the count was shortened", "43,878", ReelDeclutter.countText("43,878"));
            PauseForTests.resume();
            Settings.SHORT_REEL_COUNTS.save(false);
            assertEquals("the decimal switch alone shortened it", "43,878", ReelDeclutter.countText("43,878"));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    public void pausedOrNotReadyTheReelCountsStay() {
        Settings.HIDE_REEL_COUNTS.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertEquals(why + " hid a reel count", "345", ReelDeclutter.countText("345"));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertEquals("345", ReelDeclutter.countText("345")));
        assertEquals("the count didn't go again after the pause", ReelDeclutter.NO_COUNT, ReelDeclutter.countText("345"));
    }

    /** A counts switch that can't be read leaves the text, and the report names the hook that threw. */
    @Test
    public void aCountsSwitchThatCantBeReadLeavesTheText() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_COUNTS);
        try {
            assertEquals("27", ReelDeclutter.countText("27"));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_COUNTS);
        }
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.COUNT + "' hook (it threw "
                + NullPointerException.class.getName() + ")"), HookStatus.missing(FamilyNames.REEL_DECLUTTER));
    }

    /** Stands in for Facebook's icon enum: the sidebar walks one constant per button. */
    private enum SidebarIcon { LIKE, COMMENT, RESHARE, SHARE, BOOKMARK, APP_WHATSAPP, APP_WHATSAPP_BUSINESS,
        APP_WHATSAPP_STATUS, DOWNLOAD, MORE }

    /** Not an enum, though its text is Save's name. */
    private static final String SAVE_AS_TEXT = "BOOKMARK";

    /**
     * The sidebar's Save button (#190): the switch starts off, so every button is built. On, only
     * the BOOKMARK constant is skipped. Like, Comment, Share, a missing type and a string that only
     * spells Save's name are built as before. Off again, Save is back.
     */
    @Test
    public void onlySaveIsSkippedAndOnlyWhileItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_SAVE_BUTTON.defaultValue);
        assertFalse("Save went with its switch off", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));

        Settings.HIDE_REEL_SAVE_BUTTON.save(true);
        assertTrue("Save was built", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
        assertFalse("Like went", ReelDeclutter.hideSidebarButton(SidebarIcon.LIKE));
        assertFalse("Comment went", ReelDeclutter.hideSidebarButton(SidebarIcon.COMMENT));
        assertFalse("Share went", ReelDeclutter.hideSidebarButton(SidebarIcon.SHARE));
        assertFalse("WhatsApp went with Save", ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        assertFalse("a missing type was skipped", ReelDeclutter.hideSidebarButton(null));
        assertFalse("a string was taken for the enum", ReelDeclutter.hideSidebarButton(SAVE_AS_TEXT));
        assertTrue(ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
        assertEquals(ReelDeclutter.SIDEBAR_ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + ReelDeclutter.SAVE_BUTTON
                + ". Removed: " + ReelDeclutter.SAVE_BUTTON + " 2. Kinds: " + ReelDeclutter.SAVE_BUTTON + " 2",
                line(ReelDeclutter.SIDEBAR_ROUTE));

        Settings.HIDE_REEL_SAVE_BUTTON.save(false);
        assertFalse("turning the switch off didn't bring Save back", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
    }

    @Test
    public void onlyTheDirectWhatsAppTypeIsSkippedByItsSwitch() {
        assertFalse(Settings.HIDE_REEL_WHATSAPP_BUTTON.defaultValue);
        assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        Settings.HIDE_REEL_WHATSAPP_BUTTON.save(true);
        for (SidebarIcon icon : SidebarIcon.values()) {
            assertEquals(icon.name(), icon == SidebarIcon.APP_WHATSAPP, ReelDeclutter.hideSidebarButton(icon));
        }
        assertFalse(ReelDeclutter.hideSidebarButton("APP_WHATSAPP"));
        assertFalse(ReelDeclutter.hideSidebarButton(null));
        assertEquals(ReelDeclutter.SIDEBAR_ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: " + ReelDeclutter.WHATSAPP_BUTTON
                + ". Removed: " + ReelDeclutter.WHATSAPP_BUTTON + " 1. Kinds: " + ReelDeclutter.WHATSAPP_BUTTON + " 1",
                line(ReelDeclutter.SIDEBAR_ROUTE));
        Settings.HIDE_REEL_WHATSAPP_BUTTON.save(false);
        assertFalse("off did not restore the direct button", ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        Settings.HIDE_REEL_SAVE_BUTTON.save(true);
        assertFalse("Save's switch hid WhatsApp", ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
    }

    @Test
    public void pausedOrNotReadyWhatsAppIsBuilt() {
        Settings.HIDE_REEL_WHATSAPP_BUTTON.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertFalse(why + " skipped WhatsApp", ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP)));
        assertTrue(ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
    }

    @Test
    public void anUnreadableWhatsAppSwitchBuildsTheButtonAndNamesItsOwnHook() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_WHATSAPP_BUTTON);
        try {
            assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_WHATSAPP_BUTTON);
        }
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.WHATSAPP_BUTTON + "' hook (it threw "
                + NullPointerException.class.getName() + ")"), HookStatus.missing(FamilyNames.REEL_DECLUTTER));
    }

    @Test
    public void likeCommentRepostAndShareEachHaveTheirOwnSwitch() {
        // Repost is the icon enum's RESHARE, the constant 587's list builder puts in ahead of Share (#450).
        BooleanSetting[] switches = {Settings.HIDE_REEL_LIKE_BUTTON, Settings.HIDE_REEL_COMMENT_BUTTON,
                Settings.HIDE_REEL_REPOST_BUTTON, Settings.HIDE_REEL_SHARE_BUTTON};
        SidebarIcon[] icons = {SidebarIcon.LIKE, SidebarIcon.COMMENT, SidebarIcon.RESHARE, SidebarIcon.SHARE};
        String[] buttons = {ReelDeclutter.LIKE_BUTTON, ReelDeclutter.COMMENT_BUTTON, ReelDeclutter.REPOST_BUTTON,
                ReelDeclutter.SHARE_BUTTON};
        for (int i = 0; i < switches.length; i++) {
            assertFalse(switches[i].key, switches[i].defaultValue);
            assertFalse(switches[i].key, ReelDeclutter.hideSidebarButton(icons[i]));
            switches[i].save(true);
            for (SidebarIcon icon : SidebarIcon.values()) {
                assertEquals(switches[i].key + " " + icon, icon == icons[i], ReelDeclutter.hideSidebarButton(icon));
            }
            assertFalse("a string was taken for the enum", ReelDeclutter.hideSidebarButton(icons[i].name()));
            assertTrue(line(ReelDeclutter.SIDEBAR_ROUTE), line(ReelDeclutter.SIDEBAR_ROUTE).contains("Last reason: " + buttons[i]));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse("paused skipped " + icons[i], ReelDeclutter.hideSidebarButton(icons[i]));
            PauseForTests.resume();
            switches[i].save(false);
            assertFalse("off did not bring " + icons[i] + " back", ReelDeclutter.hideSidebarButton(icons[i]));
        }
    }

    @Test
    public void anUnreadableLikeSwitchBuildsTheButtonAndNamesItsOwnHook() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_LIKE_BUTTON);
        try {
            assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.LIKE));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_LIKE_BUTTON);
        }
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.LIKE_BUTTON + "' hook (it threw "
                + NullPointerException.class.getName() + ")"), HookStatus.missing(FamilyNames.REEL_DECLUTTER));
    }

    @Test
    public void pausedOrNotReadySaveIsBuilt() {
        Settings.HIDE_REEL_SAVE_BUTTON.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertFalse(why + " skipped Save", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK)));
        assertTrue("Save wasn't skipped again after the pause", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
    }

    /** A Save switch that can't be read builds the button, and the report names the hook that threw. */
    @Test
    public void aSaveSwitchThatCantBeReadBuildsTheButton() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_SAVE_BUTTON);
        try {
            assertFalse(ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_SAVE_BUTTON);
        }
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.SAVE_BUTTON + "' hook (it threw "
                + NullPointerException.class.getName() + ")"), HookStatus.missing(FamilyNames.REEL_DECLUTTER));
    }

    /** The Save switch answers for nothing else, and the other switches don't skip Save. */
    @Test
    public void theSaveSwitchRunsOnlyItsOwnHook() {
        Settings.HIDE_REEL_COUNTS.save(true);
        assertFalse("the other switches skipped Save", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        Settings.HIDE_REEL_COUNTS.save(false);
        Settings.HIDE_REEL_SAVE_BUTTON.save(true);
        assertFalse("the Save switch hid the Follow button", ReelDeclutter.hideFollowButton());
        assertFalse("the Save switch skipped a footer query", ReelDeclutter.skipHotComment());
        assertFalse("the Save switch hid the search pill", ReelDeclutter.hideSearchPill());
        assertEquals("the Save switch hid a count", "9", ReelDeclutter.countText("9"));
        assertTrue("the Save switch hid the speaker", ReelDeclutter.showsSoundButton(true));
        assertTrue(ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
    }

    /**
     * The speaker button (#190): the switch starts off, so Facebook's answer stands. On, a yes
     * becomes no and is counted, and a no stays no without being counted. Off again, the speaker is
     * back.
     */
    @Test
    public void theSpeakerGoesOnlyWhileItsSwitchIsOn() {
        assertFalse(Settings.HIDE_REEL_SOUND_BUTTON.defaultValue);
        assertTrue("the speaker went with its switch off", ReelDeclutter.showsSoundButton(true));
        assertFalse("a reel Facebook builds without the speaker got one", ReelDeclutter.showsSoundButton(false));

        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        assertFalse("the speaker was built", ReelDeclutter.showsSoundButton(true));
        assertFalse("a reel Facebook builds without the speaker got one", ReelDeclutter.showsSoundButton(false));
        assertFalse(ReelDeclutter.showsSoundButton(true));
        assertEquals(ReelDeclutter.SIDEBAR_ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + ReelDeclutter.SOUND_BUTTON
                + ". Removed: " + ReelDeclutter.SOUND_BUTTON + " 2. Kinds: " + ReelDeclutter.SOUND_BUTTON + " 2",
                line(ReelDeclutter.SIDEBAR_ROUTE));

        Settings.HIDE_REEL_SOUND_BUTTON.save(false);
        assertTrue("turning the switch off didn't bring the speaker back", ReelDeclutter.showsSoundButton(true));
    }

    /**
     * The footer's speaker (#190): what Facebook built comes back with the switch off and becomes
     * null with it on, counted like the controls' speaker. A footer that built nothing stays null
     * and isn't counted.
     */
    @Test
    public void theFootersSpeakerGoesOnlyWhileItsSwitchIsOn() {
        Object button = new Object();
        assertSame("the footer's speaker went with its switch off", button, ReelDeclutter.soundButton(button));
        assertNull(ReelDeclutter.soundButton(null));

        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        assertNull("the footer's speaker was built", ReelDeclutter.soundButton(button));
        assertNull("a footer without the speaker got one", ReelDeclutter.soundButton(null));
        assertEquals(ReelDeclutter.SIDEBAR_ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: " + ReelDeclutter.SOUND_BUTTON
                + ". Removed: " + ReelDeclutter.SOUND_BUTTON + " 1. Kinds: " + ReelDeclutter.SOUND_BUTTON + " 1",
                line(ReelDeclutter.SIDEBAR_ROUTE));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("the footer's speaker went while paused", button, ReelDeclutter.soundButton(button));
        PauseForTests.resume();
        Settings.HIDE_REEL_SOUND_BUTTON.save(false);
        assertSame("turning the switch off didn't bring the footer's speaker back", button, ReelDeclutter.soundButton(button));
    }

    /**
     * Move the speaker above the three dots (#331): off, each place keeps Facebook's answer. On, a reel
     * marked by its builder has its speaker built by the side column and dropped everywhere else, and
     * the builder is told to build it only while the side column asks.
     */
    @Test
    public void aMarkedReelsSpeakerGoesToItsSideColumnOnlyWhileTheSwitchIsOn() {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        assertFalse(Settings.REEL_SPEAKER_ABOVE_MENU.defaultValue);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);
        assertNull("off, the side column got a speaker", ReelDeclutter.cornerForSide(reel));
        assertSame("off, the corner lost its speaker", button, ReelDeclutter.speakerStays(button, reel));
        assertFalse("off, the side column's layout changed", ReelDeclutter.speakerLayout(false));
        assertTrue(ReelDeclutter.speakerLayout(true));
        assertTrue("off, the builder took the controls' speaker", ReelDeclutter.footerLeavesSpeaker(true));

        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        assertTrue("the side column kept the layout with no buttons list", ReelDeclutter.speakerLayout(false));
        ReelDeclutter.sideColumnComing(reel);
        assertSame("a mark alone took the corner's speaker", button, ReelDeclutter.speakerStays(button, reel));
        ReelDeclutter.rememberCorner(reel, corner);
        assertNull("the corner kept a second speaker", ReelDeclutter.speakerStays(button, reel));
        assertNull("nothing built became something", ReelDeclutter.speakerStays(null, reel));

        assertTrue("the builder was told before the side column asked", ReelDeclutter.footerLeavesSpeaker(true));
        assertSame(corner, ReelDeclutter.cornerForSide(reel));
        assertFalse("the builder left the side column's speaker to the controls", ReelDeclutter.footerLeavesSpeaker(true));
        assertFalse(ReelDeclutter.footerLeavesSpeaker(false));
        assertSame(button, ReelDeclutter.sideSpeaker(button));
        assertTrue("the builder went on building it after the side column", ReelDeclutter.footerLeavesSpeaker(true));
        assertTrue(HookStatus.report().toString(),
                HookStatus.report().toString().contains("Counted: " + ReelDeclutter.SPEAKER_MOVED + " 1"));

        Settings.REEL_SPEAKER_ABOVE_MENU.save(false);
        assertSame("turning the switch off didn't hand the speaker back", button, ReelDeclutter.speakerStays(button, reel));
        assertNull(ReelDeclutter.cornerForSide(reel));
    }

    /** A reel no side column can take the speaker for, or a builder that hasn't got to the corner, keeps Facebook's. */
    @Test
    public void aReelWithoutAMarkAndACornerKeepsItsSpeaker() {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        ReelDeclutter.rememberCorner(reel, corner);
        assertSame("a corner alone took the speaker", button, ReelDeclutter.speakerStays(button, reel));
        assertNull("a corner alone put one in the side column", ReelDeclutter.cornerForSide(reel));
        ReelDeclutter.sideColumnComing(reel);
        assertNull("a mark alone put one in the side column", ReelDeclutter.cornerForSide(reel));

        // Built again, the reel waits for the new corner.
        ReelDeclutter.rememberCorner(reel, corner);
        assertNotNull(ReelDeclutter.cornerForSide(reel));
        ReelDeclutter.sideSpeaker(null);
        ReelDeclutter.sideColumnComing(reel);
        assertSame("the old corner stood in for the new one", button, ReelDeclutter.speakerStays(button, reel));

        assertNull(ReelDeclutter.cornerForSide(null));
        assertSame(button, ReelDeclutter.speakerStays(button, null));
        ReelDeclutter.sideColumnComing(null);
        ReelDeclutter.rememberCorner(null, corner);
    }

    /**
     * Clean mode going off builds the reel more than once, and layouts can run side by side. One drawing
     * while another build is between its side column and its corner keeps the speaker in the side column.
     */
    @Test
    public void aReelBuiltAgainOnAnotherThreadKeepsItsSpeakerInTheSideColumn() throws Exception {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);

        Object newer = new Object();
        ReelDeclutter.sideColumnComing(reel);
        Object[] drawn = drawnOnAnotherThread(reel, button);
        assertSame("the side column lost its speaker while the reel was built again", corner, drawn[0]);
        assertNull("the corner took the speaker back while the reel was built again", drawn[1]);

        ReelDeclutter.rememberCorner(reel, newer);
        drawn = drawnOnAnotherThread(reel, button);
        assertSame("the new corner wasn't the one asked", newer, drawn[0]);
        assertNull(drawn[1]);

        // A build that ends with no corner of its own keeps Facebook's speaker, on every thread.
        ReelDeclutter.sideColumnComing(reel);
        assertSame("an old corner took the speaker of a reel built without one", button, ReelDeclutter.speakerStays(button, reel));
        assertNull(ReelDeclutter.cornerForSide(reel));
        drawn = drawnOnAnotherThread(reel, button);
        assertNull(drawn[0]);
        assertSame(button, drawn[1]);
    }

    /** What the side column and the corner get on a thread that isn't building the reel. */
    private static Object[] drawnOnAnotherThread(Object reel, Object button) throws InterruptedException {
        Object[] drawn = new Object[2];
        Thread layout = new Thread(() -> {
            drawn[0] = ReelDeclutter.cornerForSide(reel);
            ReelDeclutter.sideSpeaker(null);
            drawn[1] = ReelDeclutter.speakerStays(button, reel);
        });
        layout.start();
        layout.join();
        return drawn;
    }

    /** Facebook drops a layout a newer one overtook, and its corner with it. The one on screen still answers. */
    @Test
    public void aDroppedLayoutsCornerDoesntTakeTheSpeakerWithIt() throws Exception {
        Object reel = new Object();
        Object onScreen = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, onScreen);
        WeakReference<Object> dropped = droppedCorner(reel);
        for (int i = 0; i < 100 && dropped.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull("the dropped corner is still held", dropped.get());
        assertNull("the corner took the speaker back", ReelDeclutter.speakerStays(button, reel));
        assertSame(onScreen, ReelDeclutter.cornerForSide(reel));
        ReelDeclutter.sideSpeaker(null);
    }

    private static WeakReference<Object> droppedCorner(Object reel) {
        Object corner = new Object();
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);
        return new WeakReference<>(corner);
    }

    /** A reel being watched is built again as others load, so its mark is never the oldest. */
    @Test
    public void aReelBuiltAgainKeepsItsMarkPastTheBound() {
        Object watched = new Object();
        Object corner = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        Object[] others = new Object[ReelDeclutter.MOVED_SPEAKERS_KEPT];
        ReelDeclutter.sideColumnComing(watched);
        ReelDeclutter.rememberCorner(watched, corner);
        for (int i = 0; i < others.length; i++) {
            others[i] = new Object();
            ReelDeclutter.sideColumnComing(others[i]);
            if (i == 0) {
                ReelDeclutter.sideColumnComing(watched);
                ReelDeclutter.rememberCorner(watched, corner);
            }
        }
        assertSame(corner, ReelDeclutter.cornerForSide(watched));
        ReelDeclutter.sideSpeaker(null);
    }

    @Test
    public void twoReelsDontShareAMoveAndTheOldestMarkGoesFirst() {
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        Object[] reels = new Object[ReelDeclutter.MOVED_SPEAKERS_KEPT + 1];
        Object[] corners = new Object[reels.length];
        for (int i = 0; i < reels.length; i++) {
            reels[i] = new Object();
            corners[i] = new Object();
            ReelDeclutter.sideColumnComing(reels[i]);
            ReelDeclutter.rememberCorner(reels[i], corners[i]);
        }
        Object last = reels[reels.length - 1];
        assertSame(corners[reels.length - 1], ReelDeclutter.cornerForSide(last));
        ReelDeclutter.sideSpeaker(null);
        assertSame(corners[1], ReelDeclutter.cornerForSide(reels[1]));
        ReelDeclutter.sideSpeaker(null);
        assertSame("a reel past the bound stayed marked", button, ReelDeclutter.speakerStays(button, reels[0]));
        assertNull(ReelDeclutter.cornerForSide(reels[0]));
        assertSame("a reel never seen lost its speaker", button, ReelDeclutter.speakerStays(button, new Object()));
    }

    /** Hide the speaker button still wins with the switch on: no place has a speaker. */
    @Test
    public void hidingTheSpeakerBeatsMovingIt() {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);
        assertNull("the side column kept the speaker", ReelDeclutter.cornerForSide(reel));
        assertNull("the corner kept the speaker", ReelDeclutter.soundButton(ReelDeclutter.speakerStays(button, reel)));

        Settings.REEL_SPEAKER_ABOVE_MENU.save(false);
        assertSame(button, ReelDeclutter.speakerStays(button, reel));
        assertNull("the hide switch stopped reaching the corner's speaker", ReelDeclutter.soundButton(button));
    }

    @Test
    public void pausedOrNotReadyTheSpeakerStaysWhereFacebookPutIt() {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertNull(why + " moved the speaker", ReelDeclutter.cornerForSide(reel));
            assertSame(why + " took the corner's speaker", button, ReelDeclutter.speakerStays(button, reel));
            assertFalse(why + " changed the layout", ReelDeclutter.speakerLayout(false));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertNull(ReelDeclutter.cornerForSide(reel));
            assertSame(button, ReelDeclutter.speakerStays(button, reel));
            assertFalse(ReelDeclutter.speakerLayout(false));
        });
    }

    /** A switch that can't be read leaves the speaker where Facebook put it, and the report names the hook. */
    @Test
    public void aMoveSwitchThatCantBeReadKeepsFacebooksAnswer() {
        Object reel = new Object();
        Object corner = new Object();
        Object button = new Object();
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        ReelDeclutter.sideColumnComing(reel);
        ReelDeclutter.rememberCorner(reel, corner);
        SettingReadsForTests.breakReads(Settings.REEL_SPEAKER_ABOVE_MENU);
        try {
            assertNull(ReelDeclutter.cornerForSide(reel));
            assertSame(button, ReelDeclutter.speakerStays(button, reel));
            assertFalse(ReelDeclutter.speakerLayout(false));
            assertTrue(ReelDeclutter.speakerLayout(true));
        } finally {
            SettingReadsForTests.mend(Settings.REEL_SPEAKER_ABOVE_MENU);
        }
        assertTrue(HookStatus.report().toString(), HookStatus.report().toString().contains(ReelDeclutter.SPEAKER_MOVED));
    }

    @Test
    public void pausedOrNotReadyTheSpeakerIsBuilt() {
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertTrue(why + " hid the speaker", ReelDeclutter.showsSoundButton(true));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertTrue(ReelDeclutter.showsSoundButton(true)));
        assertFalse("the speaker wasn't hidden again after the pause", ReelDeclutter.showsSoundButton(true));
    }

    /** A speaker switch that can't be read keeps Facebook's answer, and the report names the hook that threw. */
    @Test
    public void aSpeakerSwitchThatCantBeReadKeepsFacebooksAnswer() {
        SettingReadsForTests.breakReads(Settings.HIDE_REEL_SOUND_BUTTON);
        try {
            assertTrue(ReelDeclutter.showsSoundButton(true));
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_REEL_SOUND_BUTTON);
        }
        assertEquals(Arrays.asList("a working '" + ReelDeclutter.SOUND_BUTTON + "' hook (it threw "
                + NullPointerException.class.getName() + ")"), HookStatus.missing(FamilyNames.REEL_DECLUTTER));
    }

    /** The speaker switch answers for nothing else, and the other switches don't hide the speaker. */
    @Test
    public void theSpeakerSwitchRunsOnlyItsOwnHook() {
        Settings.HIDE_REEL_COUNTS.save(true);
        Settings.HIDE_REEL_SAVE_BUTTON.save(true);
        assertTrue("the other switches hid the speaker", ReelDeclutter.showsSoundButton(true));
        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        Settings.HIDE_REEL_COUNTS.save(false);
        Settings.HIDE_REEL_SAVE_BUTTON.save(false);
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        assertFalse("the speaker switch hid the Follow button", ReelDeclutter.hideFollowButton());
        assertFalse("the speaker switch skipped a footer query", ReelDeclutter.skipHotComment());
        assertFalse("the speaker switch hid the search pill", ReelDeclutter.hideSearchPill());
        assertEquals("the speaker switch hid a count", "9", ReelDeclutter.countText("9"));
        assertFalse("the speaker switch skipped Save", ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK));
        assertFalse(ReelDeclutter.showsSoundButton(true));
    }

    /** The counts switch answers for nothing else, and the other switches don't answer for it. */
    @Test
    public void theCountsSwitchRunsOnlyItsOwnHook() {
        assertEquals("the other switches hid a count", "9", ReelDeclutter.countText("9"));
        Settings.HIDE_REEL_CHIPS.save(false);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        Settings.HIDE_REEL_COUNTS.save(true);
        assertFalse("the counts switch hid the Follow button", ReelDeclutter.hideFollowButton());
        assertFalse("the counts switch skipped a footer query", ReelDeclutter.skipHotComment());
        assertFalse("the counts switch hid the search pill", ReelDeclutter.hideSearchPill());
        assertEquals(ReelDeclutter.NO_COUNT, ReelDeclutter.countText("9"));
    }

    @Test
    public void everyFooterQueryIsSkippedWhileTheirSwitchIsOn() {
        assertTrue(ReelDeclutter.skipHotComment());
        assertTrue(ReelDeclutter.skipSocialBubbles());
        // #464: and the comment the caption row swaps in for the caption.
        assertTrue(ReelDeclutter.skipCaptionComment());
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        assertFalse(ReelDeclutter.skipHotComment());
        assertFalse(ReelDeclutter.skipSocialBubbles());
        assertFalse(ReelDeclutter.skipCaptionComment());
        assertEquals(ReelDeclutter.FOOTER_ROUTE + ": 6 lists, 6 items, 3 removed. Last reason: "
                + ReelDeclutter.CAPTION_COMMENT + ". Removed: " + ReelDeclutter.CAPTION_COMMENT + " 1, "
                + ReelDeclutter.SOCIAL_BUBBLES + " 1, " + ReelDeclutter.HOT_COMMENT + " 1. Kinds: "
                + ReelDeclutter.CAPTION_COMMENT + " 2, " + ReelDeclutter.SOCIAL_BUBBLES + " 2, "
                + ReelDeclutter.HOT_COMMENT + " 2", line(ReelDeclutter.FOOTER_ROUTE));
    }

    /**
     * #778: a reels query can bring each reel's hot comment back with the reels, and the first
     * reels Facebook prefetches at start then show it with no footer query to skip. While the
     * switch is on, every reels query asks for none, as a boolean or a Boolean; off, Facebook's
     * value goes out as it was, and a null Boolean stays null either way.
     */
    @Test
    public void reelsQueriesAskForNoHotCommentWhileTheSwitchIsOn() {
        assertFalse("asked for the hot comment", ReelDeclutter.hotCommentInReels(true));
        assertFalse(ReelDeclutter.hotCommentInReels(false));
        assertTrue("didn't skip the hot comment", ReelDeclutter.hotCommentSkippedInReels(false));
        assertEquals(Boolean.FALSE, ReelDeclutter.hotCommentInReels(Boolean.TRUE));
        assertEquals(Boolean.TRUE, ReelDeclutter.hotCommentSkippedInReels(Boolean.FALSE));
        assertNull(ReelDeclutter.hotCommentInReels((Boolean) null));
        assertNull(ReelDeclutter.hotCommentSkippedInReels((Boolean) null));
        assertEquals(ReelDeclutter.FOOTER_ROUTE + ": 4 lists, 4 items, 4 removed. Last reason: "
                + ReelDeclutter.HOT_COMMENT_IN_REELS + ". Removed: " + ReelDeclutter.HOT_COMMENT_IN_REELS + " 4. Kinds: "
                + ReelDeclutter.HOT_COMMENT_IN_REELS + " 4", line(ReelDeclutter.FOOTER_ROUTE));

        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        assertTrue(ReelDeclutter.hotCommentInReels(true));
        assertFalse(ReelDeclutter.hotCommentSkippedInReels(false));
        assertTrue(ReelDeclutter.hotCommentSkippedInReels(true));
        assertEquals(Boolean.TRUE, ReelDeclutter.hotCommentInReels(Boolean.TRUE));
        assertEquals(Boolean.FALSE, ReelDeclutter.hotCommentSkippedInReels(Boolean.FALSE));
    }

    /** One switch never answers for another. */
    @Test
    public void eachSwitchRunsOnlyItsOwnHooks() {
        Settings.HIDE_REEL_CHIPS.save(false);
        assertTrue(ReelDeclutter.hideFollowButton());
        assertTrue(ReelDeclutter.hideFollowingButton());
        assertTrue(ReelDeclutter.skipHotComment());
        Settings.HIDE_REEL_CHIPS.save(true);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(false);
        assertTrue(ReelDeclutter.skipSocialBubbles());
        assertEquals(1, ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(SONG))).length);
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(true);
        Settings.HIDE_REEL_SOCIAL_FOOTER.save(false);
        assertTrue(ReelDeclutter.hideFollowButton());
        assertTrue(ReelDeclutter.hideFollowingButton());
        assertEquals(1, ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(SONG))).length);
    }

    @Test
    public void pausedEveryHookTakesFacebooksPath() {
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertNull(why + " filtered the chips", ReelDeclutter.filterChips(Arrays.asList(chip(REMIX))));
            assertFalse(why + " hid the Follow button", ReelDeclutter.hideFollowButton());
            assertFalse(why + " hid the Following button", ReelDeclutter.hideFollowingButton());
            assertFalse(why + " skipped the hot comment", ReelDeclutter.skipHotComment());
            assertFalse(why + " skipped the bubbles", ReelDeclutter.skipSocialBubbles());
            assertFalse(why + " skipped the caption comment", ReelDeclutter.skipCaptionComment());
        }
        PauseForTests.resume();
        assertTrue("the Follow hook didn't come back after the pause", ReelDeclutter.hideFollowButton());
        assertTrue("the Following hook didn't come back after the pause", ReelDeclutter.hideFollowingButton());
    }

    @Test
    public void untilTheSettingsAreReadyEveryHookTakesFacebooksPath() {
        SettingsContextRule.withoutContext(() -> {
            assertNull(ReelDeclutter.filterChips(Arrays.asList(chip(REMIX))));
            assertFalse(ReelDeclutter.hideFollowButton());
            assertFalse(ReelDeclutter.hideFollowingButton());
            assertFalse(ReelDeclutter.skipHotComment());
            assertFalse(ReelDeclutter.skipSocialBubbles());
            assertFalse(ReelDeclutter.skipCaptionComment());
        });
        assertEquals(1, ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(SONG))).length);
    }

    private static int occurrences(String text, String of) {
        int count = 0;
        for (int at = text.indexOf(of); at >= 0; at = text.indexOf(of, at + 1)) count++;
        return count;
    }

    /**
     * With debug logging on, each kind of change is logged once, which tells a report what the
     * switches did on this phone without a line for every reel. Off, nothing is remembered.
     */
    @Test
    public void eachKindOfChangeIsLoggedOnce() {
        LogBufferManager.clearLogBuffer();
        try {
            ReelDeclutter.hideFollowButton();
            ReelDeclutter.hideFollowingButton();
            BaseSettings.DEBUG.save(true);
            for (int i = 0; i < 3; i++) {
                ReelDeclutter.filterChips(Arrays.asList(chip(REMIX), chip(STARS)));
                ReelDeclutter.hideFollowButton();
                ReelDeclutter.hideFollowingButton();
                ReelDeclutter.skipHotComment();
                ReelDeclutter.skipSocialBubbles();
                ReelDeclutter.skipCaptionComment();
            }
            String log = LogBufferManager.buildExportText();
            assertEquals(log, 1, occurrences(log, "Reel chips: hid " + REMIX));
            assertEquals(log, 1, occurrences(log, "Reel chips: hid " + STARS));
            assertEquals(log, 1, occurrences(log, "Reel Follow button: hid the Follow button"));
            assertEquals(log, 1, occurrences(log, "Reel Follow button: hid the Following button"));
            assertEquals(log, 1, occurrences(log, "Reel footer: skipped the " + ReelDeclutter.HOT_COMMENT + " query"));
            assertEquals(log, 1, occurrences(log, "Reel footer: skipped the " + ReelDeclutter.SOCIAL_BUBBLES + " query"));
            assertEquals(log, 1, occurrences(log, "Reel footer: skipped the " + ReelDeclutter.CAPTION_COMMENT + " query"));
        } finally {
            LogBufferManager.clearLogBuffer();
        }
    }
}
