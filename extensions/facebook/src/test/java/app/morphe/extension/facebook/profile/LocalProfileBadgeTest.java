/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;
import android.widget.FrameLayout;

import com.facebook.rendercore.text.RCTextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.profile.LocalProfileCountsForTests.Screen;
import app.morphe.extension.facebook.profile.LocalProfileCountsForTests.SessionScreen;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;

/** #280. The S22's centered profile header, including the space after the clickable name. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LocalProfileBadgeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final char SPACE = 0xa0;
    private static final String NAME = "Taylor Park" + SPACE;
    private ActivityController<Activity> window;
    private FrameLayout root;
    private FrameLayout holder;
    private FrameLayout picture;
    private RCTextView name;
    private BooleanSetting badge;

    @Before public void start() {
        Settings.LOCAL_PROFILE_COUNTS.save(false);
        badge = (BooleanSetting) Setting.getSettingFromPath("hushfacebook_local_profile_badge");
        assertNotNull("the badge needs its own switch", badge);
        assertFalse(badge.defaultValue);
        window = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = window.get();
        root = new FrameLayout(activity);
        activity.setContentView(root);
        root.layout(0, 0, 1080, 2316);
        FrameLayout header = box(root, 0, 0, 1080, 959);
        box(header, 0, 0, 1080, 720);
        picture = box(header, 298, 339, 782, 823);
        FrameLayout row = box(header, 0, 834, 1080, 970);
        FrameLayout column = box(row, 34, 0, 1046, 136);
        FrameLayout button = box(column, 135, 30, 877, 106);
        button.setFocusable(true);
        holder = box(button, 0, 0, 742, 76);
        name = new RCTextView(activity);
        holder.addView(name);
        name.layout(184, 0, 559, 76);
        name.label = NAME;
    }

    private static FrameLayout box(FrameLayout parent, int left, int top, int right, int bottom) {
        FrameLayout box = new FrameLayout(parent.getContext());
        parent.addView(box);
        box.layout(left, top, right, bottom);
        return box;
    }

    @After public void restore() {
        if (window != null) window.pause().stop().destroy();
        PauseForTests.resume();
        if (badge != null) badge.resetToDefault();
        Settings.LOCAL_PROFILE_COUNTS.resetToDefault();
        LocalProfileCounts.forgetForTests();
    }

    private void open(Object screen) throws Exception {
        LocalProfileCounts.opened(screen);
        Class.forName("app.morphe.extension.facebook.profile.LocalProfileBadge")
                .getMethod("watch", Object.class, View.class).invoke(null, screen, root);
    }

    private boolean shown() {
        root.getViewTreeObserver().dispatchOnPreDraw();
        Bitmap pixels = Bitmap.createBitmap(holder.getWidth(), holder.getHeight(), Bitmap.Config.ARGB_8888);
        holder.draw(new Canvas(pixels));
        int blue = 0;
        int white = 0;
        for (int y = 0; y < pixels.getHeight(); y++) {
            for (int x = 0; x < pixels.getWidth(); x++) {
                int pixel = pixels.getPixel(x, y);
                if (pixel == Color.TRANSPARENT) continue;
                assertTrue("nothing covers the name", x >= name.getRight());
                if (Color.blue(pixel) > Color.red(pixel)) blue++;
                if (pixel == Color.WHITE) white++;
            }
        }
        if (blue == 0 && white == 0) return false;
        assertTrue("a blue disc with a white check", blue > 300 && white > 30);
        return true;
    }

    @Test public void anUnreadableProfileIdIsNotTheOwnProfileShortcut() throws Exception {
        SessionScreen screen = new SessionScreen(null, LocalProfileCountsForTests.VIEWER);
        screen.getArguments().putString(LocalProfileCounts.PROFILE_ID_ARGUMENT, "42");
        badge.save(true);
        open(screen);
        assertFalse(shown());
    }

    @Test public void ownHeaderDrawsOnlyWhileEnabledAndRunning() throws Exception {
        SessionScreen own = new SessionScreen(-1L, LocalProfileCountsForTests.VIEWER);
        badge.save(true);
        open(own);
        assertTrue(shown());
        assertSame(NAME, name.getText());
        assertEquals("no extra tap target", 1, holder.getChildCount());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(shown());
        PauseForTests.resume();
        assertTrue(shown());
        badge.save(false);
        assertFalse(shown());
    }

    @Test public void skipsOtherProfilesAndUnknownViewers() throws Exception {
        badge.save(true);
        open(new SessionScreen(42L, LocalProfileCountsForTests.VIEWER));
        assertFalse(shown());
        open(new Screen(null, true, null));
        assertFalse(shown());
        open(new Screen(null, false, LocalProfileCountsForTests.VIEWER));
        assertFalse(shown());
    }

    @Test public void aNativeBadgeOrAMissingPictureDoesNotGetAnOverlay() throws Exception {
        badge.save(true);
        Screen own = LocalProfileCountsForTests.own();
        open(own);
        name.label = NAME + SPACE;
        assertFalse("the verified Page's extra span", shown());
        name.label = NAME;
        assertTrue(shown());
        picture.setVisibility(View.GONE);
        assertFalse("a name outside the header", shown());
        picture.setVisibility(View.VISIBLE);
        assertTrue(shown());
        name.layout(0, 0, holder.getWidth(), 76);
        assertFalse("no room beside the name", shown());
    }
}
