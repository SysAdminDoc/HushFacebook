/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;

/**
 * A switch row's description behind a small "?" at the end of its title, for a shorter page
 * ({@link Settings#DESCRIPTIONS_BEHIND_INFO}). A tap on the "?" opens the {@link HelpSheet} with the
 * description, and a picture of the change for a row {@link SettingPictures} has one for; the rest
 * of the row still flips the switch. Off, during a search (so a row found by a word of its
 * description shows that word), on a greyed-out switch, or with a screen reader exploring by
 * touch, the description stays under the title as before. A row with a picture keeps its "?"
 * whenever it isn't searched for or read by touch.
 */
final class DescriptionInfo {
    /** The title's tag while it carries the "?". */
    static final String TAG = "hushfacebook_description_info";

    /** Shows a built dialog in the screen's colors, as the settings page does for its own. */
    interface Shower {
        @Nullable AlertDialog show(AlertDialog.Builder builder);
    }

    private DescriptionInfo() {
    }

    /**
     * Puts [description] behind the "?" on [row], or leaves the row as Android drew it when
     * [description] is null or the look is off. The list draws every row anew, so nothing needs
     * putting back. Runs after the new-row dot is painted, so the dot stays.
     */
    static void bind(View row, @Nullable CharSequence description, Shower shower) {
        bind(row, description, description, null, shower);
    }

    /**
     * The same for the row whose setting is [key], with [sheet] as the text the help sheet shows
     * under the picture. A row with a picture of what it changes keeps its "?" with descriptions
     * shown under the titles too, on a row of choices, which has no description, and on a
     * greyed-out row, which passes no [description] so its line stays in sight to say why it
     * rests: the picture is how a user learns what turning its parent on would give. A search
     * passes no [key], so the rows it finds show as Android drew them.
     */
    static void bind(View row, @Nullable CharSequence description, @Nullable CharSequence sheet,
            @Nullable String key, Shower shower) {
        bind(row, description, sheet, key, false, shower);
    }

    /**
     * A greyed-out switch whose line under the title names the switch to turn on first: its own
     * description goes behind its "?", so the row is two lines, not five (HushGram's
     * DescriptionInfo.java, 2026-12-28).
     */
    static void bindResting(View row, @Nullable CharSequence sheet, @Nullable String key, Shower shower) {
        bind(row, null, sheet, key, true, shower);
    }

    /**
     * A row of choices whose pick sits at the end of its title's line: its line, which says what the
     * pick does, goes behind its "?" with the picture, if it has one, and the pick stays in sight.
     */
    static void bindPick(View row, @Nullable CharSequence sheet, @Nullable String key, Shower shower) {
        bind(row, null, sheet, key, true, shower);
    }

    @SuppressLint("ClickableViewAccessibility") // A screen reader keeps the description shown instead.
    private static void bind(View row, @Nullable CharSequence description, @Nullable CharSequence sheet,
            @Nullable String key, boolean resting, Shower shower) {
        TextView title = row.findViewById(android.R.id.title);
        TextView summary = row.findViewById(android.R.id.summary);
        if (title == null || summary == null) return;
        boolean behind = wanted(row.getContext(), description);
        boolean pictured = pictured(row.getContext(), key) || resting && helped(row.getContext(), sheet);
        if (!behind && !pictured) return;
        // A switch Meta can see keeps its red line in view, so only the description goes behind the "?".
        if (behind && !MetaSees.keepOnlyLine(summary)) summary.setVisibility(View.GONE);
        // A little under the title's letters, so a larger font size grows it along with them.
        int size = Math.max(dp(title, 16), Math.round(title.getTextSize() * 0.9f));
        Mark mark = new Mark(ScreenColors.current().hint, size);
        // The "?" goes to the title's far end, in a column of its own just before the switch, so the
        // marks of a card line up instead of trailing each name.
        ViewGroup.LayoutParams place = title.getLayoutParams();
        if (place != null && place.width != ViewGroup.LayoutParams.MATCH_PARENT) {
            place.width = ViewGroup.LayoutParams.MATCH_PARENT;
            title.setLayoutParams(place);
        }
        mark.setBounds(0, 0, size, size);
        Drawable dot = title.getCompoundDrawablesRelative()[2];
        if (dot != null && NewRowDots.TAG.equals(title.getTag())) {
            // A new row keeps its dot, its spacing, its tag and its "New" label, with the "?" after.
            title.setCompoundDrawablesRelative(null, null, new Beside(dot, mark, dp(title, 6)), null);
        } else {
            title.setCompoundDrawablesRelative(null, null, mark, null);
            title.setCompoundDrawablePadding(dp(title, 6));
            title.setTag(TAG);
        }
        if (pictured && !title.isEnabled()) keepTappable(title);
        title.setOnTouchListener((view, event) -> {
            if (!onMark((TextView) view, event.getX())) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                show(shower, view.getContext(), title.getText(), sheet, key);
            }
            return true;
        });
    }

    /**
     * A disabled view never hears its touch listener, and a greyed-out row's bind disables its
     * title with it, so its "?" would open nothing. The title alone takes touches again, keeping
     * the greyed color it has; a touch off the "?" still does nothing, as on the rest of the row.
     * The row's next bind sets it back.
     */
    private static void keepTappable(TextView title) {
        title.setTextColor(title.getTextColors().getColorForState(new int[0], title.getCurrentTextColor()));
        title.setEnabled(true);
    }

    /**
     * Whether a row for [key] shows its "?" for the picture alone. A screen reader exploring by
     * touch reads the row's text instead, as with the descriptions.
     */
    static boolean pictured(Context context, @Nullable String key) {
        if (!SettingPictures.has(key)) return false;
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        return accessibility == null || !accessibility.isTouchExplorationEnabled();
    }

    /**
     * Whether a greyed-out row's [sheet] gets a "?" of its own. A screen reader exploring by touch
     * keeps the row's whole line instead, as with the descriptions.
     */
    static boolean helped(Context context, @Nullable CharSequence sheet) {
        if (TextUtils.isEmpty(sheet)) return false;
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        return accessibility == null || !accessibility.isTouchExplorationEnabled();
    }

    /** Whether a row with [description] shows it behind the "?" now. */
    static boolean wanted(Context context, @Nullable CharSequence description) {
        if (TextUtils.isEmpty(description) || !chosen()) return false;
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        return accessibility == null || !accessibility.isTouchExplorationEnabled();
    }

    /**
     * Whether the look is on. A look of this screen, so a pause leaves it as it is (Settings keeps
     * it), and nothing is read before the settings are ready.
     */
    static boolean chosen() {
        return Utils.settingsReady() && Settings.DESCRIPTIONS_BEHIND_INFO.get();
    }

    /** Whether [x] in [title] falls on its "?", with a finger's width of give before it. */
    static boolean onMark(TextView title, float x) {
        Drawable end = title.getCompoundDrawablesRelative()[2];
        if (end == null) return false;
        // Beside a new row's dot, the "?" keeps the same room it has alone.
        int reach = end instanceof Beside
                ? ((Beside) end).second.getBounds().width() + ((Beside) end).gap + dp(title, 12)
                : end.getBounds().width() + title.getCompoundDrawablePadding() + dp(title, 12);
        boolean rtl = title.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return rtl ? x <= title.getPaddingLeft() + reach : x >= title.getWidth() - title.getPaddingRight() - reach;
    }

    /** The description in the help sheet from the bottom of the screen, titled with the switch's name. */
    @Nullable
    static AlertDialog show(Shower shower, Context context, CharSequence title, CharSequence description) {
        return show(shower, context, title, description, null);
    }

    /** The help sheet for [key]'s row: its picture, when it has one, over [description]. */
    @Nullable
    static AlertDialog show(Shower shower, Context context, CharSequence title, @Nullable CharSequence description,
            @Nullable String key) {
        return HelpSheet.show(shower, context, title, description, key);
    }

    private static int dp(View view, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                view.getResources().getDisplayMetrics()));
    }

    /**
     * A new row's dot and its "?" side by side at the end of the title, the dot first. Both share
     * the title's one end slot, so the "?" alone would take the dot's place.
     */
    static final class Beside extends Drawable {
        final Drawable first;
        final Drawable second;
        final int gap;

        Beside(Drawable first, Drawable second, int gap) {
            this.first = first;
            this.second = second;
            this.gap = gap;
            setBounds(0, 0, first.getBounds().width() + gap + second.getBounds().width(),
                    Math.max(first.getBounds().height(), second.getBounds().height()));
        }

        @Override
        public int getIntrinsicWidth() {
            return getBounds().width();
        }

        @Override
        public int getIntrinsicHeight() {
            return getBounds().height();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            // The title hands its reading direction on, so right to left puts the "?" on the left.
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            Drawable left = rtl ? second : first;
            Drawable right = rtl ? first : second;
            place(canvas, left, bounds.left, bounds);
            place(canvas, right, bounds.right - right.getBounds().width(), bounds);
        }

        private static void place(Canvas canvas, Drawable drawable, int left, Rect bounds) {
            Rect own = drawable.getBounds();
            int saved = canvas.save();
            canvas.translate(left - own.left, bounds.top + (bounds.height() - own.height()) / 2f - own.top);
            drawable.draw(canvas);
            canvas.restoreToCount(saved);
        }

        @Override
        public void setAlpha(int alpha) {
            first.setAlpha(alpha);
            second.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            first.setColorFilter(filter);
            second.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * A plain "?" in [color], the hint grey (HushGram's DescriptionInfo.java, 2026-12-28): no disc
     * behind it, so a page of switches doesn't grow a second column of badges beside them. The hint
     * grey reads at 4.5:1 or better on the cards in every look.
     */
    static final class Mark extends Drawable {
        /** The "?" it shows. */
        static final String GLYPH = "?";
        final int color;
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(int color, int size) {
            this.color = color;
            letter.setColor(color);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTextSize(size * 0.95f);
            letter.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            Paint.FontMetrics metrics = letter.getFontMetrics();
            canvas.drawText(GLYPH, x, y - (metrics.ascent + metrics.descent) / 2, letter);
        }

        @Override
        public void setAlpha(int alpha) {
            letter.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            letter.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
