/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.os.LocaleList;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Text size on Reels (#649): a size for the Reels tab's text of its own, from 85% to 130% of what
 * the phone's font size setting gives it, while the rest of Facebook keeps {@link TextSize}.
 *
 * <p>Facebook builds the Reels tab (its Video Home, in 588 and 589) in a themed context of its own,
 * a bare {@code ContextThemeWrapper} subclass made only by {@code
 * VideoHomeFragmentThemedContextHolder}. The patch gives that class a {@code getResources()} that
 * asks {@link #resources} first. Its text reads {@code Configuration.fontScale} and {@code
 * DisplayMetrics.scaledDensity} from those resources, as the rest of Facebook does from its own
 * (Reels text followed Text size on the S22: a name went from 80 to 93 px tall at 130%).
 *
 * <p>Facebook's resources are its own subclass: strings come from its downloaded language packs,
 * and drawables and layouts go through its own code too. So the Reels resources here are a second
 * {@link Resources} over the same assets, at the same configuration but the chosen font scale, as
 * Facebook's own wrapper is made, and they hand every string, drawable and layout lookup to
 * Facebook's. Dimensions, the theme and the display metrics come from the scaled copy, which is
 * what makes sp sizes larger or smaller. When Facebook's configuration changes (a rotation, dark
 * mode, a language or font size change), the copy takes the new one before it answers again.
 *
 * <p>The choice is read once for each Reels context, as Facebook first asks it for its resources,
 * so a change shows after a restart. Same as Text size, a paused Hushfacebook and any failure give
 * Facebook's own resources back untouched.
 */
public final class ReelsTextSize {
    /** The sizes the list offers: Text size's own, or a share of the phone's font size. */
    public enum Size {
        SAME(null, "same"),
        P85(TextSize.Scale.P85, "85"),
        P90(TextSize.Scale.P90, "90"),
        P100(TextSize.Scale.P100, "100"),
        P110(TextSize.Scale.P110, "110"),
        P115(TextSize.Scale.P115, "115"),
        P120(TextSize.Scale.P120, "120"),
        P130(TextSize.Scale.P130, "130");

        /** The share of the phone's font size, or null for Text size's own. */
        @Nullable
        public final TextSize.Scale scale;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Size(@Nullable TextSize.Scale scale, String fileValue) {
            this.scale = scale;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null when it names none this build knows. */
        @Nullable
        public static Size fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Size size : values()) {
                if (size.fileValue.equals(value)) return size;
            }
            return null;
        }
    }

    /** The Reels context asked last, so the next ask from it costs a few comparisons. */
    @Nullable
    private static volatile Own last;
    /** Every Reels context asked so far, each with its own resources or none. */
    private static final Map<Context, Own> all = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean loggedScaled;

    private ReelsTextSize() {
    }

    /** The choice in force: Same as Text size until the settings are ready and while Hushfacebook is paused. */
    private static Size chosen() {
        return Utils.settingsReady() ? Settings.REELS_TEXT_SIZE.get() : Size.SAME;
    }

    /** The phone's own font scale: the system resources follow its font size setting. */
    private static float phoneScale() {
        float scale = Resources.getSystem().getConfiguration().fontScale;
        return scale > 0f ? scale : 1f;
    }

    /**
     * From the getResources() of Facebook's Reels context, with what Facebook would give it:
     * resources at the Reels size, or [facebook] itself for Same as Text size. Never throws.
     */
    public static Resources resources(Context context, Resources facebook) {
        if (facebook == null) return null;
        try {
            Own own = last;
            if (own == null || own.facebook != facebook || own.context.get() != context) {
                own = find(context, facebook);
                last = own;
            }
            return own.current();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Text size on Reels: could not scale the Reels text", failure);
            return facebook;
        }
    }

    /** The resources this context has, made the first time it asks with [facebook]. */
    private static Own find(Context context, Resources facebook) {
        synchronized (all) {
            Own own = all.get(context);
            if (own != null && own.facebook == facebook) return own;
            Size size = own != null ? own.size : chosen();
            own = new Own(context, facebook, size);
            all.put(context, own);
            return own;
        }
    }

    /** Forgets every Reels context, for tests. */
    static void forgetForTests() {
        last = null;
        all.clear();
        loggedScaled = false;
    }

    /** One Reels context's resources: Facebook's, and the scaled copy when a size is chosen. */
    private static final class Own {
        final WeakReference<Context> context;
        final Resources facebook;
        final Size size;
        @Nullable
        final ReelsResources scaled;
        // Facebook's configuration as the copy last took it.
        private int orientation;
        private int uiMode;
        private int widthDp;
        private int heightDp;
        private int densityDpi;
        private float facebookScale;
        @Nullable
        private LocaleList locales;

        Own(Context context, Resources facebook, Size size) {
            this.context = new WeakReference<>(context);
            this.facebook = facebook;
            this.size = size;
            if (size.scale == null) {
                scaled = null;
                return;
            }
            Configuration now = facebook.getConfiguration();
            scaled = new ReelsResources(facebook, scaledCopy(now));
            remember(now);
            if (!loggedScaled) {
                loggedScaled = true;
                Logger.printDebug(() -> "Text size on Reels: Reels text at " + size.scale.percent
                        + "% of the phone's size, font scale " + scaled.getConfiguration().fontScale);
            }
        }

        private Configuration scaledCopy(Configuration now) {
            Configuration copy = new Configuration(now);
            //noinspection ConstantConditions: only made with a scale
            copy.fontScale = TextSize.target(phoneScale(), size.scale);
            return copy;
        }

        private void remember(Configuration now) {
            orientation = now.orientation;
            uiMode = now.uiMode;
            widthDp = now.screenWidthDp;
            heightDp = now.screenHeightDp;
            densityDpi = now.densityDpi;
            facebookScale = now.fontScale;
            locales = now.getLocales();
        }

        Resources current() {
            ReelsResources own = scaled;
            if (own == null) return facebook;
            Configuration now = facebook.getConfiguration();
            if (now.orientation != orientation || now.uiMode != uiMode || now.screenWidthDp != widthDp
                    || now.screenHeightDp != heightDp || now.densityDpi != densityDpi
                    || now.fontScale != facebookScale || now.getLocales() != locales) {
                synchronized (this) {
                    Configuration latest = facebook.getConfiguration();
                    own.updateConfiguration(scaledCopy(latest), facebook.getDisplayMetrics());
                    remember(latest);
                }
            }
            return own;
        }
    }

    /**
     * Facebook's resources at another font scale. Its own lookups give the dimensions, the theme
     * and the display metrics at that scale. Strings, drawables and layouts go to Facebook's, which
     * fill them from its language packs and its own drawable code.
     */
    static final class ReelsResources extends Resources {
        final Resources facebook;

        @SuppressWarnings("deprecation")
        ReelsResources(Resources facebook, Configuration scaled) {
            super(facebook.getAssets(), facebook.getDisplayMetrics(), scaled);
            this.facebook = facebook;
        }

        @NonNull
        @Override
        public CharSequence getText(int id) throws NotFoundException {
            return facebook.getText(id);
        }

        @Override
        public CharSequence getText(int id, CharSequence def) {
            return facebook.getText(id, def);
        }

        @NonNull
        @Override
        public String getString(int id) throws NotFoundException {
            return facebook.getString(id);
        }

        @NonNull
        @Override
        public String getString(int id, Object... formatArgs) throws NotFoundException {
            return facebook.getString(id, formatArgs);
        }

        @NonNull
        @Override
        public CharSequence getQuantityText(int id, int quantity) throws NotFoundException {
            return facebook.getQuantityText(id, quantity);
        }

        @NonNull
        @Override
        public String getQuantityString(int id, int quantity) throws NotFoundException {
            return facebook.getQuantityString(id, quantity);
        }

        @NonNull
        @Override
        public String getQuantityString(int id, int quantity, Object... formatArgs) throws NotFoundException {
            return facebook.getQuantityString(id, quantity, formatArgs);
        }

        @NonNull
        @Override
        public CharSequence[] getTextArray(int id) throws NotFoundException {
            return facebook.getTextArray(id);
        }

        @NonNull
        @Override
        public String[] getStringArray(int id) throws NotFoundException {
            return facebook.getStringArray(id);
        }

        @SuppressWarnings("deprecation")
        @Override
        public Drawable getDrawable(int id) throws NotFoundException {
            return facebook.getDrawable(id);
        }

        @Override
        public Drawable getDrawable(int id, @Nullable Theme theme) throws NotFoundException {
            return facebook.getDrawable(id, theme);
        }

        @SuppressWarnings("deprecation")
        @Override
        public Drawable getDrawableForDensity(int id, int density) throws NotFoundException {
            return facebook.getDrawableForDensity(id, density);
        }

        @Override
        public Drawable getDrawableForDensity(int id, int density, @Nullable Theme theme) {
            return facebook.getDrawableForDensity(id, density, theme);
        }

        @NonNull
        @Override
        public XmlResourceParser getLayout(int id) throws NotFoundException {
            return facebook.getLayout(id);
        }
    }
}
