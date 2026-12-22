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
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What became of a tap on View replies (D#336), on every Facebook build the bundle declares. The
 * section a tap opens is handed over right before its sender checks it, for a post's comments and a
 * sponsored one's, and an open thread hands over its loader's answer first thing, with the calls
 * that lead to its page of replies. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class MissingRepliesFixtureTest {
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

    /** Without the nops that line a switch's table up, which come and go as code in front of it moves. */
    private fun List<Instruction>.opcodes() = map { it.opcode }.filter { it != Opcode.NOP }

    @Test
    fun `each declared build hands over the section a tap on View replies opens`() = bundles { bundle ->
        for (update in listOf(EXPAND_REPLIES, EXPAND_ADS_REPLIES)) {
            val owner = holders(bundle, update).single()
            val sender = methodsHolding(owner, update).single()
            val where = "${bundle.name}: ${sender.descriptor()}"
            val (at, section) = tappedSection(sender, update)
            val method = PatchContexts.of(listOf(owner)).mutableClassDefBy(owner.type).methods.single { it.descriptor() == sender.descriptor() }
            val original = method.code()
            method.noteReplyTap(update)
            val patched = method.code()
            assertEquals("$where: asks the extension", THREAD_TAPPED, patched[at].reference().toString())
            assertEquals("$where: gains one instruction", original.opcodes(),
                patched.filterIndexed { index, _ -> index != at }.opcodes())
            assertEquals("$where: with the section", section to 1,
                (patched[at] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
            assertEquals("$where: right after it's made", Opcode.MOVE_RESULT_OBJECT, patched[at - 1].opcode)
            assertEquals("$where: right before it's checked", Opcode.IF_EQZ, patched[at + 1].opcode)
            assertEquals("$where: the same register", section, (patched[at + 1] as OneRegisterInstruction).registerA)
        }
    }

    @Test
    fun `each declared build hands over an open thread's answer with the way to its replies`() = bundles { bundle ->
        val answer = threadAnswer(holders(bundle, EXPANDED_REPLIES)) { types -> FixtureDex.classes(bundle, types) }
        val where = "${bundle.name}: ${answer.method.descriptor()}"
        assertEquals("$where: from the answer over three models to its page: ${answer.path}", 4, answer.path.size)

        val owner = FixtureDex.classes(bundle, setOf(answer.method.definingClass)).values.single()
        val method = PatchContexts.of(listOf(owner)).mutableClassDefBy(owner.type).methods
            .single { it.descriptor() == answer.method.descriptor() }
        val original = method.code()
        method.noteReplyAnswer(answer)
        val patched = method.code()
        assertEquals("$where: gains four instructions, all first", original.opcodes(), patched.drop(4).opcodes())
        val self = method.implementation!!.registerCount - 3
        assertEquals("$where: takes the section and the answer", listOf(self, self + 2),
            patched.take(2).map { (it as TwoRegisterInstruction).registerB })
        assertEquals("$where: takes the calls", answer.path.joinToString(","), (patched[2].reference() as StringReference).string)
        assertEquals("$where: asks the extension", THREAD_ANSWERED, patched[3].reference().toString())
    }

    /**
     * The signed-out page asks Android's WebView for a profile through these, by their own names,
     * and closes when one is missing. Facebook keeps them for its own copy of androidx.webkit.
     */
    @Test
    fun `each declared build carries the way to a web view of its own cookies`() = bundles { bundle ->
        val handler = "Ljava/lang/reflect/InvocationHandler;"
        val calls = mapOf(
            "WebViewProviderFactoryBoundaryInterface" to listOf(
                "getSupportedFeatures()[Ljava/lang/String;", "getProfileStore()$handler", "createWebView(Landroid/webkit/WebView;)$handler"),
            "ProfileStoreBoundaryInterface" to listOf("getOrCreateProfile(Ljava/lang/String;)$handler"),
            "WebViewProviderBoundaryInterface" to listOf("setProfile(Ljava/lang/String;)V", "getProfile()$handler"),
            "ProfileBoundaryInterface" to listOf("getName()Ljava/lang/String;"),
        ).mapKeys { (name, _) -> "Lorg/chromium/support_lib_boundary/$name;" }
        val carried = FixtureDex.classes(bundle, calls.keys)
        for ((type, expected) in calls) {
            val methods = carried[type]?.methods?.map { method ->
                "${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"
            } ?: emptyList()
            assertTrue("${bundle.name}: $type lacks ${expected - methods.toSet()}", methods.containsAll(expected))
        }
    }

    @Test
    fun `a build it doesn't fit keeps the rest of the patch`() {
        watchMissingReplies(emptyList()) { emptyList() }
    }
}
