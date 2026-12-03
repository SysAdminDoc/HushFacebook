/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.facebook.reels.PostTextSelect;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsEntry;
import app.morphe.extension.facebook.settings.ShimmerTitle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What Hold the Home tab to pick a post age does (#669): a long press on the Home tab shows Hide
 * posts older than's ages in a list over the feed, the one in use checked, so the age changes
 * without a trip to the settings.
 *
 * <p>{@link HomeTabHold} hands it the press. A pick saves the age, names it in a toast, and when it
 * changed, taps the Home tab for you: Facebook's own tap there takes Home to the top and loads it
 * again, and the feed's filter reads the new age as the posts come in. With Hold the Home tab for
 * Hushfacebook settings on too, the list's last row opens the settings, so neither switch hides
 * the other. The list only comes with Hide posts by words in the build, since that patch keeps the
 * age.
 */
public final class HomeTabAges {
    /** Counted under the patch's name each time the list opened. */
    static final String SHOWN = "post ages listed from the Home tab";

    /** Counted under the patch's name each time an age was picked from it. */
    static final String PICKED = "post age picked from the Home tab";

    private static final String HOOK = "Home tab post ages";
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    private HomeTabAges() { }

    /** Whether a long press on Home shows the list: the switch on and the age's patch in the build. */
    static boolean on() {
        return Settings.HOME_TAB_POST_AGE.get() && PatchFamily.POST_WORDS.inBuild();
    }

    /**
     * Shows the list over the screen the Home [tab] is in, with the settings' row last when
     * [withSettings]. False when the tab isn't in a live activity, which leaves the press to
     * Facebook. Never throws.
     */
    static boolean show(View tab, boolean withSettings) {
        try {
            Activity activity = activityOf(tab.getContext());
            if (activity == null || activity.isFinishing()) {
                Logger.printDebug(() -> "Hold the Home tab: no screen to list the post ages on");
                return false;
            }
            PostAge[] ages = PostAge.values();
            String[] labels = new String[ages.length + (withSettings ? 1 : 0)];
            for (int i = 0; i < ages.length; i++) labels[i] = HushfacebookPreferenceFragment.postAgeLabel(ages[i]);
            if (withSettings) labels[ages.length] = L10n.t(activity, "Hushfacebook settings");
            AlertDialog dialog = new AlertDialog.Builder(activity, PostTextSelect.dark(activity)
                    ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                    : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(L10n.t(activity, "Hide posts older than"))
                    .setSingleChoiceItems(labels, Settings.HIDE_POSTS_OLDER_THAN.get().ordinal(), (box, which) -> {
                        box.dismiss();
                        if (which < ages.length) {
                            pick(tab, ages[which]);
                        } else {
                            openSettings(tab);
                        }
                    })
                    .create();
            dialog.show();
            ShimmerTitle.wearTitleOf(dialog);
            HookStatus.bound(FAMILY, HOOK);
            HookStatus.counted(FAMILY, SHOWN);
            Logger.printDebug(() -> "Hold the Home tab: the post ages are listed");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }

    /**
     * [age] picked from the list over the Home [tab]: saved, named in a toast, and when it changed,
     * Home tapped so Facebook takes it to the top and loads it again. Never throws.
     */
    static void pick(View tab, PostAge age) {
        try {
            PostAge before = Settings.HIDE_POSTS_OLDER_THAN.get();
            if (!Settings.HIDE_POSTS_OLDER_THAN.save(age)) {
                Logger.printInfo(() -> "Hold the Home tab: " + age + " couldn't be saved, so the post age stays " + before);
                Utils.showToastShort(L10n.t(tab.getContext(), "Couldn't save the change. Try again."));
                return;
            }
            HookStatus.counted(FAMILY, PICKED);
            Utils.showToastShort(L10n.f(tab.getContext(), "Post age: %1$s", HushfacebookPreferenceFragment.postAgeLabel(age)));
            if (age == before) {
                Logger.printDebug(() -> "Hold the Home tab: " + age + " was already the post age");
                return;
            }
            Logger.printDebug(() -> "Hold the Home tab: the post age is " + age + " now, so Home loads again");
            tab.performClick();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** The list's settings row: the settings open the way a hold on Home opens them without the list. */
    static void openSettings(View tab) {
        try {
            if (SettingsEntry.requestFromLongPress(tab, "the Home tab's list")) HookStatus.counted(FAMILY, HomeTabHold.OPENED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 8; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
