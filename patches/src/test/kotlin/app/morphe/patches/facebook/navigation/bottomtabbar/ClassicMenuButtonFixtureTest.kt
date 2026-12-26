/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.settings.WORDMARK_NAVIGATION_BAR
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Menu buttons with Classic Home and Menu tabs on, on each declared Facebook build (#724).
 *
 * Facebook sets its sliding Menu panel up, and hands the Menu buttons the panel's opener, only while
 * no Menu tab is on the bar. With Classic tabs' Menu tab the Reels header's Menu button read a null
 * runnable and its tap ran nothing. Each read of that runnable goes through the extension, which hands back
 * an opener of the Menu tab where Facebook left none; the set-up records the main screen controller
 * whether or not it goes on; and the extension's tab switch is the controller's own. With Keep the
 * profile tab on there's no Menu tab, so Facebook's own Menu button goes in the top bar, left of the
 * logo. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ClassicMenuButtonFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Method.types() = parameterTypes.map(CharSequence::toString)

    private fun Instruction.method(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.field(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference

    private fun FieldReference.same(other: FieldReference) =
        definingClass == other.definingClass && name == other.name && type == other.type

    private fun Instruction.registers(): List<Int> = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

    @Test
    fun `each declared build hands the Menu buttons an opener of the Menu tab where Facebook leaves none`() = bundles { bundle ->
        val name = bundle.name
        val controllers = FixtureDex.classesHolding(bundle, SLIDING_PANEL_SET_UP)
        assertEquals("$name: classes holding the panel's set-up", 1, controllers.size)
        val controller = controllers.single()
        val handOut = controller.methods.single { holdsString(it, MENU_BUTTONS_HANDED) }
        val button = menuButtonField(handOut)

        // Every class that reads or writes the Menu buttons' runnable, in one pass.
        val users = mutableListOf<ClassDef>()
        val writers = mutableListOf<String>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                var uses = false
                for (method in classDef.methods) {
                    for (instruction in method.code()) {
                        val field = instruction.field() ?: continue
                        if (!field.same(button)) continue
                        uses = true
                        if (instruction.opcode == Opcode.IPUT_OBJECT) writers += "${classDef.type}->${method.name}"
                    }
                }
                if (uses && classDef.type != controller.type) users += ImmutableClassDef.of(classDef)
            }
        }
        // What made the button dead: only the hand-out fills it, and only the set-up calls the
        // hand-out, past its check for a Menu tab on the bar.
        assertEquals("$name: writers of $button", listOf("${controller.type}->${handOut.name}"), writers)
        val setUp = controller.methods.single { holdsString(it, SLIDING_PANEL_SET_UP) }
        assertTrue("$name: the set-up doesn't call the hand-out", setUp.code().any {
            it.method()?.let { call -> call.definingClass == controller.type && call.name == handOut.name } == true
        })

        val readers = (users + controller).flatMap { classDef -> classDef.methods.filter { method -> method.code().any {
            it.opcode == Opcode.IGET_OBJECT && it.field()?.same(button) == true
        } } }
        // One of them is a tap: it runs what it read.
        assertTrue("$name: no reader of $button runs it", readers.any { method ->
            val code = method.code()
            val read = code.filter { it.opcode == Opcode.IGET_OBJECT && it.field()?.same(button) == true }
                .map { (it as TwoRegisterInstruction).registerA }.toSet()
            code.any { call -> call.method()?.let { it.definingClass == "Ljava/lang/Runnable;" && it.name == "run" } == true &&
                call.registers().singleOrNull() in read }
        })

        val context = PatchContexts.of(listOf(controller) + users + ExtensionDex.classDef(CLASSIC_TABS))
        val sites = classicMenuSites()
        assertEquals("$name: the set-up's controller parameter", 3, sites.controllerParameter)
        assertEquals("$name: readers of $button", readers.map { "${it.definingClass}->${it.name}" }.sorted(),
            sites.readers.map { "${it.definingClass}->${it.name}" }.sorted())
        hookClassicMenuButton(sites)

        for (reader in sites.readers) {
            val code = context.mutableClassDefBy(reader.definingClass).methods
                .single { it.name == reader.name && it.types() == reader.types() && it.returnType == reader.returnType }
                .code()
            val reads = code.indices.filter { code[it].opcode == Opcode.IGET_OBJECT && code[it].field()?.same(button) == true }
            assertTrue("$name: ${reader.definingClass}->${reader.name} lost its read", reads.isNotEmpty())
            for (at in reads) {
                val register = (code[at] as TwoRegisterInstruction).registerA
                val where = "$name: ${reader.definingClass}->${reader.name} at $at"
                assertEquals("$where: the extension's call", CLASSIC_MENU_BUTTON, code[at + 1].method().toString())
                assertEquals("$where: the call's register", listOf(register), code[at + 1].registers())
                assertEquals("$where: the answer", Opcode.MOVE_RESULT_OBJECT, code[at + 2].opcode)
                assertEquals("$where: the answer's register", register, (code[at + 2] as OneRegisterInstruction).registerA)
            }
        }

        val patchedSetUp = context.mutableClassDefBy(controller.type).methods.single { it.name == setUp.name &&
            it.types() == setUp.types() }
        val first = patchedSetUp.code().first()
        val registers = patchedSetUp.implementation!!.registerCount
        val parameterWords = setUp.types().sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()
        assertEquals("$name: the set-up's first call", CLASSIC_CONTROLLERS, first.method().toString())
        assertEquals("$name: the controller's register", listOf(registers - parameterWords + 3), first.registers())

        val stub = context.mutableClassDefBy(CLASSIC_TABS).methods.single { it.name == CLASSIC_SHOW_TAB }.code()
        assertEquals("$name: the tab switch stub", listOf(Opcode.CHECK_CAST, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.MOVE_RESULT,
            Opcode.RETURN), stub.take(4).map { it.opcode })
        assertEquals("$name: the controller's tab switch", "${controller.type}->${sites.showTab.name}(JZ)Z",
            stub[1].method().toString())
    }

    /**
     * #724: older accounts have Menu as a button left of the logo and the profile as the last tab.
     * With Keep the profile tab on no Menu tab goes on the bar, and Facebook's top bar then makes
     * its Menu button (a check of the kept tabs ClassicTabsFixtureTest pins) and puts it at the bar's
     * start, before the logo's view goes in after it.
     */
    @Test
    fun `each declared build puts its top bar Menu button left of the logo`() = bundles { bundle ->
        val name = bundle.name
        val bar = FixtureDex.classes(bundle, setOf(WORDMARK_NAVIGATION_BAR)).getValue(WORDMARK_NAVIGATION_BAR)
        val entry = bar.methods.single { holdsString(it, "WordmarkNavigationBar.initSlidingPanelEntryButton") }
        val entryCode = entry.code()
        val adds = entryCode.indices.filter { entryCode[it].method()?.toString() == "Landroid/view/ViewGroup;->addView(Landroid/view/View;I)V" }
        assertEquals("$name: the Menu button's adds", 1, adds.size)
        val index = entryCode[adds.single()].registers().last()
        val set = entryCode.subList(0, adds.single()).last { (it as? OneRegisterInstruction)?.registerA == index &&
            it.opcode.setsRegister() }
        assertTrue("$name: the Menu button doesn't go in first: $set",
            set.opcode == Opcode.CONST_4 && (set as NarrowLiteralInstruction).narrowLiteral == 0)

        val contents = bar.methods.single { holdsString(it, "WordmarkNavigationBar.initContents") }.code()
        val made = contents.indexOfFirst { it.method()?.let { call -> call.definingClass == bar.type && call.name == entry.name &&
            call.parameterTypes.map(CharSequence::toString) == entry.types() } == true }
        val logo = contents.indexOfFirst {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "WordmarkNavigationBar#addWordmarkViewToLayout"
        }
        assertTrue("$name: the Menu button is made at $made, the logo goes in at $logo", made in 0 until logo)
        assertTrue("$name: the logo isn't added after the Menu button", contents.drop(logo).any {
            it.method()?.toString() == "Landroid/view/ViewGroup;->addView(Landroid/view/View;)V"
        })
    }
}
