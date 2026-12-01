/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

@RunWith(RobolectricTestRunner.class)
public class FeedPhotoCopyTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String SMALL = "https://scontent.xx.fbcdn.net/v/t39.30808-6/1_2_n.jpg?cstp=mx2048x1536&ctp=s540x540&oh=1";
    private static final String BIG = "https://scontent.xx.fbcdn.net/v/t39.30808-6/1_2_n.jpg?cstp=mx2048x1536&ctp=s2048x2048&oh=2";
    private static final String AVATAR = "https://scontent.xx.fbcdn.net/v/t39.30808-1/9_n.jpg?ctp=s4000x4000&oh=3";

    /** Stands in for the image request Fresco keeps behind a Litho photo. */
    static final class Request {
        final Object uri;

        Request(Object uri) {
            this.uri = uri;
        }
    }

    /** A feed photo's view: its addresses a couple of references down, as Litho keeps them. */
    static final class PhotoView extends View {
        final Object mounted;

        PhotoView(Context context, String... urls) {
            super(context);
            List<Object> requests = new ArrayList<>();
            for (String url : urls) requests.add(new Request(url));
            mounted = requests.toArray();
        }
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

    private Activity activity;
    private Screen screen;

    @Before
    public void setUp() {
        Settings.DOWNLOAD_PHOTOS.save(true);
        Settings.COPY_FEED_PHOTOS.save(true);
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        activity = window.get();
        // The default theme's action bar lies over the top of the content here, where a phone's
        // screen is too small for it to count as photo-sized; Facebook's screens have none.
        if (activity.getActionBar() != null) activity.getActionBar().hide();
        screen = new Screen(activity);
        screen.addView(new PhotoView(activity, AVATAR, SMALL, BIG),
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        activity.setContentView(screen);
        window.windowFocusChanged(true);
        FeedPhotoCopy.activityResumed(activity);
        waitFor(100);
    }

    @After
    public void restore() {
        Settings.DOWNLOAD_PHOTOS.resetToDefault();
        Settings.COPY_FEED_PHOTOS.resetToDefault();
    }

    @Test
    public void picksTheBiggestSizeOfThePhotoNearestTheView() {
        assertTrue(FeedPhotoCopy.isPhotoUrl(SMALL));
        assertFalse("a profile picture is never the photo", FeedPhotoCopy.isPhotoUrl(AVATAR));
        assertFalse("an unsigned address is only a cache key",
                FeedPhotoCopy.isPhotoUrl("https://scontent.xx.fbcdn.net/v/t39.30808-6/1_2_n.jpg?ctp=s540x540"));
        assertEquals(540L * 405, FeedPhotoCopy.pixels(SMALL));
        String other = "https://scontent.xx.fbcdn.net/v/t39.30808-6/7_8_n.jpg?ctp=s4000x4000&oh=4";
        assertEquals(BIG, FeedPhotoCopy.biggestOfShallowest(Arrays.asList(other, SMALL, BIG), Arrays.asList(3, 2, 4)));
        FeedPhotoCopy.Photo photo = FeedPhotoCopy.photoOf(screen.getChildAt(0));
        assertNotNull(photo);
        assertEquals(BIG, photo.url);
    }

    @Test
    public void aHeldPhotoOffersCopyAndKeepsTheLiftFromFacebook() {
        assertFalse(send(MotionEvent.ACTION_DOWN, 200, 300));
        waitFor(ViewConfiguration.getLongPressTimeout() * 2L + 200);
        assertTrue("the lift after the menu opened stays from Facebook", send(MotionEvent.ACTION_UP, 200, 300));
        assertEquals("Facebook heard the press end as a cancel",
                Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), screen.taken);
    }

    @Test
    public void aMovingFingerIsAScroll() {
        send(MotionEvent.ACTION_DOWN, 200, 300);
        send(MotionEvent.ACTION_MOVE, 200, 500);
        waitFor(ViewConfiguration.getLongPressTimeout() * 2L + 200);
        assertFalse(send(MotionEvent.ACTION_UP, 200, 500));
        assertEquals(Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), screen.taken);
    }

    @Test
    public void withTheSwitchOffEveryTouchGoesThrough() {
        Settings.COPY_FEED_PHOTOS.save(false);
        send(MotionEvent.ACTION_DOWN, 200, 300);
        waitFor(ViewConfiguration.getLongPressTimeout() * 2L + 200);
        assertFalse(send(MotionEvent.ACTION_UP, 200, 300));
        assertEquals(Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), screen.taken);
    }

    @Test
    public void nothingUnderTheFingerIsNoPhoto() {
        assertNull(FeedPhotoCopy.photoOf(new View(activity)));
    }

    @Test
    public void onlyMetasOwnHostIsAPhotoAddress() {
        assertFalse("fbcdn.net in another host's path isn't Meta's server",
                FeedPhotoCopy.isPhotoUrl("https://example.com/scontent.xx.fbcdn.net/v/t39.30808-6/1_2_n.jpg?oh=1"));
        assertFalse(FeedPhotoCopy.isPhotoUrl("https://fbcdn.net.example.com/x/fbcdn.net/v/t39.30808-6/1_2_n.jpg?oh=1"));
        assertTrue(FeedPhotoCopy.isPhotoUrl(BIG));
    }

    @Test
    public void textDrawnOverThePhotoStaysFacebooks() {
        TextView caption = new TextView(activity);
        caption.setText("A post's text, which Facebook's own long press copies");
        screen.addView(caption, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 150));
        // Laid out now: the shown window's next layout pass doesn't come from idling the looper here.
        screen.measure(View.MeasureSpec.makeMeasureSpec(screen.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screen.getHeight(), View.MeasureSpec.EXACTLY));
        screen.layout(screen.getLeft(), screen.getTop(), screen.getRight(), screen.getBottom());
        assertEquals(150, caption.getHeight());
        View decor = activity.getWindow().getDecorView();
        int[] at = new int[2];
        caption.getLocationOnScreen(at);
        assertNull(FeedPhotoCopy.photoAt(decor, at[0] + 50, at[1] + 50));
        assertEquals("text on top", FeedPhotoCopy.passedOver);
        assertNotNull("the photo under no text still counts",
                FeedPhotoCopy.photoAt(decor, at[0] + 50, at[1] + caption.getHeight() + 60));
    }

    @Test
    public void turningTheSwitchOnWatchesTheScreenAlreadyInFront() {
        Settings.COPY_FEED_PHOTOS.save(false);
        Activity shown = Robolectric.buildActivity(Activity.class).setup().get();
        FeedPhotoCopy.activityResumed(shown);
        assertFalse("off, nothing watches the screen's touches",
                Proxy.isProxyClass(shown.getWindow().getCallback().getClass()));
        Settings.COPY_FEED_PHOTOS.save(true);
        waitFor(10);
        assertTrue("on, the screen the settings close onto is watched without leaving it",
                Proxy.isProxyClass(shown.getWindow().getCallback().getClass()));
    }

    private long downTime;

    /** Sends a touch through the window's callback, as Android does. True when it was kept from Facebook. */
    private boolean send(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent event = MotionEvent.obtain(downTime, now, action, x, y, 0);
        try {
            int before = screen.taken.size();
            boolean handled = activity.getWindow().getCallback().dispatchTouchEvent(event);
            return handled && screen.taken.size() == before;
        } finally {
            event.recycle();
        }
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }
}
