/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The reply threads the comment section's own hooks don't reach (#740), on every Facebook build the
 * bundle declares. A sponsored post's comment section is found by its name and its open flag by its
 * state's update method, the same rule that finds the flag the comment section's sender numbers, and
 * the extension is asked just before its initial state returns. The View more replies row an open
 * thread draws under replies sent along with their comment is handed to the extension first thing in
 * its render, with the one class sending the update its tap sends. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReplyThreadPartsFixtureTest {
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

    private fun holders(bundle: File, string: String) =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_CLASSES) }

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference

    private fun Method.code() = implementation!!.instructions.toList()

    @Test
    fun `each declared build opens the reply threads under a sponsored post too`() = bundles { bundle ->
        val name = bundle.name
        val classes = { types: Set<String> -> FixtureDex.classes(bundle, types) }
        val section = sectionNamed(holders(bundle, COMMENT_SECTION), COMMENT_SECTION)
        val numbered = replyThreads(
            listOf(section), holders(bundle, EXPAND_REPLIES).flatMap { methodsHolding(it, EXPAND_REPLIES) }, classes,
        ).flag
        assertEquals("$name: the flag the update method both reads and writes isn't the one its sender numbers",
            "${numbered.definingClass}->${numbered.name}", expandedFlag(sectionState(section, classes)).let { "${it.definingClass}->${it.name}" })

        val ads = adsReplyThreads(holders(bundle, ADS_COMMENT_SECTION), classes)
        assertNotNull("$name: the section of a sponsored post's comments wasn't found", ads)
        val start = ads!!.initialState
        val where = "$name: ${start.descriptor()}"
        assertNotEquals("$where: the same section as every other comment's", section.type, start.definingClass)
        val owner = classes(setOf(start.definingClass)).values.single()
        val method = PatchContexts.of(listOf(owner)).mutableClassDefBy(owner.type).methods.single { it.descriptor() == start.descriptor() }
        val original = method.code()
        val state = (original[ads.write] as TwoRegisterInstruction).registerB
        method.openReplyThreads(ads)
        val patched = method.code()
        assertEquals("$where: gains four instructions", original.size + 4, patched.size)
        assertEquals("$where: the extension is asked right before the return",
            listOf(Opcode.IGET_BOOLEAN, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IPUT_BOOLEAN, Opcode.RETURN_VOID),
            patched.subList(ads.end, ads.end + 5).map { it.opcode })
        assertEquals("$where: the extension is asked", OPEN_REPLY_THREADS, patched[ads.end + 1].reference().toString())
        for (at in listOf(ads.end, ads.end + 3)) {
            assertEquals("$where: the flag at $at", ads.flag.name, (patched[at].reference() as FieldReference).name)
            assertEquals("$where: of the state at $at", state, (patched[at] as TwoRegisterInstruction).registerB)
        }
    }

    @Test
    fun `each declared build hands over the View more replies row under replies sent along with a comment`() = bundles { bundle ->
        val listener = previewListener(holders(bundle, LOAD_MORE_REPLIES))
        assertNotNull("${bundle.name}: nothing sends \"$LOAD_MORE_REPLIES\" from a tap", listener)
        val render = replyRowTap(holders(bundle, VIEW_MORE_REPLIES)).render
        val where = "${bundle.name}: ${render.descriptor()}"
        val row = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
        // The row keeps the listener in a field of a type the listener is, the one the extension looks through.
        val kinds = listener!!.interfaces + listener.type
        assertEquals("$where: the row has no one field for its listener", 1, row.fields.count { it.type in kinds })

        val method = PatchContexts.of(listOf(row)).mutableClassDefBy(row.type).methods.single { it.descriptor() == render.descriptor() }
        val original = method.code()
        method.loadRestOfPreview(listener)
        val patched = method.code()
        assertEquals("$where: gains three instructions, all first", original.map { it.opcode }, patched.drop(3).map { it.opcode })
        assertEquals("$where: the hook", listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.CONST_CLASS, Opcode.INVOKE_STATIC),
            patched.take(3).map { it.opcode })
        val self = method.implementation!!.registerCount - method.parameterTypes.size - 1
        assertEquals("$where: takes the row", self, (patched[0] as TwoRegisterInstruction).registerB)
        assertEquals("$where: takes the listener's class", listener.type, (patched[1].reference() as TypeReference).type)
        assertEquals("$where: into its own register", 1, (patched[1] as OneRegisterInstruction).registerA)
        assertEquals("$where: asks the extension", LOAD_REST_OF_PREVIEW, patched[2].reference().toString())
    }

    @Test
    fun `a build without the sponsored section or the row's listener keeps the rest of the patch`() {
        assertNull(adsReplyThreads(emptyList()) { emptyMap() })
        assertNull(previewListener(emptyList()))
    }
}
