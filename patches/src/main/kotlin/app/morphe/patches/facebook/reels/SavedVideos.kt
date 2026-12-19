/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * A video opened from Saved (#404). Read from 585 (arm64 and armv7) and its Android 9 build,
 * 2026-11-07; the obfuscated names here are for reviewers, the code never writes one down.
 *
 * - The opens-elsewhere ask Watch again uses ([watchAgainAnchors], 585 LX/08Fc;'s A05) is the same
 *   one a video tap in Saved makes. Its first step names the video's channel through a sibling with
 *   the ask's parameters that returns a String (585 A02), and the String parameter "saved2_video_launcher"
 *   comes back as [SAVED_CHANNEL].
 * - The ask then says yes for that channel, which opens the video in the Reels viewer, whose next
 *   swipe is a suggested reel and not the next saved video. A no plays it in the video player.
 * - The hook sits right after the channel lands: it hands the channel to the extension, and returns
 *   no when the extension says to keep it in the player. Any other channel goes on untouched.
 */

internal const val SAVED_VIDEOS = "$EXTENSION_PACKAGE/reels/SavedVideos;"
internal const val STAYS_IN_PLAYER = "$SAVED_VIDEOS->staysInPlayer(Ljava/lang/String;)Z"

/** The channel Facebook gives a video opened from Saved. */
internal const val SAVED_CHANNEL = "vod_watchfeed_saved"

private const val PATCH = "Clean up Reels"

internal const val COLLECTION_SHEET = "SocialCollectionsBottomSheetComponent"
internal const val COLLECTION_ROW = "SocialCollectionsBottomSheetCollectionRowComponent"

/**
 * Both posts and reels use the native add-to-collection sheet. Its render reads the models into
 * the key for a remembered list, then Facebook can move a suggested collection to the top. Sort
 * before that step. The create button, suggestion and saved-content rows are built separately.
 */
internal fun BytecodePatchContext.sortSavedCollections() {
    fun missing(what: String): Nothing = throw PatchException("$PATCH: couldn't identify $what in the collection picker")
    fun render(marker: String) = classDefByStrings(marker, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { it.methods.filter { method -> method.name == "render" && method.implementation != null } }
        .singleOrNull() ?: missing(marker)

    // The same model getter labels the row and supplies the first letter beside its picture.
    val row = render(COLLECTION_ROW)
    val fields = classDefBy(row.definingClass).fields.map { it.type }.toSet()
    val label = row.implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_INTERFACE }
        .map { (it as ReferenceInstruction).reference as MethodReference }
        .filter { it.definingClass in fields && it.name != "getId" && it.parameterTypes.isEmpty()
            && it.returnType == "Ljava/lang/String;" }
        .groupBy { described(it) }.values.singleOrNull { it.size >= 2 }?.first() ?: missing("the collection name")
    val model = classDefByOrNull(label.definingClass) ?: missing("the collection model")
    if (!AccessFlags.PUBLIC.isSet(model.accessFlags) || !AccessFlags.INTERFACE.isSet(model.accessFlags)
        || model.methods.none { it.name == "getId" && it.returnType == "Ljava/lang/String;" }) missing("a collection id")

    val sheet = render(COLLECTION_SHEET)
    val code = sheet.implementation!!.instructions.toList()
    val list = "Ljava/util/List;"
    // Exclude the size check and the separate saved-content list. The picker uses this list
    // as the first key to a remembered function whose result is also a list.
    val read = code.indices.singleOrNull { at ->
        val get = code[at]
        if (get.opcode != Opcode.IGET_OBJECT || ((get as ReferenceInstruction).reference as FieldReference).type != list) {
            return@singleOrNull false
        }
        val slot = (get as OneRegisterInstruction).registerA
        val key = (at + 1..minOf(at + 8, code.lastIndex)).firstOrNull { code[it].opcode == Opcode.FILLED_NEW_ARRAY }
            ?: return@singleOrNull false
        if ((code[key] as FiveRegisterInstruction).registerC != slot) return@singleOrNull false
        (key + 1..minOf(key + 10, code.lastIndex - 2)).any { call ->
            val remember = (code[call] as? ReferenceInstruction)?.reference as? MethodReference
            remember?.parameterTypes?.any { it.toString() == "Lkotlin/jvm/functions/Function0;" } == true &&
                code[call + 1].opcode == Opcode.MOVE_RESULT_OBJECT && code[call + 2].opcode == Opcode.CHECK_CAST &&
                (code[call + 2] as ReferenceInstruction).reference.toString() == list
        }
    } ?: missing("the collection list")
    val slot = (code[read] as OneRegisterInstruction).registerA
    val getter = mutableClassDefBy(SAVED_VIDEOS).methods.singleOrNull { it.name == "collectionName" }
        ?: missing("the label reader")
    val picker = mutableClassDefBy(sheet.definingClass).findMutableMethodOf(sheet)
    getter.addInstructions(0, """
        check-cast p0, ${label.definingClass}
        invoke-interface { p0 }, ${described(label)}
        move-result-object p0
        return-object p0
    """)
    picker.addInstructions(read + 1, """
        invoke-static/range { v$slot .. v$slot }, $SAVED_VIDEOS->collections($list)$list
        move-result-object v$slot
    """)
}

/** Where the ask names its channel: the call, and the register its move-result-object takes. */
internal data class ChannelCall(val call: Int, val register: Int)

/**
 * The call in [method], the opens-elsewhere ask [ask], to the sibling with the ask's parameters
 * that returns the channel, taken right after by a move-result-object. Null unless there's one.
 */
internal fun channelCall(method: Method, ask: MethodReference): ChannelCall? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val askParams = ask.parameterTypes.map(CharSequence::toString)
    val calls = code.indices.filter { at ->
        val reference = (code[at] as? ReferenceInstruction)?.reference as? MethodReference ?: return@filter false
        reference.definingClass == ask.definingClass && reference.returnType == "Ljava/lang/String;" &&
            reference.parameterTypes.map(CharSequence::toString) == askParams &&
            code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    }
    val call = calls.singleOrNull() ?: return null
    return ChannelCall(call, (code[call + 1] as OneRegisterInstruction).registerA)
}

/** The opens-elsewhere ask's own code, from the class that defines it. */
internal fun BytecodePatchContext.askMethod(ask: MethodReference): MutableMethod {
    val params = ask.parameterTypes.map(CharSequence::toString)
    return mutableClassDefBy(ask.definingClass).methods.firstOrNull {
        it.name == ask.name && it.returnType == ask.returnType && it.parameterTypes.map(CharSequence::toString) == params
    } ?: throw PatchException("$PATCH: ${described(ask)} has no code in its class")
}

/**
 * A video opened from Saved plays in the video player instead of the Reels viewer when the switch is on
 * (#404). [ask] comes from [hookWatchAgainAsk], read before Watch again's own hook moves its taps.
 */
internal fun BytecodePatchContext.keepSavedVideosInPlayer(ask: MethodReference) {
    val method = askMethod(ask)
    val channel = channelCall(method, ask)
        ?: throw PatchException("$PATCH: ${described(ask)} names no channel through a sibling returning a String")
    val after = channel.call + 2
    val answer = method.freeLocalsAt(PATCH, after, 1, parameters = true).single()
    method.addInstructionsWithLabels(
        after,
        """
            invoke-static/range { v${channel.register} .. v${channel.register} }, $STAYS_IN_PLAYER
            move-result v$answer
            if-eqz v$answer, :facebooks_answer
            const/4 v$answer, 0x0
            return v$answer
        """,
        ExternalLabel("facebooks_answer", method.getInstruction(after)),
    )
}
