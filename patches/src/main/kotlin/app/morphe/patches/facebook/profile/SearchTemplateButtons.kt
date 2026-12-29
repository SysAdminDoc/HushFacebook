/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readOnly
import app.morphe.util.returnEarly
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
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Add friend and Follow on people in search results drawn as native templates (#778). Read from 591
 * and 589 arm64, 2026-12-28; the obfuscated names here are for reviewers, the code never writes one
 * down.
 *
 * 589 draws every person in search results as a native template, and the S22 showed 591 doing it
 * too (SearchResultsNativeTemplateBackgroundParser parses them; 591's own row, SearchRowButtons, is
 * the other way). A template is a tree of the Bloks node class's lighter kind (591 LX/05Nv, 589
 * LX/05Pi), each node with a template type its interface answers (591 LX/06Wk;->HS0, 589
 * LX/0aB3;->HFj). A button's tap is an action node among the button's attributes, made only when the
 * tap happens, by the one method that throws "Style %s is either unknown or not an action" for a
 * type nobody makes (591 LX/05Nq;->A01, 589 LX/05Pd;->A02). It asks a registry (591 LX/05No;->JgA,
 * 589 LX/05Pb;->JPd), which switches on the type, and each case makes one action class, itself or
 * through a factory bound in the app's static DI.
 *
 * The action classes share one base whose run method branches on the class (591 LX/0KqB;->A0H, 589
 * LX/0JA0;->A0F): the friend request class's branch logs "NTMutationFriendRequestSendAction" (591
 * LX/0KqO, 589 LX/0JB7), the follow class's runs "actor_subscribe" (591 LX/0KqS), and a subclass of
 * its own runs "actor_unsubscribe" for Following (591 LX/0tgK). The types are server numbers the app
 * never writes beside the class (591 and 589 both read 49792 for the friend request, 122 for follow
 * and 123 for unfollow), and a later build may move them, so the patch follows each class back to
 * the registry's case at patch time: to its factory, the factory to its DI binding (shard and local
 * id, 591 LX/0KC4;->A01 under LX/019y;->A00, 589 LX/0IJZ;->A00 under LX/0199;->A03), and the
 * binding's id to the case that asks for it, or to the case making the class itself. The extension's TemplateButtons gets the types as text, and each node class an
 * interface answering its type, so the child lists ProfileNotes already reads leave out a node
 * whose tap runs one of those actions.
 */

internal const val NOT_AN_ACTION = "Style %s is either unknown or not an action. Either implement the undefined " +
    "style or check that your tree has an action where the client expects it"
internal const val FRIEND_REQUEST_ACTION = "NTMutationFriendRequestSendAction"
internal const val SUBSCRIBE_MUTATION = "actor_subscribe"
internal const val UNSUBSCRIBE_MUTATION = "actor_unsubscribe"

internal const val TEMPLATE_BUTTONS = "$EXTENSION_PACKAGE/profile/TemplateButtons;"
internal const val TEMPLATE_NODE = "$EXTENSION_PACKAGE/profile/TemplateNode;"
internal const val TEMPLATE_TYPE = "hushfacebookTemplateType"

/** The extension's methods the types go into, with what each gets. */
internal const val TEMPLATE_ADD_FRIEND_TYPES = "addFriendTypes"
internal const val TEMPLATE_FOLLOW_TYPES = "followTypes"
internal const val TEMPLATE_ACTION_TYPES = "actionTypes"

private const val INTEGER_TO_STRING = "Ljava/lang/Integer;->toString(I)Ljava/lang/String;"
private const val TEMPLATE_STRING = "Ljava/lang/String;"

/** How the resolver reads the app: through the patcher when patching, through a fixture's dex in tests. */
internal interface TemplateDex {
    /** Every class with a method loading exactly [string]. */
    fun classesLoading(string: String): List<ClassDef>

    /** The class of [type], or null. */
    fun classNamed(type: String): ClassDef?

    /** Every class naming [type]: as its superclass or an interface, or in its code. */
    fun classesNaming(type: String): List<ClassDef>
}

/** The app as the patcher holds it, the extension's classes left out. */
private object PatcherTemplateDex : TemplateDex {
    override fun classesLoading(string: String): List<ClassDef> =
        classDefByStrings(string, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
            .distinctBy { it.type }

    override fun classNamed(type: String): ClassDef? = classDefByOrNull(type)

    override fun classesNaming(type: String): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        classDefForEachReferencing(types = listOf(type)) { if (!it.type.startsWith(EXTENSION_PACKAGE)) found += it }
        return found
    }
}

/**
 * What the resolver found: the interface call answering a node's template type, every type the
 * registries make an action for, and the types of the friend request, follow and unfollow actions.
 */
internal class TemplateActions(
    val typeGetter: MethodReference,
    val actions: Set<Int>,
    val addFriend: Set<Int>,
    val follow: Set<Int>,
    val following: Set<Int>,
)

/** A registry: its method, code, and each case key of its switch on the type with the index the case starts at. */
internal class ActionSwitch(val method: Method, val code: List<Instruction>, val cases: Map<Int, Int>) {
    /** The keys of the case holding [at]. */
    fun keysAt(at: Int): Set<Int> = keysOfCaseHolding(code, cases, at)

    /** The keys of each case loading the literal [id]. */
    fun keysLoading(id: Int): Set<Int> = code.indices.filter { at ->
        code[at].opcode in TEMPLATE_CONSTS && (code[at] as NarrowLiteralInstruction).narrowLiteral == id
    }.flatMapTo(sortedSetOf()) { keysAt(it) }
}

private val TEMPLATE_CONSTS = setOf(Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16)

private fun Method.templateCode(): List<Instruction> = readOnly().implementation?.instructions?.toList() ?: emptyList()

private fun Method.templateParameters(): List<String> = parameterTypes.map(Any::toString)

private fun isTemplateSwitch(instruction: Instruction) =
    instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH

/** Whether [instruction] ends a straight run: a jump, a branch, a switch, a return or a throw. */
private fun endsTemplateRun(instruction: Instruction) =
    (instruction is OffsetInstruction && instruction.opcode != Opcode.FILL_ARRAY_DATA) || !instruction.opcode.canContinue()

private fun interfaceCall(instruction: Instruction): MethodReference? =
    if (instruction.opcode == Opcode.INVOKE_INTERFACE || instruction.opcode == Opcode.INVOKE_INTERFACE_RANGE) {
        (instruction as ReferenceInstruction).reference as? MethodReference
    } else {
        null
    }

private fun loadsTemplateString(instruction: Instruction, string: String) =
    (instruction.opcode == Opcode.CONST_STRING || instruction.opcode == Opcode.CONST_STRING_JUMBO) &&
        ((instruction as ReferenceInstruction).reference as StringReference).string == string

/** The code-unit address of each instruction of [code], and one past the end. */
private fun templateAddresses(code: List<Instruction>): IntArray {
    val address = IntArray(code.size + 1)
    for (index in code.indices) address[index + 1] = address[index] + code[index].codeUnits
    return address
}

/** Each case key of the switch at [at] in [code] and the index its case starts at. */
internal fun templateSwitchCases(code: List<Instruction>, at: Int): Map<Int, Int> {
    val address = templateAddresses(code)
    val indexOf = HashMap<Int, Int>(code.size * 2).also { map -> code.indices.forEach { map[address[it]] = it } }
    val payload = indexOf[address[at] + (code[at] as OffsetInstruction).codeOffset]?.let { code[it] } as? SwitchPayload
        ?: return emptyMap()
    val cases = LinkedHashMap<Int, Int>()
    for (element in payload.switchElements) indexOf[address[at] + element.offset]?.let { cases[element.key] = it }
    return cases
}

/**
 * The keys of the case of [cases] whose code holds [at]: the case starting last at or before it,
 * with nothing between that start and [at] that jumps, returns or throws. Empty when there's none.
 */
private fun keysOfCaseHolding(code: List<Instruction>, cases: Map<Int, Int>, at: Int): Set<Int> {
    val start = cases.values.filter { it <= at }.maxOrNull() ?: return emptySet()
    if ((start until at).any { endsTemplateRun(code[it]) }) return emptySet()
    return cases.filterValues { it == start }.keys.toSortedSet()
}

/** The register a static [method]'s first parameter arrives in. */
private fun firstParameterRegister(method: Method): Int {
    val words = method.templateParameters().sumOf { if (it == "J" || it == "D") 2 else 1 }
    val self = if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
    return method.readOnly().implementation!!.registerCount - words - self
}

/** Whether [instruction] puts something in [register]. */
private fun writesTemplateRegister(instruction: Instruction, register: Int) =
    instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == register

private fun sameTemplateMethod(method: Method, reference: MethodReference) =
    method.definingClass == reference.definingClass && method.name == reference.name &&
        method.returnType == reference.returnType && method.templateParameters() == reference.parameterTypes.map(Any::toString)

/**
 * The type getter in [code], the method throwing for an unknown action: the interface call answering
 * an int, taking nothing, whose answer the next instruction hands to Integer.toString.
 */
private fun typeGetterIn(code: List<Instruction>): MethodReference? = code.indices.firstNotNullOfOrNull { at ->
    val call = interfaceCall(code[at])?.takeIf { it.returnType == "I" && it.parameterTypes.isEmpty() }
        ?: return@firstNotNullOfOrNull null
    val result = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction
        ?: return@firstNotNullOfOrNull null
    val next = code.getOrNull(at + 2) as? ReferenceInstruction ?: return@firstNotNullOfOrNull null
    val handsOn = next.reference.toString() == INTEGER_TO_STRING &&
        (next as? FiveRegisterInstruction)?.let { it.registerCount == 1 && it.registerC == result.registerA } == true
    call.takeIf { handsOn }
}

/**
 * [method] as a registry: the switch fed straight by a call to [getter]'s method (an interface or
 * virtual call taking nothing, answering an int), with its cases. Null when it has none.
 */
internal fun actionSwitchOf(method: Method, getter: MethodReference): ActionSwitch? {
    val code = method.templateCode()
    for (at in 2 until code.size) {
        if (!isTemplateSwitch(code[at])) continue
        val selector = (code[at] as OneRegisterInstruction).registerA
        val result = code[at - 1]
        if (result.opcode != Opcode.MOVE_RESULT || (result as OneRegisterInstruction).registerA != selector) continue
        val call = (code[at - 2] as? ReferenceInstruction)?.reference as? MethodReference ?: continue
        if (call.name != getter.name || call.returnType != "I" || call.parameterTypes.isNotEmpty()) continue
        val cases = templateSwitchCases(code, at)
        if (cases.isNotEmpty()) return ActionSwitch(method, code, cases)
    }
    return null
}

/** The instance-of guards of a method: the class tested, and the edge into the code run only for it. */
private class TemplateGuard(val type: String, val from: Int, val to: Int)

/** The guard starting at [at]: an instance-of whose answer the next branch tests, with nothing jumping or changing it between. */
private fun guardAt(code: List<Instruction>, at: Int, address: IntArray, indexOf: Map<Int, Int>): TemplateGuard? {
    val test = code[at]
    if (test.opcode != Opcode.INSTANCE_OF) return null
    val answer = (test as TwoRegisterInstruction).registerA
    val type = ((test as ReferenceInstruction).reference as TypeReference).type
    for (next in at + 1 until minOf(code.size, at + 4)) {
        val instruction = code[next]
        if (instruction.opcode == Opcode.IF_EQZ || instruction.opcode == Opcode.IF_NEZ) {
            if ((instruction as OneRegisterInstruction).registerA != answer) return null
            val jump = indexOf[address[next] + (instruction as OffsetInstruction).codeOffset] ?: return null
            // if-eqz skips the class's code when the test fails; if-nez jumps into it.
            return if (instruction.opcode == Opcode.IF_EQZ) TemplateGuard(type, next, next + 1) else TemplateGuard(type, next, jump)
        }
        if (endsTemplateRun(instruction) || writesTemplateRegister(instruction, answer)) return null
    }
    return null
}

/** [method]'s control flow, exception handlers included, to tell what an edge leads to. */
private class TemplateFlow(method: Method, private val code: List<Instruction>) {
    private val address = templateAddresses(code)
    val indexOf: Map<Int, Int> = HashMap<Int, Int>(code.size * 2).also { map -> code.indices.forEach { map[address[it]] = it } }
    private val handlers: List<Pair<IntRange, List<Int>>> =
        method.readOnly().implementation?.tryBlocks.orEmpty().map { block ->
            val covered = code.indices.filter { address[it] >= block.startCodeAddress && address[it] < block.startCodeAddress + block.codeUnitCount }
            val range = if (covered.isEmpty()) IntRange.EMPTY else covered.first()..covered.last()
            range to block.exceptionHandlers.mapNotNull { indexOf[it.handlerCodeAddress] }
        }

    fun addresses() = address

    private fun successors(at: Int): List<Int> {
        val instruction = code[at]
        val next = mutableListOf<Int>()
        if (instruction.opcode.canContinue() && at + 1 < code.size) next += at + 1
        if (isTemplateSwitch(instruction)) {
            next += templateSwitchCases(code, at).values
        } else if (instruction is OffsetInstruction && instruction.opcode != Opcode.FILL_ARRAY_DATA) {
            indexOf[address[at] + instruction.codeOffset]?.let(next::add)
        }
        if (instruction.opcode.canThrow()) handlers.filter { at in it.first }.forEach { next += it.second }
        return next
    }

    /** Whether [target] can run with the edge [from] to [to] never taken. */
    fun reachesWithout(target: Int, from: Int, to: Int): Boolean {
        val seen = BooleanArray(code.size)
        val queue = ArrayDeque<Int>()
        queue += 0
        seen[0] = true
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            if (at == target) return true
            for (next in successors(at)) {
                if (at == from && next == to) continue
                if (!seen[next]) {
                    seen[next] = true
                    queue += next
                }
            }
        }
        return false
    }
}

/**
 * The action class whose branch of [method] holds every load of [marker]: the one instance-of guard
 * testing a subclass of [method]'s own class whose way in has to be taken for any of them to run.
 * Null when there's none, or more than one.
 */
private fun guardedClass(method: Method, marker: String, dex: TemplateDex): String? {
    val code = method.templateCode()
    val loads = code.indices.filter { loadsTemplateString(code[it], marker) }
    if (loads.isEmpty()) return null
    val flow = TemplateFlow(method, code)
    val address = flow.addresses()
    val guards = code.indices.mapNotNull { guardAt(code, it, address, flow.indexOf) }
        .filter { guard -> dex.classNamed(guard.type)?.superclass == method.definingClass }
        .filter { guard -> loads.none { flow.reachesWithout(it, guard.from, guard.to) } }
    return guards.map { it.type }.distinct().singleOrNull()
}

/** Each method making a new [type], with the index it does so at. */
private fun creationsOf(type: String, dex: TemplateDex): List<Pair<Method, Int>> =
    dex.classesNaming(type).flatMap { owner ->
        owner.methods.flatMap { method ->
            val code = method.templateCode()
            code.indices.filter { at ->
                code[at].opcode == Opcode.NEW_INSTANCE && ((code[at] as ReferenceInstruction).reference as TypeReference).type == type
            }.map { method to it }
        }
    }

/** The first switch of [code], in its first few instructions, on [register] as it arrived. */
private fun switchOnArrival(code: List<Instruction>, register: Int): Int? {
    for (at in 0 until minOf(code.size, 4)) {
        val instruction = code[at]
        if (isTemplateSwitch(instruction)) return at.takeIf { (instruction as OneRegisterInstruction).registerA == register }
        if (writesTemplateRegister(instruction, register) || endsTemplateRun(instruction)) return null
    }
    return null
}

/** Static calls from [method] to other methods of [owner]. */
private fun callsWithin(owner: ClassDef, method: Method): List<Method> =
    method.templateCode().mapNotNull { instruction ->
        if (instruction.opcode != Opcode.INVOKE_STATIC && instruction.opcode != Opcode.INVOKE_STATIC_RANGE) return@mapNotNull null
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        if (call.definingClass != owner.type) return@mapNotNull null
        owner.methods.firstOrNull { sameTemplateMethod(it, call) }
    }

/**
 * The method of [owner] a DI shard enters at that reaches [target]: it masks its first parameter
 * with `and-int/lit16` and switches on what's left, and [target] is among the static calls it makes
 * within [owner], or theirs. Answers the method and the mask; null unless exactly one does.
 */
private fun shardEntry(owner: ClassDef, target: Method): Pair<Method, Int>? {
    val entries = owner.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null }.mapNotNull { method ->
        val code = method.templateCode()
        val mask = code.firstOrNull()?.takeIf { it.opcode == Opcode.AND_INT_LIT16 } ?: return@mapNotNull null
        if ((mask as TwoRegisterInstruction).registerB != firstParameterRegister(method)) return@mapNotNull null
        val masked = mask.registerA
        val switch = (1 until minOf(code.size, 3)).firstOrNull { isTemplateSwitch(code[it]) } ?: return@mapNotNull null
        if ((code[switch] as OneRegisterInstruction).registerA != masked) return@mapNotNull null
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(listOf(method))
        var reaches = false
        while (queue.isNotEmpty() && !reaches) {
            val at = queue.removeFirst()
            if (!seen.add("${at.name}(${at.templateParameters().joinToString("")})")) continue
            if (at.name == target.name && at.templateParameters() == target.templateParameters()) reaches = true
            queue += callsWithin(owner, at)
        }
        if (reaches) method to (mask as NarrowLiteralInstruction).narrowLiteral else null
    }
    return entries.singleOrNull()
}

/**
 * The shard [entry] serves, read from the app's DI switch calling it: a method that shifts its first
 * parameter right, masks the shard with `and-int/lit8` and switches on it. Answers the case key
 * calling [entry] and the shift; null unless exactly one such call is found.
 */
private fun shardOf(entry: Method, dex: TemplateDex): Pair<Int, Int>? {
    val found = dex.classesNaming(entry.definingClass).flatMap { it.methods }.mapNotNull { method ->
        if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.implementation == null) return@mapNotNull null
        val code = method.templateCode()
        val shiftAt = (0 until minOf(code.size, 3)).firstOrNull {
            code[it].opcode == Opcode.SHR_INT_LIT8 || code[it].opcode == Opcode.USHR_INT_LIT8
        } ?: return@mapNotNull null
        val shift = code[shiftAt] as TwoRegisterInstruction
        if (shift.registerB != firstParameterRegister(method)) return@mapNotNull null
        val mask = code.getOrNull(shiftAt + 1)?.takeIf { it.opcode == Opcode.AND_INT_LIT8 } as? TwoRegisterInstruction
            ?: return@mapNotNull null
        if (mask.registerB != shift.registerA) return@mapNotNull null
        val switch = code.getOrNull(shiftAt + 2)?.takeIf(::isTemplateSwitch) ?: return@mapNotNull null
        if ((switch as OneRegisterInstruction).registerA != mask.registerA) return@mapNotNull null
        val cases = templateSwitchCases(code, shiftAt + 2)
        val calls = code.indices.filter { at ->
            (code[at].opcode == Opcode.INVOKE_STATIC || code[at].opcode == Opcode.INVOKE_STATIC_RANGE) &&
                sameTemplateMethod(entry, (code[at] as ReferenceInstruction).reference as MethodReference)
        }
        val keys = calls.flatMap { keysOfCaseHolding(code, cases, it) }.distinct()
        keys.singleOrNull()?.let { it to (shift as NarrowLiteralInstruction).narrowLiteral }
    }
    return found.distinct().singleOrNull()
}

/**
 * The DI binding id whose case of [method] makes something at [at]: [method] is a static switch on
 * its first parameter as it arrived (the id within its shard), the shard's entry reaches it, and the
 * app's DI switch says which shard that is. Null for any other method.
 */
private fun bindingAt(method: Method, at: Int, dex: TemplateDex): Int? {
    if (!AccessFlags.STATIC.isSet(method.accessFlags)) return null
    val code = method.templateCode()
    val switch = switchOnArrival(code, firstParameterRegister(method)) ?: return null
    val local = keysOfCaseHolding(code, templateSwitchCases(code, switch), at).singleOrNull() ?: return null
    val owner = dex.classNamed(method.definingClass) ?: return null
    val (entry, mask) = shardEntry(owner, method) ?: return null
    val (shard, shift) = shardOf(entry, dex) ?: return null
    if (shift !in 1..30 || mask != (1 shl shift) - 1 || local !in 0..mask) return null
    return (shard shl shift) or local
}

/**
 * The registry keys that make a [type]: the cases making it themselves, or making the factory that
 * makes it, or asking DI for that factory by its binding id.
 */
private fun keysMaking(type: String, registries: List<ActionSwitch>, dex: TemplateDex, depth: Int = 0): Set<Int> {
    val keys = sortedSetOf<Int>()
    for ((method, at) in creationsOf(type, dex)) {
        val registry = registries.firstOrNull { it.method.definingClass == method.definingClass && it.method.name == method.name &&
            it.method.templateParameters() == method.templateParameters() }
        if (registry != null) {
            keys += registry.keysAt(at)
            continue
        }
        val binding = bindingAt(method, at, dex)
        if (binding != null) {
            registries.forEach { keys += it.keysLoading(binding) }
        } else if (depth == 0 && method.definingClass != type) {
            keys += keysMaking(method.definingClass, registries, dex, depth + 1)
        }
    }
    return keys
}

private fun refuseTemplates(message: String): Nothing = throw PatchException("$PROFILE_NOTES_PATCH: $message")

/** Reads the native template action types from the app through [dex]; refuses when a step finds nothing, or too much. */
internal fun resolveTemplateActions(dex: TemplateDex): TemplateActions {
    val holders = dex.classesLoading(NOT_AN_ACTION).flatMap { owner -> owner.methods.filter { holdsString(it, NOT_AN_ACTION) } }
    val holder = holders.singleOrNull()
        ?: refuseTemplates("expected one method throwing for an unknown native template action, found ${holders.size}")
    val code = holder.templateCode()
    val dispatch = code.mapNotNull(::interfaceCall).distinct().singleOrNull {
        it.returnType == holder.returnType && it.parameterTypes.map(Any::toString) == holder.templateParameters()
    } ?: refuseTemplates("${holder.definingClass}->${holder.name} asks no registry for the action")
    val getter = typeGetterIn(code)
        ?: refuseTemplates("${holder.definingClass}->${holder.name} reads no template type for its message")
    val registries = dex.classesNaming(dispatch.definingClass)
        .filter { dispatch.definingClass in it.interfaces }
        .mapNotNull { owner ->
            owner.methods.firstOrNull {
                it.implementation != null && it.name == dispatch.name && it.templateParameters() == dispatch.parameterTypes.map(Any::toString)
            }
        }
        .mapNotNull { actionSwitchOf(it, getter) }
    if (registries.isEmpty()) refuseTemplates("no ${dispatch.definingClass} switches on ${getter.name}")
    val actions = registries.flatMapTo(sortedSetOf()) { it.cases.keys }

    val branches = dex.classesLoading(FRIEND_REQUEST_ACTION)
        .flatMap { owner -> owner.methods.filter { holdsString(it, FRIEND_REQUEST_ACTION) } }
        .mapNotNull { method -> guardedClass(method, FRIEND_REQUEST_ACTION, dex)?.let { method to it } }
    val (base, friend) = branches.singleOrNull()
        ?: refuseTemplates("expected one action class branch logging \"$FRIEND_REQUEST_ACTION\", found ${branches.size}")
    val follow = guardedClass(base, SUBSCRIBE_MUTATION, dex)
        ?: refuseTemplates("${base.definingClass}->${base.name} has no action class branch running \"$SUBSCRIBE_MUTATION\"")
    val following = dex.classesLoading(UNSUBSCRIBE_MUTATION).filter { it.superclass == base.definingClass }
        .map { it.type }.distinct().singleOrNull()

    val addFriend = keysMaking(friend, registries, dex)
    if (addFriend.isEmpty()) refuseTemplates("no registry case makes $friend, the friend request action")
    val followKeys = keysMaking(follow, registries, dex)
    if (followKeys.isEmpty()) refuseTemplates("no registry case makes $follow, the follow action")
    val followingKeys = following?.let { keysMaking(it, registries, dex) } ?: emptySet()
    if (addFriend.any { it in followKeys || it in followingKeys }) {
        refuseTemplates("the friend request action shares a template type with the follow actions")
    }
    return TemplateActions(getter, actions, addFriend, followKeys + followingKeys, followingKeys)
}

/** Adds TemplateNode to each Bloks node class that answers [getter]; answers their types. */
internal fun giveTemplateNodes(getter: MethodReference): List<String> {
    val nodes = bloksNodes().filter { getter.definingClass in it.interfaces }
    if (nodes.isEmpty()) refuseTemplates("no Bloks node class implements ${getter.definingClass}")
    return nodes.map { node ->
        mutableClassDefBy(node.type).giveTemplateType(getter)
        node.type
    }
}

/** Adds TemplateNode to this node class, its template type answered through [getter]. */
internal fun MutableClass.giveTemplateType(getter: MethodReference) {
    if (methods.any { it.name == TEMPLATE_TYPE }) refuseTemplates("Bloks node $type already has a $TEMPLATE_TYPE")
    if (TEMPLATE_NODE !in interfaces) interfaces.add(TEMPLATE_NODE)
    addNodeMethod(TEMPLATE_TYPE, emptyList(), "I", 2,
        """
            invoke-interface { p0 }, $getter
            move-result v0
            return v0
        """)
}

/** Fills in TemplateButtons' three lists. */
internal fun fillTemplateTypes(actions: TemplateActions) {
    val owner = mutableClassDefBy(TEMPLATE_BUTTONS)
    fun fill(name: String, types: Set<Int>) {
        val stub = owner.methods.singleOrNull { it.name == name && it.parameterTypes.isEmpty() && it.returnType == TEMPLATE_STRING }
            ?: refuseTemplates("TemplateButtons has no $name()")
        stub.returnEarly(types.sorted().joinToString(","))
    }
    fill(TEMPLATE_ADD_FRIEND_TYPES, actions.addFriend)
    fill(TEMPLATE_FOLLOW_TYPES, actions.follow)
    fill(TEMPLATE_ACTION_TYPES, actions.actions)
}

/**
 * Has the child lists leave out native template buttons whose tap sends a friend request or follows
 * or unfollows, people in search results among them (#778).
 */
internal fun hideSearchTemplateButtons() {
    val actions = resolveTemplateActions(PatcherTemplateDex)
    fillTemplateTypes(actions)
    giveTemplateNodes(actions.typeGetter)
}

/*
 * The second way in (#778, the second S22 pass, 2026-12-28). The People tab of 591 still showed Add
 * friend on every person, and the run logged no "Profile buttons" or "Profile notes" line at all, so
 * no button there reached the child lists above as one. Every native template node Facebook draws is
 * turned into a component by one method, the only caller of the component registry, which throws
 * "Style %s is either unknown or not a component" for a type nobody draws (591 LX/05Nq;->A00, 589
 * LX/05Pd;->A00). It unwraps wrapper nodes first, hands back an empty component for a node marked
 * gone (its visibility string, "GONE"), and only then asks the registry. The hook asks
 * TemplateButtons about the node right before the registry call, and for a button whose tap sends a
 * friend request, follows or unfollows it jumps to that same empty component, so the button draws
 * nothing whichever way its node was reached. The row around it is drawn by its own call and stays.
 */

internal const val NOT_A_COMPONENT = "Style %s is either unknown or not a component. Either implement the undefined " +
    "style or check that your tree has a component where the client expects it"
internal const val TEMPLATE_LEFT_OUT = "$TEMPLATE_BUTTONS->leftOut(Ljava/lang/Object;)Z"

/**
 * Where the component builder asks its registry: [load] loads the registry, [ask] is the call,
 * [node] the register holding the node it asks about, [scratch] the register the load writes (free
 * right before it), and [empty] makes the empty component a gone node gets.
 */
internal class ComponentSite(val load: Int, val ask: Int, val node: Int, val scratch: Int, val empty: Int)

/** [holder]'s registry call and the empty component it jumps to for a gone node, or null unless each is one. */
internal fun componentSite(holder: Method): ComponentSite? {
    val code = holder.templateCode()
    val asks = code.indices.filter { at ->
        interfaceCall(code[at])?.let {
            it.returnType == holder.returnType && it.parameterTypes.map(Any::toString) == holder.templateParameters()
        } == true
    }
    val ask = asks.singleOrNull() ?: return null
    val call = code[ask] as? FiveRegisterInstruction ?: return null
    if (call.registerCount != 4) return null
    val load = ask - 1
    val loaded = code.getOrNull(load)?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? TwoRegisterInstruction ?: return null
    val context = firstParameterRegister(holder)
    if (loaded.registerA != call.registerC || call.registerD != context) return null
    // The empty component: one static method taking only the context, called where the unwrapping
    // finds no node and again where a gone node jumps.
    val contextType = holder.templateParameters().first()
    val empties = code.indices.filter { at ->
        val made = code[at]
        made.opcode == Opcode.INVOKE_STATIC && (made as FiveRegisterInstruction).registerCount == 1 &&
            made.registerC == context && code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT &&
            ((made as ReferenceInstruction).reference as MethodReference).parameterTypes.map(Any::toString) == listOf(contextType)
    }
    if (empties.map { ((code[it] as ReferenceInstruction).reference as MethodReference).toString() }.distinct().size != 1) return null
    val address = templateAddresses(code)
    val indexOf = code.indices.associateBy { address[it] }
    val gone = code.indices.firstOrNull { code[it].opcode == Opcode.IF_EQ }
        ?.let { indexOf[address[it] + (code[it] as OffsetInstruction).codeOffset] } ?: return null
    if (gone !in empties || gone < ask) return null
    return ComponentSite(load, ask, call.registerE, loaded.registerA, gone)
}

/**
 * Has the component builder ask TemplateButtons about each node right before its registry call and
 * draw the empty component for a button whose tap sends a friend request, follows or unfollows
 * (#778). Refuses unless the builder, its registry call and its empty component are each found once.
 */
internal fun hideTemplateComponents(dex: TemplateDex = PatcherTemplateDex) {
    val holders = dex.classesLoading(NOT_A_COMPONENT).flatMap { owner -> owner.methods.filter { holdsString(it, NOT_A_COMPONENT) } }
    val holder = holders.singleOrNull()
        ?: refuseTemplates("expected one method throwing for an unknown native template component, found ${holders.size}")
    val site = componentSite(holder)
        ?: refuseTemplates("${holder.definingClass}->${holder.name} has no one registry call after an empty component")
    val method = mutableClassDefBy(holder.definingClass).findMutableMethodOf(holder)
    method.addInstructionsAtControlFlowLabel(
        site.load,
        """
            invoke-static { v${site.node} }, $TEMPLATE_LEFT_OUT
            move-result v${site.scratch}
            if-nez v${site.scratch}, :gone
        """,
        ExternalLabel("gone", method.getInstruction(site.empty)),
    )
}

/*
 * Which way a search row draws (#778, the third S22 pass, 2026-12-28). With both hooks above in, the
 * People tab of 591 still showed Add friend on every person, and not one template node of a search
 * row reached leftOut, which would have named its tap in the Debug log. Facebook's native template
 * container (FBNTContainerComponentSpec, 591 LX/05Ne;->A17) asks its model for a Bloks payload first
 * and draws that as Bloks when there is one, and draws a native template only when there's none, so
 * the rows most likely take the Bloks way, where a button's tap is a script and no template action.
 * The hook hands TemplateButtons the payload right after the container reads it, so the Debug log
 * says which way each container drew, and a device run with search open settles which one to cut.
 */

internal const val TEMPLATE_CONTAINER_LAYOUT = "FBNTContainerComponentSpec.onCreateLayout"
internal const val TEMPLATE_CONTAINER_NOW_NT = "Was a NT-as-Bloks view, now NT:"
internal const val TEMPLATE_CONTAINER_DRAWN = "$TEMPLATE_BUTTONS->containerDrawn(Ljava/lang/Object;)V"

/**
 * Where [method], the container's layout, tests its Bloks payload: the index of the if-eqz that skips
 * to the native template way, and the register it tests, or null unless there's one such test. The
 * test reads the answer of an interface call taking nothing, and lands a few instructions before the
 * message Facebook logs when a view drawn as Bloks comes back as a native template.
 */
internal fun containerBranch(method: Method): Pair<Int, Int>? {
    val code = method.templateCode()
    val nowNt = code.indices.singleOrNull { loadsTemplateString(code[it], TEMPLATE_CONTAINER_NOW_NT) } ?: return null
    val address = templateAddresses(code)
    val indexOf = code.indices.associateBy { address[it] }
    val tests = code.indices.filter { at ->
        val test = code[at]
        if (test.opcode != Opcode.IF_EQZ || at < 2) return@filter false
        val target = indexOf[address[at] + (test as OffsetInstruction).codeOffset] ?: return@filter false
        if (target > nowNt || nowNt - target > 4) return@filter false
        val register = (test as OneRegisterInstruction).registerA
        val result = code[at - 1].takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        result?.registerA == register &&
            interfaceCall(code[at - 2])?.let { it.parameterTypes.isEmpty() && it.returnType.startsWith("L") } == true
    }
    val at = tests.singleOrNull() ?: return null
    return at to (code[at] as OneRegisterInstruction).registerA
}

/**
 * Has the native template container hand TemplateButtons its Bloks payload, or null, right before it
 * picks a way to draw (#778). Refuses unless the container's layout and its test are each found once.
 */
internal fun probeTemplateContainers(dex: TemplateDex = PatcherTemplateDex) {
    val holders = dex.classesLoading(TEMPLATE_CONTAINER_LAYOUT)
        .flatMap { owner -> owner.methods.filter { holdsString(it, TEMPLATE_CONTAINER_LAYOUT) } }
    val holder = holders.singleOrNull()
        ?: refuseTemplates("expected one native template container layout, found ${holders.size}")
    val (at, register) = containerBranch(holder)
        ?: refuseTemplates("${holder.definingClass}->${holder.name} has no one test of a Bloks payload")
    val call = if (register <= 15) {
        "invoke-static { v$register }, $TEMPLATE_CONTAINER_DRAWN"
    } else {
        "invoke-static/range { v$register .. v$register }, $TEMPLATE_CONTAINER_DRAWN"
    }
    mutableClassDefBy(holder.definingClass).findMutableMethodOf(holder).addInstructionsAtControlFlowLabel(at, call)
}
