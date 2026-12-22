/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Looper;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Keep the progress bar: a Reels scrubber Facebook drew nothing for is drawn again once the reel's
 * registry finds none, by raising the count its component keeps for that, until one loads.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelBarRedrawTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Litho's state of a redraw count, equal to another of the same component. */
    private static final class State {
        final String component;
        Object count;
        final List<Object> writes = new ArrayList<>();

        State(String component, Object count) {
            this.component = component;
            this.count = count;
        }

        @Override public boolean equals(Object other) {
            return other instanceof State && ((State) other).component.equals(component);
        }

        @Override public int hashCode() {
            return component.hashCode();
        }
    }

    @Before
    public void start() {
        HookStatus.clear();
        ReelBarRedraw.forgetForTests();
        ReelBarRedraw.countsForTests = new ReelBarRedraw.DrawCounts() {
            @Override public Context screen(Object scope) {
                return (Context) scope;
            }

            @Override public Object read(Object state) {
                return ((State) state).count;
            }

            @Override public void write(Object state, Object count) {
                ((State) state).writes.add(count);
            }
        };
        Settings.KEEP_PROGRESS_BAR.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        ReelBarRedraw.forgetForTests();
        ProgressBar.forgetHandOversForTests();
        HookStatus.clear();
    }

    private static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS);
    }

    private static void drawsNothing(State state, Context screen) {
        ReelBarRedraw.emptyDrawIn(screen);
        ReelBarRedraw.drawsNothing(state);
    }

    @Test
    public void aScrubberDrawnEmptyIsDrawnAgainOnceTheRegistryFindsNone() {
        State state = new State("scrubber", 0);
        drawsNothing(state, null);
        idle(5000);
        assertEquals("a redraw ran before the registry asked for a scrubber", 0, state.writes.size());

        ProgressBar.registryAsks(false, 1);
        ProgressBar.noScrubber();
        idle(ReelBarRedraw.AGAIN_AFTER_MS[0]);
        assertEquals("the scrubber wasn't drawn again", 1, state.writes.size());
        idle(5000);
        assertEquals("nor again while none loaded", ReelBarRedraw.AGAIN_AFTER_MS.length, state.writes.size());
        // Litho drops an update to the value it already holds.
        assertEquals("a redraw gave the count a value it had", state.writes.size(), new HashSet<>(state.writes).size());
        assertTrue("the count was given its own value", !state.writes.contains(state.count));
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelBarRedraw.DRAWN_AGAIN + " " + ReelBarRedraw.AGAIN_AFTER_MS.length));
    }

    @Test
    public void theRedrawsEndBeforeTheHandOverIsLetGo() {
        long[] after = ReelBarRedraw.AGAIN_AFTER_MS;
        assertTrue("the last redraw leaves no time for a load", after[after.length - 1] < ProgressBar.MISSED_HAND_OVER_MS);
    }

    /**
     * After a refresh of the Reels tab the registry finds no scrubber while Facebook still sets the new
     * reel up, and Facebook's own loads in a moment. Two reels redrawn in that time stayed black at 0:00.
     */
    @Test
    public void aReelFacebookIsStillSettingUpIsLeftAlone() {
        State state = new State("scrubber", 0);
        drawsNothing(state, null);
        ReelBarRedraw.noScrubber();
        idle(500);
        assertEquals("a reel still being set up was drawn again", 0, state.writes.size());
        ProgressBar.loads(new LinearLayout(RuntimeEnvironment.getApplication()), new Object(), "a");
        idle(5000);
        assertEquals("a scrubber Facebook loaded by itself was drawn again", 0, state.writes.size());
    }

    @Test
    public void aLoadedScrubberEndsTheRedraws() {
        State state = new State("scrubber", 0);
        drawsNothing(state, null);
        ReelBarRedraw.noScrubber();
        idle(ReelBarRedraw.AGAIN_AFTER_MS[0]);
        ProgressBar.loads(new LinearLayout(RuntimeEnvironment.getApplication()), new Object(), "a");
        idle(5000);
        assertEquals("the redraws ran on past the load", 1, state.writes.size());
    }

    @Test
    public void aSecondLookStartsTheRedrawsOverRatherThanDoublingThem() {
        State state = new State("scrubber", 0);
        drawsNothing(state, null);
        ReelBarRedraw.noScrubber();
        idle(ReelBarRedraw.AGAIN_AFTER_MS[0]);
        ReelBarRedraw.noScrubber();
        idle(5000);
        assertEquals(1 + ReelBarRedraw.AGAIN_AFTER_MS.length, state.writes.size());
    }

    @Test
    public void aScrubberThatDrewItsBarIsLeftAlone() {
        State empty = new State("scrubber", 0);
        drawsNothing(empty, null);
        // Its next draw has the reel's video. Litho makes the state anew for each draw.
        State drawn = new State("scrubber", 0);
        ReelBarRedraw.drawsBar(drawn);
        ReelBarRedraw.noScrubber();
        idle(5000);
        assertEquals("a scrubber with its bar was drawn again", 0, empty.writes.size() + drawn.writes.size());
    }

    @Test
    public void onlyTheNewestDrawOfAScrubberIsRunAgain() {
        State first = new State("scrubber", 0);
        State second = new State("scrubber", 3);
        drawsNothing(first, null);
        drawsNothing(second, null);
        ReelBarRedraw.noScrubber();
        idle(ReelBarRedraw.AGAIN_AFTER_MS[0]);
        assertEquals("the older draw's state was used", 0, first.writes.size());
        assertEquals("the count didn't go up from what it was", Arrays.asList((Object) 4), second.writes);
    }

    @Test
    public void offOrPausedNothingIsDrawnAgain() {
        State state = new State("scrubber", 0);
        Settings.KEEP_PROGRESS_BAR.save(false);
        drawsNothing(state, null);
        Settings.KEEP_PROGRESS_BAR.save(true);
        ReelBarRedraw.noScrubber();
        idle(5000);
        assertEquals("a draw from before the switch went on was kept", 0, state.writes.size());

        drawsNothing(state, null);
        ReelBarRedraw.noScrubber();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        idle(5000);
        assertEquals("a paused Hushfacebook drew the scrubber again", 0, state.writes.size());
    }

    @Test
    public void aStateThatHoldsNoCountIsLeftAlone() {
        State state = new State("scrubber", "text");
        drawsNothing(state, null);
        ReelBarRedraw.noScrubber();
        idle(5000);
        assertEquals("a state that isn't a count was written", 0, state.writes.size());
    }

    /** Litho keeps nothing of a component that drew nothing, so only the extension holds its state. */
    @Test
    public void anEmptyDrawIsHeldWhileItsScreenIsOpenAndLetGoAsItCloses() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            List<Object> written = new ArrayList<>();
            ReelBarRedraw.DrawCounts counts = ReelBarRedraw.countsForTests;
            ReelBarRedraw.countsForTests = new ReelBarRedraw.DrawCounts() {
                @Override public Context screen(Object scope) {
                    return counts.screen(scope);
                }

                @Override public Object read(Object state) {
                    return counts.read(state);
                }

                @Override public void write(Object state, Object count) {
                    written.add(count);
                }
            };
            WeakReference<State> state = drawnNothingIn(new ContextWrapper(controller.get()));
            collect();
            assertTrue("the count of an open screen's scrubber was let go", state.get() != null);
            ReelBarRedraw.noScrubber();
            idle(ReelBarRedraw.AGAIN_AFTER_MS[0]);
            assertEquals("the scrubber wasn't drawn again", 1, written.size());

            controller.pause().stop().destroy();
            idle(5000);
            assertEquals("a closed screen's scrubber was drawn again", 1, written.size());
            collect();
            assertTrue("a closed screen's scrubber was held", state.get() == null);
        }
    }

    private static WeakReference<State> drawnNothingIn(Context screen) {
        State state = new State("scrubber", 0);
        drawsNothing(state, screen);
        return new WeakReference<>(state);
    }

    private static void collect() {
        for (int i = 0; i < 5; i++) {
            System.gc();
            System.runFinalization();
        }
    }
}
