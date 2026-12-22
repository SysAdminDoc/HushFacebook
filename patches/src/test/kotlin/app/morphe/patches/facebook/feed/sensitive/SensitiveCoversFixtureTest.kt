/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.sensitive

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.facebook.downloads.video.GRAPHQL_MEDIA
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skip sensitive content covers (#768) on every declared Facebook build: one class reads a post's
 * warning for every surface and one check adds the older flags, Facebook's own category names cover
 * the ones the extension skips, and the patch, run on those classes, asks the extension at both.
 */
class SensitiveCoversFixtureTest {
    private val list = "Lcom/google/common/collect/ImmutableList;"

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Method.strings() = body().mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }

    /** Where the jump at [at] lands. */
    private fun landing(code: List<Instruction>, at: Int): Int {
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        return addresses.indexOf(addresses[at] + (code[at] as OffsetInstruction).codeOffset)
    }

    private fun isStaticCheck(method: Method, answer: String) = AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType == answer && method.parameterTypes.map { it.toString() } == listOf(GRAPHQL_MEDIA)

    /** The classes the patch reads in [bundle], and the warning's interface. */
    private fun classesRead(bundle: File): Pair<String, Set<ClassDef>> {
        val name = bundle.name
        val logs = FixtureDex.methodsNaming(bundle, READS_THE_CATEGORY)
        assertEquals("$name: methods logging a cover's category", 1, logs.size)
        val runs = FixtureDex.methodsNaming(bundle, TRIGGER_CHECK)
        assertEquals("$name: methods running a cover's button", 1, runs.size)
        assertEquals("$name: which reads both of a button's names", runs.map { it.toString() },
            FixtureDex.methodsNaming(bundle, ELEMENT_CHECK).map { it.toString() })

        val called = (logs + runs).flatMap { it.body() }.mapNotNull { it.called() }
        val owners = FixtureDex.classes(bundle, (called.map { it.definingClass } + logs[0].definingClass + runs[0].definingClass).toSet())
        // Every enum an interface here can answer with, the kind of cover and what a button does among them.
        val answers = owners.values.filter { AccessFlags.INTERFACE.isSet(it.accessFlags) }
            .flatMap { it.methods }.map { it.returnType }.filter { it.startsWith("L") }.toSet()
        val enums = FixtureDex.classes(bundle, answers).values.filter { it.superclass == "Ljava/lang/Enum;" }

        val warning = owners.values.single { AccessFlags.INTERFACE.isSet(it.accessFlags) &&
            it.methods.any { getter -> getter.returnType == list } && enumOf(it, enums, BLOCKED_KIND) != null }.type
        val hubs = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == warning } }) { isStaticCheck(it, warning) }
            .map { it.definingClass }.toSet()
        assertEquals("$name: classes reading a warning from a post's media: $hubs", 1, hubs.size)
        val hub = FixtureDex.classes(bundle, hubs).values.single()
        val asking = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == hub.type } }) {
            it.definingClass != hub.type && isStaticCheck(it, "Z") && it.body().any { step -> step.called()?.definingClass == hub.type }
        }.map { it.definingClass }.toSet()
        val callers = FixtureDex.classes(bundle, asking).values
        return warning to (owners.values + enums + hub + callers + ExtensionDex.classDef(SENSITIVE_COVERS_CLASS))
            .distinctBy { it.type }.toSet()
    }

    /** The enum with [constant] that [owner], an interface, answers with. */
    private fun enumOf(owner: ClassDef, enums: Collection<ClassDef>, constant: String): String? =
        owner.methods.map { it.returnType }.firstOrNull { type -> enums.any { it.type == type && isEnumWith(it, constant) } }

    @Test
    fun `each declared build reads a post's warning in one place, and the patch goes in there`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val (warning, classes) = classesRead(bundle)
                assertCategories(bundle.name, classes)
                val before = classes.flatMap { it.methods }.associate { it.toString() to it.body() }
                val context = PatchContexts.of(classes)
                val checks = with(context) {
                    coverChecks(coverGetters().warning).also { skipSensitiveCovers() }
                }
                assertHolds(bundle.name, context, checks, before)
                assertFlags(bundle.name, context, checks, before)
                assertStubs(bundle.name, context, warning, checks)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The names the extension skips are ones this build's own enum of categories has, spelled the same. */
    private fun assertCategories(name: String, classes: Set<ClassDef>) {
        val skipped = ExtensionDex.classDef(SENSITIVE_COVERS_CLASS).methods.single { it.name == "<clinit>" }.strings()
            .filter { text -> text.all { it.isUpperCase() || it == '_' } }
        assertEquals("the categories the extension skips", 11, skipped.size)
        val known = classes.filter { isEnumWith(it, A_CATEGORY) }.map { it.methods.single { method -> method.name == "<clinit>" }.strings() }
        assertTrue("$name: no enum of categories", known.isNotEmpty())
        for (category in skipped) assertTrue("$name: Facebook has no $category", known.all { category in it })
    }

    /** The yes is the extension's answer, given the object that holds the warning, and the no is as it was. */
    private fun assertHolds(name: String, context: BytecodePatchContext, checks: CoverChecks, before: Map<String, List<Instruction>>) {
        val stock = before.getValue(checks.holds.toString())
        val code = context.mutableClassDefBy(checks.holds.definingClass).methods.single { it.toString() == checks.holds.toString() }.body()
        val asked = code.indexOfFirst { it.called()?.definingClass == SENSITIVE_COVERS_CLASS }
        assertEquals("$name: the extension is asked", "$SENSITIVE_COVERS_CLASS->stays(Ljava/lang/Object;)I", code[asked].called().toString())
        val holder = (code[asked - 2] as OneRegisterInstruction).registerA
        assertEquals("$name: right after the warning's object is found", listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.IF_EQZ),
            code.subList(asked - 2, asked).map { it.opcode })
        assertEquals("$name: about that object", listOf(holder, 1),
            (code[asked] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
        assertEquals("$name: and answers for the check", listOf(Opcode.MOVE_RESULT, Opcode.RETURN), code.subList(asked + 1, asked + 3).map { it.opcode })
        assertEquals("$name: in the register it returns", listOf(holder, holder), code.subList(asked + 1, asked + 3).map { (it as OneRegisterInstruction).registerA })
        assertEquals("$name: the rest is as it was", stock.map { it.opcode }.toMutableList().apply { removeAt(asked) },
            code.map { it.opcode }.toMutableList().apply { subList(asked, asked + 2).clear() })
        assertEquals("$name: no warning still answers no", landing(stock, asked - 1) + 1, landing(code, asked - 1))
    }

    /** The older flags are read only when the extension doesn't skip the post. */
    private fun assertFlags(name: String, context: BytecodePatchContext, checks: CoverChecks, before: Map<String, List<Instruction>>) {
        val stock = before.getValue(checks.mediaCovered.toString())
        val method = context.mutableClassDefBy(checks.mediaCovered.definingClass).methods.single { it.toString() == checks.mediaCovered.toString() }
        val code = method.body()
        assertEquals("$name: the extension is asked first", "$SENSITIVE_COVERS_CLASS->mediaSkips(Ljava/lang/Object;)I", code[0].called().toString())
        assertEquals("$name: about the media", method.implementation!!.registerCount - 1, (code[0] as RegisterRangeInstruction).startRegister)
        assertEquals("$name: a yes answers no", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN),
            code.subList(1, 5).map { it.opcode })
        assertEquals("$name: a no goes on to Facebook's own check", 5, landing(code, 2))
        assertEquals("$name: which is as it was", stock.map { it.opcode }, code.drop(5).map { it.opcode })
    }

    /** Each stub asks the getter it's named for, of the interface that has it. */
    private fun assertStubs(name: String, context: BytecodePatchContext, warning: String, checks: CoverChecks) {
        val covers = context.mutableClassDefBy(SENSITIVE_COVERS_CLASS)
        fun asks(stub: String): MethodReference {
            val code = covers.methods.single { it.name == stub }.body()
            val call = code[1].called()!!
            assertEquals("$name: $stub hands its object over as what it is", call.definingClass,
                (code[0] as ReferenceInstruction).reference.toString().takeIf { stub != "isCovered" } ?: call.definingClass)
            assertTrue("$name: $stub answers with it", code[3].opcode == Opcode.RETURN_OBJECT || code[3].opcode == Opcode.RETURN)
            return call
        }
        val category = asks("categoryOf")
        val kind = asks("kindOf")
        val buttons = asks("buttonsOf")
        assertEquals("$name: a warning's getters", listOf(warning, warning, warning), listOf(category, kind, buttons).map { it.definingClass })
        assertEquals("$name: the category is a name, the buttons a list", listOf("Ljava/lang/String;", list), listOf(category.returnType, buttons.returnType))
        val trigger = asks("triggerOf")
        val element = asks("elementOf")
        val action = asks("actionOf")
        assertEquals("$name: a button's getters", setOf(trigger.definingClass), setOf(element.definingClass, action.definingClass))
        assertTrue("$name: a button isn't a warning", trigger.definingClass != warning)
        assertTrue("$name: a button's two names are read apart", trigger.name != element.name)
        assertEquals("$name: the warning", warning, asks("warningOf").returnType)
        assertEquals("$name: the check itself", checks.covered.toString(), asks("isCovered").toString())
    }
}
