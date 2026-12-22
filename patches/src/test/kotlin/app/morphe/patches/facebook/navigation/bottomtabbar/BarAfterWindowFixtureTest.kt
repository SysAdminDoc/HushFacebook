/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.Fixtures
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #750: on every declared build, the one method traced as [BAR_HEIGHT] works the tab bar's height out,
 * with the window's insets read and the bar padded in it, so running it again gives the bar the height
 * it lost to the picture-in-picture window. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR
 * and skips without it.
 */
class BarAfterWindowFixtureTest {
    @Test
    fun `each declared build works the tab bar's height out from the insets in one method`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val holders = FixtureDex.classesHolding(bundle, BAR_HEIGHT).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val update = barHeightUpdate(holders)
                val calls = update.implementation!!.instructions
                    .filter { it.opcode == Opcode.INVOKE_VIRTUAL }
                    .map { ((it as ReferenceInstruction).reference as MethodReference).toString() }
                assertTrue(
                    "${bundle.name}: $update reads no insets: $calls",
                    calls.contains("Landroid/view/View;->getRootWindowInsets()Landroid/view/WindowInsets;"),
                )
                assertTrue("${bundle.name}: $update pads nothing", calls.contains("Landroid/view/View;->setPadding(IIII)V"))
            }
        }
    }
}
