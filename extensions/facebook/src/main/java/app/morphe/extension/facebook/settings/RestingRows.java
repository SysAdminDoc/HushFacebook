/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.TwoStatePreference;
import android.text.TextUtils;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * What a greyed-out row shows under its title while a switch it works under is off (HushGram's
 * ScreenColors.java, 2026-12-28). A switch says "Turn on X first." and keeps its description
 * behind its "?". In a card, a row resting on the same switch as one above it doesn't say it
 * again: a switch shows only its title, a row of choices only its pick, at the end of the
 * title's line. A search shows each row's whole line, so a word of it is still found.
 */
final class RestingRows {
    /** A row that greys out while a switch it works under is off. */
    interface Resting {
        /** The switch it waits on while it's greyed out, or null while it's enabled. */
        @Nullable
        BooleanSetting waitsOn();
    }

    /** A pick this short sits at the end of its title's line; a longer one stays under the title. */
    static final int VALUE_AT_END_CHARS = 24;

    private RestingRows() {
    }

    /** The switch [preference] waits on while it's greyed out, or null. */
    @Nullable
    static BooleanSetting waitsOn(Preference preference) {
        return preference instanceof Resting && !preference.isEnabled() ? ((Resting) preference).waitsOn() : null;
    }

    /** The line a greyed-out switch shows in place of its description. */
    static String line(BooleanSetting waitsOn) {
        return L10n.f("Turn on %1$s first.", L10n.isolate(SwitchLabels.title(waitsOn)));
    }

    /**
     * Paints [row]'s summary while [preference] rests, [saidAbove] when a row above it in its card
     * rests on the same switch. True when the row is a switch whose description now belongs behind
     * its "?". A screen reader exploring by touch hears the whole line, as Android drew it.
     */
    static boolean paint(View row, Preference preference, boolean saidAbove) {
        BooleanSetting waits = waitsOn(preference);
        TextView summary = row.findViewById(android.R.id.summary);
        if (waits == null || summary == null || touchExploring(row.getContext())) return false;
        boolean toggle = preference instanceof TwoStatePreference;
        if (!saidAbove) {
            // A row of choices keeps its own line, which says what it holds and what to turn on.
            if (!toggle) return false;
            summary.setText(line(waits));
            summary.setVisibility(View.VISIBLE);
            return true;
        }
        CharSequence pick = preference instanceof ListPreference ? ((ListPreference) preference).getEntry() : null;
        if (TextUtils.isEmpty(pick)) {
            summary.setVisibility(View.GONE);
        } else {
            summary.setText(pick);
            summary.setVisibility(View.VISIBLE);
            if (pick.length() <= VALUE_AT_END_CHARS && TextUtils.indexOf(pick, '\n') < 0) atEnd(row, summary);
        }
        return toggle;
    }

    /**
     * A working row of choices shows its pick at the end of its title's line, as HushGram's choices
     * and sliders do (its 2026-12-28 settings), while descriptions go behind the "?": the row's
     * line, which says what the pick does, goes there too. True when it moved the pick; a pick too
     * long for the line, or the look off, leaves the row as Android drew it.
     */
    static boolean pickAtEnd(View row, Preference preference) {
        if (!(preference instanceof ListPreference) || !preference.isEnabled()) return false;
        if (!DescriptionInfo.wanted(row.getContext(), preference.getSummary())) return false;
        CharSequence pick = ((ListPreference) preference).getEntry();
        TextView summary = row.findViewById(android.R.id.summary);
        if (summary == null || TextUtils.isEmpty(pick) || pick.length() > VALUE_AT_END_CHARS
                || TextUtils.indexOf(pick, '\n') >= 0) {
            return false;
        }
        summary.setText(pick);
        summary.setVisibility(View.VISIBLE);
        atEnd(row, summary);
        return true;
    }

    /**
     * Moves [summary] to the end of its title's line, before the chevron. Android's row puts both in
     * one RelativeLayout, the summary under the title; the list draws every row anew, so nothing
     * needs putting back.
     */
    private static void atEnd(View row, TextView summary) {
        TextView title = row.findViewById(android.R.id.title);
        if (title == null || !(title.getParent() instanceof RelativeLayout) || summary.getParent() != title.getParent()
                || !(title.getLayoutParams() instanceof RelativeLayout.LayoutParams)
                || !(summary.getLayoutParams() instanceof RelativeLayout.LayoutParams)) {
            return;
        }
        RelativeLayout.LayoutParams titleAt = (RelativeLayout.LayoutParams) title.getLayoutParams();
        RelativeLayout.LayoutParams summaryAt = (RelativeLayout.LayoutParams) summary.getLayoutParams();
        titleAt.addRule(RelativeLayout.START_OF, android.R.id.summary);
        // Held at the start too, or a short title takes its place from the pick and drifts toward it.
        titleAt.addRule(RelativeLayout.ALIGN_PARENT_START);
        summaryAt.removeRule(RelativeLayout.BELOW);
        summaryAt.removeRule(RelativeLayout.ALIGN_START);
        summaryAt.removeRule(RelativeLayout.ALIGN_LEFT);
        summaryAt.addRule(RelativeLayout.ALIGN_BASELINE, android.R.id.title);
        summaryAt.addRule(RelativeLayout.ALIGN_PARENT_END);
        summaryAt.setMarginStart(Math.round(12 * row.getResources().getDisplayMetrics().density));
        title.setLayoutParams(titleAt);
        summary.setLayoutParams(summaryAt);
        summary.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
    }

    /** Whether [summary] sits at the end of its title's line. */
    static boolean atEnd(TextView summary) {
        return summary.getLayoutParams() instanceof RelativeLayout.LayoutParams
                && ((RelativeLayout.LayoutParams) summary.getLayoutParams()).getRule(RelativeLayout.ALIGN_BASELINE)
                == android.R.id.title;
    }

    private static boolean touchExploring(Context context) {
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        return accessibility != null && accessibility.isTouchExplorationEnabled();
    }
}
