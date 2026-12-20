/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.taptoplay

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val STORY_PICTURE_PROMPT = "$EXTENSION_PACKAGE/media/StoryPicturePrompt;"
internal const val PICTURE_RING =
    "$STORY_PICTURE_PROMPT->pictureRing(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
internal const val PICTURE_OPENED = "$STORY_PICTURE_PROMPT->opened(Ljava/lang/String;)V"
private const val HEADER_PROMPT = "$STORY_PICTURE_PROMPT->headerPrompt(Ljava/lang/String;)Z"
private const val TIMELINE_PROMPT = "$STORY_PICTURE_PROMPT->beforeTimelineLaunch(Ljava/lang/String;Ljava/lang/String;)Z"
private const val BLOKS_TAP =
    "$STORY_PICTURE_PROMPT->tapped(Landroid/view/GestureDetector\$OnGestureListener;$MOTION_EVENT)V"
private const val TAP_ENABLED = "$STORY_PICTURE_PROMPT->tapEnabled()Z"
private const val TAP_FINISHED = "$STORY_PICTURE_PROMPT->tapFinished()V"

/** A surface name the ringed profile picture's component holds, the one its viewer sheet gives it. */
internal const val STORY_RING_SURFACE = "viewer_sheet_story_ring"

/** The surface of a ringed picture whose caller names none: there a seen ring brings up Facebook's prompt. */
internal const val UNKNOWN_SURFACE = "unknown"

private const val PICTURE_LAUNCH_CONFIG = "Lcom/facebook/stories/model/StoryBucketLaunchConfig;"
private const val PICTURE_ACTION = "Lkotlin/jvm/functions/Function0;"
private const val PICTURE_STRING = "Ljava/lang/String;"

/** [component]'s static (component, String, String) story launch builders: a ringed picture opening its stories. */
internal fun storyPictureLaunches(component: ClassDef): List<Method> = component.methods.filter {
    AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == PICTURE_LAUNCH_CONFIG &&
        it.parameterTypes.map(CharSequence::toString) == listOf(component.type, PICTURE_STRING, PICTURE_STRING)
}

/**
 * Where a tap on a ringed profile picture picks between Facebook's prompt and the picture's stories:
 * the compare at [seenCompare] sends the ring in [ring] to the prompt's action read at [prompt] when
 * it's the seen ring in [seen] (of [ringType]), and the stories open at [open] with the profile's id
 * in [owner].
 */
internal class PictureTap(
    val method: Method,
    val seenCompare: Int,
    val ring: Int,
    val seen: Int,
    val ringType: String,
    val prompt: Int,
    val open: Int,
    val owner: Int,
)

/** Every way [code] branches, as (from, to) instruction indices: jumps and switch cases. */
internal fun branchesOf(code: List<Instruction>): List<Pair<Int, Int>> {
    var address = 0
    val addresses = code.map { instruction -> address.also { address += instruction.codeUnits } }
    val indexAt = addresses.withIndex().associate { (index, unit) -> unit to index }
    val branches = mutableListOf<Pair<Int, Int>>()
    code.forEachIndexed { index, instruction ->
        if (instruction !is OffsetInstruction || instruction.opcode == Opcode.FILL_ARRAY_DATA) return@forEachIndexed
        val target = indexAt[addresses[index] + instruction.codeOffset] ?: return@forEachIndexed
        if (instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH) {
            val payload = code[target] as? SwitchPayload ?: return@forEachIndexed
            payload.switchElements.forEach { element ->
                indexAt[addresses[index] + element.offset]?.let { branches += index to it }
            }
        } else {
            branches += index to target
        }
    }
    return branches
}

private fun writesRegisterOf(instruction: Instruction, register: Int): Boolean {
    val written = (instruction as? OneRegisterInstruction)?.registerA ?: return false
    return instruction.opcode.setsRegister() &&
        (written == register || instruction.opcode.setsWideRegister() && written + 1 == register)
}

private fun callsLaunch(instruction: Instruction, launch: Method): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return instruction.opcode == Opcode.INVOKE_STATIC && call.definingClass == launch.definingClass &&
        call.name == launch.name && call.returnType == launch.returnType &&
        call.parameterTypes.map(CharSequence::toString) == launch.parameterTypes.map(CharSequence::toString)
}

/** A read of one of [component]'s Function0 fields: the action a ringed picture runs instead of its stories. */
private fun readsPictureAction(instruction: Instruction, component: String): Boolean {
    val field = (instruction as? ReferenceInstruction)?.reference as? FieldReference ?: return false
    return instruction.opcode == Opcode.IGET_OBJECT && field.definingClass == component && field.type == PICTURE_ACTION
}

/**
 * The picture taps in [method] that open stories through [launch]: a `"unknown".equals(surface)`
 * check whose false branch opens the stories, then a compare of the picture's ring (read from a
 * field) with a constant of the ring's enum that lands on a read of the component's Function0. The
 * profile's id is [launch]'s second argument, and nothing between the surface check and the launch
 * writes it or comes in from elsewhere, so the register holds it at the compare too.
 */
internal fun pictureTaps(method: Method, launch: Method): List<PictureTap> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    if (code.none { callsLaunch(it, launch) }) return emptyList()
    val branches = branchesOf(code)
    val landing = branches.associate { it }
    return code.indices.mapNotNull { surface ->
        val name = code[surface]
        if (name.opcode != Opcode.CONST_STRING && name.opcode != Opcode.CONST_STRING_JUMBO) return@mapNotNull null
        if (((name as ReferenceInstruction).reference as? StringReference)?.string != UNKNOWN_SURFACE) return@mapNotNull null
        val equals = code.getOrNull(surface + 1)
        val equalsCall = (equals as? ReferenceInstruction)?.reference as? MethodReference
        if (equals?.opcode != Opcode.INVOKE_VIRTUAL || equalsCall?.definingClass != PICTURE_STRING ||
            equalsCall?.name != "equals"
        ) return@mapNotNull null
        val result = code.getOrNull(surface + 2) as? OneRegisterInstruction ?: return@mapNotNull null
        val check = code.getOrNull(surface + 3)
        if (result.opcode != Opcode.MOVE_RESULT || check?.opcode != Opcode.IF_EQZ ||
            (check as OneRegisterInstruction).registerA != result.registerA
        ) return@mapNotNull null
        val open = landing[surface + 3]?.takeIf { it > surface + 3 } ?: return@mapNotNull null

        val seenCompare = (surface + 4 until open).firstOrNull { index ->
            code[index].opcode == Opcode.IF_EQ &&
                landing[index]?.let { readsPictureAction(code[it], launch.definingClass) } == true
        } ?: return@mapNotNull null
        if (seenCompare < surface + 6) return@mapNotNull null
        val compare = code[seenCompare] as TwoRegisterInstruction
        val seenRead = code[seenCompare - 1]
        val ringRead = code[seenCompare - 2]
        if (seenRead.opcode != Opcode.SGET_OBJECT || ringRead.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val seenField = (seenRead as ReferenceInstruction).reference as FieldReference
        val ringField = (ringRead as ReferenceInstruction).reference as FieldReference
        // The seen ring is one of the ring enum's own constants.
        if (seenField.type != ringField.type || seenField.definingClass != seenField.type) return@mapNotNull null
        val seen = (seenRead as OneRegisterInstruction).registerA
        val ring = (ringRead as OneRegisterInstruction).registerA
        if (seen == ring || setOf(compare.registerA, compare.registerB) != setOf(seen, ring)) return@mapNotNull null

        val launchAt = (open until code.size).firstOrNull { callsLaunch(code[it], launch) } ?: return@mapNotNull null
        val owner = (code[launchAt] as FiveRegisterInstruction).registerD
        if ((surface until launchAt).any { writesRegisterOf(code[it], owner) }) return@mapNotNull null
        // Every way into the stretch from the surface check to the launch starts inside it, and nothing
        // jumps onto the compare, where the hook goes in front of it. The one exception is the prompt's
        // own code, from its action's read up to where the stories open, when it can't run on into them:
        // 590 jumps back there from past the launch to run the picture's other callbacks (arm64
        // `LX/0X27;->A07`, read 2026-12-13), which never reaches the compare or the launch.
        val prompt = landing.getValue(seenCompare)
        val promptEnds = prompt < open && !code[open - 1].opcode.canContinue()
        if (branches.any { (from, to) ->
                to in surface + 1..launchAt && from !in surface until launchAt && !(promptEnds && to in prompt until open)
            }
        ) {
            return@mapNotNull null
        }
        if (branches.any { (_, to) -> to == seenCompare }) return@mapNotNull null
        PictureTap(method, seenCompare, ring, seen, seenField.type, prompt, open, owner)
    }
}

private class HeaderTap(val method: Method, val bucketRead: Int, val prompt: Int)

/**
 * Native headers dispatch directly to the story callback when the bucket is present, can open
 * and is unseen. All four other cases go to the header's picture action. Match that decision
 * before the bucket id is read, independently of whether the callback is inlined or shared.
 */
private fun headerTaps(method: Method, header: String): List<HeaderTap> {
    if (method.name != "invoke") return emptyList()
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    fun field(at: Int) = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
    val landing by lazy { branchesOf(code).toMap() }
    return (0 until code.size - 8).mapNotNull { i ->
        val callback = field(i) ?: return@mapNotNull null
        if (callback.definingClass != header || callback.type != "Lkotlin/jvm/functions/Function1;" ||
            code[i].opcode != Opcode.IGET_OBJECT || code[i + 1].opcode != Opcode.IGET_OBJECT ||
            code[i + 2].opcode != Opcode.IF_EQZ || code[i + 3].opcode != Opcode.IGET_BOOLEAN ||
            code[i + 4].opcode != Opcode.IF_EQZ || code[i + 5].opcode != Opcode.IGET_BOOLEAN ||
            code[i + 6].opcode != Opcode.IF_NEZ || code[i + 7].opcode != Opcode.IF_EQZ ||
            code[i + 8].opcode != Opcode.IGET_OBJECT
        ) return@mapNotNull null
        val state = field(i + 1)?.takeIf { it.definingClass == header } ?: return@mapNotNull null
        val prompt = landing[i + 6] ?: return@mapNotNull null
        if (field(prompt)?.definingClass != header || code[prompt].opcode != Opcode.IGET_OBJECT ||
            listOf(2, 4, 7).any { landing[i + it] != prompt }
        ) return@mapNotNull null
        val bucket = code[i + 8] as TwoRegisterInstruction
        val seen = code[i + 5] as TwoRegisterInstruction
        if (field(i + 8)?.type != PICTURE_STRING || field(i + 8)?.definingClass != state.type ||
            field(i + 5)?.definingClass != state.type || seen.registerB != bucket.registerB ||
            seen.registerA != bucket.registerA || seen.registerA == seen.registerB ||
            (code[i + 6] as OneRegisterInstruction).registerA != seen.registerA
        ) return@mapNotNull null
        HeaderTap(method, i + 8, prompt)
    }
}

/**
 * #651: with Video stories wait for a tap on, a profile picture whose story is a video held for a
 * tap kept opening that story. Facebook opens a ringed picture's stories while one is unseen and,
 * on the surface its callers leave unnamed (a profile's own picture), shows its prompt to view the
 * story or the picture once they're all seen; a held video never plays, so it never counts as seen.
 * The picture's tap hands the extension the profile, its ring and the seen ring right before the
 * seen-ring compare, and goes by the ring the extension answers, so a held story's picture gets the
 * prompt. When the stories do open, the extension hears whose they are, so it knows which picture
 * the next held story came from. Nothing marks a story seen.
 * Everything is found before anything changes.
 */
internal fun hookStoryPicturePrompt() {
    fun refuse(detail: String): Nothing = throw PatchException("$PATCH: a held story's profile picture: $detail")
    val launches = classDefByStrings(STORY_RING_SURFACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap(::storyPictureLaunches)
    val launch = launches.singleOrNull()
        ?: refuse("expected one story launch built by a picture holding \"$STORY_RING_SURFACE\", found ${launches.size}")
    val taps = mutableListOf<PictureTap>()
    classDefForEachReferencing(types = listOf(launch.definingClass)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) classDef.methods.forEach { taps += pictureTaps(it, launch) }
    }
    val tap = taps.singleOrNull()
        ?: refuse("expected one picture tap that checks for the \"$UNKNOWN_SURFACE\" surface, found ${taps.size}")
    if (maxOf(tap.owner, tap.ring, tap.seen) > 15) {
        refuse("the tap's registers v${tap.owner}, v${tap.ring} and v${tap.seen} don't all fit an invoke")
    }
    val header = classDefByStrings("profile_native_header_picture", StringComparisonType.EQUALS).singleOrNull()
        ?: refuse("expected one native profile header")
    val nativeTaps = mutableListOf<HeaderTap>()
    classDefForEachReferencing(types = listOf(header.type)) { candidate ->
        candidate.methods.forEach { nativeTaps += headerTaps(it, header.type) }
    }
    val native = nativeTaps.singleOrNull()
        ?: refuse("expected one native header picture tap, found " + nativeTaps.size)
    // Bloks Pages launch stories directly. The preloader shares the click's signature and
    // controller tag, but only the click calls the helper that checks for a missing bucket.
    val controller = classDefByStrings("timeline_story_bucket_id_is_null", StringComparisonType.EQUALS).singleOrNull()
        ?: refuse("expected one timeline story controller")
    val launchBucket = controller.methods.singleOrNull { holdsString(it, "timeline_story_bucket_id_is_null") }
        ?: refuse("expected one timeline story bucket check")
    val timeline = controller.methods.singleOrNull { method ->
        val params = method.parameterTypes.map(CharSequence::toString)
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" && params.size == 6 &&
            params[0] == "Landroid/content/Context;" && params[1] == "Lcom/facebook/auth/usersession/FbUserSession;" &&
            params[2].startsWith("L") && params.drop(3).all { it == PICTURE_STRING } &&
            holdsString(method, "TimelineStoriesController") && method.implementation!!.registerCount > 7 &&
            method.implementation!!.instructions.any { instruction ->
                instruction.opcode == Opcode.INVOKE_STATIC_RANGE &&
                    (instruction as ReferenceInstruction).reference == launchBucket
            }
    } ?: refuse("expected one timeline story click")
    // The Bloks image isn't clickable. Its gesture listener handles both actions on the same node.
    val listener = classDefByStrings("BloksFoaExtensionsGestureListener", StringComparisonType.EQUALS)
        .singleOrNull { it.superclass == "Landroid/view/GestureDetector\$SimpleOnGestureListener;" }
        ?: refuse("expected one Bloks gesture listener")
    val singleTaps = listener.methods.filter { it.name == "onSingleTapUp" || it.name == "onSingleTapConfirmed" }
    val dispatch = listener.methods.singleOrNull { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
            method.parameterTypes.map(CharSequence::toString) == listOf(MOTION_EVENT, listener.type) &&
            method.implementation!!.registerCount in 3..16 && singleTaps.size == 2 && singleTaps.all { caller ->
                caller.implementation!!.instructions.any { callsLaunch(it, method) }
            }
    } ?: refuse("expected one shared Bloks tap dispatch")
    val longPress = listener.methods.single { it.name == "onLongPress" }.implementation!!.instructions.toList()
    // Read both callbacks through the listener's own lookup, just as its onLongPress does.
    val lookups = longPress.indices.mapNotNull { i ->
        val id = (longPress[i] as? NarrowLiteralInstruction)?.narrowLiteral ?: return@mapNotNull null
        val call = longPress.getOrNull(i + 1) as? FiveRegisterInstruction ?: return@mapNotNull null
        val getter = (call as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        if (call.opcode != Opcode.INVOKE_VIRTUAL || getter.definingClass != listener.type ||
            getter.parameterTypes.map(CharSequence::toString) != listOf("I") || !getter.returnType.startsWith("L") ||
            call.registerD != (longPress[i] as OneRegisterInstruction).registerA
        ) return@mapNotNull null
        id to getter
    }
    if (lookups.map { it.first } != listOf(35, 61) || lookups[0].second != lookups[1].second) {
        refuse("expected both Bloks long press actions")
    }
    val getter = lookups.first().second
    val lookup = "${listener.type}->${getter.name}(I)${getter.returnType}"
    val extension = mutableClassDefBy(STORY_PICTURE_PROMPT)
    for (hook in listOf(PICTURE_RING, PICTURE_OPENED, HEADER_PROMPT, TIMELINE_PROMPT, BLOKS_TAP, TAP_ENABLED, TAP_FINISHED)) {
        extension.methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook &&
                AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags)
        } ?: refuse("$STORY_PICTURE_PROMPT has no public static $hook")
    }
    // Resolve long press callbacks inside the timeline guard. The lookup can throw and fills a
    // per-listener cache, so it must never run as a side effect of unrelated Bloks gestures.
    if (!AccessFlags.PUBLIC.isSet(listener.accessFlags) || listener.methods.none {
            it.name == getter.name && it.parameterTypes == getter.parameterTypes &&
                it.returnType == getter.returnType && AccessFlags.PUBLIC.isSet(it.accessFlags)
        }
    ) refuse("inaccessible Bloks action lookup")
    val action = extension.methods.singleOrNull {
        it.name == "menuAction" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/view/GestureDetector\$OnGestureListener;", "I") &&
            it.returnType == "Ljava/lang/Object;"
    } ?: refuse("missing Bloks action stub")
    action.addInstructions(
        0,
        """
            check-cast p0, ${listener.type}
            invoke-virtual { p0, p1 }, $lookup
            move-result-object p0
            return-object p0
        """,
    )
    val mutable = mutableClassDefBy(tap.method.definingClass).findMutableMethodOf(tap.method)
    check(mutable.getInstruction<Instruction>(tap.seenCompare).opcode == Opcode.IF_EQ)

    // The stories open past the compare, so that hook goes in first and the compare's index holds.
    mutable.addInstructionsAtControlFlowLabel(tap.open, "invoke-static { v${tap.owner} }, $PICTURE_OPENED")
    mutable.addInstructions(
        tap.seenCompare,
        """
            invoke-static { v${tap.owner}, v${tap.ring}, v${tap.seen} }, $PICTURE_RING
            move-result-object v${tap.ring}
            check-cast v${tap.ring}, ${tap.ringType}
        """,
    )

    // Reuse the seen bit's register before the stock bucket read, which restores the id on fallthrough.
    val click = mutableClassDefBy(native.method.definingClass).findMutableMethodOf(native.method)
    val read = click.getInstruction<TwoRegisterInstruction>(native.bucketRead)
    val bucket = (read as ReferenceInstruction).reference as FieldReference
    val id = "v${read.registerA}"
    click.addInstructions(
        native.bucketRead,
        """
            iget-object $id, v${read.registerB}, ${bucket.definingClass}->${bucket.name}:${bucket.type}
            invoke-static { $id }, $HEADER_PROMPT
            move-result $id
            if-nez $id, :picture
        """.trimIndent(),
        ExternalLabel("picture", click.getInstruction(native.prompt)),
    )

    // Restrict the event to this short tap. Branches to either return must run cleanup too.
    val shortTap = mutableClassDefBy(listener.type).findMutableMethodOf(dispatch)
    val body = shortTap.implementation!!
    if (body.tryBlocks.isNotEmpty()) refuse("unexpected handler on the Bloks tap")
    val code = body.instructions.toList()
    for (at in code.indices.reversed()) {
        if (code[at].opcode == Opcode.RETURN) {
            shortTap.addInstructionsAtControlFlowLabel(at, "invoke-static {}, $TAP_FINISHED")
        }
    }
    shortTap.addInstructions(
        0,
        """
            invoke-static {}, $TAP_FINISHED
            invoke-static {}, $TAP_ENABLED
            move-result v0
            if-eqz v0, :stock
            invoke-static { p1, p0 }, $BLOKS_TAP
        """,
        ExternalLabel("stock", shortTap.getInstruction(0)),
    )

    // Facebook can catch a failed action above the dispatcher. Never reuse its event or listener.
    val capture = body.instructions.indexOfFirst {
        val ref = (it as? ReferenceInstruction)?.reference as? MethodReference ?: return@indexOfFirst false
        ref.definingClass == STORY_PICTURE_PROMPT && ref.name == "tapped"
    }
    if (capture < 0) refuse("missing Bloks tap capture")
    val handler = body.instructions.size
    shortTap.addInstructions(
        handler,
        """
            move-exception v0
            invoke-static {}, $TAP_FINISHED
            throw v0
        """,
    )
    body.addCatch(body.newLabelForIndex(capture), body.newLabelForIndex(handler), body.newLabelForIndex(handler))

    // Keep the original click intact unless the extension actually showed a menu.
    val storyClick = mutableClassDefBy(controller.type).findMutableMethodOf(timeline)
    storyClick.addInstructions(
        0,
        """
            invoke-static/range { p4 .. p5 }, $TIMELINE_PROMPT
            move-result v0
            if-eqz v0, :stock
            return-void
        """,
        ExternalLabel("stock", storyClick.getInstruction(0)),
    )
}
