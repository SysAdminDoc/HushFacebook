/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.showAllText;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.preference.TwoStatePreference;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.download.ReelQueue;
import app.morphe.extension.facebook.download.SaveControl;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.ClearLogBufferPreference;
import app.morphe.extension.shared.settings.preference.ExportDiagnosticReportPreference;
import app.morphe.extension.shared.settings.preference.ImmediateAction;

/**
 * The kinds of row the settings page is built from: section titles, rows of text, switches, the
 * running saves and the rows that act on a tap, each known by this class's name, as
 * {@code SettingsRows.Row}. The builders that put the text on a row are the page's:
 * {@link HushfacebookPreferenceFragment#toggle} and the ones beside it.
 */
@SuppressWarnings("deprecation")
final class SettingsRows {
    private SettingsRows() { }

    /** A section title, which a screen reader announces as a heading so a reader can jump between sections. */
    static final class Heading extends PreferenceCategory {
        Heading(Context context) {
            super(context);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            view.setAccessibilityHeading(true);
            showAllText(view);
            ScreenColors.heading(view);
        }
    }

    /**
     * A small heading inside a section, above the controls it names, as "Video quality" sits over
     * the quality rows. It saves nothing and answers no tap. A screen reader announces it as a
     * heading, and search reads it as part of each row under it without listing it alone.
     */
    static final class Subheading extends Preference {
        Subheading(Context context) {
            super(context);
            setSelectable(false);
            setPersistent(false);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            view.setAccessibilityHeading(true);
            showAllText(view);
            ScreenColors.heading(view);
        }
    }

    private static final String ALIASES = "search_aliases";

    /** Earlier names search still finds [row] by, after it was renamed or took over other rows. */
    static void alias(Preference row, CharSequence... names) {
        row.getExtras().putCharSequenceArray(ALIASES, names);
    }

    /** The earlier names [row] answers to in search, or none. */
    static CharSequence[] aliases(Preference row) {
        Bundle extras = row.peekExtras();
        CharSequence[] names = extras == null ? null : extras.getCharSequenceArray(ALIASES);
        return names == null ? new CharSequence[0] : names;
    }

    /** A row of text, which a screen reader calls a button when a tap does something. */
    static final class Row extends Preference implements ImmediateAction {
        /** Set on a row whose tap does what it says at once, which then goes without a chevron. */
        boolean actsAtOnce;

        Row(Context context) {
            super(context);
        }

        @Override
        public boolean actsOnTap() {
            return actsAtOnce;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(isSelectable() ? new RowSemantics(this, Button.class) : null);
            // A row that only shows something, such as the feed's hidden count, is one stop for a
            // screen reader: TalkBack read its title and its summary as two.
            view.setScreenReaderFocusable(!isSelectable());
        }
    }

    /**
     * A running save: what it is, what it's doing, how far it has got, and a Cancel button. Its text
     * changes in place: a row rebuilt under a finger loses the tap on its button.
     */
    static final class SaveRow extends Preference {
        /** Before every setting of the section, oldest save first. */
        private static final int FIRST = Integer.MIN_VALUE / 2;
        /**
         * How often the amount and time move with a screen reader on. TalkBack reads a focused row
         * again at every change, which at the once-a-second tick never let it stop talking.
         */
        static final long READ_ALOUD_EVERY_MILLIS = 10_000L;

        final int id;
        private final boolean video;
        private String status;
        private long shownAt;
        private boolean canCancel;
        private Button cancelButton;
        @Nullable
        private View bound;

        SaveRow(Context context, SaveControl.Running save) {
            super(context);
            id = save.id;
            video = save.video;
            status = SaveControl.status(save);
            shownAt = SystemClock.uptimeMillis();
            canCancel = save.canCancel;
            setKey("running_save_" + save.id);
            setPersistent(false);
            setSelectable(false);
            setOrder(FIRST + save.id);
            setTitle(video ? L10n.t("Saving a video") : L10n.t("Saving a photo"));
        }

        @Override
        public CharSequence getSummary() {
            return status;
        }

        void show(SaveControl.Running save) {
            String next = SaveControl.status(save);
            canCancel = save.canCancel;
            if (cancelButton != null) {
                cancelButton.setEnabled(canCancel);
                cancelButton.setAlpha(canCancel ? 1f : .38f);
            }
            if (next.equals(status)) return;
            long now = SystemClock.uptimeMillis();
            // A new phase shows at once; with a screen reader on, the amount and time wait their turn.
            if (samePhase(next, status) && now - shownAt < READ_ALOUD_EVERY_MILLIS && readAloud()) return;
            status = next;
            shownAt = now;
            TextView summary = bound == null ? null : bound.findViewById(android.R.id.summary);
            if (summary != null) summary.setText(next);
        }

        private boolean readAloud() {
            AccessibilityManager manager = getContext().getSystemService(AccessibilityManager.class);
            return manager != null && manager.isEnabled() && manager.isTouchExplorationEnabled();
        }

        /** The status's first line is what the save is doing. */
        private static boolean samePhase(String a, String b) {
            int end = a.indexOf('\n');
            return end > 0 && b.length() > end && b.charAt(end) == '\n' && a.regionMatches(0, b, 0, end);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            bound = view;
            showAllText(view);
            ScreenColors.row(view, this);
            // What it is and how far it has got are one stop; Cancel keeps its own.
            view.setScreenReaderFocusable(true);
            android.view.ViewGroup frame = view.findViewById(android.R.id.widget_frame);
            if (frame == null) return;
            frame.removeAllViews();
            Button cancel = new Button(getContext());
            cancelButton = cancel;
            cancel.setEnabled(canCancel);
            cancel.setAlpha(canCancel ? 1f : .38f);
            cancel.setText(L10n.t("Cancel"));
            // Two saves can be listed at once, so the button says whose it is.
            cancel.setContentDescription(video ? L10n.t("Cancel saving this video") : L10n.t("Cancel saving this photo"));
            cancel.setAllCaps(false);
            cancel.setTextSize(14);
            ScreenColors colors = ScreenColors.current();
            cancel.setTextColor(colors.heading);
            ScreenColors.pressFeedback(cancel, colors.heading, false);
            int touch = Math.round(48 * view.getResources().getDisplayMetrics().density);
            cancel.setMinWidth(touch);
            cancel.setMinimumWidth(touch);
            cancel.setMinHeight(touch);
            cancel.setMinimumHeight(touch);
            cancel.setPadding(touch / 4, 0, touch / 4, 0);
            cancel.setOnClickListener(ignored -> {
                cancel.setEnabled(false);
                SaveControl.cancel(id);
            });
            frame.addView(cancel, new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
            frame.setVisibility(View.VISIBLE);
        }
    }

    /**
     * The reel queue (#449): what it's doing, its counts, and Pause or Resume with Cancel. Above the
     * reels in it (#462) and the running saves, one of which is its reel. Its text and buttons change
     * in place, as a save's do.
     */
    static final class QueueRow extends Preference {
        static final String KEY = ReelQueue.ROW_KEY;
        /** Room under it for every reel the queue holds at once, and the one saving, before the saves. */
        static final int ORDER = SaveRow.FIRST - ReelQueue.MOST_WAITING - 2;

        private ReelQueue.Status status;
        private Button toggleButton;
        @Nullable
        private View bound;

        QueueRow(Context context, ReelQueue.Status status) {
            super(context);
            this.status = status;
            setKey(KEY);
            setPersistent(false);
            setSelectable(false);
            setOrder(ORDER);
            setTitle(ReelQueue.title(status));
        }

        @Override
        public CharSequence getSummary() {
            return ReelQueue.counts(status);
        }

        @Override
        protected View onCreateView(android.view.ViewGroup parent) {
            return withStackingParts(super.onCreateView(parent));
        }

        void show(ReelQueue.Status now) {
            status = now;
            setTitle(ReelQueue.title(now));
            TextView summary = bound == null ? null : bound.findViewById(android.R.id.summary);
            if (summary != null) summary.setText(ReelQueue.counts(now));
            if (toggleButton != null) toggleButton.setText(now.paused ? L10n.t("Resume") : L10n.t("Pause"));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            bound = view;
            showAllText(view);
            ScreenColors.row(view, this);
            view.setScreenReaderFocusable(true);
            android.view.ViewGroup frame = view.findViewById(android.R.id.widget_frame);
            if (frame == null) return;
            frame.removeAllViews();
            toggleButton = queueButton(view, status.paused ? L10n.t("Resume") : L10n.t("Pause"), null);
            toggleButton.setOnClickListener(ignored -> {
                if (status.paused) ReelQueue.resume();
                else ReelQueue.pause();
            });
            Button cancel = queueButton(view, L10n.t("Cancel"), L10n.t("Cancel the reel queue"));
            cancel.setOnClickListener(ignored -> {
                cancel.setEnabled(false);
                ReelQueue.cancel();
            });
            twoButtons(frame, toggleButton, cancel);
        }
    }

    /**
     * One reel in the reel queue (#462): who posted it, whether it's saving, waiting or paused, and its
     * own Pause or Resume and Cancel. Under the queue's row, in the order the reels go. Its text and
     * buttons change in place, as the queue's do.
     */
    static final class QueuedReelRow extends Preference {
        final int number;
        private ReelQueue.Item item;
        @Nullable
        private Button toggleButton;
        @Nullable
        private View bound;

        QueuedReelRow(Context context, ReelQueue.Item item, int place) {
            super(context);
            number = item.number;
            this.item = item;
            setKey("queued_reel_" + item.number);
            setPersistent(false);
            setSelectable(false);
            setOrder(QueueRow.ORDER + 1 + place);
            setTitle(ReelQueue.name(item));
        }

        @Override
        public CharSequence getSummary() {
            return ReelQueue.state(item);
        }

        @Override
        protected View onCreateView(android.view.ViewGroup parent) {
            return withStackingParts(super.onCreateView(parent));
        }

        /** [now] is this reel as the queue has it, [place] its place in line, the one saving first. */
        void show(ReelQueue.Item now, int place) {
            item = now;
            setTitle(ReelQueue.name(now));
            if (getOrder() != QueueRow.ORDER + 1 + place) setOrder(QueueRow.ORDER + 1 + place);
            TextView summary = bound == null ? null : bound.findViewById(android.R.id.summary);
            if (summary != null) summary.setText(ReelQueue.state(now));
            if (toggleButton != null) label(toggleButton);
        }

        private void label(Button toggle) {
            boolean paused = item.state == ReelQueue.Item.State.PAUSED;
            toggle.setText(paused ? L10n.t("Resume") : L10n.t("Pause"));
            toggle.setContentDescription(paused ? L10n.t("Resume this reel") : L10n.t("Pause this reel"));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            bound = view;
            showAllText(view);
            ScreenColors.row(view, this);
            view.setScreenReaderFocusable(true);
            android.view.ViewGroup frame = view.findViewById(android.R.id.widget_frame);
            if (frame == null) return;
            frame.removeAllViews();
            Button toggle = queueButton(view, L10n.t("Pause"), null);
            toggleButton = toggle;
            label(toggle);
            toggle.setOnClickListener(ignored -> {
                if (item.state == ReelQueue.Item.State.PAUSED) ReelQueue.resume(number);
                else ReelQueue.pause(number);
            });
            Button cancel = queueButton(view, L10n.t("Cancel"), L10n.t("Cancel this reel"));
            cancel.setOnClickListener(ignored -> {
                cancel.setEnabled(false);
                ReelQueue.cancel(number);
            });
            twoButtons(frame, toggle, cancel);
        }
    }

    /**
     * A card with a button that does what it says and a Hide button, side by side as the reel
     * queue's are. The row itself answers no tap, so the card's two buttons are the only things a
     * tap can reach.
     */
    static final class CardRow extends Preference {
        private final Runnable open;
        private final Runnable hide;

        CardRow(Context context, Runnable open, Runnable hide) {
            super(context);
            this.open = open;
            this.hide = hide;
            setPersistent(false);
            setSelectable(false);
        }

        @Override
        protected View onCreateView(android.view.ViewGroup parent) {
            return withStackingParts(super.onCreateView(parent));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setScreenReaderFocusable(true);
            android.view.ViewGroup frame = view.findViewById(android.R.id.widget_frame);
            if (frame == null) return;
            frame.removeAllViews();
            Button first = queueButton(view, L10n.t("Open"), null);
            first.setOnClickListener(ignored -> open.run());
            Button second = queueButton(view, L10n.t("Hide"), L10n.t("Hide this card for good"));
            second.setOnClickListener(ignored -> hide.run());
            twoButtons(frame, first, second);
        }
    }

    /** A button styled as a running save's Cancel is, at least 48 dp each way. */
    private static Button queueButton(View row, String text, @Nullable String description) {
        Button button = new Button(row.getContext());
        button.setText(text);
        if (description != null) button.setContentDescription(description);
        button.setAllCaps(false);
        button.setTextSize(14);
        ScreenColors colors = ScreenColors.current();
        button.setTextColor(colors.heading);
        ScreenColors.pressFeedback(button, colors.heading, false);
        int touch = Math.round(48 * row.getResources().getDisplayMetrics().density);
        button.setMinWidth(touch);
        button.setMinimumWidth(touch);
        button.setMinHeight(touch);
        button.setMinimumHeight(touch);
        button.setPadding(touch / 4, 0, touch / 4, 0);
        return button;
    }

    /** Puts [first] and [second] side by side in a row's widget [frame]. */
    private static void twoButtons(android.view.ViewGroup frame, Button first, Button second) {
        // A preference's widget frame stacks what it holds, which put Cancel under Pause and
        // squeezed both below a finger's size.
        if (frame instanceof android.widget.LinearLayout) {
            ((android.widget.LinearLayout) frame).setOrientation(android.widget.LinearLayout.HORIZONTAL);
        }
        // The frame fills the row's height, and a row leaves such a part out when it sizes itself,
        // so the buttons got what the text and the card's margins left, under a finger's size.
        // Sized to its buttons, the frame makes the row grow to fit them.
        android.view.ViewGroup.LayoutParams place = frame.getLayoutParams();
        if (place != null && place.height != android.view.ViewGroup.LayoutParams.WRAP_CONTENT) {
            place.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            frame.setLayoutParams(place);
        }
        android.widget.LinearLayout.LayoutParams wrap = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        frame.addView(first, wrap);
        frame.addView(second, new android.widget.LinearLayout.LayoutParams(wrap));
        frame.setVisibility(View.VISIBLE);
    }

    /**
     * [row], a row Android built for a preference whose widget frame gets two buttons, with its
     * parts moved into a {@link StackingParts}, so the buttons go under the text when it would be
     * squeezed beside them (#775). The row keeps its padding and card as every other row does.
     */
    static View withStackingParts(View row) {
        if (!(row instanceof android.view.ViewGroup)) return row;
        android.view.ViewGroup outer = (android.view.ViewGroup) row;
        if (outer.getChildCount() == 0 || outer.getChildAt(0) instanceof StackingParts) return row;
        StackingParts parts = new StackingParts(row.getContext());
        while (outer.getChildCount() > 0) {
            View part = outer.getChildAt(0);
            android.view.ViewGroup.LayoutParams place = part.getLayoutParams();
            outer.removeViewAt(0);
            parts.addView(part, place);
        }
        outer.addView(parts, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * A row's parts side by side, its text and then its buttons, as Android lays a preference out,
     * or the buttons under the text when the text would have under {@link #TEXT_ROOM_EMS} letters'
     * room beside them (#775). In Polish at the largest font, the links card's Open and Hide left
     * its text a column so narrow that "przeglądarce" broke in the middle. It's decided each time
     * the row is measured, from the width it gets and what the buttons and the text's letters
     * measure, so it follows the language, the font size and the screen alike.
     */
    static final class StackingParts extends android.widget.LinearLayout {
        /** The fewest letters' widths a row's text keeps beside its buttons: about two long words. */
        static final int TEXT_ROOM_EMS = 10;

        private boolean stacked;
        private int textWidth;
        private float textWeight;
        private int frameGravity;

        StackingParts(Context context) {
            super(context);
            setGravity(android.view.Gravity.CENTER_VERTICAL);
            setBaselineAligned(false);
        }

        /** Whether the buttons are under the text, as the last measure had them. */
        boolean stacked() {
            return stacked;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            arrange(stacks(widthSpec));
            super.onMeasure(widthSpec, heightSpec);
        }

        /** Whether the text would get under {@link #TEXT_ROOM_EMS} letters' room beside the buttons in [widthSpec]. */
        private boolean stacks(int widthSpec) {
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) return false;
            View frame = frame();
            View text = text();
            if (frame == null || text == null || frame.getVisibility() == View.GONE) return false;
            TextView letters = text.findViewById(android.R.id.summary);
            if (letters == null || letters.getVisibility() == View.GONE) letters = text.findViewById(android.R.id.title);
            if (letters == null) return false;
            int room = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            for (int i = 0; i < getChildCount(); i++) {
                View part = getChildAt(i);
                if (part == text || part.getVisibility() == View.GONE) continue;
                part.measure(MeasureSpec.makeMeasureSpec(Math.max(0, room), MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                room -= part.getMeasuredWidth() + sideMargins(part);
            }
            room -= sideMargins(text) + text.getPaddingLeft() + text.getPaddingRight();
            return room < TEXT_ROOM_EMS * letters.getTextSize();
        }

        /** The buttons under the text, at its end, or beside it as Android had them. */
        private void arrange(boolean under) {
            View frame = frame();
            View text = text();
            if (under == stacked || frame == null || text == null) return;
            if (!(frame.getLayoutParams() instanceof LayoutParams) || !(text.getLayoutParams() instanceof LayoutParams)) return;
            LayoutParams framePlace = (LayoutParams) frame.getLayoutParams();
            LayoutParams textPlace = (LayoutParams) text.getLayoutParams();
            if (under) {
                textWidth = textPlace.width;
                textWeight = textPlace.weight;
                frameGravity = framePlace.gravity;
                textPlace.width = LayoutParams.MATCH_PARENT;
                textPlace.weight = 0;
                framePlace.gravity = android.view.Gravity.END;
                setOrientation(VERTICAL);
            } else {
                textPlace.width = textWidth;
                textPlace.weight = textWeight;
                framePlace.gravity = frameGravity;
                setOrientation(HORIZONTAL);
            }
            stacked = under;
        }

        @Nullable
        private View frame() {
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i).getId() == android.R.id.widget_frame) return getChildAt(i);
            }
            return null;
        }

        /** The part holding the row's title and summary. */
        @Nullable
        private View text() {
            for (int i = 0; i < getChildCount(); i++) {
                View part = getChildAt(i);
                if (part.getId() != android.R.id.widget_frame && part.findViewById(android.R.id.title) != null) return part;
            }
            return null;
        }

        private static int sideMargins(View part) {
            if (!(part.getLayoutParams() instanceof MarginLayoutParams)) return 0;
            MarginLayoutParams place = (MarginLayoutParams) part.getLayoutParams();
            return place.leftMargin + place.rightMargin;
        }
    }

    /** The first of [parents] that's off, which a greyed-out row names; the last when all are on. */
    static BooleanSetting firstOff(BooleanSetting... parents) {
        for (BooleanSetting parent : parents) {
            if (!parent.savedValue()) return parent;
        }
        return parents[parents.length - 1];
    }

    /** A switch row, which a screen reader calls a switch and reads as on or off. */
    static final class Toggle extends SwitchPreference implements RestingRows.Resting {
        /** The switches this one works under, if any, and the summary it shows while one is off. */
        @Nullable private BooleanSetting[] needs;
        @Nullable private CharSequence plain;

        Toggle(Context context) {
            super(context);
        }

        /**
         * It's greyed out while one of [parents] is off, as the shared page works out from the setting,
         * and its summary then names the first switch to turn on. Search lists this same row, so it
         * says so there too.
         */
        Toggle needs(BooleanSetting... parents) {
            needs = parents;
            plain = getSummary();
            showSummary();
            return this;
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        private void showSummary() {
            if (needs == null) return;
            // Greyed out with every switch it needs on, a locked break's doing, it names none.
            if (isEnabled() || allOn(needs)) {
                setSummary(plain);
                return;
            }
            setSummary(plain + " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(firstOff(needs)))));
        }

        @Nullable
        @Override
        public BooleanSetting waitsOn() {
            return isEnabled() || needs == null || allOn(needs) ? null : firstOff(needs);
        }

        private static boolean allOn(BooleanSetting... parents) {
            for (BooleanSetting parent : parents) {
                if (!parent.savedValue()) return false;
            }
            return true;
        }

        /** Its own description, without the line a greyed-out row adds to it for search. */
        @Nullable
        CharSequence description() {
            return needs == null ? getSummary() : plain;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            // The entire row is the accessible switch. Its decorative knob has no label or action.
            View knob = view.findViewById(android.R.id.switch_widget);
            if (knob != null) knob.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            view.setAccessibilityDelegate(new RowSemantics(this, Switch.class));
        }
    }

    static final class ExportRow extends ExportDiagnosticReportPreference {
        ExportRow(Context context) {
            super(context);
        }

        /** The two choices as cards, each saying what it does under its name. */
        @Override
        protected ListAdapter choices(Context dialogContext) {
            ScreenColors colors = ScreenColors.current();
            return new ChoiceCards(colors,
                    new CharSequence[]{L10n.t(getContext(), "Copy quick report"),
                            L10n.t(getContext(), "Save full report")},
                    new CharSequence[]{L10n.t(getContext(), "Copy a short report to the clipboard."),
                            L10n.t(getContext(), "Save the full report in Download/Hushfacebook.")});
        }

        /**
         * The screen's colours, before the dialog is shown so its first layout measures them. The
         * cards bring their own spacing and press ripple, so the list draws no divider and no
         * highlight of its own over them.
         */
        @Override
        protected void onDialogCreated(AlertDialog dialog) {
            ListView list = dialog.getListView();
            if (list != null) {
                list.setDivider(null);
                list.setSelector(new ColorDrawable(Color.TRANSPARENT));
            }
            ScreenColors.dialog(dialog);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    static final class ClearRow extends ClearLogBufferPreference {
        ClearRow(Context context) {
            super(context);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    /** Font file, which opens the picker, or Use your phone's font, which acts at once. */
    static final class FontRow extends FontFilePreference {
        FontRow(HushfacebookPreferenceFragment page, Context context, int role) {
            super(page, context, role);
        }

        FontRow(HushfacebookPreferenceFragment page, Context context, int role, FontFilePreference.Slot slot) {
            super(page, context, role, slot);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    /** Home header picture, which opens the picker, or Remove the header picture, which acts at once. */
    static final class PictureRow extends HeaderPicturePreference {
        PictureRow(HushfacebookPreferenceFragment page, Context context, int role) {
            super(page, context, role);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    /** Export settings, Import settings, Reset settings or Undo the reset. */
    static final class BackupRow extends SettingsBackupPreference implements ImmediateAction {
        private final boolean actsAtOnce;

        BackupRow(HushfacebookPreferenceFragment page, Context context, int action, String title, String summary) {
            super(page, context, action, title, summary);
            // Export and Import open the file picker first. The other two act on the tap.
            actsAtOnce = action == RESET || action == UNDO_RESET;
        }

        @Override
        public boolean actsOnTap() {
            return actsAtOnce;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    /**
     * Keep a backup file. A switch whose tap asks for the folder first: it goes on once Android's
     * folder picker hands one over, and a tap while it's on turns it off at once. It stores nothing
     * itself; {@link BackupFile} keeps the switch and the folder, and turns the row off when the
     * folder can't be reached any more.
     */
    static final class BackupFileRow extends SwitchPreference {
        private final HushfacebookPreferenceFragment page;

        BackupFileRow(HushfacebookPreferenceFragment page, Context context) {
            super(context);
            this.page = page;
            setKey(BackupFile.ROW);
            setPersistent(false);
            setTitle(L10n.t("Keep a backup file"));
            setSummary(L10n.t("Pick a folder once, and your settings are saved to a file there a few seconds after any "
                    + "change. The file's name has this Hushfacebook and Facebook version, and Import settings opens it."));
            setChecked(BackupFile.on());
            BackupFile.showing(this);
        }

        @Override
        protected void onClick() {
            if (BackupFile.on()) {
                BackupFile.turnOff(getContext());
                setChecked(false);
            } else {
                SettingsBackupPreference.pickFolder(page);
            }
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            View knob = view.findViewById(android.R.id.switch_widget);
            if (knob != null) knob.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            view.setAccessibilityDelegate(new RowSemantics(this, Switch.class));
        }
    }

    /**
     * What a screen reader hears about a row a tap acts on. The list itself gives such a row its
     * place and a click action and no role, and the switch drawn in a switch row can't take
     * focus, so on its own a switch row said neither that it was a switch nor whether it was on.
     * A double tap goes through the list, the way a tap does, so the preference's own click runs.
     */
    static class RowSemantics extends View.AccessibilityDelegate {
        private final Preference preference;
        private final Class<? extends View> role;

        RowSemantics(Preference preference, Class<? extends View> role) {
            this.preference = preference;
            this.role = role;
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            AbsListView list = listOf(host);
            int position = list == null ? AdapterView.INVALID_POSITION : list.getPositionForView(host);
            if (position != AdapterView.INVALID_POSITION) {
                list.onInitializeAccessibilityNodeInfoForItem(host, position, info);
            }
            info.setClassName(role.getName());
            if (preference instanceof TwoStatePreference) {
                info.setCheckable(true);
                info.setChecked(((TwoStatePreference) preference).isChecked());
            }
            if (preference.isEnabled() && !info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)) {
                info.setClickable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            }
        }

        @Override
        public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
            super.onInitializeAccessibilityEvent(host, event);
            // The click event is what a screen reader answers a double tap with, so it carries the
            // state the tap left.
            event.setClassName(role.getName());
            if (preference instanceof TwoStatePreference) {
                event.setChecked(((TwoStatePreference) preference).isChecked());
            }
        }

        @Override
        public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
            AbsListView list = listOf(host);
            if (action == AccessibilityNodeInfo.ACTION_CLICK && list != null && preference.isEnabled()) {
                int position = list.getPositionForView(host);
                if (position != AdapterView.INVALID_POSITION) {
                    return list.performItemClick(host, position, list.getItemIdAtPosition(position));
                }
            }
            return super.performAccessibilityAction(host, action, arguments);
        }

        @Nullable
        private static AbsListView listOf(View row) {
            return row.getParent() instanceof AbsListView ? (AbsListView) row.getParent() : null;
        }
    }
}
