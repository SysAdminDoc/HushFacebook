/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.SOURCE_ADDRESS;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.SOURCE_URL;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.STAYS_WHILE_PAUSED;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.amoledSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.info;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.mark;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subheading;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.accentRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.settingsLanguageRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.textSizeRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.toggle;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.text.Layout;
import android.text.util.Linkify;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Set;

import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.OpenScreen;
import app.morphe.extension.facebook.navigation.HiddenTabs;
import app.morphe.extension.facebook.navigation.TabBadges;
import app.morphe.extension.facebook.coexist.MessengerLinkCheck;
import app.morphe.extension.facebook.settings.SettingsRows.BackupRow;
import app.morphe.extension.facebook.settings.SettingsRows.ClearRow;
import app.morphe.extension.facebook.settings.SettingsRows.ExportRow;
import app.morphe.extension.facebook.settings.SettingsRows.FontRow;
import app.morphe.extension.facebook.settings.SettingsRows.PictureRow;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.theme.AmoledSwitch;
import app.morphe.extension.facebook.theme.AmoledTheme;
import app.morphe.extension.facebook.theme.MarkColors;
import app.morphe.extension.facebook.theme.MaterialYouSwitch;
import app.morphe.extension.facebook.theme.TextColors;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.ClearLogBufferPreference;
import app.morphe.extension.shared.settings.preference.ExportDiagnosticReportPreference;

/**
 * The category pages about Hushfacebook itself: Updates, Tabs and navigation, Appearance, Built-in
 * changes, Pause, backup and diagnostics, and About. Each method adds its section to the page
 * {@link HushfacebookPreferenceFragment#initialize} builds, and leaves it out when the build has none of
 * its patches, but for the sections every build has.
 */
@SuppressWarnings("deprecation")
final class HushfacebookPages {
    private HushfacebookPages() {
    }

    /** Updates, in every build, with the release check. */
    static void updates(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        // In every build: the release check is the settings entry's own, not a patch's. Its switch
        // is one Pause turns off, so it sits above the Pause row with the rest.
        PreferenceCategory updates = category(screen, L10n.t("Updates"));
        if (build.contains(PatchFamily.UPDATE_PROMPTS)) {
            updates.addPreference(toggle(context, Settings.STOP_UPDATE_PROMPTS,
                    L10n.t("Stops update nagging through Meta App Manager and hides chat promotions for older versions. A "
                            + "patched Facebook can't use Meta's updates anyway.")));
        }
        updates.addPreference(toggle(context, Settings.CHECK_FOR_RELEASES,
                L10n.t("Once a day, when Facebook starts, checks GitHub for a newer Hushfacebook and tells you at the top "
                        + "of this page. Nothing downloads on its own.")));
        updates.addPreference(page.checkNowRow(context));
        ReleaseCheck.watch(page);
    }

    /**
     * Tabs and navigation: where the tab bar goes and what it does as you scroll, the top bar's
     * buttons, the tabs to hide and the dots on them. Left out when the build has none of them.
     */
    static void tabs(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (!build.contains(PatchFamily.BOTTOM_TAB_BAR) && !build.contains(PatchFamily.HIDDEN_TABS)
                && !build.contains(PatchFamily.TAB_BADGES)) {
            return;
        }
        PreferenceCategory tabs = category(screen, L10n.t("Tabs and navigation"));
        if (build.contains(PatchFamily.BOTTOM_TAB_BAR)) {
            subheading(tabs, L10n.t("Tab bar"));
            // Facebook places the tab bar, and adds it to the views that scroll away, as its main
            // screen starts, so both choices wait for a restart. Each row saves its two switches.
            tabs.addPreference(TabBarChoices.row(page, context, TabBarChoices.Pair.POSITION));
            tabs.addPreference(TabBarChoices.row(page, context, TabBarChoices.Pair.SCROLLING));
            // Facebook decides on its big screen layout as its main screen starts, so a change waits for a restart.
            tabs.addPreference(toggle(context, Settings.PHONE_LAYOUT_ON_BIG_SCREENS,
                    L10n.t("A tablet or an unfolded phone gets the layout Facebook uses on a phone, so the tab bar choices "
                            + "above work on the big screen too. Facebook's wider big screen layout goes away. Off by "
                            + "default, since it hasn't been tried on a big screen yet. Restart Facebook to see the "
                            + "change.")));
            tabs.addPreference(toggle(context, Settings.TABLET_LAYOUT_ON_BIG_SCREENS,
                    L10n.t("A tablet or an unfolded phone gets the layout Facebook made for big screens, even if your "
                            + "account hasn't been given it yet. A phone keeps its own layout. It can't be on with Phone "
                            + "layout on big screens. Off by default, since it hasn't been tried on a big screen yet. "
                            + "Restart Facebook to see the change.")));
            // Facebook pads the Reels page for the bar as the page is set up, so a change waits for a restart.
            tabs.addPreference(toggle(context, Settings.HIDE_REELS_TAB_BAR,
                    L10n.t("The tab bar goes away while the Reels tab is open, and the reel gets the whole screen. "
                            + "The other tabs keep the bar. Restart Facebook to see the change.")));
            // Facebook restyles the bar each time a tab is selected, so a change shows on the next tab.
            tabs.addPreference(toggle(context, Settings.HIDE_TAB_BAR_LINE,
                    L10n.t("The thin line Facebook draws along the edge of the tab bar goes away on every tab. "
                            + "Tap a tab to see the change.")));
            // Asked as each group's page comes to the front, so a change shows on the next group opened.
            tabs.addPreference(toggle(context, Settings.TAB_BAR_IN_GROUPS,
                    L10n.t("A group you open keeps the tab bar along the bottom, so a tap takes you straight to another "
                            + "tab. Works while the tab bar is at the bottom. Open a group to see the change.")));
            // Asked on each long press, so a change shows on the next one.
            tabs.addPreference(toggle(context, Settings.PROFILE_TAB_ACTIVITY_LOG,
                    L10n.t("Press and hold the profile tab to open your Activity log instead of switching accounts. "
                            + "On accounts with a Menu tab in its place, that tab does it. You can still switch "
                            + "accounts from the Menu.")));
            // Asked on each long press, so a change shows on the next one.
            tabs.addPreference(toggle(context, Settings.HOME_TAB_SETTINGS,
                    L10n.t("Press and hold the Home tab to open these settings. A tap on Home works as before. "
                            + "With this off, Facebook treats holding Home as a tap.")));
            // Hide posts older than is Hide posts by words' list, so this one comes with it. Asked
            // on each long press, so a change shows on the next one.
            if (build.contains(PatchFamily.POST_WORDS)) {
                tabs.addPreference(toggle(context, Settings.HOME_TAB_POST_AGE,
                        L10n.f("Press and hold the Home tab to choose %1$s from a short list over your feed, and "
                                + "Home loads again with it. If holding Home opens these settings too, they're the "
                                + "list's last row.", L10n.isolate(L10n.t("Hide posts older than")))));
            }
            // Facebook builds the tab bar as the main screen starts, so this waits for a restart.
            tabs.addPreference(toggle(context, Settings.SEARCH_TAB,
                    L10n.t("Puts Facebook's own Search tab in the tab bar, before the last tab, and takes the search "
                            + "button out of the top bar. Some accounts already get this tab from Facebook. Restart "
                            + "Facebook to see the change.")));
            // Asked as the Search tab opens and on each tap on it (#721).
            tabs.addPreference(toggle(context, Settings.SEARCH_TAB_KEYBOARD_ON_TAP,
                    L10n.t("With Search tab on, tapping the tab only opens it. Tap it again to start typing. Off, the "
                            + "keyboard comes up every time you open the tab."))
                    .needs(Settings.SEARCH_TAB));
            // Facebook reads the tab's icon as it builds the tab bar, so this waits for a restart.
            tabs.addPreference(toggle(context, Settings.SEARCH_TAB_CLASSIC_ICON,
                    L10n.t("With Search tab on, the tab shows the plain magnifying glass from the top bar instead of "
                            + "Facebook's newer search icon. Restart Facebook to see the change."))
                    .needs(Settings.SEARCH_TAB));
            // Facebook builds the tab bar as the main screen starts, so this waits for a restart.
            tabs.addPreference(toggle(context, Settings.CLASSIC_TABS,
                    L10n.t("For accounts Facebook moved to Reels first with a Feed tab and the profile where Menu was. "
                            + "Home goes back first with its house, Reels second, and Menu back in the tab bar, with "
                            + "the Facebook logo in the top bar again. Your profile stays a tap away in Menu. Restart "
                            + "Facebook to see the change.")));
            // Facebook builds the tab bar as the main screen starts, so this waits for a restart (#724).
            tabs.addPreference(toggle(context, Settings.CLASSIC_TABS_KEEP_PROFILE,
                    L10n.t("With Classic Home and Menu tabs on, your profile keeps its tab at the end of the bar and "
                            + "Menu stays a button in the top bar, the way accounts without the newer layout have it. "
                            + "Restart Facebook to see the change.")));
            subheading(tabs, L10n.t("Top bar"));
            // Asked each time Facebook moves the top bar, so it takes effect on the next scroll.
            tabs.addPreference(toggle(context, Settings.KEEP_TOP_BAR,
                    L10n.t("The top bar with search and Messenger stays put while you scroll down, instead of sliding away.")));
            // Facebook builds the top bar as the main screen starts, so these two wait for a restart.
            tabs.addPreference(toggle(context, Settings.HIDE_MESSENGER_BUTTON,
                    L10n.t("Takes the Messenger button out of the top bar, and the buttons beside it close up the gap. "
                            + "Restart Facebook to see the change.")));
            // The count is set each time Facebook updates it, so a change shows with the next count.
            tabs.addPreference(toggle(context, Settings.HIDE_MESSENGER_COUNT,
                    L10n.t("Keeps the Messenger button but drops the unread count on it.")));
            tabs.addPreference(toggle(context, Settings.HIDE_FACEBOOK_LOGO,
                    L10n.t("Hides the Facebook logo in the top bar. The empty spot is the same size and still opens "
                            + "Hushfacebook settings when you press and hold it. Restart Facebook to see the change.")));
            tabs.addPreference(toggle(context, Settings.HIDE_TOP_BAR,
                    L10n.t("Takes Home's whole top bar away, the space it took too, so the feed starts at the top of the "
                            + "screen. Everything in the bar goes with it, and with the tabs at the top they stay. Menu "
                            + "goes too, and every other tab still has it at the top. Hushfacebook settings still open "
                            + "from the shortcut on Facebook's app icon. Restart Facebook to see the change.")));
            tabs.addPreference(toggle(context, Settings.HIDE_CREATE_BUTTON,
                    L10n.t("Takes the + button for making a post, reel or story out of the top bar. "
                            + "Restart Facebook to see the change.")));
            tabs.addPreference(toggle(context, Settings.HIDE_SEARCH_BUTTON,
                    L10n.t("Takes the search button out of the top bar. Restart Facebook to see the change.")));
            tabs.addPreference(toggle(context, Settings.SEARCH_WITH_PICTURE,
                    L10n.t("Press and hold the search button to open Google Lens, then point the camera at something "
                            + "or pick a picture to find out what it is. The picture goes to Google, not Facebook. "
                            + "Restart Facebook to see the change.")));
        }
        if (build.contains(PatchFamily.HIDDEN_TABS)) {
            subheading(tabs, L10n.t("Tabs to hide"));
            // Facebook builds the tab bar once, so a change waits for a restart. The page stays in the
            // Menu, which is the side panel on some accounts, so the summary names the row that takes
            // it out of there too, where the build has it (#564).
            String summary = build.contains(PatchFamily.MENU_PROMOTIONS)
                    ? L10n.t("Removes this tab from the tab bar. Its page is still in the Menu, unless you pick it in "
                            + "Menu tiles to hide. Restart Facebook to see the change.")
                    : L10n.t("Removes this tab from the tab bar. Its page is still in the Menu. Restart Facebook to see the "
                            + "change.");
            for (HiddenTabs.Tab tab : HiddenTabs.Tab.values()) {
                tabs.addPreference(toggle(context, tab.setting(), summary));
            }
            // The tabs left on the bar, in the order you pick (#341). Also built once, so it waits too.
            tabs.addPreference(TabOrderRow.row(page, context));
        }
        if (build.contains(PatchFamily.TAB_BADGES)) {
            subheading(tabs, L10n.t("Dots and counts"));
            // The tab bar asks for each tab's count as it changes, so a change shows the next time it asks.
            for (TabBadges.Tab tab : TabBadges.Tab.values()) {
                tabs.addPreference(toggle(context, tab.setting(), tab == TabBadges.Tab.OTHER
                        ? L10n.t("No dot or count on Feeds, Gaming, Events and the other tabs not listed here. "
                                + "The Reels tab has its own switch.")
                        : tab == TabBadges.Tab.MENU
                        ? L10n.t("No dot or count on this tab, or by the arrow next to your name at the top of Menu "
                                + "and your profile. Menu still shows what's new when you open it.")
                        : L10n.t("No dot or count on this tab. Its page still shows what's new when you open it.")));
            }
            tabs.addPreference(toggle(context, Settings.HIDE_TAB_SPARKLES,
                    L10n.t("Hides the blue sparkles around Marketplace and other tabs. Dots and counts stay as you set them.")));
            tabs.addPreference(toggle(context, Settings.HIDE_APP_ICON_COUNT,
                    L10n.t("No number on Facebook's app icon. Notifications still arrive. Some launchers add their own count, "
                            + "which this can't remove.")));
        }
    }

    /**
     * Appearance, in every build for Text size and Refresh rate: the font, the emoji, the colors,
     * the bars, motion and the app icons.
     */
    static void appearance(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory appearance = category(screen, L10n.t("Appearance"));
        subheading(appearance, L10n.t("Text and emoji"));
        // Every build has it: the language these screens and Hushfacebook's messages come out in (#582).
        appearance.addPreference(settingsLanguageRow(context));
        // The settings entry's own, so every build has it. 100% is Facebook as it ships.
        appearance.addPreference(textSizeRow(context));
        if (build.contains(PatchFamily.SYSTEM_FONT)) {
            appearance.addPreference(toggle(context, Settings.USE_SYSTEM_FONT,
                    L10n.t("Draws Facebook's text in your phone's font, or in a font file you choose below. Restart Facebook to "
                            + "see the change.")));
            // The file the switch draws in, and, while one is picked, the way back to the phone's font.
            // The way back goes in once whatever is picked, so it keeps its place right after Font file
            // when a pick brings it back, rather than landing at the end of the section.
            FontRow choose = new FontRow(page, context, FontFilePreference.CHOOSE);
            choose.wayBack = new FontRow(page, context, FontFilePreference.PHONE_FONT);
            appearance.addPreference(choose);
            appearance.addPreference(choose.wayBack);
            choose.show();
        }
        if (build.contains(PatchFamily.SYSTEM_EMOJI)) {
            // The quick emoji picker keeps the first typeface it's given until Facebook restarts.
            appearance.addPreference(toggle(context, Settings.USE_SYSTEM_EMOJI,
                    L10n.t("Shows your phone's own emoji instead of Facebook's, or the ones in a font file you choose "
                            + "below. Reactions and stickers don't change. Restart Facebook to see the change.")));
            FontRow chooseEmoji = new FontRow(page, context, FontFilePreference.CHOOSE, FontFilePreference.Slot.EMOJI);
            chooseEmoji.wayBack = new FontRow(page, context, FontFilePreference.PHONE_FONT, FontFilePreference.Slot.EMOJI);
            appearance.addPreference(chooseEmoji);
            appearance.addPreference(chooseEmoji.wayBack);
            chooseEmoji.show();
        }
        subheading(appearance, L10n.t("Colors and theme"));
        // The theme as this start runs it: the switch is read once, as Facebook starts (D#527).
        boolean materialYou = build.contains(PatchFamily.MATERIAL_YOU_THEME) && MaterialYouSwitch.switchedOn();
        if (build.contains(PatchFamily.MATERIAL_YOU_THEME) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Its resources go back as Facebook starts, which needs Android 11's resource loaders (D#527).
            appearance.addPreference(toggle(context, Settings.MATERIAL_YOU,
                    L10n.t("Dark mode and this screen use colors from your wallpaper (blue on Android 11). Turn it off "
                            + "to go back to the old colors without patching again. Restart Facebook to see the change.")));
        }
        if (build.contains(PatchFamily.ACCENT_COLOR)) {
            // Colours Facebook asks for as each screen builds, so a change shows fully after a restart.
            appearance.addPreference(accentRow(page, context, materialYou));
            // Colours Facebook asks for as each screen builds, so a change shows fully after a restart (#721).
            appearance.addPreference(toggle(context, Settings.ACCENT_VERIFIED_BADGE,
                    L10n.t("The blue check beside a verified name takes your accent color too, where Facebook "
                            + "draws it with its theme colors. Restart Facebook to see the change.")));
        }
        if (build.contains(PatchFamily.MARK_COLORS)) {
            // Colours Facebook asks for as each screen builds, so a change shows fully after a restart.
            appearance.addPreference(page.markColorRow(context, MarkColors.Mark.BADGE));
            appearance.addPreference(page.markColorRow(context, MarkColors.Mark.MESSENGER));
            appearance.addPreference(page.markColorRow(context, MarkColors.Mark.LOGO));
            appearance.addPreference(page.markColorRow(context, MarkColors.Mark.TAB));
        }
        if (build.contains(PatchFamily.TEXT_COLORS)) {
            // Each part takes its colour as Facebook builds it, so a change shows fully after a restart (#721).
            for (TextColors.Part part : TextColors.Part.values()) {
                appearance.addPreference(page.textColorRow(context, part));
            }
        }
        if (build.contains(PatchFamily.FORCE_DARK_MODE)) {
            // Facebook asks for dark mode as each screen applies its theme, so a change shows fully after a restart.
            appearance.addPreference(toggle(context, Settings.FORCE_DARK_MODE,
                    L10n.t("Keeps Facebook dark no matter its own setting. Meant for tablets where Facebook has no Dark mode "
                            + "switch. Restart Facebook to see the change.")));
            // Asked as each picker's row draws (#806).
            appearance.addPreference(toggle(context, Settings.READABLE_PICKERS,
                    L10n.t("Some filters, like the age range in Dating, keep dark text on Facebook's dark pages. This "
                            + "makes it light. Light mode stays the same.")));
        }
        if (build.contains(PatchFamily.AMOLED_THEME)) {
            // Its resources go back as Facebook starts, which needs Android 11's resource loaders, and
            // Material You running keeps it on, as it recolours the same greys (#704).
            if (!materialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                appearance.addPreference(toggle(context, Settings.AMOLED_BLACK,
                        L10n.t("Black, or your Background color, in dark mode. Turn it off for Facebook's own dark gray "
                                + "without patching again. Restart Facebook to see the change.")));
            }
            // Read once as Facebook starts (#214). Material You recolours the same greys, light mode's too,
            // so it has neither row while it's switched on.
            if (!materialYou) {
                appearance.addPreference(page.backgroundRow(context));
                appearance.addPreference(page.lightBackgroundRow(context));
            }
            // Colours Facebook asks for as each screen builds, so a change shows fully after a restart.
            appearance.addPreference(toggle(context, Settings.AMOLED_FLAT_CARDS,
                    L10n.t("Cards and menus take the page's own color instead of the near black that sets them apart. "
                            + "Buttons and search fields keep a dark gray fill, so you can still see them. Restart "
                            + "Facebook to see the change.")));
            // Rows read it as they draw, so the next posts that scroll in show it.
            appearance.addPreference(toggle(context, Settings.AMOLED_FEED_GAPS,
                    L10n.t("A thin gray line between posts in the feed, so posts without photos don't run together on "
                            + "the black page.")));
        } else if (!materialYou) {
            // Morphe Manager leaves the theme out unless it's picked, so dark mode staying gray says why (#275).
            appearance.addPreference(info(context, L10n.t(FamilyNames.AMOLED_THEME),
                    L10n.f("Not in this build, so dark mode stays Facebook's dark gray. Morphe Manager doesn't pick it "
                            + "by default. Turn on Expert mode in Manager, choose the %1$s patch and patch again.",
                            L10n.isolate(FamilyNames.AMOLED_THEME))));
        }
        subheading(appearance, L10n.t("Screen and motion"));
        // The settings entry's own, so every build has it. Asked as each Facebook screen comes back (#480).
        appearance.addPreference(HushfacebookPreferenceFragment.refreshRateRow(context));
        if (build.contains(PatchFamily.BOTTOM_TAB_BAR)) {
            // Asked as each frame of the main screen draws, so a change shows right away, except on
            // a kept tab bar, where the page's restart row says the change waits (#250).
            appearance.addPreference(toggle(context, Settings.TRANSLUCENT_BARS,
                    L10n.t("The top bar and the tab bar turn see-through, so the feed shows through them as you scroll. "
                            + "On Android 12 and newer the feed behind them is blurred.")));
            // Asked as each frame draws too, so a new number shows when these settings close (#425).
            appearance.addPreference(HushfacebookPreferenceFragment.opacityRow(context));
            appearance.addPreference(HushfacebookPreferenceFragment.blurRow(context));
            // Asked as each frame of the main screen draws, with See-through bars on or off (discussion #674).
            appearance.addPreference(toggle(context, Settings.FEED_BEHIND_STATUS_BAR,
                    L10n.t("On Home, the feed runs on up behind the phone's status bar, so posts scroll under the clock "
                            + "and battery instead of stopping at a strip of the top bar's color. With See-through bars "
                            + "on, that strip is frosted like the bars. Needs Android 15 or newer.")));
            // Asked as each frame of the main screen draws, with See-through bars on or off (#671).
            ValueRows.TopBarColorRow topBarColor = page.topBarColorRow(context, false);
            ValueRows.TopBarColorRow topBarSecondColor = page.topBarColorRow(context, true);
            HushfacebookPreferenceFragment.pairTopBarColorRows(topBarColor, topBarSecondColor);
            appearance.addPreference(topBarColor);
            appearance.addPreference(topBarSecondColor);
            // Asked as each frame of the main screen draws, so a change shows right away (#344).
            appearance.addPreference(toggle(context, Settings.ROUNDED_TAB_BAR,
                    L10n.t("With the tab bar at the bottom, it gets round ends and sits a little smaller, just above "
                            + "the bottom of the screen, with a soft highlight behind the tab you're on.")));
            appearance.addPreference(HushfacebookPreferenceFragment.tabBarWidthRow(context));
            appearance.addPreference(HushfacebookPreferenceFragment.tabBarHeightRow(context));
            // Asked as each frame of the main screen draws, so a change shows right away (#596).
            appearance.addPreference(toggle(context, Settings.GLASS_TAB_BAR,
                    L10n.t("With Rounded tab bar on, the pill gets a light glass edge and a soft shadow, and the "
                            + "highlight behind the tab you're on slides over when you pick another tab.")));
            if (build.contains(PatchFamily.REEL_DECLUTTER)) {
                // Asked each time a player view is sized, so a change shows on the next reel (#793). Only
                // the player view moves: the cover Facebook shows over a reel that waits (Tap to play)
                // is its own layer, laid out where Facebook puts it.
                appearance.addPreference(toggle(context, Settings.REELS_BEHIND_TAB_BAR,
                        L10n.t("With See-through bars or Rounded tab bar on and the tabs at the bottom, a reel sits on "
                                + "the bottom edge of the screen, behind the tab bar, and Facebook's black band goes above "
                                + "it instead of under the caption. A reel waiting for a tap shows its cover where "
                                + "Facebook puts it until it plays. With Fill the screen with reels on, a reel that fills "
                                + "the screen already runs behind the tab bar, so this only moves the reels that don't fill it.")));
            }
            // Read on every touch, and the screen in front is watched as it changes (#744).
            appearance.addPreference(toggle(context, Settings.SLIDE_TAB_BAR,
                    L10n.t("Slide a finger sideways along the tab bar to move between tabs. Each tab opens as your "
                            + "finger gets to it, and the one under it stays open when you let go. A tap works as before.")));
            // Asked as the main screen gets its focus back, so a change shows when these settings close.
            appearance.addPreference(toggle(context, Settings.HIDE_STATUS_BAR,
                    L10n.t("Takes the phone's status bar, with the time and battery, off Facebook's main screen, so "
                            + "the app gets the whole screen. Swipe down from the top edge to see it for a moment.")));
            // Asked as Facebook pads the main screen for the status bar, which each tab change asks for (#745).
            appearance.addPreference(toggle(context, Settings.REELS_BELOW_CAMERA,
                    L10n.t("With Hide the status bar on, the Reels tab stops below the phone's camera instead of "
                            + "running up under it.")));
            // Asked as the main screen lays itself out and gets its focus back, so a change shows
            // when these settings close (#531).
            appearance.addPreference(toggle(context, Settings.CENTER_FEED_ON_BIG_SCREENS,
                    L10n.t("On a tablet or an unfolded phone, the feed and Facebook's other lists stay in a column down "
                            + "the middle of the screen instead of stretching from edge to edge. Reels keep the whole "
                            + "screen.")));
            // Read at each check, so a change shows when these settings close (discussion #752).
            appearance.addPreference(HushfacebookPreferenceFragment.feedColumnWidthRow(context));
            // Asked each time the Reels tab shows, so a change shows on the next visit to the tab.
            appearance.addPreference(toggle(context, Settings.LIGHT_REELS_TAB_BARS,
                    L10n.t("In light mode, the Reels tab keeps the same light status bar, top bar and tab bar as the "
                            + "other tabs, instead of turning them dark.")));
            // Asked each time Facebook picks the tab bar's colours (#641).
            appearance.addPreference(toggle(context, Settings.LIGHT_TAB_BAR_IN_DARK_MODE,
                    L10n.t("In dark mode, the tab bar keeps its light mode look, with dark icons. With See-through bars "
                            + "on, it turns into light frosted glass. The Reels tab keeps its dark tab bar.")));
        }
        if (build.contains(PatchFamily.CARRIER_BANNERS)) {
            // Asked each time Facebook shows its carrier banner, which it does as screens open and the mode changes.
            appearance.addPreference(toggle(context, Settings.HIDE_DATA_MODE_BANNER,
                    L10n.t("On carriers with Facebook Flex, hides the Data mode bar under the top bar and its button to "
                            + "buy mobile data.")));
            appearance.addPreference(toggle(context, Settings.HIDE_FREE_MODE_BANNER,
                    L10n.t("On carriers with Facebook Flex, hides the purple Free mode bar. That bar is also how you go "
                            + "back to Data mode, so turn this off when you want to switch.")));
        }
        if (build.contains(PatchFamily.HAPTICS)) {
            appearance.addPreference(toggle(context, Settings.TURN_OFF_HAPTICS,
                    L10n.t("Stops the small vibrations Facebook makes when you tap or swipe. Your keyboard and phone vibrations "
                            + "aren't affected.")));
        }
        if (build.contains(PatchFamily.SCREEN_TRANSITIONS)) {
            // Asked at each tap and each screen change, so a change shows from the next one.
            appearance.addPreference(toggle(context, Settings.TURN_OFF_SCREEN_TRANSITIONS,
                    L10n.t("Tabs, the Menu, photos and screens that open over Facebook appear at once instead of sliding or "
                            + "zooming in. Swiping between tabs still works.")));
            if (app.morphe.extension.facebook.misc.ScreenTransitions.hasPhotoBackgrounds()) {
                appearance.addPreference(toggle(context, Settings.BLACK_AROUND_PHOTOS,
                        L10n.t("Show plain black around full-screen photos instead of a blurred copy of the photo.")));
            }
        }
        subheading(appearance, L10n.t("App icon and header"));
        if (build.contains(PatchFamily.APP_ICON)) {
            // Asked as Facebook goes to the background, so a change shows once you leave it (#467).
            appearance.addPreference(HushfacebookPreferenceFragment.appIconRow(context));
            // Asked each time Facebook makes its task's description, so a change shows on the next
            // screen it opens (#697).
            appearance.addPreference(toggle(context, Settings.APP_ICON_IN_RECENTS,
                    L10n.t("The recent apps screen shows your home screen icon on Facebook's card, in place of "
                            + "Facebook's gray logo. It shows from the next screen Facebook opens.")));
        }
        if (build.contains(PatchFamily.HEADER_TEXT)) {
            // Facebook builds the Home header once, so a change waits for a restart.
            appearance.addPreference(HushfacebookPreferenceFragment.headerTextRow(context));
            // Your font draws in the file the system font patch's Font file row picks.
            appearance.addPreference(HushfacebookPreferenceFragment.headerFontRow(context,
                    build.contains(PatchFamily.SYSTEM_FONT)));
            appearance.addPreference(HushfacebookPreferenceFragment.logoEmojiRow(context));
            PictureRow picture = new PictureRow(page, context, HeaderPicturePreference.CHOOSE);
            picture.wayBack = new PictureRow(page, context, HeaderPicturePreference.REMOVE);
            // The Remove row goes in once, as Font file's way back does, so it keeps its place after a pick.
            appearance.addPreference(picture);
            // Hushfacebook's logo as the picture, when the settings patch put it in the app (#467).
            if (HeaderPicturePreference.logoId(context) != 0) {
                appearance.addPreference(new PictureRow(page, context, HeaderPicturePreference.LOGO));
            }
            appearance.addPreference(picture.wayBack);
            picture.show();
        }
        if (build.contains(PatchFamily.BOTTOM_TAB_BAR)) {
            // The main screen's frame asks for it, so a new picture shows when these settings close (#672).
            PictureRow feedPicture = new PictureRow(page, context, HeaderPicturePreference.FEED);
            feedPicture.wayBack = new PictureRow(page, context, HeaderPicturePreference.FEED_REMOVE);
            appearance.addPreference(feedPicture);
            appearance.addPreference(feedPicture.wayBack);
            feedPicture.show();
        }
        // The settings entry's own, so every build has them, and a pause leaves them as they are.
        // This screen reads them as it draws, so a change shows at once.
        subheading(appearance, L10n.t("Settings screen"));
        appearance.addPreference(toggle(context, Settings.CATEGORY_OWN_PAGE,
                L10n.t("Opens each section on a page of its own. Off, a section opens under its row.")));
        appearance.addPreference(toggle(context, Settings.CATEGORY_GRID,
                L10n.t("Shows the sections as tiles in two columns instead of rows.")));
        appearance.addPreference(toggle(context, Settings.DESCRIPTIONS_BEHIND_INFO,
                L10n.t("Shows each switch by its name alone. Tap the ? next to a name to read what it does.")));
    }

    /** Built-in changes: what the patches picked in Morphe Manager do, which no switch changes. */
    static void patched(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.AD_PREFETCH) || build.contains(PatchFamily.AD_TELEMETRY)
                || build.contains(PatchFamily.AUDIENCE_NETWORK)
                || (build.contains(PatchFamily.AMOLED_THEME) && !AmoledSwitch.off())
                || build.contains(PatchFamily.RESTORE_TRUST)
                || build.contains(PatchFamily.INSTALL_BESIDE_META_APPS) || build.contains(PatchFamily.OPEN_IN_FACEBOOK)) {
            PreferenceCategory patched = category(screen, L10n.t("Built-in changes"));
            if (build.contains(PatchFamily.AD_PREFETCH)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.AD_PREFETCH.staysWhilePaused),
                        L10n.t("Facebook no longer downloads ads, or the data it uses to pick them, in the background.")), SettingsIcons.BLOCK));
            }
            if (build.contains(PatchFamily.AD_TELEMETRY)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.AD_TELEMETRY.staysWhilePaused),
                        L10n.t("Facebook doesn't watch for screenshots to target ads, and doesn't report which apps you install.")), SettingsIcons.TELEMETRY));
            }
            if (build.contains(PatchFamily.AUDIENCE_NETWORK)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.AUDIENCE_NETWORK.staysWhilePaused),
                        L10n.t("Facebook doesn't show its ads inside other apps on this phone.")), SettingsIcons.NETWORK));
            }
            // Switched off for this start, the theme isn't a change in effect (#704).
            if (build.contains(PatchFamily.AMOLED_THEME) && !AmoledSwitch.off()) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.AMOLED_THEME.staysWhilePaused),
                        amoledSummary(AmoledTheme.background())), SettingsIcons.MOON));
            }
            if (build.contains(PatchFamily.RESTORE_TRUST)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.RESTORE_TRUST.staysWhilePaused),
                        L10n.t("A Messenger or Facebook Lite patched in the same Morphe Manager can sign in through this "
                                + "Facebook, and Instagram and Threads links open in a patched Instagram or Threads.")),
                        SettingsIcons.BUILD));
            }
            if (build.contains(PatchFamily.INSTALL_BESIDE_META_APPS)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.INSTALL_BESIDE_META_APPS.staysWhilePaused),
                        L10n.t("Messenger, Facebook Lite, Business Suite and Workplace can install next to this Facebook. Their "
                                + "shared permissions no longer clash.")), SettingsIcons.PHONE));
            }
            if (build.contains(PatchFamily.OPEN_IN_FACEBOOK)) {
                patched.addPreference(mark(info(context, L10n.t(PatchFamily.OPEN_IN_FACEBOOK.staysWhilePaused),
                        L10n.t("Share a Facebook link from Messenger's browser or any other app and pick Open in Facebook, "
                                + "and it opens here.")), SettingsIcons.LINKS));
            }
            patched.addPreference(mark(info(context, L10n.t("Changing these"),
                    L10n.t("They're chosen in Morphe Manager when you patch, and Pause doesn't turn them off. "
                            + "Patch again to change them.")), SettingsIcons.ABOUT));
        }
    }

    /**
     * Export settings, Import settings and Keep a backup file, rows of the main page itself, so a
     * backup before trying a new switch is one tap from it (#608). The list shows them near its end, after Switches that
     * are on (SettingsNavigation.addBottom). They sat under the search box until 0.27.0.
     */
    static void backup(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context) {
        // Morphe Manager can export the patch choices and the signing key, not these switches.
        screen.addPreference(mark(new BackupRow(page, context, SettingsBackupPreference.EXPORT,
                L10n.t("Export settings"),
                L10n.t("Saves your switches and download choices to a file, to back up or copy to another phone. Pause, "
                        + "Debug logging and the update check aren't included.")), SettingsIcons.EXPORT));
        // The preview gives a count of the switches and the download settings' new values, not
        // each switch by name.
        screen.addPreference(mark(new BackupRow(page, context, SettingsBackupPreference.IMPORT,
                L10n.t("Import settings"),
                L10n.t("Choose a settings file you saved earlier. You'll see how many switches it changes before anything "
                        + "is applied.")), SettingsIcons.DOWNLOADS));
        // The same file, saved again by itself after every change, for the reinstall nobody planned.
        screen.addPreference(mark(new SettingsRows.BackupFileRow(page, context), SettingsIcons.EXPORT));
    }

    /** Pause, backup and diagnostics, in every build. */
    static void pause(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        // Named for its rows: the screen's own title already says Hushfacebook.
        PreferenceCategory hushfacebook = category(screen, L10n.t("Pause, backup and diagnostics"));
        String stays = PatchFamily.staysWhilePausedSummary(build);
        // Export and Import are rows of the main list (backup() above). Reset and its undo stay here.
        subheading(hushfacebook, L10n.t("Backup and restore"));
        // At once and with no dialog, since Undo the reset right below takes it back.
        hushfacebook.addPreference(mark(new BackupRow(page, context, SettingsBackupPreference.RESET,
                L10n.t("Reset settings"),
                L10n.t("Turns every switch and choice that Export settings saves back to how a new install has them. "
                        + "Pause, Debug logging and the update check stay as they are.")), SettingsIcons.DELETE));
        hushfacebook.addPreference(mark(new BackupRow(page, context, SettingsBackupPreference.UNDO_RESET,
                L10n.t("Undo the reset"),
                L10n.t("Brings back the switches and choices you had before the last reset.")), SettingsIcons.BACK));
        subheading(hushfacebook, L10n.t("Troubleshooting"));
        // The settings entry's own: it's what a Facebook that won't open can still send.
        hushfacebook.addPreference(mark(toggle(context, Settings.SAVE_CRASH_FILE,
                L10n.t("When Facebook crashes, the error goes in a text file in Download/Hushfacebook, so you can send it with a "
                        + "bug report even if Facebook won't open. Links and IDs are left out. The newest five are kept.")),
                SettingsIcons.BUG));
        // Pause is a troubleshooting step too. Every switch it turns off sits above it, crash saving
        // included, and what stays on while paused sits below it.
        Preference pause = mark(toggle(context, BaseSettings.PAUSED, L10n.t("Pause Hushfacebook"),
                L10n.t("Try Facebook without Hushfacebook. From the next start, switches act as if off, except Debug "
                        + "logging and Lock Facebook. Your choices stay saved.")),
                SettingsIcons.PATCHED);
        // A locked break has to end first (Lock breaks), or a restart would end it.
        pause.setOnPreferenceChangeListener((preference, value) -> !Boolean.TRUE.equals(value)
                || !BreakTimer.refusesWhileLocked(context, until -> L10n.f("Pausing waits until your locked break ends at %1$s.", until)));
        hushfacebook.addPreference(pause);
        // Debug logging also fills the exported report and turns on error toasts (Logger).
        hushfacebook.addPreference(mark(toggle(context, BaseSettings.DEBUG, L10n.t("Debug logging"),
                L10n.t("Records what the patches do and shows error messages, to help with a bug report. Leave it off for "
                        + "everyday use.")), SettingsIcons.BUG));
        // A test for Debug logging only: a Messenger patched with this build's key, asked now
        // instead of on Facebook's own schedule. Restore screens fills it in. The screen is built
        // once, so the row comes and goes when settings open again after Debug logging changes: a
        // row this page can only disable would sit greyed out in every build with Restore screens.
        if (build.contains(PatchFamily.RESTORE_TRUST) && BaseSettings.DEBUG.get() && MessengerLinkCheck.available()) {
            Preference link = new Row(context);
            link.setTitle(L10n.t("Test the Messenger link"));
            String about = L10n.t("Checks now whether Facebook can reach Messenger, the way it does at startup, and shows each result. "
                    + "Appears while Debug logging is on.");
            link.setSummary(about);
            link.setPersistent(false);
            // The result goes under the description, whole: a toast that long gets cut on some phones.
            link.setOnPreferenceClickListener(p -> {
                MessengerLinkCheck.start(context, report -> p.setSummary(about + "\n" + report));
                return true;
            });
            hushfacebook.addPreference(mark(link, SettingsIcons.BUG));
        }
        // Both rows come without a title of their own: Hushfeed's gave them one from string
        // resources that Facebook's APK doesn't have, and untitled they showed as blank rows.
        ExportDiagnosticReportPreference export = new ExportRow(context);
        export.setTitle(L10n.t("Export diagnostic report"));
        export.setSummary(L10n.t("Copy or save a report to send with a bug report. Links, IDs, cookies and sign-in details are left "
                + "out. Check it before sharing."));
        hushfacebook.addPreference(mark(export, SettingsIcons.LICENSE));
        ClearLogBufferPreference clear = new ClearRow(context);
        clear.setTitle(L10n.t("Clear diagnostic data"));
        clear.setClearAndUndoSummaries(L10n.t("Erases the activity log and the counts of hidden items that a report would include."),
                L10n.t("Diagnostic data cleared. Tap again to put it back."));
        hushfacebook.addPreference(mark(clear, SettingsIcons.DELETE));
        // Facebook's own traffic tools (user certificates, proxy, TLS 1.3) sit with the report: both
        // are for someone looking into what the app does. About only describes Hushfacebook.
        hushfacebook.addPreference(mark(WhitehatScreen.row(context), SettingsIcons.NETWORK));
        // Keep the detailed patch-time exception list after the controls people come here for.
        if (stays != null) hushfacebook.addPreference(mark(info(context, L10n.t(STAYS_WHILE_PAUSED), stays), SettingsIcons.PATCHED));
    }

    /** About, in every build. */
    static void about(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory about = category(screen, L10n.t("About"));
        about.addPreference(mark(info(context, L10n.t("Version"), L10n.f("Hushfacebook %1$s on Facebook %2$s",
                L10n.isolate(Utils.getPatchesReleaseVersion()), L10n.isolate(Utils.getAppVersionName()))
                + "\n" + L10n.f("Build %1$s", L10n.isolate(Utils.getPatchesBuildIdentity()))), SettingsIcons.ABOUT));
        // The settings entry's own, beside the version that brings the new settings it marks (#16).
        about.addPreference(mark(HushfacebookPreferenceFragment.newRowMarkRow(context), SettingsIcons.UPDATES));

        Preference source = new Row(context);
        source.setTitle(L10n.t("Source code and issues"));
        source.setSummary(SOURCE_ADDRESS);
        source.setPersistent(false);
        source.setOnPreferenceClickListener(p -> {
            try {
                page.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)));
            } catch (ActivityNotFoundException | SecurityException missing) {
                // No browser, or none switched on. Uncaught, Android's exception closed Facebook.
                Logger.printInfo(() -> "No app opened the source code link");
                noAppOpens(SOURCE_ADDRESS);
            }
            return true;
        });
        about.addPreference(mark(source, SettingsIcons.OPENING));

        // Section 7b asks that its notice reach the person using the software, and a file in the
        // repository does not reach them.
        Preference licenses = new Row(context);
        licenses.setTitle(L10n.t("Licenses"));
        licenses.setSummary(L10n.t("The GPL-3.0 license, plus notices for the projects this is built on"));
        licenses.setPersistent(false);
        licenses.setOnPreferenceClickListener(p -> {
            showNotice(page, context);
            return true;
        });
        about.addPreference(mark(licenses, SettingsIcons.LICENSE));
    }

    /** Where Support Hushfacebook goes: the maintainer's Ko-fi page. */
    static final String SUPPORT_URL = "https://ko-fi.com/X8K126YVER";

    /** SUPPORT_URL without its scheme, for the toast. Worked out here, so no literal sits in the L10n call. */
    static final String SUPPORT_ADDRESS = SUPPORT_URL.substring(SUPPORT_URL.indexOf("://") + 3);

    /** The key of Support Hushfacebook, the settings home page's last row. */
    static final String SUPPORT = "action_support_hushfacebook";

    /** The Ko-fi page, for a browser, in a task of its own so it never opens inside Facebook's. */
    static Intent supportIntent() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Opens the Ko-fi page, or says no app here can, as Source code and issues does. */
    static void openSupport(Context context) {
        try {
            OpenScreen.start(context, supportIntent());
        } catch (ActivityNotFoundException | SecurityException missing) {
            // No browser, or none switched on. Uncaught, Android's exception closed Facebook.
            Logger.printInfo(() -> "No app opened the support link");
            noAppOpens(SUPPORT_ADDRESS);
        }
    }

    /**
     * Says no app here opens the link, then gives [address] on a toast of its own, so the person
     * can type it elsewhere. In one toast they ran past two lines on a narrow phone, where Android
     * cuts a toast, and the address was what got cut.
     */
    static void noAppOpens(String address) {
        Utils.showToastLong(L10n.t("No app on this phone can open the link."));
        Utils.showToastLong(address);
    }

    /**
     * The notice itself stays in English, as the licence texts it carries are: a translation of
     * the GPL is not the licence.
     */
    private static void showNotice(HushfacebookPreferenceFragment page, Context context) {
        TextView text = new TextView(context);
        // NOTICE is hard-wrapped for a source file. Reflow prose on a narrow screen while keeping
        // blank lines, headings, lists and the generated notice itself intact.
        String notice = LicenseNotice.TEXT.replaceAll("(?<=[\\p{L}.,;])\\n(?=\\p{L})", " ")
                .replaceAll("(?m)^(  .+?) {2,}(https?://[^\\n]+)$", "$1\n$2\n");
        text.setText(notice);
        text.setTextIsSelectable(true);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY);
        int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        text.setLineSpacing(Math.round(2 * context.getResources().getDisplayMetrics().density), 1.04f);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(text);
        ScreenColors colors = ScreenColors.current();
        text.setTextColor(colors.summary);
        text.setLinkTextColor(colors.heading);
        Linkify.addLinks(text, Linkify.WEB_URLS);
        page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Licenses"))
                .setView(scroll)
                .setPositiveButton(L10n.t("OK"), null));
    }
}
