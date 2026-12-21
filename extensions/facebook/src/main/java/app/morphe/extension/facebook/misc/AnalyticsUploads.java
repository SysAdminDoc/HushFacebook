/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * What the Hold back analytics uploads patch asks before Facebook uploads its app analytics.
 *
 * <p>Two senders, both Facebook's own and neither shown anywhere in the app. XAnalytics is the
 * native event logger much of the app logs through. While Facebook is in the foreground a task
 * flushes its buffer and starts an upload every three minutes, and the low-priority start-up work
 * resumes its uploader once the network stack is set. The patch asks {@link #holdXAnalyticsUpload}
 * before the upload and {@link #holdXAnalyticsResume} before the resume. A hold still flushes the buffer, but the upload doesn't
 * start and the uploader stays paused. Papaya is Meta's on-device learning, a JobScheduler job
 * that runs its tasks and reports their results. Its start asks Facebook's config whether Papaya is
 * on, and the patch passes that answer through {@link #papayaOn}, so a held job takes the path
 * Facebook's own off switch takes: it finishes at once and runs nothing.
 *
 * <p>The uploader is resumed once, as Facebook starts, so a change of the switch shows fully after a
 * restart. It fails open: the switch off, a pause, settings that aren't ready yet, or a failure in
 * here, and Facebook goes on as it would have.
 */
public final class AnalyticsUploads {
    /** The diagnostic counter route: each upload or job Facebook went to start, and the ones held back. */
    static final String ROUTE = "Analytics uploads";

    /** Reaching a native call says nothing about delivery. A resume needn't start an upload. */
    static final String XANALYTICS = "XAnalytics upload attempts";
    private static final String XANALYTICS_RESUME = "XAnalytics resume attempts";

    /** What a Papaya job sent home without running is counted under. */
    static final String PAPAYA = "Papaya jobs";

    private AnalyticsUploads() {
    }

    /** True skips the foreground kickOffUpload() after the local buffer flush. */
    public static boolean holdXAnalyticsUpload() {
        return hold(XANALYTICS, "XAnalytics upload");
    }

    /** True skips the startup resumeUploading() call without touching the network setup. */
    public static boolean holdXAnalyticsResume() {
        return hold(XANALYTICS_RESUME, "XAnalytics resume");
    }

    /**
     * Injection point, on the answer Facebook's config gives the Papaya job's start about whether
     * Papaya is on. Answers [facebook], or false while the switch holds the job. Never throws.
     */
    public static boolean papayaOn(boolean facebook) {
        if (!facebook) {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            return false;
        }
        return !hold(PAPAYA, "Papaya job");
    }

    /**
     * Observes the flag Analytics2 has already stored as it finishes a job. False only means no
     * retry was requested, not that an upload succeeded. No job, payload or retry delay is received.
     */
    public static void observeAnalytics2Retry(boolean willRetry) {
        countUpload(willRetry ? "retry requested" : "finished without retry");
    }

    /**
     * These callbacks have returned normally. A success callback counts Facebook's answer,
     * and says nothing about how many individual events reached a server.
     */
    public static void observeAnalytics2Success() {
        countUpload("Analytics2 success callbacks");
    }

    public static void observeAnalytics2Failure() {
        countUpload("Analytics2 failure callbacks");
    }

    /** Android's retry request at jobFinished is separate from the Analytics2 state machine flag. */
    public static void observeAnalytics2Job(boolean retry) {
        countUpload(retry ? "Analytics2 job retry requested" : "Analytics2 job finished without retry");
    }

    /** A flush call returned. The native uploader can still defer it or fail. */
    public static void observeFalcoFlush() {
        countUpload("Falco flush calls");
    }

    public static void observeFalcoJob(boolean retry) {
        countUpload(retry ? "Falco job retry requested" : "Falco job finished without retry");
    }

    private static void countUpload(String label) {
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused() || !Settings.DEBUG.get()
                    || Settings.HOLD_ANALYTICS_UPLOADS.get()) return;
            HookStatus.counted(FamilyNames.ANALYTICS_UPLOADS, label);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "Analytics upload observation", failure);
        }
    }

    /**
     * A native group feed query returned a dispatch token. It can still fail or use the cache.
     * Count only these exact names in debug reports. No query parameters enter this hook.
     */
    public static void observeGroupFeedDispatch(String queryName) {
        if ("GroupHomeFeedQuery".equals(queryName)) countGroup("group feed dispatch");
        else if ("GroupHomeGridViewFeedQuery".equals(queryName)) countGroup("group grid dispatch");
    }

    /** The native logger can keep a batch on disk. Neither path implies delivery. */
    public static void observeGroupLog(String event) {
        if ("group_unit_impression".equals(event)) countGroup("group unit impression passed to native logger");
        else if ("group_unit_vpv_duration".equals(event)) countGroup("group unit duration passed to native logger");
    }

    public static void observeGroupBatch(String[] events) {
        if (events == null) return;
        try {
            if (!Utils.settingsReady() || !Settings.DEBUG.get() || HushfacebookPause.isPaused()) return;
            for (String event : events) observeGroupLog(event);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "Group batch diagnostics", failure);
        }
    }

    /** OneFabric accepted the call to its local persistence queue. This says nothing about upload. */
    public static void observeGroupPersistence(String event) {
        if ("group_unit_impression".equals(event)) countGroup("group unit impression passed to native queue");
        else if ("group_unit_vpv_duration".equals(event)) countGroup("group unit duration passed to native queue");
    }

    /** An event entered the compression buffer. A later batch call can still fail. */
    public static void observeGroupCompressed(String event) {
        if ("group_unit_impression".equals(event)) countGroup("group unit impression buffered for compression");
        else if ("group_unit_vpv_duration".equals(event)) countGroup("group unit duration buffered for compression");
    }

    /** The native call returned a future. Its result is still unknown. */
    public static void observeGroupStream(String event) {
        if ("group_unit_impression".equals(event)) countGroup("group unit impression stream call");
        else if ("group_unit_vpv_duration".equals(event)) countGroup("group unit duration stream call");
    }

    /** Past sampling and the size filter. The in-process queue can still drop the event. */
    public static void observeGroupQueue(String event) {
        if ("group_unit_impression".equals(event)) countGroup("group unit impression handed to queue");
        else if ("group_unit_vpv_duration".equals(event)) countGroup("group unit duration handed to queue");
    }

    /** Only fixed labels from this class and AnalyticsEvents reach the report. */
    static void countGroup(String count) {
        try {
            if (Utils.settingsReady() && !HushfacebookPause.isPaused() && Settings.DEBUG.get()) {
                HookStatus.counted(FamilyNames.ANALYTICS_UPLOADS, count);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "Group diagnostics", failure);
        }
    }

    /** True when the switch holds back what's starting, counted under [what]. Never throws. */
    private static boolean hold(String what, String hook) {
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            FeedFilterCounters.sawList(ROUTE, 1);
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return false;
            if (!Settings.HOLD_ANALYTICS_UPLOADS.get()) {
                if (!PAPAYA.equals(what) && Settings.DEBUG.get()) {
                    HookStatus.counted(FamilyNames.ANALYTICS_UPLOADS, what);
                }
                return false;
            }
            FeedFilterCounters.removed(ROUTE, 1, what);
            Logger.printDebug(() -> "Analytics uploads: held back " + what);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, hook, failure);
            return false;
        }
    }
}
