/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.video

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebooklite.liteExtensionPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.executeBytecode
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val VIDEO = "Lapp/morphe/extension/facebooklite/video/LiteVideo;"
private const val JSON = "Lorg/json/JSONObject;"
private const val STRING = "Ljava/lang/String;"
private const val EVENT = "Landroid/view/MotionEvent;"

@Suppress("unused")
val liteVideoControlsPatch = patch(
    name = "Video controls in Lite",
    description = "Double tap the left or right side of a video in Facebook Lite to skip back or ahead. " +
        "Reels also get Lite's seek bar. Leave this patch out to keep the usual gestures.",
    default = true,
) {
    category("Playback")
    dependsOn(liteExtensionPatch)
    compatibleWith(*AppCompatibilities.facebookLite())
    executeBytecode {
        enableLiteSkip()
        enableLiteSeekBar()
    }
}

@Suppress("unused")
val liteVideoDownloadsPatch = patch(
    name = "Download videos in Lite",
    description = "Hold the left third of a video in Facebook Lite, then tap Download video to save it in " +
        "Downloads. Works on videos with a direct MP4 link. Hold elsewhere for Lite's usual action.",
    default = true,
) {
    category("Downloads")
    dependsOn(liteExtensionPatch)
    compatibleWith(*AppCompatibilities.facebookLite())
    executeBytecode { enableLiteDownloads() }
}

private fun Method.code() = implementation?.instructions?.toList().orEmpty()

private fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Method.reads() = code().filter { it.opcode == Opcode.IGET_OBJECT }
    .map { (it as ReferenceInstruction).reference as FieldReference }

private fun FieldReference.smali() = "$definingClass->$name:$type"

private fun videoConfig() = classDefByStrings("VideoExtraConfig", StringComparisonType.EQUALS)
    .flatMap { it.methods.filter { method -> method.name == "<init>" } }
    .singleOrNull { method ->
        val keys = method.code().mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
        keys.containsAll(listOf("force_enable_double_tap_skip", "show_video_overlay", "show_progress_bar", "video_url"))
    } ?: throw PatchException("Could not identify Lite's video options parser")

/** The first JSON object holds the player options. A second, nested one carries only sharing data. */
private fun hookOptions(hook: String) {
    val config = videoConfig()
    val constructor = mutableClassDefBy(config.definingClass).findMutableMethodOf(config)
    val code = constructor.code()
    val parse = code.indexOfFirst {
        it.opcode == Opcode.INVOKE_DIRECT && it.call()?.let { call ->
            call.definingClass == JSON && call.name == "<init>" &&
                call.parameterTypes.map { type -> type.toString() } == listOf(STRING)
        } == true
    }
    if (parse < 0) throw PatchException("Lite no longer parses the player options as JSON")
    val options = (code[parse] as FiveRegisterInstruction).registerC
    constructor.addInstruction(parse + 1, "invoke-static { v$options }, $VIDEO->$hook($JSON)V")
}

internal fun BytecodePatchContext.enableLiteSkip() = hookOptions("skip")

private fun originalOptions(config: String) = classDefBy(config).instanceFields.singleOrNull {
    it.type == STRING && AccessFlags.FINAL.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags)
} ?: throw PatchException("Could not find Lite's original video options")

/** Some accounts get only the thin ProgressBar. Bind it before Lite decides whether to show it. */
internal fun BytecodePatchContext.enableLiteSeekBar() {
    hookOptions("seekBar")
    val config = videoConfig().definingClass
    val type = "Lcom/facebook/lite/widget/video/FbVideoView;"
    val prepare = classDefBy(type).methods.singleOrNull { method ->
        method.parameterTypes.map { it.toString() } == listOf("Landroid/media/MediaPlayer;") &&
            method.code().any { it.call()?.name == "getInlineSeekBar" }
    } ?: throw PatchException("Could not find Lite's player preparation")
    val code = prepare.code()
    val at = (3 until code.size - 5).singleOrNull { i ->
        code[i - 3].call()?.let { it.name == "getVideoExtraConfig" && it.returnType == config } == true &&
            code[i - 1].opcode == Opcode.IF_EQZ && code[i].opcode == Opcode.INVOKE_STATIC &&
            code[i + 3].opcode == Opcode.IGET_OBJECT && code[i + 4].opcode == Opcode.IGET_OBJECT &&
            code[i + 5].call()?.name == "getDuration"
    } ?: throw PatchException("Could not find Lite's inline progress bar")
    val bar = (code[at + 3] as ReferenceInstruction).reference as FieldReference
    val player = (code[at + 4] as ReferenceInstruction).reference as FieldReference
    if (bar.type != "Landroid/widget/ProgressBar;" || player.definingClass != type) {
        throw PatchException("Lite's progress bar and player changed")
    }
    val holder = (code[at + 3] as TwoRegisterInstruction).registerB
    val view = (code[at + 4] as TwoRegisterInstruction).registerB
    val options = (code[at] as FiveRegisterInstruction).registerC
    val (line, control, source) = prepare.freeLocalsAt("Lite progress bar", at, 3)
    mutableClassDefBy(type).findMutableMethodOf(prepare).addInstructions(
        at,
        """
            iget-object v$line, v$holder, ${bar.smali()}
            iget-object v$control, v$view, ${player.smali()}
            iget-object v$source, v$options, ${originalOptions(config).smali()}
            invoke-static { v$line, v$control, v$source }, $VIDEO->bindProgress(Landroid/widget/ProgressBar;Landroid/widget/MediaController${'$'}MediaPlayerControl;$STRING)V
        """,
    )
}

/**
 * The long-press listener also serves non-video rows. Read the current row's config along the
 * same two fields as getExtraConfig, including null checks for a row that was just recycled.
 * Its one final String is the original input to the parser, before any overlay changes.
 */
internal fun BytecodePatchContext.enableLiteDownloads() {
    val config = videoConfig().definingClass
    val (listener, getter) = classDefByStrings("mcomponent_onlongclick", StringComparisonType.EQUALS)
        .mapNotNull { owner ->
            val tap = owner.methods.singleOrNull { it.name == "onDoubleTap" } ?: return@mapNotNull null
            val getter = tap.code().mapNotNull { it.call() }.firstOrNull {
                it.name == "getExtraConfig" && it.returnType == config
            } ?: return@mapNotNull null
            owner to getter
        }.singleOrNull() ?: throw PatchException("Could not identify Lite's video gesture listener")
    val hold = listener.methods.singleOrNull {
        it.name == "onLongPress" && it.parameterTypes.map { type -> type.toString() } == listOf(EVENT) &&
            it.returnType == "V" && !AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: throw PatchException("Lite has no video hold callback")
    val video = getter.definingClass
    val view = classDefBy(video)
    val target = hold.reads().filter { it.definingClass == listener.type && it.type == "Ljava/lang/Object;" }
        .distinct().singleOrNull() ?: throw PatchException("Lite's long press has no single target")
    val fields = view.methods.single { it.name == getter.name && it.returnType == config }.reads()
    val raw = originalOptions(config)
    if (view.superclass != "Lcom/facebook/lite/widget/video/FbVideoView;" ||
        fields.size != 2 || fields[0].definingClass != view.superclass ||
        fields[0].type != fields[1].definingClass || fields[1].type != config ||
        hold.implementation!!.registerCount !in 4..16
    ) throw PatchException("Lite's inline player or its long press changed")
    val method = mutableClassDefBy(listener.type).findMutableMethodOf(hold)
    method.addInstructionsWithLabels(
        0,
        """
            iget-object v0, p0, ${target.smali()}
            instance-of v1, v0, $video
            if-eqz v1, :stock
            check-cast v0, $video
            iget-object v1, v0, ${fields[0].smali()}
            if-eqz v1, :stock
            iget-object v1, v1, ${fields[1].smali()}
            if-eqz v1, :stock
            iget-object v1, v1, ${raw.smali()}
            invoke-static { v0, p1, v1 }, $VIDEO->offer(Landroid/view/View;${EVENT}$STRING)Z
            move-result v0
            if-eqz v0, :stock
            return-void
        """,
        ExternalLabel("stock", method.getInstruction(0)),
    )
}
