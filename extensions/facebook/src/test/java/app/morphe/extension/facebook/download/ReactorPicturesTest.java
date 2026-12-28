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

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.View;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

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
}
