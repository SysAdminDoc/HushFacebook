/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.util.ControlFlow
import app.morphe.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import app.morphe.patches.facebook.reels.watchhistory.callRegisters

/*
 * Reactions to leave out of previews (#721). Read from 591 arm64 and armv7 and 589 arm64,
 * 2026-12-28; the obfuscated names here are for reviewers, the code never writes one down.
 *
 * Facebook picks the faces of every reaction preview in one class (591 LX/03tO). Its two loops, one
 * over a tree feedback (A01) and one over a GraphQLFeedback (A03), walk the feedback's top reactions,
 * skip those with no count, turn each one's id into Facebook's reaction type (591 LX/02og) through the
 * reactions controller, skip the type that stands for no reaction (a static field of the type, A0G) and
 * add the rest to an ImmutableList. PillsBlingBarView calls the GraphQLFeedback loop and hands the list
 * to its token pile (591 LX/0D1v), a Drawable that makes each type's face (A05) and keeps the faces in
 * its one List; the comment sheet's header uses the same pile. The faces under posts and on comments
 * are FDSInlineReactions' facepile, built from the same lists.
 *
 * - Each loop hands the type it got to a helper added to the type's class, which asks the extension
 *   with the type's id and answers the no-reaction type for one left out, so the loop skips it the
 *   way it skips that one: later faces close up and fill the room.
 * - Each loop's list passes a helper added to the loop's class before it's returned. When leaving out
 *   emptied it, the extension hands back the first reaction left out and the helper returns a list of
 *   that one, so the row keeps its room, its count and its tap.
 * - The face getter tags each face with its reaction's id, and the token pile's draw, like the
 *   facepile's (ReactionPreview.kt), returns before painting when every face it holds is left out.
 */

internal const val LEFT_OUT_EXTENSION = "Lapp/morphe/extension/facebook/feed/ReactionsLeftOut;"
internal const val LEFT_OUT_ASK = "$LEFT_OUT_EXTENSION->leaveOut(Ljava/lang/Object;Ljava/lang/String;)Z"
internal const val LEFT_OUT_FALLBACK = "$LEFT_OUT_EXTENSION->fallback(Ljava/util/List;)Ljava/lang/Object;"
internal const val LEFT_OUT_TAG = "$LEFT_OUT_EXTENSION->face(Landroid/graphics/drawable/Drawable;Ljava/lang/String;)V"
internal const val LEFT_OUT_PASS = "$LEFT_OUT_EXTENSION->passStarts()V"
internal const val LEFT_OUT_BLANK = "$LEFT_OUT_EXTENSION->blankPile(Landroid/graphics/drawable/Drawable;)Z"

/** The helpers added to the reaction type's class and to the loops' class. */
internal const val LEFT_OUT_FACE = "hushPreviewFace"
internal const val LEFT_OUT_TAG_FACE = "hushTagFace"
internal const val LEFT_OUT_LIST = "hushPreviewList"

internal const val LEFT_OUT_IMMUTABLE_LIST = "Lcom/google/common/collect/ImmutableList;"
internal const val LEFT_OUT_BUILDER = "Lcom/google/common/collect/ImmutableList\$Builder;"
private const val GRAPHQL_FEEDBACK = "Lcom/facebook/graphql/model/GraphQLFeedback;"
private const val LIST = "Ljava/util/List;"
private const val STRING = "Ljava/lang/String;"

/** "reaction_count".hashCode(), the key each loop reads a top reaction's count with. */
internal const val LEFT_OUT_COUNT_KEY = 0x1be28b79

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/** One loop over top reactions: [mapped] is the index of the move-result that takes the reaction type into [register]. */
internal class TopReactionLoop(
    val method: Method,
    val mapped: Int,
    val register: Int,
    val none: FieldReference,
    val builder: MethodReference,
    val add: MethodReference,
    val build: MethodReference,
    val returns: List<Int>,
)

/** What the hooks go on, as [findLeftOutSites] reads it. */
internal class LeftOutSites(
    val picker: String,
    val loops: List<TopReactionLoop>,
    val reaction: String,
    val none: FieldReference,
    val id: FieldReference,
    val face: MethodReference,
    val pile: String,
    val builder: MethodReference,
    val add: MethodReference,
    val build: MethodReference,
)

private fun Instruction.methodReference(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.fieldReference(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun Instruction.isInvoke(): Boolean = opcode in INVOKES

private val INVOKES = setOf(
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE,
    Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE,
    Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE,
)

private fun MethodReference.parameterList(): List<String> = parameterTypes.map(CharSequence::toString)

private fun Method.sameAs(reference: MethodReference): Boolean =
    name == reference.name && returnType == reference.returnType &&
        parameterTypes.map(CharSequence::toString) == reference.parameterList()

/**
 * The bar's hand-off at [index] of [code]: a call that turns a GraphQLFeedback into an ImmutableList,
 * its answer's move-result, and a `(List)V` call handed that answer. The pair of calls, or null.
 */
internal fun pickerHandOff(code: List<Instruction>, index: Int): Pair<MethodReference, MethodReference>? {
    val pick = code[index].methodReference()?.takeIf {
        code[index].isInvoke() && it.returnType == LEFT_OUT_IMMUTABLE_LIST && GRAPHQL_FEEDBACK in it.parameterList()
    } ?: return null
    val result = code.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        ?: return null
    val hand = code.getOrNull(index + 2) ?: return null
    val setter = hand.methodReference()?.takeIf {
        hand.opcode == Opcode.INVOKE_VIRTUAL && it.returnType == "V" && it.parameterList() == listOf(LIST)
    } ?: return null
    if (hand.callRegisters().getOrNull(1) != result.registerA) return null
    return pick to setter
}

/** Whether only the instruction before [index] reaches it, so code put in front of it runs on every way in. */
private fun onlyFallsInto(flow: ControlFlow, index: Int): Boolean = flow.normal.indices.none { from ->
    from != index - 1 && (index in flow.normal[from] || index in flow.exceptional[from])
}

/** Whether [index] of [method] lies in a try block. */
private fun inTry(method: Method, index: Int): Boolean {
    val implementation = method.implementation ?: return false
    var address = 0
    implementation.instructions.forEachIndexed { at, instruction ->
        if (at == index) {
            return implementation.tryBlocks.any { address >= it.startCodeAddress && address < it.startCodeAddress + it.codeUnitCount }
        }
        address += instruction.codeUnits
    }
    return false
}

/**
 * [method] as a loop over top reactions that turns each into [reaction], or null: it returns an
 * ImmutableList, reads each reaction's count by [LEFT_OUT_COUNT_KEY], takes one call's [reaction] into
 * a register, compares that register with a static [reaction] field (the type for no reaction) and
 * adds it to an ImmutableList builder. Throws when it is such a loop in a shape the hooks can't take.
 */
internal fun topReactionLoop(method: Method, reaction: String): TopReactionLoop? {
    if (method.returnType != LEFT_OUT_IMMUTABLE_LIST) return null
    val code = method.implementation?.instructions?.toList() ?: return null
    if (code.none { (it as? NarrowLiteralInstruction)?.narrowLiteral == LEFT_OUT_COUNT_KEY }) return null
    val mapped = code.indices.filter { at ->
        at > 0 && code[at].opcode == Opcode.MOVE_RESULT_OBJECT && code[at - 1].isInvoke() &&
            code[at - 1].methodReference()?.returnType == reaction
    }
    val at = mapped.singleOrNull() ?: return null
    val register = (code[at] as OneRegisterInstruction).registerA
    val nones = (at + 1 until code.size - 1).mapNotNull { sget ->
        val field = code[sget].fieldReference()?.takeIf {
            code[sget].opcode == Opcode.SGET_OBJECT && it.definingClass == reaction && it.type == reaction
        } ?: return@mapNotNull null
        val compare = code[sget + 1] as? TwoRegisterInstruction ?: return@mapNotNull null
        val held = (code[sget] as OneRegisterInstruction).registerA
        val pair = setOf(compare.registerA, compare.registerB)
        field.takeIf { code[sget + 1].opcode in setOf(Opcode.IF_EQ, Opcode.IF_NE) && pair == setOf(register, held) }
    }
    val none = nones.distinctBy { it.toString() }.singleOrNull() ?: return null
    val adds = code.filter { instruction ->
        instruction.isInvoke() && instruction.methodReference()?.let {
            it.definingClass == LEFT_OUT_BUILDER && it.name == "add" && it.parameterList() == listOf("Ljava/lang/Object;")
        } == true && instruction.callRegisters().getOrNull(1) == register
    }
    val add = adds.mapNotNull { it.methodReference() }.distinctBy { it.toString() }.singleOrNull() ?: return null

    val where = "${method.definingClass}->${method.name}"
    val builders = code.mapNotNull { instruction ->
        instruction.methodReference()?.takeIf {
            instruction.opcode == Opcode.INVOKE_STATIC && it.definingClass == LEFT_OUT_IMMUTABLE_LIST &&
                it.returnType == LEFT_OUT_BUILDER && it.parameterTypes.isEmpty()
        }
    }.distinctBy { it.toString() }
    val builder = builders.singleOrNull() ?: refuse("$where makes its list with ${builders.size} kinds of builder, expected one")
    val builds = code.mapNotNull { instruction ->
        instruction.methodReference()?.takeIf {
            instruction.opcode == Opcode.INVOKE_STATIC && it.returnType == LEFT_OUT_IMMUTABLE_LIST &&
                it.parameterList() == listOf(LEFT_OUT_BUILDER)
        }
    }.distinctBy { it.toString() }
    val build = builds.singleOrNull() ?: refuse("$where builds its list with ${builds.size} calls, expected one")

    val flow = ControlFlow.of(method)
    if (!onlyFallsInto(flow, at + 1)) refuse("$where jumps in right after it takes the reaction type, where the hook goes")
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
    if (returns.isEmpty()) refuse("$where never returns its list")
    if (returns.any { inTry(method, it) }) refuse("$where returns its list inside a try block")
    if (inTry(method, at + 1)) refuse("$where takes the reaction type inside a try block")
    return TopReactionLoop(method, at, register, none, builder, add, build, returns)
}

/**
 * Finds what the hooks go on: the loops through PillsBlingBarView's hand-off to its token pile, the
 * reaction type and its id and face through the pile's list setter. Refuses unless each step finds
 * one and every loop agrees.
 */
internal fun findLeftOutSites(): LeftOutSites {
    val bar = classDefByOrNull(PILLS_BLING_BAR) ?: refuse("$PILLS_BLING_BAR isn't in this build")
    val handOffs = bar.methods.flatMap { method ->
        val code = method.implementation?.instructions?.toList() ?: emptyList()
        code.indices.mapNotNull { pickerHandOff(code, it) }
    }.distinctBy { (pick, set) -> "$pick $set" }
    val (pick, set) = handOffs.singleOrNull()
        ?: refuse("expected one call in ${bar.type} that hands a feedback's top reactions to a list setter, found ${handOffs.size}")

    val pile = classDefByOrNull(set.definingClass) ?: refuse("${set.definingClass} isn't in this build")
    if (pile.superclass != DRAWABLE) refuse("${pile.type}, which ${bar.type} hands the top reactions to, isn't a Drawable")
    val lists = pile.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == LIST }
    if (lists.size != 1) refuse("${pile.type} keeps ${lists.size} lists, expected the one of faces")
    val draws = pile.methods.filter { isDrawMethod(it, "draw") }
    if (draws.size != 1) refuse("${pile.type} has no single draw(Canvas)")
    // skipDrawWhen borrows v0: one local beside this and the Canvas.
    if (draws.single().implementation!!.registerCount < 3) refuse("${pile.type}'s draw has no local register to ask with")
    val setter = pile.methods.firstOrNull { it.sameAs(set) && it.implementation != null }
        ?: refuse("${pile.type} has no ${set.name}(List) body")
    val setterCode = setter.implementation!!.instructions.toList()
    val faces = setterCode.filter { it.opcode == Opcode.INVOKE_VIRTUAL }.mapNotNull { it.methodReference() }
        .filter { it.parameterTypes.isEmpty() && it.returnType == DRAWABLE }.distinctBy { it.toString() }
    val face = faces.singleOrNull() ?: refuse("${pile.type}->${setter.name} makes faces with ${faces.size} calls, expected one")
    val reaction = face.definingClass
    val ids = setterCode.filter { it.opcode == Opcode.IGET_OBJECT }.mapNotNull { it.fieldReference() }
        .filter { it.definingClass == reaction && it.type == STRING }.distinctBy { it.toString() }
    val id = ids.singleOrNull() ?: refuse("${pile.type}->${setter.name} reads ${ids.size} String fields of $reaction, expected its id")

    val picker = classDefByOrNull(pick.definingClass) ?: refuse("${pick.definingClass} isn't in this build")
    val loops = picker.methods.mapNotNull { topReactionLoop(it, reaction) }
    if (loops.none { it.method.sameAs(pick) }) refuse("${picker.type}->${pick.name} isn't a loop over top reactions")
    fun agreed(what: String, of: (TopReactionLoop) -> String) {
        val all = loops.map(of).distinct()
        if (all.size != 1) refuse("${picker.type}'s loops use ${all.size} ${what}s: $all")
    }
    agreed("no-reaction field") { it.none.toString() }
    agreed("builder") { it.builder.toString() }
    agreed("add call") { it.add.toString() }
    agreed("build call") { it.build.toString() }
    val first = loops.first()
    return LeftOutSites(picker.type, loops, reaction, first.none, id, face, pile.type, first.builder, first.add, first.build)
}

/** Adds the two helpers to the reaction type's class and the list helper to the loops' class. */
private fun addLeftOutHelpers(sites: LeftOutSites) {
    val reactionClass = mutableClassDefBy(sites.reaction)
    val pickerClass = mutableClassDefBy(sites.picker)
    for ((target, name) in listOf(reactionClass to LEFT_OUT_FACE, reactionClass to LEFT_OUT_TAG_FACE, pickerClass to LEFT_OUT_LIST)) {
        if (target.methods.any { it.name == name }) refuse("${target.type} already has $name")
    }
    val id = "${sites.id.definingClass}->${sites.id.name}:${sites.id.type}"
    // One local (v0), then the reaction.
    reactionClass.methods.add(
        ImmutableMethod(
            sites.reaction, LEFT_OUT_FACE, listOf(ImmutableMethodParameter(sites.reaction, null, null)), sites.reaction,
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    if-eqz p0, :facebooks_reaction
                    iget-object v0, p0, $id
                    invoke-static { p0, v0 }, $LEFT_OUT_ASK
                    move-result v0
                    if-eqz v0, :facebooks_reaction
                    sget-object p0, ${sites.none}
                    :facebooks_reaction
                    return-object p0
                """,
            )
        },
    )
    // One local (v0), then the face and the reaction.
    reactionClass.methods.add(
        ImmutableMethod(
            sites.reaction, LEFT_OUT_TAG_FACE,
            listOf(ImmutableMethodParameter(DRAWABLE, null, null), ImmutableMethodParameter(sites.reaction, null, null)), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(3),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    if-eqz p1, :facebooks_face
                    iget-object v0, p1, $id
                    invoke-static { p0, v0 }, $LEFT_OUT_TAG
                    :facebooks_face
                    return-void
                """,
            )
        },
    )
    // Two locals (v0, v1), then the list.
    pickerClass.methods.add(
        ImmutableMethod(
            sites.picker, LEFT_OUT_LIST, listOf(ImmutableMethodParameter(LEFT_OUT_IMMUTABLE_LIST, null, null)),
            LEFT_OUT_IMMUTABLE_LIST, AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            MutableMethodImplementation(3),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static { p0 }, $LEFT_OUT_FALLBACK
                    move-result-object v0
                    if-eqz v0, :facebooks_list
                    invoke-static { }, ${sites.builder}
                    move-result-object v1
                    invoke-virtual { v1, v0 }, ${sites.add}
                    invoke-static { v1 }, ${sites.build}
                    move-result-object p0
                    :facebooks_list
                    return-object p0
                """,
            )
        },
    )
}

/** Hooks one loop: a fresh pass at its start, the ask on each reaction type, the fallback on each list it returns. */
private fun hookLoop(sites: LeftOutSites, loop: TopReactionLoop) {
    val method = mutableClassDefBy(sites.picker).methods.first { it.sameAs(loop.method) }
    val code = method.implementation!!.instructions.toList()
    val edits = mutableListOf<Pair<Int, () -> Unit>>()
    for (index in loop.returns) {
        val list = (code[index] as OneRegisterInstruction).registerA
        edits += index to {
            method.addInstructionsAtControlFlowLabel(
                index,
                """
                    invoke-static/range { v$list .. v$list }, ${sites.picker}->$LEFT_OUT_LIST($LEFT_OUT_IMMUTABLE_LIST)$LEFT_OUT_IMMUTABLE_LIST
                    move-result-object v$list
                """,
            )
        }
    }
    val reaction = loop.register
    edits += loop.mapped + 1 to {
        method.addInstructions(
            loop.mapped + 1,
            """
                invoke-static/range { v$reaction .. v$reaction }, ${sites.reaction}->$LEFT_OUT_FACE(${sites.reaction})${sites.reaction}
                move-result-object v$reaction
            """,
        )
    }
    edits += 0 to { method.addInstructions(0, "invoke-static { }, $LEFT_OUT_PASS") }
    // Later sites first, so the earlier ones stay where they were found. An early return can come
    // before the reaction type's site.
    edits.sortedByDescending { it.first }.forEach { it.second() }
}

/** Where the face getter returns: each return's index and the face's register, and the register holding `this`. */
internal class FaceReturns(val returns: List<Pair<Int, Int>>, val self: Int)

/**
 * The face getter's returns, where the tag goes. The tag reads `this` at each return, so it refuses
 * when the getter writes over `this`, or keeps the face or `this` above v15.
 */
internal fun faceReturns(reaction: ClassDef, face: MethodReference): FaceReturns {
    val getter = reaction.methods.firstOrNull {
        it.sameAs(face) && !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null
    } ?: refuse("${reaction.type} has no ${face.name}() body")
    val implementation = getter.implementation!!
    val self = implementation.registerCount - 1
    val where = "${reaction.type}->${getter.name}"
    if (self > 15) refuse("$where keeps this in v$self, past what the tag call can name")
    val writesSelf = implementation.instructions.any { instruction ->
        val written = (instruction as? OneRegisterInstruction)?.registerA ?: return@any false
        instruction.opcode.setsRegister() &&
            (written == self || (instruction.opcode.setsWideRegister() && written + 1 == self))
    }
    if (writesSelf) refuse("$where writes over this")
    val returns = implementation.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index to (it.value as OneRegisterInstruction).registerA }
    if (returns.isEmpty()) refuse("$where never returns a face")
    for ((index, register) in returns) {
        if (register > 15) refuse("$where returns its face from v$register, past what the tag call can name")
        if (inTry(getter, index)) refuse("$where returns its face inside a try block")
    }
    return FaceReturns(returns, self)
}

/** Has the face getter tag each face it returns with its reaction's id, at [at]. */
private fun tagFaces(sites: LeftOutSites, at: FaceReturns) {
    val getter = mutableClassDefBy(sites.reaction).methods.first {
        it.sameAs(sites.face) && !AccessFlags.STATIC.isSet(it.accessFlags)
    }
    for ((index, register) in at.returns.sortedByDescending { it.first }) {
        getter.addInstructionsAtControlFlowLabel(
            index,
            "invoke-static { v$register, v${at.self} }, ${sites.reaction}->$LEFT_OUT_TAG_FACE($DRAWABLE${sites.reaction})V",
        )
    }
}

/**
 * Leaves the reactions the extension names out of every reaction preview (#721). Refuses unless
 * [findLeftOutSites] and [faceReturns] find each piece; nothing is changed until they have.
 */
internal fun leaveOutReactions() {
    val sites = findLeftOutSites()
    val reaction = classDefByOrNull(sites.reaction) ?: refuse("${sites.reaction} isn't in this build")
    val faces = faceReturns(reaction, sites.face)
    for ((target, name) in listOf(sites.reaction to LEFT_OUT_FACE, sites.reaction to LEFT_OUT_TAG_FACE, sites.picker to LEFT_OUT_LIST)) {
        if (classDefByOrNull(target)?.methods?.any { it.name == name } == true) refuse("$target already has $name")
    }
    addLeftOutHelpers(sites)
    for (loop in sites.loops) hookLoop(sites, loop)
    tagFaces(sites, faces)
    mutableClassDefBy(sites.pile).methods.single { isDrawMethod(it, "draw") }
        .skipDrawWhen("invoke-static { p0 }, $LEFT_OUT_BLANK")
}
