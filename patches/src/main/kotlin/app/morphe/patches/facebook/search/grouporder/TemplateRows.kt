/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.grouporder

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patches.facebook.ads.sponsoredsearch.IMMUTABLE_LIST
import app.morphe.patches.facebook.ads.sponsoredsearch.SearchPages
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * The name the card drawing a search result from a native template gives its background parser
 * (590 arm64 LX/0Dxw's render, 589 LX/0Cz8's). The card is built from the search module and one of
 * the module's template views.
 */
internal const val TEMPLATE_CARD_KEY = "SearchResultsNativeTemplateBackgroundParser"

/** GroupSearchOrder's reader of a group result drawn from a native template, which the stub calls last. */
internal const val TEMPLATE_LINE = "templateLine"

/**
 * How a search module carries a result the server draws as a native template (#683), named here as
 * on 590 arm64: [views] (LX/0E03's A07) holds the module's template view, the one the template card
 * (LX/0Dxw) is built from, and [role] is the module's result role. 590's Groups tab draws every
 * group this way, one module of the page each (device pass 32), so the entity card's route never
 * reached them; 589's module and template card have the same shape (LX/0CyF's A07, LX/0Cz8).
 */
internal class TemplateRows(val role: FieldReference, val views: FieldReference)

private fun templateParameters(method: MethodReference) = method.parameterTypes.map { it.toString() }

private fun templateCall(instruction: Instruction): MethodReference? = when (instruction.opcode) {
    Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_STATIC, Opcode.INVOKE_DIRECT,
    Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_STATIC_RANGE, Opcode.INVOKE_DIRECT_RANGE,
    -> (instruction as ReferenceInstruction).reference as? MethodReference
    else -> null
}

private fun templateMovedInto(instruction: Instruction?): Int? =
    if (instruction?.opcode == Opcode.MOVE_RESULT_OBJECT) (instruction as OneRegisterInstruction).registerA else null

private fun templateSmali(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

/**
 * The module's list fields its constructor in [method] fills with one of [views]: a call answering
 * a view, the list of that one answer, and the write, in a row (590 arm64 LX/0E03's two
 * constructors: B5J, ImmutableList.of, A07).
 */
private fun viewListWrites(method: Method, module: String, views: Set<String>): List<FieldReference> {
    val code = method.readOnly().implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        val write = code[at]
        if (write.opcode != Opcode.IPUT_OBJECT || at < 4) return@mapNotNull null
        val field = (write as ReferenceInstruction).reference as FieldReference
        if (field.definingClass != module || field.type != IMMUTABLE_LIST) return@mapNotNull null
        val list = templateMovedInto(code[at - 1]) ?: return@mapNotNull null
        if (list != (write as TwoRegisterInstruction).registerA) return@mapNotNull null
        val wrap = code[at - 2]
        val of = templateCall(wrap)?.takeIf {
            wrap.opcode == Opcode.INVOKE_STATIC && it.definingClass == IMMUTABLE_LIST && it.name == "of" &&
                templateParameters(it) == listOf("Ljava/lang/Object;")
        } ?: return@mapNotNull null
        val view = templateMovedInto(code[at - 3]) ?: return@mapNotNull null
        if ((wrap as FiveRegisterInstruction).registerC != view || of.returnType != IMMUTABLE_LIST) return@mapNotNull null
        templateCall(code[at - 4])?.takeIf { it.returnType in views } ?: return@mapNotNull null
        field
    }
}

/**
 * The fields [TemplateRows] names, found from the template card: the classes loading
 * [TEMPLATE_CARD_KEY] whose constructor takes the search module, the other types that constructor
 * takes (the template view among them), and the one list field of the module its constructors fill
 * with a single view. The role is the field Hide sponsored search results reads. Both fields, and
 * the module, have to be public. Throws when any of it has moved.
 */
internal fun templateRows(pages: SearchPages): TemplateRows {
    val module = classDefBy(pages.module)
    val makers = classDefByStrings(TEMPLATE_CARD_KEY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { card -> card.methods.filter { it.name == "<init>" && module.type in templateParameters(it) } }
    if (makers.isEmpty()) {
        throw PatchException("$PATCH: no card loading \"$TEMPLATE_CARD_KEY\" is built from the search module ${module.type}")
    }
    val views = makers.flatMap { templateParameters(it) }.filter { it != module.type && it.startsWith("L") }.toSet()
    val fields = module.methods.filter { it.name == "<init>" }.flatMap { viewListWrites(it, module.type, views) }
        .distinctBy(::templateSmali)
    val field = fields.singleOrNull() ?: throw PatchException(
        "$PATCH: expected the search module to keep one list of a template view, found " +
            fields.joinToString { templateSmali(it) }.ifEmpty { "none" },
    )
    val role = module.fields.singleOrNull { it.name == pages.roleField && it.type == pages.role }
        ?: throw PatchException("$PATCH: the search module has no role field ${pages.roleField}")
    if (!AccessFlags.PUBLIC.isSet(module.accessFlags)) throw PatchException("$PATCH: the search module ${module.type} isn't public")
    for (read in listOf(field, role)) {
        val declared = module.fields.single { it.name == read.name && it.type == read.type }
        if (!AccessFlags.PUBLIC.isSet(declared.accessFlags) || AccessFlags.STATIC.isSet(declared.accessFlags)) {
            throw PatchException("$PATCH: ${templateSmali(read)} isn't a public instance field, so the extension can't read it")
        }
    }
    return TemplateRows(role, field)
}

/**
 * The stub's end for [rows], where every other read of the module came to nothing: a search module
 * hands its role and its template views to GroupSearchOrder's [TEMPLATE_LINE], which reads a group
 * drawn from a native template (#683) and answers null for anything else. Anything that isn't a
 * search module answers null. Uses v0 and v1 and the parameter, which may or may not have been cast.
 */
internal fun templateTailSmali(pages: SearchPages, rows: TemplateRows): String = buildString {
    val module = pages.module
    appendLine(":none")
    appendLine("instance-of v0, p0, $module")
    appendLine("if-eqz v0, :not_module")
    appendLine("check-cast p0, $module")
    appendLine("iget-object v0, p0, ${templateSmali(rows.role)}")
    appendLine("iget-object v1, p0, ${templateSmali(rows.views)}")
    appendLine(
        "invoke-static { v0, v1 }, $GROUP_SEARCH_ORDER_CLASS->$TEMPLATE_LINE(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/CharSequence;",
    )
    appendLine("move-result-object v0")
    appendLine("return-object v0")
    appendLine(":not_module")
    appendLine("const/4 v0, 0x0")
    appendLine("return-object v0")
}
