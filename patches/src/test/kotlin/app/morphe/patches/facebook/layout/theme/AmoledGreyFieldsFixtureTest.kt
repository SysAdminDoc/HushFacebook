/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.value.IntEncodedValue
import com.android.tools.smali.dexlib2.iface.value.LongEncodedValue
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #704 on each declared build: route three's sweep turns every dark grey Facebook writes in
 * code into a read of an AmoledTheme field named for that grey, in the same register and width, and
 * AmoledTheme gets each of those fields, holding the patch's colour from the start. The extension
 * puts the grey in a field's name back once the AMOLED switch is off, so each name has to give back
 * the exact colour Facebook wrote there.
 */
class AmoledGreyFieldsFixtureTest {
    private val amoled = "Lapp/morphe/extension/facebook/theme/AmoledTheme;"

    /** How many of the classes holding a grey the sweep runs over here: enough to meet every shape, quick to run. */
    private val sample = 400

    private fun Instruction.literal(): Int = (this as NarrowLiteralInstruction).narrowLiteral

    @Test
    fun `each dark grey in code reads a field named for it, and AmoledTheme has each field`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (classDef.type.startsWith("Lapp/morphe/")) continue
                        if (classDef.methods.any { it.hasDarkColor() }) owners += ImmutableClassDef.of(classDef)
                    }
                }
                assertTrue("$name: classes writing a dark grey (${owners.size})", owners.size > 100)

                val swept = owners.sortedBy { it.type }.filterIndexed { index, _ -> index % maxOf(1, owners.size / sample) == 0 }
                val context = PatchContexts.of(swept + ExtensionDex.classDef(amoled))
                val greys = mutableSetOf<String>()
                var reads = 0
                for (owner in swept) {
                    for (method in context.mutableClassDefBy(owner.type).methods) {
                        // A const is a code unit longer than the read that takes its place, so dexlib2
                        // adds or drops the nop that aligns a payload after it. The rest stays one for one.
                        val before = method.implementation?.instructions?.filter { it.opcode != Opcode.NOP } ?: continue
                        val count = method.blackenDarkColors(greys)
                        reads += count
                        val after = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
                        assertEquals("$name: ${owner.type}->${method.name} keeps its length", before.size, after.size)
                        var seen = 0
                        for ((index, instruction) in after.withIndex()) {
                            val field = (instruction as? ReferenceInstruction)?.reference?.toString() ?: continue
                            if (!field.startsWith("$amoled->GREY_")) continue
                            seen++
                            val stock = before[index]
                            val wide = stock.opcode == Opcode.CONST_WIDE_16 || stock.opcode == Opcode.CONST_WIDE_32
                            assertEquals("$name: ${owner.type}->${method.name} at $index", greyField(stock.literal(), wide), field)
                            assertEquals(if (wide) Opcode.SGET_WIDE else Opcode.SGET, instruction.opcode)
                            assertEquals((stock as OneRegisterInstruction).registerA, (instruction as OneRegisterInstruction).registerA)
                        }
                        assertEquals("$name: ${owner.type}->${method.name} reads", count, seen)
                    }
                }
                assertTrue("$name: greys read from fields ($reads)", reads > 0)

                with(context) { addGreyFields(greys, BLACK_INT) }
                // AmoledTheme's own GREY_WIDE prefix constant is a String; route three's fields are ints and longs.
                val fields = context.mutableClassDefBy(amoled).staticFields
                    .filter { it.name.startsWith("GREY_") && (it.type == "I" || it.type == "J") }
                    .associateBy { "$amoled->${it.name}:${it.type}" }
                assertEquals("$name: AmoledTheme has every field the sweep reads", greys, fields.keys)
                for ((descriptor, field) in fields) {
                    val start = when (field.type) {
                        "I" -> (field.initialValue as IntEncodedValue).value.toLong()
                        else -> (field.initialValue as LongEncodedValue).value
                    }
                    assertEquals("$name: $descriptor starts with the patch's colour", BLACK_INT.toLong(), start)
                }
                println("$name: ${owners.size} classes write a dark grey; ${swept.size} swept, $reads reads of ${greys.size} fields")
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private companion object {
        const val BLACK_INT = -0x1000000
    }
}
