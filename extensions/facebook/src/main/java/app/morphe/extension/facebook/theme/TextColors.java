/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.Drawable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.TextAppearanceSpan;
import android.text.style.URLSpan;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Text and splash colors (#721): six color codes, each blank for Facebook's own. A feed post's
 * text, the name at the top of a post, the names under the stories row, the Like, Comment and
 * Share labels under a post, the counts beside them and over them, and the logo Facebook draws
 * while it starts.
 *
 * <p>Text takes its color as a span laid over it last, so it wins over the color Facebook gave the
 * text. A post's links, mentions and hashtags keep their own: the post text's color goes only where
 * nothing else in the text set one. The splash logo is a blue circle with a white "f", so a color
 * matrix keyed on its red channel turns the blue into the picked color and leaves the white.
 *
 * <p>A paused Facebook, or one whose settings aren't read yet, keeps every color as it was.
 */
public final class TextColors {
    /** The six rows. */
    public enum Part { POST_TEXT, NAME, STORY_NAME, BUTTON, COUNT, SPLASH_LOGO }

    static final String FAMILY = FamilyNames.TEXT_COLORS;

    /** Counted under the patch's name each time one part is drawn in its picked color. */
    static final String POST_TEXT_COLORED = "post text drawn in the picked color";
    static final String NAME_COLORED = "name drawn in the picked color";
    static final String STORY_NAME_COLORED = "story name drawn in the picked color";
    static final String BUTTON_COLORED = "button label drawn in the picked color";
    static final String COUNT_COLORED = "count drawn in the picked color";
    static final String SPLASH_COLORED = "splash logo drawn in the picked color";

    /**
     * The FDS color tokens a button under a post draws its words and counts in when nothing is
     * pressed, and the FDS reactions bar its counts. Over a photo or a colored background the
     * tokens are others (SECONDARY_TEXT_ON_MEDIA, SECONDARY_TEXT_ON_COLOR).
     */
    static final Set<String> BUTTON_TOKENS =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList("PRIMARY_TEXT", "SECONDARY_TEXT")));

    /** The splash logo's own blue (#0866FF): its red channel is where the matrix starts. */
    static final int LOGO_RED = 0x08;

    /** Each count paint the reactions bar handed over, with the copy drawn in the picked color. */
    private static final Map<TextPaint, TextPaint> PAINTS = Collections.synchronizedMap(new WeakHashMap<>());

    private TextColors() {}

    /** The setting a part keeps its code in. */
    public static StringSetting setting(Part part) {
        switch (part) {
            case NAME: return Settings.NAME_COLOR;
            case STORY_NAME: return Settings.STORY_NAME_COLOR;
            case BUTTON: return Settings.BUTTON_COLOR;
            case COUNT: return Settings.COUNT_COLOR;
            case SPLASH_LOGO: return Settings.SPLASH_LOGO_COLOR;
            default: return Settings.POST_TEXT_COLOR;
        }
    }

    /** The opaque color picked for [part], or null for Facebook's own: blank, refused, paused or not ready. */
    @Nullable
    static Integer picked(Part part) {
        if (!Utils.settingsReady()) return null;
        Integer colour = MarkColors.colour(setting(part).get());
        return colour == null ? null : 0xFF000000 | colour;
    }

    /**
     * A post's text on its way into Facebook's builder, after Translate posts and Plain post text
     * have had it. Never throws.
     *
     * @return the text with the picked color where nothing in it set its own, or {@code text}
     */
    public static Spannable postText(Spannable text) {
        try {
            HookStatus.invoked(FAMILY);
            Integer colour = picked(Part.POST_TEXT);
            if (colour == null || text == null || text.length() == 0) return text;
            Spannable coloured = inGaps(text, colour);
            if (coloured != text) {
                HookStatus.bound(FAMILY, "post text");
                HookStatus.counted(FAMILY, POST_TEXT_COLORED);
            }
            return coloured;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "post text", failure);
            return text;
        }
    }

    /** The name at the top of a feed post, right after it goes into its text builder. Never throws. */
    public static CharSequence name(CharSequence text) {
        HookStatus.invoked(FAMILY);
        return whole(text, Part.NAME, "name", NAME_COLORED);
    }

    /** A name under the stories row, right after it goes into its text builder. Never throws. */
    public static CharSequence storyName(CharSequence text) {
        HookStatus.invoked(FAMILY);
        return whole(text, Part.STORY_NAME, "story name", STORY_NAME_COLORED);
    }

    /**
     * A button's words on their way into the FDS text that draws them, in [token]'s color. Only a
     * button under a post ([underPost]) in a plain text color changes: a pressed Like or a shared
     * post keeps Facebook's colour, and so does a button drawn over a photo. Words with a digit in
     * them are a count, the rest a label. Never throws.
     */
    public static CharSequence buttonText(boolean underPost, Object token, CharSequence text) {
        try {
            HookStatus.invoked(FAMILY);
            if (!underPost || text == null || text.length() == 0 || !plainText(token)) return text;
            boolean count = hasDigit(text);
            return whole(text, count ? Part.COUNT : Part.BUTTON, count ? "button count" : "button label",
                    count ? COUNT_COLORED : BUTTON_COLORED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "button text", failure);
            return text;
        }
    }

    /**
     * A count in the other reactions bar over a post, the one Facebook draws with FDS: the
     * reactions, comments, shares and views, on their way into the FDS text that draws them in
     * [token]'s color. Only a count made for that bar ([inBar]) in a plain text color changes; over
     * a photo or a colored background the bar keeps Facebook's colour. Every one is a count, a
     * reaction count that names people too. Never throws.
     */
    public static CharSequence barCount(boolean inBar, Object token, CharSequence text) {
        try {
            HookStatus.invoked(FAMILY);
            if (!inBar || !plainText(token)) return text;
            return whole(text, Part.COUNT, "bar count", COUNT_COLORED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "bar count", failure);
            return text;
        }
    }

    /**
     * The paint the reactions bar over a post draws a count with: the reactions, comments and
     * shares. Never throws.
     *
     * @return a copy of {@code paint} in the picked count color at Facebook's alpha, or {@code paint}
     */
    public static TextPaint countPaint(TextPaint paint) {
        try {
            HookStatus.invoked(FAMILY);
            Integer colour = picked(Part.COUNT);
            if (colour == null || paint == null) return paint;
            TextPaint copy = PAINTS.get(paint);
            if (copy == null) {
                copy = new TextPaint();
                PAINTS.put(paint, copy);
            }
            // Facebook can change its paint's size or colour after a theme change, so the copy follows.
            copy.set(paint);
            copy.setColor((paint.getColor() & 0xFF000000) | (colour & 0xFFFFFF));
            HookStatus.bound(FAMILY, "count paint");
            HookStatus.counted(FAMILY, COUNT_COLORED);
            return copy;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "count paint", failure);
            return paint;
        }
    }

    /**
     * The logo Facebook draws while it starts. Never throws.
     *
     * @return {@code logo} with its blue turned into the picked color, or {@code logo}
     */
    public static Drawable splashLogo(Drawable logo) {
        try {
            HookStatus.invoked(FAMILY);
            Integer colour = picked(Part.SPLASH_LOGO);
            if (colour == null || logo == null) return logo;
            Drawable mine = logo.mutate();
            mine.setColorFilter(new ColorMatrixColorFilter(logoMatrix(colour)));
            HookStatus.bound(FAMILY, "splash logo");
            HookStatus.counted(FAMILY, SPLASH_COLORED);
            return mine;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "splash logo", failure);
            return logo;
        }
    }

    /**
     * The matrix that takes the logo's blue to [colour] and its white to white: each channel comes
     * from the red one alone, which is {@link #LOGO_RED} in the blue and 255 in the white, and the
     * edges between them blend. Alpha stays.
     */
    static ColorMatrix logoMatrix(int colour) {
        float[] values = new float[20];
        int[] channels = {(colour >> 16) & 0xFF, (colour >> 8) & 0xFF, colour & 0xFF};
        for (int channel = 0; channel < 3; channel++) {
            float scale = (255f - channels[channel]) / (255f - LOGO_RED);
            values[channel * 5] = scale;
            values[channel * 5 + 4] = channels[channel] - LOGO_RED * scale;
        }
        values[18] = 1f;
        return new ColorMatrix(values);
    }

    /** [text] in [part]'s picked color over all of it, last, so it wins over Facebook's. */
    private static CharSequence whole(CharSequence text, Part part, String hook, String counted) {
        try {
            Integer colour = picked(part);
            if (colour == null || text == null || text.length() == 0) return text;
            SpannableString coloured = new SpannableString(text);
            coloured.setSpan(new Picked(colour), 0, coloured.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            HookStatus.bound(FAMILY, hook);
            HookStatus.counted(FAMILY, counted);
            return coloured;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, hook, failure);
            return text;
        }
    }

    /**
     * [text] with [colour] laid over each stretch no span of its own colors: links, mentions,
     * hashtags and colored words keep theirs. A span that colors the whole text is Facebook's
     * default, so it's covered too.
     */
    static Spannable inGaps(Spannable text, int colour) {
        int length = text.length();
        // Already colored on an earlier way through the builder.
        if (text.getSpans(0, length, Picked.class).length > 0) return text;
        boolean[] own = new boolean[length];
        for (CharacterStyle span : text.getSpans(0, length, CharacterStyle.class)) {
            if (!colours(span)) continue;
            int start = Math.max(0, text.getSpanStart(span));
            int end = Math.min(length, text.getSpanEnd(span));
            if (start == 0 && end == length) continue;
            for (int at = start; at < end; at++) own[at] = true;
        }
        List<int[]> gaps = new ArrayList<>();
        for (int at = 0; at < length; ) {
            if (own[at]) {
                at++;
                continue;
            }
            int end = at;
            while (end < length && !own[end]) end++;
            gaps.add(new int[]{at, end});
            at = end;
        }
        if (gaps.isEmpty()) return text;
        SpannableString coloured = new SpannableString(text);
        for (int[] gap : gaps) {
            coloured.setSpan(new Picked(colour), gap[0], gap[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return coloured;
    }

    /** Whether [span] sets the color of the text it covers. */
    private static boolean colours(CharacterStyle span) {
        if (span instanceof Picked) return false;
        return span instanceof ClickableSpan || span instanceof URLSpan || span instanceof ForegroundColorSpan
                || (span instanceof TextAppearanceSpan && ((TextAppearanceSpan) span).getTextColor() != null);
    }

    /** Whether [token] is an FDS color token of plain text on a post, by its name. */
    private static boolean plainText(Object token) {
        return token instanceof Enum && BUTTON_TOKENS.contains(((Enum<?>) token).name());
    }

    private static boolean hasDigit(CharSequence text) {
        for (int at = 0; at < text.length(); at++) {
            if (Character.isDigit(text.charAt(at))) return true;
        }
        return false;
    }

    /**
     * The picked color as a span. Two of the same color are equal, so text Facebook built again
     * with nothing changed compares equal to what it drew last and isn't laid out again.
     */
    static final class Picked extends ForegroundColorSpan {
        Picked(int colour) {
            super(colour);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Picked && ((Picked) other).getForegroundColor() == getForegroundColor();
        }

        @Override
        public int hashCode() {
            return getForegroundColor();
        }
    }
}
