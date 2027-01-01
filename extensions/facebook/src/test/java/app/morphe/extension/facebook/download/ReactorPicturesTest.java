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
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
        Object request;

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

    /**
     * The addresses a phone's log showed on 591: a row that wasn't on the list's first screen is drawn
     * from a 120 px copy, with the 480 px address the list asked for a step further in. Other people's
     * can be near too.
     */
    @Test
    public void theBiggestSizeOfThePictureDrawnIsTheOneFetched() {
        String big = "https://scontent-iad3-1.xx.fbcdn.net/v/t39.30808-1/471_n.jpg?stp=cp0_dst-jpg_e48_fr_q65_tt6"
                + "&_nc_cat=1&cstp=mx960x958&ctp=s480x480&oh=00_AY&oe=6777";
        String drawn = big.replace("ctp=s480x480", "ctp=s120x120");
        String someoneElses = big.replace("471_n", "982_n");
        assertEquals(big, ReactorPictures.biggest(Arrays.asList(drawn, someoneElses, big)));
        assertEquals("the one drawn is big already", big, ReactorPictures.biggest(Arrays.asList(big, drawn)));
        assertEquals("never someone else's", drawn, ReactorPictures.biggest(Arrays.asList(drawn, someoneElses)));
        assertNull(ReactorPictures.biggest(new ArrayList<>()));

        Picture row = new Picture(new Object[]{android.net.Uri.parse(drawn), new Object[]{someoneElses, new Object[]{big}}});
        row.setBounds(0, 0, 100, 100);
        Row view = new Row(RuntimeEnvironment.getApplication(), row);
        view.layout(0, 0, 1000, 100);
        assertEquals(big, ReactorPictures.pictureAt(view, 50, 50).url);
    }

    @Test
    public void anAddressSaysHowBigItsPictureIs() {
        assertEquals("the size that's signed", 112, ReactorPictures.sizeOf(AVATAR));
        assertEquals("the size Facebook draws goes first", 480, ReactorPictures.sizeOf(AVATAR + "&cstp=mx960x958&ctp=s480x480"));
        assertEquals("the picture's own size isn't the one asked for", 0,
                ReactorPictures.sizeOf(AVATAR.replace("_s112x112", "") + "&cstp=mx960x958"));
        assertEquals(0, ReactorPictures.sizeOf(null));

        Bitmap small = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        assertTrue(ReactorPictures.worthFetching(small, AVATAR.replace("s112x112", "s480x480")));
        assertTrue("one that doesn't say may be bigger", ReactorPictures.worthFetching(small, AVATAR.replace("_s112x112", "")));
        assertFalse("the same size again", ReactorPictures.worthFetching(small, AVATAR.replace("s112x112", "s240x240")));
        assertFalse("big enough already", ReactorPictures.worthFetching(
                Bitmap.createBitmap(456, 456, Bitmap.Config.ARGB_8888), AVATAR.replace("s112x112", "s720x720")));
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

        // Past the platform's long press and short of our own timer, a hold opened the profile on the S22.
        int shortHold = ViewConfiguration.getLongPressTimeout() + 50;
        assertEquals("a short hold on the name is Facebook's", Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
                press(activity, screen, onName, y, shortHold));
        assertEquals(0, ShadowDialog.getShownDialogs().size());
        assertEquals("a short hold opens no profile", Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL),
                press(activity, screen, onPicture, y, shortHold));
        Dialog afterHold = ShadowDialog.getLatestDialog();
        assertNotNull("a short hold opened the picture", afterHold);
        afterHold.dismiss();
        waitFor(50);
        ShadowDialog.reset();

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

    /**
     * A reaction list the way Facebook's keeps one: only the rows on screen are views, and a row that
     * scrolls away is gone. Each entry of [people] is what its row draws at the picture's spot: a
     * bitmap, an address, "loading" for a picture still on its way, or null for a heading.
     */
    static final class People extends RecyclerView {
        static final int ROW = 100;
        final List<Object> people = new ArrayList<>();
        final Map<Integer, Row> shown = new HashMap<>();
        final int side;
        int offset;

        People(Context context, int side, Object... people) {
            super(context, true);
            this.side = side;
            this.people.addAll(Arrays.asList(people));
        }

        private int most() {
            return Math.max(0, people.size() * ROW - getHeight());
        }

        @Override
        public boolean canScrollVertically(int direction) {
            return direction > 0 ? offset < most() : offset > 0;
        }

        @Override
        public void scrollBy(int x, int y) {
            offset = Math.max(0, Math.min(offset + y, most()));
            fill();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            fill();
        }

        /** Draws what entry [position] holds now, as a picture that finished loading. */
        void redraw(int position) {
            Row gone = shown.remove(position);
            if (gone != null) removeViewInLayout(gone);
            fill();
        }

        void fill() {
            for (Integer position : new ArrayList<>(shown.keySet())) {
                int top = position * ROW - offset;
                if (top + ROW <= 0 || top >= getHeight()) removeViewInLayout(shown.remove(position));
            }
            for (int position = 0; position < people.size(); position++) {
                int top = position * ROW - offset;
                if (top + ROW <= 0 || top >= getHeight()) continue;
                Row row = shown.get(position);
                if (row == null) {
                    Object person = people.get(position);
                    if (person == null) {
                        row = new Row(getContext());
                    } else {
                        Picture picture = new Picture(new Object[]{"cache key", person});
                        picture.setBounds(10, 10, 10 + side, 10 + side);
                        row = new Row(getContext(), picture);
                    }
                    addViewInLayout(row, -1, new FrameLayout.LayoutParams(getWidth(), ROW), true);
                    shown.put(position, row);
                }
                row.layout(0, top, getWidth(), top + ROW);
            }
        }
    }

    private static Bitmap face(int color) {
        Bitmap face = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888);
        face.eraseColor(color);
        return face;
    }

    private static final int FACE_SIDE = 40;

    /** [people] in a list 350 px tall, so three and a half rows of it are on screen, with the tap switch on. */
    private People listOf(Object... entries) {
        Settings.HOLD_REACTOR_PICTURE.save(true);
        Settings.TAP_REACTOR_PICTURE.save(true);
        controller = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = controller.get();
        if (activity.getActionBar() != null) activity.getActionBar().hide();
        People people = new People(activity, FACE_SIDE, entries);
        screen = new Screen(activity);
        screen.addView(people, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 350));
        activity.setContentView(screen);
        controller.windowFocusChanged(true);
        waitFor(50);
        ReactorPictures.listShown(null, people);
        return people;
    }

    private ActivityController<Activity> controller;
    private Screen screen;

    /** Opens the picture of the person at [position], who has to be on screen. */
    private Dialog open(People people, int position) {
        int[] at = new int[2];
        people.getLocationOnScreen(at);
        tap(controller.get(), screen, at[0] + 30, at[1] + position * People.ROW - people.offset + 30);
        Dialog shown = ShadowDialog.getLatestDialog();
        assertNotNull("the picture didn't open", shown);
        return shown;
    }

    private static <T extends View> T find(Dialog dialog, Class<T> type, String text) {
        ArrayDeque<View> left = new ArrayDeque<>();
        left.add(dialog.getWindow().getDecorView());
        while (!left.isEmpty()) {
            View view = left.poll();
            if (type.isInstance(view) && (text == null || text.contentEquals(((TextView) view).getText()))) return type.cast(view);
            if (view instanceof ViewGroup) {
                for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) left.add(((ViewGroup) view).getChildAt(i));
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " " + text);
    }

    /** The color of the picture up in [dialog], or 0 with none. */
    private static int faceUp(Dialog dialog) {
        BitmapDrawable drawable = (BitmapDrawable) find(dialog, ImageView.class, null).getDrawable();
        return drawable == null || drawable.getBitmap() == null ? 0 : drawable.getBitmap().getPixel(200, 200);
    }

    /**
     * Previous and Next go through everyone in the list's order (#796), a list the screen shows only
     * part of included, over a heading on the way, and the list follows along behind the picture.
     */
    @Test
    public void previousAndNextGoThroughEveryoneInTheListsOrder() {
        int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE};
        People people = listOf(face(colors[0]), face(colors[1]), face(colors[2]), null, face(colors[3]), face(colors[4]),
                face(colors[5]), face(colors[6]));
        Dialog dialog = open(people, 1);
        Button previous = find(dialog, Button.class, "Previous");
        Button next = find(dialog, Button.class, "Next");
        assertEquals(colors[1], faceUp(dialog));
        assertTrue(previous.isEnabled() && next.isEnabled());
        for (int i = 2; i < colors.length; i++) {
            next.performClick();
            waitFor(1_000);
            assertEquals("Next, person " + i, colors[i], faceUp(dialog));
        }
        assertEquals("the list didn't follow", people.most(), people.offset);
        for (int i = colors.length - 2; i >= 0; i--) {
            assertTrue("Previous stopped before person " + i, previous.isEnabled());
            previous.performClick();
            waitFor(1_000);
            assertEquals("Previous, person " + i, colors[i], faceUp(dialog));
        }
        assertFalse("nobody is before the first", previous.isEnabled());
        assertTrue(next.isEnabled());
        assertTrue("a step closed the picture", dialog.isShowing());
        dialog.dismiss();
    }

    /** At the end of what's loaded, Next waits for Facebook to add more, and goes gray when nobody comes. */
    @Test
    public void nextWaitsForMorePeopleAndStopsAtTheLast() {
        People people = listOf(face(Color.RED), face(Color.GREEN));
        Dialog dialog = open(people, 1);
        Button next = find(dialog, Button.class, "Next");
        // Two rows fill less than the list, and nothing is after the last, so Next has nowhere to go yet.
        assertFalse(next.isEnabled());
        dialog.dismiss();

        people.people.addAll(Arrays.asList(face(Color.BLUE), face(Color.YELLOW)));
        people.fill();
        dialog = open(people, 2);
        next = find(dialog, Button.class, "Next");
        next.performClick();
        assertEquals(Color.YELLOW, faceUp(dialog));
        assertFalse(next.isEnabled());
        dialog.dismiss();

        // A heading is after the last one, so Next has something to try: more people turn up under it.
        people.people.add(null);
        people.fill();
        people.scrollBy(0, 1_000);
        dialog = open(people, 3);
        next = find(dialog, Button.class, "Next");
        assertTrue(next.isEnabled());
        next.performClick();
        waitFor(1_500);
        assertEquals("the old picture was still up while the list loaded", 0, faceUp(dialog));
        people.people.set(4, face(Color.CYAN));
        // The list draws both rows again into new ones, the one shown included.
        people.redraw(3);
        people.redraw(4);
        waitFor(600);
        assertEquals("more people came and Next missed them", Color.CYAN, faceUp(dialog));

        people.people.add(null);
        people.fill();
        dialog.dismiss();
        dialog = open(people, 4);
        next = find(dialog, Button.class, "Next");
        next.performClick();
        waitFor(ReactorSlides.ROW_WAIT_MS + 1_500);
        assertEquals("the last person's picture didn't come back", Color.CYAN, faceUp(dialog));
        assertFalse(next.isEnabled());
        assertTrue(find(dialog, Button.class, "Previous").isEnabled());
        dialog.dismiss();
    }

    /** A picture still loading in its row comes up once it has, and another tap on Next doesn't wait for it. */
    @Test
    public void aPictureStillLoadingComesUpOnceItHas() {
        People people = listOf(face(Color.RED), "loading", face(Color.BLUE), face(Color.GREEN));
        Dialog dialog = open(people, 0);
        Button next = find(dialog, Button.class, "Next");
        next.performClick();
        waitFor(500);
        assertEquals(0, faceUp(dialog));
        assertEquals(View.VISIBLE, find(dialog, ProgressBar.class, null).getVisibility());
        people.people.set(1, face(Color.YELLOW));
        ((Picture) people.shown.get(1).mounted[0]).request = new Object[]{people.people.get(1)};
        waitFor(300);
        assertEquals(Color.YELLOW, faceUp(dialog));
        assertEquals(View.GONE, find(dialog, ProgressBar.class, null).getVisibility());
        dialog.dismiss();

        people = listOf(face(Color.RED), "loading", face(Color.BLUE), face(Color.GREEN));
        dialog = open(people, 0);
        next = find(dialog, Button.class, "Next");
        next.performClick();
        next.performClick();
        assertEquals("Next waited for the picture that's loading", Color.BLUE, faceUp(dialog));
        waitFor(ReactorSlides.PICTURE_WAIT_MS + 500);
        assertEquals("the passed one came up late", Color.BLUE, faceUp(dialog));
        dialog.dismiss();
    }

    /** One person alone has nobody to go to, so there are no buttons, and a tap still closes the picture. */
    @Test
    public void onePersonAloneHasNoButtons() {
        Dialog dialog = open(listOf(face(Color.RED)), 0);
        assertFalse(find(dialog, Button.class, "Next").isShown());
        assertFalse(find(dialog, Button.class, "Previous").isShown());
        ((ViewGroup) dialog.findViewById(android.R.id.content)).getChildAt(0).performClick();
        assertFalse(dialog.isShowing());
    }

    /** A quick tap at ([x], [y]) through the window's callback, as Android sends one; what the screen heard. */
    private static List<Integer> tap(Activity activity, Screen screen, int x, int y) {
        return press(activity, screen, x, y, 20);
    }

    private static List<Integer> press(Activity activity, Screen screen, int x, int y, long held) {
        screen.taken.clear();
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
            try {
                activity.getWindow().getCallback().dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
            waitFor(action == MotionEvent.ACTION_DOWN ? held : 20);
        }
        return new ArrayList<>(screen.taken);
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }
}
