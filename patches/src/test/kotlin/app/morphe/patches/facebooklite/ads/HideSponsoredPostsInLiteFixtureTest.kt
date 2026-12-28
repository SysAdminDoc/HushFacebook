/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.ads

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide sponsored posts in Lite on each declared Facebook Lite APK, unpacked the way Hush Unpacker
 * unpacks it. Every name the hook reads is Redex's and differs between the arm64 and armeabi-v7a
 * builds, so each is found again here from the APK, and the hook has to land the same way on both:
 * nine instructions at the top of the feed unit's getHeight(), both skips onto its own first
 * instruction, and the rest of it as it was, its branches moved by nine. The labelled ads (#791)
 * get one call at the top of the feed list's layout and stubs that read what was found.
 */
class HideSponsoredPostsInLiteFixtureTest {
    @Test
    fun `the hook lands at the top of the feed unit's getHeight on every declared Lite build`() {
        val checked = mutableSetOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val context = PatchContexts.of(classesOf(apk))
            val sites = hideLiteSponsoredUnits()

            assertEquals("$name: Lite's SPONSORED category number", 5, sites.sponsoredCode)
            assertEquals("$name: the category is text", "Ljava/lang/String;", sites.categoryField.type)
            assertEquals("$name: the unit holds the class the category sits on", sites.categoryField.definingClass, sites.metadataField.type)

            val original = sites.getHeight.implementation!!.instructions.toList()
            val method = context.mutableClassDefBy(sites.unitClass).methods.single {
                it.name == "getHeight" && it.parameterTypes.isEmpty() && it.returnType == "I"
            }
            val patched = method.implementation!!.instructions.toList()
            val p0 = method.implementation!!.registerCount - 1
            assertEquals("$name: no registers added", sites.getHeight.implementation!!.registerCount, p0 + 1)
            assertEquals("$name: nine instructions in front", original.size + HOOK, patched.size)

            assertField(name, patched[0], Opcode.IGET_OBJECT, 0, p0, sites.metadataField)
            assertBranch(name, patched, 1, Opcode.IF_EQZ, 0)
            assertField(name, patched[2], Opcode.IGET_OBJECT, 0, 0, sites.categoryField)
            assertTrue("$name: the number is a constant", patched[3] is NarrowLiteralInstruction)
            assertEquals("$name: the number goes in v1", 1, (patched[3] as OneRegisterInstruction).registerA)
            assertEquals("$name: the number", 5, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
            val call = patched[4] as FiveRegisterInstruction
            assertEquals("$name: the hook", Opcode.INVOKE_STATIC, patched[4].opcode)
            assertEquals("$name: the hook", LITE_HIDE_SPONSORED, ((patched[4] as ReferenceInstruction).reference as MethodReference).let {
                "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}"
            })
            assertEquals("$name: the hook's arguments", listOf(0, 1), listOf(call.registerC, call.registerD).take(call.registerCount))
            assertEquals("$name: the hook's answer", Opcode.MOVE_RESULT, patched[5].opcode)
            assertEquals("$name: the hook's answer", 0, (patched[5] as OneRegisterInstruction).registerA)
            assertBranch(name, patched, 6, Opcode.IF_EQZ, 0)
            assertEquals("$name: a yes answers 0", Opcode.CONST_4, patched[7].opcode)
            assertEquals("$name: a yes answers 0", 0, (patched[7] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$name: a yes answers 0", Opcode.RETURN, patched[8].opcode)
            assertEquals("$name: a yes answers 0", 0, (patched[8] as OneRegisterInstruction).registerA)

            // getHeight() itself, untouched after the hook. Stock code never reads v0 or v1 before
            // it writes them: they hold nothing on entry.
            assertEquals("$name: the stock code follows", original.map { kind(it.opcode) },
                patched.drop(HOOK).map { kind(it.opcode) })
            assertEquals("$name: the stock branches land where they did",
                branchTargets(original).map { (at, to) -> at + HOOK to to + HOOK }.toMap(),
                branchTargets(patched).filterKeys { it >= HOOK })
            checked += name.removePrefix("facebook-lite-${AppCompatibilities.FACEBOOK_LITE_TARGET_VERSION}-")
                .removeSuffix("-storeless.apk")
        }
        val declared = AppCompatibilities.facebookLite().single().targets.flatMap { it.versionCodes.orEmpty().keys }
            .map { it.name.lowercase().replace('_', '-') }.toSet()
        assertEquals("a declared Lite build has no fixture", declared, checked)
    }

    @Test
    fun `the feed list's layout asks about labelled ads first on every declared Lite build`() {
        val checked = mutableSetOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val context = PatchContexts.of(classesOf(apk) + liteExtensionClass(LITE_LABELS_CLASS))
            val unitClass = findLiteSponsoredSites().unitClass
            val stock = findLiteFeedTree(unitClass)
            val original = stock.layout.implementation!!.instructions.toList()
            val tree = hookLiteFeedLayout(unitClass)
            fillLiteFeedStubs(tree)

            // The finds hold together: every field sits on the node, the parent is a tree, and the
            // layout belongs to a node.
            val fields = listOf(tree.id, tree.group, tree.height, tree.hidden, tree.parent)
            assertEquals("$name: the fields' class", setOf(tree.node), fields.map { it.definingClass }.toSet())
            assertEquals("$name: the fields' types", listOf("S", "I", "I", "Z", tree.tree), fields.map { it.type })
            assertTrue("$name: the layout is a node's", tree.node in superclassChain(tree.layout.definingClass).toList())

            val layout = context.mutableClassDefBy(tree.layout.definingClass).methods.single {
                it.name == tree.layout.name && it.parameterTypes.isEmpty() && it.returnType == "V"
            }
            val patched = layout.implementation!!.instructions.toList()
            val p0 = layout.implementation!!.registerCount - 1
            assertEquals("$name: one call in front", original.size + 1, patched.size)
            assertEquals("$name: the call", Opcode.INVOKE_STATIC_RANGE, patched[0].opcode)
            assertEquals("$name: the call passes the list", p0 to 1,
                (patched[0] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
            assertEquals("$name: the call", LITE_LAYING_OUT, ((patched[0] as ReferenceInstruction).reference as MethodReference).let {
                "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}"
            })
            assertEquals("$name: the layout follows", original.map { kind(it.opcode) }, patched.drop(1).map { kind(it.opcode) })
            assertEquals("$name: the layout's branches land where they did",
                branchTargets(original).map { (at, to) -> at + 1 to to + 1 }.toMap(), branchTargets(patched))

            // Each stub reads what was found, in its own parameter registers.
            val stubs = context.mutableClassDefBy(LITE_LABELS_CLASS).methods
            fun body(stub: String): List<Step> = stubs.single { it.name == stub }.let { method ->
                val code = method.implementation!!.instructions.toList()
                val first = method.implementation!!.registerCount - method.parameterTypes.size
                code.take(code.indexOfFirst { it.opcode in RETURNS } + 1).map { it.step(first) }
            }
            fun read(opcode: Opcode, into: String, from: String, field: FieldReference) =
                Step(opcode, listOf(into, from), "${field.definingClass}->${field.name}:${field.type}")
            fun cast(type: String) = Step(Opcode.CHECK_CAST, listOf("p0"), type)
            val returnP0 = Step(Opcode.RETURN, listOf("p0"), null)
            assertEquals("$name: isLiteComponent",
                listOf(Step(Opcode.INSTANCE_OF, listOf("p0", "p0"), tree.node), returnP0), body("isLiteComponent"))
            assertEquals("$name: isLiteText", listOf(Step(Opcode.INSTANCE_OF, listOf("p0", "p0"), tree.text), returnP0), body("isLiteText"))
            assertEquals("$name: componentId",
                listOf(cast(tree.node), read(Opcode.IGET_SHORT, "p0", "p0", tree.id), returnP0), body("componentId"))
            assertEquals("$name: componentGroup",
                listOf(cast(tree.node), read(Opcode.IGET, "p0", "p0", tree.group), returnP0), body("componentGroup"))
            assertEquals("$name: componentHeight",
                listOf(cast(tree.node), read(Opcode.IGET, "p0", "p0", tree.height), returnP0), body("componentHeight"))
            assertEquals("$name: componentParent", listOf(
                cast(tree.node), read(Opcode.IGET_OBJECT, "p0", "p0", tree.parent), Step(Opcode.RETURN_OBJECT, listOf("p0"), null),
            ), body("componentParent"))
            assertEquals("$name: hideComponent", listOf(
                cast(tree.node), read(Opcode.IPUT_BOOLEAN, "p1", "p0", tree.hidden), read(Opcode.IPUT, "p2", "p0", tree.height),
                Step(Opcode.RETURN_VOID, emptyList(), null),
            ), body("hideComponent"))
            checked += name.removePrefix("facebook-lite-${AppCompatibilities.FACEBOOK_LITE_TARGET_VERSION}-")
                .removeSuffix("-storeless.apk")
        }
        val declared = AppCompatibilities.facebookLite().single().targets.flatMap { it.versionCodes.orEmpty().keys }
            .map { it.name.lowercase().replace('_', '-') }.toSet()
        assertEquals("a declared Lite build has no fixture", declared, checked)
    }

    /** One instruction: its opcode, its registers (named pN from a stub's first parameter) and what it refers to. */
    private data class Step(val opcode: Opcode, val registers: List<String>, val reference: String?)

    private fun Instruction.step(first: Int): Step {
        fun named(register: Int) = if (register >= first) "p${register - first}" else "v$register"
        val registers = when (this) {
            is TwoRegisterInstruction -> listOf(named(registerA), named(registerB))
            is OneRegisterInstruction -> listOf(named(registerA))
            else -> emptyList()
        }
        val reference = when (val ref = (this as? ReferenceInstruction)?.reference) {
            null -> null
            is FieldReference -> "${ref.definingClass}->${ref.name}:${ref.type}"
            is TypeReference -> ref.type
            else -> ref.toString()
        }
        return Step(opcode, registers, reference)
    }

    /** A class of the Lite extension, as the bundle carries it. */
    private fun liteExtensionClass(type: String): ClassDef {
        val bytes = javaClass.classLoader.getResourceAsStream("extensions/facebooklite.mpe")?.use { it.readBytes() }
            ?: throw AssertionError("extensions/facebooklite.mpe is not on the test classpath")
        return DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)).classes.firstOrNull { it.type == type }
            ?: throw AssertionError("extensions/facebooklite.mpe holds no $type")
    }

    private fun classesOf(apk: File): List<ClassDef> {
        val classes = mutableListOf<ClassDef>()
        ZipFile(apk).use { zip ->
            val dexes = zip.entries().toList().filter { DEX.matches(it.name) }
                .sortedBy { it.name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1 }
            assertTrue("${apk.name}: holds the unpacked dex, classes2.dex and up", dexes.any { it.name == "classes2.dex" })
            for (entry in dexes) {
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                classes += DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)).classes
            }
        }
        return classes
    }

    private fun assertField(name: String, instruction: Instruction, opcode: Opcode, into: Int, from: Int, field: FieldReference) {
        assertEquals("$name: $field read", opcode, instruction.opcode)
        val read = instruction as TwoRegisterInstruction
        assertEquals("$name: $field read into", into, read.registerA)
        assertEquals("$name: $field read from", from, read.registerB)
        val reference = (instruction as ReferenceInstruction).reference as FieldReference
        assertEquals("$name: the field read", "${field.definingClass}->${field.name}:${field.type}",
            "${reference.definingClass}->${reference.name}:${reference.type}")
    }

    /** A skip at [at] on [register] that lands on getHeight()'s own first instruction. */
    private fun assertBranch(name: String, code: List<Instruction>, at: Int, opcode: Opcode, register: Int) {
        assertEquals("$name: the skip at $at", opcode, code[at].opcode)
        assertEquals("$name: the skip at $at tests", register, (code[at] as OneRegisterInstruction).registerA)
        assertEquals("$name: the skip at $at lands on getHeight()'s own code", HOOK, branchTargets(code)[at])
    }

    /** A goto an insert widened, read as the goto it was. */
    private fun kind(opcode: Opcode): Opcode = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    /** The index each branch of [code] jumps to, by the branch's index. */
    private fun branchTargets(code: List<Instruction>): Map<Int, Int> {
        var address = 0
        val addresses = code.map { instruction -> address.also { address += instruction.codeUnits } }
        return code.withIndex().filter { it.value is OffsetInstruction && it.value.opcode != Opcode.FILL_ARRAY_DATA }
            .associate { (index, branch) -> index to addresses.indexOf(addresses[index] + (branch as OffsetInstruction).codeOffset) }
    }

    private companion object {
        const val HOOK = 9
        val RETURNS = setOf(Opcode.RETURN, Opcode.RETURN_OBJECT, Opcode.RETURN_VOID)
        val DEX = Regex("""classes\d*\.dex""")
    }
}
