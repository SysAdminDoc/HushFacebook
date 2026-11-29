/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.feed.posttext.findCaptionBuild
import app.morphe.patches.facebook.feed.posttext.firstArgument
import app.morphe.patches.facebook.feed.posttext.writes
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * The hashtags in a reel's caption (#594). Read from 588, 2026-11-25, arm64; the obfuscated names here
 * are for reviewers, the code never writes one down.
 *
 * - A reel's caption, collapsed or open, is built in one static method (LX/09GM;->A02), the one the
 *   dark box behind an open caption hooks too (#419, ShowFullPostTextPatch.kt's findCaptionBuild).
 *   It makes a Litho text builder (LX/0458;), puts the caption into its CharSequence field (A0A)
 *   right after, then sets the line limit and builds it.
 * - So one helper right after that put hands the caption to the extension and puts back what it
 *   answers. The box's helper reads the field at the build, later, so a caption left with nothing
 *   gets no box either.
 * - The same method takes the caption a second time as its label (588 `p7`, 2026-11-29): the full
 *   caption Facebook wraps the text in for screen readers and the large text viewer (`LX/08gE;`),
 *   read once with toString. TalkBack read the tags from there. The label goes through the extension
 *   first thing, back into its own register, which nothing in the method sets again.
 */

internal const val CAPTION_TEXT = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->captionText(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;"

internal const val CAPTION_LABEL = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->captionLabel(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;"

private const val CHAR_SEQUENCE = "Ljava/lang/CharSequence;"

/** Where the method building a reel caption's text reads the caption's label: at [index], from v[register]. */
internal class LabelRead(val index: Int, val register: Int)

/**
 * Finds where [builder] reads the caption's label: the one CharSequence parameter it reads as a
 * string. Its register has to hold that parameter all the way, so nothing in [builder] may set it.
 */
internal fun captionLabelRead(builder: Method): LabelRead {
    val where = "${builder.definingClass}->${builder.name}"
    val implementation = builder.implementation ?: throw PatchException("$PATCH: $where has no code")
    val code = implementation.instructions.toList()
    val wide = setOf("J", "D")
    // The declared parameters sit in the last registers, after `this` on an instance method.
    var register = implementation.registerCount - builder.parameterTypes.sumOf { if (it.toString() in wide) 2 else 1 }
    val charSequences = mutableSetOf<Int>()
    for (type in builder.parameterTypes) {
        if (type.toString() == CHAR_SEQUENCE) charSequences += register
        register += if (type.toString() in wide) 2 else 1
    }
    val reads = code.indices.filter { index ->
        val instruction = code[index]
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        instruction.opcode in TO_STRING_CALLS && reference != null && reference.name == "toString" &&
            reference.parameterTypes.isEmpty() && reference.returnType == "Ljava/lang/String;" &&
            firstArgument(instruction) in charSequences
    }
    val read = reads.singleOrNull()
        ?: throw PatchException("$PATCH: expected $where to read one caption parameter as its label, found ${reads.size}")
    val label = firstArgument(code[read])!!
    if (code.any { writes(it, label) }) throw PatchException("$PATCH: $where sets its label's register v$label again")
    return LabelRead(read, label)
}

private val TO_STRING_CALLS = setOf(
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE,
)

/** The helper the hashtag hook adds to the class of the method that builds a reel caption's text. */
internal const val HASHTAGS_HELPER = "hushfacebookCaptionHashtags"

private const val PATCH = "Clean up Reels"

/**
 * Right after the caption's builder gets the caption, a helper on the builder method's class reads
 * the builder's text field, asks [CAPTION_TEXT] for the caption to build and puts that back. The
 * call goes in after the put, so a jump that skips the put skips the call too, and it only reads
 * the builder's register, which holds the builder from its making to its build. First thing in the
 * method, the caption's label ([captionLabelRead]) goes through [CAPTION_LABEL] the same way.
 */
internal fun BytecodePatchContext.hideCaptionHashtags() {
    val caption = try {
        findCaptionBuild()
    } catch (exception: PatchException) {
        throw PatchException("$PATCH: ${exception.message?.substringAfter(": ")}")
    }
    val host = caption.builder.definingClass
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    for (hook in listOf(CAPTION_TEXT, CAPTION_LABEL)) {
        if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook }) {
            throw PatchException("$PATCH: the extension has no $hook")
        }
    }
    val label = captionLabelRead(caption.builder)
    if (classDefByOrNull(host)!!.methods.any { it.name == HASHTAGS_HELPER }) {
        throw PatchException("$PATCH: $host already has $HASHTAGS_HELPER")
    }
    val text = "${caption.text.definingClass}->${caption.text.name}:${caption.text.type}"
    val helper = ImmutableMethod(
        host,
        HASHTAGS_HELPER,
        listOf(ImmutableMethodParameter(caption.builderType, null, null)),
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(2),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                iget-object v0, p0, $text
                invoke-static { v0 }, $CAPTION_TEXT
                move-result-object v0
                iput-object v0, p0, $text
                return-void
            """,
        )
    }
    val owner = mutableClassDefBy(host)
    owner.methods.add(helper)
    val builder = owner.findMutableMethodOf(caption.builder)
    builder.addInstructions(
        caption.textIndex + 1,
        "invoke-static/range { v${caption.register} .. v${caption.register} }, $host->$HASHTAGS_HELPER(${caption.builderType})V",
    )
    builder.addInstructions(
        0,
        """
            invoke-static/range { v${label.register} .. v${label.register} }, $CAPTION_LABEL
            move-result-object v${label.register}
        """,
    )
}

/** The caption's row labels and the video row's label go through [CAPTION_LABEL] too (#594). */
internal fun BytecodePatchContext.labelReelCaptions() {
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == CAPTION_LABEL }) {
        throw PatchException("$PATCH: the extension has no $CAPTION_LABEL")
    }
    labelCaptionRows()
    labelVideoRow()
}

/*
 * Two more places hand a reel's caption, hashtags and all, to screen readers (#594, read from 588,
 * 2026-11-29, arm64, by a probe on the label setter of Litho's component builder, `LX/03Dk;->A1Y`):
 *
 * - The caption's render ([captionRender]) gives the caption's row a label of its own. It puts the
 *   caption into the row builder's label field, the one its bridge setter for a CharSequence writes
 *   (`LX/03Fo;->A09`, set by `A1c`), at each of the row's two builds.
 * - The video row Facebook draws a reel's page with (the render naming [VIDEO_ROW], `LX/09L9;->A1B`)
 *   labels the whole page with its header's caption (`LX/09No;->A00`), its one read of another
 *   class's CharSequence field.
 *
 * Each goes through [CAPTION_LABEL] on its way, like the caption builder's own label.
 */

/** The name the render of a reel's page, a video row, gives its spec. */
private const val VIDEO_ROW = "WatchFeedRowSpec"

/**
 * Whether [field] is a component builder's label: a field of a class with a one-line bridge setter
 * taking a CharSequence that writes it and returns.
 */
internal fun labelField(field: FieldReference, classOf: (String) -> ClassDef?): Boolean {
    if (field.type != CHAR_SEQUENCE) return false
    val owner = classOf(field.definingClass) ?: return false
    return owner.methods.any { setter ->
        val code = setter.implementation?.instructions?.toList() ?: return@any false
        AccessFlags.BRIDGE.isSet(setter.accessFlags) && AccessFlags.SYNTHETIC.isSet(setter.accessFlags) &&
            setter.returnType == "V" && setter.parameterTypes.map(CharSequence::toString) == listOf(CHAR_SEQUENCE) &&
            code.size == 2 && code[0].opcode == Opcode.IPUT_OBJECT && code[1].opcode == Opcode.RETURN_VOID &&
            ((code[0] as ReferenceInstruction).reference as FieldReference).let {
                it.definingClass == field.definingClass && it.name == field.name && it.type == field.type
            }
    }
}

/** Each place [method] puts a value into a component builder's label field ([labelField]). */
internal fun labelWrites(method: Method, classOf: (String) -> ClassDef?): List<Int> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.indices.filter { at ->
        code[at].opcode == Opcode.IPUT_OBJECT && labelField((code[at] as ReferenceInstruction).reference as FieldReference, classOf)
    }
}

/** The caption's row labels: each goes through [CAPTION_LABEL] into a free register, then into the field. */
private fun BytecodePatchContext.labelCaptionRows() {
    val render = captionRender()
    val writes = labelWrites(render) { classDefByOrNull(it) }
    if (writes.isEmpty()) throw PatchException("$PATCH: ${render.definingClass} gives the caption's row no label")
    val liveness = RegisterLiveness.of(render)
    val registers = render.implementation!!.registerCount
    // From the bottom up, so the indices above still hold.
    writes.sortedDescending().forEach { at ->
        val write = render.getInstruction<TwoRegisterInstruction>(at)
        val field = (write as ReferenceInstruction).reference as FieldReference
        val label = write.registerA
        val builder = write.registerB
        // The put names its registers in four bits, so the label's new register has to fit there too.
        val answer = (0 until minOf(registers, 16)).firstOrNull { it != label && it != builder && it !in liveness.liveInto(at) }
            ?: throw PatchException("$PATCH: no free register for the caption row's label in ${render.definingClass}")
        // The call takes the put's place, so a branch onto the put lands on the call.
        render.replaceInstruction(at, "invoke-static/range { v$label .. v$label }, $CAPTION_LABEL")
        render.addInstructions(
            at + 1,
            """
                move-result-object v$answer
                iput-object v$answer, v$builder, ${field.definingClass}->${field.name}:${field.type}
            """,
        )
    }
}

/** Where [method] reads another class's CharSequence field, the label of the video row a reel's page is. */
internal fun videoRowLabelReads(method: Method): List<Int> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.indices.filter { at ->
        val field = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
        code[at].opcode == Opcode.IGET_OBJECT && field != null && field.type == CHAR_SEQUENCE && field.definingClass != method.definingClass
    }
}

/** The video row's label goes through [CAPTION_LABEL] right after it's read, back into its own register. */
private fun BytecodePatchContext.labelVideoRow() {
    val renders = methodsNaming(VIDEO_ROW) { videoRowLabelReads(it).isNotEmpty() }
    val found = renders.singleOrNull()
        ?: throw PatchException("$PATCH: expected one video row render reading a caption label, found ${renders.size}")
    val read = videoRowLabelReads(found).singleOrNull()
        ?: throw PatchException("$PATCH: expected ${found.definingClass} to read one caption label")
    val render = mutableClassDefBy(found.definingClass).findMutableMethodOf(found)
    val flow = ControlFlow.of(render)
    // A branch onto the instruction after the read would land past the hook.
    if (flow.normal.indices.any { from -> from != read && read + 1 in flow.normal[from] } || flow.exceptional.any { read + 1 in it }) {
        throw PatchException("$PATCH: something in ${render.definingClass} branches onto where its caption label would be handed over")
    }
    val label = render.getInstruction<TwoRegisterInstruction>(read).registerA
    render.addInstructions(
        read + 1,
        """
            invoke-static/range { v$label .. v$label }, $CAPTION_LABEL
            move-result-object v$label
        """,
    )
}
