/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.hdr

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fix pale AV1 videos (#784) on every declared build: the AV1 decoder settings class keeps its
 * name, one constructor stores skipSetDataSpaceForSDR on the object it builds, and after the patch
 * that store takes the extension's answer, with the rest of the constructor Facebook's. Read from
 * 589 and 591 (2026-12-25): `iput-boolean v0, v3` at 48 of the long constructor, v0 moved from
 * v30 just before; Kotlin's defaults constructor only hands its arguments on.
 */
class Av1ColorRangeFixtureTest {
    private fun MethodReference.smali() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    @Test
    fun `each declared build's AV1 decoder settings take the extension's pick of the color range skip`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val settings = FixtureDex.classes(bundle, setOf(AV1_SETTINGS))[AV1_SETTINGS]
                assertNotNull("$name: no $AV1_SETTINGS", settings)
                settings!!
                val write = av1SkipWrite(settings) { error("$name: $it") }!!
                val stock = write.init.implementation!!.instructions.toList()
                val field = (stock[write.index] as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the write found is another field's", SKIP_DATA_SPACE, field.name)

                // Negative control: settings without the flag give no write, and the patch finds nothing to change.
                val bare = ImmutableClassDef(
                    settings.type, settings.accessFlags, settings.superclass, settings.interfaces, settings.sourceFile,
                    settings.annotations, settings.fields.filter { it.name != SKIP_DATA_SPACE },
                    settings.methods.filter { it.name != "<init>" },
                )
                PatchContexts.of(listOf(bare))
                assertNull("$name: a write found in settings without the flag", av1ColorRangeWrite("test"))

                val context = PatchContexts.of(listOf(settings))
                hookAv1ColorRange(av1ColorRangeWrite("test")!!)
                fun same(m: com.android.tools.smali.dexlib2.iface.Method) = m.name == "<init>" &&
                    m.parameterTypes.map(CharSequence::toString) == write.init.parameterTypes.map(CharSequence::toString)
                val patched = context.mutableClassDefBy(AV1_SETTINGS).methods.single(::same).implementation!!.instructions.toList()
                assertEquals("$name: two instructions added", stock.size + 2, patched.size)
                val call = patched[write.index]
                assertEquals("$name: the hook isn't where the flag was stored", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$name: the hook calls something else", OWN_AV1_SKIP,
                    ((call as ReferenceInstruction).reference as MethodReference).smali())
                assertEquals("$name: the hook gets another register", write.register, (call as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the hook gets more than the flag", 1, call.registerCount)
                assertEquals("$name: the answer isn't taken", Opcode.MOVE_RESULT, patched[write.index + 1].opcode)
                assertEquals("$name: the answer goes elsewhere", write.register, (patched[write.index + 1] as OneRegisterInstruction).registerA)
                val put = patched[write.index + 2]
                assertEquals("$name: the store moved", Opcode.IPUT_BOOLEAN, put.opcode)
                assertEquals("$name: another field is stored after the hook", SKIP_DATA_SPACE,
                    ((put as ReferenceInstruction).reference as FieldReference).name)
                val skipping = patched.withIndex().filter { (_, instruction) ->
                    (instruction as? BuilderOffsetInstruction)?.target?.location?.index in setOf(write.index + 1, write.index + 2)
                }
                assertTrue("$name: a branch goes past the hook: ${skipping.map { it.index }}", skipping.isEmpty())
                assertEquals("$name: the rest of the constructor is Facebook's", stock.map { it.opcode },
                    patched.filterIndexed { index, _ -> index != write.index && index != write.index + 1 }.map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        val hook = ExtensionDex.classDef("$EXTENSION_PACKAGE/media/Av1ColorRange;").methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == OWN_AV1_SKIP
        }
        assertTrue("the extension has no static $OWN_AV1_SKIP", hook != null && AccessFlags.STATIC.isSet(hook.accessFlags))
    }

    @Test
    fun `a build without the AV1 decoder settings keeps the rest of the patch`() {
        PatchContexts.of(emptyList())
        assertNull(av1ColorRangeWrite("test"))
    }
}
