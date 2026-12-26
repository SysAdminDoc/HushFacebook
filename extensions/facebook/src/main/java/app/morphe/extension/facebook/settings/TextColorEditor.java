/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.AlertDialog;
import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.theme.MarkColors;
import app.morphe.extension.facebook.theme.TextColors;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;

/**
 * A Text and splash colors row's editor (#721): the Custom accent's red, green and blue sliders
 * and color code ({@link AccentCustomEditor.Picker}), with Save, Cancel and Facebook's color, which
 * saves the row blank. The row keeps what's saved, so the page notes the restart as it does for a
 * typed Badge color.
 */
@SuppressWarnings("deprecation")
final class TextColorEditor {
    private TextColorEditor() { }

    /** The color the sliders start on: the row's saved color, else Facebook's blue. */
    static int startColor(ValueRows.TextColorRow row) {
        Integer saved = MarkColors.colour(TextColors.setting(row.part).savedValue());
        return saved == null ? AccentCustomEditor.START : saved & 0xFFFFFF;
    }

    /** Opens the editor for [row] through [page], so it closes with the page and takes the screen's colors. */
    @Nullable
    static AlertDialog show(HushfacebookPreferenceFragment page, Context context, ValueRows.TextColorRow row) {
        AccentCustomEditor.Picker picker = new AccentCustomEditor.Picker(context, ScreenColors.current(), startColor(row));
        AlertDialog dialog = page.show(new AlertDialog.Builder(context)
                .setTitle(row.getTitle())
                .setMessage(HushfacebookPreferenceFragment.textColorNote(row.part))
                .setView(picker.view)
                .setPositiveButton(L10n.t("Save"), null)
                .setNeutralButton(L10n.t("Facebook's color"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (dialog == null) return null;
        HushfacebookPreferenceFragment.fitAboveKeyboard(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            String stored = picker.stored();
            if (stored == null) {
                Utils.showToastLong(L10n.t("Type a six-digit color code, like #2ECC71."));
                return;
            }
            if (row.take(stored)) dialog.dismiss();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
            if (row.take("")) dialog.dismiss();
        });
        return dialog;
    }
}
