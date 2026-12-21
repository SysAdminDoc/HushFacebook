/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The hooks before XAnalytics' upload calls and on the Papaya job's gate: they hold both back while
 * the switch is on, and every other time leave Facebook's own answer standing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AnalyticsUploadsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The patch is in Morphe Manager's default selection with its switch off; these tests turn it on. */
    @Before
    public void turnTheSwitchOn() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(true);
        Settings.DEBUG.save(false);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HOLD_ANALYTICS_UPLOADS.resetToDefault();
        Settings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(AnalyticsUploads.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report("")) {
            if (line.startsWith(FamilyNames.ANALYTICS_UPLOADS + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndOnHoldsBothSendersBack() {
        assertFalse("the switch starts off", Settings.HOLD_ANALYTICS_UPLOADS.defaultValue);
        assertTrue("an XAnalytics upload went out", AnalyticsUploads.holdXAnalyticsUpload());
        assertFalse("a Papaya job ran", AnalyticsUploads.papayaOn(true));
        assertEquals(AnalyticsUploads.ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + AnalyticsUploads.PAPAYA
                + ". Removed: " + AnalyticsUploads.PAPAYA + " 1, " + AnalyticsUploads.XANALYTICS + " 1", counterLine());
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 2, 0 found, 0 missing", statusLine());
    }

    @Test
    public void offFacebookUploadsAndRunsItsJobs() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        assertFalse(AnalyticsUploads.holdXAnalyticsUpload());
        assertTrue(AnalyticsUploads.papayaOn(true));
        assertEquals(AnalyticsUploads.ROUTE + ": 2 lists, 2 items, 0 removed", counterLine());
    }

    @Test
    public void aResumeDoesNotCountAsAForegroundUpload() {
        assertTrue(AnalyticsUploads.holdXAnalyticsResume());
        assertTrue(AnalyticsUploads.holdXAnalyticsUpload());
        assertTrue(AnalyticsUploads.holdXAnalyticsUpload());
        assertEquals(AnalyticsUploads.ROUTE + ": 3 lists, 3 items, 3 removed. Last reason: XAnalytics upload attempts"
                + ". Removed: XAnalytics upload attempts 2, XAnalytics resume attempts 1", counterLine());
    }

    @Test
    public void debugSeparatesTheNativeCallsWithHoldOffWithoutClaimingDelivery() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        assertFalse(AnalyticsUploads.holdXAnalyticsResume());
        Settings.DEBUG.save(true);
        assertFalse(AnalyticsUploads.holdXAnalyticsResume());
        assertFalse(AnalyticsUploads.holdXAnalyticsUpload());
        assertTrue(AnalyticsUploads.papayaOn(true));
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 4, 0 found, 0 missing. Counted: "
                + "XAnalytics resume attempts 1, XAnalytics upload attempts 1", statusLine());
        assertEquals(AnalyticsUploads.ROUTE + ": 4 lists, 4 items, 0 removed", counterLine());
    }

    @Test
    public void pausedOrEarlyNativeCallsPassThroughWithoutLifecycleCounts() {
        Settings.DEBUG.save(true);
        Runnable calls = () -> {
            assertFalse(AnalyticsUploads.holdXAnalyticsResume());
            assertFalse(AnalyticsUploads.holdXAnalyticsUpload());
        };
        SettingsContextRule.withoutContext(calls);
        SettingsContextRule.beforeThePauseIsDecided(calls);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        calls.run();
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 6, 0 found, 0 missing", statusLine());
    }

    /** Facebook's own off answer stands whatever the switch says, and isn't counted as held. */
    @Test
    public void papayaOffInFacebooksConfigStaysOff() {
        assertFalse(AnalyticsUploads.papayaOn(false));
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        assertFalse(AnalyticsUploads.papayaOn(false));
        assertNull("a job Facebook had off was counted", counterLine());
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 2, 0 found, 0 missing", statusLine());
    }

    @Test
    public void pausedFacebookUploads() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(AnalyticsUploads.holdXAnalyticsUpload());
        assertTrue(AnalyticsUploads.papayaOn(true));
        PauseForTests.pause(HushfacebookPause.Reason.CRASH_LOOP);
        assertFalse(AnalyticsUploads.holdXAnalyticsUpload());
        PauseForTests.resume();
        assertTrue(AnalyticsUploads.holdXAnalyticsUpload());
    }

    /** Every upload in a session is held, not only the first. */
    @Test
    public void everyUploadIsHeldNotOnlyTheFirst() {
        for (int i = 0; i < 3; i++) assertTrue(AnalyticsUploads.holdXAnalyticsUpload());
        assertEquals(AnalyticsUploads.ROUTE + ": 3 lists, 3 items, 3 removed. Last reason: " + AnalyticsUploads.XANALYTICS
                + ". Removed: " + AnalyticsUploads.XANALYTICS + " 3", counterLine());
    }

    @Test
    public void retryObservationKeepsOnlyTwoFixedCountsAndDoesNotCountNativeUploads() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        Settings.DEBUG.save(true);
        for (int i = 0; i < 1000; i++) {
            AnalyticsUploads.observeAnalytics2Retry(true);
            AnalyticsUploads.observeAnalytics2Retry(false);
        }
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "retry requested 1000, finished without retry 1000", statusLine());
        assertNull("observing a retry must not count an upload as held", counterLine());
        HookStatus.clear();
        AnalyticsUploads.observeAnalytics2Retry(false);
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "finished without retry 1", statusLine());
    }

    /** The injected descriptors are part of the contract. No host object or exception may cross them. */
    @Test
    public void uploadCallbacksAndJobOutcomesAreSeparateFromRetryFlagsAndHolds() throws ReflectiveOperationException {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        Settings.DEBUG.save(true);
        AnalyticsUploads.observeAnalytics2Retry(false);
        AnalyticsUploads.class.getMethod("observeAnalytics2Success").invoke(null);
        AnalyticsUploads.class.getMethod("observeAnalytics2Failure").invoke(null);
        AnalyticsUploads.class.getMethod("observeAnalytics2Job", boolean.class).invoke(null, true);
        AnalyticsUploads.class.getMethod("observeAnalytics2Job", boolean.class).invoke(null, false);
        AnalyticsUploads.class.getMethod("observeFalcoFlush").invoke(null);
        AnalyticsUploads.class.getMethod("observeFalcoJob", boolean.class).invoke(null, true);
        AnalyticsUploads.class.getMethod("observeFalcoJob", boolean.class).invoke(null, false);
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "finished without retry 1, Analytics2 success callbacks 1, Analytics2 failure callbacks 1, "
                + "Analytics2 job retry requested 1, Analytics2 job finished without retry 1, Falco flush calls 1, "
                + "Falco job retry requested 1, Falco job finished without retry 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    public void groupDispatchCountsOnlyTheTwoExactQueriesWithoutCountingUploads() {
        Settings.DEBUG.save(true);
        AnalyticsUploads.observeGroupFeedDispatch(null);
        AnalyticsUploads.observeGroupFeedDispatch("NewsFeedQuery");
        AnalyticsUploads.observeGroupFeedDispatch("GroupHomeFeedQueryResponse");
        AnalyticsUploads.observeGroupFeedDispatch("GroupHomeGridViewFeedQuery?extra");
        AnalyticsUploads.observeGroupFeedDispatch("GroupMarkContentViewSeenMutation");
        assertNull(statusLine());
        AnalyticsUploads.observeGroupFeedDispatch("GroupHomeFeedQuery");
        AnalyticsUploads.observeGroupFeedDispatch("GroupHomeGridViewFeedQuery");
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        AnalyticsUploads.observeGroupFeedDispatch("GroupHomeFeedQuery");
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group feed dispatch 2, group grid dispatch 1", statusLine());
        assertNull(counterLine());
    }

    @Implements(SettingsStatus.class)
    public static class UploadsInBuild {
        @Implementation public static boolean analyticsUploads() { return true; }
    }

    @Test
    @Config(shadows = UploadsInBuild.class)
    public void groupUnitRequestsCountOnlyExactEventsAndAlwaysPassThrough() {
        Settings.DEBUG.save(true);
        for (String event : new String[]{null, "vpv_duration", "group_post_impression", "group_unit_impression_extra",
                "group_unit_vpv_duration?extra", "GroupHomeFeedQuery", "GroupMarkContentViewSeenMutation",
                "GroupMarkViewerSeenRulesMutation", "GroupMarkAdminBubbleSeenMutation",
                "GroupMemberWarningMarkAllAsSeenMutation"}) {
            assertFalse(AnalyticsEvents.keepOut(event));
        }
        assertNull(statusLine());
        assertFalse(AnalyticsEvents.keepOut("group_unit_impression"));
        assertFalse(AnalyticsEvents.keepOut("group_unit_vpv_duration"));
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        assertFalse(AnalyticsEvents.keepOut("group_unit_impression"));
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group unit impression requested 2, group unit duration requested 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    public void batchAndSingleLoggerHandoffsAreNotStreamOrDeliveryCounts() {
        Settings.DEBUG.save(true);
        AnalyticsUploads.observeGroupBatch(null);
        AnalyticsUploads.observeGroupBatch(new String[] {null, "group_unit_impression_extra", "group_post_impression"});
        assertNull(statusLine());
        AnalyticsUploads.observeGroupLog("group_unit_impression");
        AnalyticsUploads.observeGroupBatch(new String[] {"group_unit_impression", "group_unit_vpv_duration"});
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group unit impression passed to native logger 2, group unit duration passed to native logger 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    @Config(shadows = UploadsInBuild.class)
    public void nativePersistenceAndCompressedBufferingAreSeparateFromLoggingAndDelivery() throws Exception {
        java.lang.reflect.Method persist = AnalyticsUploads.class.getMethod("observeGroupPersistence", String.class);
        java.lang.reflect.Method compress = AnalyticsUploads.class.getMethod("observeGroupCompressed", String.class);
        for (java.lang.reflect.Method route : new java.lang.reflect.Method[] {persist, compress}) {
            Settings.DEBUG.save(false);
            route.invoke(null, "group_unit_impression");
            Settings.DEBUG.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            route.invoke(null, "group_unit_vpv_duration");
            PauseForTests.resume();
            route.invoke(null, "group_unit_impression_extra");
            route.invoke(null, "GroupMarkContentViewSeenMutation");
            route.invoke(null, (Object) null);
        }
        assertNull(statusLine());
        persist.invoke(null, "group_unit_impression");
        persist.invoke(null, "group_unit_vpv_duration");
        compress.invoke(null, "group_unit_impression");
        compress.invoke(null, "group_unit_vpv_duration");
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group unit impression passed to native queue 1, group unit duration passed to native queue 1, "
                + "group unit impression buffered for compression 1, group unit duration buffered for compression 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    public void aGroupStreamAttemptIsNeitherAnAcknowledgementNorAQueueCount() {
        AnalyticsUploads.observeGroupStream("group_unit_impression");
        Settings.DEBUG.save(true);
        AnalyticsUploads.observeGroupStream(null);
        AnalyticsUploads.observeGroupStream("group_unit_impression_extra");
        AnalyticsUploads.observeGroupStream("group_unit_vpv_duration?extra");
        AnalyticsUploads.observeGroupStream("group_post_impression");
        assertNull(statusLine());
        AnalyticsUploads.observeGroupStream("group_unit_impression");
        AnalyticsUploads.observeGroupStream("group_unit_vpv_duration");
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group unit impression stream call 1, group unit duration stream call 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    public void aGroupEventReachingTheQueueIsSeparateFromItsRequestAndAnyUpload() {
        Settings.DEBUG.save(true);
        for (String other : new String[] {null, "group_unit_impression_extra", "group_unit_vpv_duration?extra",
                "group_post_impression", "group_id", "GroupHomeFeedQuery", "GroupMarkContentViewSeenMutation"}) {
            AnalyticsUploads.observeGroupQueue(other);
        }
        assertNull(statusLine());
        AnalyticsUploads.observeGroupQueue("group_unit_impression");
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        AnalyticsUploads.observeGroupQueue("group_unit_vpv_duration");
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 0, 0 found, 0 missing. Counted: "
                + "group unit impression handed to queue 1, group unit duration handed to queue 1", statusLine());
        assertNull(counterLine());
    }

    @Test
    public void historyPatchesAloneDoNotCountGroupEvents() {
        Settings.DEBUG.save(true);
        assertFalse(AnalyticsEvents.keepOut("group_unit_impression"));
        assertFalse(AnalyticsEvents.keepOut("group_unit_vpv_duration"));
        assertNull(statusLine());
    }

    @Test
    @Config(shadows = UploadsInBuild.class)
    public void groupDiagnosticsNeedDebugReadySettingsAndNoPause() {
        Runnable dispatch = () -> {
            assertFalse(AnalyticsEvents.keepOut("group_unit_impression"));
            assertFalse(AnalyticsEvents.keepOut("group_unit_vpv_duration"));
            AnalyticsUploads.observeGroupFeedDispatch("GroupHomeFeedQuery");
            AnalyticsUploads.observeGroupFeedDispatch("GroupHomeGridViewFeedQuery");
            AnalyticsUploads.observeGroupQueue("group_unit_impression");
            AnalyticsUploads.observeGroupQueue("group_unit_vpv_duration");
        };
        dispatch.run();
        Settings.DEBUG.save(true);
        SettingsContextRule.withoutContext(dispatch);
        SettingsContextRule.beforeThePauseIsDecided(dispatch);
        for (HushfacebookPause.Reason reason : HushfacebookPause.Reason.values()) {
            if (reason == HushfacebookPause.Reason.NONE) continue;
            PauseForTests.pause(reason);
            dispatch.run();
            PauseForTests.resume();
        }
        assertNull(statusLine());
        assertNull(counterLine());
    }

    @Test
    public void uploadObserversNeedDebugReadySettingsNoPauseAndHoldOff() {
        Runnable observe = () -> {
            AnalyticsUploads.observeAnalytics2Success();
            AnalyticsUploads.observeAnalytics2Failure();
            AnalyticsUploads.observeAnalytics2Job(true);
            AnalyticsUploads.observeFalcoFlush();
            AnalyticsUploads.observeFalcoJob(false);
        };
        Settings.DEBUG.save(true);
        observe.run();
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        Settings.DEBUG.save(false);
        observe.run();
        Settings.DEBUG.save(true);
        SettingsContextRule.withoutContext(observe);
        SettingsContextRule.beforeThePauseIsDecided(observe);
        for (HushfacebookPause.Reason reason : HushfacebookPause.Reason.values()) {
            if (reason == HushfacebookPause.Reason.NONE) continue;
            PauseForTests.pause(reason);
            observe.run();
            PauseForTests.resume();
        }
        assertNull(statusLine());
        assertNull(counterLine());
    }

    @Test
    public void retryObservationNeedsDebugAndTheHoldSwitchOff() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        AnalyticsUploads.observeAnalytics2Retry(true);
        AnalyticsUploads.observeAnalytics2Retry(false);
        assertNull(statusLine());
        Settings.DEBUG.save(true);
        Settings.HOLD_ANALYTICS_UPLOADS.save(true);
        AnalyticsUploads.observeAnalytics2Retry(true);
        AnalyticsUploads.observeAnalytics2Retry(false);
        assertNull(statusLine());
        assertNull(counterLine());
    }

    @Test
    public void retryObservationWaitsUntilSettingsAndThePauseDecisionAreReady() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        Settings.DEBUG.save(true);
        SettingsContextRule.withoutContext(() -> {
            AnalyticsUploads.observeAnalytics2Retry(true);
            AnalyticsUploads.observeAnalytics2Retry(false);
        });
        SettingsContextRule.beforeThePauseIsDecided(() -> {
            AnalyticsUploads.observeAnalytics2Retry(true);
            AnalyticsUploads.observeAnalytics2Retry(false);
        });
        assertNull(statusLine());
        assertNull(counterLine());
    }

    @Test
    public void everyPauseReasonStopsRetryObservationEvenWhenDebugStaysOn() {
        Settings.HOLD_ANALYTICS_UPLOADS.save(false);
        Settings.DEBUG.save(true);
        for (HushfacebookPause.Reason reason : HushfacebookPause.Reason.values()) {
            if (reason == HushfacebookPause.Reason.NONE) continue;
            PauseForTests.pause(reason);
            AnalyticsUploads.observeAnalytics2Retry(true);
            AnalyticsUploads.observeAnalytics2Retry(false);
            assertNull("a paused observation was counted for " + reason, statusLine());
            PauseForTests.resume();
        }
        assertNull(counterLine());
    }
}
