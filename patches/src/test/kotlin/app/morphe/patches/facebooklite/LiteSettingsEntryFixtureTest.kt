/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The way into Lite's Hushfacebook settings page on each declared Lite build: one call first thing
 * in Lite's launcher activity's onCreate and onNewIntent, handing over the activity's own registers,
 * and the rest of each method as it was.
 */
class LiteSettingsEntryFixtureTest {
    @Test
    fun `Lite's launcher activity hands the settings entry its intent on every declared build`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val classes = liteClasses(apk)
            val activity = classes.single { it.type == LITE_MAIN_ACTIVITY }
            val onCreate = activity.own("onCreate", "Landroid/os/Bundle;")
            val onNewIntent = activity.own("onNewIntent", "Landroid/content/Intent;")
            val context = PatchContexts.of(classes + liteExtensionClasses())
            hookLiteSettingsEntry()

            val patched = context.mutableClassDefBy(LITE_MAIN_ACTIVITY)
            for ((original, descriptor) in listOf(
                onCreate to "onCreate(Landroid/app/Activity;)V",
                onNewIntent to "onNewIntent(Landroid/app/Activity;Landroid/content/Intent;)V",
            )) {
                val method = patched.own(original.name, original.parameterTypes.single().toString())
                val registers = original.implementation!!.registerCount
                assertEquals("$name ${original.name}: no registers added", registers, method.implementation!!.registerCount)
                // The call is three code units, so dexlib2 pads a switch or array payload behind it with a nop.
                val before = original.code().filter { it.opcode != Opcode.NOP }
                val after = method.code().filter { it.opcode != Opcode.NOP }
                assertEquals("$name ${original.name}: one call in front", before.size + 1, after.size)
                assertEquals("$name ${original.name}: the rest as it was", before.map { it.opcode }, after.drop(1).map { it.opcode })
                val call = after[0]
                assertEquals("$name ${original.name}", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$name ${original.name}", "$LITE_SETTINGS_ENTRY->$descriptor", (call as ReferenceInstruction).reference.smali())
                val range = call as RegisterRangeInstruction
                val self = registers - 1 - original.parameterTypes.size
                assertEquals("$name ${original.name}: from p0", self, range.startRegister)
                assertEquals("$name ${original.name}: p0 and the parameters it names", if (original.name == "onCreate") 1 else 2, range.registerCount)
            }
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    @Test
    fun `APKMirror's Lite APK that skipped Hush Unpacker is refused in words`() {
        val checked = mutableListOf<String>()
        for (unpacked in Fixtures.liteApks()) {
            // APKMirror's APK sits beside the copy Hush Unpacker saved, under the same name without -storeless.
            val packed = File(unpacked.parentFile, unpacked.name.replace("-storeless.apk", ".apk"))
            val classes = liteClasses(packed)
            val extension = liteExtensionClasses()
            PatchContexts.of(classes + extension)
            val refusal = assertThrows(PatchException::class.java) { hookLiteSettingsEntry() }.message.orEmpty()
            assertTrue("${packed.name}: $refusal", refusal.contains("Run the APK through Hush Unpacker first"))
            val count = String.format(Locale.US, "%,d", classes.size + extension.size)
            assertTrue("${packed.name} names the $count classes it read: $refusal", refusal.contains("read $count classes"))
            checked += packed.name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }
}

internal fun liteClasses(apk: File): List<ClassDef> = ZipFile(apk).use { zip ->
    zip.entries().toList().filter { it.name.matches(Regex("""classes\d*\.dex""")) }.flatMap { entry ->
        val bytes = zip.getInputStream(entry).use { it.readBytes() }
        DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)).classes
    }
}

internal fun ClassDef.own(name: String, parameter: String): Method = methods.single {
    it.name == name && it.returnType == "V" && it.parameterTypes.map { type -> type.toString() } == listOf(parameter) &&
        it.implementation != null
}

internal fun Method.code() = implementation?.instructions?.toList().orEmpty()

internal fun com.android.tools.smali.dexlib2.iface.reference.Reference.smali(): String {
    val method = this as MethodReference
    return "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"
}
