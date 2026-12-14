/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.facebook.settings.pictures.PicturePair;
import app.morphe.extension.facebook.settings.pictures.Sketches;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;

/**
 * Hushfacebook's side of the help sheet's pictures: which rows have one, the page's colors for it, Facebook's
 * tab icons, the labels and the line a screen reader reads, in Facebook's language. The pictures themselves are
 * {@link Sketches} drawn by {@link PicturePair}, which know nothing of Hushfacebook.
 */
final class SettingPictures {
    /** The picture's tag in the help sheet, for the tests. */
    static final String TAG = "hushfacebook_help_picture";
    /** Purple's fill, for the accent's picture while Facebook's blue is the accent in use. */
    static final int PURPLE = 0xFF9360F7;
    /** The keys whose sketch has failed, each logged once. */
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    private SettingPictures() {
    }

    /** Whether [key]'s row has a picture to show. */
    static boolean has(@Nullable String key) {
        return Sketches.of(key) != null;
    }

    /**
     * The picture of what [key]'s row titled [title] changes, or null when it has none or it can't be built.
     * Never throws.
     */
    @Nullable
    static View view(Context context, @Nullable String key, CharSequence title) {
        Sketches.Sketch sketch = Sketches.of(key);
        if (sketch == null) return null;
        try {
            CharSequence off = sketch.off != null ? sketch.off.get() : L10n.t("Off");
            CharSequence on = sketch.on != null ? sketch.on.get() : L10n.t("On");
            CharSequence said = L10n.f("Picture: %1$s, %2$s, then %3$s", title, off, on);
            PicturePair pair = new PicturePair(context, sketch, palette(ScreenColors.current()), icons(context),
                    off, on, said, failure -> failed(key, failure));
            pair.setTag(TAG);
            return pair;
        } catch (Throwable failure) {
            failed(key, failure);
            return null;
        }
    }

    /**
     * The page's colors as a picture's: the phone's screen is the page, its bezel the cards' edge, the quiet
     * shapes the title's color faintly over the page, the changed part the accent, and the color the accent
     * setting gives Facebook's blue for that setting's own picture.
     */
    static PicturePair.Palette palette(ScreenColors colors) {
        return new PicturePair.Palette(colors.background, colors.outline,
                PicturePair.Palette.blend(colors.title, colors.background, 0.16f),
                PicturePair.Palette.blend(colors.title, colors.background, 0.09f),
                PicturePair.Palette.blend(colors.title, colors.background, 0.42f),
                colors.accent, colors.summary, pickedAccent());
    }

    /**
     * The color Facebook's blue turns into with an accent in use, else purple, so the accent's picture always
     * shows a change.
     */
    static int pickedAccent() {
        int shown = AccentColor.themedBlue(PicturePair.Phone.FACEBOOK_BLUE);
        return (shown & 0xffffff) != (PicturePair.Phone.FACEBOOK_BLUE & 0xffffff) ? shown : PURPLE;
    }

    /** Facebook's own icons by name, from the app the settings run in; null where it has none of the names. */
    static PicturePair.Icons icons(Context context) {
        return names -> {
            for (String name : names) {
                try {
                    int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
                    Drawable drawable = id == 0 ? null : context.getDrawable(id);
                    if (drawable != null) return drawable;
                } catch (RuntimeException missing) {
                    // The next name, or a plain shape.
                }
            }
            return null;
        };
    }

    private static void failed(@Nullable String key, Throwable failure) {
        if (key == null || FAILED.add(key)) {
            Logger.printInfo(() -> "Help sheet: no picture for " + key + ", its sketch failed: " + failure);
        }
    }

    /** Lets each sketch log its failure again. For tests. */
    static void forgetFailuresForTests() {
        FAILED.clear();
    }
}
