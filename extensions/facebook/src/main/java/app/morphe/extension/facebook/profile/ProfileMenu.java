/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The rows of your profile's three-dot menu (#564), for the Hide profile notes patch.
 *
 * <p>The three dots on your own profile open a menu Facebook builds natively from the profile's
 * actions, each with a type it names in GraphQL: META_ONE or META_VERIFIED for Show your profile is
 * verified, PROFESSIONAL_MODE_ONBOARDING for Turn on professional mode, and so on. The list goes to
 * the menu section's data builder, once flat and once per category, and the patch hands each one to
 * {@link #rows} on its way there. While a switch is on, the answer leaves those rows out, so they're
 * never drawn. Only rows are left out; nothing tells Facebook the account is verified or
 * professional, and Turn off professional mode stays.
 *
 * <p>It fails open: switches off, a pause, settings that aren't ready, a row whose type can't be
 * read, or any failure in here, and the list goes back as Facebook made it.
 */
public final class ProfileMenu {
    /** The diagnostic counter route: the menu rows left out. */
    static final String ROUTE = "Profile menu";

    /** The types of the Meta Verified offer's row, Show your profile is verified. */
    private static final String[] VERIFIED_TYPES = {"META_ONE", "META_VERIFIED"};

    /** The types of Turn on professional mode. Turn off professional mode (PROFESSIONAL_MODE_ROLLBACK) stays. */
    private static final String[] PROFESSIONAL_TYPES = {"PROFESSIONAL_MODE_ONBOARDING", "PROFESSIONAL_MODE_ONBOARDING_UPSELL"};

    /** What a left-out row is counted under. */
    static final String VERIFIED_REASON = "Meta Verified row";
    static final String PROFESSIONAL_REASON = "professional mode row";

    /** What {@link #typeOf} answers before the patch fills it, for tests. */
    @Nullable
    static Map<Object, String> typesForTests;

    private ProfileMenu() {
    }

    /**
     * Injection point, the list on its way to the menu section's data builder: [rows] as they are,
     * or without the rows a switch hides, in Facebook's order. Never throws.
     */
    @Nullable
    public static List<?> rows(@Nullable List<?> rows) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_NOTES);
            if (rows == null || rows.isEmpty() || !Utils.settingsReady()) return rows;
            boolean verified = Settings.HIDE_PROFILE_MENU_VERIFIED.get();
            boolean professional = Settings.HIDE_PROFILE_MENU_PROFESSIONAL.get();
            if (!verified && !professional) return rows;
            List<Object> kept = null;
            List<String> seen = new ArrayList<>();
            int verifiedRows = 0;
            int professionalRows = 0;
            for (int index = 0, size = rows.size(); index < size; index++) {
                Object row = rows.get(index);
                String type = row == null ? null : typeOf(row);
                seen.add(String.valueOf(type));
                boolean hide = false;
                if (verified && is(type, VERIFIED_TYPES)) {
                    verifiedRows++;
                    hide = true;
                } else if (professional && is(type, PROFESSIONAL_TYPES)) {
                    professionalRows++;
                    hide = true;
                }
                if (hide) {
                    if (kept == null) kept = new ArrayList<>(rows.subList(0, index));
                } else if (kept != null) {
                    kept.add(row);
                }
            }
            Logger.printDebug(() -> "Profile menu: rows " + seen);
            if (kept == null) return rows;
            if (verifiedRows > 0) FeedFilterCounters.removed(ROUTE, verifiedRows, VERIFIED_REASON);
            if (professionalRows > 0) FeedFilterCounters.removed(ROUTE, professionalRows, PROFESSIONAL_REASON);
            return kept;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_NOTES, "profile menu rows", failure);
            Logger.printException(() -> "Profile menu: could not read the menu's rows", failure);
            return rows;
        }
    }

    private static boolean is(@Nullable String type, String[] types) {
        if (type == null) return false;
        for (String one : types) {
            if (one.equals(type)) return true;
        }
        return false;
    }

    /**
     * Filled in by the patch: [row]'s type, read with the static Facebook reads it with, straight off
     * a row or off the row a category's item wraps, else null. Answers from {@link #typesForTests}
     * until filled.
     */
    @Nullable
    public static String typeOf(Object row) {
        Map<Object, String> types = typesForTests;
        return types == null ? null : types.get(row);
    }
}
