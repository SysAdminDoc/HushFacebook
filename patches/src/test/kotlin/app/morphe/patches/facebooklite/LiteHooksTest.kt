/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite

import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebooklite.ads.LITE_REEL_AD_REPORTED
import app.morphe.patches.facebooklite.coexist.LITE_CLONE_PREFERENCES
import app.morphe.patches.facebooklite.links.LITE_LINKS
import app.morphe.patches.facebooklite.tabs.LITE_TABS
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What Lite's patches call in Lite's extension, read from the dex the bundle carries, so a renamed
 * or retyped method fails here rather than as a NoSuchMethodError when Lite opens.
 */
class LiteHooksTest {
    private val classes: List<ClassDef> by lazy { liteExtensionClasses() }

    private fun declares(type: String, name: String, descriptor: String) {
        val owner = classes.firstOrNull { it.type == type } ?: return fail("Lite's extension has no $type")
        val method = owner.methods.firstOrNull {
            it.name == name && "(${it.parameterTypes.joinToString("")})${it.returnType}" == descriptor
        } ?: return fail("$type has no $name$descriptor")
        assertTrue("$type->$name is public static", AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
    }

    @Test
    fun `the extension has every method the hooks call`() {
        declares(LITE_SETTINGS_ENTRY, "onCreate", "(Landroid/app/Activity;)V")
        declares(LITE_SETTINGS_ENTRY, "onNewIntent", "(Landroid/app/Activity;Landroid/content/Intent;)V")
        declares(LITE_LINKS, "onCreate", "(Landroid/app/Activity;Landroid/os/Bundle;)Z")
        declares(LITE_LINKS, "onNewIntent", "(Landroid/app/Activity;Landroid/content/Intent;)Z")
        declares(LITE_CLONE_PREFERENCES, "moveOnce", "(Landroid/content/Context;)V")
        declares(LITE_REEL_AD_REPORTED.substringBefore("->"), "reported", "([Ljava/lang/Object;)V")
        declares(LITE_TABS, "shown", "([Ljava/lang/String;)[Ljava/lang/String;")
        declares(LITE_TABS, "badges", "(Ljava/util/Map;)Ljava/util/Map;")
    }

    @Test
    fun `each Lite patch turns its own switch's row on and no other`() {
        val names = listOf("hideSponsoredPatched", "videoControlsPatched", "linksPatched", "tabsPatched")
        for (name in names) {
            val context = PatchContexts.of(classes)
            markLitePatched(name)
            val settings = context.mutableClassDefBy(LITE_SETTINGS)
            for (other in names) {
                val code = settings.methods.single { it.name == other }.implementation!!.instructions.toList()
                assertEquals("$name patched, $other answers", if (other == name) 1 else 0, (code[0] as NarrowLiteralInstruction).narrowLiteral)
                // dexlib2's Opcode has a field called name, the smali spelling, which Kotlin's .name reads.
                assertEquals("$name patched, $other returns it", Opcode.RETURN, code[1].opcode)
            }
        }
        PatchContexts.of(classes)
        val refused = runCatching { markLitePatched("downloadsPatched") }.exceptionOrNull()
        assertTrue("a status LiteSettings doesn't have is refused: $refused", refused is PatchException)
    }

    @Test
    fun `the settings entry's request is its own`() {
        val entry = classes.single { it.type == LITE_SETTINGS_ENTRY }
        val extra = entry.staticFields.single { it.name == "EXTRA_OPEN_SETTINGS" }
        val value = (extra.initialValue as com.android.tools.smali.dexlib2.iface.value.StringEncodedValue).value
        assertTrue(value, value.startsWith("app.morphe.extension.facebooklite."))
        assertFalse(value, value.contains(' '))
    }
}

/** Lite's extension as the bundle carries it, which :patches:processResources puts on the test classpath. */
internal fun liteExtensionClasses(): List<ClassDef> {
    val payload = "extensions/facebooklite.mpe"
    val bytes = LiteHooksTest::class.java.classLoader.getResourceAsStream(payload)?.use { it.readBytes() }
        ?: throw AssertionError("$payload is not on the test classpath. :patches:processResources copies it there.")
    return DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)).classes.toList()
}
