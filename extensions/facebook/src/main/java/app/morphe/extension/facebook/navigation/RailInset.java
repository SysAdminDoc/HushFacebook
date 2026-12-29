/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Tablet layout on big screens keeps the tabs in a rail down the side of the main screen, and
 * Facebook lays the tabs' pages out under the bars, the whole width of the screen. A bottom bar can
 * sit over the feed, since the list pads its last post clear of it, but nothing scrolls out from
 * under a rail: on the S22 at 1600 x 2400 the 72 pixel rail covered the start of every post, the
 * avatars and the first letters of each line (pass 9). So while the switch is on and a rail stands
 * at either side, the frame that holds the tabs' pager gets a margin on the rail's side as wide as
 * the part of the rail over it, and the pages are laid out beside the rail. A rail at the right, as
 * a right-to-left layout has it, moves the pages' right edge.
 *
 * <p>One per main or page screen, asked with its lists ({@link CenteredFeed.Columns#check}): as the
 * screen lays itself out, resumes and gets its focus back, and before frames drawn a moment apart,
 * so a rail Facebook puts in later is seen too. Only a frame whose parent is a FrameLayout and that
 * fills its width is moved, and Facebook's own margin stays when it already clears the rail. A
 * margin Facebook sets again is taken as its own, and a frame it keeps setting one on is left as
 * Facebook has it. Off, paused, with no rail, or on a failure, the frame gets Facebook's margins
 * back, and a failure stops this screen's checks.
 */
final class RailInset {
    /** The tabs' pager on Facebook's main screen, a class Redex keeps. */
    static final String PAGER = "com.facebook.navigation.viewpager.TabBarViewPager";

    /** Counted each time the pages are moved clear of the rail. */
    static final String MOVED = "Pages moved clear of the tab rail";
    /** Counted each time the pages get Facebook's margins back. */
    static final String GIVEN_BACK = "Pages given their margins back from the tab rail";
    /** Counted each time Facebook kept setting the frame's margins and it was left alone. */
    static final String LEFT_ALONE = "Pages left under the tab rail as Facebook has them";

    /** How many times Facebook may set the margins back before the frame is left as it has it. */
    static final int MAX_PUT_BACKS = 3;

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;
    private static final String HOOK = "tab rail";

    private WeakReference<View> rail = new WeakReference<>(null);
    private WeakReference<View> pager = new WeakReference<>(null);
    private WeakReference<View> frame = new WeakReference<>(null);
    private int facebookLeft;
    private int facebookRight;
    /** The frame's own width, in pixels or as matching its parent, given back with its margins. */
    private int facebookWidth = ViewGroup.LayoutParams.MATCH_PARENT;
    private int left = -1;
    private int right = -1;
    private int putBacks;
    private boolean leftAlone;
    private boolean stopped;
    /** Why the last look found no frame to move beside the rail, and the reason last logged. */
    @Nullable private String whyLeft;
    @Nullable private String lastWhyLeft;

    /** Whether pages are moved clear of a rail now: Tablet layout on, Phone layout off, the settings ready. */
    static boolean on() {
        return Utils.settingsReady() && Settings.TABLET_LAYOUT_ON_BIG_SCREENS.get()
                && !Settings.PHONE_LAYOUT_ON_BIG_SCREENS.get();
    }

    /** Moves the pages under [window] clear of its rail while on, or gives the frame its margins back. Never throws. */
    void check(@Nullable View window) {
        if (stopped || window == null) return;
        try {
            View railFound = on() ? railIn(window) : null;
            View frameFound = railFound == null ? null : frameBeside(railFound, window);
            if (railFound != null && frameFound == null) noteLeft(railFound);
            View had = frame.get();
            if (had != frameFound) {
                if (had != null) giveBack(had);
                else forget();
            }
            frame = new WeakReference<>(frameFound);
            if (frameFound == null || leftAlone) return;
            place(frameFound, railFound);
        } catch (Throwable failure) {
            stopped = true;
            HookStatus.threw(FAMILY, HOOK, failure);
            try {
                View had = frame.get();
                if (had != null) giveBack(had);
            } catch (Throwable ignored) {
                // Already failing; the checks stay stopped either way.
            }
        }
    }

    /** The rail last found while it's still on the screen and standing upright, else the one under [window], or null. */
    @Nullable
    private View railIn(View window) {
        View kept = rail.get();
        if (kept != null && upright(kept) && shownIn(window, kept)) return kept;
        View found = find(window, TranslucentBars.TAB_BAR, true, 0);
        rail = new WeakReference<>(found);
        return found;
    }

    /** A tab bar at least twice as tall as it is wide: the tabs stand down the side. */
    private static boolean upright(View bar) {
        return bar.getWidth() > 0 && bar.getHeight() >= 2 * bar.getWidth();
    }

    /** The first view of the class Java names [className] under [view], an upright one when [rail], or null. */
    @Nullable
    private static View find(View view, String className, boolean rail, int depth) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (className.equals(view.getClass().getName()) && (!rail || upright(view))) return view;
        if (depth >= CenteredFeed.MAX_DEPTH || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            View found = find(group.getChildAt(index), className, rail, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    /** Whether [view] is inside [window] with it and every view between them visible. */
    private static boolean shownIn(View window, View view) {
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) {
            if (((View) at).getVisibility() != View.VISIBLE) return false;
            if (at == window) return true;
        }
        return false;
    }

    /**
     * The frame on the pager's side of the closest view holding both [rail] and the tabs' pager:
     * the pages' frame the margin goes on, when that holder is a FrameLayout and the frame fills
     * its width. Null otherwise, as when Facebook lays the pages out beside the rail itself.
     */
    @Nullable
    private View frameBeside(View rail, View window) {
        View pager = this.pager.get();
        if (pager == null || !shownIn(window, pager)) {
            pager = find(window, PAGER, false, 0);
            this.pager = new WeakReference<>(pager);
        }
        if (pager == null) {
            whyLeft = "no tab pager on the screen";
            return null;
        }
        List<View> above = new ArrayList<>();
        for (View at = pager; at != null && at != window; ) {
            above.add(at);
            ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        above.add(window);
        for (ViewParent at = rail.getParent(); at instanceof View; at = at.getParent()) {
            int index = above.indexOf(at);
            if (index < 0) continue;
            if (index == 0) {
                whyLeft = "the rail is inside the pager";
                return null;
            }
            if (!(at instanceof FrameLayout)) {
                whyLeft = "the rail and the pager share a " + at.getClass().getName() + ", not a frame";
                return null;
            }
            View found = above.get(index - 1);
            ViewGroup.LayoutParams params = found.getLayoutParams();
            if (params instanceof FrameLayout.LayoutParams && fills((View) at, found, params)) return found;
            whyLeft = "the pages' frame " + found.getClass().getName() + " is " + found.getWidth() + " px of "
                    + ((View) at).getWidth() + " (width " + (params == null ? "unset" : params.width) + ")";
            return null;
        }
        whyLeft = "the rail and the pager share no view";
        return null;
    }

    /**
     * Whether [frame] fills [holder]'s width: laid out to match it, or as wide as the room inside
     * its padding. Facebook can give the pages' frame its width in pixels rather than as matching
     * its parent, and such a frame takes the margin the same way.
     */
    private static boolean fills(View holder, View frame, ViewGroup.LayoutParams params) {
        if (params.width == ViewGroup.LayoutParams.MATCH_PARENT) return true;
        int room = holder.getWidth() - holder.getPaddingLeft() - holder.getPaddingRight();
        return room > 0 && frame.getWidth() + ((FrameLayout.LayoutParams) params).leftMargin
                + ((FrameLayout.LayoutParams) params).rightMargin >= room;
    }

    /** Says once per reason, with debug logging on, why the pages stay under [rail]. */
    private void noteLeft(View rail) {
        String why = whyLeft;
        if (why == null || why.equals(lastWhyLeft)) return;
        lastWhyLeft = why;
        int width = rail.getWidth();
        int height = rail.getHeight();
        Logger.printDebug(() -> "Tab rail: a " + width + " x " + height + " px rail, the pages left under it: " + why);
    }

    /** Gives [frame] the margin that takes it past [rail] on the rail's side. */
    private void place(View frame, View rail) {
        FrameLayout holder = (FrameLayout) frame.getParent();
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) frame.getLayoutParams();
        boolean marginsOurs = left >= 0 && params.leftMargin == left && params.rightMargin == right;
        boolean widthOurs = facebookWidth == ViewGroup.LayoutParams.MATCH_PARENT
                || params.width == ViewGroup.LayoutParams.MATCH_PARENT;
        if (marginsOurs && widthOurs) {
            putBacks = 0;
        } else if (left >= 0) {
            // Facebook set its own margins or width since: they're its own now.
            if (++putBacks >= MAX_PUT_BACKS) {
                leftAlone = true;
                left = -1;
                right = -1;
                HookStatus.counted(FAMILY, LEFT_ALONE);
                Logger.printDebug(() -> "Tab rail: Facebook keeps setting the pages' margins, so they stay as it has them");
                return;
            }
            if (!marginsOurs) {
                facebookLeft = params.leftMargin;
                facebookRight = params.rightMargin;
            }
            facebookWidth = params.width;
        } else if (left < 0) {
            facebookLeft = params.leftMargin;
            facebookRight = params.rightMargin;
            facebookWidth = params.width;
        }
        Rect at = new Rect(0, 0, rail.getWidth(), rail.getHeight());
        holder.offsetDescendantRectToMyCoords(rail, at);
        boolean railAtLeft = at.centerX() < holder.getWidth() / 2;
        int wantedLeft = railAtLeft ? Math.max(facebookLeft, at.right - holder.getPaddingLeft()) : facebookLeft;
        int wantedRight = railAtLeft ? facebookRight
                : Math.max(facebookRight, holder.getWidth() - holder.getPaddingRight() - at.left);
        // A frame Facebook sized in pixels matches its parent while moved, or it runs past the far edge.
        int wantedWidth = wantedLeft != facebookLeft || wantedRight != facebookRight
                ? ViewGroup.LayoutParams.MATCH_PARENT : facebookWidth;
        if (params.leftMargin != wantedLeft || params.rightMargin != wantedRight || params.width != wantedWidth) {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HOOK);
            params.width = wantedWidth;
            margins(frame, params, wantedLeft, wantedRight);
            HookStatus.counted(FAMILY, MOVED);
            int railWidth = rail.getWidth();
            Logger.printDebug(() -> "Tab rail: the pages moved clear of a " + railWidth + " px rail, margins "
                    + wantedLeft + " and " + wantedRight);
        }
        left = wantedLeft;
        right = wantedRight;
    }

    /** Facebook's margins back on [frame], where nothing has set them since. */
    private void giveBack(View frame) {
        ViewGroup.LayoutParams params = frame.getLayoutParams();
        if (left >= 0 && params instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams margins = (FrameLayout.LayoutParams) params;
            if (margins.leftMargin == left && margins.rightMargin == right) {
                margins.width = facebookWidth;
                margins(frame, margins, facebookLeft, facebookRight);
                HookStatus.counted(FAMILY, GIVEN_BACK);
            }
        }
        forget();
    }

    /** Forgets the margins set, as for a frame that's gone. */
    private void forget() {
        left = -1;
        right = -1;
        putBacks = 0;
        leftAlone = false;
        facebookWidth = ViewGroup.LayoutParams.MATCH_PARENT;
    }

    /**
     * Sets [frame]'s left and right margins. Start and end margins win over them as the layout
     * direction resolves, so a frame that has those gets them too.
     */
    private static void margins(View frame, ViewGroup.MarginLayoutParams params, int leftMargin, int rightMargin) {
        params.leftMargin = leftMargin;
        params.rightMargin = rightMargin;
        if (params.isMarginRelative()) {
            boolean rightToLeft = frame.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            params.setMarginStart(rightToLeft ? rightMargin : leftMargin);
            params.setMarginEnd(rightToLeft ? leftMargin : rightMargin);
        }
        frame.setLayoutParams(params);
    }
}
