/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.hdr

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/*
 * Why some reels come out pale (#308). Read from 589, arm64.
 *
 * - Facebook decodes some AV1 videos with its own dav1d, and Dav1dCanvasRenderer2 in
 *   libscrollmerged.so draws them to the SurfaceView as YV12 buffers. For an SDR video it works out
 *   BT.709 limited range (0x10c10000), but when skipSetDataSpaceForSDR is on it leaves the buffer's
 *   dataspace unset. Android takes an unset one as full range sRGB, so when the display hardware
 *   composes the layer, black is gray and white is dim. The GPU reads the same buffer as limited,
 *   which is why anything that makes Android compose on it cures the colors.
 * - The value comes from the server flag dav1d_skip_set_data_space_for_sdr, so not everyone gets it.
 * - The native code looks the field up by name, so neither the class nor the field is renamed.
 */

private const val PATCH = "Turn off HDR brightness"
internal const val DAV1D_SETTING = "Lexoplayer2/av1/src/Dav1dMediaCodecAdapterSetting;"
internal const val SKIP_SDR_DATASPACE = "skipSetDataSpaceForSDR"

/** Where [constructor] stores the skip flag, as the index of the write and the register it takes. */
internal class SkipFlagWrite(val constructor: Method, val at: Int, val register: Int)

/** Each write of the skip flag in [method]. */
internal fun skipFlagWrites(method: Method): List<SkipFlagWrite> =
    method.implementation?.instructions?.withIndex()?.mapNotNull { (index, instruction) ->
        if (instruction.opcode != Opcode.IPUT_BOOLEAN) return@mapNotNull null
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        if (field.definingClass != DAV1D_SETTING || field.name != SKIP_SDR_DATASPACE) return@mapNotNull null
        SkipFlagWrite(method, index, (instruction as TwoRegisterInstruction).registerA)
    }.orEmpty()

/** The one write of the skip flag in the dav1d settings class. Throws, naming how many it found, when it isn't one. */
internal fun skipFlagWrite(): SkipFlagWrite {
    val setting = classDefByOrNull(DAV1D_SETTING)
        ?: throw PatchException("$PATCH: Facebook's dav1d settings class is missing")
    val writes = setting.methods.flatMap(::skipFlagWrites)
    return writes.singleOrNull()
        ?: throw PatchException("$PATCH: expected one write of $SKIP_SDR_DATASPACE, found ${writes.size}")
}

/**
 * Stores no in the skip flag whatever the server sent, so the renderer names the color space of
 * every SDR video. The video keeps its SurfaceView, so this costs no GPU composition.
 */
internal fun keepSdrDataspace(write: SkipFlagWrite) {
    mutableClassDefBy(DAV1D_SETTING).findMutableMethodOf(write.constructor)
        .addInstruction(write.at, "const/4 v${write.register}, 0x0")
}
