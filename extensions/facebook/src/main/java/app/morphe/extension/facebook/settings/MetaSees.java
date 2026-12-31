/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The red "!" on a switch Meta can see, with a red last line under it that says so. A switch gets
 * it only when its hook stops, holds back, fakes or adds something Facebook sends to Meta's
 * servers. One that only changes what this phone shows (hiding posts or rows, the layout, colors,
 * saving media already loaded) gets nothing. A hide whose query is only left unmade (the reel's
 * comment preview, UP NEXT) is still a hide: nothing Facebook sends is changed, it's only not sent,
 * as when that part never comes on screen. Advanced Marketplace search sends the words that are
 * left, a search anyone could type, so it isn't marked either.
 *
 * <p>Painted as the row binds, as a red "!" leading the red line, so the row's own summary and the words
 * a search looks through stay as they were: a search for "suspended" doesn't list every marked
 * switch. The title's end is left to the new-row dot and the "i".
 */
final class MetaSees {
    /** The switches Meta can see, by setting key. */
    static final Set<String> KEYS = keys(
            // Each holds back a seen or watched record, or the typing and read marks, Facebook would send.
            Settings.VIEW_STORIES_ANONYMOUSLY,
            Settings.DONT_SEND_REEL_WATCH_HISTORY,
            Settings.WATCH_LIVES_UNCOUNTED,
            Settings.HIDE_CHAT_TYPING,
            Settings.HIDE_COMMENT_TYPING,
            Settings.HIDE_READ_RECEIPTS,
            // Your active status never reported, which Facebook can tell apart from an app that's closed.
            Settings.APPEAR_OFFLINE,
            // Your own posts deleted one after another, a run Meta's servers see as it happens.
            Settings.DELETE_OWN_POSTS,
            // The same deletes on a schedule, once a day without a tap.
            Settings.DELETE_OLD_POSTS,
            // Uploads and reports held back: analytics, camera roll processing, motion, screenshots,
            // link history and saved searches.
            Settings.HOLD_ANALYTICS_UPLOADS,
            Settings.HOLD_CAMERA_ROLL_PROCESSING,
            Settings.HOLD_MOTION_SENSORS,
            // The place, date and camera a photo says about itself, taken out before it goes up.
            Settings.REMOVE_PHOTO_METADATA,
            Settings.BLOCK_SCREENSHOT_DETECTION,
            Settings.HOLD_LINK_HISTORY,
            Settings.DONT_SAVE_SEARCH_HISTORY,
            Settings.DONT_SAVE_PROFILE_VISITS,
            // The chat connection opened without calls, ad requests held back or answered as watched.
            Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER,
            Settings.BLOCK_GAME_ADS,
            Settings.ANSWER_REWARDED_GAME_ADS,
            // Uploads sent larger than Facebook asks for.
            Settings.UPLOAD_STORIES_IN_HD,
            Settings.UPLOAD_STORY_PHOTOS_IN_HD,
            Settings.UPLOAD_PHOTOS_IN_HD,
            Settings.ORIGINAL_CHAT_MEDIA,
            // A bigger copy of a photo asked for than Facebook asks for.
            Settings.FULL_SIZE_PHOTOS,
            // A value in a query changed: told to skip a part, a flag answered for this account.
            Settings.HIDE_STORY_PROMPTS,
            Settings.HIDE_NOTIFICATION_POST_FOOTER,
            Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS,
            Settings.HIDE_EDITS_UPSELLS,
            Settings.HIDE_REEL_CHIPS,
            Settings.HIDE_META_AI_IN_SEARCH,
            Settings.TURN_OFF_AUTO_TRANSLATION,
            // Another feed, order, date range or results tab asked for than this account is given.
            Settings.FOLLOWING_FEED_HOME,
            Settings.DEFAULT_COMMENT_ORDER,
            Settings.COMMENT_ORDER_IN_POST_MENU,
            Settings.DEFAULT_GROUP_ORDER,
            Settings.PROFILE_REELS_SORT_BUTTONS,
            Settings.SEARCH_DATE_RANGE,
            Settings.SEARCH_POSTS_TAB,
            Settings.SEARCH_VIDEOS_TAB,
            // Requests nobody tapped for: replies, hidden comments and translations.
            Settings.OPEN_REPLY_THREADS,
            Settings.LOAD_WHOLE_REPLY_THREADS,
            Settings.SHOW_HIDDEN_COMMENTS,
            Settings.TRANSLATE_EVERY_COMMENT);

    /** The red on the dark looks: Material's error tone 60, which reads on the black and charcoal pages. */
    static final int DARK_RED = 0xFFFF5449;

    private MetaSees() {
    }

    private static Set<String> keys(BooleanSetting... settings) {
        Set<String> keys = new HashSet<>();
        for (BooleanSetting setting : settings) keys.add(setting.key);
        return Collections.unmodifiableSet(keys);
    }

    /** Whether [row] is a switch Meta can see. */
    static boolean marked(Preference row) {
        String key = row.getKey();
        return key != null && KEYS.contains(key);
    }

    /** The red for [colors]: its own error red on a light look, a brighter one on a dark look. */
    static int red(ScreenColors colors) {
        return colors.light ? colors.error : DARK_RED;
    }

    /** The line under a marked switch. */
    static String line() {
        return L10n.t("Meta can see this.");
    }

    /**
     * Paints the red "!" and the red line on a marked row. Any other row is left as it was bound.
     * The line is part of the summary's text, so a screen reader reads it with the row.
     */
    static void paint(View row, Preference preference, ScreenColors colors) {
        if (!marked(preference)) return;
        int red = red(colors);
        int shown = preference.isEnabled() ? red : ScreenColors.half(red);
        TextView summary = row.findViewById(android.R.id.summary);
        if (summary == null) return;
        // Android hides an empty summary without clearing it, so a hidden one's text is another row's.
        CharSequence own = summary.getVisibility() == View.VISIBLE ? summary.getText() : null;
        summary.setText(withLine(own, shown, Math.round(summary.getTextSize() * 1.15f)));
        summary.setVisibility(View.VISIBLE);
    }

    /** What stands for the "!" in the line's text: the object character, which a screen reader skips. */
    static final char MARK = (char) 0xFFFC;

    /**
     * Leaves only the red line in [summary] when the row's description goes behind its "i".
     * Answers false for a summary with no line, which the caller hides as before.
     */
    static boolean keepOnlyLine(TextView summary) {
        CharSequence text = summary.getText();
        if (!(text instanceof Spanned)) return false;
        Spanned spanned = (Spanned) text;
        Line[] lines = spanned.getSpans(0, spanned.length(), Line.class);
        if (lines.length == 0) return false;
        int start = spanned.getSpanStart(lines[0]);
        if (start > 0) summary.setText(spanned.subSequence(start, spanned.length()));
        summary.setVisibility(View.VISIBLE);
        return true;
    }

    /**
     * [own] with the red line after it, on a line of its own, led by the red "!" drawn [size] px
     * across. A line already there isn't doubled.
     */
    static CharSequence withLine(@Nullable CharSequence own, int color, int size) {
        CharSequence base = own;
        if (own instanceof Spanned) {
            Spanned spanned = (Spanned) own;
            Line[] lines = spanned.getSpans(0, spanned.length(), Line.class);
            if (lines.length > 0) {
                int start = spanned.getSpanStart(lines[0]);
                base = spanned.subSequence(0, Math.max(0, start - 1));
            }
        }
        SpannableStringBuilder text = new SpannableStringBuilder();
        if (!TextUtils.isEmpty(base)) text.append(base).append('\n');
        int start = text.length();
        text.append(MARK).append(' ').append(line());
        Bang bang = new Bang(color, size);
        bang.setBounds(0, 0, size, size);
        text.setSpan(new ImageSpan(bang, ImageSpan.ALIGN_BOTTOM), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new Line(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** The red line's color, a type of its own so the line can be found again. */
    static final class Line extends ForegroundColorSpan {
        Line(int color) {
            super(color);
        }
    }

    /** Material's error outline: a ring with an "!" in it, in one color. */
    static final class Bang extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Bang(int color, int size) {
            this.size = size;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            // In the 24 by 24 grid Material draws it on: a ring 2 wide at radius 9, a bar from 8 to 12
            // and a dot at 16.
            float unit = Math.min(bounds.width(), bounds.height()) / 24f;
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * unit);
            canvas.drawCircle(x, y, 9 * unit, paint);
            canvas.drawLine(x, y - 4 * unit, x, y, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y + 4 * unit, 1.2f * unit, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
