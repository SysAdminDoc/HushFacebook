/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Side buttons on long videos (#525) on every Facebook build the bundle declares: the side
 * column's list builder, which hands back a viewer config's preset button list as it is, hands
 * the extension that list right after reading it and keeps the answer, so Facebook's own null
 * check builds the usual list when the answer is null. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReelLongVideoButtonsFixtureTest {
    private val buttonList = "Lcom/google/common/collect/ImmutableList;"

    private val listBuilder = "Lcom/google/common/collect/ImmutableList\$Builder;"

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

    private fun Instruction.namesConfig() =
        ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type == VIEWER_CONFIG

    private fun MethodReference.text() =
        "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    /** Whether [instruction] reads a viewer config's button list. */
    private fun readsPreset(instruction: Instruction) = instruction.opcode == Opcode.IGET_OBJECT &&
        instruction.field()?.let { it.definingClass == VIEWER_CONFIG && it.type == buttonList } == true

    @Test
    fun `each declared build's side column list gives way to the usual one`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                // Every class reading a viewer config's list or making a config.
                val found = mutableMapOf<String, ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    dex.classes.forEach { classDef ->
                        val keep = classDef.methods.any { method -> method.body().any { readsPreset(it) || it.namesConfig() } }
                        if (keep) found[classDef.type] = ImmutableClassDef.of(classDef)
                    }
                }

                // Positive control: Facebook makes a config with a preset list.
                assertTrue("$name: no config is made with a preset list", found.values.flatMap { it.methods }.any { method ->
                    val body = method.body()
                    body.any { it.opcode == Opcode.NEW_INSTANCE && it.namesConfig() } &&
                        body.any { it.called()?.definingClass == "Lcom/google/common/collect/ImmutableList\$Builder;" }
                })

                val context = PatchContexts.of(found.values)
                showLongVideoButtons()
                val hooked = found.values.flatMap { classDef ->
                    context.mutableClassDefBy(classDef.type).methods.filter { method ->
                        method.body().any { it.called()?.text() == PRESET_BUTTONS }
                    }
                }
                assertEquals("$name: one list builder is hooked", 1, hooked.size)
                assertEquals("$name: it builds an ImmutableList", buttonList, hooked.single().returnType)
                val body = hooked.single().body()
                val at = body.indexOfFirst { it.called()?.text() == PRESET_BUTTONS }
                assertTrue("$name: the hook follows the config list's read", at > 0 && readsPreset(body[at - 1]))
                val list = (body[at - 1] as TwoRegisterInstruction).registerA
                assertEquals("$name: the hook is handed the list", list, (body[at] as FiveRegisterInstruction).registerC)
                assertEquals("$name: the answer replaces the list, cast back, then Facebook's null check and return",
                    listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST, Opcode.IF_EQZ, Opcode.RETURN_OBJECT),
                    body.subList(at + 1, at + 5).map { it.opcode })
                assertEquals("$name: all on the list's register", listOf(list, list, list, list),
                    body.subList(at + 1, at + 5).map { (it as OneRegisterInstruction).registerA })
                // 589 builds it in an outlined static step that takes the builder and calls build.
                val builds = body.drop(at + 5).mapNotNull { it.called() }.filter { call ->
                    call.name == "build" || call.parameterTypes.map(CharSequence::toString) == listOf(listBuilder) &&
                        call.returnType == buttonList && FixtureDex.classes(bundle, setOf(call.definingClass)).values.single().methods
                            .single { it.name == call.name && it.returnType == call.returnType }.body().any { it.called()?.name == "build" }
                }
                assertTrue("$name: past the return, the builder goes on to build its own list", builds.isNotEmpty())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * The side column's render (#525) hands the extension its story's id, made by the call right
     * before, and the feedback state it read off its state container, the one whose String it
     * compares with that id, on every declared build.
     */
    @Test
    fun `each declared build's side column says whether its feedback state had come`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val updates = FixtureDex.classesHolding(bundle, FEEDBACK_STATE_UPDATE)
                assertTrue("$name: no class posts $FEEDBACK_STATE_UPDATE", updates.isNotEmpty())
                val named = updates.flatMap { it.methods }.flatMap { it.body() }
                    .filter { it.opcode == Opcode.CONST_CLASS }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }.toSet()
                val columns = FixtureDex.classes(bundle, named)
                val context = PatchContexts.of(updates + columns.values)
                logSideColumnFeedback()
                val hooked = columns.keys.flatMap { type ->
                    context.mutableClassDefBy(type).methods.filter { method ->
                        method.body().any { it.called()?.text() == SIDE_COLUMN_DRAWN }
                    }
                }
                assertEquals("$name: one render is hooked", 1, hooked.size)
                val render = hooked.single()
                assertEquals("$name: the render draws from the scoped context alone", 1, render.parameterTypes.size)
                val body = render.body()
                val at = body.indexOfFirst { it.called()?.text() == SIDE_COLUMN_DRAWN }
                assertEquals("$name: hooked once", 1, body.count { it.called()?.text() == SIDE_COLUMN_DRAWN })
                val call = body[at] as FiveRegisterInstruction
                assertEquals("$name: right after the story's id is made", Opcode.MOVE_RESULT_OBJECT, body[at - 1].opcode)
                assertEquals("$name: the id is handed first", (body[at - 1] as OneRegisterInstruction).registerA, call.registerC)
                assertEquals("$name: the id is a String", "Ljava/lang/String;", body[at - 2].called()?.returnType)
                val writers = render.writersReaching(at, call.registerD)
                assertEquals("$name: the feedback state's register holds one read there", 1, writers.size)
                val read = body[writers.single()]
                assertEquals("$name: the feedback state is read off a field", Opcode.IGET_OBJECT, read.opcode)
                val state = read.field()!!.type
                assertTrue("$name: the render compares a String of the feedback state with String.equals", body.indices.any { i ->
                    body[i].field()?.let { it.definingClass == state && it.type == "Ljava/lang/String;" } == true &&
                        body.getOrNull(i + 1)?.called()?.text() == "Ljava/lang/String;->equals(Ljava/lang/Object;)Z"
                })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the side column hook`() {
        val declutter = ExtensionDex.classDef("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        val method = declutter.methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == SIDE_COLUMN_DRAWN
        }
        assertNotNull("the extension has no $SIDE_COLUMN_DRAWN", method)
        assertTrue("$SIDE_COLUMN_DRAWN isn't public static",
            AccessFlags.STATIC.isSet(method!!.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
    }

    @Test
    fun `the extension has the preset hook`() {
        val declutter = ExtensionDex.classDef("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        val method = declutter.methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == PRESET_BUTTONS
        }
        assertNotNull("the extension has no $PRESET_BUTTONS", method)
        assertTrue("$PRESET_BUTTONS isn't public static",
            AccessFlags.STATIC.isSet(method!!.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
    }
}
