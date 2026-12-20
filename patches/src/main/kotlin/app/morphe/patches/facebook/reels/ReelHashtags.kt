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
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.feed.posttext.CAPTION_COMPONENT
import app.morphe.patches.facebook.feed.posttext.CAPTION_DESCRIPTION
import app.morphe.patches.facebook.feed.posttext.CAPTION_ROLE
import app.morphe.patches.facebook.feed.posttext.findCaptionBuild
import app.morphe.patches.facebook.feed.posttext.firstArgument
import app.morphe.patches.facebook.feed.posttext.loadsString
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
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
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

/*
 * The other way a reel's caption gets built (#594, read from 588, 2026-12-04, arm64; armeabi-v7a and 589
 * the same). Behind a MobileConfig check the Reels footer (`LX/09Og;->A10`) calls a sibling of the
 * caption builder instead (`LX/09GM;->A01`), which hands the caption straight to a text component of
 * another kind and wraps it with its label for the large text viewer (`new LX/0bJM(label, caption)`).
 * It takes the caption (`p5`) and the label (`p7`) where the builder does, so the hashtags stayed in
 * every caption built that way. Both go through the extension first thing, back into their own
 * registers; 589 reuses the caption's register for an int further on, after its last read.
 */

/** The other method building a reel's caption, with the registers it takes the caption ([text]) and its [label] in. */
internal class OtherCaptionBuild(val method: Method, val text: Int, val label: Int)

private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

/** The register each of [method]'s declared parameters arrives in, after `this` on an instance method. */
private fun argumentRegisters(method: Method): List<Int> {
    val sizes = method.parameterTypes.map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
    var register = method.implementation!!.registerCount - sizes.sum()
    return sizes.map { size -> register.also { register += size } }
}

/**
 * Which of [method]'s parameters v[register] holds right before instruction [at]: the parameter's own
 * register, or a move-object copy of it made in the straight run of code just before [at] (no
 * instruction in [landings], the ones a branch lands on, after it), with no write to the parameter's
 * register on the way down from the top. Null for anything else.
 */
private fun heldParameter(method: Method, code: List<Instruction>, landings: Set<Int>, at: Int, register: Int): Int? {
    val registers = argumentRegisters(method)
    val write = (at - 1 downTo 0).firstOrNull { writes(code[it], register) }
    val source = when {
        write == null -> register
        code[write].opcode in OBJECT_MOVES && (write + 1..at).none { it in landings } ->
            (code[write] as TwoRegisterInstruction).registerB
        else -> return null
    }
    val parameter = registers.indexOf(source).takeIf { it >= 0 } ?: return null
    if ((0 until (write ?: at)).any { writes(code[it], source) }) return null
    return parameter
}

/** The instructions of [method] a branch or a catch lands on. */
private fun branchLandings(method: Method): Set<Int> {
    val flow = ControlFlow.of(method)
    return flow.instructions.indices.filter { at ->
        flow.normal.indices.any { from -> from != at - 1 && at in flow.normal[from] } || flow.exceptional.any { at in it }
    }.toSet()
}

/**
 * Finds the other method building a reel's caption: a static sibling of the caption builder
 * ([findCaptionBuild]) that loads its [CAPTION_ROLE] and [CAPTION_DESCRIPTION] but not its
 * [CAPTION_COMPONENT], and makes one object from two of its CharSequence parameters, the label and
 * then the caption. Up to 589 the builder takes them in the same places; 590's sibling takes each one
 * place earlier (read 2026-12-13), so the places are read off the sibling's own wrap.
 */
internal fun BytecodePatchContext.findOtherCaptionBuild(): OtherCaptionBuild {
    val builder = findCaptionBuild().builder
    val host = builder.definingClass
    val builderTypes = builder.parameterTypes.map { it.toString() }
    val found = classDefByOrNull(host)!!.methods.mapNotNull { method ->
        val types = method.parameterTypes.map { it.toString() }
        if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.implementation == null ||
            (method.name == builder.name && types == builderTypes) || types.firstOrNull() != host ||
            !loadsString(method, CAPTION_ROLE) || !loadsString(method, CAPTION_DESCRIPTION) || loadsString(method, CAPTION_COMPONENT)
        ) {
            return@mapNotNull null
        }
        val code = method.implementation!!.instructions.toList()
        val landings = branchLandings(method)
        val wraps = code.indices.mapNotNull { at ->
            val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
            if (code[at].opcode != Opcode.INVOKE_DIRECT || call == null || call.name != "<init>" ||
                call.parameterTypes.map { it.toString() } != listOf(CHAR_SEQUENCE, CHAR_SEQUENCE)
            ) {
                return@mapNotNull null
            }
            val arguments = (code[at] as FiveRegisterInstruction).let { listOf(it.registerD, it.registerE) }
            val held = arguments.map { heldParameter(method, code, landings, at, it) }
            val label = held[0] ?: return@mapNotNull null
            val text = held[1] ?: return@mapNotNull null
            if (label == text || types[label] != CHAR_SEQUENCE || types[text] != CHAR_SEQUENCE) return@mapNotNull null
            label to text
        }.distinct()
        val (label, text) = wraps.singleOrNull() ?: return@mapNotNull null
        val registers = argumentRegisters(method)
        OtherCaptionBuild(method, registers[text], registers[label])
    }
    return found.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one other method in $host building a reel caption from its label and text, found ${found.size}",
    )
}

/**
 * First thing in the other method building a reel's caption ([findOtherCaptionBuild]), the caption
 * goes through [CAPTION_TEXT] and its label through [CAPTION_LABEL], each back into its own register.
 */
internal fun BytecodePatchContext.hideOtherCaptionHashtags() {
    val other = findOtherCaptionBuild()
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    for (hook in listOf(CAPTION_TEXT, CAPTION_LABEL)) {
        if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook }) {
            throw PatchException("$PATCH: the extension has no $hook")
        }
    }
    val method = mutableClassDefBy(other.method.definingClass).findMutableMethodOf(other.method)
    val flow = ControlFlow.of(method)
    if (flow.normal.any { 0 in it } || flow.exceptional.any { 0 in it }) {
        throw PatchException("$PATCH: something in ${method.definingClass}->${method.name} branches back to its start")
    }
    method.addInstructions(
        0,
        """
            invoke-static/range { v${other.text} .. v${other.text} }, $CAPTION_TEXT
            move-result-object v${other.text}
            invoke-static/range { v${other.label} .. v${other.label} }, $CAPTION_LABEL
            move-result-object v${other.label}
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
    askAtPuts(render, writes.map { it to CAPTION_LABEL }, "the caption row's label")
}

/**
 * Each put in [puts], an index and the extension call it goes through, puts the extension's answer
 * instead: the put becomes the call on the value, so a branch onto the put lands on the call, and the
 * answer goes to a register nothing reads from there on, then into the same field of the same object.
 */
private fun askAtPuts(method: MutableMethod, puts: List<Pair<Int, String>>, what: String) {
    val liveness = RegisterLiveness.of(method)
    val registers = method.implementation!!.registerCount
    // From the bottom up, so the indices above still hold.
    puts.sortedByDescending { it.first }.forEach { (at, hook) ->
        val write = method.getInstruction<TwoRegisterInstruction>(at)
        val field = (write as ReferenceInstruction).reference as FieldReference
        val value = write.registerA
        val owner = write.registerB
        // The put names its registers in four bits, so the answer's register has to fit there too.
        val answer = (0 until minOf(registers, 16)).firstOrNull { it != value && it != owner && it !in liveness.liveInto(at) }
            ?: throw PatchException("$PATCH: no free register for $what in ${method.definingClass}")
        method.replaceInstruction(at, "invoke-static/range { v$value .. v$value }, $hook")
        method.addInstructions(
            at + 1,
            """
                move-result-object v$answer
                iput-object v$answer, v$owner, ${field.definingClass}->${field.name}:${field.type}
            """,
        )
    }
}

/*
 * The open description some reels show instead of their caption (#594, read from 588, 2026-11-30, arm64):
 * a reel whose story asks for it opens its caption into a description component of its own
 * (`LX/0RLO;`, made by `LX/0RCi;` from the description's render, `LX/0S3x;->A00`), which never calls
 * the caption builder [hideCaptionHashtags] hooks. Its render, the method naming
 * [OPEN_DESCRIPTION], puts the caption with the reel's title above it into the same kind of text
 * builder's text field (`LX/0458;->A0A`), and behind a server switch a second version over it, then
 * labels its row with the caption for screen readers (`LX/03Fo;->A09`).
 */
internal const val OPEN_DESCRIPTION = "FbShortsCaptionAndBrowseExpandedDescriptionComponentSpec"

/** Where [method] puts a text into a caption builder's text field, [text]. */
internal fun textPuts(method: Method, text: FieldReference): List<Int> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.filter { at ->
        val field = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
        code[at].opcode == Opcode.IPUT_OBJECT && field != null &&
            field.definingClass == text.definingClass && field.name == text.name && field.type == text.type
    }
}

/**
 * A reel's open description ([OPEN_DESCRIPTION]) hands each text it puts into its text builder to
 * [CAPTION_TEXT] and its row's label to [CAPTION_LABEL] on the way in.
 */
internal fun BytecodePatchContext.hideDescriptionHashtags() {
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    for (hook in listOf(CAPTION_TEXT, CAPTION_LABEL)) {
        if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook }) {
            throw PatchException("$PATCH: the extension has no $hook")
        }
    }
    val text = try {
        findCaptionBuild().text
    } catch (exception: PatchException) {
        throw PatchException("$PATCH: ${exception.message?.substringAfter(": ")}")
    }
    val renders = methodsNaming(OPEN_DESCRIPTION) { textPuts(it, text).isNotEmpty() }
    val found = renders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one render of a reel's open description putting its text into a text builder, found ${renders.size}",
    )
    val render = mutableClassDefBy(found.definingClass).findMutableMethodOf(found)
    val puts = textPuts(render, text).map { it to CAPTION_TEXT } + labelWrites(render) { classDefByOrNull(it) }.map { it to CAPTION_LABEL }
    askAtPuts(render, puts, "a reel's open description")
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
