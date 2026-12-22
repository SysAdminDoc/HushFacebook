/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.preference.Preference;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.misc.MenuOrder;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * The 3-dot menu order rows (#705), one for a post's menu and one for a reel's: the rows each menu
 * can show, the ones on top numbered first. A tap on a row puts it on top, after the ones already
 * there, and a tap on a numbered row moves it up a place, the way Tab order moves a tab. Save keeps
 * the order, As Facebook has it clears that menu's. Each menu asks as it opens, so a change shows
 * on the next one.
 */
@SuppressWarnings("deprecation")
final class MenuOrderRow {
    private MenuOrderRow() { }

    /** The rows' keys, for the settings search. The setting behind both is {@link Settings#MENU_ORDER}. */
    static final String POST_ROW = "action_post_menu_order";
    static final String REEL_ROW = "action_reel_menu_order";

    static Preference row(HushfacebookPreferenceFragment page, Context context, boolean reel) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(reel ? REEL_ROW : POST_ROW);
        row.setTitle(reel ? L10n.t("3-dot menu order for reels") : L10n.t("3-dot menu order for posts"));
        row.setPersistent(false);
        showSaved(row, reel);
        row.setOnPreferenceClickListener(p -> {
            choose(page, context, row, reel);
            return true;
        });
        return row;
    }

    /** The summary of the reel menu's row when [reel], else the post menu's, for the saved [stored]. */
    static String summary(@Nullable String stored, boolean reel) {
        List<String> saved = reel ? MenuOrder.reel(stored) : MenuOrder.post(stored);
        String summary;
        if (saved.isEmpty()) {
            summary = L10n.t("As Facebook has it. Tap to pick the rows that go on top, in the order you want.");
        } else {
            List<String> names = new ArrayList<>();
            for (String kind : saved) names.add(MenuOrder.label(kind, reel));
            summary = L10n.f("On top, in this order: %1$s. Each row moves within its own part of the menu, and the rest "
                    + "keep Facebook's order.", L10n.join(names));
        }
        // The buttons under a held reel take the same order (D#763).
        return reel ? summary + " " + L10n.t("The buttons you get when you hold down a reel follow this order too.") : summary;
    }

    /** Shows the saved order again, after an import or a change here. */
    static void showSaved(@Nullable Preference row, boolean reel) {
        if (row != null) row.setSummary(summary(Settings.MENU_ORDER.savedValue(), reel));
    }

    /** The names the list shows for [shown], the first [listed] numbered. */
    static void fill(CharSequence[] names, List<String> shown, int listed, boolean reel) {
        for (int i = 0; i < names.length; i++) {
            String label = MenuOrder.label(shown.get(i), reel);
            names[i] = i < listed ? (i + 1) + ". " + label : label;
        }
    }

    private static void choose(HushfacebookPreferenceFragment page, Context context, Preference row, boolean reel) {
        String stored = Settings.MENU_ORDER.savedValue();
        List<String> saved = reel ? MenuOrder.reel(stored) : MenuOrder.post(stored);
        List<String> shown = MenuOrder.shown(saved, MenuOrder.choices(reel));
        int[] listed = {saved.size()};
        CharSequence[] names = new CharSequence[shown.size()];
        fill(names, shown, listed[0], reel);
        // Through the page, so it closes with the page's view and takes the screen's colors. The
        // list is the dialog's own, so a tap rewrites the names it reads.
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Tap a row to put it on top. Tap it again to move it up."))
                .setItems(names, null)
                .setPositiveButton(L10n.t("Save"), null)
                .setNeutralButton(L10n.t("As Facebook has it"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getListView().setOnItemClickListener((parent, view, position, id) -> {
            listed[0] = MenuOrder.tap(shown, listed[0], position);
            fill(names, shown, listed[0], reel);
            list.getListView().invalidateViews();
        });
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            if (!save(page, reel, new ArrayList<>(shown.subList(0, listed[0])))) return;
            showSaved(row, reel);
            list.dismiss();
        });
        list.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(button -> {
            if (!save(page, reel, Collections.emptyList())) return;
            showSaved(row, reel);
            list.dismiss();
        });
    }

    /** Saves [order] as the reel menu's list when [reel], else the post menu's, keeping the other's. */
    static boolean save(HushfacebookPreferenceFragment page, boolean reel, List<String> order) {
        String before = Settings.MENU_ORDER.savedValue();
        String stored = reel ? MenuOrder.stored(MenuOrder.post(before), order)
                : MenuOrder.stored(order, MenuOrder.reel(before));
        if (stored.equals(before)) return true;
        Map<Setting<?>, Object> values = new LinkedHashMap<>();
        values.put(Settings.MENU_ORDER, stored);
        try {
            Setting.saveAll(values);
        } catch (java.io.IOException | RuntimeException failure) {
            Logger.printInfo(() -> "3-dot menu order not saved", failure);
            Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
            return false;
        }
        Map<Setting<?>, Object> changed = new LinkedHashMap<>();
        changed.put(Settings.MENU_ORDER, before);
        page.savedTogether(changed);
        return true;
    }
}
