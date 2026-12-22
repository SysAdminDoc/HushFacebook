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

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;

/**
 * Where a post filter works, as one row under the filter that opens a list of places to tick
 * (#769): your words, link posts and AI posts, each in the News feed, Reels, groups, profiles and
 * Pages, and search results. They were five loose switches under each filter (#458).
 *
 * <p>Each place stays a saved switch of its own, the keys backups, imports and Reset already know.
 * The list saves its ticks in one go. The AI list's Reels place is the switch Reels and Watch has a
 * row for too, so the two always agree.
 */
@SuppressWarnings("deprecation")
enum PostPlaces {
    WORDS("action_post_words_places", new BooleanSetting[]{Settings.HIDE_POSTS_WITH_WORDS},
            Settings.POST_WORDS_ON_FEED, Settings.POST_WORDS_ON_REELS, Settings.POST_WORDS_IN_GROUPS,
            Settings.POST_WORDS_ON_TIMELINES, Settings.POST_WORDS_IN_SEARCH),
    LINKS("action_link_posts_places", new BooleanSetting[]{Settings.HIDE_LINK_POSTS},
            Settings.LINK_POSTS_ON_FEED, Settings.LINK_POSTS_ON_REELS, Settings.LINK_POSTS_IN_GROUPS,
            Settings.LINK_POSTS_ON_TIMELINES, Settings.LINK_POSTS_IN_SEARCH),
    AI("action_ai_posts_places",
            new BooleanSetting[]{Settings.HIDE_AI_DETECTED_POSTS, Settings.HIDE_AI_LABELLED_POSTS},
            Settings.AI_POSTS_ON_FEED, Settings.HIDE_AI_DETECTED_REELS, Settings.AI_POSTS_IN_GROUPS,
            Settings.AI_POSTS_ON_TIMELINES, Settings.AI_POSTS_IN_SEARCH);

    /** The row's key. No setting is behind it: the row stands for its five places. */
    final String rowKey;
    /** The filters the places belong to. The row is greyed out while every one of them is off. */
    private final BooleanSetting[] filters;
    /** The News feed, Reels, groups, profiles and Pages, and search results, in the list's order. */
    final List<BooleanSetting> places;

    PostPlaces(String rowKey, BooleanSetting[] filters, BooleanSetting feed, BooleanSetting reels,
               BooleanSetting groups, BooleanSetting timelines, BooleanSetting search) {
        this.rowKey = rowKey;
        this.filters = filters;
        List<BooleanSetting> all = new ArrayList<>();
        Collections.addAll(all, feed, reels, groups, timelines, search);
        places = Collections.unmodifiableList(all);
    }

    String title() {
        if (this == WORDS) return L10n.t("Where your words work");
        return this == LINKS ? L10n.t("Where link posts are hidden") : L10n.t("Where AI posts are hidden");
    }

    /** The places by name, in the order of {@link #places}. */
    String[] names() {
        return new String[]{L10n.t("News feed"), this == AI ? L10n.t("Reels and Watch") : L10n.t("Reels tab"),
                L10n.t("Groups"), L10n.t("Profiles and Pages"), L10n.t("Search results")};
    }

    /** What the filter can't reach in some of the places. */
    private String note() {
        return this == AI ? L10n.t("Facebook seldom marks posts in search results, so most of those stay.")
                : L10n.t("Reels go by their captions, and posts waiting for a group admin stay.");
    }

    /** Whether one of the filters is on, so the places count for something. */
    boolean available() {
        for (BooleanSetting filter : filters) {
            if (filter.savedValue()) return true;
        }
        return false;
    }

    /** The ticked places, what the filter can't reach, and the switch to turn on while it's off. */
    String summary() {
        String[] names = names();
        List<String> ticked = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            if (places.get(i).savedValue()) ticked.add(names[i]);
        }
        String summary = (ticked.isEmpty() ? L10n.t("No place picked, so nothing is hidden.")
                : L10n.f("Hides them in: %s.", L10n.join(ticked))) + " " + note();
        if (available()) return summary;
        return summary + " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(filters[0])));
    }

    /** The places' names as switches, and the list's own words, which search finds the row by. */
    CharSequence[] aliases() {
        List<CharSequence> names = new ArrayList<>();
        for (BooleanSetting place : places) names.add(SwitchLabels.title(place));
        Collections.addAll(names, names());
        return names.toArray(new CharSequence[0]);
    }

    /**
     * The list [key]'s switch is a place in, when that's the only row it has. The AI list's Reels
     * switch has a row of its own under Reels and Watch, so a request for it goes there.
     */
    @Nullable
    static PostPlaces forKey(@Nullable String key) {
        if (Settings.HIDE_AI_DETECTED_REELS.key.equals(key)) return null;
        for (PostPlaces list : values()) {
            for (BooleanSetting place : list.places) {
                if (place.key.equals(key)) return list;
            }
        }
        return null;
    }

    /** The list whose row has [key], so Reset to defaults puts its places back. */
    @Nullable
    static PostPlaces forRow(@Nullable String key) {
        for (PostPlaces list : values()) {
            if (list.rowKey.equals(key)) return list;
        }
        return null;
    }

    Preference row(HushfacebookPreferenceFragment page, Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(rowKey);
        row.setTitle(title());
        row.setPersistent(false);
        SettingsRows.alias(row, aliases());
        showSaved(row);
        row.setOnPreferenceClickListener(p -> {
            choose(page, context, row);
            return true;
        });
        return row;
    }

    /** Shows the saved places again, greyed out while the filter is off. */
    void showSaved(@Nullable Preference row) {
        if (row == null) return;
        row.setSummary(summary());
        row.setEnabled(available());
    }

    /** The list of places. Save keeps the ticks, or keeps the list open with them when it can't. */
    private void choose(HushfacebookPreferenceFragment page, Context context, Preference row) {
        boolean[] ticked = new boolean[places.size()];
        for (int i = 0; i < ticked.length; i++) ticked[i] = places.get(i).savedValue();
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(title())
                .setMultiChoiceItems(names(), ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            if (!save(page, ticked)) return;
            showSaved(row);
            list.dismiss();
        });
    }

    /** Saves each place whose tick changed, all of them or none. */
    private boolean save(HushfacebookPreferenceFragment page, boolean[] ticked) {
        Map<Setting<?>, Object> before = new LinkedHashMap<>();
        Map<Setting<?>, Object> now = new LinkedHashMap<>();
        for (int i = 0; i < ticked.length; i++) {
            BooleanSetting place = places.get(i);
            if (place.savedValue() == ticked[i]) continue;
            before.put(place, place.savedValue());
            now.put(place, ticked[i]);
        }
        if (now.isEmpty()) return true;
        try {
            Setting.saveAll(now);
        } catch (java.io.IOException | RuntimeException failure) {
            Logger.printInfo(() -> "Filter places not saved", failure);
            Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
            return false;
        }
        page.savedTogether(before);
        return true;
    }
}
