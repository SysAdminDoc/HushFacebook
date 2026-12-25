/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.chats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;

import com.facebook.messaging.business.bizrtc.model.PageMessageNotification;
import com.facebook.messaging.notify.type.NewMessageNotification;
import com.facebook.messaging.rtc.callstatus.notification.MissedCallNotification;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.facebook.notifications.NotificationKinds;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The hooks in Facebook's MQTT call registration, VOIP push handlers, ring parser and chat
 * dispatcher. While Leave calls and chats to Messenger is on and Messenger is installed and
 * enabled, Facebook leaves VOIP registration to Messenger, drops any call work already routed to
 * it and doesn't post Messenger's own kinds of chat notification. Every other time, Facebook keeps
 * its stock capabilities, rings and notifies as it always did.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MessengerHandoffTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String PREFIX = FamilyNames.MESSENGER_ICON + ": ";

    @Before
    public void startClean() {
        MessengerIconForTests.uninstall();
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.resetToDefault();
        Settings.OPEN_CHATS_IN_MESSENGER.resetToDefault();
        MessengerIconForTests.uninstall();
        MessengerHandoff.forgetMessenger();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(PREFIX)) return line;
        }
        return null;
    }

    /** All three hooks, as one incoming call and one message reach Facebook. */
    private static boolean[] callAndMessage() {
        return new boolean[]{
                MessengerHandoff.dropCallPush(),
                MessengerHandoff.dropRing(),
                MessengerHandoff.dropChat(new NewMessageNotification()),
        };
    }

    private static void assertNoneDropped(String why, boolean[] dropped) {
        for (int hook = 0; hook < dropped.length; hook++) {
            assertFalse(why + ": hook " + hook + " dropped Facebook's", dropped[hook]);
        }
    }

    private static void assertAllDropped(String why, boolean[] dropped) {
        for (int hook = 0; hook < dropped.length; hook++) {
            assertTrue(why + ": hook " + hook + " left it to Facebook", dropped[hook]);
        }
    }

    /** Off until it's turned on: with Messenger right there, Facebook still rings and notifies. */
    @Test
    public void theSwitchStartsOffAndFacebookRingsAndNotifies() {
        assertFalse("the switch starts on", Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.get());
        MessengerCardForTests.install(true);
        assertNoneDropped("off", callAndMessage());
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing", statusLine());
    }

    /**
     * On, with Messenger installed and enabled, Facebook drops the call push, has no ring for the
     * call and doesn't post the message or the missed call. Each is counted.
     */
    @Test
    public void onWithMessengerFacebookLeavesCallsAndChatsToIt() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        assertAllDropped("on with Messenger", callAndMessage());
        assertTrue(MessengerHandoff.dropChat(new MissedCallNotification()));
        assertEquals(PREFIX + "invoked 4, 0 found, 0 missing. Counted: "
                + MessengerHandoff.CALL_PUSH_DROPPED + " 1, "
                + MessengerHandoff.RING_DROPPED + " 1, "
                + MessengerHandoff.CHAT_DROPPED + " 2", statusLine());
    }

    /**
     * At the next MQTT connection, the switch removes only VOIP from Facebook's advertised client
     * capabilities. That lets Meta route the incoming call to Messenger instead of sending the one
     * usable ring to Facebook and having the later push hook discard it.
     */
    @Test
    public void onWithMessengerStopsFacebookRegisteringForCalls() {
        long stockCapabilities = Long.MIN_VALUE | 0x217L;
        long withoutVoip = stockCapabilities & ~0x2L;
        assertTrue("the switch doesn't ask for the restart its MQTT registration needs",
                Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.rebootApp);
        MessengerCardForTests.install(true);
        assertEquals("an off switch changed Facebook's capabilities", stockCapabilities,
                MessengerHandoff.clientCapabilities(stockCapabilities));

        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        assertEquals("the VOIP capability stayed registered", withoutVoip,
                MessengerHandoff.clientCapabilities(stockCapabilities));
        assertEquals("a capability set without VOIP changed", withoutVoip,
                MessengerHandoff.clientCapabilities(withoutVoip));
    }

    /** Without Messenger, Facebook keeps its call registration and the report says why. */
    @Test
    public void withoutMessengerFacebookRingsAndNotifies() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        assertNoneDropped("no Messenger", callAndMessage());
        assertEquals("Facebook stopped registering for calls without Messenger", 0x217L,
                MessengerHandoff.clientCapabilities(0x217L));
        assertEquals(PREFIX + "invoked 4, 0 found, 0 missing. Counted: "
                + MessengerHandoff.NO_MESSENGER + " 4", statusLine());
    }

    /** A Messenger turned off in Android's settings gets no pushes, so it counts as none. */
    @Test
    public void aDisabledMessengerIsNoMessenger() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(false);
        assertNoneDropped("Messenger disabled", callAndMessage());
        assertEquals(0x217L, MessengerHandoff.clientCapabilities(0x217L));
    }

    /**
     * Messenger is looked up on every local fallback, never kept: uninstalled or disabled a minute
     * ago, Facebook stops dropping routed call work. A restart refreshes the server registration.
     */
    @Test
    public void messengerGoingAwayGivesTheNextCallBackToFacebook() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        assertTrue(MessengerHandoff.dropRing());
        MessengerCardForTests.uninstall();
        assertFalse("an uninstalled Messenger still took the ring", MessengerHandoff.dropRing());
        MessengerCardForTests.install(false);
        assertFalse("a disabled Messenger still took the ring", MessengerHandoff.dropRing());
        MessengerCardForTests.install(true);
        assertTrue(MessengerHandoff.dropRing());
    }

    /** The local fallback reads the switch live; the setting UI still requests an MQTT restart. */
    @Test
    public void turningTheSwitchOffAppliesToTheNextCall() {
        MessengerCardForTests.install(true);
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        assertTrue(MessengerHandoff.dropCallPush());
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(false);
        assertFalse(MessengerHandoff.dropCallPush());
    }

    /**
     * A Messenger under another package name, HushMessenger installed beside Meta's apps, counts
     * like Meta's own: it gets the same pushes, so Facebook leaves calls and chats to it too (#193,
     * where Facebook and such a copy each notified for one message).
     */
    @Test
    public void aMessengerUnderAnotherPackageNameCountsToo() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerIconForTests.installLauncher(MessengerIconForTests.CLONE_HOME);
        assertAllDropped("only a copy of Messenger", callAndMessage());
        assertEquals("Facebook kept registering for calls beside a copy of Messenger", 0x215L,
                MessengerHandoff.clientCapabilities(0x217L));
        assertEquals(PREFIX + "invoked 4, 0 found, 0 missing. Counted: "
                + MessengerHandoff.CALL_PUSH_DROPPED + " 1, "
                + MessengerHandoff.RING_DROPPED + " 1, "
                + MessengerHandoff.CHAT_DROPPED + " 1, "
                + MessengerHandoff.CALL_REGISTRATION_LEFT + " 1", statusLine());
    }

    /** Another app's launcher entry, one with no Messenger class, is no Messenger. */
    @Test
    public void anotherAppsLauncherEntryIsntMessenger() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerIconForTests.installLauncher(MessengerIconForTests.OTHER_HOME);
        assertNoneDropped("another app", callAndMessage());
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing. Counted: "
                + MessengerHandoff.NO_MESSENGER + " 3", statusLine());
    }

    /**
     * Only the notifications Messenger posts itself are dropped: a Page inbox message, anything
     * else Facebook hands its notifiers, or nothing at all still goes on, and isn't counted.
     */
    @Test
    public void onlyMessengersOwnKindsOfChatNotificationAreDropped() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        assertFalse(MessengerHandoff.dropChat(new PageMessageNotification()));
        assertFalse(MessengerHandoff.dropChat(new Object()));
        assertFalse(MessengerHandoff.dropChat(null));
        assertTrue(MessengerHandoff.dropChat(new NewMessageNotification()));
        assertEquals(PREFIX + "invoked 4, 0 found, 0 missing. Counted: "
                + MessengerHandoff.CHAT_DROPPED + " 1", statusLine());
    }

    /**
     * #193: a message in Facebook's own Chats reaches Facebook as a push typed
     * MESSAGING_IN_BLUE_DIRECT_MESSAGE, posted by the push tray and never handed to the chat
     * dispatcher. With the switch on and a copy of Messenger there, that push and the other chat
     * pushes post nothing, whatever follows the colon and however the type is cased, and each is
     * counted as a chat left to Messenger.
     */
    @Test
    public void facebooksOwnChatPushesAreLeftToMessengerToo() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerIconForTests.installLauncher(MessengerIconForTests.CLONE_HOME);
        assertTrue(MessengerHandoff.dropChatPush("MESSAGING_IN_BLUE_DIRECT_MESSAGE"));
        assertTrue(MessengerHandoff.dropChatPush("messaging_in_blue_subsequent_message:1234"));
        assertTrue(MessengerHandoff.dropChatPush("MSG"));
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing. Counted: "
                + MessengerHandoff.CHAT_DROPPED + " 3", statusLine());
    }

    /**
     * Every other push still posts and isn't counted: a birthday, a Page inbox message, Facebook's
     * own message reminder, a friend request, a type that only starts like a chat kind, one that
     * isn't a constant name, an empty one and none at all.
     */
    @Test
    public void onlyChatPushesAreLeftToMessenger() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        String[] others = {"BIRTHDAY_REMINDER", "PAGE_MESSAGE", "MESSENGER_MESSAGE_REMINDER", "FRIEND", "MSG2",
                "MSG!", "", null};
        for (String type : others) {
            assertFalse(String.valueOf(type), MessengerHandoff.dropChatPush(type));
        }
        assertEquals(PREFIX + "invoked " + others.length + ", 0 found, 0 missing", statusLine());
    }

    /** Off, or on with no Messenger, Facebook posts its chat pushes as it always did. */
    @Test
    public void offOrWithoutMessengerFacebookPostsItsChatPushes() {
        MessengerCardForTests.install(true);
        assertFalse("off", MessengerHandoff.dropChatPush("MESSAGING_IN_BLUE_DIRECT_MESSAGE"));
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.uninstall();
        assertFalse("no Messenger", MessengerHandoff.dropChatPush("MESSAGING_IN_BLUE_DIRECT_MESSAGE"));
        assertEquals(PREFIX + "invoked 2, 0 found, 0 missing. Counted: "
                + MessengerHandoff.NO_MESSENGER + " 1", statusLine());
    }

    /** The chat push kinds are NotificationType constant names, each read as Facebook reads a type. */
    @Test
    public void aChatPushKindIsAConstantName() {
        assertEquals(10, MessengerHandoff.CHAT_PUSH_KINDS.size());
        for (String kind : MessengerHandoff.CHAT_PUSH_KINDS) {
            assertEquals(kind, NotificationKinds.kindOf(kind));
            assertEquals(kind, NotificationKinds.kindOf(kind.toLowerCase(java.util.Locale.ROOT) + ":tail"));
        }
    }

    /** The kinds are matched by the whole class name, never by a part of it. */
    @Test
    public void aChatKindIsItsWholeClassName() {
        assertEquals(5, MessengerHandoff.CHAT_KINDS.size());
        for (String kind : MessengerHandoff.CHAT_KINDS) {
            assertTrue(kind, MessengerHandoff.isChatKind(kind));
            assertFalse(kind + " with more on the end", MessengerHandoff.isChatKind(kind + "2"));
            assertFalse(kind + " without its package", MessengerHandoff.isChatKind(kind.substring(kind.lastIndexOf('.') + 1)));
        }
        assertTrue(MessengerHandoff.isChatKind(NewMessageNotification.class.getName()));
        assertTrue(MessengerHandoff.isChatKind(MissedCallNotification.class.getName()));
        assertFalse(MessengerHandoff.isChatKind(PageMessageNotification.class.getName()));
        assertFalse(MessengerHandoff.isChatKind(null));
        assertFalse(MessengerHandoff.isChatKind(""));
    }

    /** Paused, by the switch or by safe mode, Facebook rings and notifies as it always did. */
    @Test
    public void pausedFacebookRingsAndNotifies() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNoneDropped("paused", callAndMessage());
        assertEquals(0x217L, MessengerHandoff.clientCapabilities(0x217L));
        PauseForTests.pause(HushfacebookPause.Reason.CRASH_LOOP);
        assertNoneDropped("safe mode", callAndMessage());
        assertEquals(0x217L, MessengerHandoff.clientCapabilities(0x217L));
        PauseForTests.resume();
        assertAllDropped("resumed", callAndMessage());
        assertEquals(0x215L, MessengerHandoff.clientCapabilities(0x217L));
    }

    /**
     * A push can reach Facebook before its application's onCreate. Until the settings are ready,
     * Facebook rings and notifies, and nothing is looked up or counted.
     */
    @Test
    public void untilTheSettingsAreReadyFacebookRingsAndNotifies() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        boolean[][] dropped = new boolean[2][];
        long[] capabilities = new long[2];
        SettingsContextRule.withoutContext(() -> dropped[0] = callAndMessage());
        SettingsContextRule.beforeThePauseIsDecided(() -> dropped[1] = callAndMessage());
        SettingsContextRule.withoutContext(() -> capabilities[0] = MessengerHandoff.clientCapabilities(0x217L));
        SettingsContextRule.beforeThePauseIsDecided(() -> capabilities[1] = MessengerHandoff.clientCapabilities(0x217L));
        assertNoneDropped("no context", dropped[0]);
        assertNoneDropped("pause undecided", dropped[1]);
        assertEquals(0x217L, capabilities[0]);
        assertEquals(0x217L, capabilities[1]);
        assertEquals(PREFIX + "invoked 8, 0 found, 0 missing", statusLine());
        assertAllDropped("ready", callAndMessage());
    }

    /**
     * A failure in the hook leaves the call or message to Facebook, never to nobody, and the report
     * names the hook that failed.
     */
    @Test
    public void aFailureLeavesItToFacebookAndTheReportSaysSo() {
        Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER.save(true);
        MessengerCardForTests.install(true);
        AtomicBoolean failing = new AtomicBoolean(false);
        Context app = RuntimeEnvironment.getApplication();
        Utils.setContext(new ContextWrapper(app) {
            @Override
            public PackageManager getPackageManager() {
                if (failing.get()) throw new IllegalStateException("the package manager failed");
                return super.getPackageManager();
            }
        });
        failing.set(true);
        assertEquals("a failed package lookup changed Facebook's registration", 0x217L,
                MessengerHandoff.clientCapabilities(0x217L));
        assertNoneDropped("the package manager failed", callAndMessage());
        List<String> missing = HookStatus.missing(FamilyNames.MESSENGER_ICON);
        assertEquals(missing.toString(), 4, missing.size());
        for (String hook : new String[]{"Messenger call registration", "Messenger call pushes", "Messenger rings",
                "Messenger chat notifications"}) {
            assertTrue(missing + " doesn't name " + hook, missing.stream().anyMatch(line ->
                    line.contains("'" + hook + "' hook (it threw " + IllegalStateException.class.getName() + ")")));
        }
        failing.set(false);
        assertEquals(0x215L, MessengerHandoff.clientCapabilities(0x217L));
        assertAllDropped("the package manager is back", callAndMessage());
    }

    /**
     * Open chats in Messenger (#392): off until it's turned on, so Facebook's chats gate keeps its
     * own answer with Messenger right there. On, with Meta's Messenger installed and enabled, the
     * gate is told the chat opens in Messenger, and that's counted. The switch restarts Facebook.
     */
    @Test
    public void openChatsInMessengerSendsChatsToMessengerOnlyWhileOnWithMessenger() {
        assertFalse("the switch starts on", Settings.OPEN_CHATS_IN_MESSENGER.get());
        assertTrue("the switch doesn't restart Facebook, which keeps its Messenger lookup",
                Settings.OPEN_CHATS_IN_MESSENGER.rebootApp);
        MessengerCardForTests.install(true);
        MessengerHandoff.forgetMessenger();
        assertFalse("an off switch sent a chat to Messenger", MessengerHandoff.chatsInMessenger());
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertTrue("on with Messenger, the chat stayed in Facebook", MessengerHandoff.chatsInMessenger());
        assertEquals(PREFIX + "invoked 2, 0 found, 0 missing. Counted: " + MessengerHandoff.CHATS_LEFT + " 1",
                statusLine());
    }

    /** The copy's chat link handler: Messenger's class for fb-messenger links, under the copy's package. */
    private static final ComponentName CLONE_LINKS =
            new ComponentName(MessengerIconForTests.CLONE_PACKAGE, "com.facebook.messenger.intents.IntentHandlerActivity");

    /** HushMessenger under another package name, with its launcher entry and Messenger's chat link handler. */
    private static void installCopyWithLinks() {
        MessengerIconForTests.installLauncher(MessengerIconForTests.CLONE_HOME);
        ShadowPackageManager packages = Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        packages.addActivityIfNotPresent(CLONE_LINKS);
        IntentFilter links = new IntentFilter(Intent.ACTION_VIEW);
        links.addCategory(Intent.CATEGORY_DEFAULT);
        links.addDataScheme("fb-messenger");
        packages.addIntentFilterForActivity(CLONE_LINKS, links);
    }

    /** Facebook's own Messenger intent for a chat: Meta's Messenger by package, with Facebook's session in it. */
    private static Intent facebooksChatIntent() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("fb-messenger://user/4"))
                .setPackage(MessengerCard.MESSENGER)
                .putExtra("diode_trigger", "profile_message_button")
                .putExtra("session", "Facebook's own");
    }

    /**
     * #614: with only a copy of Messenger installed, HushMessenger under another package name, Open
     * chats in Messenger opens the chat there. The gate sends the chat to Messenger once the build
     * carries the launcher hook, and Facebook's Messenger launch, which only knows Meta's
     * Messenger, opens the same link in the copy instead. None of Facebook's own extras go with it.
     */
    @Test
    public void openChatsInMessengerOpensTheChatInACopyOfMessenger() {
        Context app = RuntimeEnvironment.getApplication();
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installCopyWithLinks();
        assertFalse("without the launcher hook the copy got a chat it can't open",
                MessengerHandoff.chatsInMessenger(false));
        assertTrue("with only a copy, the chat stayed in Facebook", MessengerHandoff.chatsInMessenger(true));

        assertTrue("Facebook's Messenger launch didn't open the copy",
                MessengerHandoff.openInCopy(app, facebooksChatIntent(), "fb-messenger://user/4"));
        Intent started = MessengerIconForTests.nextStarted();
        ComponentName handler = started.getComponent();
        if (handler == null) {
            ActivityInfo resolved = app.getPackageManager().resolveActivity(started, 0).activityInfo;
            handler = new ComponentName(resolved.packageName, resolved.name);
        }
        assertEquals("the chat opened somewhere else", CLONE_LINKS, handler);
        assertEquals(MessengerIconForTests.CLONE_PACKAGE, started.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(started.getData()));
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertTrue("the copy got Facebook's own extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue("an app context started the chat without a task of its own",
                (started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing. Counted: "
                + MessengerHandoff.NO_MESSENGER_FOR_CHATS + " 1, "
                + MessengerHandoff.CHATS_LEFT_TO_COPY + " 1, "
                + MessengerHandoff.OPENED_IN_COPY + " 1", statusLine());
    }

    /**
     * #614: Messenger under Meta's package name that Facebook doesn't count, because it isn't
     * signed with Facebook's key (Meta's own next to a re-signed Facebook, or HushMessenger patched
     * with another key). Facebook's launch then goes to the Play Store page, so the chat opens in
     * that Messenger here, without Facebook's extras. A launch Facebook does aim at Messenger stays
     * Facebook's.
     */
    @Test
    public void aMessengerFacebookDoesntCountStillGetsTheChat() {
        Context app = RuntimeEnvironment.getApplication();
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        ComponentName links = new ComponentName(MessengerCard.MESSENGER, "com.facebook.messenger.intents.IntentHandlerActivity");
        ShadowPackageManager packages = Shadows.shadowOf(app.getPackageManager());
        packages.addActivityIfNotPresent(links);
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme("fb-messenger");
        packages.addIntentFilterForActivity(links, filter);

        assertFalse("Facebook's own launch to Messenger was taken over",
                MessengerHandoff.openInCopy(app, facebooksChatIntent(), null));
        assertEquals("something started", null, MessengerIconForTests.nextStarted());

        Intent store = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + MessengerCard.MESSENGER))
                .putExtra("session", "Facebook's own");
        assertTrue("the Play Store route didn't open Messenger",
                MessengerHandoff.openInCopy(app, store, "fb-messenger://user/4"));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerCard.MESSENGER, started.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(started.getData()));
        assertTrue("Messenger got Facebook's own extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue(MessengerHandoff.openInCopy(app, store, null));
        assertEquals("with no link Messenger's home didn't open", MessengerIconForTests.HOME,
                MessengerIconForTests.nextStarted().getComponent());
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing. Counted: "
                + MessengerHandoff.OPENED_PAST_KEY_CHECK + " 2", statusLine());
    }

    /** A context answering [packageName] as the running app's package, the rest from the test app. */
    private static Context running(String packageName) {
        return new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override
            public String getPackageName() {
                return packageName;
            }
        };
    }

    /**
     * #595: a copy of Facebook (Clone install) opens a chat in the copy of Messenger beside it, even
     * with Meta's Messenger installed and Facebook's own launch aimed at Meta's. Facebook under its
     * own name keeps that launch.
     */
    @Test
    public void aCopyOfFacebookOpensChatsInTheMessengerCopy() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        installCopyWithLinks();
        assertFalse("Facebook under its own name lost its launch to Meta's Messenger",
                MessengerHandoff.openInCopy(running(MessengerIcon.FACEBOOK), facebooksChatIntent(), null));
        assertEquals("something started", null, MessengerIconForTests.nextStarted());

        Context copy = running("com.facebook.katana.hush");
        assertTrue("the copy of Facebook opened Meta's Messenger",
                MessengerHandoff.openInCopy(copy, facebooksChatIntent(), "fb-messenger://user/4"));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerIconForTests.CLONE_PACKAGE, started.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(started.getData()));
        assertTrue("the copy got Facebook's own extras", started.getExtras() == null || started.getExtras().isEmpty());

        Intent store = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + MessengerCard.MESSENGER));
        assertTrue(MessengerHandoff.openInCopy(copy, store, null));
        assertEquals("the Play Store route opened Meta's Messenger", MessengerIconForTests.CLONE_HOME,
                MessengerIconForTests.nextStarted().getComponent());
        assertTrue(statusLine().contains(MessengerHandoff.OPENED_IN_COPY + " 2"));
    }

    /**
     * A Messenger route the copy has no link handler for (Facebook's Play Store page for Messenger,
     * a launch with no link at all) opens the copy's home screen, and the link Facebook passes along
     * counts when the intent has none of its own.
     */
    @Test
    public void aRouteTheCopyCantOpenAsALinkOpensItsHome() {
        Context app = RuntimeEnvironment.getApplication();
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installCopyWithLinks();
        Intent store = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + MessengerCard.MESSENGER));
        assertTrue(MessengerHandoff.openInCopy(app, store, null));
        Intent home = MessengerIconForTests.nextStarted();
        assertEquals(MessengerIconForTests.CLONE_HOME, home.getComponent());
        assertEquals(Intent.ACTION_MAIN, home.getAction());

        Intent bare = new Intent().setClassName(MessengerCard.MESSENGER, "com.facebook.orca.auth.StartScreenActivity");
        assertTrue(MessengerHandoff.openInCopy(app, bare, "fb-messenger://user/4"));
        Intent link = MessengerIconForTests.nextStarted();
        assertEquals(MessengerIconForTests.CLONE_PACKAGE, link.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(link.getData()));
        assertTrue(MessengerHandoff.openInCopy(app, null, null));
        assertEquals(MessengerIconForTests.CLONE_HOME, MessengerIconForTests.nextStarted().getComponent());
    }

    /**
     * Facebook's own launch stays as it was with the switch off, while paused, before settings are
     * ready, with Meta's Messenger installed (Facebook opens that one itself), with no copy, and
     * with no context. Nothing starts from here then.
     */
    @Test
    public void facebooksMessengerLaunchStaysItsOwnUnlessOnlyACopyIsThere() {
        Context app = running(MessengerIcon.FACEBOOK);
        installCopyWithLinks();
        assertFalse("an off switch opened the copy", MessengerHandoff.openInCopy(app, facebooksChatIntent(), null));
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertFalse("no context opened the copy", MessengerHandoff.openInCopy(null, facebooksChatIntent(), null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a pause opened the copy", MessengerHandoff.openInCopy(app, facebooksChatIntent(), null));
        PauseForTests.resume();
        MessengerIconForTests.install();
        assertFalse("Meta's Messenger is right there, yet the copy opened",
                MessengerHandoff.openInCopy(app, facebooksChatIntent(), null));
        assertTrue("with Meta's Messenger the gate didn't send the chat to Messenger",
                MessengerHandoff.chatsInMessenger(true));
        MessengerIconForTests.uninstall();
        assertFalse("no copy, yet something opened", MessengerHandoff.openInCopy(app, facebooksChatIntent(), null));
        assertEquals("something started", null, MessengerIconForTests.nextStarted());
    }

    /** Meta's Messenger with its chat link handler, as installed on a phone. */
    private static void installMessengerWithLinks() {
        MessengerIconForTests.install();
        ShadowPackageManager packages = Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        ComponentName links = new ComponentName(MessengerCard.MESSENGER, "com.facebook.messenger.intents.IntentHandlerActivity");
        packages.addActivityIfNotPresent(links);
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme("fb-messenger");
        packages.addIntentFilterForActivity(links, filter);
    }

    /**
     * One of #614's four phones, with Open chats in Messenger on and Facebook's launch gone to
     * Messenger's Play Store page, as it does beside a Messenger it doesn't count: Messenger under
     * Meta's name when [meta] (Meta's, or HushMessenger patched under that name), HushMessenger under
     * another package name when [copy]. The chat opens in [opensIn], or with null Facebook keeps its
     * own launch and the gate keeps the chat.
     */
    private static void chatOnAPhoneWith(boolean meta, boolean copy, String opensIn) {
        Context app = running(MessengerIcon.FACEBOOK);
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        if (meta) installMessengerWithLinks();
        if (copy) installCopyWithLinks();
        Intent store = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + MessengerCard.MESSENGER));
        String chat = "fb-messenger://user/4";
        String phone = (meta ? "Messenger" : "no Messenger") + (copy ? " and HushMessenger" : "");

        assertEquals(phone + ": the gate", opensIn != null, MessengerHandoff.chatsInMessenger(true));
        assertEquals(phone + ": Facebook's launch", opensIn != null, MessengerHandoff.openInCopy(app, store, chat));
        Intent started = MessengerIconForTests.nextStarted();
        if (opensIn == null) {
            assertEquals(phone + ": something started", null, started);
            return;
        }
        assertEquals(phone, opensIn, started.getPackage());
        assertEquals(phone, chat, String.valueOf(started.getData()));
        assertTrue(phone + " got Facebook's extras", started.getExtras() == null || started.getExtras().isEmpty());
    }

    @Test
    public void aChatOpensInMessengerAlone() {
        chatOnAPhoneWith(true, false, MessengerCard.MESSENGER);
    }

    @Test
    public void aChatOpensInHushMessengerAlone() {
        chatOnAPhoneWith(false, true, MessengerIconForTests.CLONE_PACKAGE);
    }

    /** Both installed: Meta's name goes first. */
    @Test
    public void aChatOpensInMessengerUnderMetasNameBesideHushMessenger() {
        chatOnAPhoneWith(true, true, MessengerCard.MESSENGER);
    }

    @Test
    public void withNoMessengerFacebookKeepsItsLaunch() {
        chatOnAPhoneWith(false, false, null);
    }

    /**
     * #614: the Message button on a friend's or a Page's profile, which hands over the chat's id as a
     * Long. With Open chats in Messenger on it opens that chat in Messenger at its user-thread link,
     * Meta's under its own name here, without anything of Facebook's going along.
     */
    @Test
    public void aProfilesMessageButtonOpensTheChatInMessenger() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installMessengerWithLinks();
        assertTrue("the profile's Message button kept Facebook's chat screen",
                MessengerHandoff.openProfileChat(running(MessengerIcon.FACEBOOK), Long.valueOf(4)));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerCard.MESSENGER, started.getPackage());
        assertEquals("fb-messenger://user-thread/4", String.valueOf(started.getData()));
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertTrue("Messenger got extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT + " 1"));
    }

    /** #614's report: with only HushMessenger under another package name, the button opens the chat there. */
    @Test
    public void aProfilesMessageButtonOpensTheChatInACopyOfMessenger() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installCopyWithLinks();
        assertTrue("the profile's Message button kept Facebook's chat screen",
                MessengerHandoff.openProfileChat(running(MessengerIcon.FACEBOOK), Long.valueOf(100004)));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerIconForTests.CLONE_PACKAGE, started.getPackage());
        assertEquals("fb-messenger://user-thread/100004", String.valueOf(started.getData()));
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT + " 1"));
    }

    /**
     * #595: a copy of Facebook sends a profile's chat to the copy of Messenger beside it first, then
     * to Meta's Messenger, and only then leaves it to Facebook. A copy with no handler for either
     * chat link used to hand the tap straight back to Facebook with Meta's Messenger right there.
     */
    @Test
    public void aCopyOfFacebooksMessageButtonTriesMetasMessengerWhenTheCopyCantOpenTheChat() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installMessengerWithLinks();
        MessengerIconForTests.installLauncher(MessengerIconForTests.CLONE_HOME);
        assertTrue("the copy of Facebook kept its own chat screen with Meta's Messenger able to open the chat",
                MessengerHandoff.openProfileChat(running("com.facebook.katana.hush"), Long.valueOf(4)));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerCard.MESSENGER, started.getPackage());
        assertEquals("fb-messenger://user-thread/4", String.valueOf(started.getData()));
        assertTrue("Messenger got extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT + " 1"));
    }

    /**
     * #614, from PR #732: a profile has no chat list to fall back on. A Messenger with no handler for
     * either chat link used to open at its home screen, its chat list, and the button still answered
     * true, so the tap ended on the inbox, not the person. It answers false now, starts nothing, and
     * Facebook's own route opens the chat.
     */
    @Test
    public void aProfilesMessageButtonKeepsFacebooksChatWhenMessengerCantOpenTheChatLink() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        assertFalse("a Messenger with no chat link opened at its chat list",
                MessengerHandoff.openProfileChat(running(MessengerIcon.FACEBOOK), Long.valueOf(4)));
        assertEquals("something started", null, MessengerIconForTests.nextStarted());
        assertFalse(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT));
    }

    /**
     * #614, from PR #732: a Messenger that has no handler for the user-thread link but takes the
     * user link, the one PR #732's author saw open the right conversation, gets that one.
     */
    @Test
    public void aProfilesMessageButtonFallsBackToTheUserLink() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        ShadowPackageManager packages = Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        ComponentName links = new ComponentName(MessengerCard.MESSENGER, "com.facebook.messenger.intents.IntentHandlerActivity");
        packages.addActivityIfNotPresent(links);
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme("fb-messenger");
        filter.addDataAuthority("user", null);
        packages.addIntentFilterForActivity(links, filter);
        assertTrue("the profile's Message button kept Facebook's chat screen",
                MessengerHandoff.openProfileChat(running(MessengerIcon.FACEBOOK), Long.valueOf(4)));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerCard.MESSENGER, started.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(started.getData()));
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT + " 1"));
    }

    /**
     * The button keeps its own routes, and nothing starts, with the switch off, without Messenger,
     * while paused, with no context, and with an id that isn't a positive number.
     */
    @Test
    public void theProfileMessageButtonKeepsItsRoutesUnlessOnWithMessenger() {
        Context app = running(MessengerIcon.FACEBOOK);
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertFalse("with no Messenger the button left Facebook", MessengerHandoff.openProfileChat(app, Long.valueOf(4)));
        installCopyWithLinks();
        Settings.OPEN_CHATS_IN_MESSENGER.save(false);
        assertFalse("an off switch opened Messenger", MessengerHandoff.openProfileChat(app, Long.valueOf(4)));
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertFalse("no context opened Messenger", MessengerHandoff.openProfileChat(null, Long.valueOf(4)));
        assertFalse("no id opened Messenger", MessengerHandoff.openProfileChat(app, null));
        assertFalse("an id that isn't a number opened Messenger", MessengerHandoff.openProfileChat(app, "4"));
        assertFalse("id 0 opened Messenger", MessengerHandoff.openProfileChat(app, Long.valueOf(0)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a pause opened Messenger", MessengerHandoff.openProfileChat(app, Long.valueOf(4)));
        assertEquals("something started", null, MessengerIconForTests.nextStarted());
        assertFalse(statusLine(), statusLine().contains(MessengerHandoff.PROFILE_CHAT));
    }

    /**
     * Facebook's Get Messenger screen as fb://messaging links, notifications and its chat routes
     * start it, with the chat's link in Facebook's launch extra when there's one.
     */
    private static Activity getMessengerScreen(String link) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("fb://messaging"))
                .setClassName(MessengerIcon.FACEBOOK, "com.facebook.katana.orca.diode.DiodeMessengerActivity")
                .putExtra("diode_trigger", "notification")
                .putExtra("session", "Facebook's own");
        if (link != null) intent.putExtra(MessengerHandoff.LAUNCH_LINK, link);
        return Robolectric.buildActivity(Activity.class, intent).create().get();
    }

    /**
     * #614: Facebook starts its Get Messenger screen straight from fb://messaging links and
     * notifications, never through its two Messenger launches, and next to a re-signed Facebook it
     * counts no Messenger, so the screen said "Install Messenger" with Messenger right there. With
     * Open chats in Messenger on, the screen gives way to that Messenger and finishes, without
     * Facebook's extras.
     */
    @Test
    public void theGetMessengerScreenGivesWayToAMessengerFacebookDidntCount() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        Activity screen = getMessengerScreen(null);
        assertTrue("the Get Messenger screen stayed with Messenger installed", MessengerHandoff.leaveDiode(screen));
        assertTrue("the screen stayed open behind Messenger", screen.isFinishing());
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals("Messenger's home didn't open", MessengerIconForTests.HOME, started.getComponent());
        assertTrue("Messenger got Facebook's own extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.DIODE_LEFT + " 1"));
    }

    /** #614: with only a copy of Messenger, the screen opens the chat's link there. */
    @Test
    public void theGetMessengerScreenOpensTheChatInACopy() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        installCopyWithLinks();
        Activity screen = getMessengerScreen("fb-messenger://user/4");
        assertTrue("the Get Messenger screen stayed with a copy installed", MessengerHandoff.leaveDiode(screen));
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals(MessengerIconForTests.CLONE_PACKAGE, started.getPackage());
        assertEquals("fb-messenger://user/4", String.valueOf(started.getData()));
        assertTrue(screen.isFinishing());
    }

    /** Messenger's sign-in handoff, as Facebook's Get Messenger screen starts it toward Messenger. */
    private static Intent signInHandoff() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("fb-messenger-secure://accounts/fb_session"))
                .setPackage(MessengerCard.MESSENGER)
                .putExtra("session", "Facebook's own");
    }

    /**
     * #614: when Facebook can't see its account in the Messenger installed, its Get Messenger
     * screen starts Messenger's sign-in handoff and counts it as done once Messenger takes it. A
     * Messenger beside a re-signed Facebook closed it at once, so the screen said "please sign
     * into Messenger" with Messenger signed in right there. With Open chats in Messenger on, the
     * screen gives way to Messenger before that start, and Facebook starts nothing.
     */
    @Test
    public void theSignInHandoffGivesWayToMessenger() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerIconForTests.install();
        Activity screen = getMessengerScreen(null);
        assertTrue("Facebook's sign-in handoff went ahead", MessengerHandoff.leaveDiodeBeforeSignIn(screen, signInHandoff()));
        assertTrue("the screen stayed open behind Messenger", screen.isFinishing());
        Intent started = MessengerIconForTests.nextStarted();
        assertEquals("Messenger's home didn't open", MessengerIconForTests.HOME, started.getComponent());
        assertTrue("Messenger got Facebook's own extras", started.getExtras() == null || started.getExtras().isEmpty());
        assertTrue(statusLine(), statusLine().contains(MessengerHandoff.DIODE_LEFT + " 1"));
    }

    /**
     * Any other start the screen makes, a chat link included, stays Facebook's, and so does the
     * handoff while the switch is off or paused, with no screen, or with no Messenger at all.
     */
    @Test
    public void otherGetMessengerStartsStayFacebooks() {
        MessengerIconForTests.install();
        Activity screen = getMessengerScreen(null);
        assertFalse("an off switch skipped the handoff", MessengerHandoff.leaveDiodeBeforeSignIn(screen, signInHandoff()));
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        Intent chat = new Intent(Intent.ACTION_VIEW, Uri.parse("fb-messenger-secure://threads/4")).setPackage(MessengerCard.MESSENGER);
        assertFalse("a chat start was skipped", MessengerHandoff.leaveDiodeBeforeSignIn(screen, chat));
        Intent plain = new Intent(Intent.ACTION_VIEW, Uri.parse("fb-messenger://accounts")).setPackage(MessengerCard.MESSENGER);
        assertFalse("a start outside the secure link was skipped", MessengerHandoff.leaveDiodeBeforeSignIn(screen, plain));
        assertFalse("a start with no link was skipped",
                MessengerHandoff.leaveDiodeBeforeSignIn(screen, new Intent().setPackage(MessengerCard.MESSENGER)));
        assertFalse("no start", MessengerHandoff.leaveDiodeBeforeSignIn(screen, null));
        assertFalse("no screen", MessengerHandoff.leaveDiodeBeforeSignIn(null, signInHandoff()));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a pause skipped the handoff", MessengerHandoff.leaveDiodeBeforeSignIn(screen, signInHandoff()));
        PauseForTests.resume();
        MessengerIconForTests.uninstall();
        assertFalse("no Messenger, yet the handoff was skipped", MessengerHandoff.leaveDiodeBeforeSignIn(screen, signInHandoff()));
        assertFalse(screen.isFinishing());
        assertEquals("something started", null, MessengerIconForTests.nextStarted());
        assertFalse(String.valueOf(statusLine()).contains(MessengerHandoff.DIODE_LEFT));
    }

    /**
     * Off, paused, with no screen, a screen Facebook already finished on its own, or no Messenger
     * at all, the Get Messenger screen is Facebook's and nothing starts from here.
     */
    @Test
    public void theGetMessengerScreenStaysFacebooksOtherwise() {
        MessengerIconForTests.install();
        Activity screen = getMessengerScreen(null);
        assertFalse("an off switch skipped the screen", MessengerHandoff.leaveDiode(screen));
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a pause skipped the screen", MessengerHandoff.leaveDiode(screen));
        PauseForTests.resume();
        assertFalse("no screen", MessengerHandoff.leaveDiode(null));
        Activity finished = getMessengerScreen(null);
        finished.finish();
        assertFalse("a screen Facebook finished opened Messenger as well", MessengerHandoff.leaveDiode(finished));
        MessengerIconForTests.uninstall();
        assertFalse("no Messenger, yet the screen gave way", MessengerHandoff.leaveDiode(screen));
        assertFalse(screen.isFinishing());
        assertEquals("something started", null, MessengerIconForTests.nextStarted());
        assertFalse(String.valueOf(statusLine()).contains(MessengerHandoff.DIODE_LEFT));
    }

    /**
     * #568: a call started from a screen stays in Facebook's own call screen. Facebook's call
     * question sent it to Messenger when the microphone was turned down, and a re-signed Facebook
     * can't see Messenger, so the call opened the Play Store instead. A wrapped screen counts, and
     * a call with the microphone off is counted.
     */
    @Test
    public void aCallFromAScreenStaysInFacebookAndAnOffMicrophoneIsCounted() {
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        assertTrue("a call with the microphone off left Facebook", MessengerHandoff.keepCallInFacebook(screen));
        assertTrue("a call from a wrapped screen left Facebook",
                MessengerHandoff.keepCallInFacebook(new ContextWrapper(screen)));
        Shadows.shadowOf(screen.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        assertTrue("a call with the microphone on left Facebook", MessengerHandoff.keepCallInFacebook(screen));
        assertEquals(PREFIX + "invoked 3, 0 found, 0 missing. Counted: " + MessengerHandoff.CALL_KEPT + " 2",
                statusLine());
    }

    /**
     * With no screen behind the call, while paused, or before the settings are ready, Facebook's
     * call question keeps its own answer.
     */
    @Test
    public void withoutAScreenOrWhilePausedFacebookAnswersItsCallQuestion() {
        assertFalse("no context", MessengerHandoff.keepCallInFacebook(null));
        assertFalse("the application isn't a screen",
                MessengerHandoff.keepCallInFacebook(RuntimeEnvironment.getApplication()));
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused", MessengerHandoff.keepCallInFacebook(screen));
        PauseForTests.resume();
        boolean[] early = new boolean[1];
        SettingsContextRule.withoutContext(() -> early[0] = MessengerHandoff.keepCallInFacebook(screen));
        assertFalse("before the settings are ready", early[0]);
        assertTrue("resumed", MessengerHandoff.keepCallInFacebook(screen));
    }

    /**
     * Without Meta's Messenger, or with it disabled, chats stay in Facebook: there'd be nothing for
     * Facebook to open. The answer is kept for the process, as Facebook asks the gate often.
     */
    @Test
    public void openChatsInMessengerKeepsChatsInFacebookWithoutMessenger() {
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        MessengerCardForTests.uninstall();
        MessengerHandoff.forgetMessenger();
        assertFalse("no Messenger, yet the chat went to it", MessengerHandoff.chatsInMessenger());
        MessengerCardForTests.install(false);
        MessengerHandoff.forgetMessenger();
        assertFalse("a disabled Messenger got the chat", MessengerHandoff.chatsInMessenger());
        assertEquals(PREFIX + "invoked 2, 0 found, 0 missing. Counted: "
                + MessengerHandoff.NO_MESSENGER_FOR_CHATS + " 2", statusLine());
        // Installed later in the same process, the kept answer stands until Facebook restarts.
        MessengerCardForTests.install(true);
        assertFalse("the kept answer was looked up again", MessengerHandoff.chatsInMessenger());
        MessengerHandoff.forgetMessenger();
        assertTrue("a new process didn't find Messenger", MessengerHandoff.chatsInMessenger());
    }

    /**
     * With Open chats in Messenger off, Facebook's question of whether the chats live in Facebook
     * answers yes beside a Messenger signed with this build's own key, the way Facebook answers it
     * beside Meta's Messenger (#668). The switch on, a pause, Messenger with another key and no
     * Messenger keep Facebook's own answer, and the key is looked up once for the process.
     */
    @Test
    public void chatsStayInFacebookBesideAMessengerWithThisKey() {
        String self = Utils.getContext().getPackageName();
        signOwnPackage(self, "0a0b0c0d");
        MessengerCardForTests.install(true);
        MessengerHandoff.forgetMessenger();
        assertTrue("a Messenger with this build's key took the chats", MessengerHandoff.chatsStayInFacebook());
        String status = statusLine();
        assertTrue("not counted: " + status, status != null && status.contains(MessengerHandoff.CHATS_KEPT + " 1"));
        Settings.OPEN_CHATS_IN_MESSENGER.save(true);
        assertFalse("the switch is on, yet the chats stayed", MessengerHandoff.chatsStayInFacebook());
        Settings.OPEN_CHATS_IN_MESSENGER.save(false);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, yet Facebook's answer changed", MessengerHandoff.chatsStayInFacebook());
        PauseForTests.resume();
        // Kept for the process: a Facebook re-signed since still keeps the chats until it restarts.
        signOwnPackage(self, "0e0f");
        assertTrue("the kept answer was looked up again", MessengerHandoff.chatsStayInFacebook());
        MessengerHandoff.forgetMessenger();
        assertFalse("Messenger with another key already leaves the chats in Facebook",
                MessengerHandoff.chatsStayInFacebook());
        MessengerCardForTests.uninstall();
        MessengerHandoff.forgetMessenger();
        assertFalse("no Messenger, yet Facebook's answer changed", MessengerHandoff.chatsStayInFacebook());
        assertFalse(MessengerHandoff.carriesKey(packages(), self));
    }

    private static PackageManager packages() {
        return RuntimeEnvironment.getApplication().getPackageManager();
    }

    /** Installs this app's own package again, signed with [key]. */
    private static void signOwnPackage(String self, String key) {
        PackageInfo own = new PackageInfo();
        own.packageName = self;
        own.signatures = new Signature[]{new Signature(key)};
        own.applicationInfo = new ApplicationInfo();
        own.applicationInfo.packageName = self;
        own.applicationInfo.enabled = true;
        Shadows.shadowOf(packages()).installPackage(own);
    }
}
