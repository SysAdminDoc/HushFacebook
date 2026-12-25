/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.time.Duration;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The speaker over a paused reel (#665, #594), on the views the S22 showed with 589 (2026-12-07): with
 * Speaker above the play button on it sits a few dp over the play button, centered on it, and with
 * the switch off the corner's speaker is centered under the side column.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SpeakerSpotTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int WINDOW = 2316;

    private Context context;
    private FrameLayout window;
    private FrameLayout page;
    private FrameLayout controls;
    private View speaker;
    private View play;
    private View rewind;
    private View forward;
    private FrameLayout corner;
    private View column;
    private View cornerSpeaker;
    private int gap;

    @Before
    public void build() {
        context = RuntimeEnvironment.getApplication();
        gap = Math.round(SpeakerSpot.GAP_DP * context.getResources().getDisplayMetrics().density);
        PausedReelButtons.controlsSpeakerHookedForTests = true;
        window = group(null, 0, 0, 1080, WINDOW);
        page = group(window, 0, 76, 1080, 2116);
        group(page, 0, 0, 1080, 2040);
        controls = group(page, 0, 0, 1080, 2040);
        rewind = view(controls, 287, 961, 405, 1079);
        play = view(controls, 450, 931, 630, 1111);
        forward = view(controls, 675, 961, 793, 1079);
        corner = group(page, 0, 936, 1080, 2040);
        FrameLayout details = group(corner, 0, 0, 1080, 978);
        group(details, 0, 760, 945, 944);
        FrameLayout side = group(details, 945, 0, 1080, 944);
        column = group(side, 0, 0, 135, 944);
        group(corner, 0, 624, 1080, 905);
        group(corner, 0, 905, 1080, 1104);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.resetToDefault();
        Settings.HIDE_REEL_SOUND_BUTTON.resetToDefault();
        PausedReelButtons.controlsSpeakerHookedForTests = false;
        HookStatus.clear();
    }

    /** The controls' speaker, as the S22 had it: 481,844-599,962 on screen, 45 px over the play button. */
    private void controlsSpeaker() {
        speaker = view(controls, 481, 768, 599, 886);
    }

    /** The corner's speaker, as the S22 had it with the switch off: 933,1937-1057,2061 on screen. */
    private void cornerSpeaker() {
        cornerSpeaker = view(corner, 933, 1001, 1057, 1125);
    }

    private FrameLayout group(FrameLayout parent, int left, int top, int right, int bottom) {
        FrameLayout group = new FrameLayout(context);
        if (parent != null) parent.addView(group);
        group.layout(left, top, right, bottom);
        return group;
    }

    private View view(FrameLayout parent, int left, int top, int right, int bottom) {
        View view = new View(context);
        parent.addView(view);
        view.layout(left, top, right, bottom);
        return view;
    }

    private SpeakerSpot frame() {
        SpeakerSpot spot = new SpeakerSpot();
        spot.find(window, WINDOW);
        spot.place();
        return spot;
    }

    @Test
    public void theSpeakerSitsAFewDpOverThePlayButtonCenteredOnIt() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        controlsSpeaker();
        SpeakerSpot spot = frame();
        assertEquals("the speaker's bottom isn't " + SpeakerSpot.GAP_DP + " dp over the play button's top",
                play.getTop() - gap, speaker.getBottom());
        assertEquals("the speaker isn't centered on the play button", play.getLeft() + play.getWidth() / 2,
                speaker.getLeft() + speaker.getWidth() / 2);
        assertEquals("the speaker changed size", 118, speaker.getHeight());
        assertEquals("the play button moved", 931, play.getTop());
        assertEquals("rewind moved", 287, rewind.getLeft());
        assertEquals("forward moved", 961, forward.getTop());

        spot.place();
        assertEquals("a second frame moved it again", play.getTop() - gap, speaker.getBottom());
        speaker.layout(481, 768, 599, 886);
        spot.place();
        assertEquals("Facebook's next layout of it wasn't followed", play.getTop() - gap, speaker.getBottom());
        play.layout(450, 1031, 630, 1211);
        spot.place();
        assertEquals("the speaker didn't follow the play button's own place", 1031 - gap, speaker.getBottom());
    }

    /**
     * #665 (lotslove, 2026-12-13): "The speaker is not aligned vertically with the pause or play
     * button. Please reduce the gap between them." Each button draws its circle inside its own box,
     * and not always in the middle of it, so lining the boxes up left the circles off center and
     * further apart than the gap. The circles line up now, {@link SpeakerSpot#GAP_DP} apart.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void theSpeakersCircleSitsTheGapOverThePlayCircleCenteredOnIt() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        // The play circle is drawn 20 px in from the box's left and 8 from its right, 24 down from its top.
        play.setBackground(circle(20, 24, 8, 4));
        controlsSpeaker();
        speaker.setBackground(circle(10, 6, 14, 16));
        frame();

        int playCircleTop = play.getTop() + 24;
        int playCircleMiddle = play.getLeft() + (20 + 180 - 8) / 2;
        int speakerCircleBottom = speaker.getBottom() - 16;
        int speakerCircleMiddle = speaker.getLeft() + (10 + 118 - 14) / 2;
        assertEquals("the speaker's circle isn't " + SpeakerSpot.GAP_DP + " dp over the play circle",
                playCircleTop - gap, speakerCircleBottom);
        assertEquals("the speaker's circle isn't centered on the play circle", playCircleMiddle, speakerCircleMiddle);
        assertEquals("the play button moved", 931, play.getTop());
        assertEquals("the speaker changed size", 118, speaker.getHeight());
    }

    /** A filled circle drawn inside a button's box, [left], [top], [right] and [bottom] px in from its sides. */
    private static Drawable circle(int left, int top, int right, int bottom) {
        ShapeDrawable oval = new ShapeDrawable(new OvalShape());
        oval.getPaint().setColor(0x66000000);
        return new InsetDrawable(oval, left, top, right, bottom);
    }

    /**
     * #665 (lotslove, 2026-12-23, "Alignment is different"): on 0.29.0 the speaker sat exactly where
     * Facebook puts it, as on 0.28.0. The controls' speaker carries a transition key
     * ("mute_button_transition_key", 589's controls render), and Litho animates such a view by setting
     * its X and Y, its translation, to where Facebook laid it out. A move of its box alone was taken
     * back by that translation, and the next frame saw the box lined up and left it. Each frame now
     * goes by where the speaker and the play button are drawn, translation included.
     */
    @Test
    public void facebooksAnimationPuttingTheSpeakerBackIsFollowed() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        controlsSpeaker();
        SpeakerSpot spot = frame();
        assertEquals(play.getTop() - gap, speaker.getBottom());

        // The animation's last frame: Litho sets X and Y to Facebook's spot, 481,768 in the controls.
        speaker.setX(481);
        speaker.setY(768);
        spot.place();
        assertEquals("Facebook's animation put the speaker back and it stayed there",
                play.getY() - gap, speaker.getY() + speaker.getHeight(), 0.5f);
        assertEquals("the speaker isn't centered on the play button", play.getX() + play.getWidth() / 2f,
                speaker.getX() + speaker.getWidth() / 2f, 0.5f);
        spot.place();
        assertEquals("a second frame moved it again", play.getY() - gap, speaker.getY() + speaker.getHeight(), 0.5f);
    }

    /** A speaker or play button still sliding in, with a translation of its own, lines up where it's drawn. */
    @Test
    public void theSpeakerLinesUpWhereBothAreDrawn() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        controlsSpeaker();
        speaker.setTranslationY(-50);
        speaker.setTranslationX(30);
        play.setTranslationY(20);
        frame();
        assertEquals("the speaker isn't the gap over the play button as drawn",
                play.getY() - gap, speaker.getY() + speaker.getHeight(), 0.5f);
        assertEquals("the speaker isn't centered on the play button as drawn", play.getX() + play.getWidth() / 2f,
                speaker.getX() + speaker.getWidth() / 2f, 0.5f);
        assertEquals("the play button moved", 931, play.getTop());
    }

    @Test
    public void withTheSkipsHiddenThePlayButtonStillPlacesIt() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        controls.removeView(rewind);
        controls.removeView(forward);
        controlsSpeaker();
        frame();
        assertEquals(play.getTop() - gap, speaker.getBottom());
    }

    @Test
    public void theCornersSpeakerIsCenteredUnderTheSideColumnWithTheSwitchOff() {
        cornerSpeaker();
        frame();
        int columnMiddle = 945 + 135 / 2;
        assertEquals("the corner's speaker isn't centered under the side column", columnMiddle,
                cornerSpeaker.getLeft() + cornerSpeaker.getWidth() / 2);
        assertEquals("the corner's speaker moved up or down", 1001, cornerSpeaker.getTop());
        assertEquals("the corner's speaker changed size", 124, cornerSpeaker.getWidth());
        assertEquals("the side column moved", 0, column.getLeft());
    }

    @Test
    public void nothingMovesPausedOrWithTheSpeakerHidden() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        controlsSpeaker();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        frame();
        assertEquals("paused, the speaker moved", 886, speaker.getBottom());
        PauseForTests.resume();

        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(false);
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        cornerSpeaker();
        frame();
        assertEquals("with Hide the speaker button on, the corner's speaker moved", 933, cornerSpeaker.getLeft());

        Settings.HIDE_REEL_SOUND_BUTTON.save(false);
        PausedReelButtons.controlsSpeakerHookedForTests = false;
        frame();
        assertEquals("on a build without the patch, the corner's speaker moved", 933, cornerSpeaker.getLeft());
    }

    @Test
    public void theSwitchPicksWhichSpeakerMoves() {
        controlsSpeaker();
        frame();
        assertEquals("with the switch off, the controls' speaker moved", 886, speaker.getBottom());
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        cornerSpeaker();
        SpeakerSpot spot = frame();
        assertEquals("with the switch on, the corner's speaker moved", 933, cornerSpeaker.getLeft());
        assertEquals(play.getTop() - gap, speaker.getBottom());

        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(false);
        int bottom = speaker.getBottom();
        spot.place();
        assertEquals("turned off, the held speaker kept moving", bottom, speaker.getBottom());
        assertTrue("turned off, the speaker is still held", spot.held.isEmpty());
    }

    /**
     * A Litho host: it places its children itself and keeps their mounts from asking the window for a
     * layout, as Facebook's controls do when a reel is paused in a page of the same size.
     */
    private static final class MountingHost extends FrameLayout {
        boolean mounting;

        MountingHost(Context context) {
            super(context);
        }

        @Override
        public void requestLayout() {
            if (!mounting) super.requestLayout();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            // Litho's mount places each child.
        }
    }

    /**
     * Pass 28 on the S22 (2026-12-12): the paused reel's speaker stayed 45 px over Play, Facebook's
     * own gap, and no "Speaker lined up" line was logged. Litho mounts the paused controls into a page
     * of the same size without a layout pass, so a look made only after each layout never saw them.
     * The frames the controls are drawn in find the speaker too.
     */
    @Test
    public void controlsMountedWithoutALayoutPassAreFoundOnTheirFrames() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        MountingHost host = new MountingHost(activity);
        activity.setContentView(host, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        SpeakerSpot.watch(activity);
        int[] layouts = {0};
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(() -> layouts[0]++);
        idle(100);
        int width = host.getWidth();
        assertTrue("the page isn't laid out", width > 0 && host.getHeight() > 0);
        int laidOut = layouts[0];
        int gapHere = Math.round(SpeakerSpot.GAP_DP * activity.getResources().getDisplayMetrics().density);

        host.mounting = true;
        View mountedPlay = new View(activity);
        View mountedSpeaker = new View(activity);
        host.addView(mountedSpeaker);
        host.addView(mountedPlay);
        int playLeft = width / 2 - 50;
        mountedPlay.layout(playLeft, 250, playLeft + 100, 350);
        mountedSpeaker.layout(width / 2 - 30, 145, width / 2 + 30, 205);
        host.mounting = false;
        host.invalidate();
        // Frames 16 ms apart, and time past the wait between looks.
        idle(2 * SpeakerSpot.LOOK_MS);

        assertEquals("the mount asked for a layout, so this isn't Litho's mount", laidOut, layouts[0]);
        assertEquals("the speaker mounted without a layout pass stayed at Facebook's gap",
                mountedPlay.getTop() - gapHere, mountedSpeaker.getBottom());
        assertEquals(width / 2, mountedSpeaker.getLeft() + mountedSpeaker.getWidth() / 2);
    }

    private static void idle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    @Test
    public void aShortPlayerKeepsItsButtons() {
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        FrameLayout feed = group(window, 0, 400, 1080, 1000);
        View feedPlay = view(feed, 450, 250, 630, 430);
        View feedSpeaker = view(feed, 481, 100, 599, 218);
        frame();
        assertEquals("a feed video's button moved", 218, feedSpeaker.getBottom());
        assertEquals(250, feedPlay.getTop());
    }
}
