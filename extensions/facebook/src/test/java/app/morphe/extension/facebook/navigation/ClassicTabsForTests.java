/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import com.facebook.feed.tab.FeedTab;
import com.facebook.timeline.dashboard.tab.TimelineTab;
import com.facebook.video.videohome.tab.WatchTab;

import java.util.Arrays;
import java.util.List;

/** Lets tests outside this package ask Classic Home and Menu tabs' hook (#724). */
public final class ClassicTabsForTests {
    private ClassicTabsForTests() {
    }

    /**
     * Hands the tab order hook the newer layout's bar, Reels, Feed and the profile, with Tab bar at
     * the bottom in the build. True when the bar it hands back isn't Facebook's list.
     */
    public static boolean restoresTheBar() {
        Boolean before = ClassicTabs.inBuildForTests;
        ClassicTabs.inBuildForTests = Boolean.TRUE;
        try {
            List<Object> bar = Arrays.asList(new WatchTab(), new FeedTab(), new TimelineTab());
            return TabOrder.order(bar) != bar;
        } finally {
            ClassicTabs.inBuildForTests = before;
            TabOrder.clearForTests();
        }
    }
}
