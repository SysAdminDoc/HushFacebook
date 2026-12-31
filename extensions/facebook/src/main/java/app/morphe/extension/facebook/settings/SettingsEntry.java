/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.Application;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PatternMatcher;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart;
import app.morphe.extension.facebook.ads.AudienceNetwork;
import app.morphe.extension.facebook.chats.ShareToChats;
import app.morphe.extension.facebook.comments.CommentSearch;
import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.download.ClipboardLink;
import app.morphe.extension.facebook.download.FeedPhotoCopy;
import app.morphe.extension.facebook.download.SaveLeftovers;
import app.morphe.extension.facebook.download.SavedFileActions;
import app.morphe.extension.facebook.feed.HomeBack;
import app.morphe.extension.facebook.feed.LinkedPost;
import app.morphe.extension.facebook.feed.ReturnRefresh;
import app.morphe.extension.facebook.media.FeedSound;
import app.morphe.extension.facebook.media.ResumePlayback;
import app.morphe.extension.facebook.menu.MenuLayoutDump;
import app.morphe.extension.facebook.media.TapToPlay;
import app.morphe.extension.facebook.media.VideoBuffer;
import app.morphe.extension.facebook.media.WatchedThumbs;
import app.morphe.extension.facebook.misc.AppIcon;
import app.morphe.extension.facebook.misc.AppIcons;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.BlockedListPictures;
import app.morphe.extension.facebook.misc.CloseWhenLeft;
import app.morphe.extension.facebook.misc.GmsCore;
import app.morphe.extension.facebook.misc.IconDensity;
import app.morphe.extension.facebook.misc.OpeningPause;
import app.morphe.extension.facebook.misc.RefreshRate;
import app.morphe.extension.facebook.misc.ScreenTransitions;
import app.morphe.extension.facebook.misc.TextSize;
import app.morphe.extension.facebook.misc.ViewerAccount;
import app.morphe.extension.facebook.navigation.CenteredFeed;
import app.morphe.extension.facebook.navigation.FacebookTabs;
import app.morphe.extension.facebook.navigation.GroupTabBar;
import app.morphe.extension.facebook.navigation.HiddenStatusBar;
import app.morphe.extension.facebook.navigation.MarketplaceFilterButton;
import app.morphe.extension.facebook.navigation.ReelsTab;
import app.morphe.extension.facebook.navigation.ReelsTabBarHidden;
import app.morphe.extension.facebook.navigation.TabSlide;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.notifications.PushDiagnostics;
import app.morphe.extension.facebook.profile.OldPostsCleanup;
import app.morphe.extension.facebook.reels.BurnInGuard;
import app.morphe.extension.facebook.reels.FeedVideoAlone;
import app.morphe.extension.facebook.reels.GrayReels;
import app.morphe.extension.facebook.reels.LandscapeFill;
import app.morphe.extension.facebook.reels.SavedChain;
import app.morphe.extension.facebook.reels.SpeakerSpot;
import app.morphe.extension.facebook.reels.ViewerTopBar;
import app.morphe.extension.facebook.stories.StorySeenButton;
import app.morphe.extension.facebook.stories.StoryTaps;
import app.morphe.extension.facebook.stories.SuggestedStories;
import app.morphe.extension.facebook.theme.AccentResources;
import app.morphe.extension.facebook.theme.AmoledResources;
import app.morphe.extension.facebook.theme.MaterialYouSwitch;
import app.morphe.extension.facebook.theme.MaterialYouTheme;

/**
 * How the Hushfacebook screen is reached.
 *
 * <p>Inside Facebook, a long press on the Facebook logo at the top of the home feed opens it over
 * that screen (see {@link #setLogoTouchListener}).
 *
 * <p>From the home screen, a long-press shortcut on Facebook's launcher icon opens Facebook's
 * launcher entry with {@link #EXTRA_OPEN_SETTINGS}. Every Facebook activity reports its intent
 * here from {@code onCreate} and {@code onNewIntent}, and the next Facebook activity to resume
 * shows the screen as a full screen dialog. Nothing is added to Facebook's manifest, so no resource
 * has to be rebuilt to get here. The shortcut is kept first among Facebook's own, because a
 * launcher shows only the first few, and some launchers have no shortcut menu at all (#2). Its
 * switch ({@link Settings#SETTINGS_SHORTCUT}) takes it out of that menu for someone who opens the
 * screen from Facebook's Menu instead. The logo's long press and the Menu row have switches too, and
 * the last of the three still on can't be turned off, so there is always a way in (#146).
 */
@SuppressWarnings("unused")
public final class SettingsEntry {
    public static final String EXTRA_OPEN_SETTINGS = "app.morphe.extension.facebook.OPEN_SETTINGS";
    /** With {@link #EXTRA_OPEN_SETTINGS}: the key of the setting whose row the screen opens at. */
    public static final String EXTRA_SHOW_SETTING = "app.morphe.extension.facebook.SHOW_SETTING";
    static final String SHORTCUT_ID = "hushfacebook_settings";
    private static final String DIALOG_TAG = "hushfacebook_settings";

    /** A request older than this is dropped rather than opened over some later screen. */
    private static final long REQUEST_LIFETIME_MS = 30_000;

    private static volatile boolean openPending;
    private static volatile long requestedAt;
    /** The setting the pending request opens at, or null for the overview. */
    private static volatile String requestedSetting;
    /** The setting the screen that's up was taken to, for opening it again over the next activity. */
    private static volatile String shownSetting;
    /**
     * The page the next open lands on, or null for the first page. Set by a restart from the
     * restart row, kept while the screen is opened again over a later activity, and dropped
     * once the person closes it or asks for it another way.
     */
    private static volatile String requestedPage;
    private static volatile boolean callbacksRegistered;
    /** The activity the screen was last shown over, while the person hasn't closed it. */
    private static WeakReference<Activity> host;
    private static final Map<Activity, WeakReference<SettingsDialog>> opening = new WeakHashMap<>();
    private static volatile boolean closedByUser;
    /** A look at whether the screen is showing failed once, and said so. */
    private static boolean showingLookFailed;
    /** The long label last pushed, or found already on the shortcut, in this process. */
    private static volatile String publishedLabel;
    /** How long after a launcher change the shortcuts go back, so Android has disabled the old ones first. */
    static final long LAUNCHER_CHANGE_DELAY_MS = 2_000;
    private static volatile Context watchingLauncherFor;
    /** A check of the shortcut's place is waiting for the background thread. */
    private static final AtomicBoolean keepFirstQueued = new AtomicBoolean();
    /** The application the main process's start ran for, so the main screen runs it only when it didn't. */
    private static volatile WeakReference<Application> mainStart;
    /** Facebook's start reached {@link #onApplicationCreate} in this process, for the line a late start logs. */
    private static volatile boolean applicationStartSeen;
    /** Says the tab bar patch is in the build, or with null, asks SettingsStatus again. */
    static volatile Boolean tabBarInBuildForTests;

    private SettingsEntry() {
    }

    /**
     * Injected before each return of the application's {@code onCreate}, after Facebook's own
     * startup. Watches every Facebook activity, so a pending open lands on whichever one resumes next:
     * signed out, the launcher hands straight over to the login screen. With Material You in the
     * build, each activity's dark window background takes the palette from here on, and with Accent
     * color each activity's resources take the accent's colour table. Also where the release
     * check, when it's on, asks at most once a day, on a worker, and where what a save cut short
     * by Android left behind is removed, on a worker too. Every process starts private push
     * observations and takes the In-app proxy ({@link InAppProxy}). Other processes also start Lock Facebook's watch ({@link AppLock#watch}). The
     * report's network count starts here too ({@link NetworkUsage}), and any Audience Network
     * component that's on goes back off ({@link AudienceNetwork#keepOff}). A start that the settings
     * screen's restart row asked for opens the screen again, on the page it was on.
     */
    public static void onApplicationCreate(Context context) {
        applicationStartSeen = true;
        try {
            PushDiagnostics.initialize(context);
            if (!Utils.isMainProcess()) {
                // Instant Games, the Audience Network ads and Facebook's crash screen have
                // processes of their own. Only the lock watches their screens, and their
                // connections take the In-app proxy too.
                InAppProxy.start(context);
                AppLock.watch(context);
                return;
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Settings entry: could not start push observations", ex);
        }
        startMainProcess(context);
    }

    /**
     * The main process's part of the start, after the push observations. Facebook's main screen runs
     * it too, when it opens in an application this never ran for (#706, {@link #onActivityCreate}).
     */
    static void startMainProcess(Context context) {
        Application application = context instanceof Application ? (Application) context
                : context.getApplicationContext() instanceof Application ? (Application) context.getApplicationContext() : null;
        mainStart = new WeakReference<>(application);
        try {
            // First, so a settings file an audit pushed is saved before anything below reads it.
            AuditMode.onApplicationCreate(context);
            InAppProxy.start(context);
            NetworkUsage.start(context);
            if (context instanceof Application && !callbacksRegistered) {
                ((Application) context).registerActivityLifecycleCallbacks(new OpenWhenResumed());
                callbacksRegistered = true;
            }
            // After the entry's, so on a resume the cover goes on last, over anything they opened.
            // Whether Facebook is locked is settled before a settings request is judged, since that
            // waits for a post, and covering() holds it back. A window Facebook opens later lands
            // above the cover, which then goes back on top (AppLock.Cover).
            AppLock.watch(context);
            // Close Facebook when you leave it (#202): when the last screen goes to the background.
            CloseWhenLeft.watch(context);
            // Hide pictures on the Blocked list (#361): when the Blocking page comes to the front.
            BlockedListPictures.watch(context);
            // The opening pause, after the lock's, so on a resume it knows whether the lock covers.
            OpeningPause.watch(context);
            // Take breaks (#248), after both, so a break waits for their covers.
            BreakTimer.watch(context);
            ReturnRefresh.register(context);
            // The Back that closes comments over the feed, told apart by the focus coming back (#378).
            if (SettingsStatus.returnRefresh()) HomeBack.watch(context);
            // Keep feed videos muted: a sound left on goes off again when Facebook comes back (#465).
            if (SettingsStatus.keepFeedVideosMuted()) FeedSound.watch(context);
            // The speaker over a paused video, lined up with its buttons (#665, #594), once the patch is in.
            SpeakerSpot.watch(context);
            // Video buffer: a paused video still loading rests while no Facebook screen is started (#548).
            if (SettingsStatus.videoBuffer()) VideoBuffer.watch(context);
            // Hide the video comment box: the seek bar goes down only in the Shorts viewer's screen (#552).
            if (SettingsStatus.commentSheetOptions()) CommentSheetOptions.watch(context);
            watchLauncherChanges(context);
            // Pick the app icon (#467): the picked icon goes on when Facebook goes to the background.
            if (SettingsStatus.appIcon()) AppIcon.install(context);
            TextSize.application(context);
            // Only with the theme in the build and switched on, so its class and palette aren't loaded otherwise.
            if (MaterialYouSwitch.on()) MaterialYouTheme.watchWindows(context);
            // Accent color's route five, for the colours views inflated from XML read themselves, and
            // with Material You switched off, its colours put back in each activity's (D#527).
            if (SettingsStatus.accentColor() || MaterialYouSwitch.off()) AccentResources.watchActivities(context);
            // AMOLED's Background color row, for the colours views inflated from XML read themselves (#214).
            if (SettingsStatus.amoledTheme()) AmoledResources.watchActivities(context);
            // See-through bars, a switch of the tab bar patch: each main screen as it resumes. Asked
            // of SettingsStatus like the lines above, since PatchFamily is a big enum every start
            // would load and set up just for this (#728).
            Boolean tabBarForced = tabBarInBuildForTests;
            if (tabBarForced != null ? tabBarForced : SettingsStatus.bottomTabBar()) {
                TranslucentBars.watch(context);
                HiddenStatusBar.watch(context);
                // Center the feed on big screens (#531): each main screen's lists as it lays out, and
                // Tablet layout's pages moved clear of its tab rail.
                CenteredFeed.watch(context);
                // Keep the tab bar in groups (#503): each group's page as it comes to the front.
                GroupTabBar.watch(context);
            }
            // Open feed videos on their own, a Clean up Reels switch: which screen is in front.
            // And the top bar of the full-screen player, another (#311): looked through after each layout.
            // And Burn-in guard (#288): the activity in front, for a video filling the screen.
            // And Show Reels in gray: the same screen, grayed while it shows, when Turn off HDR
            // brightness can move its video into the window (its row shows only then too).
            // And Play saved videos in a row (#404): the viewer a saved card opened, and Saved coming back.
            // Saved has its own reaction preview even on builds without Clean up Reels.
            if (SettingsStatus.reelDeclutter() || SettingsStatus.postPrompts()) SavedChain.watch(context);
            if (SettingsStatus.reelDeclutter()) {
                FeedVideoAlone.watch(context);
                ViewerTopBar.watch(context);
                // And Fill the screen with reels for a landscape video opened full screen (#466).
                LandscapeFill.watch(context);
                BurnInGuard.install(context);
                if (SettingsStatus.turnOffHdrBrightness()) GrayReels.install(context);
            }
            // An Audience Network component an earlier install turned on goes back off (#168).
            if (SettingsStatus.audienceNetwork()) AudienceNetwork.keepOff(context);
            // Delete old posts on a schedule (#635): the screens started, so a run waits for Facebook in front.
            if (SettingsStatus.deleteOwnPosts()) OldPostsCleanup.watch(context);
            // Last, so nothing above waits on it. The open itself waits for the first screen to resume.
            // A settings restart starts like a tap on the icon, and opens without the opening pause.
            if (ReopenSettingsAfterRestart.reopenIfPending(SettingsEntry::reopenOn)) OpeningPause.restarted();
        } catch (Throwable ex) {
            // Throwable, as in every hook: an Error here, from a class that fails to load or set
            // itself up, would end Facebook at every start, paused or not.
            Logger.printException(() -> "Settings entry: could not watch activities", ex);
        }
        ReleaseCheck.onFacebookStart();
        StartsOffNote.onFacebookStart(context);
        IconDensity.onFacebookStart(context);
        // A push registration from a MicroG the phone no longer has is dropped, so Facebook asks for a new one.
        if (SettingsStatus.gmsCore()) GmsCore.onFacebookStart(context);
        SaveLeftovers.sweepAfterStart(context);
        ResumePlayback.onFacebookStart();
        BackupFile.onFacebookStart();
        publishShortcut(context);
    }

    /**
     * Checks the launcher shortcut on a background thread. First, with Hide the Reels tab on, a Reels
     * shortcut Facebook published before goes. Package-visible for tests.
     */
    static void publishShortcut(Context context) {
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Utils.runOnBackgroundThread(() -> {
            ReelsTab.removePublished(app);
            publishShortcutNow(app);
            SavedShortcut.refreshNow(app);
            WatchHistoryShortcut.refreshNow(app);
            LikesShortcut.refreshNow(app);
            StoriesShortcut.refreshNow(app);
            FreeStuffShortcut.refreshNow(app);
        });
    }

    /**
     * Picking an app icon turns Facebook's launcher entry off and the icon's alias on, and Android
     * then disables every dynamic shortcut tied to the entry that went off, ours included. Facebook
     * keeps running, so they stayed gone until its next cold start (#119). Android announces the
     * change to Facebook itself with PACKAGE_CHANGED, so a moment after one that names the launcher
     * entry or an icon alias, the shortcuts are published again on the entry that's on now.
     */
    static void watchLauncherChanges(Context context) {
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        if (watchingLauncherFor == app) return;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ignored, Intent intent) {
                try {
                    if (!namesLauncher(app.getPackageName(), intent)) return;
                    Logger.printInfo(() -> "Settings entry: Facebook's launcher entry changed, publishing the shortcuts again");
                    Utils.runOnMainThreadDelayed(() -> publishShortcut(app), LAUNCHER_CHANGE_DELAY_MS);
                } catch (Throwable failure) {
                    Logger.printException(() -> "Settings entry: could not follow a launcher change", failure);
                }
            }
        };
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_CHANGED);
            filter.addDataScheme("package");
            filter.addDataSchemeSpecificPart(app.getPackageName(), PatternMatcher.PATTERN_LITERAL);
            // The system sends it, so a receiver other apps can't reach still gets it.
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(receiver, filter);
            }
            watchingLauncherFor = app;
        } catch (Throwable failure) {
            Logger.printException(() -> "Settings entry: could not watch for launcher changes", failure);
        }
    }

    /**
     * Whether [intent] is a PACKAGE_CHANGED for [packageName] naming its launcher entry, one of the
     * icon aliases, or the whole package. Package-visible for tests.
     */
    static boolean namesLauncher(String packageName, @Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_PACKAGE_CHANGED.equals(intent.getAction())) return false;
        Uri data = intent.getData();
        if (data == null || !packageName.equals(data.getSchemeSpecificPart())) return false;
        String[] changed = intent.getStringArrayExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST);
        if (changed == null) return false;
        for (String name : changed) {
            if (packageName.equals(name) || AppIcons.LAUNCHER.equals(name)
                    || (name != null && name.startsWith(AppIcons.LAUNCHER + "."))) return true;
        }
        return false;
    }

    /**
     * Labels the shortcut again once Facebook has set its own language. That happens after the
     * application starts, so a label published then is in the phone's language, and it stayed
     * that way next to a screen in Facebook's. A string compare while the label still matches.
     */
    static void relabelIfStale(Context context) {
        try {
            if (!L10n.t(context, "Hushfacebook settings").equals(publishedLabel)) publishShortcut(context);
        } catch (Exception ex) {
            Logger.printException(() -> "Settings entry: could not check the shortcut's label", ex);
        }
    }

    /**
     * Publishes the launcher shortcut, labels it again when Facebook's language has changed, or
     * puts it back in front when Facebook's own went ahead of it, on the thread it's called on.
     * Package-visible for tests.
     */
    static void publishShortcutNow(Context app) {
        try {
            // Nothing to go by until the settings are read: the shortcut stays as the last start left it.
            if (!Utils.settingsReady()) return;
            ShortcutManager manager = app.getSystemService(ShortcutManager.class);
            if (manager == null) return;
            String longLabel = L10n.t(app, "Hushfacebook settings");
            // Set before the attempt, so a shortcut that can't be pushed isn't tried on every screen.
            publishedLabel = longLabel;
            if (!Settings.SETTINGS_SHORTCUT.get()) {
                removeShortcut(manager);
                return;
            }
            ShortcutInfo existing = ours(manager);
            Intent open = openIntent(app);
            // One labelled in another language, behind Facebook's, or naming a launcher entry an
            // icon change has turned off (#119), is pushed again below.
            if (existing != null && existing.getRank() == 0
                    && longLabel.contentEquals(existing.getLongLabel())
                    && existing.getIntent() != null
                    && open.getComponent().equals(existing.getIntent().getComponent())) return;
            // Evicts the lowest-ranked dynamic shortcut when Facebook's own fill the limit.
            push(manager, shortcut(app, longLabel, open));
            Logger.printInfo(() -> "Settings entry: launcher shortcut published");
        } catch (Exception ex) {
            Logger.printException(() -> "Settings entry: could not publish the shortcut", ex);
        }
    }

    /**
     * Puts the shortcut back in front of Facebook's own, keeping the label it has, or publishes it
     * when Facebook's call removed it. The label is kept because the process Facebook pushes from
     * may not have Facebook's language yet, and the next screen relabels it anyway. Package-visible
     * for tests.
     */
    static void keepFirstNow(Context app) {
        try {
            if (!Utils.settingsReady()) return;
            ShortcutManager manager = app.getSystemService(ShortcutManager.class);
            if (manager == null) return;
            // Switched off, Facebook's calls neither bring it back nor rank it.
            if (!Settings.SETTINGS_SHORTCUT.get()) {
                removeShortcut(manager);
                return;
            }
            ShortcutInfo existing = ours(manager);
            if (existing == null) {
                publishShortcutNow(app);
                return;
            }
            final int rank = existing.getRank();
            if (rank == 0) return;
            CharSequence label = existing.getLongLabel();
            push(manager, shortcut(app, label != null ? label : L10n.t(app, "Hushfacebook settings"), openIntent(app)));
            Logger.printInfo(() -> "Settings entry: launcher shortcut moved back in front from rank " + rank);
        } catch (Exception ex) {
            Logger.printException(() -> "Settings entry: could not put the shortcut back in front", ex);
        }
    }

    /**
     * The settings shortcut switch changed: off takes the shortcut out of the launcher's menu now,
     * on puts it back in front, both on a background thread. Facebook's own shortcuts stay.
     */
    static void shortcutSwitchChanged(Context context) {
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Utils.runOnBackgroundThread(() -> publishShortcutNow(app));
    }

    /** Takes the Hushfacebook shortcut out of the launcher's menu, if it's there. */
    private static void removeShortcut(ShortcutManager manager) {
        if (ours(manager) == null) return;
        manager.removeDynamicShortcuts(java.util.Collections.singletonList(SHORTCUT_ID));
        Logger.printInfo(() -> "Settings entry: launcher shortcut removed, its switch is off");
    }

    /** The Hushfacebook shortcut among the dynamic ones, or null. */
    private static ShortcutInfo ours(ShortcutManager manager) {
        for (ShortcutInfo existing : manager.getDynamicShortcuts()) {
            if (SHORTCUT_ID.equals(existing.getId())) return existing;
        }
        return null;
    }

    /**
     * What the launcher shortcut sends: Facebook's launcher entry, asked to show the screen. The
     * entry that's on now, which is the picked icon's after an icon change ({@link AppIcons#launcher}).
     */
    private static Intent openIntent(Context app) {
        return new Intent(Intent.ACTION_VIEW)
                .setComponent(AppIcons.launcher(app))
                .putExtra(EXTRA_OPEN_SETTINGS, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** The same, opening the screen at [key]'s row, for a notification's button. */
    public static Intent settingIntent(Context app, String key) {
        return openIntent(app).putExtra(EXTRA_SHOW_SETTING, key);
    }

    /** The setting the request that opened the screen asked for, once, or null. */
    @Nullable
    static String takeRequestedSetting() {
        String key = requestedSetting;
        requestedSetting = null;
        if (key != null) shownSetting = key;
        return key;
    }

    private static ShortcutInfo shortcut(Context app, CharSequence longLabel, Intent intent) {
        return new ShortcutInfo.Builder(app, SHORTCUT_ID)
                .setShortLabel("Hushfacebook")
                .setLongLabel(longLabel)
                .setIcon(Icon.createWithAdaptiveBitmap(shortcutIcon()))
                .setIntent(intent)
                // The platform puts the newest push first among equal ranks.
                .setRank(0)
                .build();
    }

    /**
     * Pushes [shortcut] in front. Android 9 and 10 have no push, so there it's added, or updated
     * when it's already there, after the last-ranked dynamic shortcut makes room at the limit.
     */
    static void push(ShortcutManager manager, ShortcutInfo shortcut) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.pushDynamicShortcut(shortcut);
            return;
        }
        List<ShortcutInfo> dynamic = manager.getDynamicShortcuts();
        ShortcutInfo last = null;
        for (ShortcutInfo info : dynamic) {
            if (info.getId().equals(shortcut.getId())) {
                last = null;
                break;
            }
            if (last == null || info.getRank() > last.getRank()) last = info;
        }
        if (last != null && dynamic.size() >= manager.getMaxShortcutCountPerActivity()) {
            manager.removeDynamicShortcuts(Collections.singletonList(last.getId()));
        }
        manager.addDynamicShortcuts(Collections.singletonList(shortcut));
    }

    // Facebook's own calls that change its dynamic shortcuts come here instead: the patch sends each
    // ShortcutManager call of these names to the method of the same name here, the manager first.
    // Facebook pushes its Notifications, Friends and Reels shortcuts, and one per Messenger chat it
    // notifies about, each at rank 0, and the platform puts the newest push first. So the
    // Hushfacebook shortcut sank to the end of the list, where a launcher showing three or four,
    // or two beside a notification, cut it off (#2). Facebook's call runs as it did, with the same
    // answer and the same exceptions, and then the Hushfacebook shortcut goes back in front. With
    // Hide the Reels tab on, Facebook's Reels shortcut is left out of each call first (ReelsTab).

    public static void pushDynamicShortcut(ShortcutManager manager, ShortcutInfo shortcut) {
        if (!ReelsTab.dropsShortcut(manager, shortcut)) push(manager, shortcut);
        keepFirst();
    }

    public static boolean addDynamicShortcuts(ShortcutManager manager, List<ShortcutInfo> shortcuts) {
        boolean added = manager.addDynamicShortcuts(ReelsTab.withoutShortcut(manager, shortcuts));
        keepFirst();
        return added;
    }

    /** Replaces every dynamic shortcut, the Hushfacebook one too, which is published again after. */
    public static boolean setDynamicShortcuts(ShortcutManager manager, List<ShortcutInfo> shortcuts) {
        boolean set = manager.setDynamicShortcuts(ReelsTab.withoutShortcut(manager, shortcuts));
        keepFirst();
        return set;
    }

    public static boolean updateShortcuts(ShortcutManager manager, List<ShortcutInfo> shortcuts) {
        boolean updated = manager.updateShortcuts(ReelsTab.withoutShortcut(manager, shortcuts));
        keepFirst();
        return updated;
    }

    public static void removeAllDynamicShortcuts(ShortcutManager manager) {
        manager.removeAllDynamicShortcuts();
        keepFirst();
    }

    /**
     * Checks the shortcut on a background thread, once however many of Facebook's calls ask. The
     * flag drops as the check starts, so a call that lands during it asks for another.
     */
    private static void keepFirst() {
        try {
            Context context = Utils.getContext();
            if (context == null || !keepFirstQueued.compareAndSet(false, true)) return;
            final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            boolean queued = Utils.runOnBackgroundThread(() -> {
                keepFirstQueued.set(false);
                keepFirstNow(app);
                SavedShortcut.refreshNow(app);
                WatchHistoryShortcut.refreshNow(app);
                LikesShortcut.refreshNow(app);
                StoriesShortcut.refreshNow(app);
                FreeStuffShortcut.refreshNow(app);
            });
            if (!queued) keepFirstQueued.set(false);
        } catch (Throwable t) {
            keepFirstQueued.set(false);
            Logger.printException(() -> "Settings entry: could not check the shortcut after Facebook's", t);
        }
    }

    /** Injected at the start of every Facebook activity's {@code onCreate}. */
    public static void onActivityCreate(Activity activity) {
        HushfacebookPause.keepCrashMarkOnTop();
        MenuLayoutDump.screenCreated(activity);
        try {
            // Before the intent is read, so a settings request it carries finds the watch that opens it.
            startIfMissed(activity);
        } catch (Throwable ex) {
            Logger.printException(() -> "Settings entry: could not start from the main screen", ex);
        }
        try {
            SavedFileActions.receive(activity.getIntent());
            AuditMode.noteIntent(activity, activity.getIntent());
            noteIntent(activity, activity.getIntent());
        } catch (Throwable ex) {
            Logger.printException(() -> "Settings entry: onActivityCreate failure", ex);
        }
    }

    /**
     * Runs the main process's start from Facebook's main screen when the application's start never
     * ran it for this application. On one phone (#706) a start left the network count, the push
     * records and every screen watch off, the tab bar's among them, so the rounded bar, See-through
     * bars and the Home feed picture never came. The line logged says how the start missed, for the
     * next report.
     */
    private static void startIfMissed(Activity activity) {
        if (!Utils.settingsReady() || !isMainScreen(activity.getClass())) return;
        Application application = activity.getApplication();
        if (application == null) return;
        WeakReference<Application> ran = mainStart;
        if (ran != null && ran.get() == application) return;
        boolean seen = applicationStartSeen;
        boolean main = Utils.isMainProcess();
        String declared = application.getApplicationInfo().processName;
        String running = Application.getProcessName();
        Logger.printInfo(() -> "Settings entry: the main screen opened before the main process's start ran"
                + " (Facebook's start " + (seen ? "reached" : "never reached") + " Hushfacebook, main process "
                + main + ", process " + running + ", declared " + declared + "), so it runs now");
        if (!seen) PushDiagnostics.initialize(application);
        startMainProcess(application);
    }

    /** Whether [type] is Facebook's main screen, or a screen built on it. */
    private static boolean isMainScreen(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            if (FacebookTabs.MAIN_TAB_ACTIVITY.equals(at.getName())) return true;
        }
        return false;
    }

    /** Injected at the start of every Facebook activity's {@code onNewIntent}. */
    public static void onNewIntent(Activity activity, Intent intent) {
        try {
            SavedFileActions.receive(intent);
            AuditMode.noteIntent(activity, intent);
            noteIntent(activity, intent);
            OpeningPause.newIntent(intent);
        } catch (Throwable ex) {
            Logger.printException(() -> "Settings entry: onNewIntent failure", ex);
        }
    }

    /**
     * Facebook's call that gives the Facebook logo at the top of the home feed its touch listener
     * comes here instead. The patch sends the one right after the logo gets its tap, in the method
     * that builds the logo, with the same registers.
     *
     * <p>Facebook passes no listener for a plain logo, and the logo gets one that opens this
     * screen on a long press. When Facebook passes its own, Facebook reads the logo's gestures
     * itself (its World Cup mode takes a double tap there, and a long press that opens its game),
     * so its listener goes on as it was and the long press stays Facebook's.
     *
     * <p>The logo press has a switch ({@link Settings#SETTINGS_LOGO_PRESS}) that a pause leaves as it
     * is, since this is a way back to the switch that resumes Hushfacebook. The listener reads it on
     * every touch, and off, every touch is Facebook's. Anything that goes wrong leaves the logo with
     * Facebook's listener.
     */
    public static void setLogoTouchListener(View logo, View.OnTouchListener facebooks) {
        HookStatus.screenForm(FamilyNames.SCREEN_TOP_BAR_LOGO, facebooks == null ? LOGO_PICTURE : LOGO_OWN_PRESS);
        View.OnTouchListener listener = facebooks;
        if (facebooks == null) {
            try {
                listener = new LogoPress();
                Logger.printInfo(() -> "Settings entry: a long press on the Facebook logo opens the settings");
            } catch (Throwable failure) {
                Logger.printException(() -> "Settings entry: could not watch the Facebook logo", failure);
            }
        } else {
            Logger.printInfo(() -> "Settings entry: Facebook reads the logo's long press itself here, so it stays Facebook's");
        }
        // Facebook's own call, with Facebook's listener or the one above.
        logo.setOnTouchListener(listener);
    }

    /**
     * Facebook's call that hides the Facebook logo from accessibility, on the path of the logo's
     * builder that gives the logo no tap, comes here instead (#12). 583 takes that path when none of
     * its ways to read the logo's tap is on, as in Arabic, and jumps past the tap, the touch listener
     * that {@link #setLogoTouchListener} stands in for and the description, so the logo stays
     * disabled with nothing listening and the long press never opened the settings.
     *
     * <p>After Facebook's own call, the logo is enabled, since a disabled view never hands a touch
     * to its listener, and gets a press that takes the whole touch while the switch is on, since a
     * logo with no tap wouldn't hear the rest of it otherwise. A tap there did nothing before, and
     * still does nothing. Off, every touch goes past the logo as it did.
     */
    public static void setLogoWithoutTap(View logo, int importance) {
        // Facebook's own call.
        logo.setImportantForAccessibility(importance);
        HookStatus.screenForm(FamilyNames.SCREEN_TOP_BAR_LOGO, LOGO_NO_TAP);
        try {
            logo.setEnabled(true);
            logo.setOnTouchListener(new LogoPress(true));
            Logger.printInfo(() -> "Settings entry: Facebook gave the logo no tap here, so a long press on it opens the settings");
        } catch (Throwable failure) {
            Logger.printException(() -> "Settings entry: could not watch the Facebook logo, which has no tap here", failure);
        }
    }

    /**
     * The patch hands each new bar across the top of Facebook's tabs here as its constructor ends
     * (#374). Notifications, Friends, Marketplace and the other tabs show a menu button and their
     * title in it, with no Facebook logo, so a long press on the title opens the settings too.
     *
     * <p>A touch listener on the bar only hears touches none of its buttons took, so the buttons
     * keep their taps and the feed's logo keeps its own press. The same switch as the logo's
     * decides, read on every touch. Anything that goes wrong leaves the bar as Facebook built it.
     */
    public static void watchTitleBar(View bar) {
        // A bar with no logo built over it yet: unknown until one is, or until its name is touched.
        HookStatus.screenForm(FamilyNames.SCREEN_TOP_BAR_LOGO, null);
        try {
            bar.setOnTouchListener(new LogoPress(false, true));
            Logger.printInfo(() -> "Settings entry: a long press on a tab's title bar opens the settings");
        } catch (Throwable failure) {
            Logger.printException(() -> "Settings entry: could not watch a title bar", failure);
        }
    }

    /** The words the report's SCREEN FORMS SEEN gives each top bar logo (#691). */
    static final String LOGO_PICTURE = "picture";
    static final String LOGO_OWN_PRESS = "picture with its own press";
    static final String LOGO_NO_TAP = "picture without a tap";
    static final String LOGO_LETTERS = "letters";

    /** The hold being timed on each title bar whose title takes the touch itself, by bar. */
    private static final Map<View, LogoPress> TITLE_HOLDS = new WeakHashMap<>();

    /**
     * Every touch on a bar across the top of Facebook's tabs comes past here before the bar hands it
     * to what it holds (#691). Some accounts get no Facebook logo over Home but its name in letters,
     * and a tap on those letters is Facebook's, so the touch never reaches the listener
     * {@link #watchTitleBar} gives the bar and holding them did nothing. A hold that starts on a
     * title with a tap of its own is timed here instead. A button in the bar, a title Facebook gave a
     * long press, and a spot nothing takes, which the bar's listener hears, are left alone. The
     * touch goes on to Facebook either way. Never throws.
     */
    public static void titleBarTouched(View bar, MotionEvent event) {
        try {
            LogoPress hold = TITLE_HOLDS.get(bar);
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (hold != null) hold.stop();
                if (!logoPressOn() || !onTappableTitle(bar, event.getX(), event.getY())) {
                    TITLE_HOLDS.remove(bar);
                    return;
                }
                HookStatus.screenForm(FamilyNames.SCREEN_TOP_BAR_LOGO, LOGO_LETTERS);
                if (hold == null) TITLE_HOLDS.put(bar, hold = new LogoPress(false, true, true));
            }
            if (hold != null) hold.onTouch(bar, event);
        } catch (Throwable failure) {
            Logger.printException(() -> "Settings entry: could not follow a touch on a title bar", failure);
        }
    }

    /**
     * Whether what takes a touch at [x], [y] on [bar] is its title: it draws letters and starts in the
     * half the bar's text starts from. The bar's buttons are pictures, some with a number on them, and
     * a button in letters (Done, Create) sits at the far end.
     */
    private static boolean onTappableTitle(View bar, float x, float y) {
        View taking = takes(bar, x, y);
        if (taking == null || taking == bar || taking.isLongClickable() || !drawsLetters(taking, 0)) return false;
        int start = 0;
        for (View view = taking; view != bar; ) {
            start += view.getLeft();
            if (!(view.getParent() instanceof View)) return false;
            view = (View) view.getParent();
            start -= view.getScrollX();
        }
        boolean rightToLeft = bar.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return rightToLeft ? start + taking.getWidth() > bar.getWidth() / 2 : start < bar.getWidth() / 2;
    }

    /** The view at or below [view] that would take a touch at [x], [y] in it: the topmost one with a tap or a long press. Null when none would. */
    @Nullable
    private static View takes(View view, float x, float y) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                float inX = x + group.getScrollX() - child.getX();
                float inY = y + group.getScrollY() - child.getY();
                if (inX < 0 || inY < 0 || inX >= child.getWidth() || inY >= child.getHeight()) continue;
                View taking = takes(child, inX, inY);
                if (taking != null) return taking;
            }
        }
        return view.isClickable() || view.isLongClickable() ? view : null;
    }

    /** Whether [view], or something in it, draws text with a letter in it. */
    private static boolean drawsLetters(View view, int depth) {
        CharSequence text = CommentSearch.ownText(view);
        for (int i = 0; text != null && i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) return true;
        }
        if (!(view instanceof ViewGroup) || depth > 8) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child != null && child.getVisibility() == View.VISIBLE && drawsLetters(child, depth + 1)) return true;
        }
        return false;
    }

    /**
     * Whether a long press on the Facebook logo opens the settings. Its switch, except that when
     * every one of the three ways in is stored off (a backup imported that way, say) the press
     * stays on, so there is always a way back in. The Menu row only counts as a way in on a build
     * that carries it. Until the settings are read, the press is Facebook's.
     */
    public static boolean logoPressOn() {
        if (!Utils.settingsReady()) return false;
        if (Settings.SETTINGS_LOGO_PRESS.get()) return true;
        return !(Settings.SETTINGS_SHORTCUT.get()
                || (Settings.SETTINGS_MENU_ROW.get() && PatchFamily.MENU_SETTINGS_ROW.inBuild()));
    }

    /**
     * Whether the Hushfacebook row goes in the Menu: its switch, or on when the shortcut and the
     * logo press are both stored off, for the same reason as {@link #logoPressOn}.
     */
    public static boolean menuRowOn() {
        if (!Utils.settingsReady()) return false;
        return Settings.SETTINGS_MENU_ROW.get() || !(Settings.SETTINGS_SHORTCUT.get() || Settings.SETTINGS_LOGO_PRESS.get());
    }

    /**
     * Whether [way], one of the three switches that open the settings, is on and the only one that
     * is, so the screen shows it on and greyed out. [menuRowInBuild] is whether this build has the
     * Menu row, which counts as a way in only when it does.
     */
    static boolean isLastWayIn(BooleanSetting way, boolean menuRowInBuild) {
        if (!way.savedValue()) return false;
        int on = (Settings.SETTINGS_SHORTCUT.savedValue() ? 1 : 0)
                + (Settings.SETTINGS_LOGO_PRESS.savedValue() ? 1 : 0)
                + (menuRowInBuild && Settings.SETTINGS_MENU_ROW.savedValue() ? 1 : 0);
        return on <= 1;
    }

    /**
     * Times a press on the Facebook logo. Every touch still reaches the logo as it did, so a tap
     * is Facebook's. A press held for the phone's long-press time opens this screen, with the
     * same vibration a long press gives, and the rest of that touch is kept from the logo, so
     * letting go isn't also a tap. On a logo Facebook gave no tap, a timed press takes the whole
     * touch from the start ({@link #setLogoWithoutTap}).
     *
     * <p>It doesn't use the logo's own long-press handling. Facebook gives the logo an
     * accessibility delegate that puts back the long-press state it saw before the logo had any
     * listeners, and it does that each time an accessibility service reads the screen: after one
     * read by TalkBack, a password manager or a UI dump, a long-click listener would stop firing.
     */
    static final class LogoPress implements View.OnTouchListener {
        private final Runnable fire = this::fire;
        /**
         * Whether a timed press takes the whole touch, for a logo Facebook gave no tap, which
         * wouldn't hear past the finger going down otherwise.
         */
        private final boolean claims;
        /**
         * Whether this times presses on a tab's title bar ({@link #watchTitleBar}). A bar Facebook
         * made clickable hears the whole touch anyway. One it didn't needs the whole touch taken,
         * like a logo with no tap.
         */
        private final boolean titleBar;
        /**
         * Whether this only watches a bar's touches go by to a title that takes them
         * ({@link #titleBarTouched}), so the title has to be told when the touch isn't its tap any more.
         */
        private final boolean passing;
        /** The logo while a press on it is being timed. */
        private View pressed;
        private float downX;
        private float downY;
        /** This touch opened the screen, so the rest of it isn't the logo's. */
        private boolean opened;

        LogoPress() {
            this(false);
        }

        LogoPress(boolean claims) {
            this(claims, false);
        }

        LogoPress(boolean claims, boolean titleBar) {
            this(claims, titleBar, false);
        }

        LogoPress(boolean claims, boolean titleBar, boolean passing) {
            this.claims = claims;
            this.titleBar = titleBar;
            this.passing = passing;
        }

        /** Whether a press on the logo is being timed for a long press. Package-visible for tests. */
        boolean timing() {
            return pressed != null;
        }

        @Override
        public boolean onTouch(View logo, MotionEvent event) {
            try {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        stop();
                        opened = false;
                        // Switched off, the press is Facebook's, and nothing here times it.
                        if (!logoPressOn()) return false;
                        // A long press Facebook gave the logo itself stays Facebook's.
                        if (logo.isLongClickable()) return false;
                        pressed = logo;
                        downX = event.getX();
                        downY = event.getY();
                        logo.postDelayed(fire, ViewConfiguration.getLongPressTimeout());
                        return claims || (titleBar && !logo.isClickable());
                    case MotionEvent.ACTION_MOVE:
                        // The same leeway the logo gives its own press before it lets go.
                        if (pressed != null && !within(logo, event)) stop();
                        return opened;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        stop();
                        boolean ours = opened;
                        opened = false;
                        return ours;
                    default:
                        return opened;
                }
            } catch (Throwable failure) {
                Logger.printException(() -> "Settings entry: could not follow a press on the Facebook logo", failure);
                return false;
            }
        }

        private static boolean within(View logo, MotionEvent event) {
            float slop = ViewConfiguration.get(logo.getContext()).getScaledTouchSlop();
            float x = event.getX();
            float y = event.getY();
            return x >= -slop && y >= -slop && x < logo.getWidth() + slop && y < logo.getHeight() + slop;
        }

        private void stop() {
            View logo = pressed;
            pressed = null;
            if (logo != null) logo.removeCallbacks(fire);
        }

        private void fire() {
            View logo = pressed;
            pressed = null;
            if (logo == null || !logo.isAttachedToWindow()) return;
            try {
                // Switched off while the finger was down: still Facebook's.
                if (!logoPressOn()) return;
                if (titleBar) Logger.printInfo(() -> "Settings entry: a long press on a tab's title bar");
                // Not asked for, and letting go is Facebook's tap, as it is on a Facebook without this.
                if (!requestFromLogo(logo)) return;
                opened = true;
                logo.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                // The logo lets go of its press here, so letting go of the screen isn't a tap on it.
                long now = SystemClock.uptimeMillis();
                MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0);
                if (passing) logo.dispatchTouchEvent(cancel);
                else logo.onTouchEvent(cancel);
                cancel.recycle();
            } catch (Throwable failure) {
                Logger.printException(() -> "Settings entry: the long press on the Facebook logo failed", failure);
            }
        }
    }

    /**
     * Asks for the screen over the logo's activity, the way the launcher shortcut does, so it
     * waits for the activity to settle and follows it to the next screen if it goes away.
     *
     * @return whether the request was made.
     */
    static boolean requestFromLogo(View logo) {
        return requestFromLongPress(logo, "the Facebook logo");
    }

    /**
     * The same request for a long press on [view], which the log calls [what]: Hold the Home tab
     * for Hushfacebook settings asks it for the Home tab (#605).
     *
     * @return whether the request was made, false when [view] isn't in an activity.
     */
    public static boolean requestFromLongPress(View view, String what) {
        Activity activity = activityOf(view.getContext());
        if (activity == null) {
            Logger.printInfo(() -> "Settings entry: " + what + " isn't in an activity, so its long press is Facebook's");
            return false;
        }
        requestedAt = SystemClock.elapsedRealtime();
        requestedSetting = null;
        requestedPage = null;
        openPending = true;
        Logger.printInfo(() -> "Settings requested by a long press on " + what);
        OpenWhenResumed.openWhenSettled(activity);
        return true;
    }

    /** The activity a view's context wraps, or null. The depth guards against a wrapper that wraps itself. */
    private static Activity activityOf(Context context) {
        for (int depth = 0; context != null && depth < 20; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    static final class OpenWhenResumed implements Application.ActivityLifecycleCallbacks {
        /** The Facebook screen in front right now, if any. */
        private WeakReference<Activity> resumed;

        @Override
        public void onActivityResumed(Activity activity) {
            resumed = new WeakReference<>(activity);
            ViewerAccount.screenChanged();
            TextSize.activity(activity);
            RefreshRate.activity(activity);
            ScreenLog.resumed(activity);
            SavedFileActions.onResumed(activity);
            ScreenTransitions.activityResumed(activity);
            TapToPlay.activityResumed(activity);
            // The screen a counted watch's picture is taken from (#742).
            if (SettingsStatus.resumeLongVideos()) WatchedThumbs.activityResumed(activity);
            SentRequests.resumed(activity);
            // Only with Download any video in the build, whose switch it is an option of.
            if (SettingsStatus.videoDownload()) ClipboardLink.onResumed(activity);
            if (SettingsStatus.photoDownload()) FeedPhotoCopy.activityResumed(activity);
            if (SettingsStatus.bottomTabBar()) TabSlide.activityResumed(activity);
            if (SettingsStatus.storySeen()) StorySeenButton.activityResumed(activity);
            if (SettingsStatus.storyTaps()) StoryTaps.activityResumed(activity);
            if (openPending) openWhenSettled(activity);
            relabelIfStale(activity);
            SavedShortcut.refresh(activity);
            WatchHistoryShortcut.refresh(activity);
            LikesShortcut.refresh(activity);
            StoriesShortcut.refresh(activity);
            FreeStuffShortcut.refresh(activity);
            if (SettingsStatus.sponsoredMarketplace()) MarketplaceFilterButton.activityResumed(activity);
            if (SettingsStatus.bottomTabBar()) ReelsTabBarHidden.activityShown(activity);
            // Keeps the share target in step with its switch, and presses Messaging after a share (#568).
            if (SettingsStatus.shareToChats()) ShareToChats.activityResumed(activity);
        }

        @Override
        public void onActivityPaused(Activity activity) {
            ViewerAccount.screenChanged();
            if (SettingsStatus.sponsoredMarketplace()) MarketplaceFilterButton.activityPaused(activity);
            SavedFileActions.onPaused(activity);
            ClipboardLink.onPaused(activity);
            WatchedThumbs.activityPaused(activity);
            SentRequests.paused(activity);
            StorySeenButton.activityPaused(activity);
            if (SettingsStatus.storyTaps()) StoryTaps.activityPaused(activity);
            ScreenTransitions.activityPaused(activity);
            ScreenLog.paused(activity);
            if (resumed != null && resumed.get() == activity) resumed = null;
            LastScreen.read(activity);
        }

        /**
         * Before the activity's own onCreate, so its first layout is measured at the chosen text size
         * and its first frame comes at the chosen refresh rate.
         */
        @Override
        public void onActivityPreCreated(Activity activity, Bundle state) {
            TextSize.activity(activity);
            RefreshRate.activity(activity);
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
            LinkedPost.activityCreated(activity);
            TapToPlay.activityCreated(activity, state);
            ScreenTransitions.activityCreated(activity);
            if (SettingsStatus.storySeen()) StorySeenButton.activityCreated(activity);
            if (SettingsStatus.suggestedStories()) SuggestedStories.activityCreated(activity);
            if (SettingsStatus.bottomTabBar()) ReelsTabBarHidden.activityShown(activity);
        }

        @Override
        public void onActivityStarted(Activity activity) {
            // Hide stories you scrolled past waits for the next visit (#463).
            if (SettingsStatus.suggestedStories()) SuggestedStories.activityStarted(activity);
        }

        @Override
        public void onActivityStopped(Activity activity) {
            TapToPlay.activityStopped(activity);
            if (SettingsStatus.suggestedStories()) SuggestedStories.activityStopped(activity);
        }

        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override
        public void onActivityDestroyed(Activity activity) {
            opening.remove(activity);
            TextSize.destroyed(activity);
            SavedFileActions.onPaused(activity);
            if (SettingsStatus.storySeen()) StorySeenButton.activityDestroyed(activity);
            if (SettingsStatus.suggestedStories()) SuggestedStories.activityDestroyed(activity);
            // The screen can land on an activity just before it clears itself for the next one.
            // If its host goes away before the person closed it, ask again.
            WeakReference<Activity> shownOver = host;
            if (shownOver == null || shownOver.get() != activity) return;
            host = null;
            if (closedByUser) return;
            if (SystemClock.elapsedRealtime() - requestedAt > REQUEST_LIFETIME_MS) return;
            openPending = true;
            // A recreated activity brings its own screen back, on the page the person left it on.
            if (!activity.isChangingConfigurations()) requestedSetting = shownSetting;
            Logger.printInfo(() -> "Settings host " + activity.getClass().getSimpleName()
                    + " went away; opening again over the next screen");
            // Android resumes the next screen before it destroys the one it replaced, so that
            // screen is usually in front already and won't resume again to pick the request up.
            // Signed out, the login screen hands over to Facebook's logged-out screen this way.
            Activity current = resumed == null ? null : resumed.get();
            if (current != null && current != activity) openWhenSettled(current);
        }

        /**
         * Posted, so the activity has finished resuming before a fragment is committed. The
         * request stays pending until a screen is actually shown: signed out, the launcher
         * activity resumes for a moment while it clears itself for the login screen, and a
         * request spent on it would be lost.
         */
        private static void openWhenSettled(Activity activity) {
            Utils.runOnMainThread(() -> {
                if (!openPending) return;
                if (SystemClock.elapsedRealtime() - requestedAt > REQUEST_LIFETIME_MS) {
                    openPending = false;
                    requestedSetting = null;
                    requestedPage = null;
                    Logger.printInfo(() -> "Settings request expired before a Facebook screen could show it");
                    return;
                }
                if (open(activity)) openPending = false;
            });
        }
    }

    /**
     * Shows the screen over the given activity.
     *
     * @return whether the screen is showing (or already was) over this activity.
     */
    @SuppressWarnings("deprecation") // Framework fragments are what the shared preference code builds on.
    public static boolean open(Activity activity) {
        final String name = activity.getClass().getSimpleName();
        try {
            if (activity.isFinishing() || activity.isDestroyed()) {
                Logger.printInfo(() -> "Settings wait: " + name + " is finishing");
                return false;
            }
            // A dialog over the lock's cover would show above it, and could turn the lock off.
            if (AppLock.covering()) {
                Logger.printInfo(() -> "Settings wait: Facebook is locked");
                return false;
            }
            FragmentManager fragments = activity.getFragmentManager();
            Fragment shown = fragments.findFragmentByTag(DIALOG_TAG);
            if (shown != null) {
                opening.remove(activity);
                // Already up: a notification's button still takes it to the row it names.
                if (shown instanceof SettingsDialog) ((SettingsDialog) shown).showRequestedSetting();
                return true;
            }
            WeakReference<SettingsDialog> pending = opening.get(activity);
            if (pending != null && pending.get() != null) return true;
            if (fragments.isStateSaved()) {
                Logger.printInfo(() -> "Settings wait: " + name + " has saved its state");
                return false;
            }
            closedByUser = false;
            shownSetting = null;
            SettingsDialog dialog = SettingsDialog.onPage(requestedPage);
            opening.put(activity, new WeakReference<>(dialog));
            dialog.show(fragments, DIALOG_TAG);
            Utils.runOnMainThread(() -> {
                WeakReference<SettingsDialog> queued = opening.get(activity);
                if (queued != null && queued.get() == dialog) opening.remove(activity);
            });
            host = new WeakReference<>(activity);
            Logger.printInfo(() -> "Settings opened over " + name);
            return true;
        } catch (Exception ex) {
            opening.remove(activity);
            Logger.printException(() -> "Could not open the Hushfacebook settings over " + name, ex);
            return false;
        }
    }

    /**
     * The same, at [key]'s row, or at the top when this build has no such row. An open that can't
     * show leaves no row behind for a later one.
     */
    public static boolean open(Activity activity, String key) {
        requestedSetting = key;
        if (open(activity)) return true;
        requestedSetting = null;
        return false;
    }

    /**
     * After the app lock lets Facebook in: a request the lock held back, from the launcher shortcut
     * or a notification, opens over [activity] now rather than at the next screen.
     */
    public static void openIfRequested(Activity activity) {
        if (openPending) OpenWhenResumed.openWhenSettled(activity);
    }

    /** Whether the screen is over [activity] or waiting to open, so a page opened now would cover it. */
    public static boolean upOrComing(Activity activity) {
        if (openPending) return true;
        WeakReference<Activity> shownOver = host;
        return shownOver != null && shownOver.get() == activity;
    }

    /**
     * Whether the screen is up over [activity] now: its dialog added to that screen and showing.
     * Take breaks counts none of the time spent in it. False on any failure, said once, so the
     * count goes on as it did.
     */
    @SuppressWarnings("deprecation") // Framework fragments are what the shared preference code builds on.
    public static boolean showingOver(Activity activity) {
        try {
            Fragment shown = activity.getFragmentManager().findFragmentByTag(DIALOG_TAG);
            if (!(shown instanceof SettingsDialog) || !shown.isAdded()) return false;
            android.app.Dialog dialog = ((SettingsDialog) shown).getDialog();
            return dialog != null && dialog.isShowing();
        } catch (Throwable failure) {
            if (!showingLookFailed) {
                showingLookFailed = true;
                Logger.printException(() -> "Could not tell whether the Hushfacebook settings are showing", failure);
            }
            return false;
        }
    }

    /** Called by the screen when the person closes it, so it isn't reopened. */
    static void onClosedByUser() {
        closedByUser = true;
        host = null;
        requestedPage = null;
    }

    private static void noteIntent(Context context, Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            intent.removeExtra(EXTRA_OPEN_SETTINGS);
            String asked = intent.getStringExtra(EXTRA_SHOW_SETTING);
            intent.removeExtra(EXTRA_SHOW_SETTING);
            // The launcher entry is open to every app, so only a key's shape gets as far as the log.
            String key = asked != null && asked.matches("[a-z0-9_]{1,64}") ? asked : null;
            requestedAt = SystemClock.elapsedRealtime();
            requestedSetting = key;
            // Null unless an audit asked for a page (AuditMode).
            requestedPage = AuditMode.page(context, intent);
            openPending = true;
            Logger.printInfo(() -> key == null ? "Settings requested by the launcher shortcut"
                    : "Settings requested at " + key);
        }
    }

    /**
     * The screen again after the restart row restarted Facebook, on [page], over the first
     * Facebook screen to resume: the same open the logo's long press and the shortcut lead to.
     */
    static void reopenOn(String page) {
        requestedAt = SystemClock.elapsedRealtime();
        requestedSetting = null;
        requestedPage = page;
        openPending = true;
        Logger.printInfo(() -> "Settings requested by a restart from the settings screen");
    }

    /** The page the next open lands on. Package-visible for tests. */
    static String requestedPage() {
        return requestedPage;
    }

    /** A Facebook-blue disc with an "H", drawn so the shortcut needs no resource in Facebook's APK. */
    private static Bitmap shortcutIcon() {
        final int size = 432; // Adaptive icon canvas: 108dp at xxxhdpi.
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.BLACK);
        Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        disc.setColor(0xFF0866FF);
        canvas.drawCircle(size / 2f, size / 2f, size * 0.30f, disc);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(size * 0.24f);
        Paint.FontMetrics metrics = text.getFontMetrics();
        canvas.drawText("H", size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, text);
        return bitmap;
    }
}
