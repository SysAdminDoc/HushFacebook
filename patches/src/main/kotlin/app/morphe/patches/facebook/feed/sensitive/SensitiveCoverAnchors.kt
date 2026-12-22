/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.sensitive

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patches.facebook.downloads.video.GRAPHQL_MEDIA
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/** Loaded only by the method that logs what someone did with a cover, which reads the cover's category first. */
internal const val READS_THE_CATEGORY = "Failed to convert category string to WarningScreenType"

/** One of the categories the log's own enum knows, which tells that enum from the others the method uses. */
internal const val A_CATEGORY = "SELF_APPLIED_GRAPHIC_VIOLENCE"

/** The null checks in the method that runs a cover's button, each right after the getter it names. */
internal const val TRIGGER_CHECK = "just to make typechecker happy: getIxtTrigger can not be null here"
internal const val ELEMENT_CHECK = "just to make typechecker happy: getIntegrityUiElement can not be null here"

/** The button action that uncovers a post, and the kind of cover a country's order puts up. */
internal const val SHOW_ACTION = "SHOW_CONTENT"
internal const val BLOCKED_KIND = "GEOBLOCK"

private const val STRING = "Ljava/lang/String;"
private const val IMMUTABLE_LIST = "Lcom/google/common/collect/ImmutableList;"

/** Facebook's getters on a cover (its warning) and on a cover's button, named as the extension's stubs are. */
internal class CoverGetters(
    val category: MethodReference,
    val kind: MethodReference,
    val buttons: MethodReference,
    val action: MethodReference,
    val trigger: MethodReference,
    val element: MethodReference,
) {
    val warning: String get() = category.definingClass
}

/**
 * The two checks every surface asks before it covers a post, and what they read.
 *
 * [holds] is the last step of every read of a cover (591 arm64: LX/03bF;->A03): it follows a post's
 * media to the object that holds its warning and answers whether there is one. [warningOf] is the
 * getter that object answers the warning through. [covered] asks [holds] for a media model (A02),
 * and [mediaCovered] (LX/03vX;->A01) asks [covered] along with the older flags on the same model.
 */
internal class CoverChecks(
    val holds: Method,
    val warningOf: MethodReference,
    val covered: Method,
    val mediaCovered: Method,
)

internal val Instruction.call: MethodReference?
    get() = (this as? ReferenceInstruction)?.reference as? MethodReference

private val Instruction.string: String?
    get() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

internal fun Method.code(): List<Instruction> = readOnly().implementation?.instructions?.toList().orEmpty()

private fun parametersOf(method: MethodReference) = method.parameterTypes.map { it.toString() }

private fun isStatic(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags)

internal fun smali(method: MethodReference) =
    "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

private fun changed(what: String): Nothing = throw PatchException("$PATCH: $what")

private fun <T> List<T>.only(what: String, show: (T) -> String): T =
    singleOrNull() ?: changed("expected one $what, found " + joinToString(transform = show).ifEmpty { "none" })

private fun Instruction.isGetter(returnType: String) = opcode in GETTER_CALLS &&
    call?.let { it.returnType == returnType && it.parameterTypes.isEmpty() } == true

private val GETTER_CALLS = setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE)
private val STATIC_CALLS = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

/** The register the answer of the call at [at] lands in, or null when it's dropped. */
private fun answerRegister(code: List<Instruction>, at: Int): Int? =
    code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT }?.let { (it as OneRegisterInstruction).registerA }

/** The getter in [method] whose answer the null check naming [check] reads: the last one before the text loads. */
internal fun getterChecked(method: Method, check: String): MethodReference? {
    val code = method.code()
    val at = code.indexOfFirst { it.string == check }
    if (at < 0) return null
    return (at - 1 downTo 0).firstOrNull { code[it].isGetter(STRING) }?.let { code[it].call }
}

/** The getter in [method] whose answer becomes a category, through `valueOf` of the enum [isCategories] takes. */
internal fun categoryGetter(method: Method, isCategories: (String) -> Boolean): MethodReference? {
    val code = method.code()
    val asked = code.filter {
        it.opcode == Opcode.INVOKE_STATIC && it.call?.let { call ->
            call.name == "valueOf" && parametersOf(call) == listOf(STRING) && call.returnType == call.definingClass &&
                isCategories(call.definingClass)
        } == true
    }.map { (it as FiveRegisterInstruction).registerC }.toSet()
    return code.indices.filter { code[it].isGetter(STRING) && answerRegister(code, it) in asked }
        .mapNotNull { code[it].call }.distinctBy(::smali).singleOrNull()
}

/** Whether [type] is an enum with a constant named [constant]. */
internal fun isEnumWith(type: ClassDef?, constant: String): Boolean = type?.superclass == "Ljava/lang/Enum;" &&
    type.methods.any { it.name == "<clinit>" && it.code().any { step -> step.string == constant } }

/** The getters of [owner], an interface, that [answers] takes the return type of. */
private fun gettersOf(owner: ClassDef, answers: (String) -> Boolean): List<Method> =
    owner.methods.filter { !isStatic(it) && it.parameterTypes.isEmpty() && answers(it.returnType) }

private fun hasEnum(type: String, constant: String) = type.startsWith("L") && isEnumWith(classDefByOrNull(type), constant)

/** Finds the getters by the texts Facebook's own code keeps beside them. */
internal fun coverGetters(): CoverGetters {
    val logs = methodsNaming(READS_THE_CATEGORY) { true }.only("method loading \"$READS_THE_CATEGORY\"", ::smali)
    val category = categoryGetter(logs) { hasEnum(it, A_CATEGORY) }
        ?: changed("${smali(logs)} doesn't read a cover's category the way it did")
    val runs = methodsNaming(TRIGGER_CHECK) { true }.only("method loading \"$TRIGGER_CHECK\"", ::smali)
    val trigger = getterChecked(runs, TRIGGER_CHECK)
    val element = getterChecked(runs, ELEMENT_CHECK)
    if (trigger == null || element == null || trigger.definingClass != element.definingClass || trigger.name == element.name) {
        changed("${smali(runs)} doesn't read a button's trigger and element the way it did")
    }
    val warning = classDefBy(category.definingClass)
    val button = classDefBy(trigger.definingClass)
    return CoverGetters(
        category,
        kind = gettersOf(warning) { hasEnum(it, BLOCKED_KIND) }.only("getter of ${warning.type} for the kind of cover", ::smali),
        buttons = gettersOf(warning) { it == IMMUTABLE_LIST }.only("getter of ${warning.type} for its buttons", ::smali),
        action = gettersOf(button) { hasEnum(it, SHOW_ACTION) }.only("getter of ${button.type} for what it does", ::smali),
        trigger,
        element,
    )
}

/**
 * Where [method] answers yes: the index of the constant 1 it returns, when the register that
 * constant goes into still holds the object [method] just found. Null for another shape.
 */
internal fun answersYesAt(method: Method): Int? {
    val code = method.code()
    val yes = code.indices.filter { at ->
        (code[at] as? NarrowLiteralInstruction)?.narrowLiteral == 1 && code.getOrNull(at + 1)?.opcode == Opcode.RETURN
    }.singleOrNull() ?: return null
    // move-result-object vX; if-eqz vX, :no; const vX, 1; return vX
    if (yes < 3 || code[yes - 1].opcode != Opcode.IF_EQZ || !code[yes - 3].opcode.let { it in GETTER_CALLS }) return null
    val found = answerRegister(code, yes - 3) ?: return null
    val same = listOf(yes - 1, yes, yes + 1).all { (code[it] as? OneRegisterInstruction)?.registerA == found }
    return yes.takeIf { same }
}

/** The checks on [hub], the one class that reads a [warning] from a media model, or null when [hub] isn't it. */
internal fun checksOn(hub: ClassDef, warning: String): Triple<Method, MethodReference, Method>? {
    val statics = hub.methods.filter(::isStatic)
    if (statics.none { it.returnType == warning && parametersOf(it) == listOf(GRAPHQL_MEDIA) }) return null
    val covered = statics.singleOrNull { it.returnType == "Z" && parametersOf(it) == listOf(GRAPHQL_MEDIA) } ?: return null
    val holds = covered.code().filter { it.opcode in STATIC_CALLS }.mapNotNull { it.call }
        .filter { it.definingClass == hub.type && it.returnType == "Z" && it.parameterTypes.size == 1 }
        .distinctBy(::smali).singleOrNull()?.let { call -> statics.single { smali(it) == smali(call) } } ?: return null
    val yes = answersYesAt(holds) ?: return null
    val holder = holds.code()[yes - 3].call!!.returnType
    val warningOf = statics.filter { it.returnType == warning && parametersOf(it) == parametersOf(holds) }
        .flatMap { it.code() }.filter { it.isGetter(warning) }.mapNotNull { it.call }
        .filter { it.definingClass == holder }.distinctBy(::smali).singleOrNull() ?: return null
    return Triple(holds, warningOf, covered)
}

/** Whether [method] answers whether a media model is covered and asks [covered] for part of it. */
internal fun asksWith(method: Method, covered: MethodReference): Boolean = isStatic(method) && method.returnType == "Z" &&
    parametersOf(method) == listOf(GRAPHQL_MEDIA) && method.code().any { it.opcode in STATIC_CALLS && it.call?.let(::smali) == smali(covered) }

/** Finds the two checks for covers read as [warning]. */
internal fun coverChecks(warning: String): CoverChecks {
    val hubs = mutableListOf<Triple<Method, MethodReference, Method>>()
    classDefForEachReferencing(types = listOf(warning)) { owner ->
        if (!owner.type.startsWith(EXTENSION_CLASSES)) checksOn(owner, warning)?.let { hubs += it }
    }
    val (holds, warningOf, covered) = hubs.only("class reading a cover from a post's media") { it.first.definingClass }
    val asking = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(covered.definingClass)) { owner ->
        if (owner.type.startsWith(EXTENSION_CLASSES) || owner.type == covered.definingClass) return@classDefForEachReferencing
        asking += owner.methods.filter { asksWith(it, covered) }
    }
    return CoverChecks(holds, warningOf, covered, asking.only("check asking ${smali(covered)} beside the older flags", ::smali))
}
