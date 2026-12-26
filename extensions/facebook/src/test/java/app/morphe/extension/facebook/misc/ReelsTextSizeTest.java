/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Text size on the Reels tab (#649): the Reels tab's context gets resources at its own font scale,
 * which hand strings and drawables back to Facebook's, follow Facebook's configuration as it
 * changes, and leave Facebook's own resources alone. Same as Text size, a paused Facebook and a
 * missing value give Facebook's resources back as they are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelsTextSizeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        ReelsTextSize.forgetForTests();
        PauseForTests.resume();
        Settings.REELS_TEXT_SIZE.resetToDefault();
    }

    /** The Reels tab's themed context as the patch leaves it: its getResources() asks the hook first. */
    static final class PatchedReelsContext extends ContextThemeWrapper {
        PatchedReelsContext(Context base) {
            super(base, 0);
        }

        @Override
        public Resources getResources() {
            return ReelsTextSize.resources(this, super.getResources());
        }
    }

    /** Facebook's own resources: strings come from its language packs, drawables from its own code. */
    static final class FacebookResources extends Resources {
        int drawables;

        @SuppressWarnings("deprecation")
        FacebookResources(Resources base) {
            super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
        }

        @Override
        public CharSequence getText(int id) {
            return "pack text " + id;
        }

        @Override
        public String getString(int id) {
            return "pack string " + id;
        }

        @Override
        public String getQuantityString(int id, int quantity) {
            return "pack plural " + id + " " + quantity;
        }

        @Override
        public Drawable getDrawable(int id, Theme theme) {
            drawables++;
            return new ColorDrawable(id);
        }
    }

    private static Activity activity() {
        return Robolectric.buildActivity(Activity.class).create().get();
    }

    private static float sp(Resources resources, float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.getDisplayMetrics());
    }

    @Test
    public void theListHasTextSizesOwnAndTheSevenSizesAndTheFileValuesRoundTrip() {
        assertEquals(ReelsTextSize.Size.SAME, Settings.REELS_TEXT_SIZE.defaultValue);
        assertTrue(Settings.REELS_TEXT_SIZE.rebootApp);
        assertEquals("hushfacebook_reels_text_size", Settings.REELS_TEXT_SIZE.key);
        String[] files = new String[ReelsTextSize.Size.values().length];
        for (int i = 0; i < files.length; i++) {
            ReelsTextSize.Size size = ReelsTextSize.Size.values()[i];
            files[i] = size.fileValue;
            assertSame(size, ReelsTextSize.Size.fromFile(size.fileValue));
        }
        assertArrayEquals(new String[]{"same", "85", "90", "100", "110", "115", "120", "130"}, files);
        assertNull(ReelsTextSize.Size.SAME.scale);
        for (TextSize.Scale scale : TextSize.Scale.values()) {
            assertSame(scale, ReelsTextSize.Size.valueOf(scale.name()).scale);
        }
        assertNull(ReelsTextSize.Size.fromFile("SAME"));
        assertNull(ReelsTextSize.Size.fromFile(130));
        assertNull(ReelsTextSize.Size.fromFile(null));
    }

    @Test
    public void sameAsTextSizeGivesFacebooksResourcesBackUntouched() {
        Activity activity = activity();
        Resources facebook = activity.getResources();
        PatchedReelsContext reels = new PatchedReelsContext(activity);
        assertSame(facebook, reels.getResources());
        assertSame(facebook, ReelsTextSize.resources(reels, facebook));
        assertNull(ReelsTextSize.resources(reels, null));
    }

    @Test
    public void aContextFirstAskedBeforeSettingsLoadUsesTheSameScaleAsLaterReels() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P130);
        Activity activity = activity();
        Resources facebook = activity.getResources();
        PatchedReelsContext early = new PatchedReelsContext(activity);
        SettingsContextRule.withoutContext(() -> assertSame(facebook, early.getResources()));
        Resources late = new PatchedReelsContext(activity).getResources();
        assertTrue(sp(late, 14f) > sp(facebook, 14f));
        assertEquals(sp(late, 14f), sp(early.getResources(), 14f), 0.001f);
    }

    @Test
    public void aChosenSizeScalesTheReelsTabsSpSizesAndLeavesFacebooksAlone() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P130);
        Activity activity = activity();
        Resources facebook = activity.getResources();
        float facebookScale = facebook.getConfiguration().fontScale;
        float facebookSp = sp(facebook, 10f);
        float phone = Resources.getSystem().getConfiguration().fontScale;

        PatchedReelsContext reels = new PatchedReelsContext(activity);
        Resources scaled = reels.getResources();
        assertNotSame(facebook, scaled);
        assertTrue(scaled instanceof ReelsTextSize.ReelsResources);
        assertEquals(phone * 1.3f, scaled.getConfiguration().fontScale, 0.0001f);
        assertEquals(sp(facebook, 13f) * phone / facebookScale, sp(scaled, 10f), 0.01f);
        assertEquals(facebook.getDisplayMetrics().density, scaled.getDisplayMetrics().density, 0.0001f);
        assertEquals(facebook.getDisplayMetrics().widthPixels, scaled.getDisplayMetrics().widthPixels);
        assertEquals("Facebook's own text keeps its size", facebookScale, facebook.getConfiguration().fontScale, 0.0001f);
        assertEquals(facebookSp, sp(facebook, 10f), 0.0001f);

        assertSame("the same context keeps the same resources", scaled, reels.getResources());
        assertSame("its theme reads the same scaled resources", scaled, reels.getTheme().getResources());
        assertNotSame("another Reels context gets its own", scaled, new PatchedReelsContext(activity).getResources());
    }

    @Test
    @Config(sdk = 34)
    public void aChosenSizeScalesThroughAndroid14sFontScaleConverterToo() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P85);
        Activity activity = activity();
        Resources facebook = activity.getResources();
        float phone = Resources.getSystem().getConfiguration().fontScale;
        Resources scaled = new PatchedReelsContext(activity).getResources();
        assertEquals(phone * 0.85f, scaled.getConfiguration().fontScale, 0.0001f);
        assertTrue("smaller text on the Reels tab", sp(scaled, 14f) < sp(facebook, 14f));
    }

    @Test
    public void stringsAndDrawablesStillComeFromFacebooksOwnResources() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P120);
        Activity activity = activity();
        FacebookResources facebook = new FacebookResources(activity.getResources());
        Resources scaled = ReelsTextSize.resources(new PatchedReelsContext(activity), facebook);
        assertNotSame(facebook, scaled);
        assertEquals("pack text 7", String.valueOf(scaled.getText(7)));
        assertEquals("pack string 8", scaled.getString(8));
        assertEquals("pack plural 9 2", scaled.getQuantityString(9, 2));
        Drawable drawable = scaled.getDrawable(0x112233, null);
        assertEquals(0x112233, ((ColorDrawable) drawable).getColor());
        assertEquals(1, facebook.drawables);
    }

    @Test
    public void aConfigurationChangeOnFacebooksSideReachesTheReelsResources() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P110);
        Activity activity = activity();
        Resources facebook = activity.getResources();
        float phone = Resources.getSystem().getConfiguration().fontScale;
        PatchedReelsContext reels = new PatchedReelsContext(activity);
        Resources scaled = reels.getResources();
        int turned = facebook.getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                ? Configuration.ORIENTATION_PORTRAIT : Configuration.ORIENTATION_LANDSCAPE;

        Configuration changed = new Configuration(facebook.getConfiguration());
        changed.orientation = turned;
        changed.uiMode = (changed.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
        changed.fontScale = 1.15f;
        facebook.updateConfiguration(changed, facebook.getDisplayMetrics());

        assertSame(scaled, reels.getResources());
        assertEquals(turned, scaled.getConfiguration().orientation);
        assertEquals(Configuration.UI_MODE_NIGHT_YES, scaled.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertEquals("the Reels size is still the phone's times the choice", phone * 1.1f,
                scaled.getConfiguration().fontScale, 0.0001f);
    }

    /**
     * #721: the context the patch makes in place of Facebook's plain ones, when Facebook's flag skips
     * the holder, scales the Reels tab's text the same way, and keeps the theme it's given.
     */
    @Test
    public void theContextMadeWithoutTheHolderScalesTheReelsTabsText() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P130);
        Activity activity = activity();
        float phone = Resources.getSystem().getConfiguration().fontScale;
        ReelsThemedContext reels = new ReelsThemedContext(activity, android.R.style.Theme_DeviceDefault);
        assertEquals("Text size on the Reels tab didn't reach the context made without the holder",
                phone * 1.3f, reels.getResources().getConfiguration().fontScale, 0.0001f);
        assertNotNull("the context lost its theme", reels.getTheme());
        assertEquals("Facebook's own text keeps its size",
                activity.getResources().getConfiguration().fontScale, phone, 0.0001f);

        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.SAME);
        ReelsThemedContext same = new ReelsThemedContext(activity, 0);
        assertSame(activity.getResources(), same.getResources());
    }

    @Test
    public void theChoiceIsReadOnceForEachReelsContext() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P130);
        Activity activity = activity();
        float phone = Resources.getSystem().getConfiguration().fontScale;
        PatchedReelsContext reels = new PatchedReelsContext(activity);
        assertEquals(phone * 1.3f, reels.getResources().getConfiguration().fontScale, 0.0001f);

        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.SAME);
        assertEquals("a change waits for a restart", phone * 1.3f, reels.getResources().getConfiguration().fontScale, 0.0001f);
        assertSame("a Reels context made after it reads the new choice", activity.getResources(),
                new PatchedReelsContext(activity).getResources());
    }

    @Test
    public void aPausedFacebookKeepsFacebooksResources() {
        Settings.REELS_TEXT_SIZE.save(ReelsTextSize.Size.P130);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        Activity activity = activity();
        assertSame(activity.getResources(), new PatchedReelsContext(activity).getResources());
    }
}
