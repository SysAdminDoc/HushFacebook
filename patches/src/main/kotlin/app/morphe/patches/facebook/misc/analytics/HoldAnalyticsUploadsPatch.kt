/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Holds back Facebook's own analytics uploads: the XAnalytics event uploader and the Papaya
 * on-device learning jobs. See AnalyticsUploadAnchors.kt for where each hook goes. A second switch
 * holds back the camera roll cloud processing and its media count reports (CameraRollAnchors.kt), a
 * third Facebook's always-on motion listeners (MotionSensorAnchors.kt), and a fourth cleans photos
 * as they go into an upload (PhotoMetadataAnchors.kt).
 *
 * Every anchor has to be found once: a half-applied patch would leave one sender running while the
 * switch says it's held, so a missing one stops the patch naming all of them.
 *
 * In the default selection with its switch off: it trades Facebook's record of how the app is used
 * for less background traffic, which is a choice to make, not a fix.
 */
@Suppress("unused")
val holdAnalyticsUploadsPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Hold back analytics uploads",
    description = "Stops Facebook sending its usage reports in the background and skips the learning jobs it " +
        "runs on your phone, so less about how you use the app leaves it. A second switch holds back the camera " +
        "roll processing that uploads your photos and details about them for sharing suggestions. A third stops " +
        "Facebook keeping the motion sensor busy the whole time it's open, so phone gestures like a flashlight shake " +
        "keep working. A fourth takes the location, date, camera and other hidden details out of photos before they're " +
        "uploaded. All four start off. Turn them on in Hushfacebook settings > Privacy, then restart Facebook.",
) {
    category("Privacy")
    dependsOn(settingsPatch, facebookExtensionPatch, analyticsEventsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val missing = mutableListOf<String>()
        fun <T> one(what: String, matches: List<T>): T? {
            if (matches.size == 1) return matches.single()
            missing += "$what (found ${matches.size})"
            return null
        }
        val jobStart = one(
            "the Papaya job's start",
            superclassChain(PAPAYA_SERVICE).mapNotNull { classDefByOrNull(it) }
                .flatMap { it.methods.filter(::isJobStart) }.take(1).toList(),
        )
        val gate = jobStart?.let { papayaGate(it) { type -> classDefByOrNull(type) } }
        if (jobStart != null && gate == null) missing += "the Papaya gate in ${jobStart.definingClass}->onStartJob"
        val kickOff = one(
            "XAnalytics' foreground upload",
            classDefByOrNull(APP_JOB_HANDLER)?.let { kickOffUploads(it) { type -> classDefByOrNull(type) } }.orEmpty(),
        )
        val resume = one("XAnalytics' uploader resume", classDefByOrNull(LOW_PRIORITY_INIT)?.let(::resumeUploads).orEmpty())
        val pipeline = one(
            "the camera roll pipeline",
            classDefByOrNull(RUN_PIPELINE)?.methods?.filter { it.name == "invokeSuspend" }.orEmpty(),
        )
        val processing = one(
            "the camera roll processing check",
            classDefByOrNull(RUN_PIPELINE)?.let { run ->
                processingCheck(run) { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
            }?.let { call ->
                classDefByOrNull(call.definingClass)?.methods?.filter { isProcessingCheck(it, call) }
            }.orEmpty(),
        )
        val mediaCount = one(
            "the media count job's kill switch",
            classDefByOrNull(MEDIA_COUNT_JOB)?.methods?.mapNotNull { method ->
                mediaCountSwitch(method) { type -> classDefByOrNull(type) }?.let { method to it }
            }.orEmpty(),
        )
        val motion = motionListeners()
        if (motion.shake.isEmpty()) missing += "shake to report's sensor listener"
        if (motion.accelerometer.isEmpty()) missing += "the accelerometer originator's sensor listener"
        if (motion.shakeScreen.isEmpty()) missing += "shake to report's screen sensor listener"
        val sensorCallers = sensorRegistrationCallers()
        if (sensorCallers.isEmpty()) missing += "a sensor listener registration"
        val photos = findPhotoMetadataAnchors(missing)
        if (missing.isNotEmpty()) {
            throw PatchException(
                "$PATCH: could not find " + missing.joinToString("; ") +
                    ". Applying the rest would leave that sender running, so nothing was changed.",
            )
        }
        val table = { call: MethodReference -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
        val retryOutcomes = classDefByStrings(ANALYTICS2_JOB_RAN, StringComparisonType.EQUALS).flatMap { owner ->
            owner.methods.mapNotNull { method -> analytics2RetryValue(method, table)?.let { method to it } }
        }
        if (retryOutcomes.size == 1) {
            val (method, index) = retryOutcomes.single()
            mutable(method).observeAnalytics2Retry(index, table)
        } else {
            patchLog.warning("$PATCH: found ${retryOutcomes.size} Analytics2 retry stores. Debug reports go on without retry outcomes.")
        }
        uploadObservations { classDefByOrNull(it) }.groupBy { it.method }.forEach { (method, sites) ->
            if (!mutable(method).observeUploads(sites)) {
                patchLog.info("$PATCH: the upload calls moved in ${method.definingClass}->${method.name}. Skipping their debug counts.")
            }
        }
        val capture = classDefByStrings(GROUP_CAPTURE, StringComparisonType.EQUALS).flatMap { owner ->
            owner.methods.filter { holdsString(it, GROUP_CAPTURE) && holdsString(it, "Expected non null sampling result!") }
        }.singleOrNull()
        if (capture == null || !mutable(capture).observeGroupQueue()) {
            patchLog.info("$PATCH: the local event queue moved. Debug reports omit its group counts.")
        }
        val logs = mutableListOf<Method>()
        classDefForEachReferencing(types = listOf(GROUP_LOGGER)) { owner ->
            owner.methods.filterTo(logs) { it.logsGroupEvents() }
        }
        val eventName = logs.mapNotNull { it.groupQueueName() }.singleOrNull()
        val observed = logs.map { method ->
            val read = method.implementation?.instructions?.firstOrNull() as? ReferenceInstruction
            (method.returnType != "Z" || eventName != null && read?.reference.toString() == eventName) &&
                mutable(method).observeGroupLog()
        }
        if (observed.isEmpty() || !observed.all { it }) {
            patchLog.info("$PATCH: a native event logger moved. Debug reports may omit its group counts.")
        }
        val stream = classDefByStrings(START_AMEND, StringComparisonType.EQUALS).flatMap { owner ->
            owner.methods.filter { it.name == "handleMessage" && holdsString(it, START_AMEND) }
        }.singleOrNull()
        if (stream == null || !mutable(stream).observeGroupStream()) {
            patchLog.info("$PATCH: the native stream call moved. Debug reports omit its group counts.")
        }
        val dispatch = classDefByOrNull(GRAPHQL_SERVICE_JNI)?.methods?.singleOrNull { groupDispatchSite(it) != null }
        if (dispatch == null || !mutable(dispatch).observeGroupDispatch()) {
            patchLog.info("$PATCH: no matching group query dispatcher. Debug reports omit its counts.")
        }
        mutable(jobStart!!).passPapayaGate(gate!!)
        mutable(kickOff!!.first).skipUploadWhenHeld(kickOff.second, KICK_OFF_UPLOAD)
        mutable(resume!!.first).skipUploadWhenHeld(resume.second, RESUME_UPLOADING)
        mutable(processing!!).holdProcessingFirst(mutable(pipeline!!))
        mutable(mediaCount!!.first).passMediaCountSwitch(mediaCount.second)
        markHeld(motion.all)
        rerouteSensorRegistrations(sensorCallers)
        cleanPhotoUploads(photos!!)
        enableStatus("analyticsUploads")
    }
}

/** The mutable copy of [method], matched on its name, return type and parameters' descriptors. */
private fun mutable(method: Method): MutableMethod =
    mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map(Any::toString) == method.parameterTypes.map(Any::toString)
    }
