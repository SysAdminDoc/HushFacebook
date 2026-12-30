/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Hold a profile picture to see it bigger (#796): off, the reaction list asks for its pictures at
 * Facebook's size; on, at four times that, no more than 720 px. A held point counts only on a
 * square picture between 24 and 160 dp, and only its own signed profile picture address is taken.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReactorPicturesTest {
    private static final String AVATAR =
            "https://scontent-iad3-1.xx.fbcdn.net/v/t39.30808-1/471_n.jpg?stp=cp0_dst-jpg_s112x112_tt6&_nc_cat=1&oh=00_AY&oe=6777";

    /** A drawable the way Facebook's image loading holds one: its request's address in a field. */
    static final class Picture extends ColorDrawable {
        final Object request;

        Picture(Object request) {
            this.request = request;
        }
    }

    /** A row the way Litho draws one: its drawables in an array, not as child views. */
    static final class Row extends View {
        final Object[] mounted;

        Row(Context context, Object... mounted) {
            super(context);
            this.mounted = mounted;
        }
    }

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        Settings.HOLD_REACTOR_PICTURE.resetToDefault();
        Settings.TAP_REACTOR_PICTURE.resetToDefault();
    }

    @Test
    public void theListAsksForBiggerPicturesOnlyWithTheSwitchOn() {
        Integer facebooks = 112;
        assertSame("off, Facebook's size goes through", facebooks, ReactorPictures.imageSize(facebooks));
        Settings.HOLD_REACTOR_PICTURE.save(true);
        assertEquals(Integer.valueOf(448), ReactorPictures.imageSize(facebooks));
        assertEquals("never past 720 px", 720, ReactorPictures.biggerSize(200));
        assertEquals("never smaller than Facebook's", 900, ReactorPictures.biggerSize(900));
        assertNull(ReactorPictures.imageSize(null));
    }

    @Test
    public void onlyASignedProfilePictureOnMetasServersCounts() {
        assertTrue(ReactorPictures.isAvatarUrl(AVATAR));
        assertFalse("a post's photo", ReactorPictures.isAvatarUrl(AVATAR.replace("t39.30808-1", "t39.30808-6")));
        assertFalse("unsigned", ReactorPictures.isAvatarUrl(AVATAR.replace("&oh=00_AY", "")));
        assertFalse("another host", ReactorPictures.isAvatarUrl(AVATAR.replace("xx.fbcdn.net", "xx.fbcdn.net.example.com")));
        assertFalse("plain http", ReactorPictures.isAvatarUrl(AVATAR.replace("https://", "http://")));
    }

    @Test
    public void aHoldFindsThePictureUnderTheFingerAndNothingBesideIt() {
        Context context = RuntimeEnvironment.getApplication();
        float density = context.getResources().getDisplayMetrics().density;
        int side = Math.round(40 * density);
        Picture picture = new Picture(new Object[]{"cache key", android.net.Uri.parse(AVATAR)});
        picture.setBounds(0, 0, side, side);
        ColorDrawable divider = new ColorDrawable();
        divider.setBounds(0, side, 1000, side + 2);
        Row row = new Row(context, divider, picture);
        row.layout(0, 0, 1000, side + 2);

        ReactorPictures.Picture held = ReactorPictures.pictureAt(row, side / 2, side / 2);
        assertNotNull("the picture under the finger", held);
        assertEquals(AVATAR, held.url);
        assertNull("the name beside it", ReactorPictures.pictureAt(row, side * 3, side / 2));
        assertFalse("a reaction badge is too small", ReactorPictures.isSquareAt(0, 0, Math.round(16 * density),
                Math.round(16 * density), 4, 4, Math.round(24 * density), Math.round(160 * density)));
    }

    /** The screen Facebook draws, noting every touch that reaches it. */
    static final class Screen extends FrameLayout {
        final List<Integer> taken = new ArrayList<>();

        Screen(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            taken.add(event.getActionMasked());
            return true;
        }
    }

    /**
     * Open the picture with a tap (#796): off, a tap on a picture is Facebook's and opens the
     * profile. On, a tap on the picture opens it big and the row gets a cancel instead of the lift,
     * while a tap on the name beside it still reaches the row whole.
     */
    @Test
    public void withTheTapSwitchOnATapOnThePictureOpensItAndATapOnTheNameStillOpensTheProfile() {
        Settings.HOLD_REACTOR_PICTURE.save(true);
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = controller.get();
        if (activity.getActionBar() != null) activity.getActionBar().hide();
        float density = activity.getResources().getDisplayMetrics().density;
        int side = Math.round(40 * density);
        // Facebook's decoded copy, big enough that nothing is fetched again.
        Picture picture = new Picture(new Object[]{"cache key", Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)});
        picture.setBounds(0, 0, side, side);
        Row row = new Row(activity, picture);
        Screen screen = new Screen(activity);
        screen.addView(row, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, side * 2));
        activity.setContentView(screen);
        controller.windowFocusChanged(true);
        waitFor(50);
        ReactorPictures.listShown(null, row);
        int[] at = new int[2];
        row.getLocationOnScreen(at);
        int onPicture = at[0] + side / 2;
        int onName = at[0] + side * 3;
        int y = at[1] + side / 2;

        assertEquals("off, the tap is Facebook's", Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
                tap(activity, screen, onPicture, y));
        assertEquals(0, ShadowDialog.getShownDialogs().size());

        Settings.TAP_REACTOR_PICTURE.save(true);
        assertEquals("on, the row hears a cancel and opens no profile",
                Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), tap(activity, screen, onPicture, y));
        Dialog shown = ShadowDialog.getLatestDialog();
        assertNotNull("the picture opened big", shown);
        assertTrue(shown.isShowing());
        shown.dismiss();
        waitFor(50);

        assertEquals("a tap on the name still opens the profile",
                Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), tap(activity, screen, onName, y));
        assertEquals(1, ShadowDialog.getShownDialogs().size());
    }

    /** A quick tap at ([x], [y]) through the window's callback, as Android sends one; what the screen heard. */
    private static List<Integer> tap(Activity activity, Screen screen, int x, int y) {
        screen.taken.clear();
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
            try {
                activity.getWindow().getCallback().dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
            waitFor(20);
        }
        return new ArrayList<>(screen.taken);
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }
}
