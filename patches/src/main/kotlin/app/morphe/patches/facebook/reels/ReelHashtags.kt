/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.posttext.findCaptionBuild
import app.morphe.patches.facebook.feed.posttext.firstArgument
import app.morphe.patches.facebook.feed.posttext.writes
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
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
