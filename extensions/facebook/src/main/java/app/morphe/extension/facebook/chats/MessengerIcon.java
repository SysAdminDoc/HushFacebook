/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.chats;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.coexist.FamilySignatureTrust;
import app.morphe.extension.facebook.misc.OpenScreen;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Open Messenger from the top bar patch asks before Facebook handles a tap on its
 * Messenger icon.
 *
 * <p>The icon at the top of the feed and of the other tabs opens Facebook's own Chats. The patch
 * runs {@link #open} first in the icon's tap, and in the Messenger button handler the older title
 * bar shares with it. While the switch is on and Messenger is installed, a tap starts Messenger's
 * launcher entry, the intent its home screen icon sends, and Facebook's own handling is skipped.
 * Without Meta's Messenger, a copy installed under another package name, as HushMessenger's
 * install beside Meta's apps makes, opens instead (see {@link #messengerLaunch}). Any app may start
 * a launcher entry, so nothing about the key Messenger is signed with matters.
 *
 * <p>With the switch off, a Messenger under Meta's own package name that carries none of Meta's
 * certificates, as HushMessenger installed in place of Meta's does, is opened the same way (#292).
 * Facebook hands the tap only to a Meta-signed Messenger, so it turned that one down and the icon did
 * nothing. A copy of Facebook with a copy of Messenger installed beside Meta's opens the copy too
 * ({@link #passesOverCopy}, #595): Facebook would hand that tap to Meta's Messenger. A Messenger
 * carrying this build's own key is the exception: while Open chats in Messenger is off the chats stay
 * in Facebook beside it, so the tap is Facebook's and opens them there (discussion 668).
 *
 * <p>It fails open: with the switch off and Meta's Messenger or none, a pause, settings that aren't ready, a long press (Facebook
 * has its own use for that), no Messenger with a launcher entry, a start Messenger turns down, or
 * any failure in here, Facebook handles the tap as it always did.
 *
 * <p>A long press comes in two ways. Where Facebook gives the icon a long-click listener, which a
 * MobileConfig flag decides, the tap is told so. Where it doesn't, the top bar takes a press held on
 * the icon as a plain tap once the finger lifts, and Facebook opens Chats for it. The tap can't tell
 * that one apart, so the patch also hands {@link #touch} every touch on a Facebook screen before
 * Facebook sees it. A tap that comes as the release of a finger held past the long-press time,
 * timed from that finger's own landing whatever other fingers do, is left to Facebook too.
 */
public final class MessengerIcon {
    /** Counted under the patch's name when a tap opened Messenger. */
    static final String OPENED = "opened Messenger";

    /** Counted when, with the switch off, a tap opened a re-signed Messenger Facebook would turn down. */
    static final String OPENED_RESIGNED = "opened a re-signed Messenger";

    /**
     * Counted when, with the switch off, a copy of Facebook opened a copy of Messenger where Facebook
     * would have opened Meta's Messenger installed beside it (#595).
     */
    static final String OPENED_COPY = "opened the Messenger copy over Meta's";

    /**
     * Counted when, with the switch off, a tap was left to Facebook's own chats because they stay in
     * Facebook beside a Messenger carrying this build's key ({@link MessengerHandoff#chatsStayInFacebook}).
     */
    static final String CHATS_HERE = "left to Facebook's chats beside a Messenger with this key";

    /** Facebook's own package name. Running under any other, this is a copy of Facebook (#595). */
    static final String FACEBOOK = "com.facebook.katana";

    /** Counted when the switch was on but no enabled Messenger had a launcher entry to start. */
    static final String NO_MESSENGER = "no Messenger to open";

    /** Counted when Android or Messenger turned the start down. */
    static final String REFUSED = "Messenger refused to start";

    /** Counted when a long press was left to Facebook while the switch was on. */
    static final String LONG_PRESS = "long press left to Facebook";

    /** How soon after a held finger lifts a tap still counts as its release. */
    static final long RELEASE_WINDOW_MS = 500;

    /** The source every event of this hook carries in the diagnostic report. */
    private static final String SOURCE = "MessengerIcon";

    /**
     * How soon after a counted ask another one, with no finger landing or lifting between, is the
     * same tap asking again from the Messenger button handler. That ask comes straight after, and
     * no second tap comes this quickly.
     */
    static final long SAME_TAP_MS = 250;

    private static final long NONE = Long.MIN_VALUE;

    /** When the hook saw the last finger lift after a long press, on the uptime clock, or NONE. */
    private static volatile long heldReleaseSeenAt = NONE;

    /**
     * When each finger now down landed, by pointer id (0 to 31), on the event clock, or NONE. Main
     * thread only, as the dispatch is, and made once so a touch allocates nothing.
     */
    private static final long[] downAt = new long[32];

    /** When a decline was last counted, on the uptime clock, or NONE. Main thread only. */
    private static long declineCountedAt = NONE;

    static {
        Arrays.fill(downAt, NONE);
    }

    private MessengerIcon() {
    }

    /**
     * Injection point, first thing in FbFragmentActivity.dispatchTouchEvent: notes when a finger
     * lifts after staying down for the long-press time, and forgets it when a new gesture starts or
     * one is called off. It only reads the event. Never throws.
     */
    public static void touch(@Nullable MotionEvent event) {
        try {
            if (event == null) return;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_CANCEL) {
                Arrays.fill(downAt, NONE);
                heldReleaseSeenAt = NONE;
                declineCountedAt = NONE;
                if (action == MotionEvent.ACTION_CANCEL) return;
                HookStatus.bound(FamilyNames.MESSENGER_ICON, "touches");
            }
            boolean landed = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN;
            if (!landed && action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_POINTER_UP) return;
            int pointer = event.getPointerId(event.getActionIndex());
            if (pointer < 0 || pointer >= downAt.length) return;
            // A finger landing or lifting makes the next ask another tap's.
            declineCountedAt = NONE;
            if (landed) {
                downAt[pointer] = event.getEventTime();
                return;
            }
            // Each finger is timed from its own landing: a lift's getDownTime() is when the
            // gesture's first finger went down, another finger's once two are down. A lift whose
            // landing the hook missed is timed from that, which leaves the doubt to Facebook.
            long down = downAt[pointer];
            downAt[pointer] = NONE;
            if (down == NONE) down = event.getDownTime();
            // The latest lift decides, as the tap it makes is the next thing to ask. Held for as long
            // as the events say, but timed from when the lift got here, so a busy main thread that
            // hands it on late doesn't push the tap out of the window.
            boolean held = event.getEventTime() - down >= ViewConfiguration.getLongPressTimeout();
            heldReleaseSeenAt = held ? SystemClock.uptimeMillis() : NONE;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger icon touches", failure);
        }
    }

    /**
     * Counts why a tap was left to Facebook, once per tap, and says whether it did. Where MobileConfig
     * sends the tap on to the Messenger button handler, that handler's hook asks again straight
     * after and gets the same answer, with no finger landing or lifting between.
     */
    private static boolean countDecline(String why) {
        long now = SystemClock.uptimeMillis();
        long last = declineCountedAt;
        declineCountedAt = now;
        if (last != NONE && now >= last && now - last <= SAME_TAP_MS) return false;
        HookStatus.counted(FamilyNames.MESSENGER_ICON, why);
        return true;
    }

    /** Whether a finger held past the long-press time lifted no more than the window before {@code now}. */
    private static boolean heldPressJustLifted(long now) {
        long at = heldReleaseSeenAt;
        return at != NONE && now >= at && now - at <= RELEASE_WINDOW_MS;
    }

    /**
     * Injection point, first thing in the icon's tap. True when Messenger was started, so Facebook
     * skips its own handling of the tap. Never throws.
     *
     * @param context   what Facebook would start Chats from
     * @param longPress whether the icon was long-pressed rather than tapped
     */
    public static boolean open(@Nullable Context context, boolean longPress) {
        try {
            HookStatus.invoked(FamilyNames.MESSENGER_ICON);
            if (context == null) return false;
            if (!Utils.settingsReady()) return false;
            // With the switch off the tap is Facebook's, unless it would hand the tap to the wrong
            // Messenger: a re-signed one, which Facebook turns down so the icon does nothing (#292),
            // or, in a copy of Facebook, Meta's Messenger with a copy of Messenger right beside it (#595).
            // A Messenger carrying this build's key, as one patched in Morphe Manager does, is
            // re-signed too, but with Open chats in Messenger off the chats stay in Facebook beside
            // it, so the tap stays Facebook's and opens them there (discussion 668).
            String opened = OPENED;
            if (!Settings.OPEN_MESSENGER_APP.get()) {
                if (MessengerHandoff.keepsChatsBesideOwnKey()) {
                    countDecline(CHATS_HERE);
                    return false;
                }
                PackageManager packages = context.getPackageManager();
                if (FamilySignatureTrust.isResigned(packages, MessengerCard.MESSENGER)) {
                    opened = OPENED_RESIGNED;
                } else if (passesOverCopy(packages, context.getPackageName())) {
                    opened = OPENED_COPY;
                } else {
                    return false;
                }
            }
            if (longPress || heldPressJustLifted(SystemClock.uptimeMillis())) {
                countDecline(LONG_PRESS);
                return false;
            }
            Intent launch = messengerLaunch(context.getPackageManager(), context.getPackageName());
            if (launch == null) {
                countDecline(NO_MESSENGER);
                return false;
            }
            try {
                OpenScreen.start(context, launch);
            } catch (ActivityNotFoundException | SecurityException refused) {
                // Messenger went away since the lookup, or the start was refused. Only the class is
                // reported: the exception's own text quotes the intent.
                if (!countDecline(REFUSED)) return false;
                final String kind = refused.getClass().getSimpleName();
                Logger.diagnosticError(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "Messenger didn't start (" + kind + "). Facebook's Chats opens instead.", null);
                return false;
            }
            HookStatus.counted(FamilyNames.MESSENGER_ICON, opened);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSENGER_ICON, "Messenger icon", failure);
            return false;
        }
    }

    /**
     * The launcher entry a tap starts, or null when there's no Messenger to open. Messenger's own
     * comes first: null from Android unless it's installed, enabled and has a MAIN/LAUNCHER (or
     * INFO) activity, and with FLAG_ACTIVITY_NEW_TASK, so Messenger opens in its own task. Without
     * it, the first launcher entry of another app whose activity is one of Messenger's classes, in a
     * task of its own too: HushMessenger installed beside Meta's apps takes another package name
     * ({@code com.facebook.orca.hush} unless the user picks one) and keeps Messenger's class names.
     * Facebook sees launcher entries through its manifest's plain launcher query.
     *
     * <p>A copy of Facebook, running under another package name than {@link #FACEBOOK} as Clone
     * install makes it, goes with a copy of Messenger: there the copy comes first and Meta's
     * Messenger only when there's no copy (#595). Someone who cloned both apps wants the two copies
     * talking to each other, and the original Messenger opened from the cloned Facebook instead.
     */
    @Nullable
    static Intent messengerLaunch(PackageManager packages, @Nullable String self) {
        if (isFacebookCopy(self)) {
            Intent copy = copyLaunch(packages, self);
            if (copy != null) return copy;
        }
        Intent launch = packages.getLaunchIntentForPackage(MessengerCard.MESSENGER);
        return launch != null ? launch : copyLaunch(packages, self);
    }

    /**
     * Whether Facebook, running as [self], would pass over a copy of Messenger with the switch off:
     * [self] is a copy of Facebook, and Meta's Messenger, which Facebook hands the tap to, is
     * installed beside a copy. Without Meta's Messenger, Facebook opens its own Chats, and that stays.
     */
    static boolean passesOverCopy(PackageManager packages, @Nullable String self) {
        return isFacebookCopy(self) && packages.getLaunchIntentForPackage(MessengerCard.MESSENGER) != null
                && copyLaunch(packages, self) != null;
    }

    /** Whether [self], the running app's package, is a copy of Facebook under another name. */
    static boolean isFacebookCopy(@Nullable String self) {
        return self != null && !self.isEmpty() && !FACEBOOK.equals(self);
    }

    /**
     * The launcher entry of a Messenger installed under another package name, or null: the first
     * one, not [self]'s and not Meta's Messenger itself, whose activity is one of Messenger's
     * classes, in a task of its own.
     */
    @Nullable
    static Intent copyLaunch(PackageManager packages, @Nullable String self) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> entries = packages.queryIntentActivities(home, 0);
        if (entries == null) return null;
        for (ResolveInfo entry : entries) {
            ActivityInfo activity = entry == null ? null : entry.activityInfo;
            if (activity == null || activity.packageName == null || activity.name == null) continue;
            if (activity.packageName.equals(self) || activity.packageName.equals(MessengerCard.MESSENGER)
                    || !activity.name.startsWith(MessengerCard.MESSENGER + ".")) continue;
            return new Intent(home).setClassName(activity.packageName, activity.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        return null;
    }
}
