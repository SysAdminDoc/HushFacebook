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

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import app.morphe.extension.facebook.feed.FoldLines;
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * The one list the settings screen and the diagnostic report read to say what Pause turns off
 * and what it can't reach. It has to cover every switch, every patch and every status flag, or
 * one of them goes unmentioned.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PatchFamilyTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Hook status is static, and a class that ran before this one in the same JVM can leave its runs behind. */
    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        PauseForTests.resume();
        Settings.HIDE_PROMOTED_POSTS.resetToDefault();
        Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        Settings.HIDE_REEL_FOLLOW_BUTTON.resetToDefault();
        Settings.HIDE_MENU_ALSO_FROM_META.resetToDefault();
        Settings.DOWNLOAD_VIDEOS.resetToDefault();
        Settings.CLIPBOARD_DOWNLOAD.resetToDefault();
        Settings.HIDE_SPONSORED_SEARCH_RESULTS.resetToDefault();
        HookStatus.clear();
    }

    /**
     * A switch is a family's, or the settings entry's own (the release check), and never both: a
     * switch in neither list goes unmentioned by the screen and the tests that hold Pause to it.
     */
    @Test
    public void everySwitchBelongsToExactlyOneFamily() {
        Map<BooleanSetting, String> owners = new HashMap<>();
        for (PatchFamily family : PatchFamily.values()) {
            for (BooleanSetting setting : family.switches) {
                String earlier = owners.put(setting, family.name());
                assertNull(setting.key + " belongs to " + earlier + " and to " + family, earlier);
            }
        }
        for (BooleanSetting setting : PatchFamily.ENTRY_SWITCHES) {
            String earlier = owners.put(setting, "the settings entry");
            assertNull(setting.key + " belongs to " + earlier + " and to the settings entry", earlier);
        }
        for (BooleanSetting setting : PatchFamily.DOWNLOAD_SWITCHES) {
            String earlier = owners.put(setting, "the download patches");
            assertNull(setting.key + " belongs to " + earlier + " and to the download patches", earlier);
        }
        assertEquals(new HashSet<>(PausedHooksTest.settingsSwitches()), owners.keySet());
        assertTrue("the release check is the settings entry's own",
                PatchFamily.ENTRY_SWITCHES.contains(Settings.CHECK_FOR_RELEASES));
        assertTrue("saves other apps can open are every download's",
                PatchFamily.DOWNLOAD_SWITCHES.contains(Settings.DOWNLOAD_COMPATIBLE));
        assertEquals(EnumSet.of(PatchFamily.STORY_DOWNLOAD, PatchFamily.REEL_DOWNLOAD, PatchFamily.VIDEO_DOWNLOAD,
                PatchFamily.PHOTO_DOWNLOAD),
                PatchFamily.DOWNLOADS);
    }

    /**
     * The switches every download shares get one line of their own when a download patch is in:
     * what each is set to, and never that downloads are off, since they shape a save rather than
     * run a hook. A build with no download patch has no such line.
     */
    @Test
    public void theReportSaysWhatTheSharedDownloadSwitchesAreSetTo() {
        try {
            List<String> lines = PatchFamily.reportLines(EnumSet.of(PatchFamily.STORY_DOWNLOAD), false);
            assertEquals("Download any story: on (hushfacebook_download_stories=on, hushfacebook_save_story_photos=off)",
                    lines.get(0));
            assertEquals("Every download patch: hushfacebook_download_compatible=off, hushfacebook_download_convert=off, "
                            + "hushfacebook_download_quiet=off, hushfacebook_download_quality_ask=off, "
                            + "hushfacebook_download_ask_first=off",
                    lines.get(1));
            assertTrue(lines.get(2), lines.get(2).startsWith("not in this build: "));

            Settings.DOWNLOAD_COMPATIBLE.save(true);
            Settings.DOWNLOAD_QUIET.save(true);
            assertEquals("Every download patch: hushfacebook_download_compatible=on, hushfacebook_download_convert=off, "
                            + "hushfacebook_download_quiet=on, hushfacebook_download_quality_ask=off, "
                            + "hushfacebook_download_ask_first=off",
                    PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_DOWNLOAD), false).get(1));
            assertEquals("Every download patch: off while paused (saved hushfacebook_download_compatible=on, "
                            + "hushfacebook_download_convert=off, hushfacebook_download_quiet=on, "
                            + "hushfacebook_download_quality_ask=off, hushfacebook_download_ask_first=off)",
                    PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), true).get(1));

            for (String line : PatchFamily.reportLines(EnumSet.of(PatchFamily.SPONSORED_POSTS), false)) {
                assertFalse(line, line.contains("hushfacebook_download_"));
            }
        } finally {
            Settings.DOWNLOAD_COMPATIBLE.resetToDefault();
            Settings.DOWNLOAD_QUIET.resetToDefault();
        }
    }

    @Test
    public void onlyTheFirstReelWaitsDoesNotClaimTapToPlayIsOn() {
        try {
            Settings.TAP_TO_PLAY.save(false);
            Settings.TAP_TO_PLAY_REELS_AFTER_FIRST.save(true);
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.TAP_TO_PLAY), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.TAP_TO_PLAY + ": disabled by its switch ("));
            Settings.TAP_TO_PLAY.save(true);
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.TAP_TO_PLAY), false).get(0)
                    .startsWith(FamilyNames.TAP_TO_PLAY + ": on ("));
        } finally {
            Settings.TAP_TO_PLAY.resetToDefault();
            Settings.TAP_TO_PLAY_REELS_AFTER_FIRST.resetToDefault();
        }
    }

    @Test
    public void theTimeSwitchStartingOnDoesNotClaimTheBarIsKept() {
        try {
            Settings.KEEP_PROGRESS_BAR.save(false);
            assertTrue(Settings.KEEP_PROGRESS_BAR_TIME.savedValue());
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.PROGRESS_BAR), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.PROGRESS_BAR + ": disabled by its switch ("));
            Settings.KEEP_PROGRESS_BAR.save(true);
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.PROGRESS_BAR), false).get(0)
                    .startsWith(FamilyNames.PROGRESS_BAR + ": on ("));
        } finally {
            Settings.KEEP_PROGRESS_BAR.resetToDefault();
        }
    }

    @Test
    public void marketplaceExtrasDoNotClaimTheDisabledModeIsOn() {
        try {
            Settings.MARKETPLACE_ONLY.save(false);
            Settings.MARKETPLACE_QUIET_NOTIFICATIONS.save(true);
            Settings.MARKETPLACE_SKIP_FEED_PREFETCH.save(true);
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.MARKETPLACE_ONLY), false).get(0);
            assertTrue(line, line.startsWith("Marketplace only: disabled by its switch ("));
            Settings.MARKETPLACE_ONLY.save(true);
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.MARKETPLACE_ONLY), false).get(0)
                    .startsWith("Marketplace only: on ("));
        } finally {
            Settings.MARKETPLACE_ONLY.resetToDefault();
            Settings.MARKETPLACE_QUIET_NOTIFICATIONS.resetToDefault();
            Settings.MARKETPLACE_SKIP_FEED_PREFETCH.resetToDefault();
        }
    }

    @Test
    public void wholeWordModeDoesNotEnableTheWordFilterByItself() {
        try {
            Settings.HIDE_POSTS_WITH_WORDS.save(false);
            Settings.POST_WORDS_WHOLE_WORDS.save(true);
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_WORDS), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.POST_WORDS + ": disabled by its switch ("));
            assertTrue(line, line.contains(Settings.POST_WORDS_WHOLE_WORDS.key + "=on"));
            Settings.HIDE_POSTS_WITH_WORDS.save(true);
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_WORDS), false).get(0)
                    .startsWith(FamilyNames.POST_WORDS + ": on ("));
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_WORDS), true).get(0)
                    .startsWith(FamilyNames.POST_WORDS + ": disabled while paused (saved "));
        } finally {
            Settings.HIDE_POSTS_WITH_WORDS.resetToDefault();
            Settings.POST_WORDS_WHOLE_WORDS.resetToDefault();
        }
    }

    @Test
    public void aMinimumAloneCountsAsReelCleanup() {
        EnumSet<PatchFamily> build = EnumSet.of(PatchFamily.REEL_DECLUTTER);
        try {
            for (BooleanSetting setting : PatchFamily.REEL_DECLUTTER.switches) setting.save(false);
            String off = PatchFamily.reportLines(build, false).get(0);
            assertTrue(off, off.startsWith(FamilyNames.REEL_DECLUTTER + ": disabled by its switch ("));
            Settings.REEL_VIEW_FLOOR.save("42");
            assertTrue(PatchFamily.reportLines(build, false).get(0).startsWith(FamilyNames.REEL_DECLUTTER + ": on ("));
            Settings.REEL_VIEW_FLOOR.save("");
            Settings.REEL_COMMENT_FLOOR.save("5");
            assertTrue(PatchFamily.reportLines(build, false).get(0).startsWith(FamilyNames.REEL_DECLUTTER + ": on ("));
            assertTrue(PatchFamily.reportLines(build, true).get(0).startsWith(
                    FamilyNames.REEL_DECLUTTER + ": disabled while paused (saved "));
        } finally {
            for (BooleanSetting setting : PatchFamily.REEL_DECLUTTER.switches) setting.resetToDefault();
            Settings.REEL_VIEW_FLOOR.resetToDefault();
            Settings.REEL_COMMENT_FLOOR.resetToDefault();
        }
    }

    @Test
    public void aTopBarColorAloneCountsAsTheTabBarFamilyBeingOn() {
        try {
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ": disabled by its switch ("));
            assertTrue(line, line.contains(Settings.TOP_BAR_COLOR.key + "=, " + Settings.TOP_BAR_SECOND_COLOR.key + "="));
            Settings.TOP_BAR_SECOND_COLOR.save("#0000FF");
            assertTrue("a second color alone is nothing", PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), false)
                    .get(0).startsWith(FamilyNames.BOTTOM_TAB_BAR + ": disabled by its switch ("));
            Settings.TOP_BAR_COLOR.save("#1E3A8A");
            line = PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ": on ("));
            assertTrue(line, line.endsWith(Settings.TOP_BAR_COLOR.key + "=#1E3A8A, " + Settings.TOP_BAR_SECOND_COLOR.key + "=#0000FF)"));
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), true).get(0)
                    .startsWith(FamilyNames.BOTTOM_TAB_BAR + ": disabled while paused (saved "));
        } finally {
            Settings.TOP_BAR_COLOR.resetToDefault();
            Settings.TOP_BAR_SECOND_COLOR.resetToDefault();
        }
    }

    @Test
    public void aHomeFeedPictureAloneCountsAsTheTabBarFamilyBeingOnWithoutItsName() {
        try {
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), false).get(0);
            assertTrue(line, line.contains(Settings.HOME_FEED_PICTURE.key + "=, "));
            Settings.HOME_FEED_PICTURE.save("beach at night.jpg");
            line = PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ": on ("));
            assertTrue(line, line.contains(Settings.HOME_FEED_PICTURE.key + "=set, "));
            assertFalse("the picture's name stays out of a shared report", line.contains("beach"));
            assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.BOTTOM_TAB_BAR), true).get(0)
                    .startsWith(FamilyNames.BOTTOM_TAB_BAR + ": disabled while paused (saved "));
        } finally {
            Settings.HOME_FEED_PICTURE.resetToDefault();
        }
    }

    @Test
    public void hideRepostsAloneCountsAsTheFamilyBeingOn() {
        try {
            Settings.HIDE_REPOSTS.save(true);
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_WORDS), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.POST_WORDS + ": on ("));
            assertTrue(line, line.contains(Settings.HIDE_REPOSTS.key + "=on"));
        } finally {
            Settings.HIDE_REPOSTS.resetToDefault();
        }
    }

    @Test
    public void groupPageSharesAloneCountsAsTheFamilyBeingOn() {
        assertFalse("starts off", Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS.defaultValue);
        assertFalse("starts off", Settings.SOURCES_IN_GROUPS.defaultValue);
        try {
            Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS.save(true);
            String line = PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_WORDS), false).get(0);
            assertTrue(line, line.startsWith(FamilyNames.POST_WORDS + ": on ("));
            assertTrue(line, line.contains(Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS.key + "=on"));
        } finally {
            Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS.resetToDefault();
        }
    }

    @Test
    public void everyStatusFlagBelongsToExactlyOneFamily() {
        Set<String> flags = new TreeSet<>();
        for (Method method : SettingsStatus.class.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers)
                    && method.getReturnType() == boolean.class && method.getParameterCount() == 0) {
                flags.add(method.getName());
            }
        }
        Set<String> named = new TreeSet<>();
        for (PatchFamily family : PatchFamily.values()) {
            assertTrue("two families share " + family.statusMethod, named.add(family.statusMethod));
        }
        assertEquals(flags, named);
    }

    /** The names are Morphe Manager's, so a report and the patch list say the same thing. */
    @Test
    public void everyPatchButTheSettingsEntryIsAFamily() throws Exception {
        JSONArray patches = facebookPatches();
        Set<String> listed = new TreeSet<>();
        for (int i = 0; i < patches.length(); i++) listed.add(patches.getJSONObject(i).getString("name"));
        assertTrue("the settings entry left the patch list", listed.remove("Hushfacebook settings"));

        Set<String> families = new TreeSet<>();
        for (PatchFamily family : PatchFamily.values()) families.add(family.patchName);
        assertEquals(listed, families);
    }

    /**
     * The overview and the report name the default patches a build lacks from this list, so it has
     * to be Morphe Manager's own default selection: a new default patch fails here until it's listed.
     */
    @Test
    public void theDefaultSelectionIsTheOneManagerMakes() throws Exception {
        JSONArray patches = facebookPatches();
        Set<String> selected = new TreeSet<>();
        for (int i = 0; i < patches.length(); i++) {
            JSONObject patch = patches.getJSONObject(i);
            if (patch.getBoolean("use")) selected.add(patch.getString("name"));
        }
        assertTrue("the settings entry left the default selection", selected.remove("Hushfacebook settings"));

        Set<String> listed = new TreeSet<>();
        for (PatchFamily family : PatchFamily.DEFAULT_SELECTION) listed.add(family.patchName);
        assertEquals(selected, listed);
        // The check can fail: an opt-in patch isn't in either list.
        assertFalse(selected.contains(PatchFamily.AMOLED_THEME.patchName));
        assertFalse(PatchFamily.DEFAULT_SELECTION.contains(PatchFamily.AMOLED_THEME));
    }

    /**
     * The patches that joined the default selection from the opt-in list start with every switch
     * off, so a build patched with the defaults acts as Facebook does until a switch is turned on.
     * Share sheet items and Accent color have a choice instead, and it starts as Facebook's own. The one
     * exception is Fix pale AV1 videos (#784), which starts on: it only takes back a choice Facebook's
     * servers make for some phones, and the frames it labels are SDR either way.
     */
    @Test
    public void thePatchesThatJoinedTheDefaultSelectionStartWithEverySwitchOff() {
        Set<PatchFamily> joined = EnumSet.of(PatchFamily.STORIES_TRAY, PatchFamily.FEED_REELS,
                PatchFamily.RETURN_REFRESH, PatchFamily.SEEN_POSTS, PatchFamily.STORY_AUTO_ADVANCE,
                PatchFamily.STORY_SEEN, PatchFamily.REEL_DECLUTTER, PatchFamily.REEL_WATCH_HISTORY,
                PatchFamily.DOUBLE_TAP_LIKE, PatchFamily.REEL_GESTURES, PatchFamily.REEL_HOLD,
                PatchFamily.DEFAULT_COMMENT_ORDER,
                PatchFamily.COMMENT_SHEET_OPTIONS, PatchFamily.FULL_HEIGHT_COMMENTS, PatchFamily.TAG_SUGGESTIONS,
                PatchFamily.TAP_TO_PLAY,
                PatchFamily.PLAYBACK_QUALITY, PatchFamily.PICTURE_IN_PICTURE, PatchFamily.HDR_BRIGHTNESS,
                PatchFamily.SYSTEM_FONT, PatchFamily.SYSTEM_EMOJI, PatchFamily.HAPTICS,
                PatchFamily.SCREEN_TRANSITIONS, PatchFamily.VIDEO_DOWNLOAD, PatchFamily.START_TAB,
                PatchFamily.REELS_TAB, PatchFamily.META_UPSELLS, PatchFamily.SHARE_SHEET_ITEMS,
                PatchFamily.SEARCH_HISTORY, PatchFamily.SEARCH_DATE_RANGE, PatchFamily.ANALYTICS_UPLOADS, PatchFamily.SCREENSHOTS, PatchFamily.SCREENSHOT_DETECTION,
                PatchFamily.TYPING_INDICATOR, PatchFamily.READ_RECEIPTS, PatchFamily.ACCENT_COLOR);
        assertEquals(36, joined.size());
        for (PatchFamily family : joined) {
            assertTrue(family.patchName + " isn't in the default selection",
                    PatchFamily.DEFAULT_SELECTION.contains(family));
            for (BooleanSetting setting : family.switches) {
                if (setting == Settings.AV1_COLOR_RANGE) continue;
                assertFalse(family.patchName + ": " + setting.key + " starts on", setting.defaultValue);
            }
        }
        assertTrue("Fix pale AV1 videos starts off", Settings.AV1_COLOR_RANGE.defaultValue);
        assertTrue(PatchFamily.HDR_BRIGHTNESS.switches.contains(Settings.AV1_COLOR_RANGE));
        assertEquals("", Settings.HIDDEN_SHARE_ITEMS.defaultValue);
        assertEquals(app.morphe.extension.facebook.theme.AccentColor.Preset.FACEBOOK,
                Settings.ACCENT_COLOR.defaultValue);
    }

    /**
     * A build that lacks default patches names them, in the order the report lists families, and
     * one with every default patch names none. Opt-in patches left out are never named.
     */
    @Test
    public void theMissingDefaultsAreTheDefaultPatchesABuildLacks() {
        Set<PatchFamily> build = EnumSet.allOf(PatchFamily.class);
        assertEquals(Collections.emptyList(), PatchFamily.missingDefaults(build));
        build.remove(PatchFamily.AMOLED_THEME);
        build.remove(PatchFamily.MATERIAL_YOU_THEME);
        assertEquals(Collections.emptyList(), PatchFamily.missingDefaults(build));
        for (String line : PatchFamily.reportLines(build, false)) {
            assertFalse(line, line.startsWith("left out of Manager's default selection"));
        }

        build.remove(PatchFamily.SPONSORED_REELS);
        build.remove(PatchFamily.SPONSORED_POSTS);
        assertEquals(Arrays.asList("Hide sponsored posts", "Hide sponsored reels"), PatchFamily.missingDefaults(build));
        List<String> lines = PatchFamily.reportLines(build, false);
        assertEquals("left out of Manager's default selection: Hide sponsored posts, Hide sponsored reels",
                lines.get(lines.size() - 1));
        assertEquals("not in this build: Hide sponsored posts, Hide sponsored reels, AMOLED black theme, "
                + "Material You theme", lines.get(lines.size() - 2));
    }

    /** The new line goes through the redactor like the rest of the section and comes out whole. */
    @Test
    public void theExportCarriesTheMissingDefaultsWhole() {
        Set<PatchFamily> build = EnumSet.allOf(PatchFamily.class);
        build.remove(PatchFamily.RESTORE_TRUST);
        build.remove(PatchFamily.INSTALL_BESIDE_META_APPS);
        PatchFamily.inBuildForTests = build;
        LogBufferManager.registerReportSection(PatchFamily.REPORT);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);

        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("\nleft out of Manager's default selection: Restore screens on re-signed "
                + "builds, Install beside Meta's apps\n"));
    }

    @Test
    public void marketplaceIsIncludedByDefaultWithItsSettingsAndNotificationHooks() throws Exception {
        JSONArray patches = new JSONObject(new String(Files.readAllBytes(patchesList().toPath()), StandardCharsets.UTF_8))
                .getJSONArray("patches");
        JSONObject mode = null;
        for (int i = 0; i < patches.length(); i++) {
            if ("Marketplace only".equals(patches.getJSONObject(i).getString("name"))) mode = patches.getJSONObject(i);
        }
        assertNotNull(mode);
        assertTrue(mode.getBoolean("use"));
        JSONArray required = mode.getJSONArray("dependencies");
        Set<String> dependencies = new HashSet<>();
        for (int i = 0; i < required.length(); i++) dependencies.add(required.getString(i));
        assertTrue(dependencies.containsAll(Arrays.asList("Hushfacebook settings", "Hushfacebook in the Menu",
                "Open on a chosen tab", "Block promotional notifications")));
    }

    @Test
    public void aPatchWithNoSwitchSaysWhatOfItStaysIn() {
        for (PatchFamily family : PatchFamily.values()) {
            if (family.switches.isEmpty() && family.choice == null) {
                assertNotNull(family.patchName + " has no switch, so Pause can't reach it", family.staysWhilePaused);
            }
        }
    }

    @Test
    public void theStaysRowNamesWhatPauseCantReach() {
        assertNull("a build of switches alone has nothing that stays in",
                PatchFamily.staysWhilePausedSummary(EnumSet.of(PatchFamily.SPONSORED_POSTS, PatchFamily.EXTERNAL_BROWSER)));
        // Each item names the patch Morphe Manager lists it under, so the reader knows which one
        // to leave out.
        assertEquals("Set when you patched, so Pause can't turn it off:\n• No ads downloaded in advance ("
                        + L10n.isolate("Block background ad prefetch") + ")\nTo rule it out, patch again and leave out "
                        + "its patch.",
                PatchFamily.staysWhilePausedSummary(EnumSet.of(PatchFamily.AD_PREFETCH)));
        // Every download asks its switch before it goes in, so a pause takes them out whole.
        assertNull(PatchFamily.staysWhilePausedSummary(EnumSet.of(PatchFamily.REEL_DOWNLOAD, PatchFamily.STORY_DOWNLOAD,
                PatchFamily.VIDEO_DOWNLOAD)));
        // One line per item, in the order the families are declared. An item that is its patch's
        // name goes without brackets: "AMOLED black theme (AMOLED black theme)" said it twice.
        assertEquals("Set when you patched, so Pause can't turn these off:\n• Part of the Reels ad blocking ("
                        + L10n.isolate("Hide sponsored reels") + ")\n• No ad tracking (" + L10n.isolate("Block ad telemetry")
                        + ")\n• AMOLED black theme\nTo rule one out, patch again and leave out its patch.",
                PatchFamily.staysWhilePausedSummary(EnumSet.of(PatchFamily.AMOLED_THEME, PatchFamily.SPONSORED_REELS,
                        PatchFamily.AD_TELEMETRY, PatchFamily.SPONSORED_POSTS, PatchFamily.STORY_DOWNLOAD)));

        String everything = PatchFamily.staysWhilePausedSummary(EnumSet.allOf(PatchFamily.class));
        for (PatchFamily family : PatchFamily.values()) {
            if (family.staysWhilePaused == null) continue;
            assertTrue(family.patchName + " is missing from: " + everything,
                    everything.contains("• " + family.staysWhilePaused));
            assertEquals(family.patchName + " is named in brackets only when the item isn't the name: " + everything,
                    !family.staysWhilePaused.equals(family.patchName),
                    everything.contains("(" + L10n.isolate(family.patchName) + ")"));
        }
    }

    /**
     * Set when you patched and the Pause list call each thing by one name: the rows there take
     * their titles from the same field, and Privacy's map names the same three ad blocks without
     * the "No".
     */
    @Test
    public void theAdBlocksSetWhenYouPatchedMatchPrivacysNames() {
        Map<PatchFamily, String> titles = new EnumMap<>(PatchFamily.class);
        for (AdsMap.Line line : AdsMap.lines()) titles.put(line.family, line.title);
        for (PatchFamily family : EnumSet.of(PatchFamily.AD_PREFETCH, PatchFamily.AD_TELEMETRY,
                PatchFamily.AUDIENCE_NETWORK)) {
            assertTrue(family.staysWhilePaused + " vs " + titles.get(family),
                    family.staysWhilePaused.equalsIgnoreCase("No " + titles.get(family)));
        }
    }

    /** #782: GmsCore support's line says which MicroG the build talks to and whether the phone has it. */
    @Test
    public void theGmsCoreLineSaysWhichMicroGTheBuildTalksTo() {
        assertEquals("GmsCore support: no switch, stays in while paused: GmsCore support; talks to Morphe MicroG "
                        + "(MicroG 8), app.morphe.android.gms, not installed: install Morphe MicroG (MicroG 8) for push "
                        + "notifications",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.GMS_CORE), false).get(0));
    }

    @Test
    public void theReportSaysWhatASwitchRunsAndWhatStaysIn() {
        Set<PatchFamily> build = EnumSet.of(PatchFamily.SPONSORED_POSTS, PatchFamily.SPONSORED_REELS,
                PatchFamily.AD_PREFETCH);
        Settings.HIDE_PROMOTED_POSTS.save(false);

        List<String> running = PatchFamily.reportLines(build, false);
        assertEquals(Arrays.asList(
                "Hide sponsored posts: on (hushfacebook_hide_sponsored_posts=on, hushfacebook_hide_promoted_posts=off)",
                "Hide sponsored reels: on (hushfacebook_hide_sponsored_reels=on); stays in while paused: "
                        + "Part of the Reels ad blocking",
                "Block background ad prefetch: no switch, stays in while paused: No ads downloaded in advance",
                "not in this build: Hide suggested and promoted posts, Hide Stories tray, Hide Reels in the feed, "
                        + "Block background-return feed refresh, Hide AI-detected posts, Hide posts by words, Hide "
                        + "post prompts, Hide profile pictures, Hide seen posts, Hide Meta AI questions under posts, Keep post dates, Show full post text, Fold long text, Translate posts, See who shared, Photo carousel, Skip sensitive content covers, Turn "
                        + "off auto-translation, Hide the Feeds header, Hide sponsored stories, Hide suggested "
                        + "stories, Stop Story auto-advance, View stories anonymously, Upload Stories in HD, Upload photos in HD, Longer music on photo stories, Round stories tray, Story viewer taps, Clean up the story viewer, Hide story rings, Pinch to zoom, Hide sponsored search results, "
                        + "Hide sponsored profile posts, Hide profile notes, Local profile counts, Friends no longer on your list, Delete your posts, Post action buttons, Hide sponsored Marketplace listings, Block Instant Games "
                        + "ads, Hide affiliate product links, Clean up Reels, Hide reel interest prompts, Don't send "
                        + "reel watch history, Newest reels first, Turn off double tap to like, Ask before a like, Double tap to skip, Tap shows the controls, Open comments with a gesture, Keep the reel speed, Hold a reel for 2x, "
                        + "Default comment order, Hide Meta AI comment summaries, Comment sheet options, Open comments "
                        + "at full height, Tag suggestions only after @, Tap to play, Resume long videos, Frame step, Default playback quality, "
                        + "Picture-in-picture, Keep playing in the background, Turn off HDR brightness, Skip silent parts, Video buffer, Audio delay, Keep feed videos muted, Keep the progress bar, Use the system font, "
                        + "Use the phone's emoji, Turn off haptics, Hide carrier data banners, Turn off screen transitions, Home header text, Pick the app icon, Open links in "
                        + "external browser, Sanitize sharing links, Stop update prompts, Download any story, "
                        + "Download any reel, Download any video, Download any photo, Save files to Downloads, Open on a chosen tab, Following "
                        + "feed on Home, Marketplace only, Show View profile on Marketplace sellers, Remove the gap above Marketplace listings, Hide the Reels "
                        + "tab, Hide the Reels tab dot, Hide tab badges, Hide tabs, Tab bar at the bottom, Force dark "
                        + "mode, Hide the Get Messenger card, Clean up Facebook's chat list, Open Messenger from the "
                        + "top bar, Hide Menu promotions, Hide Meta upsells, Share sheet items, Post menu items, Hide Meta AI in search, "
                        + "Don't save search history, Search date range, Search posts tab, Saved button in search, Search inside profiles, Default group order, Sort group search results, Hold back analytics uploads, Allow screenshots, Block screenshot detection, Skip location prompts, Hide typing indicator, "
                        + "Hide read receipts, Appear offline, Send chat photos and videos at original quality, Share to Facebook chats, Chat background, Block promotional "
                        + "notifications, Block ad telemetry, Disable Audience Network, AMOLED black theme, Material "
                        + "You theme, Accent color, Badge and logo colors, Text and splash colors, Restore screens on re-signed builds, Start on x86 devices, "
                        + "Install beside Meta's apps, Disable Play Store updates, GmsCore support, Clone install under "
                        + "another package name, Open in Facebook from the share menu, Hushfacebook in the Menu",
                "left out of Manager's default selection: Hide suggested and promoted posts, Hide Stories tray, Hide "
                        + "Reels in the feed, Block background-return feed refresh, Hide AI-detected posts, Hide "
                        + "posts by words, Hide post prompts, Hide profile pictures, Hide seen posts, Hide Meta AI questions under posts, "
                        + "Keep post dates, Show full post text, Fold long text, Translate posts, See who shared, Photo carousel, Skip sensitive content covers, Turn off auto-translation, Hide the Feeds header, Hide sponsored stories, "
                        + "Hide suggested stories, Stop Story auto-advance, View stories anonymously, Upload Stories in HD, Upload photos in HD, Longer music on photo stories, Round stories tray, Story viewer taps, Clean up the story viewer, Hide story rings, Pinch to zoom, Hide sponsored "
                        + "search results, Hide sponsored profile posts, Hide profile notes, Local profile counts, Friends no longer on your list, Delete your posts, Post action buttons, Hide sponsored Marketplace listings, Block "
                        + "Instant Games ads, Hide affiliate product links, Clean up Reels, Hide reel interest "
                        + "prompts, Don't send reel watch history, Newest reels first, Turn off double tap to like, Ask before a like, Double tap to skip, Tap shows the controls, Open comments with a gesture, Keep the reel speed, "
                        + "Hold a reel for 2x, Default comment order, Hide Meta AI comment summaries, Comment sheet "
                        + "options, Open comments at full height, Tag suggestions only after @, Tap to play, Resume long videos, Frame step, Default playback "
                        + "quality, Picture-in-picture, Keep playing in the background, Turn off HDR brightness, Skip silent parts, Video buffer, Audio delay, Keep feed videos muted, Keep the progress bar, Use the "
                        + "system font, Use the phone's emoji, Turn off haptics, Hide carrier data banners, Turn off screen transitions, Home header text, Pick the app icon, Open "
                        + "links in external browser, Sanitize sharing links, Stop update prompts, Download any "
                        + "story, Download any reel, Download any video, Download any photo, Save files to Downloads, Open on a chosen tab, "
                        + "Following feed on Home, Marketplace only, Show View profile on Marketplace sellers, Remove the gap above Marketplace listings, Hide "
                        + "the Reels tab, Hide the Reels tab dot, Hide tab badges, Hide tabs, Tab bar at the bottom, "
                        + "Force dark mode, Hide the Get Messenger card, Clean up Facebook's chat list, Open "
                        + "Messenger from the top bar, Hide Menu promotions, Hide Meta upsells, Share sheet items, Post menu items, Hide "
                        + "Meta AI in search, Don't save search history, Search date range, Search posts tab, Saved button in search, Search inside profiles, Default group order, Sort group search results, Hold back analytics uploads, Allow screenshots, Block screenshot detection, Skip location prompts, Hide "
                        + "typing indicator, Hide read receipts, Appear offline, Send chat photos and videos at original quality, Share to Facebook chats, Chat background, "
                        + "Block promotional notifications, Block ad telemetry, Disable Audience Network, Accent "
                        + "color, Badge and logo colors, Text and splash colors, Restore screens on re-signed builds, Start on x86 devices, Install beside Meta's "
                        + "apps, Open in Facebook from the share menu, Hushfacebook in the Menu"),
                running);
        // Clean up Reels' switches all start off, and the report names each one.
        Settings.HIDE_REEL_FOLLOW_BUTTON.save(true);
        assertEquals("Clean up Reels: on (hushfacebook_hide_reel_chips=off, hushfacebook_hide_reel_follow_button=on, "
                        + "hushfacebook_hide_video_subscribe_button=off, hushfacebook_hide_reel_social_footer=off, hushfacebook_hide_reel_threads_cards=off, "
                        + "hushfacebook_hide_reel_post_cards=off, hushfacebook_followed_reels_only=off, hushfacebook_hide_few_like_reels=off, hushfacebook_hide_reel_photo_posts=off, hushfacebook_reel_clean_mode=off, hushfacebook_reel_clean_button=off, "
                        + "hushfacebook_reel_clean_return=OFF, hushfacebook_reel_clean_exit_faint=off, hushfacebook_play_reels_once=off, "
                        + "hushfacebook_original_audio=off, hushfacebook_hide_reel_search_pill=off, "
                        + "hushfacebook_hide_viewer_top_buttons=off, hushfacebook_hide_reels_tab_title=off, "
                        + "hushfacebook_hide_viewer_back_button=off, hushfacebook_burn_in_guard=OFF, "
                        + "hushfacebook_burn_in_wait=FIVE_SECONDS, hushfacebook_burn_in_level=25, "
                        + "hushfacebook_burn_in_stay_dim=off, hushfacebook_burn_in_tap_back=off, hushfacebook_burn_in_fade=off, "
                        + "hushfacebook_gray_reels=off, hushfacebook_reels_minutes=off, hushfacebook_hide_reel_counts=off, "
                        + "hushfacebook_short_reel_counts=off, hushfacebook_short_reel_counts_whole=off, "
                        + "hushfacebook_reel_button_row=off, hushfacebook_reel_button_accent=off, hushfacebook_hide_reel_save_button=off, "
                        + "hushfacebook_hide_reel_whatsapp_button=off, hushfacebook_hide_reel_like_button=off, "
                        + "hushfacebook_hide_reel_comment_button=off, hushfacebook_hide_reel_repost_button=off, "
                        + "hushfacebook_hide_reel_share_button=off, "
                        + "hushfacebook_show_reel_comment_button=off, hushfacebook_long_video_buttons=off, "
                        + "hushfacebook_show_reel_post_date=off, "
                        + "hushfacebook_reel_post_date_style=AGO, hushfacebook_reel_post_date_after_caption=off, hushfacebook_hide_reel_new_for_you=off, "
                        + "hushfacebook_hide_reel_sound_button=off, hushfacebook_reel_speaker_above_menu=off, "
                        + "hushfacebook_hide_reel_audio_line=off, hushfacebook_hide_reel_ai_label=off, hushfacebook_hide_reel_support_label=off, "
                        + "hushfacebook_hide_video_button_circles=off, hushfacebook_hide_video_skip_buttons=off, "
                        + "hushfacebook_video_speaker_above_play=off, hushfacebook_hide_reel_hashtags=off, "
                        + "hushfacebook_hide_slow_connection_message=off, hushfacebook_hide_up_next=off, "
                        + "hushfacebook_hide_reel_fullscreen_pill=off, hushfacebook_hide_feed_video_buttons=off, hushfacebook_feed_videos_alone=off, "
                        + "hushfacebook_shared_reels_alone=off, hushfacebook_hide_shared_reel_friend_sheet=off, hushfacebook_watch_again_in_place=off, "
                        + "hushfacebook_saved_videos_in_player=off, hushfacebook_saved_collections_az=off, "
                        + "hushfacebook_saved_videos_in_order=off, "
                        + "hushfacebook_saved_videos_stay_on_end=off, hushfacebook_saved_posts_in_row=off, hushfacebook_saved_posts_slide=off, "
                        + "hushfacebook_feed_reels_row_in_order=off, "
                        + "hushfacebook_skip_still_watching=off, hushfacebook_fill_reels=off, "
                        + "hushfacebook_fill_every_reel=off, hushfacebook_reel_ambient=off, hushfacebook_pinch_hide_reel_details=off, "
                        + "hushfacebook_play_feed_reels_whole=off, hushfacebook_uncropped_feed_reels=off, "
                        + "hushfacebook_reels_behind_tab_bar=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DECLUTTER), false).get(0));
        // Share sheet items is set by its list, and its group switch is saved beside it.
        Settings.HIDE_SHARE_GROUP_BUTTONS.save(true);
        assertEquals("Share sheet items: set by its list (hushfacebook_hidden_share_items=, "
                        + "hushfacebook_hide_share_group_buttons=on, hushfacebook_hide_share_people_row=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.SHARE_SHEET_ITEMS), false).get(0));
        assertEquals("Share sheet items: disabled while paused (saved hushfacebook_hidden_share_items=, "
                        + "hushfacebook_hide_share_group_buttons=on, hushfacebook_hide_share_people_row=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.SHARE_SHEET_ITEMS), true).get(0));
        Settings.HIDE_SHARE_GROUP_BUTTONS.resetToDefault();
        // Post menu items is set by its list, and 3-dot menu order, Open the full post menu and Frosted post menu are
        // saved beside it (#705, #629, #641).
        Settings.MENU_ORDER.save("DOWNLOAD;COPY_CAPTION");
        assertEquals("Post menu items: set by its list (hushfacebook_hidden_post_menu_items=, "
                        + "hushfacebook_menu_order=DOWNLOAD;COPY_CAPTION, "
                        + "hushfacebook_full_post_menu=off, hushfacebook_frosted_post_menu=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.POST_MENU_ITEMS), false).get(0));
        Settings.MENU_ORDER.resetToDefault();
        // Fold long text is set by its lists, and the comments' and reel captions' lists are saved beside the posts' (#497, #506).
        assertEquals("Fold long text: set by its list (hushfacebook_fold_post_text=FACEBOOK, hushfacebook_fold_comments=FACEBOOK, "
                        + "hushfacebook_fold_reel_captions=FACEBOOK)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.FOLD_LONG_TEXT), false).get(0));
        Settings.FOLD_COMMENTS.save(FoldLines.TEN);
        Settings.FOLD_REEL_CAPTIONS.save(FoldLines.TWO);
        assertEquals("Fold long text: disabled while paused (saved hushfacebook_fold_post_text=FACEBOOK, "
                        + "hushfacebook_fold_comments=TEN, hushfacebook_fold_reel_captions=TWO)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.FOLD_LONG_TEXT), true).get(0));
        Settings.FOLD_COMMENTS.resetToDefault();
        Settings.FOLD_REEL_CAPTIONS.resetToDefault();
        // Video buffer is set by its list, and a pause hands the sizes back to Facebook (#526).
        assertEquals("Video buffer: set by its list (hushfacebook_video_buffer=FACEBOOK)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_BUFFER), false).get(0));
        Settings.VIDEO_BUFFER.save(BufferSize.MAXIMUM);
        assertEquals("Video buffer: disabled while paused (saved hushfacebook_video_buffer=MAXIMUM)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_BUFFER), true).get(0));
        Settings.VIDEO_BUFFER.resetToDefault();
        // Text and splash colors is set by its six codes, and any one of them off Facebook's own runs it (#721).
        assertEquals("Text and splash colors: set by its list (hushfacebook_post_text_color=, hushfacebook_name_color=, "
                        + "hushfacebook_story_name_color=, hushfacebook_button_color=, hushfacebook_count_color=, "
                        + "hushfacebook_splash_logo_color=)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.TEXT_COLORS), false).get(0));
        assertFalse(PatchFamily.TEXT_COLORS.switchedOn());
        Settings.SPLASH_LOGO_COLOR.save("#2ECC71");
        assertTrue(PatchFamily.TEXT_COLORS.switchedOn());
        assertEquals("Text and splash colors: disabled while paused (saved hushfacebook_post_text_color=, hushfacebook_name_color=, "
                        + "hushfacebook_story_name_color=, hushfacebook_button_color=, hushfacebook_count_color=, "
                        + "hushfacebook_splash_logo_color=#2ECC71)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.TEXT_COLORS), true).get(0));
        Settings.SPLASH_LOGO_COLOR.resetToDefault();
        // The theme runs with its switches off, and paused: only Black cards and the lines step back.
        assertEquals("AMOLED black theme: on (hushfacebook_amoled_black=on, hushfacebook_amoled_flat_cards=off, "
                        + "hushfacebook_amoled_feed_gaps=off); stays in while paused: AMOLED black theme",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.AMOLED_THEME), false).get(0));
        Settings.AMOLED_FLAT_CARDS.save(true);
        assertEquals("AMOLED black theme: on, its other switches off while paused (saved hushfacebook_amoled_black=on, "
                        + "hushfacebook_amoled_flat_cards=on, hushfacebook_amoled_feed_gaps=off); stays in while paused: "
                        + "AMOLED black theme",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.AMOLED_THEME), true).get(0));
        Settings.AMOLED_FLAT_CARDS.resetToDefault();
        // Its own switch gives Facebook's dark gray back at the next start (#704), paused or not.
        Settings.AMOLED_BLACK.save(false);
        assertEquals("AMOLED black theme: disabled by its switch (hushfacebook_amoled_black=off, "
                        + "hushfacebook_amoled_flat_cards=off, hushfacebook_amoled_feed_gaps=off); stays in while paused: "
                        + "AMOLED black theme",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.AMOLED_THEME), false).get(0));
        Settings.AMOLED_BLACK.resetToDefault();
        // The reel button has a switch now, so the report says what it's set to.
        assertEquals("Download any reel: on (hushfacebook_download_reels=on, hushfacebook_show_reel_download_button=on, "
                        + "hushfacebook_reel_cast_button=off, hushfacebook_reel_not_interested_button=off, hushfacebook_copy_reel_caption=on, "
                        + "hushfacebook_queue_reel_saves=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        Settings.SHOW_REEL_DOWNLOAD_BUTTON.save(false);
        assertEquals("Download any reel: on (hushfacebook_download_reels=on, hushfacebook_show_reel_download_button=off, "
                        + "hushfacebook_reel_cast_button=off, hushfacebook_reel_not_interested_button=off, hushfacebook_copy_reel_caption=on, "
                        + "hushfacebook_queue_reel_saves=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        Settings.SHOW_REEL_DOWNLOAD_BUTTON.resetToDefault();
        // Copy caption saves nothing, so with downloads off it still keeps the patch on (#240).
        Settings.DOWNLOAD_REELS.save(false);
        assertEquals("Download any reel: on (hushfacebook_download_reels=off, hushfacebook_show_reel_download_button=on, "
                        + "hushfacebook_reel_cast_button=off, hushfacebook_reel_not_interested_button=off, hushfacebook_copy_reel_caption=on, "
                        + "hushfacebook_queue_reel_saves=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        Settings.COPY_REEL_CAPTION.save(false);
        assertEquals("Download any reel: disabled by its switch (hushfacebook_download_reels=off, "
                        + "hushfacebook_show_reel_download_button=on, hushfacebook_reel_cast_button=off, hushfacebook_reel_not_interested_button=off, "
                        + "hushfacebook_copy_reel_caption=off, hushfacebook_queue_reel_saves=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        // The queue (#449) is an option of the reel's Download button: on alone, it saves nothing.
        Settings.QUEUE_REEL_SAVES.save(true);
        assertEquals("Download any reel: disabled by its switch (hushfacebook_download_reels=off, "
                        + "hushfacebook_show_reel_download_button=on, hushfacebook_reel_cast_button=off, hushfacebook_reel_not_interested_button=off, "
                        + "hushfacebook_copy_reel_caption=off, hushfacebook_queue_reel_saves=on)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        Settings.QUEUE_REEL_SAVES.resetToDefault();
        // Neither does the Cast button (#182), so on alone it keeps the patch on too.
        Settings.REEL_CAST_BUTTON.save(true);
        assertEquals("Download any reel: on (hushfacebook_download_reels=off, hushfacebook_show_reel_download_button=on, "
                        + "hushfacebook_reel_cast_button=on, hushfacebook_reel_not_interested_button=off, hushfacebook_copy_reel_caption=off, "
                        + "hushfacebook_queue_reel_saves=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.REEL_DOWNLOAD), false).get(0));
        Settings.REEL_CAST_BUTTON.resetToDefault();
        Settings.COPY_REEL_CAPTION.resetToDefault();
        Settings.DOWNLOAD_REELS.resetToDefault();
        // So has the video menu's item, and a pause takes it out whole.
        // Its copied-link offer is an option of that item: on alone, it doesn't turn the patch on.
        Settings.DOWNLOAD_VIDEOS.save(true);
        assertEquals("Download any video: on (hushfacebook_download_videos=on, hushfacebook_clipboard_download=off, hushfacebook_post_menu_download_first=off, hushfacebook_open_in_another_app=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_DOWNLOAD), false).get(0));
        assertEquals("Download any video: disabled while paused (saved hushfacebook_download_videos=on, "
                        + "hushfacebook_clipboard_download=off, hushfacebook_post_menu_download_first=off, hushfacebook_open_in_another_app=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_DOWNLOAD), true).get(0));
        Settings.DOWNLOAD_VIDEOS.save(false);
        Settings.CLIPBOARD_DOWNLOAD.save(true);
        assertEquals("Download any video: disabled by its switch (hushfacebook_download_videos=off, "
                        + "hushfacebook_clipboard_download=on, hushfacebook_post_menu_download_first=off, hushfacebook_open_in_another_app=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.VIDEO_DOWNLOAD), false).get(0));
        Settings.DOWNLOAD_VIDEOS.resetToDefault();
        Settings.CLIPBOARD_DOWNLOAD.resetToDefault();
        // The Menu's four groups, its Create Facebook Page row, Settings and privacy's fold, its Muse
        // card and its Meta AI shortcut have a switch each, and the report names all eight.
        Settings.HIDE_MENU_ALSO_FROM_META.save(false);
        assertEquals("Hide Menu promotions: on (hushfacebook_hide_menu_upgrades=on, "
                        + "hushfacebook_hide_menu_also_from_meta=off, hushfacebook_hide_menu_help=off, "
                        + "hushfacebook_hide_menu_shortcuts=off, hushfacebook_hide_menu_create_page=off, "
                        + "hushfacebook_keep_menu_settings_expanded=off, hushfacebook_hide_menu_muse=on, "
                        + "hushfacebook_hide_menu_meta_ai=off, hushfacebook_open_menu_see_more=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.MENU_PROMOTIONS), false).get(0));
        // Every notification switch starts off, so the patch reads off until one of them is turned on.
        assertEquals("Block promotional notifications: disabled by its switch ("
                        + "hushfacebook_block_trending_video_notifications=off, hushfacebook_block_memory_notifications=off, "
                        + "hushfacebook_block_birthday_notifications=off, hushfacebook_block_highlight_notifications=off, "
                        + "hushfacebook_block_people_you_may_know_notifications=off, "
                        + "hushfacebook_block_nearby_notifications=off, "
                        + "hushfacebook_block_account_setup_notifications=off, "
                        + "hushfacebook_block_group_activity_notifications=off, hushfacebook_block_event_notifications=off, "
                        + "hushfacebook_block_live_video_notifications=off, hushfacebook_block_reaction_notifications=off, "
                        + "hushfacebook_notification_quiet_hours=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.PROMO_NOTIFICATIONS), false).get(0));
        // Quiet hours only narrows the kinds that are on, so on its own the patch still reads off.
        Settings.NOTIFICATION_QUIET_HOURS.save(true);
        assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.PROMO_NOTIFICATIONS), false).get(0)
                .startsWith("Block promotional notifications: disabled by its switch ("));
        Settings.BLOCK_EVENT_NOTIFICATIONS.save(true);
        assertTrue(PatchFamily.reportLines(EnumSet.of(PatchFamily.PROMO_NOTIFICATIONS), false).get(0)
                .startsWith("Block promotional notifications: on ("));
        Settings.NOTIFICATION_QUIET_HOURS.resetToDefault();
        Settings.BLOCK_EVENT_NOTIFICATIONS.resetToDefault();
        // Opening Messenger from the icon, leaving calls and chats to it and opening chats in it
        // each work without the others, so any one on turns the patch on, and a pause takes all out.
        assertEquals("Open Messenger from the top bar: disabled by its switch (hushfacebook_open_messenger_app=off, "
                        + "hushfacebook_leave_calls_and_chats_to_messenger=off, hushfacebook_open_chats_in_messenger=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.MESSENGER_ICON), false).get(0));
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        assertEquals("Open Messenger from the top bar: on (hushfacebook_open_messenger_app=off, "
                        + "hushfacebook_leave_calls_and_chats_to_messenger=on, hushfacebook_open_chats_in_messenger=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.MESSENGER_ICON), false).get(0));
        assertEquals("Open Messenger from the top bar: disabled while paused (saved hushfacebook_open_messenger_app=off, "
                        + "hushfacebook_leave_calls_and_chats_to_messenger=on, hushfacebook_open_chats_in_messenger=off)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.MESSENGER_ICON), true).get(0));
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.resetToDefault();
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertEquals("Open Messenger from the top bar: on (hushfacebook_open_messenger_app=off, "
                        + "hushfacebook_leave_calls_and_chats_to_messenger=off, hushfacebook_open_chats_in_messenger=on)",
                PatchFamily.reportLines(EnumSet.of(PatchFamily.MESSENGER_ICON), false).get(0));
        Settings.OPEN_CHATS_IN_MESSENGER.resetToDefault();
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.resetToDefault();

        List<String> paused = PatchFamily.reportLines(build, true);
        assertEquals("Hide sponsored posts: disabled while paused (saved "
                + "hushfacebook_hide_sponsored_posts=on, hushfacebook_hide_promoted_posts=off)", paused.get(0));
        assertEquals("Hide sponsored reels: disabled while paused (saved "
                + "hushfacebook_hide_sponsored_reels=on); stays in while paused: Part of the Reels ad blocking",
                paused.get(1));
        assertEquals("a patch with no switch reads the same paused", running.get(2), paused.get(2));
        assertEquals(running.get(3), paused.get(3));

        // Both of a family's switches off is the family off; one of them on keeps it on above.
        Settings.HIDE_SPONSORED_POSTS.save(false);
        assertEquals("Hide sponsored posts: disabled by its switch (hushfacebook_hide_sponsored_posts=off, "
                + "hushfacebook_hide_promoted_posts=off)", PatchFamily.reportLines(build, false).get(0));
    }

    /**
     * A paused export marks the Hook status lines of the families a switch runs, and leaves the
     * ones with no switch alone: they keep working, and a mark would tell a reader otherwise.
     */
    @Test
    public void aPausedExportMarksOnlyTheFamiliesASwitchRuns() {
        HookStatus.clear();
        PatchFamily.registerDiagnostics();
        HookStatus.invoked(FamilyNames.SPONSORED_POSTS);
        HookStatus.invoked(FamilyNames.AMOLED_THEME);

        List<String> lines = HookStatus.report(" (paused)");
        assertTrue(String.join("\n", lines),
                lines.contains("Hide sponsored posts: invoked 1, 0 found, 0 missing (paused)"));
        assertTrue(String.join("\n", lines), lines.contains("AMOLED black theme: invoked 1, 0 found, 0 missing"));
    }

    /** The section goes through the redactor like every other one, and has to come out whole. */
    @Test
    public void theExportCarriesTheSectionWhole() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        LogBufferManager.registerReportSection(PatchFamily.REPORT);
        // A paused process always makes a report, so nothing else has to go wrong first.
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);

        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("\n[PATCHES]\n"));
        assertTrue(report, report.contains("what was set when patching stays in"));
        for (String line : PatchFamily.reportLines(EnumSet.allOf(PatchFamily.class), true)) {
            assertTrue("the export changed or lost \"" + line + "\":\n" + report, report.contains("\n" + line + "\n"));
        }
    }

    /**
     * The patches in patches-list.json that Facebook takes. Facebook Lite's patches share the list
     * and have a package of their own, and no switch in these settings.
     */
    private static JSONArray facebookPatches() throws Exception {
        JSONArray all = new JSONObject(new String(Files.readAllBytes(patchesList().toPath()),
                StandardCharsets.UTF_8)).getJSONArray("patches");
        JSONArray facebook = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject packages = all.getJSONObject(i).optJSONObject("compatiblePackages");
            if (packages != null && packages.has("com.facebook.katana")) facebook.put(all.getJSONObject(i));
        }
        assertTrue("no patch in patches-list.json is Facebook's", facebook.length() > 0);
        return facebook;
    }

    /** patches-list.json at the repository root, found from wherever Gradle runs the test. */
    private static File patchesList() {
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            File candidate = new File(dir, "patches-list.json");
            if (candidate.isFile()) return candidate;
        }
        throw new AssertionError("no patches-list.json above " + new File("").getAbsolutePath());
    }

    /**
     * Four reports were "it's on and nothing happened" (#774, #772, #701, #778). The report names
     * each family in this build with a switch on whose hooks never ran under any name they report
     * with, and leaves out families with every switch off, with no switch, or not in the build.
     */
    @Test
    public void theReportNamesTheFamiliesSwitchedOnThatNeverRan() {
        Set<PatchFamily> build = EnumSet.of(PatchFamily.SPONSORED_POSTS, PatchFamily.SPONSORED_REELS,
                PatchFamily.SUGGESTED_POSTS, PatchFamily.SPONSORED_SEARCH, PatchFamily.KEEP_FEED_VIDEOS_MUTED,
                PatchFamily.AD_PREFETCH);
        Settings.HIDE_SPONSORED_SEARCH_RESULTS.save(true);
        // Bound, never invoked.
        HookStatus.bound(FamilyNames.SPONSORED_REELS, "reel ads");
        // Invoked under a longer name of its own.
        HookStatus.invoked(FamilyNames.SUGGESTED_POSTS_PROFILE);
        HookStatus.invoked(FamilyNames.SPONSORED_SEARCH);
        // Every switch off, though it never ran either.
        assertFalse(Settings.KEEP_FEED_VIDEOS_MUTED.savedValue());
        assertEquals(Arrays.asList("Hide sponsored posts", "Hide sponsored reels"), PatchFamily.neverRanLines(build, false));

        HookStatus.invoked(FamilyNames.SPONSORED_POSTS);
        HookStatus.invoked(FamilyNames.SPONSORED_REELS);
        assertEquals(Arrays.asList("none"), PatchFamily.neverRanLines(build, false));
        assertEquals(Arrays.asList("paused: every switch takes Facebook's own path, so none is listed"),
                PatchFamily.neverRanLines(build, true));
        assertEquals("ON, NEVER RAN THIS SESSION", PatchFamily.NEVER_RAN.title());
        assertFalse("it goes with Hook status", PatchFamily.NEVER_RAN.isAppState());
    }

    /**
     * One line per screen whose form tells reports apart, in the order of the reports, none seen until
     * it's reached, and for Sent requests why it can't be while Review sent requests is off (pass 9).
     */
    @Test
    public void theScreenFormsSectionHasALinePerScreen() {
        HookStatus.forgetScreenForms();
        try {
            assertEquals("SCREEN FORMS SEEN", PatchFamily.SCREEN_FORMS.title());
            assertTrue("it shows with Debug logging off and every filter", PatchFamily.SCREEN_FORMS.isAppState());
            assertFalse(Settings.CANCEL_SENT_REQUESTS.get());
            assertEquals(Arrays.asList("Search: none seen",
                    "Sent requests: none seen, read only while Review sent requests is on", "Groups tab: none seen",
                    "Top bar logo: none seen", "Tab bar: none seen"), PatchFamily.SCREEN_FORMS.lines());
            Settings.CANCEL_SENT_REQUESTS.save(true);
            HookStatus.screenForm(FamilyNames.SCREEN_TAB_BAR, null);
            HookStatus.screenForm(FamilyNames.SCREEN_SEARCH, "wrapped rows");
            assertEquals(Arrays.asList("Search: wrapped rows", "Sent requests: none seen", "Groups tab: none seen",
                    "Top bar logo: none seen", "Tab bar: unknown"), PatchFamily.SCREEN_FORMS.lines());
            HookStatus.screenForm(FamilyNames.SCREEN_SENT_REQUESTS, "none listed");
            assertEquals("Sent requests: none listed", PatchFamily.SCREEN_FORMS.lines().get(1));
        } finally {
            Settings.CANCEL_SENT_REQUESTS.resetToDefault();
            HookStatus.forgetScreenForms();
        }
    }
}
