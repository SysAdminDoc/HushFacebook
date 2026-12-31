/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.text.InputFilter;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import app.morphe.extension.facebook.ads.MarketplaceSellers;
import app.morphe.extension.facebook.coexist.FamilySignatureTrust;
import app.morphe.extension.facebook.comments.CommentOrder;
import app.morphe.extension.facebook.comments.CommentsHeight;
import app.morphe.extension.facebook.reels.BurnInGuard;
import app.morphe.extension.facebook.reels.BurnInMode;
import app.morphe.extension.facebook.reels.BurnInWait;
import app.morphe.extension.facebook.reels.ReelLikes;
import app.morphe.extension.facebook.reels.CleanReturn;
import app.morphe.extension.facebook.reels.GrayOver;
import app.morphe.extension.facebook.reels.HoldReaction;
import app.morphe.extension.facebook.reels.ReelDateStyle;
import app.morphe.extension.facebook.reels.ReelsOrder;
import app.morphe.extension.facebook.download.DownloadQuality;
import app.morphe.extension.facebook.download.FileNameTemplate;
import app.morphe.extension.facebook.download.ReelQueue;
import app.morphe.extension.facebook.download.SaveControl;
import app.morphe.extension.facebook.download.SaveFolder;
import app.morphe.extension.facebook.download.SaveStorage;
import app.morphe.extension.facebook.download.SaveTo;
import app.morphe.extension.facebook.download.SendLink;
import app.morphe.extension.facebook.feed.CaptionBackdrop;
import app.morphe.extension.facebook.feed.FeedTypeNames;
import app.morphe.extension.facebook.feed.FoldLines;
import app.morphe.extension.facebook.feed.PostSources;
import app.morphe.extension.facebook.feed.PostWords;
import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.facebook.feed.ProfilePictures;
import app.morphe.extension.facebook.feed.ReactionCeiling;
import app.morphe.extension.facebook.feed.ReactionFaceSize;
import app.morphe.extension.facebook.feed.TopicPacks;
import app.morphe.extension.facebook.feed.TranslateLanguages;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.media.AudioDelay;
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.RecentlyWatched;
import app.morphe.extension.facebook.media.SurfaceQuality;
import app.morphe.extension.facebook.misc.AppIconChoice;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.GmsCore;
import app.morphe.extension.facebook.misc.HeaderText;
import app.morphe.extension.facebook.misc.IconDensity;
import app.morphe.extension.facebook.misc.LogoEmoji;
import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.facebook.profile.LocalProfileCounts;
import app.morphe.extension.facebook.profile.OldPostsCleanup;
import app.morphe.extension.facebook.stories.StoriesTrayCircles;
import app.morphe.extension.facebook.misc.OpeningPause;
import app.morphe.extension.facebook.menu.MenuTiles;
import app.morphe.extension.facebook.misc.PostMenuItems;
import app.morphe.extension.facebook.misc.RefreshRate;
import app.morphe.extension.facebook.misc.ShareSheetItems;
import app.morphe.extension.facebook.misc.ReelsTextSize;
import app.morphe.extension.facebook.misc.TextSize;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.facebook.theme.AmoledBackground;
import app.morphe.extension.facebook.theme.AmoledLightBackground;
import app.morphe.extension.facebook.theme.AmoledTheme;
import app.morphe.extension.facebook.theme.MarkColors;
import app.morphe.extension.facebook.theme.MarkColors.Mark;
import app.morphe.extension.facebook.theme.TextColors;
import app.morphe.extension.facebook.navigation.CenteredFeed;
import app.morphe.extension.facebook.navigation.HiddenTabs;
import app.morphe.extension.facebook.navigation.FeedsSubtab;
import app.morphe.extension.facebook.navigation.StartTab;
import app.morphe.extension.facebook.navigation.MarketplaceOnly;
import app.morphe.extension.facebook.navigation.RoundedTabBar;
import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.settings.SettingsRows.Heading;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.settings.SettingsRows.SaveRow;
import app.morphe.extension.facebook.settings.SettingsRows.Subheading;
import app.morphe.extension.facebook.settings.SettingsRows.Toggle;
import app.morphe.extension.facebook.settings.ValueRows.CommentOrderRow;
import app.morphe.extension.facebook.settings.ValueRows.GroupOrderRow;
import app.morphe.extension.facebook.settings.ValueRows.ReelsOrderRow;
import app.morphe.extension.facebook.settings.ValueRows.LockAfterRow;
import app.morphe.extension.facebook.settings.ValueRows.SeenKeepRow;
import app.morphe.extension.facebook.settings.ValueRows.BreakRow;
import app.morphe.extension.facebook.settings.ValueRows.PauseLengthRow;
import app.morphe.extension.facebook.settings.ValueRows.WatchedKeepRow;
import app.morphe.extension.facebook.settings.ValueRows.AppIconRow;
import app.morphe.extension.facebook.settings.ValueRows.BurnInGuardRow;
import app.morphe.extension.facebook.settings.ValueRows.BurnInWaitRow;
import app.morphe.extension.facebook.settings.ValueRows.CleanReturnRow;
import app.morphe.extension.facebook.settings.ValueRows.FoldLinesRow;
import app.morphe.extension.facebook.settings.ValueRows.VideoBufferRow;
import app.morphe.extension.facebook.settings.ValueRows.HoldReactionRow;
import app.morphe.extension.facebook.settings.ValueRows.NewRowMarkRow;
import app.morphe.extension.facebook.settings.ValueRows.HeaderFontRow;
import app.morphe.extension.facebook.settings.ValueRows.ReelDateStyleRow;
import app.morphe.extension.facebook.settings.ValueRows.CommentsHeightRow;
import app.morphe.extension.facebook.settings.ValueRows.AccentRow;
import app.morphe.extension.facebook.settings.ValueRows.BackgroundRow;
import app.morphe.extension.facebook.settings.ValueRows.CountRow;
import app.morphe.extension.facebook.settings.ValueRows.HeaderTextRow;
import app.morphe.extension.facebook.settings.ValueRows.MarkColorRow;
import app.morphe.extension.facebook.settings.ValueRows.ChatColorRow;
import app.morphe.extension.facebook.chats.ChatBackground;
import app.morphe.extension.facebook.feed.GroupOrder;
import app.morphe.extension.facebook.settings.ValueRows.PostAgeRow;
import app.morphe.extension.facebook.settings.ValueRows.ReactionCeilingRow;
import app.morphe.extension.facebook.settings.ValueRows.RefreshRateRow;
import app.morphe.extension.facebook.settings.ValueRows.ReelsTextSizeRow;
import app.morphe.extension.facebook.settings.ValueRows.TextSizeRow;
import app.morphe.extension.facebook.settings.ValueRows.DownloadActionRow;
import app.morphe.extension.facebook.settings.ValueRows.FeedsSubtabRow;
import app.morphe.extension.facebook.settings.ValueRows.FileNameRow;
import app.morphe.extension.facebook.settings.ValueRows.FolderRow;
import app.morphe.extension.facebook.settings.ValueRows.HomeFeedRow;
import app.morphe.extension.facebook.settings.ValueRows.PlaybackQualityRow;
import app.morphe.extension.facebook.settings.ValueRows.QuietHourRow;
import app.morphe.extension.facebook.settings.ValueRows.QualityRow;
import app.morphe.extension.facebook.settings.ValueRows.SaveStorageRow;
import app.morphe.extension.facebook.settings.ValueRows.SaveToRow;
import app.morphe.extension.facebook.settings.ValueRows.SendAppRow;
import app.morphe.extension.facebook.settings.ValueRows.StartTabRow;
import app.morphe.extension.facebook.settings.ValueRows.SubfolderRow;
import app.morphe.extension.facebook.settings.ValueRows.SurfaceQualityRow;
import app.morphe.extension.facebook.settings.ValueRows.SourcesRow;
import app.morphe.extension.facebook.settings.ValueRows.SettingsLanguageRow;
import app.morphe.extension.facebook.settings.ValueRows.TranslateToRow;
import app.morphe.extension.facebook.settings.ValueRows.WordsRow;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.L10nLanguages;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * The preference list, built in code rather than from an XML resource so the bundle adds no
 * resources to Facebook. A switch appears only when its patch is in this build
 * ({@link PatchFamily}), but for the settings entry's own ({@link PatchFamily#ENTRY_SWITCHES}),
 * which every build has, and the ones the downloads share ({@link PatchFamily#DOWNLOAD_SWITCHES}),
 * which any download patch brings; a patch that works entirely at patch time gets a line saying so, and
 * what Pause can't reach is listed under the Pause switch. Switches are keyed by their setting,
 * which is how the shared fragment keeps them in sync with stored values. Every word is read from
 * {@link L10n} in the phone's language; the product names and the address stay as they are.
 * Each section is built by its category page's class, {@link FeedPages} and the three beside it,
 * from the row kinds in {@link SettingsRows} and {@link ValueRows} and the builders here.
 */
@SuppressWarnings("deprecation")
public final class HushfacebookPreferenceFragment extends AbstractPreferenceFragment
        implements ReleaseCheck.Listener {
    /** The repository as a link, and as a person reads it. ExtensionHostsTest reads the link. */
    static final String SOURCE_URL = "https://github.com/SysAdminDoc/Hushfacebook";
    static final String SOURCE_ADDRESS = SOURCE_URL.substring(SOURCE_URL.indexOf("://") + 3);
    /** The English of the row listing what Pause can't reach, and its key in {@link L10n}. */
    static final String STAYS_WHILE_PAUSED = "Stays in while paused";
    /** The Check now row's key. It stores nothing: no setting has this name. */
    static final String CHECK_NOW = "action_check_for_release";
    /** The Supported links row's key. It stores nothing either. */
    static final String SUPPORTED_LINKS = "action_supported_links";
    static final String CHOOSE_LINKS = "action_choose_links";
    /** The start of the key of each row for another app holding Facebook's addresses, numbered (#644). */
    static final String OTHER_LINK_HOLDER = "action_link_holder_";
    /** The key of the overview row saying which download has sharp icons for this screen (#365). */
    static final String SOFT_ICONS = "action_soft_icons";
    /** The key of the card leading the page while none of Facebook's addresses opens here (#767). It stores nothing. */
    static final String LINKS_CARD = "action_links_card";
    /** The key of the row naming the default patches this build lacks. It stores nothing either. */
    static final String MISSING_DEFAULTS = "action_missing_default_patches";
    /** The key of the row saying the phone lacks the MicroG this build talks to. It stores nothing either. */
    static final String MICROG_MISSING = "action_microg_missing";
    /** How many of the missing patches that row names before it counts the rest. */
    static final int MISSING_NAMES_SHOWN = 8;

    /** Thrown by the next initialize() and then cleared: how a test reaches the recovery page. */
    static volatile RuntimeException failNextInitialization;

    /** The first row, which says whether Hushfacebook runs now and whether the next start changes that. */
    @Nullable
    private Preference statusCard;

    /** The row that asks GitHub for the newest release now, and says what the last try found. */
    @Nullable
    private Preference checkNowRow;

    /** Each row for another app holding Facebook's addresses, by key, as the page was built (#644). */
    private final Map<String, SupportedLinks.OtherHolder> otherLinkHolders = new HashMap<>();

    /** Where a settings file waiting on the person's answer is kept across the page being rebuilt. */
    static final String PENDING_IMPORT_STATE = "hushfacebook_pending_import";

    /**
     * A settings file that was read and waits on the person's answer, as
     * {@link SettingsBackup.Snapshot#toBundle()} wrote it, or null.
     */
    @Nullable
    Bundle pendingImport;

    /** The preview of {@link #pendingImport} while it's on screen. */
    @Nullable
    AlertDialog importPreview;

    /** The page's other dialogs that may still be on screen: the sections, Licenses and a word list's note. */
    private final List<Dialog> shownDialogs = new ArrayList<>();

    /**
     * Where the list was before the last section jump, as its first visible position and that row's
     * top, which Back goes back to once; null when there's been no jump since.
     */
    @Nullable
    int[] beforeJump;

    @Nullable
    SettingsNavigation navigation;

    /** The entry rows' last-way guard, reapplied after the shared page refreshes availability. */
    @Nullable Runnable refreshWaysIn;

    /** The Downloads section, where the running saves are listed, or null when no download patch is in. */
    @Nullable
    private PreferenceCategory downloads;

    /** The rows of the saves running now, by save number. */
    private final Map<Integer, SaveRow> saveRows = new HashMap<>();

    /** The rows of the reels in the reel queue (#462), by their number in its run. */
    private final Map<Integer, SettingsRows.QueuedReelRow> reelRows = new HashMap<>();

    /** Keeps the rows in step with the saves while the page is showing. Saves tell it from their own thread. */
    private final SaveControl.Watcher saves = () -> Utils.runOnMainThread(this::showSaves);

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        // The complete model remains usable as a standalone preference page. The dialog adds
        // its navigation shell only after the framework has bound that model to the list.
        if (getParentFragment() instanceof SettingsDialog && !sections().isEmpty()) {
            navigation = new SettingsNavigation(this, (SettingsDialog) getParentFragment(), savedInstanceState);
        }
        showRequestedSetting();
    }

    /** Goes to the row the request that opened the page named, if it named one this build has. */
    void showRequestedSetting() {
        String key = SettingsEntry.takeRequestedSetting();
        // The queue's card opens the page at the queue (#462), whose rows go up with the saves'.
        if (ReelQueue.ROW_KEY.equals(key)) showSaves();
        Preference target = key == null ? null : findPreference(key);
        // The tab bar switches have no rows of their own: each pair is one choice row.
        TabBarChoices.Pair pair = TabBarChoices.Pair.forKey(key);
        if (target == null && pair != null) target = findPreference(pair.rowKey);
        // Nor do the places a post filter works in: each filter has one row that lists them.
        PostPlaces places = PostPlaces.forKey(key);
        if (target == null && places != null) target = findPreference(places.rowKey);
        if (target != null) jumpTo(target);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        if (savedInstanceState != null) pendingImport = savedInstanceState.getBundle(PENDING_IMPORT_STATE);
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        ListView list = view.findViewById(android.R.id.list);
        if (list != null) {
            list.setDivider(null);
            list.setDividerHeight(0);
            // From the context, not from what initialize() stores: a page whose initialize() failed
            // before it got that far kept an earlier screen's colours, or none, and a light Material
            // You error page drew its dark message on black.
            ScreenColors colors = ScreenColors.forScreen(getContext());
            list.setBackgroundColor((colors == null ? ScreenColors.black() : colors).background);
            // Room under the last row, which scrolls through it, so the row clears the gesture bar.
            int room = Math.round(24 * getResources().getDisplayMetrics().density);
            list.setClipToPadding(false);
            list.setPaddingRelative(list.getPaddingStart(), list.getPaddingTop(), list.getPaddingEnd(), room);
            // The header over the list slides up under the bar as the rows scroll.
            if (getParentFragment() instanceof SettingsDialog) ((SettingsDialog) getParentFragment()).followList(list);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        SettingsBackupPreference.onPageResumed(this);
        showMarketplaceSettings();
        showSupportedLinks();
        SaveControl.watch(saves);
        showSaves();
        FeedPages.unlockWhenOver(this);
    }

    @Override
    public void onPause() {
        SaveControl.unwatch(saves);
        super.onPause();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingImport != null) outState.putBundle(PENDING_IMPORT_STATE, pendingImport);
        if (navigation != null) navigation.save(outState);
    }

    @Override
    public void onDestroyView() {
        // The preview is drawn over this page's window. It stays unanswered, and the page that
        // replaces this one shows it again.
        SettingsBackupPreference.closePreview(this);
        // The page's other dialogs are drawn over its window too, and would outlive it.
        for (Dialog dialog : new ArrayList<>(shownDialogs)) dialog.dismiss();
        shownDialogs.clear();
        ReleaseCheck.unwatch(this);
        if (navigation != null) navigation.close();
        navigation = null;
        super.onDestroyView();
    }

    /** A release check ended: the card and the Check now row say what it found. */
    @Override
    public void releaseCheckFinished() {
        Context context = getContext();
        if (context == null) return;
        if (statusCard != null) showStatus(statusCard, context);
        if (checkNowRow != null) checkNowRow.setSummary(ReleaseCheck.checkNowSummary());
    }

    /**
     * The font and header picture pickers' answers. Android finds this page by the name the
     * framework gave it when the picker was opened, and a page rebuilt while the picker was up is
     * given the same name. The settings file's picker answers {@link SettingsFileActivity}
     * instead, so an export survives Facebook being ended while it's up (#623), except on an
     * install whose manifest lacks that screen, where it answers here (#743).
     */
    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (SettingsBackupPreference.onPageResult(this, requestCode, resultCode, data)) return;
        if (FontFilePreference.onResult(this, requestCode, resultCode, data)) return;
        HeaderPicturePreference.onResult(this, requestCode, resultCode, data);
    }

    /** Shows what the switches are saved as, after an import wrote them. */
    void refreshSwitches() {
        updateUIToSettingValues();
    }

    /** A locked break keeps Take breaks and the rows it locks greyed out whatever else changes on the page. */
    @Override
    protected void updatePreferenceAvailability(Preference pref, Setting<?> setting) {
        if (lockedByABreak(setting) && BreakTimer.lockedUntil(pref.getContext()) != null) {
            pref.setEnabled(false);
            return;
        }
        super.updatePreferenceAvailability(pref, setting);
    }

    /** The settings under Take breaks a locked break leaves usable: the day's total, today's time and the night's hours. */
    private static final Set<Setting<?>> NEVER_LOCKED = new HashSet<>(Arrays.asList(Settings.BREAK_DAILY,
            Settings.BREAK_DAILY_LIMIT, Settings.BREAK_TODAY_READOUT, Settings.BREAK_NIGHT, Settings.BREAK_NIGHT_FROM,
            Settings.BREAK_NIGHT_UNTIL));

    /** Whether a locked break holds [setting]: Take breaks, or one under it that starts or shapes its breaks. */
    static boolean lockedByABreak(Setting<?> setting) {
        return setting == Settings.TAKE_BREAKS
                || setting.getParentSettings().contains(Settings.TAKE_BREAKS) && !NEVER_LOCKED.contains(setting);
    }

    @Override
    protected void initialize() {
        refreshWaysIn = null;
        RuntimeException fault = failNextInitialization;
        if (fault != null) {
            failNextInitialization = null;
            throw fault;
        }
        // Loads the switches before the shared fragment syncs them to the screen.
        Settings.HIDE_SPONSORED_POSTS.get();

        // Every row inflates with the theme of the context it was built with. Facebook's activity
        // theme is light, so its near-black primary text vanished on this screen's black background
        // on a phone (2026-09-24). The rows get a dark Material theme instead, or with the Material
        // You theme in the build, the phone's dark or light one in its wallpaper colours.
        ScreenColors.shown = ScreenColors.forScreen(getContext());
        Context context = themed(getContext());
        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(context);
        setPreferenceScreen(screen);

        screen.addPreference(statusCard(context));
        // The export row below reads these; registering twice keeps one.
        PatchFamily.registerDiagnostics();
        LogBufferManager.registerReportSection(ReleaseCheck.REPORT);
        Set<PatchFamily> build = PatchFamily.inThisBuild();
        // Right under the card, once, for someone a default change turned switches off for.
        Preference startsOff = StartsOffNote.row(context, build);
        if (startsOff != null) screen.addPreference(startsOff);
        screen.addPreference(jumpRow(context));
        // It leads Pause, backup and diagnostics (SettingsNavigation.addRows), whose rows all lead with a mark.
        screen.addPreference(mark(FavoriteSwitchesScreen.row(this, context), SettingsIcons.SWITCHES));
        // The list shows them near its end, after the view switches (SettingsNavigation.addBottom).
        HushfacebookPages.backup(this, screen, context);

        // The sections in the order they come on the page, each in its category page's class.
        FeedPages.opening(this, screen, context, build);
        FeedPages.newsFeed(this, screen, context, build);
        FeedPages.stories(this, screen, context, build);
        VideoPages.reels(this, screen, context, build);
        FeedPages.comments(this, screen, context, build);
        VideoPages.playback(this, screen, context, build);
        downloads = VideoPages.downloads(screen, context, build);
        AppPages.chats(this, screen, context, build);
        AppPages.menu(this, screen, context, build);
        AppPages.search(this, screen, context, build);
        AppPages.marketplace(this, screen, context, build);
        AppPages.notifications(this, screen, context, build);
        AppPages.links(this, screen, context, build);
        AppPages.privacy(this, screen, context, build);
        HushfacebookPages.updates(this, screen, context, build);
        HushfacebookPages.tabs(this, screen, context, build);
        HushfacebookPages.appearance(this, screen, context, build);
        HushfacebookPages.patched(this, screen, context, build);
        HushfacebookPages.pause(this, screen, context, build);
        HushfacebookPages.about(this, screen, context, build);
        dropEmptySubheadings(screen);

        // The overview shows these under the card by key. Last in the model, they move no other row.
        Preference links = linksCard(context);
        if (links != null) screen.addPreference(links);
        Preference soft = softIconsRow(context);
        if (soft != null) screen.addPreference(soft);
        Preference lacking = missingDefaultsRow(context, build);
        if (lacking != null) screen.addPreference(lacking);
        Preference microG = microGRow(context, build);
        if (microG != null) screen.addPreference(microG);
        // The list shows it after Import, as HushGram does (SettingsNavigation.addBottom). It reads the
        // sections above, so it comes once they're built, and it's left out when none is marked.
        Preference metaSees = MetaSeesScreen.row(this, screen, context);
        if (metaSees != null) screen.addPreference(metaSees);
    }

    /**
     * Lists each save running now at the top of Downloads, and takes a finished one away. The
     * notification was the only way to follow or stop a save, and with Facebook's notifications or
     * the saves channel off there wasn't one. A row that stays is changed in place.
     */
    void showSaves() {
        PreferenceCategory group = downloads;
        if (group == null) return;
        showReelQueue(group);
        List<SaveControl.Running> running = SaveControl.running();
        Set<Integer> now = new HashSet<>();
        for (SaveControl.Running save : running) now.add(save.id);
        for (java.util.Iterator<Map.Entry<Integer, SaveRow>> rows = saveRows.entrySet().iterator(); rows.hasNext(); ) {
            Map.Entry<Integer, SaveRow> row = rows.next();
            if (now.contains(row.getKey())) continue;
            group.removePreference(row.getValue());
            rows.remove();
        }
        for (SaveControl.Running save : running) {
            SaveRow row = saveRows.get(save.id);
            if (row != null) {
                row.show(save);
                continue;
            }
            row = new SaveRow(group.getContext(), save);
            saveRows.put(save.id, row);
            group.addPreference(row);
        }
        String outcome = SaveControl.lastOutcomeText(group.getContext());
        Preference last = group.findPreference("last_save_outcome");
        if (outcome == null) {
            if (last != null) group.removePreference(last);
            return;
        }
        if (last == null) {
            last = new Row(group.getContext());
            last.setKey("last_save_outcome");
            last.setTitle(L10n.t("Last save"));
            last.setPersistent(false);
            last.setSelectable(false);
            last.setOrder(Integer.MIN_VALUE / 4);
            last.setSummary(outcome);
            group.addPreference(last);
        } else {
            last.setSummary(outcome);
        }
    }

    /**
     * The reel queue's row (#449) while it holds reels, with a row under it for each reel in it
     * (#462), above the running saves. Rows that stay are changed in place.
     */
    private void showReelQueue(PreferenceCategory group) {
        ReelQueue.Status queue = ReelQueue.status();
        Preference shown = group.findPreference(SettingsRows.QueueRow.KEY);
        if (queue == null) {
            if (shown != null) group.removePreference(shown);
        } else if (shown instanceof SettingsRows.QueueRow) {
            ((SettingsRows.QueueRow) shown).show(queue);
        } else {
            group.addPreference(new SettingsRows.QueueRow(group.getContext(), queue));
        }
        List<ReelQueue.Item> items = queue == null ? new ArrayList<>() : ReelQueue.items();
        Set<Integer> now = new HashSet<>();
        for (ReelQueue.Item item : items) now.add(item.number);
        for (java.util.Iterator<Map.Entry<Integer, SettingsRows.QueuedReelRow>> rows = reelRows.entrySet().iterator(); rows.hasNext(); ) {
            Map.Entry<Integer, SettingsRows.QueuedReelRow> row = rows.next();
            if (now.contains(row.getKey())) continue;
            group.removePreference(row.getValue());
            rows.remove();
        }
        for (int place = 0; place < items.size(); place++) {
            ReelQueue.Item item = items.get(place);
            SettingsRows.QueuedReelRow row = reelRows.get(item.number);
            if (row != null) {
                row.show(item, place);
                continue;
            }
            row = new SettingsRows.QueuedReelRow(group.getContext(), item, place);
            reelRows.put(item.number, row);
            group.addPreference(row);
        }
    }

    /**
     * Straight to one section. The page is long enough that reaching Downloads took several screens
     * of swiping on a phone (2026-09-26), so two taps reach any section from the top, and Back goes
     * back once to where the list was.
     */
    private Preference jumpRow(Context context) {
        Row row = new Row(context);
        row.setKey("action_jump_to_section");
        row.setPersistent(false);
        row.setTitle(L10n.t("Jump to a section"));
        row.setSummary(L10n.t("Go straight to one group of settings. Back returns to where you were."));
        row.setOnPreferenceClickListener(p -> {
            showSections(context);
            return true;
        });
        return row;
    }

    /** The page's section titles in the order they're on the page; a tap on one goes there. */
    void showSections(Context context) {
        List<Preference> sections = sections();
        CharSequence[] titles = new CharSequence[sections.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = sections.get(i).getTitle();
        show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Jump to a section"))
                .setItems(titles, (dialog, which) -> jumpTo(sections.get(which)))
                .setNegativeButton(L10n.t("Cancel"), null));
    }

    /**
     * Shows [builder]'s dialog in the screen's colours, and closes it with the page's view. Nothing
     * shows once the view is gone or the activity is finishing: a word list's Save can land as the
     * activity goes, and its note would come up over a window that's gone.
     */
    @Nullable
    AlertDialog show(AlertDialog.Builder builder) {
        Activity activity = getActivity();
        if (getView() == null || activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        AlertDialog dialog = builder.show();
        ScreenColors.dialog(dialog);
        shownDialogs.add(dialog);
        dialog.setOnDismissListener(shownDialogs::remove);
        return dialog;
    }

    /** The section headings on the page, in order. */
    List<Preference> sections() {
        List<Preference> sections = new ArrayList<>();
        PreferenceScreen screen = getPreferenceScreen();
        for (int i = 0; screen != null && i < screen.getPreferenceCount(); i++) {
            Preference preference = screen.getPreference(i);
            if (preference instanceof PreferenceCategory) sections.add(preference);
        }
        return sections;
    }

    /**
     * Scrolls [section]'s heading to the top of the list, and remembers where the list was for
     * Back. Looked up in the list's own adapter, so it lands right however the page is flattened.
     */
    boolean jumpTo(Preference section) {
        if (navigation != null) return navigation.open(section);
        ListView list = listView();
        if (list == null || list.getAdapter() == null) return false;
        for (int position = 0; position < list.getAdapter().getCount(); position++) {
            if (list.getAdapter().getItem(position) != section) continue;
            View first = list.getChildAt(0);
            beforeJump = new int[] {list.getFirstVisiblePosition(), first == null ? 0 : first.getTop()};
            list.setSelectionFromTop(position, 0);
            return true;
        }
        return false;
    }

    /** Back after a jump: the list goes back to where it was, once, and the page stays open. */
    boolean backFromJump() {
        if (navigation != null) return navigation.back();
        int[] before = beforeJump;
        if (before == null) return false;
        beforeJump = null;
        ListView list = listView();
        if (list == null) return false;
        list.setSelectionFromTop(before[0], before[1]);
        return true;
    }

    @Nullable
    private ListView listView() {
        View view = getView();
        return view == null ? null : view.findViewById(android.R.id.list);
    }

    /**
     * The first row: whether Hushfacebook is on, and why not when it isn't. Paused by safe mode or
     * the marker file, a tap turns it back on from the next start.
     */
    private Preference statusCard(Context context) {
        Row card = new Row(context);
        card.setPersistent(false);
        boolean paused = HushfacebookPause.isPaused();
        ScreenColors palette = ScreenColors.current();
        card.setIcon(SettingsIcons.icon(context, paused ? SettingsIcons.PAUSE : SettingsIcons.PATCHED,
                paused ? palette.summary : palette.heading));
        statusCard = card;
        if (!paused) {
            card.setTitle(L10n.t("Hushfacebook is on"));
            card.setSelectable(false);
            showStatus(card, context);
            return card;
        }
        card.setTitle(L10n.t("Hushfacebook is paused"));
        showStatus(card, context);
        // A tap acts at once, taking the pause off the next start, and the card says so in words.
        card.actsAtOnce = true;
        card.setOnPreferenceClickListener(p -> {
            resumeFromOverview();
            return true;
        });
        return card;
    }

    /**
     * Under the card when this build lacks a patch Morphe Manager selects by default, or null when
     * it has them all. A patch left out is the usual answer to "ads still show" (#29, #35). A tap
     * opens and closes the list of names, which would run past eighty for a build patched with one
     * patch picked, so it names {@link #MISSING_NAMES_SHOWN} and counts the rest.
     */
    @Nullable
    private static Preference missingDefaultsRow(Context context, Set<PatchFamily> build) {
        List<String> missing = PatchFamily.missingDefaults(build);
        // Every build opens profiles, posts and Marketplace listings without Restore screens (#676), so
        // it's listed like any other default. A Root Mount install carries Meta's key and has nothing
        // for it to do.
        if (missing.contains(PatchFamily.RESTORE_TRUST.patchName) && FamilySignatureTrust.thisBuildCarriesMetaKey(context)) {
            missing.remove(PatchFamily.RESTORE_TRUST.patchName);
        }
        if (missing.isEmpty()) return null;
        List<String> names = new ArrayList<>();
        for (String name : missing) names.add(L10n.isolate(name));
        // A build patched with a selection saved before 32 patches joined the default one lacks all
        // of them, and the names ran on for a screen. Past a few the rest are a count: Manager's
        // default selection brings them all, and the diagnostic report names every one.
        if (names.size() > MISSING_NAMES_SHOWN + 1) {
            int more = names.size() - MISSING_NAMES_SHOWN;
            names = new ArrayList<>(names.subList(0, MISSING_NAMES_SHOWN));
            names.add(L10n.f("%1$d more", more));
        }
        String closed = L10n.t("Tap to see which.");
        String open = L10n.quantity(missing.size(),
                "Not in this build: %1$s. Morphe Manager selects it by default. Patch again with it selected to "
                        + "get what it does.",
                "Not in this build: %1$s. Morphe Manager selects them by default. Patch again with them selected to "
                        + "get what they do.",
                L10n.join(names));
        Row row = new Row(context);
        row.setKey(MISSING_DEFAULTS);
        row.setPersistent(false);
        // The tap only opens or closes the list, so the row goes without a chevron.
        row.actsAtOnce = true;
        row.setTitle(L10n.quantity(missing.size(), "%1$d default patch isn't in this build",
                "%1$d default patches aren't in this build", missing.size()));
        row.setSummary(closed);
        row.setOnPreferenceClickListener(p -> {
            p.setSummary(closed.contentEquals(p.getSummary()) ? open : closed);
            return true;
        });
        return row;
    }

    /**
     * Facebook patched from a download without images for this screen draws its bitmap icons
     * enlarged and soft (#365). Shown while that holds, on a phone the 64-bit download fits.
     */
    @Nullable
    static Preference softIconsRow(Context context) {
        if (!IconDensity.patchSharper(context)) return null;
        Preference row = info(context, L10n.t("Icons look soft on this screen"),
                L10n.t("The Facebook you patched has no images made for this screen, so some icons are enlarged. "
                        + "Patch Facebook again from the arm64-v8a bundle on APKMirror, which has images for every "
                        + "screen."));
        row.setKey(SOFT_ICONS);
        return row;
    }

    /**
     * Push notifications go through the MicroG GmsCore support picked, so while a build with it runs
     * on a phone without that MicroG, a line under the card names it and, when the phone has the
     * other one, how to patch for that one (#782). The diagnostic report said so; few people read it.
     */
    @Nullable
    static Preference microGRow(Context context, Set<PatchFamily> build) {
        if (!build.contains(PatchFamily.GMS_CORE) || GmsCore.present(context)) return null;
        String name = L10n.isolate(GmsCore.name());
        String other = GmsCore.otherPresent(context);
        Preference row = info(context, L10n.f("Push notifications need %1$s", name), other == null
                ? L10n.t("This phone doesn't have it. Install it, then restart Facebook.")
                : L10n.f("This phone has %1$s instead. Install the one named above, or patch Facebook again with %1$s "
                        + "picked under %2$s.", L10n.isolate(other), L10n.t("GmsCore support")));
        row.setKey(MICROG_MISSING);
        return row;
    }

    void resumeFromOverview() {
        Context context = getContext();
        if (context == null || statusCard == null) return;
        HushfacebookPause.Reason still = HushfacebookPause.turnBackOn(context);
        // The switch shows what was kept. Setting it to off here would write off through the
        // preference itself when the store had just refused to.
        Preference pause = findPreference(BaseSettings.PAUSED.key);
        if (pause instanceof SwitchPreference) ((SwitchPreference) pause).setChecked(BaseSettings.PAUSED.savedValue());
        if (still == HushfacebookPause.Reason.MARKER_FILE) {
            String file = L10n.isolate(HushfacebookPause.MARKER_FILE_NAME);
            String folder = L10n.isolate(markerFolder(context));
            // The switches stay as they were until the file goes, so say when they still pause.
            String left = BaseSettings.PAUSED.savedValue() || BaseSettings.SAFE_MODE.savedValue()
                    ? L10n.f("The file %1$s couldn't be removed. Delete it from %2$s, then tap Resume again.", file, folder)
                    : L10n.f("The file %1$s couldn't be removed. Delete it from %2$s to turn Hushfacebook back on.",
                    file, folder);
            statusCard.setSummary(left + "\n" + overviewBuildDetails());
            // Resume can be tapped on a category page too, where the card isn't in view. The card's
            // file name and folder would run a toast past two lines, so the toast says only what to do.
            Utils.showToastLong(L10n.t("The safe mode file is still there. Delete it first."));
            return;
        }
        if (still != HushfacebookPause.Reason.NONE) {
            Utils.showToastLong(L10n.t("Couldn't turn Hushfacebook back on. Try again."));
        }
        showStatus(statusCard, context);
    }

    /**
     * The card's line under its title: this start's state, and the next start's when a change on
     * this screen makes it differ. Pause switched on said "Hushfacebook is on" and nothing more,
     * and Pause switched back on after a tap on the card still said it turns back on at restart.
     * A newer release the release check found goes on a line of its own under that, paused or
     * not: a newer release can be the fix for what a pause is working around.
     */
    private void showStatus(Preference card, Context context) {
        boolean pausedNext = HushfacebookPause.pausesNextStart(context);
        String status;
        if (!HushfacebookPause.isPaused()) {
            status = L10n.t(pausedNext ? "Hushfacebook pauses when Facebook restarts." : "Your controls are active.");
        } else if (pausedNext) {
            status = pausedSummary(HushfacebookPause.reason(), markerFolder(context))
                    + " " + L10n.t("Tap to turn it back on.");
        } else {
            status = L10n.t("Hushfacebook turns back on when Facebook restarts.");
        }
        status += "\n" + overviewBuildDetails();
        String release = ReleaseCheck.statusLine();
        card.setSummary(release == null ? status : status + "\n" + release);
    }

    private static final java.util.regex.Pattern BUILD_IDENTITY = java.util.regex.Pattern.compile(
            "sha256=([0-9a-f]{64}); source=(?:(clean|dirty):[0-9a-f]{40}; tree=[0-9a-f]{40}|(unknown)); inputs=[0-9a-f]{64}");

    /** Only the overview abbreviates identity. About and exported diagnostics keep the original bytes. */
    static String overviewBuildDetails() {
        String value = Utils.getPatchesBuildIdentity();
        java.util.regex.Matcher identity = BUILD_IDENTITY.matcher(value == null ? "" : value);
        String build;
        if (identity.matches()) {
            String shortId = L10n.isolate(identity.group(1).substring(0, 8));
            build = "dirty".equals(identity.group(2)) ? L10n.f("Build %1$s (modified)", shortId)
                    : "clean".equals(identity.group(2)) ? L10n.f("Build %1$s (source known)", shortId)
                    : L10n.f("Build %1$s (source unknown)", shortId);
        } else {
            String state = value == null || value.isEmpty() || "unknown".equals(value) ? "unknown" : "unverified";
            build = L10n.f("Build %1$s", L10n.isolate(state));
        }
        return L10n.f("Version %1$s", L10n.isolate(Utils.getPatchesReleaseVersion())) + "\n" + build;
    }

    /**
     * Asks GitHub for the newest release now, and says what the last try found. The tap is the
     * request for that one check, so it runs with the switch off too.
     */
    Preference checkNowRow(Context context) {
        Row row = new Row(context);
        row.setKey(CHECK_NOW);
        row.setTitle(L10n.t("Check now"));
        row.setPersistent(false);
        // The tap starts the check and the row says how it went: nothing opens, so no chevron.
        row.actsAtOnce = true;
        row.setSummary(ReleaseCheck.checkNowSummary());
        row.setOnPreferenceClickListener(p -> {
            if (!ReleaseCheck.checkNow()) Utils.showToastLong(L10n.t("Couldn't start that. Try again in a moment."));
            p.setSummary(ReleaseCheck.checkNowSummary());
            return true;
        });
        checkNowRow = row;
        return row;
    }

    /**
     * What Android says about sending Facebook's web addresses here, and the way to its page for
     * them (Morphe Manager #1028). The page opens over Facebook, so the row reads the state again
     * on the way back.
     */
    Preference supportedLinksRow(Context context) {
        Row row = new Row(context);
        row.setKey(SUPPORTED_LINKS);
        row.setTitle(L10n.t("Supported links"));
        row.setPersistent(false);
        row.setSummary(SupportedLinks.summary(SupportedLinks.read(context).state));
        row.setOnPreferenceClickListener(p -> {
            openLinkSettings(context);
            return true;
        });
        return row;
    }

    /**
     * Why Android won't send Facebook's links here by itself. Its title reads like a way to choose them,
     * so a tap opens the same page as Supported links instead of doing nothing (#792).
     */
    Preference chooseLinksRow(Context context) {
        Row row = new Row(context);
        row.setKey(CHOOSE_LINKS);
        row.setTitle(L10n.t("Choose which links open here"));
        row.setSummary(L10n.t("Android can't verify a patched Facebook for Facebook links. Selecting the addresses yourself "
                + "sends those links here. Your other link settings stay."));
        row.setPersistent(false);
        row.setOnPreferenceClickListener(p -> {
            openLinkSettings(context);
            return true;
        });
        return row;
    }

    /**
     * The way to the link page of each of Meta's apps on the phone that may hold an address that
     * doesn't open here, under Supported links: Meta App Manager (#30), Messenger and Instagram
     * (#78). Android won't let a person select an address another app is verified for, so that app
     * has to let go first.
     */
    List<Preference> linkHolderRows(Context context) {
        SupportedLinks.Snapshot snapshot = SupportedLinks.read(context);
        List<Preference> rows = new ArrayList<>();
        for (SupportedLinks.Holder holder : SupportedLinks.Holder.values()) {
            if (!SupportedLinks.mayHoldLinks(holder, snapshot, SupportedLinks.isOn(context, holder))) continue;
            Row row = new Row(context);
            row.setKey(holder.rowKey);
            row.setTitle(holder.title());
            row.setPersistent(false);
            row.setSummary(SupportedLinks.holderSummary(holder, snapshot));
            row.setOnPreferenceClickListener(p -> {
                openLinkPage(SupportedLinks.holderIntents(holder), holder.reportKey, holder.notOpened());
                return true;
            });
            rows.add(row);
        }
        // Any other app holding an address that doesn't open here, Facebook Lite among them (#644),
        // under its own name on the phone.
        otherLinkHolders.clear();
        List<SupportedLinks.OtherHolder> others = SupportedLinks.otherHolders(context, snapshot);
        for (int i = 0; i < others.size(); i++) {
            SupportedLinks.OtherHolder other = others.get(i);
            String key = OTHER_LINK_HOLDER + i;
            Row row = new Row(context);
            row.setKey(key);
            row.setTitle(other.label);
            row.setPersistent(false);
            row.setSummary(SupportedLinks.otherHolderSummary(other, snapshot));
            row.setOnPreferenceClickListener(p -> {
                openLinkPage(SupportedLinks.otherHolderIntents(other), "link holder", SupportedLinks.otherHolderNotOpened());
                return true;
            });
            otherLinkHolders.put(key, other);
            rows.add(row);
        }
        return rows;
    }

    /**
     * The card under the status card while none of Facebook's main addresses opens here, on Android
     * 12 and newer (#767), or null. Its Open button opens Android's page for this app's links, as
     * the Supported links row does, and Hide takes it away for good. Once an address opens here,
     * the way back from that page takes it away ({@link #showSupportedLinks}).
     */
    @Nullable
    private Preference linksCard(Context context) {
        if (SupportedLinks.Stored.CARD_HIDDEN.savedValue() || !SupportedLinks.cardOwed(SupportedLinks.read(context))) {
            return null;
        }
        SettingsRows.CardRow card = new SettingsRows.CardRow(context, () -> openLinkSettings(context), this::hideLinksCard);
        card.setKey(LINKS_CARD);
        card.setTitle(SupportedLinks.cardTitle());
        card.setSummary(SupportedLinks.cardSummary());
        return card;
    }

    private void hideLinksCard() {
        SupportedLinks.Stored.CARD_HIDDEN.save(true);
        dropLinksCard();
    }

    private void dropLinksCard() {
        PreferenceScreen screen = getPreferenceScreen();
        Preference card = screen == null ? null : screen.findPreference(LINKS_CARD);
        if (card != null) screen.removePreference(card);
    }

    private void showSupportedLinks() {
        if (getPreferenceScreen() == null) return;
        Preference card = findPreference(LINKS_CARD);
        Preference row = findPreference(SUPPORTED_LINKS);
        if (row == null && card == null) return;
        // One answer from Android for the card and every row, so they can't disagree.
        SupportedLinks.Snapshot snapshot = SupportedLinks.read((row != null ? row : card).getContext());
        if (card != null && !SupportedLinks.cardOwed(snapshot)) dropLinksCard();
        if (row == null) return;
        row.setSummary(SupportedLinks.summary(snapshot.state));
        for (SupportedLinks.Holder holder : SupportedLinks.Holder.values()) {
            Preference holderRow = findPreference(holder.rowKey);
            if (holderRow != null) holderRow.setSummary(SupportedLinks.holderSummary(holder, snapshot));
        }
        for (Map.Entry<String, SupportedLinks.OtherHolder> other : otherLinkHolders.entrySet()) {
            Preference otherRow = findPreference(other.getKey());
            if (otherRow != null) otherRow.setSummary(SupportedLinks.otherHolderSummary(other.getValue(), snapshot));
        }
    }

    private void openLinkSettings(Context context) {
        openLinkPage(SupportedLinks.settingsIntents(context), "supported links",
                L10n.t("Settings didn't open. Try Facebook's App info."));
    }

    private void openLinkPage(List<Intent> pages, String what, String failure) {
        for (Intent page : pages) {
            try {
                startActivity(page);
                return;
            } catch (ActivityNotFoundException | SecurityException missing) {
                // A phone without Open by default still has the app's own page, which leads there.
            }
        }
        Logger.printInfo(() -> "No settings page opened for " + what);
        Utils.showToastLong(failure);
    }

    @Override
    protected boolean noteRestartPending(Setting<?> setting, Object valueBefore) {
        if (setting != Settings.MARKETPLACE_ONLY && setting != Settings.EVENTS_ONLY) {
            return super.noteRestartPending(setting, valueBefore);
        }
        // This mode can leave the bar unchanged when Marketplace or Events is unavailable. Its
        // observed result, rather than the previous saved switch, decides whether restarting is
        // useful. The two switches share one bar, so they share one answer.
        boolean pending = MarketplaceOnly.state() == MarketplaceOnly.State.RESTART_NEEDED;
        for (Setting<?> mode : new Setting<?>[]{Settings.MARKETPLACE_ONLY, Settings.EVENTS_ONLY}) {
            if (pending && mode == setting) restartPending.add(mode.key);
            else restartPending.remove(mode.key);
        }
        onRestartPendingChanged();
        return pending;
    }

    /**
     * A switch whose change waits for a restart: the card says what the next start brings, and the
     * restart row comes, goes or counts again.
     */
    @Override
    protected void onRestartPendingChanged() {
        Preference card = statusCard;
        Context context = getContext();
        if (card != null && context != null) showStatus(card, context);
        showMarketplaceSettings();
        if (navigation != null) navigation.restartChanged();
    }

    /** A switch turned on here is timed for Switches that are on's Newest order (#604). */
    @Override
    protected void onSettingChanged(Preference pref, Setting<?> setting, Object valueBefore) {
        if (!(setting instanceof BooleanSetting)) return;
        Object now = setting.savedValue();
        if (java.util.Objects.equals(valueBefore, now)) return;
        Context context = getContext();
        FavoriteSwitchesScreen.noteTurned(context == null ? Utils.getContext() : context,
                setting.key, Boolean.TRUE.equals(now));
    }

    @Override
    protected void updateUIAvailability() {
        super.updateUIAvailability();
        showPostPlaces();
        showMarketplaceSettings();
        showSaveFolder();
        noteSeeThroughRestart();
        if (refreshWaysIn != null) refreshWaysIn.run();
    }

    /** No setting is behind a filter's places row, so its summary and greying are redone here. */
    private void showPostPlaces() {
        if (getPreferenceScreen() == null) return;
        for (PostPlaces places : PostPlaces.values()) places.showSaved(findPreference(places.rowKey));
    }

    /**
     * See-through bars shows right away, except on a kept tab bar, whose layout Facebook builds as
     * the main screen starts (#250). That change waits for a restart, and the restart row says so
     * under the switch's own key, the way a restart-gated switch does; put back, it owes nothing.
     * Asked after every change on the page, since the switch itself isn't restart-gated.
     */
    private void noteSeeThroughRestart() {
        String key = Settings.TRANSLUCENT_BARS.key;
        boolean changed = TabBarScrollAway.seeThroughRestartOwed()
                ? restartPending.add(key) : restartPending.remove(key);
        if (changed) onRestartPendingChanged();
    }

    @Override
    protected void updateUIToSettingValues() {
        super.updateUIToSettingValues();
        showPostPlaces();
        showMarketplaceSettings();
        showSaveFolder();
        showShareItemsSummary();
        showMarketplaceSellersSummary();
        showMenuTilesSummary();
        showFeedTypesSummary();
        showLeftOutReactionsSummary();
        showPostMenuItemsSummary();
        for (TabBarChoices.Pair pair : TabBarChoices.Pair.values()) {
            if (getPreferenceScreen() != null) TabBarChoices.showSaved(findPreference(pair.rowKey), pair);
        }
        if (getPreferenceScreen() != null) {
            TabOrderRow.showSaved(findPreference(TabOrderRow.ROW));
            MenuOrderRow.showSaved(findPreference(MenuOrderRow.POST_ROW), false);
            MenuOrderRow.showSaved(findPreference(MenuOrderRow.REEL_ROW), true);
            MenuTileOrderRow.showSaved(findPreference(MenuTileOrderRow.ROW));
        }
        if (refreshWaysIn != null) refreshWaysIn.run();
    }

    /**
     * Switches a choice row saved together: each that waits for a restart says so, the way a
     * flipped switch does, and the restart message shows once for the lot.
     */
    void savedTogether(Map<Setting<?>, Object> before) {
        boolean pending = false;
        for (Map.Entry<Setting<?>, Object> change : before.entrySet()) {
            pending |= noteRestartPending(change.getKey(), change.getValue());
        }
        updateUIAvailability();
        if (pending && isAdded()) showRestartDialog(getContext());
    }

    /** No setting is behind the Menu tiles row's key, so its summary is redone here after an import. */
    private void showMenuTilesSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(AppPages.MENU_TILES_ROW);
        if (row != null) row.setSummary(AppPages.menuTilesSummary(MenuTiles.hidden()));
    }

    /** No setting is behind the Feed types row's key, so its summary is redone here after an import. */
    private void showFeedTypesSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(FeedPages.FEED_TYPES_ROW);
        if (row != null) {
            row.setSummary(FeedPages.feedTypesSummary(FeedTypeNames.hidden()));
        }
    }

    /**
     * No setting is behind the reactions to leave out row's key, so its summary is redone here after
     * an import. Without it the row kept naming the reactions the file had just cleared (#721).
     */
    private void showLeftOutReactionsSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(FeedPages.LEFT_OUT_REACTIONS_ROW);
        if (row != null) row.setSummary(FeedPages.leftOutReactionsSummary(Settings.PREVIEW_LEFT_OUT_REACTIONS.get()));
    }

    /** No setting is behind the 3-dot menu items row's key, so its summary is redone here after an import. */
    private void showPostMenuItemsSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(FeedPages.POST_MENU_ITEMS_ROW);
        if (row != null) row.setSummary(FeedPages.postMenuItemsSummary(PostMenuItems.hidden()));
    }

    /** No setting is behind the Marketplace sellers row's key, so its summary is redone here after an import. */
    private void showMarketplaceSellersSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(AppPages.MARKETPLACE_SELLERS_ROW);
        if (row != null) row.setSummary(AppPages.marketplaceSellersSummary(MarketplaceSellers.hidden()));
    }

    /** No setting is behind the share sheet row's key, so its summary is redone here after an import. */
    private void showShareItemsSummary() {
        if (getPreferenceScreen() == null) return;
        Preference row = findPreference(AppPages.SHARE_ITEMS_ROW);
        if (row != null) row.setSummary(AppPages.shareItemsSummary(ShareSheetItems.hidden()));
    }

    /**
     * The folder row names the top folder Save to picks, in its summary and its dialog, so it's
     * redone after a tap on either row or an import.
     */
    private void showSaveFolder() {
        if (getPreferenceScreen() == null) return;
        Preference folder = findPreference(Settings.SAVE_FOLDER.key);
        if (!(folder instanceof FolderRow)) return;
        FolderRow row = (FolderRow) folder;
        row.setSummary(folderSummary(SaveFolder.sanitize(row.getText())));
        row.setDialogMessage(folderDialogMessage(Settings.SAVE_TO.savedValue()));
        for (String key : new String[]{Settings.VIDEO_SUBFOLDER.key, Settings.PHOTO_SUBFOLDER.key}) {
            Preference subfolder = findPreference(key);
            if (subfolder instanceof SubfolderRow) ((SubfolderRow) subfolder).showSummary();
        }
    }

    /**
     * Recomputed after a tap, an import or a resumed page; no saved start-tab choice is changed.
     * The start tab's rows are redone without Marketplace only too, since Hide the Reels tab changes
     * what a chosen Reels tab does.
     */
    private void showMarketplaceSettings() {
        if (getPreferenceScreen() == null) return;
        Preference mode = findPreference(Settings.MARKETPLACE_ONLY.key);
        Preference events = findPreference(Settings.EVENTS_ONLY.key);
        boolean marketplaceSelected = mode != null && Settings.MARKETPLACE_ONLY.savedValue();
        boolean eventsSelected = events != null && Settings.EVENTS_ONLY.savedValue() && !marketplaceSelected;
        boolean selected = marketplaceSelected || eventsSelected;
        if (mode != null) {
            mode.setSummary(marketplaceSummary());
            Preference quiet = findPreference(Settings.MARKETPLACE_QUIET_NOTIFICATIONS.key);
            if (quiet != null) quiet.setEnabled(marketplaceSelected);
            Preference prefetch = findPreference(Settings.MARKETPLACE_SKIP_FEED_PREFETCH.key);
            if (prefetch != null) prefetch.setEnabled(marketplaceSelected);
        }
        if (events != null) events.setSummary(eventsSummary());
        Preference regular = findPreference("action_regular_facebook");
        if (regular != null) {
            regular.setEnabled(selected);
            // Greyed out, it says what it's for rather than promising tabs that are already back.
            regular.setSummary(selected
                    ? L10n.t("Restore the normal tabs at the next restart. Your other settings stay saved.")
                    : L10n.t("For when Marketplace only or Events only is on. Neither is on now."));
        }
        String chooses = marketplaceSelected
                ? L10n.t("Marketplace only chooses the opening tab. Your previous choice stays saved.")
                : L10n.t("Events only chooses the opening tab. Your previous choice stays saved.");
        Preference chosen = findPreference(Settings.OPEN_ON_CHOSEN_TAB.key);
        if (chosen != null) {
            chosen.setEnabled(!selected);
            chosen.setSummary(selected ? chooses
                    : L10n.t("Choose where Facebook opens from its icon. Notifications and links still open their destination."));
        }
        Preference tab = findPreference(Settings.START_TAB.key);
        if (tab != null) {
            tab.setEnabled(!selected);
            tab.setSummary(selected ? chooses : startTabSummary(Settings.START_TAB.savedValue()));
        }
        Preference subtab = findPreference(Settings.FEEDS_SUBTAB.key);
        if (subtab != null) {
            subtab.setEnabled(!selected);
            subtab.setSummary(selected ? chooses : feedsSubtabSummary(Settings.FEEDS_SUBTAB.savedValue()));
        }
    }

    /** The AMOLED row under Patched: black, or the Background colour the patch was given (issue #34). */
    static String amoledSummary(int background) {
        if (background == Color.BLACK) {
            return L10n.t("Dark mode uses black instead of dark gray. Turn on dark mode in Facebook to see it.");
        }
        String colour = String.format(Locale.ROOT, "#%06X", background & 0xFFFFFF);
        return L10n.f("Dark mode uses %1$s instead of dark gray. Turn on dark mode in Facebook to see it.",
                L10n.isolate(colour));
    }

    static String marketplaceSummary() {
        // The state is the single-tab mode's, so it's Marketplace's only while Marketplace is the kept tab.
        if (!MarketplaceOnly.stateIsFor(StartTab.MARKETPLACE)) {
            return L10n.t("Off. Turn on to open Marketplace and hide the feed and other social tabs after restarting Facebook.");
        }
        switch (MarketplaceOnly.state()) {
            case ACTIVE:
                return L10n.t("Active. Marketplace, Notifications and Profile/Menu stay. Find Hushfacebook settings in Menu, under Settings and privacy.");
            case RESTART_NEEDED:
                return Settings.MARKETPLACE_ONLY.savedValue()
                        ? L10n.t("Restart needed. Marketplace only will turn on the next time Facebook starts.")
                        : L10n.t("Restart needed. The normal tabs will return the next time Facebook starts.");
            case PAUSED:
                return L10n.t("Paused with Hushfacebook. Your Marketplace choice stays saved. Tabs already hidden return after a restart while paused.");
            case HIDDEN:
                return L10n.t("Marketplace is hidden in Facebook's tab settings. Show it under Settings, Tab bar, Customize the bar. Your normal tabs stay available.");
            case MISSING:
                return L10n.t("Marketplace unavailable. Facebook hasn't supplied a Marketplace tab for this account. Your normal tabs stay available.");
            case UNREADABLE:
                return L10n.t("Couldn't check the tab bar. Your normal tabs stay available. Restart Facebook to try again.");
            case WAITING:
                return L10n.t("Waiting for Facebook's tab bar. Marketplace only will apply when Facebook builds it.");
            default:
                return L10n.t("Off. Turn on to open Marketplace and hide the feed and other social tabs after restarting Facebook.");
        }
    }

    /** Events only's row, the same states as {@link #marketplaceSummary} for the Events tab. */
    static String eventsSummary() {
        String off = L10n.t("Off. Turn on to open Events and hide the feed and other social tabs after restarting Facebook.");
        // Marketplace only wins while both are on, and the row is greyed out until it's off.
        if (Settings.MARKETPLACE_ONLY.savedValue()) {
            return off + " " + L10n.f("Turn off %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.MARKETPLACE_ONLY)));
        }
        if (!MarketplaceOnly.stateIsFor(StartTab.EVENTS)) return off;
        switch (MarketplaceOnly.state()) {
            case ACTIVE:
                return L10n.t("Active. Events, Notifications and Profile/Menu stay. Find Hushfacebook settings in Menu, under Settings and privacy.");
            case RESTART_NEEDED:
                return Settings.EVENTS_ONLY.savedValue()
                        ? L10n.t("Restart needed. Events only will turn on the next time Facebook starts.")
                        : L10n.t("Restart needed. The normal tabs will return the next time Facebook starts.");
            case PAUSED:
                return L10n.t("Paused with Hushfacebook. Your Events choice stays saved. Tabs already hidden return after a restart while paused.");
            case HIDDEN:
                return L10n.t("Events is hidden in Facebook's tab settings. Pin it under Settings, Tab bar, Customize the bar. Your normal tabs stay available.");
            case MISSING:
                return L10n.t("Events isn't on your tab bar. Pin it under Settings, Tab bar, Customize the bar, then restart Facebook. Your normal tabs stay available.");
            case UNREADABLE:
                return L10n.t("Couldn't check the tab bar. Your normal tabs stay available. Restart Facebook to try again.");
            case WAITING:
                return L10n.t("Waiting for Facebook's tab bar. Events only will apply when Facebook builds it.");
            default:
                return off;
        }
    }

    /**
     * Why this start runs paused, what a pause does and doesn't reach, and that nothing the reader
     * saved has changed. {@code folder} is where the marker file is ({@link #markerFolder(Context)}).
     */
    static String pausedSummary(HushfacebookPause.Reason reason, String folder) {
        String why;
        switch (reason) {
            case CRASH_LOOP:
                // Only a crash, a native crash or a hang counts toward safe mode (HushfacebookPause).
                why = L10n.t("Facebook crashed or froze within a minute of starting three times in a row, so "
                        + "Hushfacebook paused itself.");
                break;
            case MARKER_FILE:
                why = L10n.f("A file named %1$s in %2$s paused Hushfacebook.",
                        L10n.isolate(HushfacebookPause.MARKER_FILE_NAME), L10n.isolate(folder));
                break;
            default:
                why = L10n.t("You paused Hushfacebook.");
                break;
        }
        return why + " " + L10n.t("Every switch but Debug logging and Lock Facebook acts as if it were off, and "
                + "what was set when you patched stays in. Your settings stay as they are.");
    }

    /**
     * Where the marker file goes, the way a file manager shows it: the app's own files folder, not
     * the folder above it, which is the one a person finds first.
     */
    static String markerFolder(String packageName) {
        return "Android/data/" + packageName + "/files";
    }

    /** The marker's other folder, the one adb can write on Android 11. */
    static String mediaMarkerFolder(String packageName) {
        return "Android/media/" + packageName;
    }

    /** The folder of the marker that is there now, the files folder when neither is. */
    static String markerFolder(Context context) {
        java.io.File present = HushfacebookPause.presentMarker(context);
        String packageName = context.getPackageName();
        return present != null && present.equals(HushfacebookPause.mediaMarkerFile(context))
                ? mediaMarkerFolder(packageName) : markerFolder(packageName);
    }

    /**
     * The theme every row and dialog on this screen is built with, over Facebook's own: dark
     * Material, or with the Material You theme in the build, the phone's dark or light setting.
     */
    static Context themed(Context base) {
        return new ContextThemeWrapper(base, ScreenColors.themeFor(base));
    }

    /** The recovery page draws on the same page as the rows, so it gets the same theme. */
    @Override
    protected Context pageContext(Activity activity) {
        return themed(activity);
    }

    @Override
    protected ErrorActionStyler errorActionStyler() {
        return ScreenColors::recoveryAction;
    }

    @Override
    protected void styleInitializationMessage(View row) {
        ScreenColors.recoveryMessage(row);
    }

    static PreferenceCategory category(PreferenceScreen screen, String title) {
        PreferenceCategory category = new Heading(screen.getContext());
        category.setTitle(title);
        screen.addPreference(category);
        return category;
    }

    /**
     * A small heading in [section] over the rows added after it. One left with no row under it,
     * when this build lacks every patch those rows need, is taken off by {@link #dropEmptySubheadings}.
     */
    static void subheading(PreferenceCategory section, String title) {
        Subheading heading = new Subheading(section.getContext());
        heading.setTitle(title);
        section.addPreference(heading);
    }

    /** Takes off each subheading with no row under it before the next subheading or the section's end. */
    static void dropEmptySubheadings(PreferenceScreen screen) {
        for (int i = 0; i < screen.getPreferenceCount(); i++) {
            if (!(screen.getPreference(i) instanceof PreferenceCategory)) continue;
            PreferenceCategory section = (PreferenceCategory) screen.getPreference(i);
            for (int row = section.getPreferenceCount() - 1; row >= 0; row--) {
                Preference item = section.getPreference(row);
                boolean empty = row + 1 == section.getPreferenceCount()
                        || section.getPreference(row + 1) instanceof Subheading;
                if (item instanceof Subheading && empty) section.removePreference(item);
            }
        }
    }

    static Toggle toggle(Context context, BooleanSetting setting, String summary) {
        return toggle(context, setting, SwitchLabels.title(setting), summary);
    }

    static Toggle toggle(Context context, BooleanSetting setting, String title, String summary) {
        Toggle preference = new Toggle(context);
        preference.setKey(setting.key);
        preference.setTitle(title);
        preference.setSummary(summary);
        return preference;
    }

    /**
     * The quality a video save asks for. The list's values are the setting's own names, which is
     * what the shared page syncs a list by, and the summary says what the choice does.
     */
    static QualityRow qualityRow(Context context) {
        QualityRow row = new QualityRow(context);
        row.setKey(Settings.DOWNLOAD_QUALITY.key);
        row.setTitle(L10n.t("Download quality"));
        row.setDialogTitle(L10n.t("Download quality"));
        // A list's dialog keeps DialogPreference's Cancel, which Android fills in the activity's
        // language unless it's set here, as the folder and file name rows' are.
        row.setNegativeButtonText(L10n.t("Cancel"));
        DownloadQuality[] qualities = DownloadQuality.values();
        CharSequence[] entries = new CharSequence[qualities.length];
        CharSequence[] values = new CharSequence[qualities.length];
        for (int i = 0; i < qualities.length; i++) {
            entries[i] = qualityLabel(qualities[i]);
            values[i] = qualities[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.DOWNLOAD_QUALITY.savedValue().name());
        return row;
    }

    /**
     * What the list shows for [quality]: a word for the two ends, the label itself between them.
     * The list a save asks with ({@code QualityChooser}) shows the same.
     */
    public static String qualityLabel(DownloadQuality quality) {
        switch (quality) {
            case BEST:
                return L10n.t("Best");
            case SMALLEST:
                return L10n.t("Smallest");
            default:
                return L10n.isolate(quality.ceilingLabel());
        }
    }

    /**
     * What a save does with [quality], for the row's summary. A cap takes the best rendition at or
     * under it, and only a video with nothing that low goes above it ({@link DownloadQuality}), so
     * the sentence names both directions: "the closest quality" alone read as 1080p beating 240p
     * under a 720p cap, and the save picks 240p.
     */
    static String qualitySummary(DownloadQuality quality) {
        switch (quality) {
            case BEST:
                return L10n.t("Each video saves at the best quality the player streams.");
            case SMALLEST:
                return L10n.t("Each video saves at its lowest quality, for the smallest file.");
            default:
                return L10n.f("Each video saves at %1$s or the closest quality below it. A video with nothing "
                        + "that low saves at the closest quality above.", L10n.isolate(quality.ceilingLabel()));
        }
    }

    /**
     * The tab a start from the launcher icon opens on. Like the quality row, its values are the
     * setting's own names and its summary says what the choice does.
     */
    static StartTabRow startTabRow(Context context) {
        StartTabRow row = new StartTabRow(context);
        row.setKey(Settings.START_TAB.key);
        row.setTitle(L10n.t("Tab to open on"));
        row.setDialogTitle(L10n.t("Tab to open on"));
        // Android's own Cancel follows the activity's language, as the quality row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        StartTab[] tabs = StartTab.choices().toArray(new StartTab[0]);
        CharSequence[] entries = new CharSequence[tabs.length];
        CharSequence[] values = new CharSequence[tabs.length];
        for (int i = 0; i < tabs.length; i++) {
            entries[i] = tabLabel(tabs[i]);
            values[i] = tabs[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.START_TAB.savedValue().name());
        return row;
    }

    /** What the list, its summary and an import's preview call [tab]: the tab's name in Facebook. */
    static String tabLabel(StartTab tab) {
        switch (tab) {
            case HOME:
                return L10n.t("Home");
            case FEEDS:
                return L10n.t("Feeds");
            case VIDEO:
                return L10n.t("Video");
            case FRIENDS:
                return L10n.t("Friends");
            case NOTIFICATIONS:
                return L10n.t("Notifications");
            case MENU:
                return L10n.t("Menu");
            case STORIES:
                return L10n.t("Stories");
            case EVENTS:
                return L10n.t("Events");
            default:
                return L10n.t("Marketplace");
        }
    }

    /**
     * What a start does with [tab], for the row's summary. Facebook opens Home for a tab the
     * account's tab bar hasn't got, so the summary says so rather than promise the tab. A Reels tab
     * Hide the Reels tab keeps off the bar is asked for as Home, and the summary says that instead.
     * Feeds is the exception: off the bar, for either reason, its own page opens over Home
     * (StartTabRoute's openFeedsPage). Stories is no tab at all, so its page always does.
     */
    static String startTabSummary(StartTab tab) {
        if (tab == StartTab.STORIES) return L10n.t("Facebook opens on a page with only stories. Back goes to Home.");
        if (tab == StartTab.FEEDS) {
            return L10n.t("Facebook opens on Feeds. If your tab bar doesn't have it, the Feeds page opens over Home.");
        }
        if (tab == StartTab.VIDEO && Settings.HIDE_REELS_TAB.savedValue() && PatchFamily.REELS_TAB.inBuild()) {
            return L10n.t("Facebook opens on Home while Hide the Reels tab is on, since Video is off the tab bar. "
                    + "Your choice stays saved.");
        }
        HiddenTabs.Tab hidden = HiddenTabs.Tab.forStart(tab);
        if (hidden != null && hidden.setting().savedValue() && PatchFamily.HIDDEN_TABS.inBuild()) {
            return L10n.f("Facebook opens on Home while %1$s is on, since %2$s is off the tab bar. Your choice stays saved.",
                    SwitchLabels.title(hidden.setting()), tabLabel(tab));
        }
        return L10n.f("Facebook opens on %1$s. If your tab bar doesn't have it, Facebook opens on Home.",
                tabLabel(tab));
    }

    /**
     * The filter the Feeds tab opens on after a start the start tab sends there (#56). Like the
     * start tab row, its values are the setting's own names and its summary says what the choice
     * does.
     */
    static FeedsSubtabRow feedsSubtabRow(Context context) {
        FeedsSubtabRow row = new FeedsSubtabRow(context);
        row.setKey(Settings.FEEDS_SUBTAB.key);
        row.setTitle(L10n.t("Feeds opens on"));
        row.setDialogTitle(L10n.t("Feeds opens on"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        FeedsSubtab[] subtabs = FeedsSubtab.values();
        CharSequence[] entries = new CharSequence[subtabs.length];
        CharSequence[] values = new CharSequence[subtabs.length];
        for (int i = 0; i < subtabs.length; i++) {
            entries[i] = feedsSubtabLabel(subtabs[i]);
            values[i] = subtabs[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.FEEDS_SUBTAB.savedValue().name());
        return row;
    }

    /** The language Translate posts translates to. The first choice goes by the phone's language. */
    static TranslateToRow translateToRow(Context context) {
        TranslateToRow row = new TranslateToRow(context);
        row.setKey(Settings.TRANSLATE_TO.key);
        row.setTitle(L10n.t("Translate to"));
        row.setDialogTitle(L10n.t("Translate to"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        List<String> codes = TranslateLanguages.codes();
        CharSequence[] entries = new CharSequence[codes.size() + 1];
        CharSequence[] values = new CharSequence[codes.size() + 1];
        entries[0] = L10n.t("The phone's language");
        values[0] = "";
        for (int i = 0; i < codes.size(); i++) {
            entries[i + 1] = TranslateLanguages.name(codes.get(i));
            values[i + 1] = codes.get(i);
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.TRANSLATE_TO.savedValue());
        return row;
    }

    /**
     * Settings language (#582): the language Facebook runs in first, then English and every table,
     * each named in itself, so the way back reads whatever was picked. A pick owes a restart.
     */
    static SettingsLanguageRow settingsLanguageRow(Context context) {
        SettingsLanguageRow row = new SettingsLanguageRow(context);
        row.setKey(BaseSettings.SETTINGS_LANGUAGE.key);
        row.setTitle(L10n.t("Settings language"));
        row.setDialogTitle(L10n.t("Settings language"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        List<String> tags = L10nLanguages.tags();
        CharSequence[] entries = new CharSequence[tags.size() + 1];
        CharSequence[] values = new CharSequence[tags.size() + 1];
        entries[0] = L10n.t("Same as Facebook");
        values[0] = "";
        for (int i = 0; i < tags.size(); i++) {
            // Each language's own name, never translated, so it reads the same way round in any layout.
            entries[i + 1] = L10n.isolate(L10nLanguages.name(tags.get(i)));
            values[i + 1] = tags.get(i);
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(BaseSettings.SETTINGS_LANGUAGE.savedValue());
        return row;
    }

    /** What the list, its summary and an import's preview call [subtab]: the filter's name in Facebook. */
    static String feedsSubtabLabel(FeedsSubtab subtab) {
        switch (subtab) {
            case FAVORITES:
                return L10n.t("Favorites");
            case FRIENDS:
                return L10n.t("Friends");
            case GROUPS:
                return L10n.t("Groups");
            case PAGES:
                return L10n.t("Pages");
            default:
                return L10n.t("All");
        }
    }

    /**
     * What a start on the Feeds tab does with [subtab], for the row's summary. A filter the Feeds
     * tab hasn't got leaves it as it opened, so the summary says so rather than promise the filter.
     */
    static String feedsSubtabSummary(FeedsSubtab subtab) {
        if (subtab == FeedsSubtab.ALL) {
            return L10n.t("When Facebook opens on Feeds, the Feeds tab opens on the filter Facebook picks.");
        }
        return L10n.f("When Facebook opens on Feeds, the Feeds tab opens on %1$s. If your Feeds tab doesn't "
                + "have it, it opens as usual.", feedsSubtabLabel(subtab));
    }

    /**
     * Which of the Feeds tab's filters Home shows while Following feed on Home is on. Like the
     * Feeds filter row, its values are the setting's own names and its summary says what the
     * choice does.
     */
    static HomeFeedRow homeFeedRow(Context context) {
        HomeFeedRow row = new HomeFeedRow(context);
        row.setKey(Settings.HOME_FEED.key);
        row.setTitle(L10n.t("Home shows"));
        row.setDialogTitle(L10n.t("Home shows"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        FeedsSubtab[] feeds = FeedsSubtab.values();
        CharSequence[] entries = new CharSequence[feeds.length];
        CharSequence[] values = new CharSequence[feeds.length];
        for (int i = 0; i < feeds.length; i++) {
            entries[i] = feedsSubtabLabel(feeds[i]);
            values[i] = feeds[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.HOME_FEED.savedValue().name());
        return row;
    }

    /**
     * What Home shows with [feed], for the row's summary. A filter Facebook hasn't got leaves Home
     * on All, so the summary says so rather than promise the filter. Home only asks for the filter:
     * on the S22 (583, 2026-10-20) Home with Friends got 39 suggested posts, 21 ads and 2 friends'
     * posts in the request that drew it, so the summary names the switches that take those out.
     */
    static String homeFeedSummary(FeedsSubtab feed) {
        if (feed == FeedsSubtab.ALL) return L10n.t("Home shows the same posts as All in the Feeds tab.");
        return L10n.f("Home asks Facebook for the posts %1$s shows in the Feeds tab. When there's nothing new "
                + "there, Facebook can fill Home with suggested posts and reels, which %2$s and %3$s take out. "
                + "If Facebook doesn't have that feed, Home shows All.", feedsSubtabLabel(feed),
                SwitchLabels.title(Settings.HIDE_SUGGESTED_FOR_YOU), SwitchLabels.title(Settings.HIDE_FEED_REELS));
    }

    /**
     * The order comment sheets ask for. Like the start tab row, its values are the setting's own
     * names and its summary says what the choice does.
     */
    static CommentOrderRow commentOrderRow(Context context) {
        CommentOrderRow row = new CommentOrderRow(context);
        row.setKey(Settings.COMMENT_ORDER.key);
        row.setTitle(L10n.t("Comment order"));
        row.setDialogTitle(L10n.t("Comment order"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        CommentOrder[] orders = CommentOrder.values();
        CharSequence[] entries = new CharSequence[orders.length];
        CharSequence[] values = new CharSequence[orders.length];
        for (int i = 0; i < orders.length; i++) {
            entries[i] = commentOrderLabel(orders[i]);
            values[i] = orders[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.COMMENT_ORDER.savedValue().name());
        pickTurnsOn(row, Settings.COMMENT_ORDER, Settings.DEFAULT_COMMENT_ORDER);
        return row;
    }

    /**
     * A pick in [row] other than [list]'s default turns on [toggle], the switch the list works
     * under. The switch starts off, so a pick on its own used to change nothing until the switch
     * was found too. The switch's own row shows it on through the page's usual sync. Turning the
     * switch off afterwards keeps the pick, and a pick while it's on changes only the list.
     */
    static void pickTurnsOn(ListPreference row, EnumSetting<?> list, BooleanSetting toggle) {
        row.setOnPreferenceChangeListener((preference, value) -> {
            if (!toggle.savedValue() && !list.defaultValue.name().equals(String.valueOf(value))) toggle.save(true);
            return true;
        });
    }

    /**
     * What the list, its summary and a post menu's Comment order list call [order]: the name
     * Facebook's own sort menu gives it.
     */
    public static String commentOrderLabel(CommentOrder order) {
        switch (order) {
            case MOST_RELEVANT:
                return L10n.t("Most relevant");
            case NEWEST:
                return L10n.t("Newest");
            case ALL_COMMENTS:
                return L10n.t("All comments");
            case OLDEST:
                return L10n.t("Oldest");
            default:
                return L10n.t("Facebook's choice");
        }
    }

    /**
     * What a comment sheet does with [order], for the row's summary. Facebook answers with the
     * order it used and its menu shows that one, so the summary names the menu, and says the post
     * has to offer the order rather than promise it.
     */
    static String commentOrderSummary(CommentOrder order) {
        if (order == CommentOrder.FACEBOOK) {
            return L10n.t("Comments open in the order Facebook picks, which is usually Most relevant.");
        }
        if (order == CommentOrder.OLDEST) {
            // Facebook's own menu names this order All comments, so the summary says which it means.
            return L10n.t("Comments open oldest first, on every post. Facebook's sort menu then shows All comments.");
        }
        return L10n.f("A post's comments open with %1$s picked in their sort menu, where the post offers it.",
                commentOrderLabel(order));
    }

    /**
     * The order groups open in (D#763), built like the comment order row. Facebook's choice is the
     * default, so any other pick turns the switch on.
     */
    static GroupOrderRow groupOrderRow(Context context) {
        GroupOrderRow row = new GroupOrderRow(context);
        row.setKey(Settings.GROUP_ORDER.key);
        row.setTitle(L10n.t("Group order"));
        row.setDialogTitle(L10n.t("Group order"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        GroupOrder[] orders = GroupOrder.values();
        CharSequence[] entries = new CharSequence[orders.length];
        CharSequence[] values = new CharSequence[orders.length];
        for (int i = 0; i < orders.length; i++) {
            entries[i] = groupOrderLabel(orders[i]);
            values[i] = orders[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.GROUP_ORDER.savedValue().name());
        pickTurnsOn(row, Settings.GROUP_ORDER, Settings.DEFAULT_GROUP_ORDER);
        return row;
    }

    /** What the list and its summary call [order]: the name a group's own sort menu gives it. */
    static String groupOrderLabel(GroupOrder order) {
        switch (order) {
            case MOST_RELEVANT:
                return L10n.t("Most relevant");
            case RECENT_ACTIVITY:
                return L10n.t("Recent activity");
            case NEW_POSTS:
                return L10n.t("New posts");
            default:
                return L10n.t("Facebook's choice");
        }
    }

    /**
     * What a group does with [order], for the row's summary. Some groups' menus don't offer every
     * order, and Facebook ignores one the group doesn't have, so the summary says so.
     */
    static String groupOrderSummary(GroupOrder order) {
        if (order == GroupOrder.FACEBOOK) return L10n.t("Groups open in the order Facebook picks.");
        return L10n.f("Groups open sorted by %1$s, where the group offers it.", groupOrderLabel(order));
    }

    /**
     * What Sort loaded reels sorts by (#134). Like the comment order row, its values are the
     * setting's own names and its summary says what the choice does. Newest is the default, so any
     * other pick turns the switch on.
     */
    static ReelsOrderRow reelsOrderRow(Context context) {
        ReelsOrderRow row = new ReelsOrderRow(context);
        row.setKey(Settings.REELS_ORDER.key);
        row.setTitle(L10n.t("Reels order"));
        row.setDialogTitle(L10n.t("Reels order"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        ReelsOrder[] orders = ReelsOrder.values();
        CharSequence[] entries = new CharSequence[orders.length];
        CharSequence[] values = new CharSequence[orders.length];
        for (int i = 0; i < orders.length; i++) {
            entries[i] = reelsOrderLabel(orders[i]);
            values[i] = orders[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.REELS_ORDER.savedValue().name());
        pickTurnsOn(row, Settings.REELS_ORDER, Settings.NEWEST_REELS_FIRST);
        return row;
    }

    /** What the list and its summary call [order]. */
    static String reelsOrderLabel(ReelsOrder order) {
        switch (order) {
            case MOST_LIKED:
                return L10n.t("Most liked");
            default:
                return L10n.t("Newest");
        }
    }

    /**
     * What the Reels tab does with [order], for the row's summary. Only loaded reels move, and a
     * reel whose count Facebook didn't send keeps its place, so the summary says so rather than
     * promise a sort of all of Facebook.
     */
    static String reelsOrderSummary(ReelsOrder order) {
        switch (order) {
            case MOST_LIKED:
                return L10n.t("Of the reels Facebook has loaded, the ones with the most reactions play first.");
            default:
                return L10n.t("Of the reels Facebook has loaded, the newest posted play first.");
        }
    }

    /**
     * How long Facebook may be away before Lock Facebook asks again. Like the comment order row,
     * its values are the setting's own names and its summary says what the choice does.
     */
    static LockAfterRow lockAfterRow(Context context) {
        LockAfterRow row = new LockAfterRow(context);
        row.setKey(Settings.APP_LOCK_AFTER.key);
        row.setTitle(L10n.t("Lock after"));
        row.setDialogTitle(L10n.t("Lock after"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        AppLock.After[] choices = AppLock.After.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = lockAfterLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.APP_LOCK_AFTER.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [after]. */
    static String lockAfterLabel(AppLock.After after) {
        switch (after) {
            case IMMEDIATELY:
                return L10n.t("As soon as you leave");
            case FIVE_MINUTES:
                return L10n.t("5 minutes");
            case FIFTEEN_MINUTES:
                return L10n.t("15 minutes");
            case ONE_HOUR:
                return L10n.t("1 hour");
            default:
                return L10n.t("1 minute");
        }
    }

    /** What a return does with [after], for the row's summary. */
    static String lockAfterSummary(AppLock.After after) {
        if (after == AppLock.After.IMMEDIATELY) return L10n.t("Facebook locks as soon as you leave it.");
        return L10n.f("Facebook locks once you've been away for %1$s.", lockAfterLabel(after));
    }

    /**
     * How long a seen post stays hidden. Like the lock row, its values are the setting's own names
     * and its summary says what the choice does.
     */
    static SeenKeepRow seenKeepRow(Context context) {
        SeenKeepRow row = new SeenKeepRow(context);
        row.setKey(Settings.SEEN_POSTS_KEEP.key);
        // Settings search shows the title on its own, so it names what it keeps hidden.
        row.setTitle(L10n.t("Keep seen posts hidden for"));
        row.setDialogTitle(L10n.t("Keep seen posts hidden for"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        SeenPosts.Keep[] choices = SeenPosts.Keep.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = seenKeepLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.SEEN_POSTS_KEEP.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [keep]. */
    static String seenKeepLabel(SeenPosts.Keep keep) {
        switch (keep) {
            case ONE_DAY:
                return L10n.t("1 day");
            case THREE_DAYS:
                return L10n.t("3 days");
            case THIRTY_DAYS:
                return L10n.t("30 days");
            case NINETY_DAYS:
                return L10n.t("90 days");
            default:
                return L10n.t("7 days");
        }
    }

    /** What the choice does, for the row's summary. */
    static String seenKeepSummary(SeenPosts.Keep keep) {
        return L10n.f("A post you've scrolled past stays out of the feed for %1$s.", seenKeepLabel(keep));
    }

    /**
     * How long the opening pause counts down. Like the lock row, its values are the setting's own
     * names and its summary says what the choice does.
     */
    static PauseLengthRow pauseLengthRow(Context context) {
        PauseLengthRow row = new PauseLengthRow(context);
        row.setKey(Settings.OPENING_PAUSE_LENGTH.key);
        row.setTitle(L10n.t("Pause length"));
        row.setDialogTitle(L10n.t("Pause length"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        OpeningPause.Length[] choices = OpeningPause.Length.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = pauseLengthLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.OPENING_PAUSE_LENGTH.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [length]. */
    static String pauseLengthLabel(OpeningPause.Length length) {
        return length == OpeningPause.Length.TEN_SECONDS ? L10n.t("10 seconds") : L10n.t("5 seconds");
    }

    /** What the choice does, for the row's summary. */
    static String pauseLengthSummary(OpeningPause.Length length) {
        return L10n.f("Open now works after %1$s.", pauseLengthLabel(length));
    }

    /**
     * Your own line at the top of the opening pause. Like the header text row, what's typed is kept
     * as the cover shows it: one line, trimmed, at most {@link OpeningPause#TITLE_MOST} characters.
     */
    static HeaderTextRow pauseTitleRow(Context context) {
        HeaderTextRow row = new HeaderTextRow(context, HushfacebookPreferenceFragment::pauseTitleSummary);
        row.setKey(Settings.OPENING_PAUSE_TITLE.key);
        String title = L10n.t("Pause title");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.f("Your own words at the top of the opening pause, up to %1$d characters. "
                + "Leave it blank for the usual question.", OpeningPause.TITLE_MOST));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(L10n.t("Still want to open Facebook?"));
        row.setText(Settings.OPENING_PAUSE_TITLE.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = OpeningPause.cleanTitle(raw);
            if (clean.equals(raw)) return true;
            ((HeaderTextRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What the Pause title row says for [text]. */
    static String pauseTitleSummary(String text) {
        String shown = OpeningPause.cleanTitle(text);
        if (shown.isEmpty()) return L10n.t("The pause asks if you still want to open Facebook. Type your own words to show them instead.");
        return L10n.f("The pause says %1$s at the top.", L10n.isolate(shown));
    }

    /** How long Take breaks lets browsing go. Its values are the setting's own names. */
    static BreakRow breakAfterRow(Context context) {
        BreakRow row = new BreakRow(context, value -> breakAfterSummary(breakAfter(value)));
        row.setKey(Settings.BREAK_AFTER.key);
        row.setTitle(L10n.t("Break after"));
        row.setDialogTitle(L10n.t("Break after"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BreakTimer.Use[] choices = BreakTimer.Use.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = minutesLabel(choices[i].minutes);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BREAK_AFTER.savedValue().name());
        return row;
    }

    /** How long a Take breaks break lasts. Its values are the setting's own names. */
    static BreakRow breakLengthRow(Context context) {
        BreakRow row = new BreakRow(context, value -> breakLengthSummary(breakLength(value)));
        row.setKey(Settings.BREAK_LENGTH.key);
        row.setTitle(L10n.t("Break length"));
        row.setDialogTitle(L10n.t("Break length"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BreakTimer.Length[] choices = BreakTimer.Length.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = minutesLabel(choices[i].minutes);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BREAK_LENGTH.savedValue().name());
        return row;
    }

    /** How many reels start a reels break, under Also break after reels. Its values are the setting's own names. */
    static BreakRow breakReelsRow(Context context) {
        BreakRow row = new BreakRow(context, value -> breakReelsSummary(breakReels(value)),
                Settings.TAKE_BREAKS, Settings.BREAK_AFTER_REELS);
        row.setKey(Settings.BREAK_REELS.key);
        row.setTitle(L10n.t("Reels before a break"));
        row.setDialogTitle(L10n.t("Reels before a break"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BreakTimer.Reels[] choices = BreakTimer.Reels.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = reelsLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BREAK_REELS.savedValue().name());
        return row;
    }

    private static BreakTimer.Reels breakReels(@Nullable String name) {
        for (BreakTimer.Reels reels : BreakTimer.Reels.values()) {
            if (reels.name().equals(name)) return reels;
        }
        return BreakTimer.Reels.TWENTY;
    }

    /** What the reels list calls [reels]. */
    static String reelsLabel(BreakTimer.Reels reels) {
        return L10n.f("%1$d reels", reels.count);
    }

    /** What the reel count does, for its row's summary. */
    static String breakReelsSummary(BreakTimer.Reels reels) {
        return L10n.f("A break starts once you've watched %1$d different reels.", reels.count);
    }

    /** How many posts start a posts break, under Also break after posts. Its values are the setting's own names. */
    static BreakRow breakPostsRow(Context context) {
        BreakRow row = new BreakRow(context, value -> breakPostsSummary(breakPosts(value)),
                Settings.TAKE_BREAKS, Settings.BREAK_AFTER_POSTS);
        row.setKey(Settings.BREAK_POSTS.key);
        row.setTitle(L10n.t("Posts before a break"));
        row.setDialogTitle(L10n.t("Posts before a break"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BreakTimer.Posts[] choices = BreakTimer.Posts.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = postsLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BREAK_POSTS.savedValue().name());
        return row;
    }

    private static BreakTimer.Posts breakPosts(@Nullable String name) {
        for (BreakTimer.Posts posts : BreakTimer.Posts.values()) {
            if (posts.name().equals(name)) return posts;
        }
        return BreakTimer.Posts.THIRTY;
    }

    /** What the posts list calls [posts]. */
    static String postsLabel(BreakTimer.Posts posts) {
        return L10n.f("%1$d posts", posts.count);
    }

    /** What the post count does, for its row's summary. */
    static String breakPostsSummary(BreakTimer.Posts posts) {
        return L10n.f("A break starts once you've scrolled past %1$d different posts.", posts.count);
    }

    /** How long Daily total lets browsing go in a day, under its switch. Its values are the setting's own names. */
    static BreakRow breakDailyRow(Context context) {
        BreakRow row = new BreakRow(context, value -> breakDailySummary(breakDaily(value)),
                Settings.TAKE_BREAKS, Settings.BREAK_DAILY);
        row.setKey(Settings.BREAK_DAILY_LIMIT.key);
        row.setTitle(L10n.t("Time per day"));
        row.setDialogTitle(L10n.t("Time per day"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BreakTimer.Daily[] choices = BreakTimer.Daily.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = dailyLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BREAK_DAILY_LIMIT.savedValue().name());
        return row;
    }

    private static BreakTimer.Daily breakDaily(@Nullable String name) {
        for (BreakTimer.Daily daily : BreakTimer.Daily.values()) {
            if (daily.name().equals(name)) return daily;
        }
        return BreakTimer.Daily.ONE_HOUR;
    }

    /** What the daily list and the sentences about it call [daily]. */
    static String dailyLabel(BreakTimer.Daily daily) {
        switch (daily) {
            case TWO_HOURS:
                return L10n.t("2 hours");
            case THREE_HOURS:
                return L10n.t("3 hours");
            case FOUR_HOURS:
                return L10n.t("4 hours");
            default:
                return minutesLabel(daily.minutes);
        }
    }

    /** What the daily time does, for its row's summary. */
    static String breakDailySummary(BreakTimer.Daily daily) {
        return L10n.f("Home, Feeds, Video and Reels are covered for the rest of the day after %1$s of them.",
                dailyLabel(daily));
    }

    /**
     * The hour Night hours start ([from]) or end, under its switch. Its values are the setting's own
     * names and each hour reads as the quiet hours' do.
     */
    static BreakRow breakNightRow(Context context, boolean from) {
        EnumSetting<QuietHour> setting = from ? Settings.BREAK_NIGHT_FROM : Settings.BREAK_NIGHT_UNTIL;
        QuietHour fallback = from ? QuietHour.H23 : QuietHour.H6;
        BreakRow row = new BreakRow(context, value -> quietHourLabel(nightHour(value, fallback)),
                Settings.TAKE_BREAKS, Settings.BREAK_NIGHT);
        row.setKey(setting.key);
        String title = from ? L10n.t("Night hours start") : L10n.t("Night hours end");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        QuietHour[] hours = QuietHour.values();
        CharSequence[] entries = new CharSequence[hours.length];
        CharSequence[] values = new CharSequence[hours.length];
        for (int i = 0; i < hours.length; i++) {
            entries[i] = quietHourLabel(hours[i]);
            values[i] = hours[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(setting.savedValue().name());
        return row;
    }

    private static QuietHour nightHour(@Nullable String name, QuietHour fallback) {
        for (QuietHour hour : QuietHour.values()) {
            if (hour.name().equals(name)) return hour;
        }
        return fallback;
    }

    private static BreakTimer.Use breakAfter(@Nullable String name) {
        for (BreakTimer.Use use : BreakTimer.Use.values()) {
            if (use.name().equals(name)) return use;
        }
        return BreakTimer.Use.THIRTY_MINUTES;
    }

    private static BreakTimer.Length breakLength(@Nullable String name) {
        for (BreakTimer.Length length : BreakTimer.Length.values()) {
            if (length.name().equals(name)) return length;
        }
        return BreakTimer.Length.FIVE_MINUTES;
    }

    /** What the break lists and the sentences about them call [minutes]. */
    static String minutesLabel(int minutes) {
        switch (minutes) {
            case 1:
                return L10n.t("1 minute");
            case 5:
                return L10n.t("5 minutes");
            case 10:
                return L10n.t("10 minutes");
            case 15:
                return L10n.t("15 minutes");
            case 30:
                return L10n.t("30 minutes");
            case 45:
                return L10n.t("45 minutes");
            default:
                return L10n.t("1 hour");
        }
    }

    /** What the use time does, for its row's summary. */
    static String breakAfterSummary(BreakTimer.Use use) {
        return L10n.f("A break starts after %1$s of Home, Feeds, Video and Reels.", minutesLabel(use.minutes));
    }

    /** What the break length does, for its row's summary. */
    static String breakLengthSummary(BreakTimer.Length length) {
        return L10n.f("Home, Feeds, Video and Reels stay covered for %1$s.", minutesLabel(length.minutes));
    }

    /**
     * How long a Recently watched entry stays. Like the seen posts row, its values are the
     * setting's own names and its summary says what the choice does.
     */
    static WatchedKeepRow watchedKeepRow(Context context) {
        WatchedKeepRow row = new WatchedKeepRow(context);
        row.setKey(Settings.RECENTLY_WATCHED_KEEP.key);
        row.setTitle(L10n.t("Keep watched entries for"));
        row.setDialogTitle(L10n.t("Keep watched entries for"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        RecentlyWatched.Keep[] choices = RecentlyWatched.Keep.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = watchedKeepLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.RECENTLY_WATCHED_KEEP.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [keep]. */
    static String watchedKeepLabel(RecentlyWatched.Keep keep) {
        switch (keep) {
            case SEVEN_DAYS:
                return L10n.t("7 days");
            case THIRTY_DAYS:
                return L10n.t("30 days");
            default:
                return L10n.t("Until you clear it");
        }
    }

    /** What the choice does, for the row's summary. */
    static String watchedKeepSummary(RecentlyWatched.Keep keep) {
        if (keep == RecentlyWatched.Keep.UNTIL_CLEARED) {
            return L10n.t("Reels, videos and stories stay on the list until you clear it.");
        }
        return L10n.f("Reels, videos and stories leave the list %1$s after you watch them.", watchedKeepLabel(keep));
    }

    /**
     * Burn-in guard on the Reels screen (#288). Like the watched entries row, its values are the
     * setting's own names and its summary says what the choice does.
     */
    static BurnInGuardRow burnInGuardRow(Context context) {
        BurnInGuardRow row = new BurnInGuardRow(context);
        row.setKey(Settings.BURN_IN_GUARD.key);
        row.setTitle(L10n.t("Burn-in guard"));
        row.setDialogTitle(L10n.t("Burn-in guard"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BurnInMode[] choices = BurnInMode.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = burnInLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BURN_IN_GUARD.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [mode]. */
    static String burnInLabel(BurnInMode mode) {
        switch (mode) {
            case DIM:
                return L10n.t("Dim when idle");
            case DIM_AND_SHIFT:
                return L10n.t("Dim when idle and shift");
            default:
                return L10n.t("Off");
        }
    }

    /** What the choice does, for the row's summary. */
    static String burnInSummary(BurnInMode mode) {
        switch (mode) {
            case DIM:
                return L10n.t("On the Reels screen, the buttons, caption and bars fade when you leave them alone. "
                        + "Touching one of them brings them back.");
            case DIM_AND_SHIFT:
                return L10n.t("On the Reels screen, the buttons, caption and bars fade when you leave them alone, and "
                        + "the screen moves a step every 2 minutes. Touching one of them brings them back.");
            default:
                return L10n.t("Off. It can fade a reel's buttons while the screen sits untouched, so they don't burn "
                        + "into an OLED screen.");
        }
    }

    /**
     * The home screen icon (#467). Like the Burn-in guard row, its values are the setting's own names
     * and its summary says what the choice does.
     */
    static AppIconRow appIconRow(Context context) {
        AppIconRow row = new AppIconRow(context);
        row.setKey(Settings.APP_ICON.key);
        row.setTitle(L10n.t("App icon"));
        row.setDialogTitle(L10n.t("App icon"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        AppIconChoice[] choices = AppIconChoice.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = appIconLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.APP_ICON.savedValue().name());
        return row;
    }

    /** What the list and its summary call [choice]. */
    static String appIconLabel(AppIconChoice choice) {
        switch (choice) {
            case FACEBOOK:
                return L10n.t("Facebook's own");
            case HUSHFACEBOOK:
                return L10n.isolate("Hushfacebook");
            case HUSHFACEBOOK_WHITE_ON_BLACK:
                return L10n.t("Hushfacebook white on black");
            case HUSHFACEBOOK_BLACK_ON_WHITE:
                return L10n.t("Hushfacebook black on white");
            case WHITE_ON_BLACK:
                return L10n.t("White on black");
            case BLACK_ON_WHITE:
                return L10n.t("Black on white");
            default:
                return L10n.t("As patched");
        }
    }

    /** What the choice does, for the row's summary. */
    static String appIconSummary(AppIconChoice choice) {
        if (choice == AppIconChoice.AS_PATCHED) {
            return L10n.t("The icon Morphe drew when you patched. Another pick shows once you leave Facebook.");
        }
        return L10n.f("%1$s. It shows once you leave Facebook, and you may need to add it to your home screen "
                + "again from the app drawer.", appIconLabel(choice));
    }

    /** How long the Reels screen goes untouched before Burn-in guard dims it (#288). */
    static BurnInWaitRow burnInWaitRow(Context context) {
        BurnInWaitRow row = new BurnInWaitRow(context);
        row.setKey(Settings.BURN_IN_WAIT.key);
        row.setTitle(L10n.t("Dim after"));
        row.setDialogTitle(L10n.t("Dim after"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BurnInWait[] choices = BurnInWait.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = burnInWaitLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.BURN_IN_WAIT.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [wait]. */
    static String burnInWaitLabel(BurnInWait wait) {
        if (wait == BurnInWait.AT_ONCE) return L10n.t("At once");
        return L10n.f("After %1$d seconds", (int) (wait.millis / 1000));
    }

    /** What the choice does, for the row's summary. */
    static String burnInWaitSummary(BurnInWait wait) {
        return L10n.f("%1$s. Tapping the video and double-tapping it to like don't count as a touch, so the buttons "
                + "stay faded.", burnInWaitLabel(wait));
    }

    /** When a reel taken out of Clean mode goes back into it by itself (#519). */
    static CleanReturnRow cleanReturnRow(Context context) {
        CleanReturnRow row = new CleanReturnRow(context);
        row.setKey(Settings.REEL_CLEAN_RETURN.key);
        row.setTitle(L10n.t("Back to Clean mode"));
        row.setDialogTitle(L10n.t("Back to Clean mode"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        CleanReturn[] choices = CleanReturn.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = cleanReturnLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.REEL_CLEAN_RETURN.savedValue().name());
        return row;
    }

    /** What the list calls [choice]. */
    static String cleanReturnLabel(CleanReturn choice) {
        if (choice == CleanReturn.OFF) return L10n.t("Never");
        if (choice == CleanReturn.WHEN_A_SHEET_CLOSES) return L10n.t("When the comments or a menu close");
        return L10n.f("After %1$d seconds", (int) (choice.millis / 1000));
    }

    /** What the choice does, for the row's summary. */
    static String cleanReturnSummary(CleanReturn choice) {
        switch (choice) {
            case WHEN_A_SHEET_CLOSES:
                return L10n.t("When the comments or a menu close. A reel you took out of Clean mode goes back into it "
                        + "once whatever you opened over it closes.");
            case THREE_SECONDS:
            case FIVE_SECONDS:
            case TEN_SECONDS:
                return L10n.f("%1$s. A reel you took out of Clean mode goes back into it once you haven't touched the "
                        + "screen for that long. An open sheet holds the time.", cleanReturnLabel(choice));
            case OFF:
            default:
                return L10n.t("Never. A reel you take out of Clean mode stays out until you put it back.");
        }
    }

    /** What a hold to react gives, right under its two switches (#454). */
    static HoldReactionRow holdReactionRow(Context context) {
        HoldReactionRow row = new HoldReactionRow(context);
        row.setKey(Settings.HOLD_REACTION.key);
        row.setTitle(L10n.t("Reaction"));
        row.setDialogTitle(L10n.t("Reaction"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        HoldReaction[] choices = HoldReaction.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = holdReactionLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.HOLD_REACTION.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [reaction]. */
    static String holdReactionLabel(HoldReaction reaction) {
        switch (reaction) {
            case LIKE:
                return L10n.t("Like");
            case LOVE:
                return L10n.t("Love");
            case CARE:
                return L10n.t("Care");
            case HAHA:
                return L10n.t("Haha");
            case WOW:
                return L10n.t("Wow");
            case SAD:
                return L10n.t("Sad");
            case ANGRY:
                return L10n.t("Angry");
            case SLIDE:
                return L10n.t("Slide to pick one");
            default:
                return L10n.t("Pick one each time");
        }
    }

    /** What the choice does, for the row's summary. */
    static String holdReactionSummary(HoldReaction reaction) {
        if (reaction == HoldReaction.PICK) {
            return L10n.t("Pick one each time. The reactions open by your finger, so slide to one and let go, or let go "
                    + "and tap one. A tap anywhere else closes them.");
        }
        if (reaction == HoldReaction.SLIDE) {
            return L10n.t("Slide to pick one. The reactions open by your finger, so slide to one and let go. Letting go "
                    + "anywhere else closes them.");
        }
        return L10n.f("%1$s. Holding a post gives it straight away.", holdReactionLabel(reaction));
    }

    /** How many lines a long post shows before See more (#497), under Show full post text. */
    static FoldLinesRow foldPostsRow(Context context) {
        return foldLinesRow(context, Settings.FOLD_POST_TEXT, L10n.t("Fold long posts"));
    }

    /** How many lines a long comment shows before See more (#497). */
    static FoldLinesRow foldCommentsRow(Context context) {
        return foldLinesRow(context, Settings.FOLD_COMMENTS, L10n.t("Fold long comments"));
    }

    /** How many lines a folded reel caption shows before more (#506), under Show full reel captions. */
    static FoldLinesRow foldReelCaptionsRow(Context context) {
        return foldLinesRow(context, Settings.FOLD_REEL_CAPTIONS, L10n.t("Fold reel captions"));
    }

    private static FoldLinesRow foldLinesRow(Context context, EnumSetting<FoldLines> setting, String title) {
        FoldLinesRow row = new FoldLinesRow(context, setting);
        row.setKey(setting.key);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        FoldLines[] choices = FoldLines.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = foldLinesLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(setting.savedValue().name());
        return row;
    }

    /** What the lists and the sentences about them call [lines]: Facebook's choice, or a line count. */
    static String foldLinesLabel(FoldLines lines) {
        if (lines == FoldLines.FACEBOOK) return L10n.t("Facebook's choice");
        return L10n.quantity(lines.lines, "%1$d line", "%1$d lines", lines.lines);
    }

    /** What the choice does, for the row's summary. Show full post text, when in this build, wins for posts. */
    static String foldLinesSummary(FoldLines lines, EnumSetting<FoldLines> setting) {
        if (setting == Settings.FOLD_REEL_CAPTIONS) {
            if (lines == FoldLines.FACEBOOK) return L10n.t("Long reel captions fold where Facebook folds them.");
            return L10n.f("A long reel caption shows %1$s before more.", foldLinesLabel(lines));
        }
        if (setting == Settings.FOLD_COMMENTS) {
            if (lines == FoldLines.FACEBOOK) return L10n.t("Long comments fold where Facebook folds them.");
            return L10n.f("A long comment shows %1$s before See more.", foldLinesLabel(lines));
        }
        if (lines == FoldLines.FACEBOOK) return L10n.t("Long posts fold where Facebook folds them.");
        String shows = L10n.f("A long post shows %1$s before See more.", foldLinesLabel(lines));
        if (!PatchFamily.FULL_POST_TEXT.inBuild()) return shows;
        return shows + " " + L10n.t("Show full post text comes first while it's on.");
    }

    /** How long Show Reels in gray takes to go from full color to gray, right under its switch. */
    static BreakRow grayOverRow(Context context) {
        BreakRow row = new BreakRow(context, value -> grayOverSummary(grayOver(value)), Settings.GRAY_REELS);
        row.setKey(Settings.GRAY_REELS_OVER.key);
        row.setTitle(L10n.t("Turn gray over"));
        row.setDialogTitle(L10n.t("Turn gray over"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        GrayOver[] choices = GrayOver.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = grayOverLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.GRAY_REELS_OVER.savedValue().name());
        return row;
    }

    private static GrayOver grayOver(@Nullable String name) {
        for (GrayOver over : GrayOver.values()) {
            if (over.name().equals(name)) return over;
        }
        return GrayOver.AT_ONCE;
    }

    /** What the list and the sentences about it call [over]. */
    static String grayOverLabel(GrayOver over) {
        if (over == GrayOver.AT_ONCE) return L10n.t("At once");
        return minutesLabel(over.minutes);
    }

    /** What the choice does, for the row's summary. */
    static String grayOverSummary(GrayOver over) {
        if (over == GrayOver.AT_ONCE) return L10n.t("Reels are gray from the start.");
        return L10n.f("Reels lose their color over %1$s of watching. 15 minutes away starts them in color again.",
                grayOverLabel(over));
    }

    /** How a reel's post date reads (#357), right under the switch that shows it. */
    static ReelDateStyleRow reelDateStyleRow(Context context) {
        ReelDateStyleRow row = new ReelDateStyleRow(context);
        row.setKey(Settings.REEL_POST_DATE_STYLE.key);
        row.setTitle(L10n.t("Show the post date as"));
        row.setDialogTitle(L10n.t("Show the post date as"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        ReelDateStyle[] choices = ReelDateStyle.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = reelDateStyleLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.REEL_POST_DATE_STYLE.savedValue().name());
        return row;
    }

    /** What the list calls [style]. */
    static String reelDateStyleLabel(ReelDateStyle style) {
        return style == ReelDateStyle.DATE ? L10n.t("The date") : L10n.t("How long ago");
    }

    /** The row's summary: how a three-week-old reel reads with [style], in the app's language. */
    static String reelDateStyleSummary(ReelDateStyle style) {
        return L10n.f("Like \"%1$s\". A change shows from the next reel.",
                style.example(System.currentTimeMillis(), L10n.locale(), TimeZone.getDefault()));
    }

    /**
     * How high comments open (#179): where Facebook stops them, the whole screen, or half of it
     * with the reel or video still playing above. Its values are the setting's own names.
     */
    static CommentsHeightRow commentsHeightRow(Context context) {
        CommentsHeightRow row = new CommentsHeightRow(context);
        row.setKey(Settings.COMMENTS_HEIGHT.key);
        row.setTitle(L10n.t("Open comments at"));
        row.setDialogTitle(L10n.t("Open comments at"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        CommentsHeight[] choices = CommentsHeight.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = commentsHeightLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.COMMENTS_HEIGHT.savedValue().name());
        return row;
    }

    /** What the list calls [height]. */
    static String commentsHeightLabel(CommentsHeight height) {
        if (height == CommentsHeight.FULL) return L10n.t("Full height");
        if (height == CommentsHeight.HALF) return L10n.t("Half height");
        return L10n.t("Facebook's height");
    }

    /** What the choice does, for the row's summary. */
    static String commentsHeightSummary(CommentsHeight height) {
        if (height == CommentsHeight.FULL) {
            return L10n.t("Comments open on a sheet that fills the screen instead of stopping part way up. On reels and "
                    + "videos, Comment opens that sheet in place of the split view with the video on top.");
        }
        if (height == CommentsHeight.HALF) {
            return L10n.t("Comments open on a sheet that covers half the screen, and the reel or video keeps playing "
                    + "above it. On reels and videos, Comment opens that sheet in place of the split view.");
        }
        return L10n.t("Comments open where Facebook stops them, part way up on reels and videos.");
    }

    /**
     * How large Facebook's text is. Like the comment order row, its values are the setting's own
     * names and its summary says what the choice does.
     */
    static TextSizeRow textSizeRow(Context context) {
        TextSizeRow row = new TextSizeRow(context);
        row.setKey(Settings.TEXT_SIZE.key);
        row.setTitle(L10n.t("Text size"));
        row.setDialogTitle(L10n.t("Text size"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        TextSize.Scale[] choices = TextSize.Scale.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = textSizeLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.TEXT_SIZE.savedValue().name());
        return row;
    }

    /**
     * The refresh rate Facebook's screens ask for (#480). Its list holds the rates this screen
     * offers, and its summary says what the choice does.
     */
    static RefreshRateRow refreshRateRow(Context context) {
        RefreshRateRow row = new RefreshRateRow(context);
        row.setKey(Settings.REFRESH_RATE.key);
        row.setTitle(L10n.t("Refresh rate"));
        row.setDialogTitle(L10n.t("Refresh rate"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        List<RefreshRate.Rate> choices = RefreshRate.offered(context, Settings.REFRESH_RATE.savedValue());
        CharSequence[] entries = new CharSequence[choices.size()];
        CharSequence[] values = new CharSequence[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            entries[i] = refreshRateLabel(choices.get(i));
            values[i] = choices.get(i).name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.REFRESH_RATE.savedValue().name());
        return row;
    }

    /** A refresh rate choice as its list writes it: a fixed one as the phone writes numbers, such as 120 Hz. */
    static String refreshRateLabel(RefreshRate.Rate rate) {
        if (rate == RefreshRate.Rate.FACEBOOK) return L10n.t("As Facebook has it");
        if (rate == RefreshRate.Rate.HIGHEST) return L10n.t("Highest your screen offers");
        return rate.hertzLabel();
    }

    /** What a refresh rate choice does, for the row's summary. */
    static String refreshRateSummary(RefreshRate.Rate rate) {
        if (rate == RefreshRate.Rate.FACEBOOK) return L10n.t("Facebook runs at whatever refresh rate your phone picks for it.");
        if (rate == RefreshRate.Rate.HIGHEST) {
            return L10n.t("Facebook asks for your screen's highest refresh rate, so scrolling and reels look smoother. "
                    + "It uses a bit more battery, and your phone's own refresh rate setting still caps it.");
        }
        return L10n.f("Facebook asks your screen for %1$s. Your phone's own refresh rate setting still caps it.",
                rate.hertzLabel());
    }

    /** Mark new settings (#16): how long the dot beside a setting an update added stays. */
    static NewRowMarkRow newRowMarkRow(Context context) {
        NewRowMarkRow row = new NewRowMarkRow(context);
        row.setKey(Settings.NEW_ROW_MARK.key);
        row.setTitle(L10n.t("Mark new settings"));
        row.setDialogTitle(L10n.t("Mark new settings"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        NewRowMark[] choices = NewRowMark.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = newRowMarkLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.NEW_ROW_MARK.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [mark]. The day counts are Keep seen posts hidden's. */
    static String newRowMarkLabel(NewRowMark mark) {
        switch (mark) {
            case OFF:
                return L10n.t("Off");
            case THREE_DAYS:
                return L10n.t("3 days");
            case SEVEN_DAYS:
                return L10n.t("7 days");
            default:
                return L10n.t("Until I leave the page");
        }
    }

    /** What a choice does, for the row's summary. */
    static String newRowMarkSummary(NewRowMark mark) {
        if (mark == NewRowMark.OFF) return L10n.t("Settings an update adds get no dot.");
        if (mark == NewRowMark.ONE_VISIT) {
            return L10n.t("A dot marks each setting an update adds, until you leave the page it's on.");
        }
        return L10n.f("A dot marks each setting an update adds, for %1$s from the first time you open its page.",
                newRowMarkLabel(mark));
    }

    /** What the list and the sentences about it call [scale]. */
    static String textSizeLabel(TextSize.Scale scale) {
        return scale == TextSize.Scale.P100 ? L10n.t("As Facebook has it") : scale.label();
    }

    /** What a choice does, for the row's summary. */
    static String textSizeSummary(TextSize.Scale scale) {
        if (scale == TextSize.Scale.P100) {
            return L10n.t("Facebook's text is the size your phone's font size setting gives it.");
        }
        return L10n.f("Facebook's text is %1$s of the size your phone's font size setting gives it. Restart Facebook to "
                + "see the change.", scale.label());
    }

    /**
     * Text size on the Reels tab (#649): Text size's, or a share of the phone's font size of its
     * own. Like the Text size row, its values are the setting's own names and its summary says
     * what the choice does.
     */
    static ReelsTextSizeRow reelsTextSizeRow(Context context) {
        ReelsTextSizeRow row = new ReelsTextSizeRow(context);
        row.setKey(Settings.REELS_TEXT_SIZE.key);
        row.setTitle(L10n.t("Text size on the Reels tab"));
        row.setDialogTitle(L10n.t("Text size on the Reels tab"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        ReelsTextSize.Size[] choices = ReelsTextSize.Size.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = reelsTextSizeLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.REELS_TEXT_SIZE.savedValue().name());
        return row;
    }

    /** What the list calls [size]: 100% reads as Facebook has it, as it does under Text size. */
    static String reelsTextSizeLabel(ReelsTextSize.Size size) {
        if (size.scale == null) return L10n.t("Same as Text size");
        return textSizeLabel(size.scale);
    }

    /** What a choice does, for the row's summary. */
    static String reelsTextSizeSummary(ReelsTextSize.Size size) {
        if (size.scale == null) return L10n.t("Text on the Reels tab follows Text size, like the rest of Facebook.");
        return L10n.f("Text on the Reels tab is %1$s of the size your phone's font size setting gives it, whatever "
                + "Text size is set to. Restart Facebook to see the change.", size.scale.label());
    }

    /**
     * The reaction ceiling, with Hide posts by words in the build. Like the accent row, its values
     * are the setting's own names and its summary says what the choice does.
     */
    static ReactionCeilingRow reactionCeilingRow(Context context) {
        ReactionCeilingRow row = new ReactionCeilingRow(context);
        row.setKey(Settings.HIDE_POSTS_OVER_REACTIONS.key);
        row.setTitle(L10n.t("Hide posts with more reactions than"));
        row.setDialogTitle(L10n.t("Hide posts with more reactions than"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        ReactionCeiling[] choices = ReactionCeiling.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = ceilingLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.HIDE_POSTS_OVER_REACTIONS.savedValue().name());
        return row;
    }

    /** A ceiling as a number with its thousands separator, for the sentences about it. */
    static String ceilingNumber(ReactionCeiling ceiling) {
        return java.text.NumberFormat.getIntegerInstance().format(ceiling.limit);
    }

    /** What the list calls [ceiling]. */
    static String ceilingLabel(ReactionCeiling ceiling) {
        if (ceiling == ReactionCeiling.OFF) return L10n.t("Off");
        return L10n.f("%1$s reactions", ceilingNumber(ceiling));
    }

    /** What a choice does, for the row's summary. */
    static String ceilingSummary(ReactionCeiling ceiling) {
        if (ceiling == ReactionCeiling.OFF) return L10n.t("Posts stay however many reactions they have.");
        return L10n.f("Hides posts with more than %1$s reactions, read from the count Facebook shows under a post.",
                ceilingNumber(ceiling));
    }

    /**
     * Hide posts older than (#627), with Hide posts by words in the build. Like the ceiling's row,
     * its values are the setting's own names and its summary says what the choice does.
     */
    static PostAgeRow postAgeRow(Context context) {
        PostAgeRow row = new PostAgeRow(context);
        row.setKey(Settings.HIDE_POSTS_OLDER_THAN.key);
        row.setTitle(L10n.t("Hide posts older than"));
        row.setDialogTitle(L10n.t("Hide posts older than"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        PostAge[] choices = PostAge.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = postAgeLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.HIDE_POSTS_OLDER_THAN.savedValue().name());
        return row;
    }

    /** What the list calls [age], and the Home tab's list of ages too (#669). */
    public static String postAgeLabel(PostAge age) {
        switch (age) {
            case TWELVE_HOURS:
                return L10n.t("12 hours");
            case ONE_DAY:
                return L10n.t("1 day");
            case THREE_DAYS:
                return L10n.t("3 days");
            case ONE_WEEK:
                return L10n.t("1 week");
            default:
                return L10n.t("Off");
        }
    }

    /** What a choice does, for the row's summary. */
    static String postAgeSummary(PostAge age) {
        if (age == PostAge.OFF) return L10n.t("Posts stay however old they are.");
        return L10n.f("Hides posts older than %1$s, going by when each one was posted. Ads stay.", postAgeLabel(age));
    }

    /**
     * The accent color, with the Accent color patch in the build. Like the text size row, its values
     * are the setting's own names and its summary says what the choice does.
     */
    static AccentRow accentRow(Context context, boolean materialYou) {
        return accentRow(null, context, materialYou);
    }

    static AccentRow accentRow(@Nullable HushfacebookPreferenceFragment page, Context context, boolean materialYou) {
        AccentRow row = new AccentRow(context, materialYou);
        if (page != null) row.customEditor = () -> AccentCustomEditor.show(page, context);
        row.setKey(Settings.ACCENT_COLOR.key);
        row.setTitle(L10n.t("Accent color"));
        row.setDialogTitle(L10n.t("Accent color"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        AccentColor.Preset[] choices = AccentColor.Preset.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = choices[i] == AccentColor.Preset.CUSTOM ? L10n.t("Custom color") : accentLabel(choices[i], materialYou);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.ACCENT_COLOR.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [accent]: Facebook blue is the wallpaper's under Material You. */
    static String accentLabel(AccentColor.Preset accent, boolean materialYou) {
        switch (accent) {
            case TEAL:
                return L10n.t("Teal");
            case GREEN:
                return L10n.t("Green");
            case PURPLE:
                return L10n.t("Purple");
            case PINK:
                return L10n.t("Pink");
            case ORANGE:
                return L10n.t("Orange");
            case RED:
                return L10n.t("Red");
            case INDIGO:
                return L10n.t("Indigo");
            case AMBER:
                return L10n.t("Amber");
            case CUSTOM: {
                String saved = AccentColor.customStored(Settings.ACCENT_CUSTOM.savedValue());
                return saved == null ? L10n.t("Custom color") : L10n.isolate(saved);
            }
            default:
                return materialYou ? L10n.t("Wallpaper accent") : L10n.t("Facebook blue");
        }
    }

    /**
     * What a choice does, for the row's summary. With the Material You theme in the build the pick
     * stands in for the wallpaper's accent, and Facebook blue leaves the wallpaper's (#272).
     */
    static String accentSummary(AccentColor.Preset accent, boolean materialYou) {
        String base = accentSummaryBase(accent, materialYou);
        return accent == AccentColor.Preset.CUSTOM ? base + " " + L10n.t("Pick Custom color again to change it.") : base;
    }

    private static String accentSummaryBase(AccentColor.Preset accent, boolean materialYou) {
        if (materialYou) {
            if (accent == AccentColor.Preset.FACEBOOK) {
                return L10n.t("Material You uses your wallpaper's accent. Pick a color to use it instead.");
            }
            return L10n.f("Material You uses %1$s in place of your wallpaper's accent. Restart Facebook to see the change.",
                    accentLabel(accent, true));
        }
        if (accent == AccentColor.Preset.FACEBOOK) {
            return L10n.t("Links, buttons, switches and the selected tab keep Facebook's blue.");
        }
        return L10n.f("Links, buttons, switches and the selected tab use %1$s instead of Facebook's blue. Restart Facebook "
                + "to see the change.",
                accentLabel(accent, false));
    }

    /**
     * AMOLED's Background color (#214): a color code dark mode's backgrounds take in place of the
     * one the patch wrote, read as Facebook starts. Save turns down a color {@link AmoledBackground}
     * refuses with the dialog still open, and what's saved is the code in capitals.
     */
    BackgroundRow backgroundRow(Context context) {
        BackgroundRow row = new BackgroundRow(context);
        row.setKey(Settings.AMOLED_BACKGROUND.key);
        String title = L10n.t("Background color");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.f("A color code (#RRGGBB) for dark mode's backgrounds, like #0D1117. Grays up to about %1$s "
                + "work. Leave it blank for %2$s, the color Hushfacebook was patched with.",
                AmoledBackground.LIGHTEST_ADMITTED_GREY, L10n.isolate(patchedBackground())));
        row.setPositiveButtonText(L10n.t("Save"));
        // Android's own Cancel follows the activity's language, as the folder row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("#0D1117");
        row.setText(Settings.AMOLED_BACKGROUND.savedValue());
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = AmoledBackground.stored(raw);
            if (clean == null) return false;
            if (clean.equals(raw)) return true;
            // Keeps the code as it's saved in place of what was typed, as the folder row does.
            ((BackgroundRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** The color the patch wrote, as {@code #RRGGBB}. */
    static String patchedBackground() {
        return String.format(Locale.ROOT, "#%06X", AmoledTheme.backgroundColour() & 0xFFFFFF);
    }

    /** What the Background color row says for [text], the code typed there. One it refuses keeps the patch's color, as Facebook does. */
    static String backgroundSummary(String text) {
        String stored = AmoledBackground.stored(text);
        if (stored == null || stored.isEmpty() || stored.equals(patchedBackground())) {
            return L10n.f("Uses %1$s, the color Hushfacebook was patched with. Type a color code to change it.",
                    L10n.isolate(patchedBackground()));
        }
        return L10n.f("Dark mode's backgrounds use %1$s. Restart Facebook to see the change.", L10n.isolate(stored));
    }

    /**
     * AMOLED's Light background color (#214): a color code light mode's white backgrounds take, read
     * as Facebook starts. Save turns down a color {@link AmoledLightBackground} refuses with the
     * dialog still open, and what's saved is the code in capitals.
     */
    BackgroundRow lightBackgroundRow(Context context) {
        BackgroundRow row = new BackgroundRow(context, true);
        row.setKey(Settings.AMOLED_LIGHT_BACKGROUND.key);
        String title = L10n.t("Light background color");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.f("A color code (#RRGGBB) for light mode's backgrounds in place of white, like #FFF8E7. "
                + "Grays down to about %1$s work, and text gets darker where it needs to. Leave it blank for "
                + "Facebook's own white.", AmoledLightBackground.DARKEST_ADMITTED_GREY));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("#FFF8E7");
        row.setText(Settings.AMOLED_LIGHT_BACKGROUND.savedValue());
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = AmoledLightBackground.stored(raw);
            if (clean == null) return false;
            if (clean.equals(raw)) return true;
            // Keeps the code as it's saved in place of what was typed, as the Background color row does.
            ((BackgroundRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** The setting a Badge and logo colors row keeps its code in. */
    static StringSetting markColorSetting(Mark mark) {
        switch (mark) {
            case LOGO: return Settings.LOGO_COLOR;
            case TAB: return Settings.TAB_COLOR;
            case MESSENGER: return Settings.MESSENGER_BADGE_COLOR;
            default: return Settings.BADGE_COLOR;
        }
    }

    /**
     * Badge and logo colors (#263): a color code the count badges on the tabs take, the Facebook
     * logo at the top of Home, or the selected tab (#297), by [mark]. What's saved is the code in
     * capitals, blank for Facebook's own.
     */
    MarkColorRow markColorRow(Context context, Mark mark) {
        StringSetting setting = markColorSetting(mark);
        MarkColorRow row = new MarkColorRow(context, mark);
        row.setKey(setting.key);
        String title = mark == Mark.LOGO ? L10n.t("Logo color")
                : mark == Mark.TAB ? L10n.t("Selected tab color")
                : mark == Mark.MESSENGER ? L10n.t("Messenger badge color") : L10n.t("Badge color");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(mark == Mark.LOGO
                ? L10n.t("A color code (#RRGGBB) for the Facebook logo at the top of Home, like #2ECC71. Leave it "
                        + "blank for Facebook's blue.")
                : mark == Mark.TAB
                ? L10n.t("A color code (#RRGGBB) for the selected tab's icon and the line over it in the tab bar, like "
                        + "#2ECC71. Leave it blank for Facebook's own.")
                : mark == Mark.MESSENGER
                ? L10n.t("A color code (#RRGGBB) for the unread count on the Messenger button at the top of Home, like "
                        + "#2ECC71. Leave it blank for the badge color the tabs use.")
                : L10n.t("A color code (#RRGGBB) for the count badges on the tabs, like #2ECC71. Leave it blank for "
                        + "Facebook's red."));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("#2ECC71");
        row.setText(setting.savedValue());
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = MarkColors.stored(raw);
            if (clean == null) return false;
            if (clean.equals(raw)) return true;
            // Keeps the code as it's saved in place of what was typed, as the Background color row does.
            ((MarkColorRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /**
     * Text and splash colors (#721): a color code for [part], picked with sliders or typed in
     * {@link TextColorEditor}. What's saved is the code in capitals, blank for Facebook's own.
     */
    ValueRows.TextColorRow textColorRow(Context context, TextColors.Part part) {
        StringSetting setting = TextColors.setting(part);
        ValueRows.TextColorRow row = new ValueRows.TextColorRow(context, part);
        row.setKey(setting.key);
        String title = textColorTitle(part);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(textColorNote(part));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("#2ECC71");
        row.setText(setting.savedValue());
        row.editor = () -> TextColorEditor.show(this, row.getContext(), row);
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = MarkColors.stored(raw);
            if (clean == null) return false;
            if (clean.equals(raw)) return true;
            ((ValueRows.TextColorRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** A Text and splash colors row's title. */
    static String textColorTitle(TextColors.Part part) {
        switch (part) {
            case NAME: return L10n.t("Name color");
            case STORY_NAME: return L10n.t("Story name color");
            case BUTTON: return L10n.t("Button color");
            case COUNT: return L10n.t("Count color");
            case SPLASH_LOGO: return L10n.t("Splash screen logo color");
            default: return L10n.t("Post text color");
        }
    }

    /** What a Text and splash colors row's editor says it colors. */
    static String textColorNote(TextColors.Part part) {
        switch (part) {
            case NAME: return L10n.t("The name at the top of each post in the feed.");
            case STORY_NAME: return L10n.t("The names under the stories at the top of the feed.");
            case BUTTON: return L10n.t("The Like, Comment and Share labels under each post. A pressed Like keeps its "
                    + "own color.");
            case COUNT: return L10n.t("The reaction, comment and share counts on each post.");
            case SPLASH_LOGO: return L10n.t("The logo Facebook shows while it opens. On Android 12 and later, the "
                    + "phone shows Facebook's blue logo for a moment first, which this can't change.");
            default: return L10n.t("The words of each post in the feed. Links, mentions and hashtags keep their own "
                    + "color.");
        }
    }

    /** What a Text and splash colors row says for [text], the code saved there. */
    static String textColorSummary(TextColors.Part part, String text) {
        String stored = MarkColors.stored(text);
        if (stored == null || stored.isEmpty()) return L10n.t("Facebook's color. Tap to pick one.");
        return L10n.f("%1$s. Restart Facebook to see the change.", L10n.isolate(stored));
    }

    /**
     * Top bar color (#671): a color code for Home's top bar and the strip above it, or with [second]
     * the one it fades into from left to right. What's saved is the code in capitals, blank for
     * Facebook's own. No restart: the bar takes it as the next frame draws.
     */
    ValueRows.TopBarColorRow topBarColorRow(Context context, boolean second) {
        StringSetting setting = second ? Settings.TOP_BAR_SECOND_COLOR : Settings.TOP_BAR_COLOR;
        ValueRows.TopBarColorRow row = new ValueRows.TopBarColorRow(context, second);
        row.setKey(setting.key);
        String title = second ? L10n.t("Top bar second color") : L10n.t("Top bar color");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(second
                ? L10n.t("A second color code (#RRGGBB) the top bar fades into from left to right, like #6A1B9A. "
                        + "Leave it blank for one solid color.")
                : L10n.t("A color code (#RRGGBB) for the top bar on Home and the strip above it, like #1E3A8A. Leave "
                        + "it blank for Facebook's own."));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(second ? "#6A1B9A" : "#1E3A8A");
        row.setText(setting.savedValue());
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = MarkColors.stored(raw);
            if (clean == null) return false;
            if (clean.equals(raw)) return true;
            // Keeps the code as it's saved in place of what was typed, as the Background color row does.
            ((ValueRows.TopBarColorRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** Makes the two Top bar color rows each other's, so the first one's code shows in the second's summary. */
    static void pairTopBarColorRows(ValueRows.TopBarColorRow first, ValueRows.TopBarColorRow second) {
        first.other = second;
        second.other = first;
        second.describe();
    }

    /**
     * What a Top bar color row says for [text], the code typed there, with [first] the first
     * color's code. A code it refuses keeps Facebook's own.
     */
    static String topBarColorSummary(boolean second, @Nullable String text, @Nullable String first) {
        String stored = MarkColors.stored(text);
        boolean blank = stored == null || stored.isEmpty();
        if (!second) {
            return blank
                    ? L10n.t("The top bar on Home keeps Facebook's color. Type a color code to change it.")
                    : L10n.f("The top bar on Home and the strip above it are %1$s.", L10n.isolate(stored));
        }
        if (blank) return L10n.t("The top bar is one solid color. Type a second code to fade into it from left to right.");
        String from = MarkColors.stored(first);
        if (from == null || from.isEmpty()) {
            return L10n.f("%1$s waits for a top bar color to fade from.", L10n.isolate(stored));
        }
        return L10n.f("The top bar fades from %1$s on the left to %2$s on the right.", L10n.isolate(from),
                L10n.isolate(stored));
    }

    /** The key of the last chat's background row, which saves into that chat's line rather than a setting of its own. */
    static final String LAST_CHAT_BACKGROUND_ROW = "action_last_chat_background";

    /**
     * Chat background (#573): the color behind the messages of every chat inside Facebook, or with
     * [lastChat] of the last chat seen, saved into that chat's own line. What's saved is one or two
     * codes in capitals, blank for Facebook's own. No restart: a chat on screen takes it as it's drawn.
     */
    ChatColorRow chatColorRow(Context context, boolean lastChat) {
        String[] chat = lastChat ? ChatBackground.lastChat() : null;
        ChatColorRow row = new ChatColorRow(context, lastChat, chat);
        String title = lastChat ? L10n.t("Last chat's background") : L10n.t("Chat background");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("#1E3A5F");
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        if (!lastChat) {
            row.setKey(Settings.CHAT_BACKGROUND_COLOR.key);
            row.setDialogMessage(L10n.t("A color code (#RRGGBB) for the space behind the messages in every chat, like "
                    + "#1E3A5F. Two codes, like #1E3A5F #6A1B9A, fade from one to the other. Only this phone sees it. Leave "
                    + "it blank for Facebook's own."));
            row.setText(Settings.CHAT_BACKGROUND_COLOR.savedValue());
            row.setOnPreferenceChangeListener((preference, typed) -> {
                String raw = typed == null ? "" : typed.toString();
                String clean = ChatBackground.stored(raw);
                if (clean == null) return false;
                if (clean.equals(raw)) return true;
                // Keeps the code as it's saved in place of what was typed, as the Background color row does.
                ((ChatColorRow) preference).setText(clean);
                return false;
            });
            return row;
        }
        row.setKey(LAST_CHAT_BACKGROUND_ROW);
        row.setPersistent(false);
        if (chat == null) {
            row.setEnabled(false);
            row.setText("");
            return row;
        }
        row.setDialogMessage(L10n.f("A color code (#RRGGBB) for %1$s only, like #1E3A5F. Two codes fade from one to the "
                + "other. Leave it blank and it takes the chat background above.", L10n.isolate(chat[1])));
        row.setText(ChatBackground.ownCode(chat[0]));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String clean = ChatBackground.stored(typed == null ? "" : typed.toString());
            if (clean == null) return false;
            ChatBackground.saveOwnCode(chat[0], clean);
            ((ChatColorRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What a Chat background row says for [text], with [chat] the last chat's {key, name} on its row. */
    static String chatColorSummary(boolean lastChat, @Nullable String[] chat, @Nullable String text) {
        String stored = ChatBackground.stored(text);
        boolean blank = stored == null || stored.isEmpty();
        if (!lastChat) {
            return blank
                    ? L10n.t("Chats keep Facebook's background. Type a color code to change it on this phone only.")
                    : L10n.f("Chats are %1$s behind the messages, on this phone only. Nobody in the chat is told.",
                            L10n.isolate(stored));
        }
        if (chat == null) return L10n.t("Open a chat, then come back here to give it a color of its own.");
        return blank
                ? L10n.f("%1$s, the last chat you opened, takes the chat background above. Type a color code to give it "
                        + "its own.", L10n.isolate(chat[1]))
                : L10n.f("%1$s, the last chat you opened, is %2$s.", L10n.isolate(chat[1]), L10n.isolate(stored));
    }

    /** What a Badge and logo colors row says for [text], the code typed there. One it refuses keeps Facebook's own. */
    static String markColorSummary(Mark mark, String text) {
        String stored = MarkColors.stored(text);
        if (stored == null || stored.isEmpty()) {
            switch (mark) {
                case LOGO: return L10n.t("The Facebook logo keeps its blue. Type a color code to change it.");
                case TAB: return L10n.t("The selected tab keeps Facebook's color. Type a color code to change it.");
                case MESSENGER: return L10n.t("The Messenger button's count takes the tabs' badge color. Type a color code "
                        + "to change it.");
                default: return L10n.t("Badges keep Facebook's red. Type a color code to change it.");
            }
        }
        switch (mark) {
            case LOGO:
                return L10n.f("The Facebook logo at the top of Home is %1$s. Restart Facebook to see the change.",
                        L10n.isolate(stored));
            case TAB:
                return L10n.f("The selected tab in the tab bar is %1$s. Restart Facebook to see the change.",
                        L10n.isolate(stored));
            case MESSENGER:
                return L10n.f("The count on the Messenger button at the top of Home is %1$s.", L10n.isolate(stored));
            default:
                return L10n.f("Count badges on the tabs are %1$s. Restart Facebook to see the change.", L10n.isolate(stored));
        }
    }

    /**
     * The emoji after the Facebook logo (#360): one emoji, or a few characters, drawn right after the
     * wordmark at the top of Home in its own colors. What's saved is what {@link LogoEmoji} shows.
     */
    static HeaderTextRow logoEmojiRow(Context context) {
        HeaderTextRow row = new HeaderTextRow(context, HushfacebookPreferenceFragment::logoEmojiSummary);
        row.setKey(Settings.LOGO_EMOJI.key);
        String title = L10n.t("Emoji after the logo");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.t("An emoji drawn right after the Facebook logo at the top of Home, in its own "
                + "colors. Leave it blank for none."));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(new String(Character.toChars(0x1F383)));
        row.setText(Settings.LOGO_EMOJI.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = LogoEmoji.clean(raw);
            if (clean.equals(raw)) return true;
            // Keeps the emoji as the header shows it in place of what was typed, as the header text row does.
            ((HeaderTextRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /**
     * Home header text (#230): your own words at the top of Home in place of Facebook's logo, read
     * as Facebook builds the header. What's saved is the text {@link HeaderText} shows: one line,
     * trimmed, at most {@link HeaderText#MAX_LENGTH} characters.
     */
    static HeaderTextRow headerTextRow(Context context) {
        HeaderTextRow row = new HeaderTextRow(context);
        row.setKey(Settings.HEADER_TEXT.key);
        String title = L10n.t("Home header text");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.f("Your own words at the top of Home instead of the Facebook logo, up to %1$d "
                + "characters. They take Facebook's colors in light and dark mode. Leave it blank for Facebook's logo.",
                HeaderText.MAX_LENGTH));
        row.setPositiveButtonText(L10n.t("Save"));
        // Android's own Cancel follows the activity's language, as the folder row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint("Hushfacebook");
        row.setText(Settings.HEADER_TEXT.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = HeaderText.clean(raw);
            if (clean.equals(raw)) return true;
            // Keeps the text as the header shows it in place of what was typed, as the folder row does.
            ((HeaderTextRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /**
     * Header text font (#532): the font the Home header text draws in. Your font is offered when
     * the build has the system font patch, whose Font file row picks the file it draws in.
     */
    static HeaderFontRow headerFontRow(Context context, boolean yourFont) {
        HeaderFontRow row = new HeaderFontRow(context);
        row.setKey(Settings.HEADER_TEXT_FONT.key);
        row.setTitle(L10n.t("Header text font"));
        row.setDialogTitle(L10n.t("Header text font"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        for (HeaderFont font : HeaderFont.values()) {
            if (font == HeaderFont.YOUR_FONT && !yourFont) continue;
            entries.add(headerFontLabel(font));
            values.add(font.name());
        }
        row.setEntries(entries.toArray(new CharSequence[0]));
        row.setEntryValues(values.toArray(new CharSequence[0]));
        row.setValue(Settings.HEADER_TEXT_FONT.savedValue().name());
        return row;
    }

    /** What the list and the sentences about it call [font]. */
    static String headerFontLabel(HeaderFont font) {
        switch (font) {
            case REGULAR:
                return L10n.t("Regular");
            case SERIF:
                return L10n.t("Serif");
            case SCRIPT:
                return L10n.t("Script");
            case MONOSPACE:
                return L10n.t("Monospace");
            case YOUR_FONT:
                return L10n.t("Your font");
            default:
                return L10n.t("Bold");
        }
    }

    /** What [font] looks like, for the row's summary. */
    static String headerFontSummary(HeaderFont font) {
        switch (font) {
            case REGULAR:
                return L10n.t("The phone's font at its regular weight.");
            case SERIF:
                return L10n.t("A bold font with serifs, like a newspaper's.");
            case SCRIPT:
                return L10n.t("Joined-up handwriting.");
            case MONOSPACE:
                return L10n.t("Every letter the same width, like a typewriter.");
            case YOUR_FONT:
                return L10n.t("The font file picked under Font file, in bold. Bold until one is picked.");
            default:
                return L10n.t("The bold font the words have always had.");
        }
    }

    /** The setting a Local profile counts row keeps its digits in. */
    static StringSetting countSetting(LocalProfileCounts.Count count) {
        switch (count) {
            case FOLLOWERS: return Settings.LOCAL_FOLLOWERS;
            case FOLLOWING: return Settings.LOCAL_FOLLOWING;
            default: return Settings.LOCAL_FRIENDS;
        }
    }

    /**
     * Local profile counts (#280): the number your own profile shows for [count] on this phone. What's
     * saved is its digits, without leading zeros, blank for Facebook's own.
     */
    static CountRow countRow(Context context, LocalProfileCounts.Count count) {
        StringSetting setting = countSetting(count);
        CountRow row = new CountRow(context, count);
        row.setKey(setting.key);
        String title = count == LocalProfileCounts.Count.FOLLOWERS ? L10n.t("Followers shown")
                : count == LocalProfileCounts.Count.FOLLOWING ? L10n.t("Following shown") : L10n.t("Friends shown");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.t("Digits only, up to 10. Your own profile shows this number on this phone. Leave it "
                + "blank for Facebook's real one."));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(LocalProfileCounts.MAX_DIGITS)});
        field.setHint("1234");
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString().trim();
            String clean = LocalProfileCounts.clean(raw);
            if (clean.equals(raw)) return true;
            // Keeps the digits as they're saved in place of what was typed, as the header text row does.
            ((CountRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What a Local profile counts row says for [text], the digits typed there. */
    static String countSummary(LocalProfileCounts.Count count, String text) {
        String digits = LocalProfileCounts.clean(text);
        if (digits.isEmpty()) return L10n.t("Facebook's real number shows. Type digits to show your own.");
        return L10n.f("Your profile shows %1$s on this phone.", L10n.isolate(LocalProfileCounts.formatted(digits)));
    }

    /**
     * Round stories tray (#260): how wide each round picture is, in dp. What's saved is digits only,
     * blank for the default size.
     */
    static ValueRows.SizeRow sizeRow(Context context) {
        StringSetting setting = Settings.STORIES_TRAY_SIZE;
        ValueRows.SizeRow row = new ValueRows.SizeRow(context);
        row.setKey(setting.key);
        row.setTitle(L10n.t("Round picture size"));
        row.setDialogTitle(L10n.t("Round picture size"));
        row.setDialogMessage(L10n.f("Width in dp, from %1$s to %2$s. Leave it blank for %3$s.",
                StoriesTrayCircles.MIN_DP, StoriesTrayCircles.MAX_DP, StoriesTrayCircles.DEFAULT_DP));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(3)});
        field.setHint(String.valueOf(StoriesTrayCircles.DEFAULT_DP));
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString().trim();
            String clean = LocalProfileCounts.clean(raw);
            if (clean.equals(raw)) return true;
            ((ValueRows.SizeRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What the Round picture size row says for [text], the digits typed there. */
    static String sizeSummary(String text) {
        return L10n.f("Round pictures are %1$s dp wide.", StoriesTrayCircles.diameterDp(text));
    }

    /**
     * The example address the In-app proxy row shows: v2rayNG's local port, whose Xray socks inbound
     * takes HTTP proxy requests too.
     */
    static final String PROXY_EXAMPLE = "127.0.0.1:10808";

    /**
     * In-app proxy (#504): an HTTP proxy for Facebook's connections, as host:port, blank for none.
     * What's saved is the address as {@link InAppProxy.Address} writes it; an address it can't read
     * isn't saved, and a toast says what to type.
     */
    static ValueRows.ProxyRow proxyRow(Context context) {
        StringSetting setting = Settings.IN_APP_PROXY;
        ValueRows.ProxyRow row = new ValueRows.ProxyRow(context);
        row.setKey(setting.key);
        row.setTitle(L10n.t("In-app proxy"));
        row.setDialogTitle(L10n.t("In-app proxy"));
        row.setDialogMessage(L10n.f("The address and port of an HTTP proxy for Facebook's connections, like %1$s. "
                + "The local proxy port of a VLESS or V2Ray app such as v2rayNG works here. "
                + "Leave it blank to connect the way your phone does.",
                PROXY_EXAMPLE));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(300)});
        field.setHint(PROXY_EXAMPLE);
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString().trim();
            if (raw.isEmpty()) return true;
            InAppProxy.Address proxy = InAppProxy.parse(raw);
            if (proxy == null) {
                Utils.showToastLong(L10n.f("Type a proxy as host:port, like %1$s.", PROXY_EXAMPLE));
                return false;
            }
            String clean = proxy.toString();
            if (clean.equals(raw)) return true;
            ((ValueRows.ProxyRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What the In-app proxy row says for [text], the address saved there. */
    static String proxySummary(String text) {
        InAppProxy.Address proxy = InAppProxy.parse(text);
        if (proxy == null) {
            return L10n.t("Facebook connects the way your phone does. Type a proxy's address and port to send its "
                    + "connections through it.");
        }
        return L10n.f("Facebook's connections go through the proxy at %1$s.", L10n.isolate(proxy.toString()));
    }

    /**
     * A row taking a percent for [setting] (#425): digits only, at most three, blank for [blank].
     * What's typed that isn't digits is saved as its digits.
     */
    static ValueRows.PercentRow percentRow(Context context, StringSetting setting, String title, String message,
            int blank, ValueRows.PercentSummary summary) {
        ValueRows.PercentRow row = new ValueRows.PercentRow(context, summary);
        row.setKey(setting.key);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(message);
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(3)});
        field.setHint(String.valueOf(blank));
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString().trim();
            String clean = LocalProfileCounts.clean(raw);
            if (clean.equals(raw)) return true;
            ((ValueRows.PercentRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** Hide reels with few likes' Fewest likes row (#693). */
    static ValueRows.PercentRow likeFloorRow(Context context) {
        ValueRows.PercentRow row = percentRow(context, Settings.REEL_LIKE_FLOOR, L10n.t("Fewest likes"),
                L10n.f("Reels with fewer likes than this leave the Reels tab while Hide reels with few likes is on, "
                                + "from %1$s to %2$s. Leave it blank for %3$s.",
                        1, ReelLikes.MAX_FLOOR, ReelLikes.DEFAULT_FLOOR),
                ReelLikes.DEFAULT_FLOOR, HushfacebookPreferenceFragment::likeFloorSummary);
        // A count of likes, so more digits than a percent row's three.
        row.getEditText().setFilters(new InputFilter[] {new InputFilter.LengthFilter(SettingsBackup.LIKE_FLOOR_DIGITS)});
        return row;
    }

    /** Each minimum is independent. Leaving a row blank disables it (#693). */
    static ValueRows.PercentRow reelMinimumRow(Context context, StringSetting setting) {
        boolean views = setting == Settings.REEL_VIEW_FLOOR;
        ValueRows.PercentRow row = percentRow(context, setting,
                views ? L10n.t("Fewest views") : L10n.t("Fewest comments"),
                L10n.f("Hide reels below this number on the Reels tab. Enter 1 to %1$s or leave it blank to turn "
                        + "this filter off. A missing count won't hide a reel.", ReelLikes.MAX_FLOOR),
                0, text -> {
                    int minimum = ReelLikes.optionalFloor(text);
                    if (minimum == 0) return L10n.t("Off");
                    return views ? L10n.f("Minimum view count of %1$s.", minimum)
                            : L10n.f("Minimum comment count of %1$s.", minimum);
                });
        row.getEditText().setHint(L10n.t("Off"));
        row.getEditText().setFilters(new InputFilter[] {new InputFilter.LengthFilter(SettingsBackup.LIKE_FLOOR_DIGITS)});
        return row;
    }

    /** Delete your posts in bulk's Deletes a day row (#635): the day's limit, three digits, blank for 50. */
    static ValueRows.PercentRow deletesADayRow(Context context) {
        return percentRow(context, Settings.DELETE_POSTS_A_DAY, L10n.t("Deletes a day"),
                L10n.f("Posts you delete or change and comment reviews share a daily limit of %1$s to %2$s. Leave it blank for %3$s.",
                        1, BulkDelete.MAX_CAP, BulkDelete.DEFAULT_CAP),
                BulkDelete.DEFAULT_CAP, HushfacebookPreferenceFragment::deletesADaySummary);
    }

    /** Delete old posts on a schedule's Delete posts older than row (#635): days, four digits, blank for 365. */
    static ValueRows.PercentRow olderThanRow(Context context) {
        ValueRows.PercentRow row = percentRow(context, Settings.DELETE_OLDER_THAN_DAYS, L10n.t("Delete posts older than"),
                L10n.f("Posts and shares older than this many days are deleted, from %1$s to %2$s days. Leave it blank for %3$s.",
                        1, OldPostsCleanup.MAX_DAYS, OldPostsCleanup.DEFAULT_DAYS),
                OldPostsCleanup.DEFAULT_DAYS, HushfacebookPreferenceFragment::olderThanSummary);
        // Up to ten years of days, so one digit more than a percent row's three.
        row.getEditText().setFilters(new InputFilter[] {new InputFilter.LengthFilter(4)});
        return row;
    }

    /** What the Delete posts older than row says for [text], the digits typed there. */
    static String olderThanSummary(String text) {
        return L10n.f("Posts older than %1$s days.", OldPostsCleanup.days(text));
    }

    /** What the Deletes a day row says for [text], the digits typed there. */
    static String deletesADaySummary(String text) {
        return L10n.f("Up to %1$s a day, 3 to 6 seconds apart. After a failure, at most 25 a day, 5 to 9 seconds apart.",
                BulkDelete.cap(text));
    }

    /** What the Fewest likes row says for [text], the digits typed there. */
    static String likeFloorSummary(String text) {
        return L10n.f("Reels with fewer than %1$s likes leave the Reels tab.", ReelLikes.floor(text));
    }

    /** Menu tiles before See more's row (#721): a count of tiles, two digits, blank for Facebook's. */
    static ValueRows.PercentRow menuTilesShownRow(Context context) {
        ValueRows.PercentRow row = percentRow(context, Settings.MENU_TILES_SHOWN, L10n.t("Menu tiles before See more"),
                L10n.f("How many tiles Facebook's Menu shows before See more, from %1$s to %2$s. Leave it blank "
                        + "for as many as Facebook picks. Open See more in the Menu shows them all.", 1, MenuTiles.MAX_SHOWN),
                0, HushfacebookPreferenceFragment::menuTilesShownSummary);
        EditText field = row.getEditText();
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(2)});
        field.setHint(null);
        return row;
    }

    /** What the Menu tiles before See more row says for [text], the digits typed there. */
    static String menuTilesShownSummary(String text) {
        int count = MenuTiles.shownCount(text);
        if (count == 0) return L10n.t("As many as Facebook picks.");
        return L10n.f("Tiles before See more: %1$s.", count);
    }

    /**
     * Audio delay's Sound delay row (#696): milliseconds, with a minus sign for a sound that comes
     * first, blank for none. What's typed is kept the way {@link AudioDelay#clean} keeps it, and a
     * number past {@link AudioDelay#MAX_MS} is saved as that.
     */
    static ValueRows.PercentRow audioDelayRow(Context context) {
        ValueRows.PercentRow row = percentRow(context, Settings.AUDIO_DELAY_MS, L10n.t("Sound delay"),
                L10n.f("How many milliseconds the sound plays after the picture, up to %1$s. Put a minus sign in "
                        + "front to play the sound that much before the picture instead. Leave it blank for 0.",
                        AudioDelay.MAX_MS),
                0, HushfacebookPreferenceFragment::audioDelaySummary);
        EditText field = row.getEditText();
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(AudioDelay.MAX_CHARS)});
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString().trim();
            String clean = AudioDelay.clean(raw);
            if (!clean.isEmpty()) clean = String.valueOf(AudioDelay.ms(clean));
            if (clean.equals(raw)) return true;
            ((ValueRows.PercentRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What the Sound delay row says for [text], the number typed there. */
    static String audioDelaySummary(String text) {
        int ms = AudioDelay.ms(text);
        if (ms > 0) return L10n.f("The sound plays %1$s ms after the picture.", ms);
        if (ms < 0) return L10n.f("The sound plays %1$s ms before the picture.", -ms);
        return L10n.t("The sound plays with the picture.");
    }

    /** See-through bars' Bar opacity row (#425). */
    static ValueRows.PercentRow opacityRow(Context context) {
        return percentRow(context, Settings.SEE_THROUGH_OPACITY, L10n.t("Bar opacity"),
                L10n.f("How much of their color the see-through bars keep, in percent, from %1$s to %2$s. Lower "
                                + "lets more of the feed and its blur show. Leave it blank for %3$s, or %4$s over the blur.",
                        TranslucentBars.MIN_OPACITY, TranslucentBars.MAX_OPACITY,
                        TranslucentBars.PLAIN_PERCENT, TranslucentBars.FROSTED_PERCENT),
                TranslucentBars.FROSTED_PERCENT, HushfacebookPreferenceFragment::opacitySummary);
    }

    /** What the Bar opacity row says for [text], the digits typed there. */
    static String opacitySummary(String text) {
        int picked = TranslucentBars.opacityPercent(text);
        if (picked < 0) {
            return L10n.f("The bars keep %1$s percent of their color, or %2$s percent over the blur. Type a number "
                    + "to change it.", TranslucentBars.PLAIN_PERCENT, TranslucentBars.FROSTED_PERCENT);
        }
        return L10n.f("The see-through bars keep %1$s percent of their color.", picked);
    }

    /** See-through bars' Blur strength row (#596). */
    static ValueRows.PercentRow blurRow(Context context) {
        return percentRow(context, Settings.SEE_THROUGH_BLUR, L10n.t("Blur strength"),
                L10n.f("How much the see-through bars blur the feed behind them, in percent of the usual blur, from "
                                + "%1$s, no blur, to %2$s. Leave it blank for %3$s. The blur needs Android 12 or newer.",
                        TranslucentBars.MIN_BLUR, TranslucentBars.MAX_BLUR, TranslucentBars.DEFAULT_BLUR),
                TranslucentBars.DEFAULT_BLUR, HushfacebookPreferenceFragment::blurSummary);
    }

    /** What the Blur strength row says for [text], the digits typed there. */
    static String blurSummary(String text) {
        if (text == null || text.trim().isEmpty()) {
            return L10n.t("The see-through bars blur the feed behind them the usual amount. Type a number to change it.");
        }
        int picked = TranslucentBars.blurPercent(text);
        if (picked == TranslucentBars.MIN_BLUR) return L10n.t("The see-through bars show the feed behind them sharp, with no blur.");
        return L10n.f("The see-through bars blur the feed behind them %1$s percent of the usual amount.", picked);
    }

    /** Box darkness, for every dark box behind captions and names (#490). */
    static ValueRows.PercentRow boxDarknessRow(Context context) {
        return percentRow(context, Settings.TEXT_BOX_DARKNESS, L10n.t("Box darkness"),
                L10n.f("How dark the boxes behind captions and names are, in percent, from %1$s to %2$s. Leave it "
                        + "blank for %3$s.", CaptionBackdrop.MIN_DARKNESS, CaptionBackdrop.MAX_DARKNESS,
                        CaptionBackdrop.DEFAULT_DARKNESS),
                CaptionBackdrop.DEFAULT_DARKNESS, HushfacebookPreferenceFragment::boxDarknessSummary);
    }

    /** What the Box darkness row says for [text], the digits typed there. */
    static String boxDarknessSummary(String text) {
        if (text == null || text.trim().isEmpty()) {
            return L10n.f("The dark boxes are %1$s percent black. Type a number to change it.",
                    CaptionBackdrop.DEFAULT_DARKNESS);
        }
        return L10n.f("The dark boxes are %1$s percent black.", CaptionBackdrop.darknessPercent(text));
    }

    /** Burn-in guard's Dim to row: how much of the dimmed controls still shows (#523). */
    static ValueRows.PercentRow burnInLevelRow(Context context) {
        return percentRow(context, Settings.BURN_IN_LEVEL, L10n.t("Dim to"),
                L10n.f("How much of the buttons, caption and bars still shows once they dim, in percent, from %1$s "
                        + "to %2$s. Leave it blank for %3$s.", BurnInGuard.MIN_LEVEL, BurnInGuard.MAX_LEVEL,
                        BurnInGuard.DEFAULT_LEVEL),
                BurnInGuard.DEFAULT_LEVEL, HushfacebookPreferenceFragment::burnInLevelSummary);
    }

    /** What the Dim to row says for [text], the digits typed there. */
    static String burnInLevelSummary(String text) {
        if (text == null || text.trim().isEmpty()) {
            return L10n.f("Once dimmed, the buttons, caption and bars show at %1$s percent. Type a number to "
                    + "change it.", BurnInGuard.DEFAULT_LEVEL);
        }
        return L10n.f("Once dimmed, the buttons, caption and bars show at %1$s percent.",
                BurnInGuard.levelPercent(text));
    }

    /** Rounded tab bar's Tab bar width row (#425). */
    static ValueRows.PercentRow tabBarWidthRow(Context context) {
        return percentRow(context, Settings.TAB_BAR_WIDTH, L10n.t("Tab bar width"),
                L10n.f("Percent of the screen's width, from %1$s to %2$s. The icons grow and shrink with it. Leave "
                        + "it blank for %3$s.", RoundedTabBar.MIN_WIDTH, RoundedTabBar.MAX_WIDTH, RoundedTabBar.DEFAULT_WIDTH),
                RoundedTabBar.DEFAULT_WIDTH, HushfacebookPreferenceFragment::tabBarWidthSummary);
    }

    /** What the Tab bar width row says for [text], the digits typed there. */
    static String tabBarWidthSummary(String text) {
        return L10n.f("The rounded tab bar is %1$s percent of the screen wide.", RoundedTabBar.widthPercent(text));
    }

    /** Center the feed on big screens' Feed column width row (discussion #752). */
    static ValueRows.PercentRow feedColumnWidthRow(Context context) {
        return percentRow(context, Settings.CENTER_FEED_WIDTH, L10n.t("Feed column width"),
                L10n.f("Percent of the screen's width the centered feed keeps to, from %1$s to %2$s. Leave it "
                        + "blank for two thirds of the screen, never narrower than %3$s dp.",
                        CenteredFeed.MIN_PICKED_PERCENT, CenteredFeed.MAX_PICKED_PERCENT, CenteredFeed.COLUMN_DP),
                FEED_COLUMN_HINT, HushfacebookPreferenceFragment::feedColumnWidthSummary);
    }

    /** The Feed column width field's hint: about two thirds, what a blank keeps. */
    static final int FEED_COLUMN_HINT = 67;

    /** What the Feed column width row says for [text], the digits typed there. */
    static String feedColumnWidthSummary(String text) {
        int picked = CenteredFeed.pickedPercent(text);
        if (picked < 0) return L10n.t("The centered feed is two thirds of the screen wide.");
        return L10n.f("The centered feed is %1$s percent of the screen wide.", picked);
    }

    /** Rounded tab bar's Tab bar height row (#425). */
    static ValueRows.PercentRow tabBarHeightRow(Context context) {
        return percentRow(context, Settings.TAB_BAR_HEIGHT, L10n.t("Tab bar height"),
                L10n.f("Percent of its full height the rounded tab bar keeps, from %1$s to %2$s, trimmed above and "
                        + "below the icons. Over 100 makes it taller, mostly toward the bottom of the screen. Leave it "
                        + "blank for %3$s.", RoundedTabBar.MIN_HEIGHT, RoundedTabBar.MAX_HEIGHT,
                        RoundedTabBar.DEFAULT_HEIGHT),
                RoundedTabBar.DEFAULT_HEIGHT, HushfacebookPreferenceFragment::tabBarHeightSummary);
    }

    /** What the Tab bar height row says for [text], the digits typed there. */
    static String tabBarHeightSummary(String text) {
        return L10n.f("The rounded tab bar keeps %1$s percent of its height.", RoundedTabBar.heightPercent(text));
    }

    /** Reaction face size's row (#721), a share of Facebook's size. */
    static ValueRows.PercentRow reactionFaceSizeRow(Context context) {
        return percentRow(context, Settings.REACTION_FACE_SIZE, L10n.t("Reaction face size"),
                L10n.f("How big the reaction faces under posts, at the top of comments and on comments are, in "
                        + "percent of Facebook's size, from %1$s to %2$s. Leave it blank for %3$s. A change shows on "
                        + "the posts drawn after it.", ReactionFaceSize.MIN_PERCENT, ReactionFaceSize.MAX_PERCENT,
                        ReactionFaceSize.DEFAULT_PERCENT),
                ReactionFaceSize.DEFAULT_PERCENT, HushfacebookPreferenceFragment::reactionFaceSizeSummary);
    }

    /** What the Reaction face size row says for [text], the digits typed there. */
    static String reactionFaceSizeSummary(String text) {
        return L10n.f("Reaction faces show at %1$s percent of Facebook's size.", ReactionFaceSize.percentOf(text));
    }

    /** Hide profile pictures' Picture size on posts row (#633). */
    static ValueRows.PercentRow postPictureSizeRow(Context context) {
        return percentRow(context, Settings.POST_PICTURE_SIZE, L10n.t("Picture size on posts"),
                L10n.f("The profile picture at the top of posts, in dp, from %1$s to %2$s. Facebook draws it at one "
                        + "of its own sizes, so a size in between goes to the nearest one. Leave it blank for %3$s.",
                        ProfilePictures.POST_SIZES_MIN, ProfilePictures.POST_SIZES_MAX, ProfilePictures.DEFAULT_POST_DP),
                ProfilePictures.DEFAULT_POST_DP, HushfacebookPreferenceFragment::postPictureSizeSummary);
    }

    /** What the Picture size on posts row says for [text], the digits typed there. */
    static String postPictureSizeSummary(String text) {
        return L10n.f("Pictures on posts show at %1$s dp.", ProfilePictures.postSizeOf(text));
    }

    /** Hide profile pictures' Picture size on comments row (#633). */
    static ValueRows.PercentRow commentPictureSizeRow(Context context) {
        return percentRow(context, Settings.COMMENT_PICTURE_SIZE, L10n.t("Picture size on comments"),
                L10n.f("The profile picture beside comments, in dp, from %1$s to %2$s. Facebook draws it at one of "
                        + "its own sizes, so a size in between goes to the nearest one, and replies' pictures follow in "
                        + "proportion. Leave it blank for %3$s.", ProfilePictures.COMMENT_SIZES_MIN,
                        ProfilePictures.COMMENT_SIZES_MAX, ProfilePictures.DEFAULT_COMMENT_DP),
                ProfilePictures.DEFAULT_COMMENT_DP, HushfacebookPreferenceFragment::commentPictureSizeSummary);
    }

    /** What the Picture size on comments row says for [text], the digits typed there. */
    static String commentPictureSizeSummary(String text) {
        return L10n.f("Pictures beside comments show at %1$s dp.", ProfilePictures.commentSizeOf(text));
    }

    /** Hide profile pictures' Picture size on reels row (#633). */
    static ValueRows.PercentRow reelPictureSizeRow(Context context) {
        return percentRow(context, Settings.REEL_PICTURE_SIZE, L10n.t("Picture size on reels"),
                L10n.f("The profile picture next to a reel's author, in dp, from %1$s to %2$s. Facebook draws it at "
                        + "%3$s to %4$s depending on where the reel plays. Leave it blank for Facebook's size.",
                        ProfilePictures.REEL_SIZES_MIN, ProfilePictures.REEL_SIZES_MAX,
                        ProfilePictures.FACEBOOK_REEL_DP_MIN, ProfilePictures.FACEBOOK_REEL_DP_MAX),
                ProfilePictures.FACEBOOK_REEL_DP_MAX, HushfacebookPreferenceFragment::reelPictureSizeSummary);
    }

    /** What the Picture size on reels row says for [text], the digits typed there. */
    static String reelPictureSizeSummary(String text) {
        int chosen = ProfilePictures.reelChosen(text);
        if (chosen == 0) return L10n.t("Pictures on reels show at Facebook's size.");
        return L10n.f("Pictures on reels show at %1$s dp.", chosen);
    }

    /** What the Emoji after the logo row says for [text], the emoji typed there. */
    static String logoEmojiSummary(String text) {
        String shown = LogoEmoji.clean(text);
        if (shown.isEmpty()) return L10n.t("No emoji after the logo. Type one to show it there.");
        return L10n.f("The top of Home shows %1$s after the logo. Restart Facebook to see the change.",
                L10n.isolate(shown));
    }

    /** What the Home header text row says for [text], the words typed there. */
    static String headerTextSummary(String text) {
        String shown = HeaderText.clean(text);
        if (shown.isEmpty()) return L10n.t("Facebook's logo stays at the top of Home. Type your own words to show them there.");
        return L10n.f("The top of Home says %1$s. Restart Facebook to see the change.", L10n.isolate(shown));
    }

    /** What the Light background color row says for [text], the code typed there. One it refuses keeps Facebook's white. */
    static String lightBackgroundSummary(String text) {
        String stored = AmoledLightBackground.stored(text);
        if (stored == null || stored.isEmpty()) {
            return L10n.t("Uses Facebook's own white. Type a color code to change it.");
        }
        return L10n.f("Light mode's backgrounds use %1$s. Restart Facebook to see the change.", L10n.isolate(stored));
    }

    /**
     * The quality videos play at. Like the comment order row, its values are the setting's own
     * names and its summary says what the choice does.
     */
    static PlaybackQualityRow playbackQualityRow(Context context) {
        PlaybackQualityRow row = new PlaybackQualityRow(context);
        row.setKey(Settings.PLAYBACK_QUALITY.key);
        // Under the Video quality heading, beside Reels and Stories quality: the one they default to.
        row.setTitle(L10n.t("Default quality"));
        row.setDialogTitle(L10n.t("Default quality"));
        SettingsRows.alias(row, L10n.t("Playback quality"));
        // Android's own Cancel follows the activity's language, as the other lists' did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        PlaybackQuality[] qualities = PlaybackQuality.values();
        CharSequence[] entries = new CharSequence[qualities.length];
        CharSequence[] values = new CharSequence[qualities.length];
        for (int i = 0; i < qualities.length; i++) {
            entries[i] = playbackQualityLabel(qualities[i]);
            values[i] = qualities[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.PLAYBACK_QUALITY.savedValue().name());
        pickTurnsOn(row, Settings.PLAYBACK_QUALITY, Settings.DEFAULT_PLAYBACK_QUALITY);
        return row;
    }

    /**
     * The quality reels ([reels]) or video stories play at: the same as every other video, the
     * default, or one of the playback qualities, Auto included. Its values are the setting's own
     * names, as the playback quality's are.
     */
    static SurfaceQualityRow surfaceQualityRow(Context context, boolean reels) {
        EnumSetting<SurfaceQuality> setting = reels ? Settings.REELS_PLAYBACK_QUALITY : Settings.STORIES_PLAYBACK_QUALITY;
        SurfaceQualityRow row = new SurfaceQualityRow(context, choice -> surfaceQualitySummary(choice, reels));
        row.setKey(setting.key);
        String title = reels ? L10n.t("Reels quality") : L10n.t("Stories quality");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        SurfaceQuality[] choices = SurfaceQuality.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            PlaybackQuality quality = choices[i].quality;
            entries[i] = quality == null ? L10n.t("Same as default") : playbackQualityLabel(quality);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(setting.savedValue().name());
        pickTurnsOn(row, setting, Settings.DEFAULT_PLAYBACK_QUALITY);
        return row;
    }

    /**
     * What the Reels ([reels]) or Stories quality row says [choice] does. Both kinds say how the
     * choice relates to Default quality, which a bare label left unclear (#90).
     */
    static String surfaceQualitySummary(SurfaceQuality choice, boolean reels) {
        if (choice.quality != null) {
            String label = playbackQualityLabel(choice.quality);
            return reels ? L10n.f("%1$s for reels, whatever Default quality is set to.", label)
                    : L10n.f("%1$s for video stories, whatever Default quality is set to.", label);
        }
        return reels ? L10n.t("Reels follow the Default quality row.")
                : L10n.t("Video stories follow the Default quality row.");
    }

    /**
     * The quality videos start at on mobile data: the same as Default quality, the default, or one
     * of the playback qualities, Auto included. Its values are the setting's own names.
     */
    static SurfaceQualityRow mobileDataQualityRow(Context context) {
        SurfaceQualityRow row = new SurfaceQualityRow(context, HushfacebookPreferenceFragment::mobileDataQualitySummary);
        row.setKey(Settings.MOBILE_DATA_PLAYBACK_QUALITY.key);
        String title = L10n.t("Quality on mobile data");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        SurfaceQuality[] choices = SurfaceQuality.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            PlaybackQuality quality = choices[i].quality;
            entries[i] = quality == null ? L10n.t("Same as default") : playbackQualityLabel(quality);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.MOBILE_DATA_PLAYBACK_QUALITY.savedValue().name());
        pickTurnsOn(row, Settings.MOBILE_DATA_PLAYBACK_QUALITY, Settings.DEFAULT_PLAYBACK_QUALITY);
        return row;
    }

    /** What the mobile data quality row says [choice] does. */
    static String mobileDataQualitySummary(SurfaceQuality choice) {
        if (choice.quality == null) return L10n.t("On mobile data, videos follow the Default quality row.");
        return L10n.f("%1$s on mobile data. Wi-Fi follows Default quality, and Reels or Stories quality wins when it's set.",
                playbackQualityLabel(choice.quality));
    }

    /**
     * How much of a video loads before it plays and stays loaded ahead (#526), under the Video
     * quality heading. Its values are the setting's own names, as the quality rows' are.
     */
    static VideoBufferRow videoBufferRow(Context context) {
        VideoBufferRow row = new VideoBufferRow(context);
        row.setKey(Settings.VIDEO_BUFFER.key);
        row.setTitle(L10n.t("Video buffer"));
        row.setDialogTitle(L10n.t("Video buffer"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        BufferSize[] choices = BufferSize.values();
        CharSequence[] entries = new CharSequence[choices.length];
        CharSequence[] values = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) {
            entries[i] = videoBufferLabel(choices[i]);
            values[i] = choices[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(Settings.VIDEO_BUFFER.savedValue().name());
        return row;
    }

    /** What the list and the import sentence call [size]. */
    static String videoBufferLabel(BufferSize size) {
        switch (size) {
            case LOW:
                return L10n.t("Low");
            case MEDIUM:
                return L10n.t("Medium");
            case MAXIMUM:
                return L10n.t("Maximum");
            default:
                return L10n.t("Facebook's choice");
        }
    }

    /** What a video does with [size], for the row's summary. */
    static String videoBufferSummary(BufferSize size) {
        switch (size) {
            case LOW:
                return L10n.t("Videos start once half a second has loaded, and load less ahead.");
            case MEDIUM:
                return L10n.t("Videos wait for 1.5 seconds to load before they start, and load more ahead.");
            case MAXIMUM:
                return L10n.t("Videos wait for 3 seconds to load before they start, and load up to a minute ahead.");
            default:
                return L10n.t("Facebook decides how much of a video loads before and while it plays.");
        }
    }

    /** What the list calls [quality]: Auto, as Facebook's own quality menu calls it, and a ceiling by its label. */
    static String playbackQualityLabel(PlaybackQuality quality) {
        switch (quality) {
            case DATA_SAVER:
                return L10n.t("Data saver");
            case P480:
            case P720:
                return L10n.f("Up to %1$s", L10n.isolate(quality.fileValue));
            case HIGHEST:
                return L10n.t("Highest");
            default:
                return L10n.t("Auto");
        }
    }

    /**
     * What a video does with [quality], for the row's summary. The rungs are the ones Facebook offers
     * for each video, so the summary says the video has to offer the quality rather than promise it.
     */
    static String playbackQualitySummary(PlaybackQuality quality) {
        switch (quality) {
            case DATA_SAVER:
                return L10n.t("Videos play at the lowest quality Facebook offers for each.");
            case P480:
            case P720:
                return L10n.f("Videos play at the best quality up to %1$s that Facebook offers for each, or the closest above.",
                        L10n.isolate(quality.fileValue));
            case HIGHEST:
                return L10n.t("Videos play at the highest quality Facebook offers for each.");
            default:
                return L10n.t("Facebook picks the quality as each video plays, from your connection.");
        }
    }

    /**
     * The hour quiet hours start ([from]) or end. Its values are the setting's own names, as the
     * comment order's are, and each hour reads the way the phone's language writes a time.
     */
    static QuietHourRow quietHourRow(Context context, boolean from) {
        EnumSetting<QuietHour> setting = from ? Settings.QUIET_HOURS_FROM : Settings.QUIET_HOURS_UNTIL;
        QuietHourRow row = new QuietHourRow(context);
        row.setKey(setting.key);
        String title = from ? L10n.t("Quiet hours start") : L10n.t("Quiet hours end");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        QuietHour[] hours = QuietHour.values();
        CharSequence[] entries = new CharSequence[hours.length];
        CharSequence[] values = new CharSequence[hours.length];
        for (int i = 0; i < hours.length; i++) {
            entries[i] = quietHourLabel(hours[i]);
            values[i] = hours[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(values);
        row.setValue(setting.savedValue().name());
        return row;
    }

    /**
     * What the list, its summary and an import call [hour]: the time as the phone's language writes
     * it. It comes from the platform, not the catalog, so it's isolated like a folder name.
     */
    static String quietHourLabel(QuietHour hour) {
        return L10n.isolate(hour.label(L10n.locale()));
    }

    /**
     * The quality, download action, start tab, Feeds filter, comment order and playback quality
     * rows' summaries are sentences of their own rather than the chosen entry.
     */
    @Override
    protected void updateListPreferenceSummary(ListPreference listPreference, Setting<?> setting) {
        if (listPreference instanceof QualityRow) {
            ((QualityRow) listPreference).showSummary();
        } else if (listPreference instanceof DownloadActionRow) {
            ((DownloadActionRow) listPreference).showSummary();
        } else if (listPreference instanceof SaveToRow) {
            ((SaveToRow) listPreference).showSummary();
        } else if (listPreference instanceof SaveStorageRow) {
            ((SaveStorageRow) listPreference).showSummary();
        } else if (listPreference instanceof StartTabRow) {
            ((StartTabRow) listPreference).showSummary();
        } else if (listPreference instanceof FeedsSubtabRow) {
            ((FeedsSubtabRow) listPreference).showSummary();
        } else if (listPreference instanceof TranslateToRow) {
            ((TranslateToRow) listPreference).showSummary();
        } else if (listPreference instanceof SettingsLanguageRow) {
            ((SettingsLanguageRow) listPreference).showSummary();
        } else if (listPreference instanceof HomeFeedRow) {
            ((HomeFeedRow) listPreference).showSummary();
        } else if (listPreference instanceof CommentOrderRow) {
            ((CommentOrderRow) listPreference).showSummary();
        } else if (listPreference instanceof ReelsOrderRow) {
            ((ReelsOrderRow) listPreference).showSummary();
        } else if (listPreference instanceof GroupOrderRow) {
            ((GroupOrderRow) listPreference).showSummary();
        } else if (listPreference instanceof LockAfterRow) {
            ((LockAfterRow) listPreference).showSummary();
        } else if (listPreference instanceof SeenKeepRow) {
            ((SeenKeepRow) listPreference).showSummary();
        } else if (listPreference instanceof PauseLengthRow) {
            ((PauseLengthRow) listPreference).showSummary();
        } else if (listPreference instanceof WatchedKeepRow) {
            ((WatchedKeepRow) listPreference).showSummary();
        } else if (listPreference instanceof BurnInGuardRow) {
            ((BurnInGuardRow) listPreference).showSummary();
        } else if (listPreference instanceof AppIconRow) {
            ((AppIconRow) listPreference).showSummary();
        } else if (listPreference instanceof BurnInWaitRow) {
            ((BurnInWaitRow) listPreference).showSummary();
        } else if (listPreference instanceof CleanReturnRow) {
            ((CleanReturnRow) listPreference).showSummary();
        } else if (listPreference instanceof HoldReactionRow) {
            ((HoldReactionRow) listPreference).showSummary();
        } else if (listPreference instanceof FoldLinesRow) {
            ((FoldLinesRow) listPreference).showSummary();
        } else if (listPreference instanceof VideoBufferRow) {
            ((VideoBufferRow) listPreference).showSummary();
        } else if (listPreference instanceof ReelDateStyleRow) {
            ((ReelDateStyleRow) listPreference).showSummary();
        } else if (listPreference instanceof CommentsHeightRow) {
            ((CommentsHeightRow) listPreference).showSummary();
        } else if (listPreference instanceof BreakRow) {
            ((BreakRow) listPreference).showSummary();
        } else if (listPreference instanceof TextSizeRow) {
            ((TextSizeRow) listPreference).showSummary();
        } else if (listPreference instanceof RefreshRateRow) {
            ((RefreshRateRow) listPreference).showSummary();
        } else if (listPreference instanceof ReelsTextSizeRow) {
            ((ReelsTextSizeRow) listPreference).showSummary();
        } else if (listPreference instanceof NewRowMarkRow) {
            ((NewRowMarkRow) listPreference).showSummary();
        } else if (listPreference instanceof HeaderFontRow) {
            ((HeaderFontRow) listPreference).showSummary();
        } else if (listPreference instanceof AccentRow) {
            ((AccentRow) listPreference).showSummary();
        } else if (listPreference instanceof ReactionCeilingRow) {
            ((ReactionCeilingRow) listPreference).showSummary();
        } else if (listPreference instanceof PostAgeRow) {
            ((PostAgeRow) listPreference).showSummary();
        } else if (listPreference instanceof PlaybackQualityRow) {
            ((PlaybackQualityRow) listPreference).showSummary();
        } else if (listPreference instanceof SurfaceQualityRow) {
            ((SurfaceQualityRow) listPreference).showSummary();
        } else if (listPreference instanceof QuietHourRow) {
            ((QuietHourRow) listPreference).showSummary();
        } else {
            super.updateListPreferenceSummary(listPreference, setting);
        }
    }

    /**
     * The folder every save goes to. What's typed is cleaned before it's kept, so the row, the
     * setting and the next save all show the one folder name the save will use.
     */
    static FolderRow folderRow(Context context) {
        FolderRow row = new FolderRow(context);
        row.setKey(Settings.SAVE_FOLDER.key);
        row.setTitle(L10n.t("Save folder"));
        row.setDialogTitle(L10n.t("Save folder"));
        row.setDialogMessage(folderDialogMessage(Settings.SAVE_TO.savedValue()));
        row.setPositiveButtonText(L10n.t("Save"));
        // Unset, Android fills in its own Cancel in the activity's language, which can differ
        // from Facebook's, and the dialog read "Speichern" next to "Cancel".
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(L10n.t("Folder name"));
        row.setText(Settings.SAVE_FOLDER.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = SaveFolder.sanitize(raw);
            if (clean.equals(raw)) return true;
            // Keeps the clean name in place of what was typed. The store changes, and the shared
            // page reads the setting from the row as it does for any change.
            ((FolderRow) preference).setText(clean);
            Utils.showToastShort(L10n.f("Folder set to %1$s.", L10n.isolate(clean)));
            return false;
        });
        return row;
    }

    /**
     * The subfolder of the save folder that videos ([video]) or photos go in. What's typed is
     * cleaned before it's kept, as the save folder is, and nothing left means no subfolder.
     */
    static SubfolderRow subfolderRow(Context context, boolean video) {
        StringSetting setting = video ? Settings.VIDEO_SUBFOLDER : Settings.PHOTO_SUBFOLDER;
        SubfolderRow row = new SubfolderRow(context, video);
        row.setKey(setting.key);
        String title = video ? L10n.t("Video subfolder") : L10n.t("Photo subfolder");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(video
                ? L10n.t("Choose a folder for videos inside the save folder. Invalid characters become underscores. "
                        + "Leave it blank to keep videos in the save folder itself.")
                : L10n.t("Choose a folder for photos inside the save folder. Invalid characters become underscores. "
                        + "Leave it blank to keep photos in the save folder itself."));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(L10n.t("Folder name"));
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = SaveFolder.cleanSubfolder(raw);
            if (clean.equals(raw)) return true;
            // Keeps the clean name in place of what was typed, as the save folder's row does.
            ((SubfolderRow) preference).setText(clean);
            if (!clean.isEmpty()) Utils.showToastShort(L10n.f("Folder set to %1$s.", L10n.isolate(clean)));
            return false;
        });
        return row;
    }

    /** "Videos go to Movies/Facebook/Clips." for the [subfolder] videos ([video]) or photos go in, or none. */
    static String subfolderSummary(boolean video, String subfolder) {
        String path = Settings.SAVE_TO.savedValue().directory(video) + "/"
                + SaveFolder.within(SaveFolder.sanitize(Settings.SAVE_FOLDER.savedValue()), subfolder);
        return video ? L10n.f("Videos go to %1$s.", L10n.isolate(path)) : L10n.f("Photos go to %1$s.", L10n.isolate(path));
    }

    /** What the folder row's dialog says, naming the top folder [to] puts the folder under. */
    static String folderDialogMessage(SaveTo to) {
        if (to == SaveTo.MOVIES_AND_PICTURES) {
            return L10n.f("Choose a folder name under Movies and Pictures. Invalid characters become "
                    + "underscores. Leave it blank to use the default folder, %1$s.", L10n.isolate(SaveFolder.DEFAULT));
        }
        return L10n.f("Choose a folder name under %1$s. Invalid characters become underscores. Leave it blank to "
                + "use the default folder, %2$s.", L10n.isolate(to.directory(true)), L10n.isolate(SaveFolder.DEFAULT));
    }

    /**
     * The top folder saves go to (#42): Movies and Pictures, where Facebook's own saves go, or DCIM
     * or Download for both. The values are the setting's own names, as the quality's are. DCIM and
     * Download are the folders' own names on the phone, so they aren't translated.
     */
    static SaveToRow saveToRow(Context context) {
        SaveToRow row = new SaveToRow(context);
        row.setKey(Settings.SAVE_TO.key);
        row.setTitle(L10n.t("Save to"));
        row.setDialogTitle(L10n.t("Save to"));
        // Android's own Cancel follows the activity's language, as the quality row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        // DCIM and Download are folder names, spelled as the phone spells them in every language.
        row.setEntries(new CharSequence[]{L10n.t("Movies and Pictures"), L10n.isolate(SaveTo.DCIM.directory(true)),
                L10n.isolate(SaveTo.DOWNLOAD.directory(true))});
        row.setEntryValues(new CharSequence[]{SaveTo.MOVIES_AND_PICTURES.name(), SaveTo.DCIM.name(),
                SaveTo.DOWNLOAD.name()});
        row.setValue(Settings.SAVE_TO.savedValue().name());
        return row;
    }

    /** {@link #saveStorageRow(Context, List)} with the cards in the phone now. */
    static SaveStorageRow saveStorageRow(Context context) {
        return saveStorageRow(context, SaveStorage.cards(context));
    }

    /**
     * The storage saves go to (#274): the phone's, or one of [cards]. A card picked before and out
     * of the phone now stays in the list, so the row still shows the choice, and saves go to the
     * phone's storage until it's back. The cards' names come from Android, so they're isolated
     * like a folder name.
     */
    static SaveStorageRow saveStorageRow(Context context, List<SaveStorage.Card> cards) {
        SaveStorageRow row = new SaveStorageRow(context);
        row.setKey(Settings.SAVE_STORAGE.key);
        row.setTitle(L10n.t("Save on"));
        row.setDialogTitle(L10n.t("Save on"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        String picked = Settings.SAVE_STORAGE.savedValue();
        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        entries.add(L10n.t("Phone storage"));
        values.add("");
        for (SaveStorage.Card card : cards) {
            entries.add(L10n.isolate(card.label));
            values.add(card.volume);
        }
        if (!picked.isEmpty() && SaveStorage.pick(picked, cards) == null) {
            entries.add(L10n.t("SD card that isn't in the phone"));
            values.add(picked);
        }
        row.setEntries(entries.toArray(new CharSequence[0]));
        row.setEntryValues(values.toArray(new CharSequence[0]));
        row.setValue(picked);
        return row;
    }

    /**
     * What the Save on row says for [volume], the list's [label] for it, and whether the list offers
     * a card at all ([choices]).
     */
    static String saveStorageSummary(String volume, String label, boolean choices) {
        if (volume == null || volume.isEmpty() || label == null) {
            return choices ? L10n.t("Videos and photos are saved on the phone's storage.")
                    : L10n.t("Videos and photos are saved on the phone's storage. Put in an SD card to save on it instead.");
        }
        if (label.equals(L10n.t("SD card that isn't in the phone"))) {
            return L10n.t("The SD card you picked isn't in the phone, so videos and photos are saved on the phone's "
                    + "storage until it's back.");
        }
        return L10n.f("Videos and photos are saved on %1$s, in the same folders. Saves you already have stay where "
                + "they are.", label);
    }

    /** What the Save to row says for [to]. */
    static String saveToSummary(SaveTo to) {
        switch (to) {
            case DCIM:
                return L10n.f("Videos and photos go to %1$s, next to the camera's. Saves you already have stay "
                        + "where they are.", L10n.isolate(to.directory(true)));
            case DOWNLOAD:
                return L10n.f("Videos and photos go to %1$s, with the phone's other downloads. Saves you already "
                        + "have stay where they are.", L10n.isolate(to.directory(true)));
            default:
                return L10n.f("Videos go to %1$s and photos to %2$s, as Facebook's own saves do. Some galleries "
                        + "don't show %1$s.", L10n.isolate(to.directory(true)), L10n.isolate(to.directory(false)));
        }
    }

    /**
     * The name every saved video gets, next to the folder it goes to. What's typed is cleaned the
     * way the folder is, and held to the gallery's naming, so the row, the setting and the next
     * save all show the one template the save will use.
     */
    static FileNameRow fileNameRow(Context context) {
        FileNameRow row = nameRow(context, false, Settings.FILENAME_TEMPLATE, L10n.t("Video file name"));
        row.setDialogMessage(L10n.f("%1$s becomes the date and time of the save, %2$s the video's number on "
                        + "Facebook, %3$s who posted it, %4$s their profile's number on Facebook and %5$s the day it "
                        + "was posted. What a save doesn't know is left out, and a name with none of these gets the "
                        + "date added. When the name is already in the folder, the time of the save goes on the end. "
                        + "Invalid characters become underscores. Leave it blank to use the default, %6$s.",
                L10n.isolate(FileNameTemplate.DATE), L10n.isolate(FileNameTemplate.VIDEO_ID),
                L10n.isolate(FileNameTemplate.OWNER), L10n.isolate(FileNameTemplate.OWNER_ID),
                L10n.isolate(FileNameTemplate.POSTED), L10n.isolate(FileNameTemplate.DEFAULT)));
        return row;
    }

    /** The name every photo Save any photo keeps gets, the same way, under the video's. */
    static FileNameRow photoNameRow(Context context) {
        FileNameRow row = nameRow(context, true, Settings.PHOTO_FILENAME_TEMPLATE, L10n.t("Photo file name"));
        row.setDialogMessage(L10n.f("%1$s becomes the date and time of the save, %2$s the photo's number on "
                        + "Facebook, %3$s who posted it, %4$s their profile's number on Facebook and %5$s the day it "
                        + "was posted. What a save doesn't know is left out, and a name with none of these gets the "
                        + "date added. When the name is already in the folder, the time of the save goes on the end. "
                        + "Invalid characters become underscores. Leave it blank to use the default, %6$s.",
                L10n.isolate(FileNameTemplate.DATE), L10n.isolate(FileNameTemplate.PHOTO_ID),
                L10n.isolate(FileNameTemplate.OWNER), L10n.isolate(FileNameTemplate.OWNER_ID),
                L10n.isolate(FileNameTemplate.POSTED), L10n.isolate(FileNameTemplate.PHOTO_DEFAULT)));
        return row;
    }

    private static FileNameRow nameRow(Context context, boolean photo, StringSetting setting, String title) {
        FileNameRow row = new FileNameRow(context, photo);
        row.setKey(setting.key);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setPositiveButtonText(L10n.t("Save"));
        // Android's own Cancel follows the activity's language, as the folder row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(L10n.t("File name"));
        row.setText(setting.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = photo ? FileNameTemplate.sanitizePhoto(raw) : FileNameTemplate.sanitize(raw);
            if (clean.equals(raw)) return true;
            // Keeps the clean template in place of what was typed, as the folder row does.
            ((FileNameRow) preference).setText(clean);
            Utils.showToastShort(L10n.f("File name set to %1$s.", L10n.isolate(clean)));
            return false;
        });
        return row;
    }

    /** "Videos are named FB_VID_{date}." for [template]. */
    static String fileNameSummary(String template) {
        return L10n.f("Videos are named %1$s.", L10n.isolate(template));
    }

    /** "Photos are named FB_IMG_{date}." for [template]. */
    static String photoNameSummary(String template) {
        return L10n.f("Photos are named %1$s.", L10n.isolate(template));
    }

    /**
     * What a tap on Download does for a reel or a video: save it to the phone, the default, or send
     * its link to another app (#41). The values are the setting's own names, as the quality's are.
     */
    static DownloadActionRow downloadActionRow(Context context) {
        DownloadActionRow row = new DownloadActionRow(context);
        row.setKey(Settings.DOWNLOAD_ACTION.key);
        row.setTitle(L10n.t("When you tap Download"));
        row.setDialogTitle(L10n.t("When you tap Download"));
        // Android's own Cancel follows the activity's language, as the quality row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        row.setEntries(new CharSequence[]{L10n.t("Save to phone"), L10n.t("Send the link to an app")});
        row.setEntryValues(new CharSequence[]{SendLink.Action.SAVE.name(), SendLink.Action.SEND.name()});
        row.setValue(Settings.DOWNLOAD_ACTION.savedValue().name());
        return row;
    }

    /** What the download action's row says for [action]. */
    static String downloadActionSummary(SendLink.Action action) {
        return action == SendLink.Action.SEND
                ? L10n.t("Reels and videos go to the app below as a facebook.com link. Hold the reel Download "
                        + "button to copy the link instead. Stories still save to this phone.")
                : L10n.t("Reels, videos and stories save to this phone.");
    }

    /**
     * The app links go to while they're sent, by package name. What's typed is trimmed, anything
     * that isn't a package name is turned down with a message, and blank leaves the pick to
     * Android each time.
     */
    static SendAppRow sendAppRow(Context context) {
        SendAppRow row = new SendAppRow(context);
        row.setKey(Settings.SEND_TO_APP.key);
        row.setTitle(L10n.t("App to send to"));
        row.setDialogTitle(L10n.t("App to send to"));
        row.setDialogMessage(L10n.f("The ID of the app that gets the links, such as %1$s for YTDLnis or %2$s for Seal. Leave it blank to "
                + "pick an app each time.",
                L10n.isolate(SendLink.YTDLNIS), L10n.isolate(SendLink.SEAL)));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, false);
        field.setHint(L10n.t("App ID"));
        row.setText(Settings.SEND_TO_APP.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = raw.trim();
            if (!clean.isEmpty() && SendLink.targetPackage(clean) == null) {
                Utils.showToastShort(L10n.f("%1$s isn't a valid app ID.",
                        L10n.isolate(clean)));
                return false;
            }
            if (clean.equals(raw)) return true;
            // Keeps the trimmed name in place of what was typed, as the folder row does.
            ((SendAppRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** What the send-to row says for [app], the package typed there. */
    static String sendAppSummary(String app) {
        String target = SendLink.targetPackage(app);
        return target == null
                ? L10n.t("Android asks which app each time.")
                : L10n.f("Links go to %1$s. When it isn't installed, Android asks which app.", L10n.isolate(target));
    }

    /** {@link #folderSummary(String, SaveTo)} under the top folder Save to picks now. */
    static String folderSummary(String leaf) {
        return folderSummary(leaf, Settings.SAVE_TO.savedValue());
    }

    /**
     * "Videos go to Movies/Clips and photos to Pictures/Clips." for the folder [leaf] under
     * [to], or "Videos and photos go to Download/Clips." when both go to one folder. A kind with a
     * subfolder of its own has it on the end.
     */
    static String folderSummary(String leaf, SaveTo to) {
        String videos = to.directory(true) + "/" + SaveFolder.within(leaf, SaveFolder.cleanSubfolder(Settings.VIDEO_SUBFOLDER.savedValue()));
        String photos = to.directory(false) + "/" + SaveFolder.within(leaf, SaveFolder.cleanSubfolder(Settings.PHOTO_SUBFOLDER.savedValue()));
        if (videos.equals(photos)) return L10n.f("Videos and photos go to %1$s.", L10n.isolate(videos));
        return L10n.f("Videos go to %1$s and photos to %2$s.", L10n.isolate(videos), L10n.isolate(photos));
    }

    /**
     * One of the word filter's two lists: the words that hide a post ([hides]), or the ones that keep
     * it. What's typed is cleaned before it's kept, one phrase per line within the bounds
     * {@link PostWords} holds every list to, so the row, the setting and the filter all read the
     * same phrases. A dialog says how many lines were left out, never which.
     */
    WordsRow wordsRow(Context context, StringSetting setting, boolean hides) {
        WordsRow row = new WordsRow(context, hides);
        row.setKey(setting.key);
        String title = hides ? L10n.t("Words to hide") : L10n.t("Words that keep a post");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage((hides
                ? L10n.f("One word or phrase per line, up to %1$d lines, each %2$d to %3$d characters long. A single emoji or "
                        + "Chinese, Japanese or Korean character is enough on its own. Capital letters don't matter, and a "
                        + "phrase matches anywhere in a post's text, even inside longer words.",
                        PostWords.MAX_PHRASES, PostWords.MIN_LENGTH, PostWords.MAX_LENGTH)
                : L10n.f("A post with any of these stays, even when it also has a word to hide. One per line, up to %1$d "
                        + "lines, each %2$d to %3$d characters long. A single emoji or Chinese, Japanese or Korean character "
                        + "is enough on its own.", PostWords.MAX_PHRASES, PostWords.MIN_LENGTH,
                        PostWords.MAX_LENGTH)) + " " + patternHelp());
        row.setPositiveButtonText(L10n.t("Save"));
        // Android's own Cancel follows the activity's language, as the folder row's did.
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, true);
        // No line cap: the list grows inside its dialog's scroll, which a field scrolling itself
        // inside it would fight (#58).
        field.setMinLines(3);
        field.setHint(L10n.t("One word or phrase per line"));
        row.setText(setting.savedValue());
        if (hides) {
            row.choosePack = () -> {
                TopicPacks.Pack[] packs = TopicPacks.Pack.values();
                CharSequence[] names = new CharSequence[packs.length];
                for (int i = 0; i < packs.length; i++) names[i] = packLabel(packs[i]);
                show(new AlertDialog.Builder(row.getContext())
                        .setTitle(L10n.t("Add a topic pack"))
                        .setItems(names, (dialog, which) -> row.addPack(packs[which]))
                        .setNegativeButton(L10n.t("Cancel"), null));
            };
        }
        row.refused = why -> show(new AlertDialog.Builder(row.getContext())
                .setTitle(title)
                .setMessage(why)
                .setPositiveButton(L10n.t("OK"), null));
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            String clean = PostWords.clean(raw);
            if (row.refuseDuringImport()) return false;
            String refusal = wordsRefusal(PostWords.size(clean, row.otherListBytes()));
            if (refusal != null) {
                row.refuseSave(refusal);
                return false;
            }
            if (clean.equals(raw)) return true;
            // Keeps the clean list in place of what was typed, as the folder row does.
            int leftOut = PostWords.leftOut(raw);
            ((WordsRow) preference).setText(clean);
            if (leftOut > 0) {
                // A dialog, not a toast: Android 12 and later cut a toast to two lines, and the
                // reasons run past that, most of all at a large text size.
                // Too many phrases never get here: Save refuses those with the dialog still open.
                String why = L10n.quantity(leftOut,
                        "%1$d line was left out. A phrase needs %2$d to %3$d characters, but a single emoji or Chinese, "
                                + "Japanese or Korean character is enough. One given twice counts once.",
                        "%1$d lines were left out. A phrase needs %2$d to %3$d characters, but a single emoji or Chinese, "
                                + "Japanese or Korean character is enough. One given twice counts once.",
                        leftOut, PostWords.MIN_LENGTH, PostWords.MAX_LENGTH);
                show(new AlertDialog.Builder(preference.getContext())
                        .setTitle(title)
                        .setMessage(why)
                        .setPositiveButton(L10n.t("OK"), null));
            }
            return false;
        });
        return row;
    }

    /**
     * The list Hide posts from people, Pages and sites reads. What's typed is cleaned before it's
     * kept, one rule per line within the bounds {@link PostSources} holds the list to. Its editor
     * refuses anything that would lose a rule, keeping the draft open to correct it.
     */
    SourcesRow sourcesRow(Context context) {
        SourcesRow row = new SourcesRow(context);
        row.setKey(Settings.HIDDEN_SOURCES.key);
        String title = L10n.t("People, Pages and sites to hide");
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setDialogMessage(L10n.f("One per line, up to %1$d: a name as Facebook shows it (a person, Page or group), a "
                + "profile, Page or group ID, or a site like example.com, which also covers addresses like m.example.com. "
                + "Capital letters don't matter. A Facebook link works when it has the ID in it.",
                PostSources.MAX_RULES));
        row.setPositiveButtonText(L10n.t("Save"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        EditText field = row.getEditText();
        keepEditorInDialog(field, true);
        field.setMinLines(3);
        field.setHint(L10n.t("One name, ID or site per line"));
        row.setText(Settings.HIDDEN_SOURCES.savedValue());
        row.setOnPreferenceChangeListener((preference, typed) -> {
            String raw = typed == null ? "" : typed.toString();
            if (sourcesRefusal(raw) != null) return false;
            String clean = PostSources.clean(raw);
            if (clean.equals(raw)) return true;
            // Harmless normalization and duplicates use the filter's own spelling and identity.
            ((SourcesRow) preference).setText(clean);
            return false;
        });
        return row;
    }

    /** Counts and capacity only, never a name, id or site from the draft. */
    static String sourcesEditorLine(@Nullable String typed) {
        String why = sourcesRefusal(typed);
        if (why != null) return why;
        String clean = PostSources.clean(typed);
        int rules = PostSources.count(clean);
        int percent = (int) ((100L * PostWords.encodedBytes(clean) + PostSources.MAX_LIST_BYTES - 1)
                / PostSources.MAX_LIST_BYTES);
        return L10n.f("%1$d of %2$d people, Pages or sites. The list fills %3$d%% of its room.",
                rules, PostSources.MAX_RULES, percent);
    }

    /** Refuses lost rules while accepting blank lines, normalization and equivalent duplicates. */
    @Nullable
    static String sourcesRefusal(@Nullable String typed) {
        if (typed == null || PostSources.leftOut(typed) == 0) return null;
        String clean = PostSources.clean(typed);
        String[] kept = clean.isEmpty() ? new String[0] : clean.split("\n");
        Set<String> spellings = new HashSet<>();
        for (String line : kept) spellings.add(line.toLowerCase(Locale.ROOT));
        int number = 0;
        for (String line : typed.split("\n", -1)) {
            number++;
            String one = PostSources.clean(line);
            if (one.isEmpty()) {
                if (PostSources.leftOut(line) == 0) continue;
                return L10n.f("Line %1$d can't be saved. Check its length or use the profile or Page ID, then save again.", number);
            }
            if (spellings.contains(one.toLowerCase(Locale.ROOT))) continue;
            // Different spellings may be the same rule, such as an id and a Facebook profile link.
            // A two-rule list is below every capacity bound, so the filter decides identity here.
            boolean duplicate = false;
            for (String stored : kept) {
                if (PostSources.count(PostSources.clean(stored + "\n" + one)) == 1) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                return kept.length == PostSources.MAX_RULES
                        ? L10n.f("The list holds up to %1$d people, Pages or sites. Remove some, then save again.", PostSources.MAX_RULES)
                        : L10n.t("This list is too long. Shorten it, then save again.");
            }
        }
        return null;
    }

    /** What the people, Pages and sites row says: how many it holds. Counts only, never a name. */
    static String sourcesSummary(String stored) {
        int rules = PostSources.count(stored);
        if (rules == 0) return L10n.t("Nobody listed yet, so no post is hidden.");
        return L10n.quantity(rules, "%1$d person, Page or site.", "%1$d people, Pages or sites.", rules);
    }

    /**
     * What a word list's row says: how many phrases it holds, and for the hide list how many posts
     * it has hidden since Facebook started. Counts only, never a phrase.
     */
    static String wordsSummary(String stored, boolean hides) {
        int phrases = PostWords.count(stored);
        if (phrases == 0) {
            return hides ? L10n.t("No words yet, so no post is hidden.") : L10n.t("No words yet.");
        }
        String summary = L10n.quantity(phrases, "%1$d word or phrase.", "%1$d words or phrases.", phrases);
        int hidden = hides ? PostWords.hiddenSinceStart() : 0;
        if (hidden > 0) {
            summary += " " + L10n.quantity(hidden, "Hid %1$d post since Facebook started.",
                    "Hid %1$d posts since Facebook started.", hidden);
        }
        return summary;
    }

    /**
     * What a word list's dialog says under its explanation as the list is typed: how many phrases
     * it holds and how full the room the two lists share would be, or why it can't be saved.
     */
    static String wordsEditorLine(PostWords.Size size) {
        if (size.tooMany()) return wordsRefusal(size);
        String count = size.phrases == 0 ? L10n.t("No words yet.")
                : L10n.quantity(size.phrases, "%1$d word or phrase.", "%1$d words or phrases.", size.phrases);
        String why = wordsRefusal(size);
        return count + " " + (why != null ? why
                : L10n.f("Both lists together fill %1$d%% of the room they share.", size.percent()));
    }

    /**
     * What a word list's dialog says about its sample: what the lists as typed would do with a post
     * that says it, or how to use the field when it's [empty] or there's no result yet.
     */
    static String wordsPreviewLine(@Nullable PostWords.PreviewResult result, boolean empty) {
        if (result != null && result.verdict == PostWords.Preview.NOTHING_TO_HIDE) {
            return L10n.t("The hide list is empty, so no post would be hidden.");
        }
        if (result == null || empty) {
            return L10n.t("Type or paste a post's text to see what these lists would do with it. It isn't saved.");
        }
        String line;
        switch (result.verdict) {
            case HIDDEN:
                line = L10n.t("A post with this text would be hidden.");
                break;
            case KEPT:
                line = L10n.t("A post with this text would stay, because the keep list matches it.");
                break;
            case TOO_SLOW:
                line = L10n.t("A post with this text would stay, because the patterns took too long on it.");
                break;
            default:
                line = L10n.t("A post with this text would stay. Nothing on either list matches it.");
        }
        if (result.cut) {
            line += " " + L10n.f("Only the first %1$d characters were checked.", PostWords.PREVIEW_MAX_CODE_POINTS);
        }
        return line;
    }

    /** What the topic pack list calls [pack]. */
    static String packLabel(TopicPacks.Pack pack) {
        switch (pack) {
            case POLITICS:
                return L10n.t("Politics");
            case ELECTIONS:
                return L10n.t("Elections");
            case CRYPTO:
                return L10n.t("Crypto");
            case SPORTS:
                return L10n.t("Sports");
            case CELEBRITY_GOSSIP:
                return L10n.t("Celebrity gossip");
            case WEIGHT_LOSS_ADS:
                return L10n.t("Weight loss ads");
            default:
                return L10n.t("Giveaways and engagement bait");
        }
    }

    /** What the toast says after a pack was added: how many words went in, and why any didn't. */
    static String packResult(TopicPacks.Pack pack, TopicPacks.Result result) {
        String label = packLabel(pack);
        String line;
        if (result.added > 0) {
            line = L10n.quantity(result.added, "Added %1$d word from %2$s.", "Added %1$d words from %2$s.",
                    result.added, label);
            if (result.duplicates > 0) {
                line += " " + L10n.quantity(result.duplicates, "%1$d was already in the list.",
                        "%1$d were already in the list.", result.duplicates);
            }
            if (result.full) line += " " + L10n.t("The list is full, so the rest weren't added.");
        } else if (result.full) {
            line = L10n.t("The list is full, so nothing was added.");
        } else {
            line = L10n.f("Every word from %1$s is already in the list.", label);
        }
        return line + " " + L10n.t("Tap Save to keep the list.");
    }

    /**
     * The word lists' second paragraph: a line between slashes is a pattern, and how many a list
     * holds. Both dialogs end with it.
     */
    static String patternHelp() {
        return L10n.f("A line between slashes, like /gr[ae]y/, is a pattern that can match several spellings (a regular "
                + "expression). A list holds up to %1$d, each up to %2$d characters.", PostWords.MAX_PATTERNS, PostWords.MAX_PATTERN_LENGTH);
    }

    /** Why a typed list can't be saved, the same in its dialog and when Save is tapped, or null when it can be. */
    @Nullable
    static String wordsRefusal(PostWords.Size size) {
        if (size.tooMany()) {
            return L10n.f("A list holds up to %1$d phrases, and this one has more. Remove some, then save again.",
                    PostWords.MAX_PHRASES);
        }
        if (size.badLine > 0) {
            return L10n.f("Line %1$d isn't a pattern Hushfacebook can read. Fix it or remove it, then save again.",
                    size.badLine);
        }
        if (size.tooManyPatterns()) {
            return L10n.f("A list holds up to %1$d patterns, and this one has more. Remove some, then save again.",
                    PostWords.MAX_PATTERNS);
        }
        if (size.fits()) return null;
        return L10n.f("Both lists together would fill %1$d%% of the room they share. Remove or shorten some "
                + "phrases, then save again.", size.percent());
    }

    static Preference mark(Preference row, String icon) {
        ScreenColors colors = ScreenColors.current();
        row.setIcon(SettingsIcons.icon(row.getContext(), icon, colors.heading));
        return row;
    }

    static Preference info(Context context, String title, String summary) {
        Preference preference = new Row(context);
        preference.setTitle(title);
        preference.setSummary(summary);
        preference.setSelectable(false);
        preference.setPersistent(false);
        return preference;
    }

    /**
     * Lets a row's title and summary wrap to as many lines as they need. Android draws a row's
     * title on one line and cuts its summary at ten, and at 200% text size the paused card, the
     * Pause row and the list of what Pause can't reach ran past ten lines and lost their ends.
     */
    static void showAllText(View row) {
        TextView title = row.findViewById(android.R.id.title);
        if (title != null) {
            title.setSingleLine(false);
            title.setMaxLines(Integer.MAX_VALUE);
        }
        TextView summary = row.findViewById(android.R.id.summary);
        if (summary != null) summary.setMaxLines(Integer.MAX_VALUE);
    }

    /** Keeps every text editor and its actions together, including with a landscape keyboard. */
    static void keepEditorInDialog(EditText field, boolean multiline) {
        field.setSingleLine(!multiline);
        if (multiline) field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        // The landscape extracted editor replaces the dialog and hides its actions.
        field.setImeOptions(field.getImeOptions() | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    }

    /**
     * An edit dialog shrinks to fit above the keyboard instead of going under it. Android's own
     * EditTextPreference only asks for the keyboard, so at a large font size a long message pushed
     * the dialog's Save and Cancel behind the keyboard, where nobody could reach them. The dialog's
     * keyboard state is kept; only how it adjusts changes.
     */
    static void fitAboveKeyboard(Dialog dialog) {
        Window window = dialog == null ? null : dialog.getWindow();
        if (window == null) return;
        int mode = window.getAttributes().softInputMode;
        window.setSoftInputMode((mode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    @Override
    protected CharSequence initializationErrorTitle(@Nullable Context context) {
        return L10n.t(context, "Hushfacebook settings couldn't open");
    }
}
