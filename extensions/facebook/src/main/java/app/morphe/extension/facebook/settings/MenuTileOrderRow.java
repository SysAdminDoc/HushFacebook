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
import java.util.List;

import app.morphe.extension.facebook.menu.MenuTiles;
import app.morphe.extension.facebook.misc.MenuOrder;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;

/**
 * Menu tile order (#721): the tiles of Facebook's Menu a person puts first, above Feeds and the rest,
 * in the order they pick. The list shows the tiles this Menu has, the ones put first numbered. A tap
 * on a row puts it after the ones already first, and a tap on a numbered row moves it up a place, as
 * 3-dot menu order does. Save keeps the order, As Facebook has it clears it. The Menu asks each time
 * it builds its tiles, so a change shows the next time it's opened.
 */
@SuppressWarnings("deprecation")
final class MenuTileOrderRow {
    private MenuTileOrderRow() { }

    /** The row's key, for the settings search. The setting behind it is {@link Settings#MENU_TILE_ORDER}. */
    static final String ROW = "action_menu_tile_order";

    static Preference row(HushfacebookPreferenceFragment page, Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(ROW);
        row.setTitle(L10n.t("Menu tile order"));
        row.setPersistent(false);
        showSaved(row);
        row.setOnPreferenceClickListener(p -> {
            choose(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's summary for the tiles [saved] puts first. */
    static String summary(List<String> saved) {
        if (saved.isEmpty()) {
            return L10n.t("As Facebook has it. Tap to pick the tiles that go first, in the order you want.");
        }
        List<String> names = new ArrayList<>();
        for (String key : saved) names.add(MenuTiles.label(key));
        return L10n.f("First, in this order: %1$s. The other tiles keep Facebook's order.", L10n.join(names));
    }

    /** Shows the saved order again, after an import or a change here. */
    static void showSaved(@Nullable Preference row) {
        if (row != null) row.setSummary(summary(MenuTiles.order()));
    }

    /** The names the list shows for [shown], the first [listed] numbered. */
    static void fill(CharSequence[] names, List<String> shown, int listed) {
        for (int i = 0; i < names.length; i++) {
            String label = MenuTiles.label(shown.get(i));
            names[i] = i < listed ? (i + 1) + ". " + label : label;
        }
    }

    private static void choose(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> saved = MenuTiles.order();
        List<String> shown = MenuOrder.shown(saved, MenuTiles.orderChoices());
        int[] listed = {saved.size()};
        CharSequence[] names = new CharSequence[shown.size()];
        fill(names, shown, listed[0]);
        // Through the page, so it closes with the page's view and takes the screen's colors. The
        // list is the dialog's own, so a tap rewrites the names it reads.
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Tap a tile to put it first. Tap it again to move it up."))
                .setItems(names, null)
                .setPositiveButton(L10n.t("Save"), null)
                .setNeutralButton(L10n.t("As Facebook has it"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getListView().setOnItemClickListener((parent, view, position, id) -> {
            listed[0] = MenuOrder.tap(shown, listed[0], position);
            fill(names, shown, listed[0]);
            list.getListView().invalidateViews();
        });
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            if (!save(new ArrayList<>(shown.subList(0, listed[0])))) return;
            showSaved(row);
            list.dismiss();
        });
        list.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(button -> {
            if (!save(Collections.emptyList())) return;
            showSaved(row);
            list.dismiss();
        });
    }

    /** Saves [order], saying so in a toast when it doesn't fit or isn't kept. */
    static boolean save(List<String> order) {
        MenuTiles.Hidden saved = MenuTiles.putFirst(order);
        if (saved == MenuTiles.Hidden.NO_ROOM) {
            Utils.showToastLong(L10n.t("This list needs more room than it has. Shorten it, then save again."));
            return false;
        }
        if (saved == MenuTiles.Hidden.NOT_STORED) {
            Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
            return false;
        }
        return true;
    }
}
