/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * The profile Message button leaving the tap to Facebook when Messenger can't open the chat, and
 * its second try at fb-messenger://user/, follow Majed-allababedi's pull request 732 (#614, #732).
 */
package app.morphe.extension.facebook.chats;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import app.morphe.extension.facebook.misc.OpenScreen;
import app.morphe.extension.facebook.notifications.NotificationKinds;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * What the Open Messenger from the top bar patch asks before Facebook rings for a call or posts a
 * chat notification, for the Leave calls and chats to Messenger switch (issues #39, #100 and
 * #157).
 *
 * <p>Facebook normally advertises the VOIP bit in the client capabilities of its MQTT connection.
 * With both apps installed, Meta often sends the call to both, but an account can have its usable
 * call routed only to Facebook. Dropping that push would then leave neither app ringing. The patch
 * runs {@link #clientCapabilities} before Facebook builds its MQTT connection so the switch removes
 * that VOIP claim and leaves server-side call ownership to Messenger. The setting restarts Facebook
 * when it changes so the connection is rebuilt with the new value.
 *
 * <p>The local hooks stay as a fallback for already-routed work: {@link #dropCallPush} runs first in
 * Facebook's push handlers for VOIP pushes, {@link #dropRing} runs first in the parser every
 * incoming ring goes through (from FCM, from Facebook's own MQTT connection and from its call
 * signaling), {@link #dropChat} runs first where Facebook hands a chat notification to its
 * notifiers, and {@link #dropChatPush} runs first where Facebook posts a push notification, which
 * is how a message in Facebook's own Chats arrives. While the switch is on and Meta's Messenger is
 * installed and enabled, a call push is dropped, a ring parses to nothing, and a new message,
 * reaction, message request or missed call isn't posted by Facebook.
 *
 * <p>Messenger is looked up afresh on every question, never kept. A missed call costs far more than
 * a package lookup, and a Messenger uninstalled or disabled a minute ago has to stop the local drop
 * hooks straight away. Restarting Facebook then restores its server registration. A copy under
 * another package name, as HushMessenger's install beside Meta's apps makes, counts like Meta's
 * own: it's the one the top bar's icon opens and the Get Messenger card counts, and it gets Meta's
 * pushes too (#193 showed a copy and Facebook each notifying for the same message, while this
 * counted no Messenger). Whether Messenger is signed in can't be seen from here, which the switch's
 * summary says.
 *
 * <p>It fails open: with the switch off, a pause, settings that aren't ready, no context yet, no
 * Messenger, a disabled one, or any failure in here, Facebook rings and notifies as it always did.
 * The local drop hooks read the switch on every question. The advertised MQTT capability changes on
 * the next Facebook start.
 */
public final class MessengerHandoff {
    /** The VOIP bit, ordinal 1 in Facebook's kept MQTT capability enum. */
    static final long VOIP_CAPABILITY = 1L << 1;

    /** Counted when Facebook leaves VOIP out of the next MQTT connection. */
    static final String CALL_REGISTRATION_LEFT = "call registration left to Messenger";

    /** Counted under the patch's name when a VOIP push was dropped. */
    static final String CALL_PUSH_DROPPED = "call push left to Messenger";

    /** Counted when an incoming ring was parsed to nothing. */
    static final String RING_DROPPED = "ring left to Messenger";

    /** Counted when a chat notification wasn't posted. */
    static final String CHAT_DROPPED = "chat notification left to Messenger";

    /** Counted when the switch was on but no enabled Messenger was there, so Facebook kept it. */
    static final String NO_MESSENGER = "no Messenger, Facebook rang or notified";

    /** Counted when Facebook's chats gate was told its chats open in Messenger (#392). */
    static final String CHATS_LEFT = "chats opened in Messenger";

    /** Counted when Open chats in Messenger was on but Meta's Messenger wasn't there. */
    static final String NO_MESSENGER_FOR_CHATS = "no Messenger, chats stayed in Facebook";

    /** Counted when the chats gate sent a chat to Messenger with only a copy of it installed (#614). */
    static final String CHATS_LEFT_TO_COPY = "chats opened in a copy of Messenger";

    /**
     * Counted when Open chats in Messenger was off and Facebook's question of whether the chats live
     * in Facebook was answered yes, because Messenger carries this build's own key (#668).
     */
    static final String CHATS_KEPT = "chats kept in Facebook beside a Messenger with this key";

    /** Counted when Facebook's own Messenger launch opened a copy of Messenger instead (#614). */
    static final String OPENED_IN_COPY = "Messenger launch opened a copy of Messenger";

    /**
     * Counted when Facebook's own Messenger launch went past an installed Messenger it couldn't
     * match to its own key, and Messenger opened anyway (#614).
     */
    static final String OPENED_PAST_KEY_CHECK = "Messenger launch opened a Messenger Facebook didn't count";

    /**
     * Counted when Facebook's Get Messenger screen gave way to a Messenger it didn't count, which
     * opened in its place (#614).
     */
    static final String DIODE_LEFT = "Get Messenger screen gave way to Messenger";

    /** Counted when a profile's Message button opened its chat in Messenger (#614). */
    static final String PROFILE_CHAT = "profile Message button opened in Messenger";

    /** Messenger's link to the chat with one person or Page, which it opens from other apps. */
    static final String CHAT_WITH = "fb-messenger://user-thread/";

    /**
     * Messenger's other link to the same chat, which Messenger 590 builds itself
     * ({@code fb-messenger://user/%s}) and which opened the right conversation for PR #732's author.
     * A profile's Message button tries it when Messenger has no handler for {@link #CHAT_WITH} (#614).
     */
    static final String CHAT_WITH_USER = "fb-messenger://user/";

    /** The scheme and host of Messenger's sign-in handoff, which the Get Messenger screen starts (#614). */
    static final String SIGN_IN_SCHEME = "fb-messenger-secure";
    static final String SIGN_IN_HOST = "accounts";

    /** The extra Facebook's chat routes put the chat's link in on the way to its Get Messenger screen. */
    static final String LAUNCH_LINK = "extra_launch_uri";

    /**
     * Counted when a call started in Facebook's own call screen while the microphone or phone
     * permission wasn't granted, where Facebook's check could have sent it to Messenger (#568).
     */
    static final String CALL_KEPT = "call kept in Facebook with a call permission off";

    /** How many wrappers deep a context is unwrapped looking for its Activity. */
    private static final int MAX_WRAPPERS = 16;

    /** Whether Meta's Messenger was installed and enabled when the gate first asked, or null before then. */
    @Nullable
    private static volatile Boolean metaMessenger;

    /** Whether a copy of Messenger was installed and enabled when the gate first asked, or null before then. */
    @Nullable
    private static volatile Boolean messengerCopy;

    /** Whether Messenger carried this build's own key when Facebook first asked, or null before then (#668). */
    private static volatile Boolean ownKeyMessenger;

    /** Whether the log already says chats stay in Facebook beside a Messenger with this key. */
    private static volatile boolean chatsKeptLogged;

    /**
     * The chat notifications Messenger posts itself, by their kept class names: a new message, a
     * reaction to one, a message request, a missed call, and the placeholder Facebook posts for an
     * end-to-end encrypted message it synced in the background. Facebook's own reminders, Page
     * inboxes and the rest still post.
     */
    static final Set<String> CHAT_KINDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.facebook.messaging.notify.type.NewMessageNotification",
            "com.facebook.messaging.notify.type.MessageReactionNotification",
            "com.facebook.messaging.notify.type.MessageRequestNotification",
            "com.facebook.messaging.rtc.callstatus.notification.MissedCallNotification",
            "com.facebook.messaging.tincan.tincanoverwamsys.backgroundsync.generic.notify.MessengerGenericTincanMessage")));

    /**
     * The same chats as {@link #CHAT_KINDS} where Facebook posts them as push notifications, by
     * NotificationType's constant names: a new message in Facebook's own Chats, the ones after it
     * and an edit to one, the older message pushes, a message request, a reaction, a missed call
     * and an end-to-end encrypted message. #193's report counted three MESSAGING_IN_BLUE_DIRECT_MESSAGE
     * pushes reaching Facebook's tray, none of them the dispatcher, while a copy of Messenger
     * notified for the same messages. Page inboxes, community chats and Facebook's message
     * reminders aren't among them.
     */
    static final Set<String> CHAT_PUSH_KINDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "MESSAGING_IN_BLUE_DIRECT_MESSAGE",
            "MESSAGING_IN_BLUE_SUBSEQUENT_MESSAGE",
            "MESSAGING_IN_BLUE_EDIT_MESSAGE",
            "MSG",
            "ORCA_MESSAGE",
            "ORCA_FRIEND_MSG",
            "MESSAGE_REQUEST",
            "MESSENGER_REACTIONS",
            "MESSENGER_E2EE_MISSED_CALL",
            "GENERIC_TINCAN_MESSAGE")));

    private MessengerHandoff() {
    }

    /**
     * Whether this build carries the handoff's hooks. The patch answers true here once they're all
     * in; a Facebook build missing one of their anchors keeps the Messenger icon and leaves this
     * false, so the settings page doesn't offer a switch that would do nothing.
     */
    public static boolean inBuild() {
        return false;
    }

    /**
     * Whether this build carries Open chats in Messenger's hook. The patch answers true here once
     * it found Facebook's chats gate, so the settings page offers the switch only where it works.
     */
    public static boolean chatsInBuild() {
        return false;
    }

    /**
     * Whether this build carries the hook in Facebook's Messenger launch (#614). The patch answers
     * true here once it found both of Facebook's launch methods. Only then does the chats gate send
     * a chat to Messenger with nothing but a copy of it installed: without the hook, Facebook would
     * try Meta's Messenger, which isn't there, and open its Play Store page instead.
     */
    public static boolean copyRouteInBuild() {
        return false;
    }

    /**
     * Injection point, first thing in the gate Facebook asks before it opens a chat inside
     * Facebook (#392). True has the gate answer false, which sends the chat to Messenger the way
     * Facebook already does for accounts Meta hasn't moved into its own Chats. True only while the
     * switch is on and Meta's Messenger, {@code com.facebook.orca}, is installed and enabled, or,
     * where the build carries the launch hook, a copy of Messenger under another package name is
     * (#614, HushMessenger installed as a copy), which {@link #openInCopy} then opens. The same
     * answer goes first in Facebook's own question of whether the account's chats live in Facebook,
     * which the profile Message button asks without the gate, and which says yes whenever Facebook
     * can't match Messenger's key to its own: Meta's Messenger next to a re-signed Facebook, a
     * Messenger patched with another key, or a copy (#614). Facebook asks both often (the jewel
     * count, chat pushes), so the lookups are kept for the process, and the switch restarts
     * Facebook. Never throws.
     */
    public static boolean chatsInMessenger() {
        return chatsInMessenger(copyRouteInBuild());
    }

    /** {@link #chatsInMessenger()}, with [copyRoute] saying whether the build can open a copy. */
    static boolean chatsInMessenger(boolean copyRoute) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (!Utils.settingsReady() || !Settings.OPEN_CHATS_IN_MESSENGER.get()) return false;
            if (metaMessengerInstalled()) {
                HookStatus.counted(FamilyNames.MESSENGER_ICON, CHATS_LEFT);
                return true;
            }
            if (copyRoute && messengerCopyInstalled()) {
                HookStatus.counted(FamilyNames.MESSENGER_ICON, CHATS_LEFT_TO_COPY);
                return true;
            }
            HookStatus.counted(FamilyNames.MESSENGER_ICON, NO_MESSENGER_FOR_CHATS);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger chats", failure);
            return false;
        }
    }

    /**
     * Injection point in Facebook's own question of whether this account's chats live in Facebook,
     * right after {@link #chatsInMessenger()} said no (#668). True has the question answer true.
     * Facebook answers true whenever it doesn't count Messenger as installed, and it counts Messenger
     * only when it's signed with Facebook's own key, so next to Meta's Messenger a re-signed Facebook
     * keeps its chats. Morphe Manager signs every app it patches with one key, though, so a
     * HushMessenger patched there carries this Facebook's key, Facebook counts it, and an account Meta
     * hands to Messenger lost its chats in Facebook as soon as HushMessenger was installed. True only
     * while Open chats in Messenger is off and Messenger carries this build's own key, which keeps the
     * chats the way Facebook keeps them beside Meta's Messenger; every other case keeps Facebook's own
     * answer, which is already true without Messenger or beside Meta's. The gate asks this question,
     * so the gate follows. The key is looked up once for the process, like the other Messenger
     * answers. Never throws.
     */
    public static boolean chatsStayInFacebook() {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (!keepsChatsBesideOwnKey()) return false;
            HookStatus.counted(FamilyNames.MESSENGER_ICON, CHATS_KEPT);
            if (!chatsKeptLogged) {
                chatsKeptLogged = true;
                Logger.printInfo(() -> "Open chats in Messenger: Messenger carries this build's key, so chats stay in Facebook");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger chats", failure);
            return false;
        }
    }

    /**
     * The answer {@link #chatsStayInFacebook} gives Facebook, uncounted, for the Messenger icon's tap
     * to follow: Open chats in Messenger off, not paused, and Messenger carrying this build's key.
     */
    static boolean keepsChatsBesideOwnKey() {
        return Utils.settingsReady() && !HushfacebookPause.isPaused() && !Settings.OPEN_CHATS_IN_MESSENGER.get()
                && messengerCarriesOwnKey();
    }

    /** Whether Messenger carried this build's own key when Facebook first asked, kept for the process. */
    private static boolean messengerCarriesOwnKey() {
        Boolean known = ownKeyMessenger;
        if (known != null) return known;
        Context context = Utils.getContext();
        if (context == null) return false;
        boolean same = carriesKey(context.getPackageManager(), context.getPackageName());
        ownKeyMessenger = same;
        return same;
    }

    /** Whether Meta's Messenger package is installed and signed with the same key as [self]. */
    static boolean carriesKey(PackageManager packages, String self) {
        return packages.checkSignatures(self, MessengerCard.MESSENGER) == PackageManager.SIGNATURE_MATCH;
    }

    /**
     * Injection point, first thing in the question Facebook asks before it starts its own call
     * screen, from a call button in its chats or a group call link (#568). Facebook answers true,
     * which sends the call to Messenger, when the context has no Activity or when the microphone or
     * the phone permission was turned down after Facebook asked for it. A re-signed Facebook never
     * sees Meta's Messenger as installed (its check wants Facebook's own signing key), so that route
     * always ends on the Play Store page for Messenger, which shows Google's sign-in on a phone
     * without a Google account, Messenger installed or not.
     *
     * <p>True has the question answer false, so the call starts in Facebook's own call screen. False
     * leaves Facebook's own answer: while paused, before the settings are ready, with no Activity
     * behind the context, or on any failure. Never throws.
     */
    public static boolean keepCallInFacebook(@Nullable Context context) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return false;
            Activity activity = activityOf(context);
            if (activity == null) return false;
            if (callPermissionOff(activity)) HookStatus.counted(FamilyNames.MESSENGER_ICON, CALL_KEPT);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "calls kept in Facebook", failure);
            return false;
        }
    }

    /** The Activity {@code context} is or wraps, or null. */
    @Nullable
    static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < MAX_WRAPPERS; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * Whether the microphone, or on Android 12 and newer the phone permission, isn't granted: the
     * two Facebook's check weighs, as it only asks for the phone one past Android 11.
     */
    private static boolean callPermissionOff(Context context) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return true;
        return Build.VERSION.SDK_INT > Build.VERSION_CODES.R
                && context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED;
    }

    /** Meta's Messenger, installed and enabled, looked up on the first call with a context and kept. */
    private static boolean metaMessengerInstalled() {
        Boolean known = metaMessenger;
        if (known != null) return known;
        Context context = Utils.getContext();
        if (context == null) return false;
        boolean found = MessengerCard.lookUp(context.getPackageManager());
        metaMessenger = found;
        return found;
    }

    /**
     * Whether a copy of Messenger under another package name was installed and enabled when the
     * gate first asked, kept like {@link #metaMessengerInstalled}.
     */
    private static boolean messengerCopyInstalled() {
        Boolean known = messengerCopy;
        if (known != null) return known;
        Context context = Utils.getContext();
        if (context == null) return false;
        boolean found = MessengerIcon.copyLaunch(context.getPackageManager(), context.getPackageName()) != null;
        messengerCopy = found;
        return found;
    }

    /**
     * Injection point, first thing in Facebook's two Messenger launch methods, which start
     * whatever its router built for a chat: Meta's Messenger, its Play Store page, or its web
     * page (#614). True means the chat opened in Messenger here and Facebook starts nothing. That
     * happens only while Open chats in Messenger is on, in one of two cases:
     *
     * <ul>
     *   <li>Messenger under Meta's package name is installed and enabled, but Facebook's intent
     *       doesn't go to it. Facebook counts Messenger only when it carries Facebook's own key, so
     *       next to a re-signed Facebook, Meta's Messenger and a Messenger patched with another key
     *       get the Play Store page or the web instead. An intent that does go to Messenger, as
     *       with a Messenger patched with Facebook's key, stays Facebook's.</li>
     *   <li>Meta's isn't installed and enabled, and a copy under another package name is.</li>
     * </ul>
     *
     * A copy of Facebook, under another package name as Clone install makes it, opens a copy of
     * Messenger whenever one is there, Meta's installed or not: someone who cloned both apps wants
     * the two copies talking to each other (#595). When that copy has no handler for a profile's
     * chat, Meta's Messenger gets it if it has one, and only then Facebook.
     *
     * Messenger gets the chat's link, the one in Facebook's intent or else the one Facebook passed
     * along as [link], when it has a handler for it, or else its home screen. None of Facebook's
     * own extras go with it: they carry Facebook's session, and Messenger here is an app Facebook
     * didn't vouch for. False leaves Facebook's own launch, on any failure too. Never throws.
     */
    public static boolean openInCopy(@Nullable Context context, @Nullable Intent intent, @Nullable String link) {
        return openChatIn(context, intent, false, link);
    }

    /**
     * As above, trying each of [links] in turn after the intent's own. With [requireChat], a
     * Messenger that has a handler for none of them isn't opened at its home screen: false leaves
     * the tap to Facebook, as a profile's Message button has no chat list to land on (#614, from
     * PR #732's requireChat).
     */
    private static boolean openChatIn(@Nullable Context context, @Nullable Intent intent, boolean requireChat,
                                      @Nullable String... links) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (context == null || !Utils.settingsReady() || HushfacebookPause.isPaused()
                    || !Settings.OPEN_CHATS_IN_MESSENGER.get()) return false;
            PackageManager packages = context.getPackageManager();
            String route = shape(intent);
            String self = context.getPackageName();
            Intent home = MessengerIcon.isFacebookCopy(self) ? MessengerIcon.copyLaunch(packages, self) : null;
            boolean copyFirst = home != null;
            String counted = OPENED_IN_COPY;
            if (home != null) {
                // A copy of Facebook goes with a copy of Messenger, Meta's beside it or not (#595).
                Logger.printDebug(() -> "Messenger launch (" + route + ") goes to the Messenger copy beside this Facebook copy");
            } else if (MessengerCard.lookUp(packages)) {
                if (goesTo(packages, intent, MessengerCard.MESSENGER)) {
                    Logger.printDebug(() -> "Messenger launch (" + route + ") left to Facebook");
                    return false;
                }
                home = packages.getLaunchIntentForPackage(MessengerCard.MESSENGER);
                counted = OPENED_PAST_KEY_CHECK;
            } else {
                home = MessengerIcon.copyLaunch(packages, self);
            }
            ComponentName homeScreen = home == null ? null : home.getComponent();
            if (homeScreen == null) return false;
            String target = homeScreen.getPackageName();
            Intent open = chatLink(packages, target, intent, links);
            if (open == null && requireChat && copyFirst && MessengerCard.lookUp(packages)
                    && !goesTo(packages, intent, MessengerCard.MESSENGER)) {
                // The copy beside this Facebook copy can't open the chat, so Meta's Messenger gets
                // it before Facebook does (#595).
                open = chatLink(packages, MessengerCard.MESSENGER, intent, links);
                if (open != null) {
                    target = MessengerCard.MESSENGER;
                    counted = OPENED_PAST_KEY_CHECK;
                }
            }
            String messenger = target;
            if (open == null && requireChat) {
                Logger.printDebug(() -> "Messenger launch (" + route + ") left to Facebook: " + messenger
                        + " has no handler for the chat's link");
                return false;
            }
            String opened = open != null ? "its chat link" : "its home screen";
            if (open == null) open = home;
            if (!(context instanceof Activity)) open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            OpenScreen.start(context, open);
            HookStatus.counted(FamilyNames.MESSENGER_ICON, counted);
            Logger.printDebug(() -> "Messenger launch (" + route + ") opened " + messenger + " at " + opened);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger launch", failure);
            return false;
        }
    }

    /**
     * Injection point, in the Message button on a friend's or a Page's profile, as soon as it has the
     * chat's id and before it picks a route (#614). On 589 and 590 the button opens Facebook's own
     * chat screen whenever Facebook's chats question says no, and {@link #chatsInMessenger} makes it
     * say no while the switch is on, so the chat stayed in Facebook. True when the chat opened in
     * Messenger here, at {@link #CHAT_WITH} and the id, or {@link #CHAT_WITH_USER} when Messenger has
     * no handler for that, through {@link #openInCopy}: Meta's Messenger or a copy under another
     * package name, whichever that picks. The button then opens nothing. False leaves the button's
     * own routes: off, paused, before the settings are ready, no context, no id, no Messenger, a
     * Messenger with a handler for neither link (it would only open at its chat list, PR #732), or on
     * any failure. Never throws.
     */
    public static boolean openProfileChat(@Nullable Context context, @Nullable Object target) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (context == null || !(target instanceof Number) || !Utils.settingsReady() || HushfacebookPause.isPaused()
                    || !Settings.OPEN_CHATS_IN_MESSENGER.get()) return false;
            long id = ((Number) target).longValue();
            if (id <= 0 || !openChatIn(context, null, true, CHAT_WITH + id, CHAT_WITH_USER + id)) return false;
            HookStatus.counted(FamilyNames.MESSENGER_ICON, PROFILE_CHAT);
            Logger.printDebug(() -> "Profile Message button opened the chat in Messenger");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "profile Message button", failure);
            return false;
        }
    }

    /**
     * Injection point, in Facebook's Get Messenger screen (DiodeMessengerActivity) right before it
     * lays itself out, only when Facebook's own start of Messenger there didn't go through (#614).
     * Facebook opens that screen straight from fb://messaging links, notifications and its chat
     * routes, never through the two launches {@link #openInCopy} goes first in, and it counts
     * Messenger only when it carries Facebook's own key. Next to a re-signed Facebook it showed
     * "Install Messenger" with Messenger right there.
     *
     * <p>True when {@link #openInCopy} opened Messenger for the screen's intent, with the chat's
     * link from {@link #LAUNCH_LINK} when there's one: the screen then finishes and lays out
     * nothing. False leaves the screen as Facebook made it: off, paused, before the settings are
     * ready, no Messenger at all, a screen Facebook already finished on its own, or on any failure.
     * Never throws.
     */
    public static boolean leaveDiode(@Nullable Activity screen) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (screen == null || screen.isFinishing()) return false;
            Intent intent = screen.getIntent();
            String link = intent == null ? null : intent.getStringExtra(LAUNCH_LINK);
            if (!openInCopy(screen, intent, link)) return false;
            screen.finish();
            HookStatus.counted(FamilyNames.MESSENGER_ICON, DIODE_LEFT);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Get Messenger screen", failure);
            return false;
        }
    }

    /**
     * Injection point, in Facebook's Get Messenger screen right before its own start of Messenger
     * (#614). When Facebook can't see its account in the Messenger installed, that start is
     * Messenger's sign-in handoff ({@link #isSignInHandoff}), and Facebook lays the screen out as
     * soon as Messenger takes the intent. Beside a re-signed Facebook, Messenger took it and closed
     * again at once, so the screen said "please sign into Messenger" with Messenger signed in.
     *
     * <p>True when [start] is that handoff and {@link #leaveDiode} opened Messenger for the screen
     * instead: the screen finishes and starts nothing. False leaves Facebook's start as it was:
     * any other start, a chat's link included, and every case {@link #leaveDiode} answers false.
     * Never throws.
     */
    public static boolean leaveDiodeBeforeSignIn(@Nullable Context context, @Nullable Intent start) {
        try {
            if (!isSignInHandoff(start)) return false;
            boolean left = leaveDiode(activityOf(context));
            Logger.printDebug(() -> "Get Messenger sign-in handoff (" + shape(start) + ") "
                    + (left ? "gave way to Messenger" : "left to Facebook"));
            return left;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Get Messenger sign-in handoff", failure);
            return false;
        }
    }

    /** Whether [start] is Messenger's sign-in handoff: a {@code fb-messenger-secure://accounts} link. */
    static boolean isSignInHandoff(@Nullable Intent start) {
        Uri link = start == null ? null : start.getData();
        return link != null && SIGN_IN_SCHEME.equals(link.getScheme()) && SIGN_IN_HOST.equals(link.getHost());
    }

    /** Whether [intent] names [app] or resolves to one of its activities. */
    static boolean goesTo(PackageManager packages, @Nullable Intent intent, String app) {
        if (intent == null) return false;
        ComponentName target = intent.getComponent();
        if (target != null) return app.equals(target.getPackageName());
        if (app.equals(intent.getPackage())) return true;
        ResolveInfo resolved = packages.resolveActivity(intent, 0);
        return resolved != null && resolved.activityInfo != null && app.equals(resolved.activityInfo.packageName);
    }

    /** A view of [link] in [app], or null when the app has no handler for it. */
    @Nullable
    private static Intent linkIn(PackageManager packages, String app, @Nullable Uri link) {
        if (link == null || link.getScheme() == null) return null;
        Intent view = new Intent(Intent.ACTION_VIEW, link).setPackage(app);
        return packages.resolveActivity(view, 0) != null ? view : null;
    }

    /**
     * A view in [app] of the chat's link from [intent], or else of the first of [links] it has a
     * handler for, or null when it has one for none.
     */
    @Nullable
    private static Intent chatLink(PackageManager packages, String app, @Nullable Intent intent, @Nullable String... links) {
        Intent open = linkIn(packages, app, intent == null ? null : intent.getData());
        if (links == null) return open;
        for (String link : links) {
            if (open != null) break;
            if (link != null && !link.isEmpty()) open = linkIn(packages, app, Uri.parse(link));
        }
        return open;
    }

    /**
     * What Facebook's launch intent looked like, for the debug log: its action, the link's scheme
     * and host, where it was going, and the names of its extras, never their values.
     */
    private static String shape(@Nullable Intent intent) {
        if (intent == null) return "no intent";
        try {
            StringBuilder out = new StringBuilder("action ").append(intent.getAction());
            Uri data = intent.getData();
            if (data != null) out.append(", link ").append(data.getScheme()).append("://").append(data.getHost());
            ComponentName target = intent.getComponent();
            out.append(", for ").append(target != null ? target.flattenToShortString() : intent.getPackage());
            Bundle extras = intent.getExtras();
            if (extras != null) out.append(", extras ").append(new TreeSet<>(extras.keySet()));
            return out.toString();
        } catch (Throwable unreadable) {
            return "unreadable intent";
        }
    }

    /** Drops the kept Messenger answers, as a new Facebook process starts without them. For tests. */
    static void forgetMessenger() {
        metaMessenger = null;
        messengerCopy = null;
        ownKeyMessenger = null;
        chatsKeptLogged = false;
    }

    /**
     * Injection point for the client capabilities passed to Facebook's MQTT connection. Removes
     * only VOIP while Messenger owns calls. A value that never claimed VOIP is returned untouched,
     * and any failure leaves Facebook's stock capabilities in place.
     */
    public static long clientCapabilities(long capabilities) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if ((capabilities & VOIP_CAPABILITY) == 0L) return capabilities;
            return handOff(CALL_REGISTRATION_LEFT) ? capabilities & ~VOIP_CAPABILITY : capabilities;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger call registration", failure);
            return capabilities;
        }
    }

    /**
     * Injection point, first thing in each push handler that takes VOIP pushes alone. True drops
     * the push. Never throws.
     */
    public static boolean dropCallPush() {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            return handOff(CALL_PUSH_DROPPED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger call pushes", failure);
            return false;
        }
    }

    /**
     * Injection point, first thing in the parser every incoming ring goes through. True answers
     * nothing to ring. Never throws.
     */
    public static boolean dropRing() {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            return handOff(RING_DROPPED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger rings", failure);
            return false;
        }
    }

    /**
     * Injection point, first thing where Facebook hands a chat notification to its notifiers. True
     * when the notification is one of {@link #CHAT_KINDS} and Messenger takes it, so it isn't
     * posted. Never throws.
     *
     * @param notification the MessagingNotification Facebook is about to post
     */
    public static boolean dropChat(@Nullable Object notification) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (notification == null || !isChatKind(notification.getClass().getName())) return false;
            return handOff(CHAT_DROPPED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger chat notifications", failure);
            return false;
        }
    }

    /** Whether a notification of the class named {@code className} is one Messenger posts itself. */
    static boolean isChatKind(@Nullable String className) {
        return className != null && CHAT_KINDS.contains(className);
    }

    /**
     * Injection point, first thing in the method that posts Facebook's push notifications, with the
     * push's type as its payload carried it. True when its kind is one of {@link #CHAT_PUSH_KINDS}
     * and Messenger takes it, so Facebook posts nothing. Every other kind isn't counted. Never
     * throws.
     */
    public static boolean dropChatPush(@Nullable String type) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            String kind = NotificationKinds.kindOf(type);
            if (kind == null || !CHAT_PUSH_KINDS.contains(kind)) return false;
            return handOff(CHAT_DROPPED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger chat pushes", failure);
            return false;
        }
    }

    /**
     * True, counted under {@code what}, while the switch is on and Messenger is installed and enabled.
     * The switch is read first, so nothing is looked up while it's off.
     */
    private static boolean handOff(String what) {
        if (!Utils.settingsReady() || !Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.get()) return false;
        Context context = Utils.getContext();
        if (context == null || !messengerInstalled(context)) {
            HookStatus.counted(FamilyNames.MESSENGER_ICON, NO_MESSENGER);
            return false;
        }
        HookStatus.counted(FamilyNames.MESSENGER_ICON, what);
        return true;
    }

    /**
     * Whether Meta's Messenger, or a copy of it under another package name, is installed and
     * enabled right now. A disabled copy has no launcher entry to find, so it counts as none, like
     * a disabled Meta Messenger.
     */
    static boolean messengerInstalled(Context context) {
        PackageManager packages = context.getPackageManager();
        return MessengerCard.lookUp(packages) || MessengerIcon.copyLaunch(packages, context.getPackageName()) != null;
    }
}
