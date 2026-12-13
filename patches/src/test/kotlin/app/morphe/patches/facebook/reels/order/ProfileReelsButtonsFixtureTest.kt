/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.order

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Facebook's sort buttons on a profile's Reels tab (#232) on every Facebook build the bundle
 * declares: the one class loading the tab section's kept name reads the buttons' MobileConfig
 * parameter once and unboxes its answer into an int register, which is where the hook goes.
 * Nothing here names an obfuscated class. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR
 * and skips without it.
 */
class ProfileReelsButtonsFixtureTest {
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

    @Test
    fun `each declared build reads the sort buttons' setting once in the Reels tab section`() = bundles { bundle ->
        val sections = FixtureDex.classesHolding(bundle, PROFILE_TAB_OUTER_SECTION)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
            .filter { owner -> owner.methods.any { holdsString(it, PROFILE_TAB_OUTER_SECTION) } }
            .distinctBy { it.type }
        assertEquals("${bundle.name}: classes loading \"$PROFILE_TAB_OUTER_SECTION\"", 1, sections.size)
        val reads = sections.single().methods.flatMap(::sortButtonsReads)
        assertEquals("${bundle.name}: unboxed reads of the sort buttons' setting", 1, reads.size)
        val read = reads.single()
        val code = read.method.implementation!!.instructions.toList()
        val id = configIds.entries.singleOrNull { bundle.name.contains("-${it.key}-") }?.value
        if (id != null) {
            assertEquals("${bundle.name}: the setting's id", listOf(id),
                code.mapNotNull { (it as? WideLiteralInstruction)?.wideLiteral }.filter { it in SORT_BUTTONS_CONFIGS })
        }
        val result = code[read.resultIndex]
        assertEquals(Opcode.MOVE_RESULT, result.opcode)
        assertEquals(read.register, (result as OneRegisterInstruction).registerA)
        assertTrue(
            "${bundle.name}: the read is the only one of the parameter in the app",
            FixtureDex.methodsWhere(bundle, dexFilter = { true }) { method ->
                !method.definingClass.startsWith(EXTENSION_CLASSES) && sortButtonsReads(method).isNotEmpty()
            }.map { it.definingClass } == listOf(sections.single().type),
        )
    }

    @Test
    fun `the extension has the hook`() {
        val shown = ExtensionDex.classDef(CLASS).methods.single { it.name == "shown" }
        assertEquals("(Z)Z", "(" + shown.parameterTypes.joinToString("") + ")" + shown.returnType)
    }

    private companion object {
        const val CLASS = "Lapp/morphe/extension/facebook/reels/ProfileReelsButtons;"

        /** The id each build reads the setting under (589's LX/0Cqb;->A0p reads it where 588's LX/0Dv6;->A0l did, 590's LX/0D2K;->A0r too). */
        val configIds = mapOf("589.0.0.103.55" to 0x10109fd000062cfL, "590.1.0.55.111" to 0x10109ec00006418L)
    }
}
