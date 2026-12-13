/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.chats;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Appear offline patch asks before Facebook reports your own status (#452).
 *
 * <p>Facebook's Active status setting answers two questions at once: whether others see you as active,
 * and whether you see them. This only answers the first, in the three places Facebook reports you:
 * the presence manager's self-report, the presence stream's write requests, and the MQTT client setting
 * both clients publish when the preference changes. Nothing here is asked about anyone else's status,
 * so the green dots next to your friends keep working.
 *
 * <p>Each hook hands over what Facebook was about to report and gets back what the switch allows. An
 * "available" becomes "unavailable", ACTIVE becomes IDLE (what Facebook writes once the app is in the
 * background), and everything else goes out as it came. Off, paused, before the settings are ready,
 * or when anything in here fails, Facebook's own answer goes out.
 */
public final class AppearOffline {
    /** What the diagnostic report counts each time a report is held back, by where it went out. */
    static final String SELF_REPORT_HELD = "self-report sent as away";
    static final String PRESENCE_WRITE_HELD = "presence stream sent as idle";
    static final String CLIENT_SETTING_HELD = "client setting sent as away";

    private AppearOffline() {
    }

    /** Whether the switch holds your status back now. Never throws. */
    static boolean hidesYou(String where) {
        try {
            return Utils.settingsReady() && Settings.APPEAR_OFFLINE.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.APPEAR_OFFLINE, where, failure);
            return false;
        }
    }

    /**
     * Injection point, at the start of the presence manager's self-report: [available] is the status
     * Facebook is about to hand Mailbox, and the answer is the one that goes.
     */
    public static boolean selfReport(boolean available) {
        HookStatus.invoked(FamilyNames.APPEAR_OFFLINE);
        if (!available || !hidesYou(SELF_REPORT_HELD)) return available;
        HookStatus.counted(FamilyNames.APPEAR_OFFLINE, SELF_REPORT_HELD);
        return false;
    }

    /**
     * Injection point, at the start of the presence stream's write request: [status] is one of
     * Facebook's own PresenceStatus values. ACTIVE goes out as IDLE while the switch is on; any other
     * status goes out as it came.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object presenceWrite(Object status) {
        HookStatus.invoked(FamilyNames.APPEAR_OFFLINE);
        if (!(status instanceof Enum) || !"ACTIVE".equals(((Enum<?>) status).name())) return status;
        if (!hidesYou(PRESENCE_WRITE_HELD)) return status;
        try {
            Object idle = Enum.valueOf((Class) ((Enum<?>) status).getDeclaringClass(), "IDLE");
            HookStatus.counted(FamilyNames.APPEAR_OFFLINE, PRESENCE_WRITE_HELD);
            return idle;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.APPEAR_OFFLINE, PRESENCE_WRITE_HELD, failure);
            return status;
        }
    }

    /**
     * Injection point, right before an MQTT client puts make_user_available_when_in_foreground into
     * the client settings it publishes: [available] is the Active status setting as Facebook read it.
     */
    public static boolean clientSetting(boolean available) {
        HookStatus.invoked(FamilyNames.APPEAR_OFFLINE);
        if (!available || !hidesYou(CLIENT_SETTING_HELD)) return available;
        HookStatus.counted(FamilyNames.APPEAR_OFFLINE, CLIENT_SETTING_HELD);
        return false;
    }
}
