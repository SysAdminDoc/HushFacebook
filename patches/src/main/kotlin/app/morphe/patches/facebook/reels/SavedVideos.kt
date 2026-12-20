/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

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

private const val WATCH_PAYLOAD = "Lcom/facebook/video/watch/entrypoint/params/parcel/WatchEntryPointParamsParcelablePayload;"
private const val DASHBOARD = "Lcom/facebook/saved2/react/SaveDashboardModule;"
private const val VIDEO_STORY = "Lcom/facebook/graphql/model/GraphQLStory;"

/**
 * Native Saved skips the channel check. After the viewer's double-tap guard, its context, session
 * and payload are still together. Only suppress the viewer if the dashboard took this very video.
 */
internal fun BytecodePatchContext.keepNativeSavedVideosInPlayer() {
    fun missing(what: String): Nothing = throw PatchException("$PATCH: couldn't identify $what for native Saved")
    fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference
    fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference
    fun Method.code() = implementation?.instructions?.toList().orEmpty()
    val string = "Ljava/lang/String;"
    val context = "Landroid/content/Context;"
    val viewer = methodsHolding("UNIFIED_PLAYER_VDD_IN_WARION").singleOrNull {
        it.returnType == "V" && it.parameterTypes.map { t -> t.toString() } == listOf(string)
    } ?: missing("the viewer")
    val code = viewer.code()
    val guard = code.indexOfFirst { it.call()?.toString() == "Ljava/util/concurrent/atomic/AtomicLong;->set(J)V" }
    if (guard < 3) missing("the viewer's double-tap check")
    fun register(type: String) = code.take(3).singleOrNull {
        it.opcode == Opcode.IGET_OBJECT && it.field()?.type == type
    }?.let { (it as OneRegisterInstruction).registerA } ?: missing("the viewer's $type")
    val screen = register(context)
    val session = register(FB_USER_SESSION)
    val payload = register(WATCH_PAYLOAD)
    val result = viewer.freeLocalsAt(PATCH, guard + 1, 1).single()
    if (setOf(screen, session, payload, result).size != 4) missing("separate viewer registers")
    val params = classDefByOrNull(WATCH_PAYLOAD) ?: missing("the viewer parameters")
    val origin = params.fields.singleOrNull { it.type == PLAYER_ORIGIN && !AccessFlags.STATIC.isSet(it.accessFlags) &&
        AccessFlags.PUBLIC.isSet(it.accessFlags) } ?: missing("the player origin")

    // The payload's position lookup compares its argument to the selected video id. With no id it
    // asks the first story's first attachment. 589 inlines that lookup, 590 uses one helper.
    val match = params.methods.singleOrNull { it.returnType == "Ljava/lang/Integer;" &&
        it.parameterTypes.map { t -> t.toString() } == listOf(string) }?.code() ?: missing("the selected video")
    val fields = match.mapNotNull { it.field() }.dropWhile { it.type != string }
    if (fields.size != 3 || fields[0].definingClass != WATCH_PAYLOAD || fields[1].definingClass != WATCH_PAYLOAD ||
        fields[2].definingClass != fields[1].type || fields[2].type != "Ljava/util/List;") missing("the video id and stories")
    val reads = match.filter { it.call()?.let { call -> call.definingClass != string } == true }
    if (reads.firstOrNull()?.call()?.parameterTypes?.singleOrNull()?.toString() != fields[2].type ||
        reads.getOrNull(1)?.call()?.parameterTypes?.singleOrNull()?.toString() != VIDEO_STORY ||
        reads.last().call()?.returnType != string) missing("the story's media id")
    val fallback = buildString {
        reads.forEachIndexed { index, read ->
            val call = read.call()!!
            val invoke = when {
                read.opcode == Opcode.INVOKE_STATIC && call.parameterTypes.size == 1 -> "invoke-static"
                read.opcode == Opcode.INVOKE_VIRTUAL && call.parameterTypes.isEmpty() -> "invoke-virtual"
                else -> missing("the story's media getter")
            }
            appendLine("if-eqz v0, :none")
            if (index == 1) appendLine("check-cast v0, $VIDEO_STORY")
            appendLine("$invoke { v0 }, $call")
            appendLine("move-result-object v0")
        }
    }

    // launchVideoWithTag passes the video id and then a nullable creation story id. Null takes
    // the normal player branch, building GraphQLMedia("Video") and setting its id (0xd1b).
    val launch = classDefByOrNull(DASHBOARD)?.methods?.singleOrNull { it.name == "launchVideoWithTag" }
        ?.code()?.filter { it.opcode == Opcode.INVOKE_STATIC }?.mapNotNull { it.call() }?.singleOrNull {
            it.returnType == "V" && it.parameterTypes.map { t -> t.toString() } ==
                listOf(context, FB_USER_SESSION, it.definingClass, string, string)
        } ?: missing("the Saved dashboard launch")
    val owner = classDefByOrNull(launch.definingClass) ?: missing("the Saved dashboard player")
    val branch = owner.methods.singleOrNull { described(it) == described(launch) } ?: missing("the player branch")
    if (!AccessFlags.PUBLIC.isSet(owner.accessFlags) || !AccessFlags.PUBLIC.isSet(branch.accessFlags) ||
        owner.methods.none { it.name == "<init>" && it.parameterTypes.singleOrNull()?.toString() == context &&
            AccessFlags.PUBLIC.isSet(it.accessFlags) } || !holdsString(branch, "Video") ||
        branch.code().none { (it as? NarrowLiteralInstruction)?.narrowLiteral == 0xd1b } ||
        branch.code().none { it.call()?.parameterTypes?.map { t -> t.toString() } ==
            listOf(context, FB_USER_SESSION, "Lcom/facebook/graphql/model/GraphQLMedia;", PLAYER_ORIGIN) }
    ) missing("the dashboard's video player")

    val extension = mutableClassDefBy(SAVED_VIDEOS)
    fun stub(name: String, registers: Int, instructions: String): Pair<MutableMethod, MutableMethod> {
        val original = extension.methods.singleOrNull { it.name == name } ?: missing(name)
        val filled = ImmutableMethod(SAVED_VIDEOS, name, original.parameters, original.returnType, original.accessFlags,
            null, null, MutableMethodImplementation(registers)).toMutable()
        filled.addInstructions(0, instructions)
        return original to filled
    }
    val reader = stub("savedId", 2, """
        check-cast p0, $WATCH_PAYLOAD
        iget-object v0, p0, ${fields[0]}
        if-nez v0, :done
        iget-object v0, p0, ${fields[1]}
        if-eqz v0, :none
        iget-object v0, v0, ${fields[2]}
        $fallback
        :done
        return-object v0
        :none
        const/4 v0, 0x0
        return-object v0
    """)
    val player = stub("startPlayer", 5, """
        instance-of v0, p0, Landroidx/fragment/app/FragmentActivity;
        if-eqz v0, :done
        check-cast p1, $FB_USER_SESSION
        new-instance v1, ${owner.type}
        invoke-direct { v1, p0 }, ${owner.type}-><init>($context)V
        const/4 v0, 0x0
        invoke-static { p0, p1, v1, p2, v0 }, $launch
        const/4 v0, 0x1
        :done
        return v0
    """)
    val method = mutableClassDefBy(viewer.definingClass).findMutableMethodOf(viewer)
    val target = "$SAVED_VIDEOS->openSaved(${context}Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z"
    method.addInstructions(guard + 1, """
        iget-object v$result, v$payload, $origin
        invoke-static { v$screen, v$session, v$result, v$payload }, $target
        move-result v$result
        if-eqz v$result, :stock
        return-void
    """, ExternalLabel("stock", method.getInstruction(guard + 1)))
    for ((original, filled) in listOf(reader, player)) {
        extension.methods.remove(original)
        extension.methods.add(filled)
    }
}

internal const val COLLECTION_SHEET = "SocialCollectionsBottomSheetComponent"
internal const val COLLECTION_ROW = "SocialCollectionsBottomSheetCollectionRowComponent"

/**
 * Both posts and reels use the native add-to-collection sheet. Its render reads the models into
 * the key for a remembered list, then Facebook can move a suggested collection to the top. Sort
 * before that step. The create button, suggestion and saved-content rows are built separately.
 */
internal fun sortSavedCollections() {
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
internal fun askMethod(ask: MethodReference): MutableMethod {
    val params = ask.parameterTypes.map(CharSequence::toString)
    return mutableClassDefBy(ask.definingClass).methods.firstOrNull {
        it.name == ask.name && it.returnType == ask.returnType && it.parameterTypes.map(CharSequence::toString) == params
    } ?: throw PatchException("$PATCH: ${described(ask)} has no code in its class")
}

/**
 * A video opened from Saved plays in the video player instead of the Reels viewer when the switch is on
 * (#404). [ask] comes from [hookWatchAgainAsk], read before Watch again's own hook moves its taps.
 */
internal fun keepSavedVideosInPlayer(ask: MethodReference) {
    val method = askMethod(ask)
    val channel = channelCall(method, ask)
        ?: throw PatchException("$PATCH: ${described(ask)} names no channel through a sibling returning a String")
    val after = channel.call + 2
    val answer = method.freeLocalsAt(PATCH, after, 1, parameters = true).single()
    method.addInstructions(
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
