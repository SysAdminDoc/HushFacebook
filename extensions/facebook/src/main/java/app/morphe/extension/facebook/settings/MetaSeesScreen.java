/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.settings.SettingsRows.Toggle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The Switches Meta can see row at the end of the main page and the list it opens (#691): every
 * switch {@link MetaSees} marks with the red "!", once each, with the page it sits on as its line.
 * A switch here is the page's own setting, so turning it on or off here does so everywhere, and its
 * row on the page follows. A build with none of those switches gets no row.
 */
@SuppressWarnings("deprecation") // Framework preferences, as the rest of the screen.
final class MetaSeesScreen {
    /** The row's key, for the settings search. No setting is behind it. */
    static final String ROW = "action_meta_sees_switches";

    private MetaSeesScreen() {
    }

    /** The row, or null when [screen] holds no marked switch, so the list would be empty. */
    @Nullable
    static Preference row(HushfacebookPreferenceFragment page, PreferenceGroup screen, Context context) {
        if (!holdsMarked(screen)) return null;
        Row row = new Row(context);
        row.setKey(ROW);
        row.setTitle(L10n.t("Switches Meta can see"));
        row.setSummary(L10n.t("Every switch with the red !, and the page it's on. Turn one on or off here and it changes everywhere."));
        row.setPersistent(false);
        // White on the red tile the bottom of the main page gives it (SettingsNavigation.tileColor).
        row.setIcon(new MetaSees.Bang(Color.WHITE, dp(context, 24)));
        row.setOnPreferenceClickListener(p -> {
            show(page, context);
            return true;
        });
        return row;
    }

    /** Whether [group] holds a switch {@link MetaSees} marks, at any depth. */
    private static boolean holdsMarked(PreferenceGroup group) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference preference = group.getPreference(i);
            if (preference instanceof PreferenceGroup ? holdsMarked((PreferenceGroup) preference)
                    : preference instanceof Toggle && MetaSees.marked(preference)) return true;
        }
        return false;
    }

    /**
     * The marked switches on [screen], in the page's order, each once: a fresh row with the page's
     * title, the name of the page it sits on as its line, and the red "!". One the page shows
     * greyed out, under a switch that's off, is greyed here too.
     */
    static List<Toggle> marked(Context context, PreferenceGroup screen) {
        List<Toggle> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int red = MetaSees.red(ScreenColors.current());
        int size = dp(context, 24);
        for (int i = 0; i < screen.getPreferenceCount(); i++) {
            Preference section = screen.getPreference(i);
            if (section instanceof PreferenceCategory) {
                collect(context, (PreferenceGroup) section, section.getTitle(), red, size, seen, found);
            }
        }
        return found;
    }

    private static void collect(Context context, PreferenceGroup group, CharSequence pageName, int red, int size,
                                Set<String> seen, List<Toggle> found) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference preference = group.getPreference(i);
            if (preference instanceof PreferenceGroup) {
                collect(context, (PreferenceGroup) preference, pageName, red, size, seen, found);
                continue;
            }
            if (!(preference instanceof Toggle) || !MetaSees.marked(preference)) continue;
            BooleanSetting setting = FavoriteSwitchesScreen.settingOf(preference);
            if (setting == null || !seen.add(setting.key)) continue;
            Toggle copy = new Toggle(context);
            copy.setKey(setting.key);
            copy.setTitle(preference.getTitle());
            copy.setSummary(pageName);
            copy.setPersistent(false);
            copy.setChecked(setting.savedValue());
            copy.setEnabled(preference.isEnabled());
            copy.setIcon(new MetaSees.Bang(preference.isEnabled() ? red : ScreenColors.half(red), size));
            found.add(copy);
        }
    }

    /**
     * The switches Meta can see on [screen] that are on now, each once, in the page's order: what
     * Turn them all off on the Switches Meta can see list turns off (#691).
     */
    static List<BooleanSetting> switchesOn(Context context, PreferenceGroup screen) {
        List<BooleanSetting> on = new ArrayList<>();
        for (Toggle row : marked(context, screen)) {
            BooleanSetting setting = FavoriteSwitchesScreen.settingOf(row);
            if (setting != null && setting.savedValue()) on.add(setting);
        }
        return on;
    }

    /** Turns [row]'s setting to [on], which the page's own row follows, and shows the switch to match. */
    static void flip(Toggle row, boolean on) {
        BooleanSetting setting = FavoriteSwitchesScreen.settingOf(row);
        if (setting == null) return;
        setting.save(on);
        row.setChecked(on);
        FavoriteSwitchesScreen.noteTurned(row.getContext(), setting.key, on);
        Logger.printDebug(() -> "Switches Meta can see: " + setting.key + " turned " + (on ? "on" : "off"));
    }

    /** The list, through the page, so it closes with the page's view and takes the screen's colors. */
    @Nullable
    static AlertDialog show(HushfacebookPreferenceFragment page, Context context) {
        PreferenceGroup screen = page.getPreferenceScreen();
        List<Toggle> rows = screen == null ? new ArrayList<>() : marked(context, screen);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        ListView list = new ListView(context);
        list.setDivider(null);
        list.setAdapter(new Listing(rows));
        list.setOnItemClickListener((parent, view, position, id) -> {
            Toggle row = rows.get(position);
            if (!row.isEnabled()) return;
            flip(row, !row.isChecked());
            ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        });
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // The list's one action (#691), which the risk notice held before it came down to one line.
        return page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Switches Meta can see"))
                .setView(content)
                .setNeutralButton(L10n.t("Turn them all off"), (shown, which) -> {
                    if (page.navigation != null) page.navigation.turnOffMetaSees();
                })
                .setPositiveButton(L10n.t("OK"), null));
    }

    /** The switches, each drawn by its own preference, so it looks as it does on the page. */
    private static final class Listing extends BaseAdapter {
        private final List<Toggle> rows;

        Listing(List<Toggle> rows) {
            this.rows = rows;
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Toggle getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        /** A switch greyed out on the page, under one that's off, takes no tap here either. */
        @Override
        public boolean isEnabled(int position) {
            return rows.get(position).isEnabled();
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            return rows.get(position).getView(null, parent);
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
