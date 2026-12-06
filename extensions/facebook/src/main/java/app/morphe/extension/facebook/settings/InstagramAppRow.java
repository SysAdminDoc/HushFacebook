/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.showAllText;

import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.coexist.InstagramApp;
import app.morphe.extension.shared.L10n;

/**
 * The Instagram links open in row under Links and sharing (#679): the app Android picks for
 * instagram.com links, then each installed app that takes them, Instagram's own first. A clone
 * keeps Instagram's name, so each is shown with its package. Its summary follows its value, whoever
 * sets it: the person, the shared page syncing it from the setting, or an import.
 */
final class InstagramAppRow extends ValueRows.PlainSummaryList {
    InstagramAppRow(Context context) {
        super(context);
    }

    /** The row for this phone's apps. */
    static InstagramAppRow of(Context context) {
        return of(context, InstagramApp.installed(context));
    }

    /**
     * The row listing [apps] by package. An app picked before and gone now stays in the list, so the
     * row still shows the choice, and links go to the app Android picks until it's back.
     */
    static InstagramAppRow of(Context context, List<String> apps) {
        InstagramAppRow row = new InstagramAppRow(context);
        row.setKey(Settings.INSTAGRAM_APP.key);
        row.setTitle(L10n.t("Instagram links open in"));
        row.setDialogTitle(L10n.t("Instagram links open in"));
        row.setNegativeButtonText(L10n.t("Cancel"));
        String picked = Settings.INSTAGRAM_APP.savedValue();
        PackageManager packages = context.getPackageManager();
        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        entries.add(L10n.t("The app Android picks"));
        values.add("");
        for (String app : apps) {
            entries.add(L10n.isolate(InstagramApp.label(packages, app)));
            values.add(app);
        }
        if (!picked.isEmpty() && !apps.contains(picked)) {
            entries.add(L10n.f("%1$s (not installed)", L10n.isolate(picked)));
            values.add(picked);
        }
        row.setEntries(entries.toArray(new CharSequence[0]));
        row.setEntryValues(values.toArray(new CharSequence[0]));
        row.setValue(picked);
        return row;
    }

    @Override
    public void setValue(String value) {
        super.setValue(value);
        showSummary();
    }

    void showSummary() {
        CharSequence chosen = getEntry();
        setSummary(chosen == null ? L10n.t("The app Android picks") : chosen);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        showAllText(view);
        ScreenColors.row(view, this);
        view.setAccessibilityDelegate(new SettingsRows.RowSemantics(this, Button.class));
    }

    /** Its list takes the screen's colours, as the other rows' dialogs do. */
    @Override
    protected void showDialog(Bundle state) {
        super.showDialog(state);
        if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
    }
}
