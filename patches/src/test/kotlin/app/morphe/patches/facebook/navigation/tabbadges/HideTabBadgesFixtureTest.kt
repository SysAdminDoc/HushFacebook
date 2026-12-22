/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.tabbadges

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.search.branchTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide tab badges' launcher anchor on every Facebook build the bundle declares: the generic launcher
 * badge writer names itself, its one interface declares the badge write and getAnalyticsName, and
 * the twelve launcher families' writers implement it, each naming itself. Then the patch on those
 * classes: every writer's write hands its count to the extension first and writes what comes back.
 * The tab half shares Hide the Reels tab dot's count hook, which HideReelsTabDotFixtureTest holds.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HideTabBadgesFixtureTest {
    private val families = listOf(
        "Generic", "Samsung", "Honor", "Htc", "Huawei", "Motorola", "Oppo", "Sony", "Transsion", "Vivo",
        "Xiaomi", "Zte",
    ).map { "$it$BADGER_SUFFIX" }

    /** The writer interface and every class implementing it, the extension's left out. */
    private fun writerClasses(bundle: java.io.File): Pair<ClassDef, List<ClassDef>> {
        val generic = FixtureDex.classesHolding(bundle, GENERIC_BADGER).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        assertEquals("${bundle.name}: classes naming \"$GENERIC_BADGER\"", 1, generic.size)
        val contract = generic.single().interfaces.single()
        val writerInterface = FixtureDex.classes(bundle, setOf(contract))[contract]
            ?: throw AssertionError("${bundle.name} has no $contract")
        val writers = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (contract in classDef.interfaces) writers += ImmutableClassDef.of(classDef)
            }
        }
        return writerInterface to writers
    }

    @Test
    fun `each declared build has the twelve launcher writers, and the extension goes first in each`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val (writerInterface, writers) = writerClasses(bundle)
                assertEquals("$name: badge writes the interface declares", 1, writerInterface.methods.count(::isBadgeWrite))
                assertEquals("$name: the launcher writers", families.sorted(), writers.map { badgerName(it) }.sortedBy { it })

                val worker = FixtureDex.classesHolding(bundle, "cdn_sparkle_controller_build_failed").single()
                // 591's Android 9 worker asks a string table for "tab_bar".
                val tables = FixtureDex.classesHolding(bundle, "tab_bar").filter { it.methods.any(::isStringTable) }
                val context = PatchContexts.of((writers + writerInterface + worker + tables + ExtensionDex.classDef(SETTINGS_STATUS))
                    .distinctBy { it.type })
                hideTabBadgesPatch.execute(context)

                // The animation has its own eligibility bit, independent of a tab's unread count.
                val originalRun = worker.methods.single { it.name == "run" }.implementation!!.instructions.toList()
                val firstTest = originalRun.indexOfFirst { it.opcode == Opcode.IF_EQZ }
                val output = context.mutableClassDefBy(worker.type).methods.single { it.name == "run" }
                    .implementation!!.instructions.toList()
                val decision = output[firstTest]
                assertEquals("$name: the tab animation starts despite the switch", Opcode.INVOKE_STATIC_RANGE, decision.opcode)
                assertEquals("$TAB_BADGES->allowSparkle(Z)Z",
                    ((decision as ReferenceInstruction).reference as MethodReference).toString())
                val reg = (originalRun[firstTest] as OneRegisterInstruction).registerA
                assertEquals(reg, (decision as RegisterRangeInstruction).startRegister)
                assertEquals(1, decision.registerCount)
                assertEquals(Opcode.MOVE_RESULT, output[firstTest + 1].opcode)
                assertEquals(reg, (output[firstTest + 1] as OneRegisterInstruction).registerA)
                assertEquals(Opcode.IF_EQZ, output[firstTest + 2].opcode)
                assertEquals(Opcode.RETURN_VOID, output[branchTarget(output, firstTest + 2)!!].opcode)
                assertEquals(originalRun.map { it.opcode }, output.take(firstTest).map { it.opcode } +
                    output.drop(firstTest + 2).map { it.opcode })

                for (writer in writers) {
                    val write = writer.methods.single(::isBadgeWrite)
                    val original = write.implementation!!.instructions.toList()
                    val patched = context.mutableClassDefBy(writer.type).methods
                        .single { it.name == write.name && isBadgeWrite(it) }.implementation!!
                    val code = patched.instructions.toList()
                    val count = patched.registerCount - 1
                    val first = code[0]
                    assertTrue("$name ${badgerName(writer)} ${writer.type}->${write.name}: the first instruction is " +
                        code.take(4).map { it.opcode } + ", registers ${patched.registerCount}",
                        first is RegisterRangeInstruction)
                    assertEquals("$name ${badgerName(writer)}: the first call", ICON_COUNT,
                        ((first as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name ${badgerName(writer)}: the count is handed over", count,
                        (first as RegisterRangeInstruction).startRegister)
                    assertEquals("$name ${badgerName(writer)}: one register handed over", 1, first.registerCount)
                    assertEquals("$name ${badgerName(writer)}: the answer", Opcode.MOVE_RESULT, code[1].opcode)
                    assertEquals("$name ${badgerName(writer)}: the answer replaces the count", count,
                        (code[1] as OneRegisterInstruction).registerA)
                    assertEquals("$name ${badgerName(writer)}: Facebook's write is kept after the hook",
                        original.size + 2, code.size)
                }

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "tabBadges" }
                assertEquals("$name: SettingsStatus.tabBadges() isn't switched on", 1,
                    (status.implementation!!.instructions.first() as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build hands the arrow's count in Menu to the extension first`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = FixtureDex.classesHolding(bundle, PROFILE_SWITCHER)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val constructor = profileSwitcherConstructor()
                val owner = classes.single { it.type == constructor.definingClass }
                val implementation = constructor.implementation!!
                val original = implementation.instructions.toList()
                val inputs = 1 + constructor.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
                val count = implementation.registerCount - inputs + switcherCountParameter(constructor)
                // Positive control: the int is kept in a field the render reads, the count it caps at "9+".
                val kept = original.single { it.opcode == Opcode.IPUT && (it as TwoRegisterInstruction).registerA == count }
                val field = (kept as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the count's field is the switcher's own", owner.type, field.definingClass)
                val render = owner.methods.single { it.name == "render" }
                assertTrue("$name: the render doesn't read the count", render.implementation!!.instructions.any {
                    it.opcode == Opcode.IGET && ((it as ReferenceInstruction).reference as FieldReference).name == field.name
                })

                hookProfileSwitcherCount()
                val code = context.mutableClassDefBy(owner.type).methods
                    .single { it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == constructor.parameterTypes.map(CharSequence::toString) }
                    .implementation!!.instructions.toList()
                val first = code[0]
                assertTrue("$name: the first instruction is ${code.take(3).map { it.opcode }}", first is RegisterRangeInstruction)
                assertEquals("$name: the first call", SWITCHER_COUNT, ((first as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the count is handed over", count, (first as RegisterRangeInstruction).startRegister)
                assertEquals("$name: one register handed over", 1, first.registerCount)
                assertEquals("$name: the answer", Opcode.MOVE_RESULT, code[1].opcode)
                assertEquals("$name: the answer replaces the count", count, (code[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode }, code.drop(2).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the hooks`() {
        for (reference in listOf(ICON_COUNT, SWITCHER_COUNT, "$TAB_BADGES->allowSparkle(Z)Z")) {
            val type = reference.substringBefore("->")
            val name = reference.substringAfter("->").substringBefore("(")
            val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == name }
            assertNotNull("the extension has no TabBadges.$name", hook)
            assertEquals("$name's shape", reference,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }
}
