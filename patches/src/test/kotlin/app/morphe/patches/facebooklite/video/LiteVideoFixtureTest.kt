/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.video

import app.morphe.Fixtures
import app.morphe.PatchContexts
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoFixtureTest {
    @Test
    fun videoControlsReadLitesParsedOptionsAndHoldOnlyOnVideoRows() {
        for (apk in Fixtures.liteApks()) {
            val classes = ZipFile(apk).use { zip ->
                zip.entries().toList().filter { it.name.matches(Regex("""classes\d*\.dex""")) }.flatMap { entry ->
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)).classes
                }
            }
            val config = classes.flatMap { it.methods.filter { m -> m.name == "<init>" } }
                .single { it.has("force_enable_double_tap_skip") && it.has("show_progress_bar") }
            val gesture = classes.filter { it.superclass == "Landroid/view/GestureDetector\$SimpleOnGestureListener;" }
                .single { type -> type.methods.any { it.name == "onDoubleTap" && it.code().any { insn ->
                    insn.call()?.name == "getExtraConfig" && insn.call()?.returnType == config.definingClass
                } } }
            val original = gesture.methods.single { it.name == "onLongPress" }.code()
            val context = PatchContexts.of(classes)
            context.enableLiteSkip()
            context.enableLiteSeekBar()
            context.enableLiteDownloads()

            val updated = context.mutableClassDefBy(config.definingClass).methods.single {
                it.name == "<init>" && it.parameterTypes.map { p -> p.toString() } == listOf("Ljava/lang/String;")
            }.code()
            val parse = updated.indexOfFirst { it.call()?.definingClass == "Lorg/json/JSONObject;" && it.call()?.name == "<init>" }
            assertTrue(apk.name, parse >= 0)
            val hooks = updated.subList(parse + 1, parse + 3)
            assertEquals(apk.name, setOf("skip", "seekBar"), hooks.map { it.call()?.name }.toSet())
            for (hook in hooks) {
                assertEquals(Opcode.INVOKE_STATIC, hook.opcode)
                assertEquals((updated[parse] as FiveRegisterInstruction).registerC, (hook as FiveRegisterInstruction).registerC)
                assertEquals("Lapp/morphe/extension/facebooklite/video/LiteVideo;", hook.call()?.definingClass)
            }

            val player = context.mutableClassDefBy("Lcom/facebook/lite/widget/video/FbVideoView;")
            val prepare = player.methods.single { method ->
                method.parameterTypes.map { it.toString() } == listOf("Landroid/media/MediaPlayer;") &&
                    method.code().any { it.call()?.name == "getInlineSeekBar" }
            }.code()
            val bind = prepare.indexOfFirst { it.call()?.name == "bindProgress" }
            assertTrue("the passive progress bar must also seek", bind > 2)
            val bar = (prepare[bind - 3] as ReferenceInstruction).reference as FieldReference
            assertEquals("Landroid/widget/ProgressBar;", bar.type)
            assertTrue(prepare.drop(bind + 1).any { (it as? ReferenceInstruction)?.reference == bar })
            val patched = context.mutableClassDefBy(gesture.type).methods.single { it.name == "onLongPress" }.code()
            val prefix = patched.take(patched.size - original.size)
            assertEquals(apk.name, original.map { it.opcode }, patched.drop(prefix.size).map { it.opcode })
            val reads = prefix.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
            assertEquals(apk.name, "Ljava/lang/Object;", reads.first().type)
            assertEquals(apk.name, config.definingClass, reads.last().definingClass)
            assertEquals(apk.name, "Ljava/lang/String;", reads.last().type)
            assertEquals(apk.name, "offer", prefix.single { it.opcode == Opcode.INVOKE_STATIC }.call()?.name)
            assertEquals(apk.name, Opcode.RETURN_VOID, prefix.last().opcode)
            val stock = prefix.sumOf { it.codeUnits }
            var pc = 0
            for (insn in prefix) {
                if (insn is OffsetInstruction) assertEquals("decline must run the original callback", stock, pc + insn.codeOffset)
                pc += insn.codeUnits
            }
            assertTrue(apk.name, prefix.count { it.opcode == Opcode.IF_EQZ } >= 4)
        }
    }

    private fun Method.code() = implementation?.instructions?.toList().orEmpty()

    private fun Method.has(text: String) = code().any {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == text
    }

    private fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference
}
