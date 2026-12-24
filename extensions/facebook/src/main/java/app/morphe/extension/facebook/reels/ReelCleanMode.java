/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.media.PauseUnderComments;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Starts reels and the videos that open in the same viewer in Facebook's own Clean mode, for Clean
 * up Reels (#75).
 *
 * <p>Facebook's three-dot menu has a Clean mode item that hides the buttons down the side of one
 * reel. For accounts it gives "sticky" Clean mode, it also remembers that choice in one flag, and
 * each part of the viewer that follows Clean mode reads the flag as it's made: the overlay with the
 * buttons, the footer, the video controls and the unified player's controls. The patch hands each
 * of those reads here. A yes is passed on as it came, and a no becomes a yes while the switch is
 * on, so every new reel starts the way the menu item leaves one.
 *
 * <p>Facebook's own ways out of Clean mode still work for the reel on screen, and the next one
 * starts clean again. The overlay skips the read for an ad, so an ad keeps its controls. Off,
 * paused, before the settings are ready, or when anything here fails, the answer is Facebook's own.
 *
 * <p>The Clean mode button over a clean reel (#304) only ever leaves Clean mode in Facebook's
 * design: it goes through the remembered choice for sticky accounts, and for everyone else tells
 * parts of the viewer the overlay doesn't listen to, so with the switch on it kept its "off" label
 * and did nothing more. While the switch is on, the button and the store take the sticky way, the
 * overlay hears the change, and when a reel leaves Clean mode its no is marked as the person's own,
 * so the button stays to turn Clean mode back on. An ad's no is Facebook's plain one, and an ad
 * still gets no button.
 */
public final class ReelCleanMode {
    /** Counted under the patch's name each time a part of the viewer is started clean. */
    static final String STARTED_CLEAN = "Viewer part started in Clean mode";

    /** Counted each time the Clean mode button or the store is let through the sticky way. */
    static final String SWITCHED_BY_BUTTON = "Clean mode switched through the remembered choice";

    /**
     * The overlay's no for a reel that left Clean mode while the switch is on. It equals
     * {@link Boolean#FALSE}, which is how Facebook compares it, so only {@link #cleanButtonState}
     * tells it from the no an ad starts with.
     */
    @SuppressWarnings({"deprecation", "removal", "BooleanConstructorCall", "UnnecessaryBoxing"})
    static final Boolean LEFT_CLEAN = new Boolean(false);

    private static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    private ReelCleanMode() {
    }

    private static boolean on() {
        return Utils.settingsReady() && Settings.REEL_CLEAN_MODE.get();
    }

    /** Whether the sidebar's Clean mode button (#391) is switched on, store or not. */
    static boolean buttonOn() {
        return Utils.settingsReady() && Settings.REEL_CLEAN_BUTTON.get();
    }

    /**
     * Whether reels get the sidebar's Clean mode button, store or not: its own switch, or Always use
     * Clean mode (#554), whose reels the person takes out go back in through it.
     */
    static boolean sidebarButtonOn() {
        return buttonOn() || on();
    }

    /** Counted each time a reel taken out of Clean mode leaves the way back to the sidebar's button. */
    static final String WAY_BACK_IN_SIDEBAR = "Reel taken out of Clean mode goes back through the sidebar button";

    /**
     * Whether this build's reel sidebar carries the Clean mode button: the reel Download patch builds
     * it. Asked once, null until then. Package-private so a test can answer.
     */
    static volatile Boolean sidebarInBuild;

    static boolean sidebarInBuild() {
        Boolean known = sidebarInBuild;
        if (known == null) sidebarInBuild = known = PatchFamily.REEL_DOWNLOAD.inBuild();
        return known;
    }

    /** Counted each time the sidebar's Clean mode button puts the viewer in Clean mode. */
    static final String ENTERED_FROM_SIDEBAR = "Clean mode turned on from the sidebar button";

    /**
     * The person's choice from the sidebar's Clean mode button or Back to Clean mode (#606), held
     * here instead of in Facebook's remembered flag, which skips the navigation bar step Facebook's
     * own setter takes. Cleared when a reel leaves Clean mode. The reels that went black at 0:00
     * after a choice weren't the flag: the way out's move and the lift above the tab bar each added
     * their move again every frame ({@link app.morphe.extension.facebook.navigation.ViewLift}).
     */
    static volatile boolean chosen;

    /** Logged when a reel leaving Clean mode ends the person's choice. */
    static final String CHOICE_ENDED = "the sidebar's choice ended as a reel left Clean mode";

    /**
     * Puts the viewer in Clean mode for the person: tells the overlay through [store] and keeps the
     * choice, so each reel that follows starts clean while the button's switch is on.
     */
    static void chooseClean(Object store) {
        chosen = true;
        switchStore(store, null, true);
    }

    /**
     * Facebook's Clean mode store (#391), kept as it's made. Weakly, since Facebook's injector owns
     * it and a new session makes a new one. Package-private so a test can start without one.
     */
    static volatile WeakReference<Object> store;

    /**
     * Injection point, at the end of the Clean mode store's constructor, with the new store. Never
     * throws.
     */
    public static void keepStore(Object facebook) {
        try {
            if (facebook == null) return;
            Object was = keptStore();
            store = new WeakReference<>(facebook);
            Logger.printDebug(() -> "Reel Clean mode: store " + System.identityHashCode(facebook) + " kept"
                    + (was == null ? "" : ", in place of " + System.identityHashCode(was)));
        } catch (Throwable failure) {
            Logger.printException(() -> "Reel Clean mode: could not keep the store", failure);
        }
    }

    @Nullable
    static Object keptStore() {
        WeakReference<Object> kept = store;
        return kept == null ? null : kept.get();
    }

    /**
     * Whether a reel's sidebar gets the Clean mode button: its switch or Always use Clean mode is on
     * ({@link #sidebarButtonOn}) and the store it goes through was kept, which only a build with
     * Clean up Reels does. Never throws.
     */
    public static boolean cleanButton() {
        try {
            return sidebarButtonOn() && keptStore() != null;
        } catch (Throwable failure) {
            return false;
        }
    }

    /** The sidebar button's name, in the phone's language. Never throws. */
    public static String cleanLabel() {
        try {
            return L10n.t("Clean mode");
        } catch (Throwable failure) {
            return "Clean mode";
        }
    }

    /**
     * The sidebar button's tap. The store tells the overlay, which hides the sidebar, and the choice
     * is kept here ({@link #chooseClean}). It then holds for each reel that follows, until Facebook's
     * Clean mode button over a clean reel turns it off through {@link #stickyClean}. Where [button],
     * the view tapped, sat is where Facebook's way back out goes ({@link CleanExitSpot}). Never
     * throws.
     */
    public static void enterClean(@Nullable View button) {
        try {
            HookStatus.invoked(FAMILY);
            Object kept = keptStore();
            if (kept == null || !sidebarButtonOn()) {
                Logger.printInfo(() -> "Reel Clean mode: no store to switch from the sidebar button");
                return;
            }
            chooseClean(kept);
            Logger.printDebug(() -> "Reel Clean mode: chosen from the sidebar button through store " + System.identityHashCode(kept));
            HookStatus.bound(FAMILY, "Clean mode sidebar button");
            HookStatus.counted(FAMILY, ENTERED_FROM_SIDEBAR);
            CleanExitSpot.tapped(button);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Clean mode sidebar button", failure);
            Logger.printException(() -> "Reel Clean mode: the sidebar button could not turn it on", failure);
        }
    }

    /**
     * Filled by the patch: calls the store's copy of its setter with [clean]. The copy skips the
     * setter's checks of the reel and the account, takes Facebook's own source of a Clean mode tap,
     * and goes straight to telling the overlay, leaving Facebook's remembered flag alone (#606).
     * [spare] only lends the patch a register for the source and the player the copy doesn't read.
     */
    public static void switchStore(Object store, @Nullable Object spare, boolean clean) { }

    /**
     * Injection point, right after a part of the Reels viewer reads Facebook's remembered Clean
     * mode flag as it's made. True starts that part clean: always with the switch on, and after the
     * person chose Clean mode from the sidebar's button while that button's switch is on. Never
     * throws.
     *
     * @param facebook what Facebook's flag answered.
     */
    public static boolean startClean(boolean facebook) {
        try {
            HookStatus.invoked(FAMILY);
            if (facebook || !Utils.settingsReady()) return facebook;
            if (!Settings.REEL_CLEAN_MODE.get() && !(chosen && buttonOn())) return facebook;
            HookStatus.bound(FAMILY, "reel Clean mode");
            HookStatus.counted(FAMILY, STARTED_CLEAN);
            if (!Settings.REEL_CLEAN_MODE.get() && startLines < START_LINES) {
                startLines++;
                // Which of the viewer's parts the sidebar's choice starts clean (#606, black reels after
                // a choice on the Reels tab's first reel): Facebook's frame that read the flag.
                Logger.printDebug(() -> "Reel Clean mode: the sidebar's choice starts " + reader() + " clean");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel Clean mode", failure);
            Logger.printException(() -> "Reel Clean mode: could not read its switch", failure);
            return facebook;
        }
    }

    /** How many {@link #startClean} lines a run writes for the sidebar's choice, with Debug logging on. */
    static final int START_LINES = 60;
    private static int startLines;

    /** The first frame on this thread's stack outside the extension, the Facebook method asking. */
    private static String reader() {
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if (!frame.getClassName().startsWith("app.morphe.")) return frame.getClassName() + "." + frame.getMethodName();
        }
        return "an unknown part";
    }

    /**
     * The same, for the part that reads the flag through Facebook's helper that boxes it. The
     * answer is Facebook's own object unless the switch turns a no into a yes. Never throws.
     *
     * @param facebook what Facebook's helper answered, a Boolean.
     */
    public static Boolean startClean(Boolean facebook) {
        boolean clean = Boolean.TRUE.equals(facebook);
        return startClean(clean) && !clean ? Boolean.TRUE : facebook;
    }

    /**
     * Injection point, where the Clean mode button's tap and the store's setter ask whether this
     * account keeps its Clean mode choice. A yes while the switch is on, so a tap sets the choice
     * and tells the overlay, which flips the button. The sidebar's Clean mode button turns Clean mode
     * on through the choice, so with that button on it's a yes too, and Facebook's button over a
     * clean reel turns the choice back off. Never throws.
     *
     * @param facebook what Facebook's sticky Clean mode check answered.
     */
    public static boolean stickyClean(boolean facebook) {
        try {
            HookStatus.invoked(FAMILY);
            if (facebook || !(on() || buttonOn())) return facebook;
            HookStatus.bound(FAMILY, "Clean mode button");
            HookStatus.counted(FAMILY, SWITCHED_BY_BUTTON);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Clean mode button", failure);
            Logger.printException(() -> "Reel Clean mode: could not read its switch for the button", failure);
            return facebook;
        }
    }

    /**
     * Injection point, the overlay's state update as it hears Clean mode switch, holding the new
     * value as its only element. While the switch is on, a no becomes {@link #LEFT_CLEAN}. A no also
     * ends the person's choice from the sidebar ({@link #chosen}). Back to Clean mode hears either
     * answer ({@link ReelCleanReturn#heard}, #519). The same array comes back. Never throws.
     *
     * @param state Facebook's state update.
     */
    public static Object[] markLeftClean(Object[] state) {
        try {
            if (state != null && state.length == 1 && state[0] instanceof Boolean) {
                boolean clean = (Boolean) state[0];
                Logger.printDebug(() -> "Reel Clean mode: the overlay heard " + (clean ? "clean" : "not clean")
                        + (chosen ? ", the sidebar's choice held" : ""));
                if (!clean && chosen) {
                    chosen = false;
                    Logger.printInfo(() -> "Reel Clean mode: " + CHOICE_ENDED);
                }
                if (!clean && on()) state[0] = LEFT_CLEAN;
                // Ahead of Facebook's own start of the reel, which this same update brings (#770).
                if (!clean) PauseUnderComments.leftClean();
                ReelCleanReturn.heard(clean);
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Reel Clean mode: could not mark a reel leaving it", failure);
        }
        return state;
    }

    /**
     * Injection point, where the Clean mode button reads the overlay's value to leave itself out
     * once a reel is out of Clean mode. While the switch is on, a reel the person took out reads as
     * still clean here, so the button stays. Its label comes from Facebook's own read of the same
     * value, so it offers to turn Clean mode back on. Never throws.
     *
     * <p>Not when this build's sidebar carries the Clean mode button (#554): that button is the way
     * back in, and Facebook's, which has no row of its own out of Clean mode, could only be laid over
     * the sidebar's last buttons, More options and the one above it, and took their taps.
     *
     * @param facebook the overlay's value.
     */
    @SuppressWarnings("NumberEquality")
    public static Object cleanButtonState(Object facebook) {
        KEPT_BUTTON.remove();
        try {
            if (facebook != LEFT_CLEAN || !on()) return facebook;
            if (keptStore() != null && sidebarInBuild()) {
                HookStatus.counted(FAMILY, WAY_BACK_IN_SIDEBAR);
                return facebook;
            }
            KEPT_BUTTON.set(Boolean.TRUE);
            return Boolean.TRUE;
        } catch (Throwable failure) {
            Logger.printException(() -> "Reel Clean mode: could not read its switch for the button", failure);
            return facebook;
        }
    }

    /** Counted each time a kept button is laid over the reel's details instead of below them. */
    static final String FLOATED_BUTTON = "Kept Clean mode button laid over the details";

    /** Counted each time the button over a clean reel is lifted off the seek bar (#391). */
    static final String LIFTED_BUTTON = "Clean mode button lifted off the seek bar";

    /**
     * Whether the button the builder is making right now is one {@link #cleanButtonState} kept for a
     * reel taken out of Clean mode. The builder reads its value and makes its button in one call, on
     * one thread, so the answer is kept per thread between the two.
     */
    private static final ThreadLocal<Boolean> KEPT_BUTTON = new ThreadLocal<>();

    /**
     * Injection point, in the Clean mode button's builder once it has the style of the button's row
     * (#329). True and the patch sets the row to an absolute position at the overlay's bottom end,
     * lifted off the bottom by the patch's lift, with the row's own margins kept. Never throws.
     *
     * <p>True for a button kept for a reel taken out of Clean mode. Facebook's design makes no row
     * there, so in the column it took the room of its own height from the reel's details, which all
     * moved up and left a gap over the seek bar. Laid over the column, the details sit where Facebook
     * puts them.
     *
     * <p>True as well for the button over a clean reel while either of Clean up Reels' switches is on
     * (#391). Facebook puts that one right over the seek bar, so a tap meant for the button kept
     * landing on the bar and moved the video instead. Lifted, it sits clear of the bar, and a kept
     * button sits in the same spot.
     */
    public static boolean floatCleanButton() {
        try {
            boolean kept = KEPT_BUTTON.get() == Boolean.TRUE;
            KEPT_BUTTON.remove();
            if (kept) {
                HookStatus.counted(FAMILY, FLOATED_BUTTON);
                return true;
            }
            if (!(on() || buttonOn())) return false;
            HookStatus.counted(FAMILY, LIFTED_BUTTON);
            return true;
        } catch (Throwable failure) {
            Logger.printException(() -> "Reel Clean mode: could not place the kept button", failure);
            return false;
        }
    }
}
