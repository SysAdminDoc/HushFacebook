/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #721: the Create (+) button's menu stayed gray on AMOLED. Each popover menu is Facebook's popover
 * window, which inflates a flipper (a FrameLayout) with a background shape filled from the theme's
 * popover attribute, so on each declared build the window's setup has to hand that flipper to
 * AmoledTheme.popover right after it keeps it, and every popover window class has to get its
 * flipper from that one setup.
 *
 * Read from 591 (2026-12-25): `LX/0SYD;` shows itself in `A03(View, FbUserSession, 0SYD, Z)V`, which
 * writes dimAmount (0.1 for the Create menu), and its constructor calls `A05(0SYD)V`, which inflates
 * the flipper layout and keeps it in `A0I:LX/0R6n;`. The Create menu is `LX/0RIi;`, two classes down.
 * 589 (arm64) has the same in `LX/0W4l;`, `A04` and `A06`.
 */
class PopoverBackgroundFixtureTest {
    private val versions = Fixtures.versions()

    private fun bundles(version: String) = Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    @Test
    fun `the popover window hands its flipper to AmoledTheme, on each declared build`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in bundles(version)) {
                val name = bundle.name
                val shows = FixtureDex.methodsWhere(bundle, { true }, ::isPopoverShow)
                assertEquals("$name: one popover window shows itself writing dimAmount", 1, shows.map { it.definingClass }.toSet().size)
                val type = shows.first().definingClass
                val window = FixtureDex.classes(bundle, setOf(type)).getValue(type)
                val setup = window.methods.single { popoverFlipperStore(it) != null }
                val (store, flipper) = popoverFlipperStore(setup)!!
                val field = (setup.body()[store] as ReferenceInstruction).reference as FieldReference
                assertTrue("$name: the flipper ${field.type} is a FrameLayout", reaches(bundle, field.type, FRAME_LAYOUT))
                assertTrue("$name: the window's constructor sets up the flipper",
                    window.methods.any { it.name == "<init>" && it.body().any { call -> call.calls() == setup.signature() } })

                val context = PatchContexts.of(listOf(window))
                with(context) { hookPopoverBackgrounds() }
                val after = context.mutableClassDefBy(type).methods.single { it.signature() == setup.signature() }.body()
                val hooks = after.indices.filter { after[it].calls() == AMOLED_POPOVER }
                assertEquals("$name: one hook", listOf(store + 1), hooks)
                val hook = after[store + 1] as RegisterRangeInstruction
                assertEquals("$name: handed the flipper", flipper, hook.startRegister)
                assertEquals("$name: alone", 1, hook.registerCount)
                assertEquals("$name: right after the window keeps it", Opcode.IPUT_OBJECT, after[store].opcode)
                assertEquals("$name: and nothing else added", setup.body().size + 1, after.size)
                assertEquals("$name: whose register it is", flipper, (after[store] as TwoRegisterInstruction).registerA)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Instruction.calls(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun Method.signature() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    /** Whether [type]'s superclasses reach [ancestor] within a few steps. */
    private fun reaches(bundle: File, type: String, ancestor: String): Boolean {
        var at: String? = type
        repeat(4) {
            if (at == ancestor) return true
            val classes: Map<String, ClassDef> = FixtureDex.classes(bundle, setOfNotNull(at))
            at = classes[at]?.superclass ?: return false
        }
        return at == ancestor
    }

    private companion object {
        const val FRAME_LAYOUT = "Landroid/widget/FrameLayout;"
    }
}
