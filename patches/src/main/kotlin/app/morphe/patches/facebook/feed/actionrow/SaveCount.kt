/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.actionrow

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.posttext.loadsString
import app.morphe.patches.facebook.feed.posttext.methodsWithString
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.readsAfter
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22x
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * The Save button's count (#721). Read from 591 arm64 and armv7, 2026-12-26; the obfuscated names here
 * are for reviewers, the code never writes one down.
 * - The row with the counts inside its buttons asks one static method for each button's count text
 *   (591 LX/03rM;->A09(item, component, context, Z)): it reads the item's name (item.A08.A00, the
 *   "Like", "Comment" or "Share" the row's builder tags each item with), switches on its hashCode,
 *   and answers the count builder's text for those three. Any other name, the row's "Save" included,
 *   gets null, so Save never shows a number. Before the switch it returns null for an item with no
 *   label text, which is left as it is: the question goes in where the name is read, after that check.
 * - What it answers is the button's text: the count builder writes "12 likes" or "3 comments" from
 *   Facebook's plurals, and the row falls back to the word when the counts don't fit. Facebook has no
 *   "saves" plural, so the extension writes "12 saves" from its own tables.
 * - Facebook does keep one: the kept SaveButtonFeedUFIFooterItemPlugin has a static method from the
 *   footer item's props to an Integer (A00(LX/04fe;)), which casts them, reads the post's props from
 *   them (LX/03r8;->A07:LX/02ul;) and reads the count off the post's feedback, null when Facebook
 *   sent none. Facebook calls it only to log an impression. The count picker's component holds the
 *   same post props (LX/03rM;->A07:LX/02ul;).
 * - So the plugin gets a copy of that method that starts from the post's props, and the picker asks
 *   the extension, as it reads the item's name, whether this item is Save with the switch on; when it
 *   is, the copy's count goes to the extension, whose text is the answer, and anything else runs
 *   Facebook's code.
 * - 589's plugin has no such method (it names only its click helpers), so 589 has no Save count.
 */

/** The Save button's plugin. Its class name is kept, since Facebook's plugin registry names it by its Java path. */
internal const val SAVE_BUTTON_PLUGIN =
    "Lcom/facebook/feedback/feedufi/plugins/footeritem/savebutton/SaveButtonFeedUFIFooterItemPlugin;"

/** The plugin's copy of its count reader that starts from the post's props. */
internal const val SAVE_COUNT_HELPER = "hushfacebookSaveCount"

/** The names the count picker answers, the strings that find it. */
internal val COUNTED_ITEMS = listOf("Like", "Comment", "Share")

private const val INTEGER = "Ljava/lang/Integer;"
private const val STRING_TYPE = "Ljava/lang/String;"
private const val HASH_CODE = "$STRING_TYPE->hashCode()I"
internal const val COUNTS_SAVES = "$POST_SAVE_BUTTON->countsSaves($STRING_TYPE)Z"
internal const val SAVE_COUNT_TEXT = "$POST_SAVE_BUTTON->saveCountText($INTEGER)$STRING_TYPE"

/**
 * What the Save count needs: the [picker], the [index] of its first read toward the item's name and
 * the register that read writes ([scratch], free there), the registers of its [item] and [component]
 * parameters, the two reads from the item to its name ([itemTag], [tagName]), the component's
 * [props], and the plugin's [count] reader with the register its cast props go into ([propsRegister]).
 */
internal class SaveCount(
    val picker: Method,
    val index: Int,
    val scratch: Int,
    val item: Int,
    val component: Int,
    val itemTag: FieldReference,
    val tagName: FieldReference,
    val props: FieldReference,
    val count: Method,
    val propsRegister: Int,
)

/**
 * Finds the Save count, or null when the build has none: a Save plugin with no static method from
 * one parameter to an Integer (589). Refuses when the pieces are there but don't fit together.
 */
internal fun findSaveCount(): SaveCount? {
    val plugin = classDefByOrNull(SAVE_BUTTON_PLUGIN) ?: refuse("$SAVE_BUTTON_PLUGIN isn't in this build")
    val counts = plugin.methods.filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == INTEGER && it.parameterTypes.size == 1
    }
    if (counts.isEmpty()) return null
    val count = counts.singleOrNull() ?: refuse("expected one count reader on $SAVE_BUTTON_PLUGIN, found ${counts.size}")
    val where = "$SAVE_BUTTON_PLUGIN->${count.name}"
    val code = count.implementation?.instructions?.toList() ?: refuse("$where has no body")
    val parameter = count.implementation!!.registerCount - 1
    // It casts its parameter, then reads the post's props out of it, and never reads the parameter again.
    val cast = code.getOrNull(0)
    val read = code.getOrNull(1)
    if (cast?.opcode != Opcode.CHECK_CAST || (cast as OneRegisterInstruction).registerA != parameter) {
        refuse("$where doesn't start by casting its parameter")
    }
    val castType = ((cast as ReferenceInstruction).reference as TypeReference).type
    if (read?.opcode != Opcode.IGET_OBJECT || (read as TwoRegisterInstruction).registerB != parameter) {
        refuse("$where doesn't read the post's props right after its cast")
    }
    val propsRead = (read as ReferenceInstruction).reference as FieldReference
    if (propsRead.definingClass != castType) refuse("$where reads its props from ${propsRead.definingClass}, not its cast")
    val propsRegister = read.registerA
    if (propsRegister == parameter || count.readsAfter(1, parameter).isNotEmpty()) refuse("$where reads its parameter again")

    val picker = findCountPicker()
    val at = "${picker.definingClass}->${picker.name}"
    val pickerCode = picker.implementation!!.instructions.toList()
    val first = picker.implementation!!.registerCount - picker.parameterTypes.size
    if (first < 1) refuse("$at has no register of its own")
    // The item's name: the String the hashCode switch reads, read off a field of a field of a parameter.
    val hash = pickerCode.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == HASH_CODE }
    val nameRead = pickerCode.getOrNull(hash - 1)?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? TwoRegisterInstruction
    val tagRead = pickerCode.getOrNull(hash - 2)?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? TwoRegisterInstruction
    if (nameRead == null || tagRead == null || nameRead.registerB != tagRead.registerA) {
        refuse("$at doesn't read the item's name right before switching on it")
    }
    val tagName = (nameRead as ReferenceInstruction).reference as FieldReference
    val itemTag = (tagRead as ReferenceInstruction).reference as FieldReference
    val item = tagRead.registerB
    if (tagName.type != STRING_TYPE || item < first || item > 15) refuse("$at reads the item's name from v$item")
    val scratch = tagRead.registerA
    if (scratch > 15 || scratch == item) refuse("$at reads the item's name into v$scratch")
    // The component's post props, of the type the plugin's reader takes them as.
    val propsReads = pickerCode.filter { instruction ->
        instruction.opcode == Opcode.IGET_OBJECT && (instruction as TwoRegisterInstruction).registerB >= first &&
            ((instruction as ReferenceInstruction).reference as FieldReference).type == propsRead.type
    }.map { (it as TwoRegisterInstruction).registerB to ((it as ReferenceInstruction).reference as FieldReference) }
        .distinctBy { "${it.first} ${it.second}" }
    val (component, props) = propsReads.singleOrNull()
        ?: refuse("expected $at to read the post's props (${propsRead.type}) from one parameter, found ${propsReads.size}")
    if (component > 15 || component == item || component == scratch) refuse("$at holds its component in v$component")
    return SaveCount(picker, hash - 2, scratch, item, component, itemTag, tagName, props, count, propsRegister)
}

/**
 * The row's count picker: the one static method answering a String that loads each of
 * [COUNTED_ITEMS] and switches on a name's hashCode. Refuses unless there is exactly one.
 */
internal fun findCountPicker(): Method {
    val pickers = methodsWithString(COUNTED_ITEMS[1]).filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == STRING_TYPE &&
            COUNTED_ITEMS.all { loadsString(method, it) } &&
            method.implementation?.instructions?.any { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == HASH_CODE } == true
    }
    return pickers.singleOrNull()
        ?: refuse("expected one method answering a count for ${COUNTED_ITEMS.joinToString()}, found ${pickers.size}")
}

/*
 * What the row tries until it fits (#721). Read from 591 and 589 arm64, 2026-12-28; the obfuscated
 * names are for reviewers.
 * - The lambda that asks the picker for each button's count (591 LX/04Mw;->invoke case 0, 589
 *   LX/04OG;) hands three lists to a static (List, List, List) -> List in its own class (591 and 589
 *   A00): each button's text without a count, its count text or null, and its word alone. That
 *   builder answers the candidates the row tries in order, every count, then the first two, the
 *   first one and none (Arrays.asList(size, 2, 1, 0), each a count where it has one and the word
 *   after), and the row's measure (the lambda holding "No label candidates", fields named
 *   $labelCandidates and $countTapTargetMinWidth) takes the first whose widths add up to no more
 *   than its room; the last one fits its words from the left and leaves the rest as icons.
 * - With Save and Download added, or a count on Save, every count rarely fits and the next try drops
 *   Share's and Comment's counts. So the builder's answer goes to the extension with its three lists,
 *   which are its parameters and never written in its body, before each return.
 */

/** The candidates builder and its return-objects as (index, register). */
internal class LabelCandidates(val builder: Method, val returns: List<Pair<Int, Int>>)

internal const val LABEL_CANDIDATES = "$POST_SAVE_BUTTON->labelCandidates($LIST$LIST$LIST$LIST)$LIST"

private val THREE_LISTS = listOf(LIST, LIST, LIST)

/**
 * Finds the builder of the row's label candidates through [picker]: the one static
 * (List, List, List) -> List called by the methods that load "Like" and call the picker. Refuses
 * unless it's there once, with its parameters and answers in registers a 4-bit call can name and
 * its parameters unwritten at each return.
 */
internal fun findLabelCandidates(picker: Method): LabelCandidates {
    fun MethodReference.isPicker() = definingClass == picker.definingClass && name == picker.name &&
        parameters() == picker.parameterTypes.map(CharSequence::toString) && returnType == picker.returnType
    val askers = methodsWithString(COUNTED_ITEMS[0]).filter { method ->
        method.code().any { (it as? ReferenceInstruction)?.reference.let { ref -> ref is MethodReference && ref.isPicker() } }
    }
    val calls = askers.flatMap { asker ->
        asker.code().filter { it.opcode == Opcode.INVOKE_STATIC }
            .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
            .filter { it.returnType == LIST && it.parameters() == THREE_LISTS }
    }.distinctBy { it.toString() }
    val call = calls.singleOrNull()
        ?: refuse("expected one static (List, List, List) -> List beside the count picker, found ${calls.size}")
    val builder = classDefByOrNull(call.definingClass)?.methods?.singleOrNull {
        it.name == call.name && it.returnType == LIST && it.parameterTypes.map(CharSequence::toString) == THREE_LISTS
    } ?: refuse("$call has no body in this build")
    val where = "${builder.definingClass}->${builder.name}"
    if (!AccessFlags.STATIC.isSet(builder.accessFlags)) refuse("$where isn't static")
    val registers = builder.implementation!!.registerCount
    val parameters = (registers - 3 until registers).toList()
    if (parameters.last() > 15) refuse("$where holds its lists in v${parameters.first()} to v${parameters.last()}")
    val code = builder.code()
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
        .map { it to (code[it] as OneRegisterInstruction).registerA }
    if (returns.isEmpty()) refuse("$where never returns")
    returns.forEach { (at, answer) ->
        if (answer > 15) refuse("$where answers from v$answer")
        parameters.forEach { parameter ->
            if (builder.writersReaching(at, parameter) != listOf(-1)) refuse("$where writes v$parameter before its answer")
        }
    }
    return LabelCandidates(builder, returns)
}

/** Before each of the builder's returns its answer goes to the extension with the three lists and comes back. */
internal fun keepCountsBeforeWords(found: LabelCandidates) {
    val builder = mutableClassDefBy(found.builder.definingClass).methods.first {
        it.name == found.builder.name && it.returnType == LIST && it.parameterTypes.map(CharSequence::toString) == THREE_LISTS
    }
    val first = builder.implementation!!.registerCount - 3
    found.returns.sortedByDescending { it.first }.forEach { (at, answer) ->
        builder.addInstructionsAtControlFlowLabel(
            at,
            """
                invoke-static { v$answer, v$first, v${first + 1}, v${first + 2} }, $LABEL_CANDIDATES
                move-result-object v$answer
            """,
        )
    }
}

/** Adds the plugin's copy of its count reader and the picker's question where it reads the item's name. */
internal fun addSaveCount(found: SaveCount) {
    val extension = classDefByOrNull(POST_SAVE_BUTTON)?.methods?.map { it.name }?.toSet().orEmpty()
    listOf("countsSaves", "saveCountText").forEach { name ->
        if (name !in extension) refuse("the extension has no $POST_SAVE_BUTTON->$name()")
    }
    val picker = mutableClassDefBy(found.picker.definingClass).methods.first {
        it.name == found.picker.name && it.returnType == found.picker.returnType &&
            it.parameterTypes.map(CharSequence::toString) == found.picker.parameterTypes.map(CharSequence::toString)
    }
    // A jump to the name read would land after the question and skip it.
    val targets = picker.implementation!!.instructions.flatMap { instruction ->
        when (instruction) {
            is BuilderOffsetInstruction -> listOf(instruction.target.location.index)
            is BuilderSwitchPayload -> instruction.switchElements.map { it.target.location.index }
            else -> emptyList()
        }
    }
    if (found.index in targets) refuse("${found.picker.definingClass}->${found.picker.name} jumps to its read of the item's name")
    val propsType = found.props.type
    val plugin = mutableClassDefBy(SAVE_BUTTON_PLUGIN)
    if (plugin.methods.none { it.name == SAVE_COUNT_HELPER }) {
        // Facebook's reader from its third instruction on, with the props handed in where its cast and read put them.
        val copy = MutableMethodImplementation(found.count.implementation!!)
        val parameter = copy.registerCount - 1
        copy.removeInstruction(0)
        copy.replaceInstruction(0, BuilderInstruction22x(Opcode.MOVE_OBJECT_FROM16, found.propsRegister, parameter))
        plugin.methods.add(
            ImmutableMethod(
                SAVE_BUTTON_PLUGIN,
                SAVE_COUNT_HELPER,
                listOf(ImmutableMethodParameter(propsType, null, null)),
                INTEGER,
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                copy,
            ).toMutable(),
        )
    }
    val v = "v${found.scratch}"
    picker.addInstructions(
        found.index,
        """
            iget-object $v, v${found.item}, ${found.itemTag}
            iget-object $v, $v, ${found.tagName}
            invoke-static { $v }, $COUNTS_SAVES
            move-result $v
            if-eqz $v, :facebook
            iget-object $v, v${found.component}, ${found.props}
            invoke-static { $v }, $SAVE_BUTTON_PLUGIN->$SAVE_COUNT_HELPER($propsType)$INTEGER
            move-result-object $v
            invoke-static { $v }, $SAVE_COUNT_TEXT
            move-result-object $v
            if-eqz $v, :facebook
            return-object $v
        """,
        ExternalLabel("facebook", picker.getInstruction(found.index)),
    )
}
