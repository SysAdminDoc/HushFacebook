/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.settings.WORDMARK_NAVIGATION_BAR
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #721: a color for the unread count on the Messenger button at the top of Home. On each declared
 * build the top bar has to hand the Messenger button's badge to MarkColors as it sets the button up,
 * and the badge class has to hand itself and each fill to MarkColors right before it draws the fill.
 *
 * Read from 591 (2026-12-25): WordmarkNavigationBar's `A0J` makes the Messenger button (`LX/04tS;`)
 * between its two Messenger traces, with a badgable glyph view (`LX/026j;`) whose `A05:LX/026v;` is the
 * badge the view's onDraw draws through `A0B(Canvas)V`. That draw puts three fills on the canvas: a dot,
 * the count's pill and a turned pill. 589 has `LX/02IJ;` and `LX/02IX;`, read once there.
 */
class MessengerBadgeFixtureTest {
    private val versions = Fixtures.versions()

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.calls(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    @Test
    fun `the Messenger button's badge and each fill it draws go through MarkColors, on each declared build`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val bar = FixtureDex.classes(bundle, setOf(WORDMARK_NAVIGATION_BAR)).getValue(WORDMARK_NAVIGATION_BAR)
                val classes = HashMap(FixtureDex.classes(bundle, bar.methods.flatMap { method ->
                    method.body().mapNotNull { ((it as? ReferenceInstruction)?.reference as? FieldReference)?.definingClass }
                }.toSet()))
                val reads = messengerBadgeReads(bar) { classes[it] }
                assertTrue("$name: the Messenger button's setup reads its badge", reads.isNotEmpty())
                val field = reads.map { it.field }.distinct().single()
                val badgeType = field.type
                classes.putAll(FixtureDex.classes(bundle, setOf(badgeType)))
                val draw = badgeDrawCall(classes.getValue(field.definingClass), field)!!
                val badge = classes.getValue(badgeType)
                val drawMethod = badge.methods.single { it.name == draw.name && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS) }
                val fills = drawMethod.body().count { it.calls() == DRAWABLE_DRAW }
                assertTrue("$name: the badge draws a fill", fills > 0)

                val context = PatchContexts.of(listOf(bar, classes.getValue(field.definingClass), badge))
                with(context) { hookMessengerBadge() }

                val setup = context.mutableClassDefBy(WORDMARK_NAVIGATION_BAR).methods.single {
                    it.name == reads.first().method.name &&
                        it.parameterTypes.map(CharSequence::toString) == reads.first().method.parameterTypes.map(CharSequence::toString)
                }.body()
                val registrations = setup.indices.filter { setup[it].calls() == MESSENGER_BADGE }
                assertEquals("$name: one registration per read", reads.size, registrations.size)
                for (at in registrations) {
                    val read = setup[at - 1]
                    assertEquals("$name: right after a read of the badge", Opcode.IGET_OBJECT, read.opcode)
                    assertEquals("$name: of the badge field", field.toString(), (read as ReferenceInstruction).reference.toString())
                    val hook = setup[at] as RegisterRangeInstruction
                    assertEquals("$name: handed what the read got", (read as TwoRegisterInstruction).registerA, hook.startRegister)
                    assertEquals(1, hook.registerCount)
                }

                val after = context.mutableClassDefBy(badgeType).methods.single {
                    it.name == draw.name && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
                }
                val code = after.body()
                val hooks = code.indices.filter { code[it].calls() == BADGE_FILL }
                assertEquals("$name: one hook per fill", fills, hooks.size)
                assertEquals("$name: and nothing else added", drawMethod.body().size + fills, code.size)
                val self = after.implementation!!.registerCount - 2
                for (at in hooks) {
                    val hook = code[at] as FiveRegisterInstruction
                    val next = code[at + 1]
                    assertEquals("$name: right before a fill is drawn", DRAWABLE_DRAW, next.calls())
                    assertEquals("$name: handed the badge", self, hook.registerC)
                    assertEquals("$name: and the fill", (next as FiveRegisterInstruction).registerC, hook.registerD)
                }
                checked += version
            }
        }
        assertEquals("a fixture for each declared build", versions, checked)
    }

    private companion object {
        const val CANVAS = "Landroid/graphics/Canvas;"
    }
}
