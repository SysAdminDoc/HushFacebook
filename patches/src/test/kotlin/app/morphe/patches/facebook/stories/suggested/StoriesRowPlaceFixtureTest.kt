/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Issue #764: on every declared build the tray's onDataChange posts two runs that do nothing but
 * scroll the row to its start, and the feed's resume step ends on the same scroll. The patch has
 * those three ask the extension first and leaves every other caller of the scroll alone. The page
 * with only stories is Facebook's own screen, which each build carries under the name the extension
 * asks for.
 */
class StoriesRowPlaceFixtureTest {
    private fun body(method: Method): List<Instruction> = method.implementation!!.instructions.toList()

    private fun reference(instruction: Instruction) = (instruction as ReferenceInstruction).reference.toString()

    private fun target(instruction: Instruction) = (instruction as BuilderOffsetInstruction).target.location.index

    private fun eachBundle(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        val checked = versions.filter { version ->
            val bundles = Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }
            bundles.forEach(check)
            bundles.isNotEmpty()
        }
        assertEquals("a declared build has no fixture", versions, checked.toSet())
    }

    @Test
    fun `each declared build's own trips to the start of the stories row ask the extension first`() = eachBundle { bundle ->
        val trays = FixtureDex.classesHolding(bundle, TRAY_DATA_CHANGE)
        val made = trays.flatMap { tray ->
            tray.methods.flatMap { method ->
                method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.NEW_INSTANCE }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
            }
        }.toSet()
        val context = PatchContexts.of(
            (trays + FixtureDex.classes(bundle, made).values + FixtureDex.classesHolding(bundle, FEED_HOT_START) +
                ExtensionDex.classDef(STORIES_ROW_PLACE)).distinctBy { it.type },
        )
        val anchors = with(context) { storiesRowAnchors() }
        assertNotNull("${bundle.name}: the trips weren't found", anchors)
        anchors!!
        assertEquals("${bundle.name}: the runs", 2, anchors.posted.map { it.definingClass }.distinct().size)
        val runs = anchors.posted.map { it to body(it) }
        val step = body(anchors.resumed)
        val scroll = reference(step[anchors.resumedCall])
        assertTrue("${bundle.name}: $scroll", scroll.endsWith("ZZ)V"))
        for ((run, stock) in runs) {
            assertEquals("${bundle.name}: ${run.definingClass} scrolls the same row", 1,
                stock.count { it is ReferenceInstruction && reference(it) == scroll })
        }

        with(context) { holdStoriesRow() }

        for ((run, stock) in runs) {
            val which = "${bundle.name}: ${run.definingClass}->run"
            val hooked = body(with(context) { mutableClassDefBy(run.definingClass) }.methods.single { it.name == "run" })
            assertEquals(which, HOLD_ROW, reference(hooked[0]))
            assertEquals(which, listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID), hooked.subList(1, 4).map { it.opcode })
            assertEquals("$which: the answer is what's tested", (hooked[1] as OneRegisterInstruction).registerA,
                (hooked[2] as OneRegisterInstruction).registerA)
            assertEquals("$which: a trip let through runs Facebook's own code", 4, target(hooked[2]))
            assertEquals("$which: Facebook's own code follows whole", stock.map { it.opcode }, hooked.drop(4).map { it.opcode })
        }

        val which = "${bundle.name}: ${anchors.resumed.definingClass}->${anchors.resumed.name}"
        val hooked = body(with(context) { mutableClassDefBy(anchors.resumed.definingClass) }.methods.single { method ->
            method.name == anchors.resumed.name && method.returnType == "V" &&
                method.parameterTypes.map { it.toString() } == anchors.resumed.parameterTypes.map { it.toString() }
        })
        val at = anchors.resumedCall - 1
        assertEquals("$which: up to the scroll", step.take(at).map { it.opcode }, hooked.take(at).map { it.opcode })
        assertEquals(which, HOLD_ROW, reference(hooked[at]))
        assertEquals(which, listOf(Opcode.MOVE_RESULT, Opcode.IF_NEZ), hooked.subList(at + 1, at + 3).map { it.opcode })
        val answer = (hooked[at + 1] as OneRegisterInstruction).registerA
        assertEquals("$which: the answer is what's tested", answer, (hooked[at + 2] as OneRegisterInstruction).registerA)
        assertEquals("$which: the answer's register is written over before it's read", answer,
            (hooked[at + 3] as OneRegisterInstruction).registerA)
        assertEquals("$which: Facebook's own code follows whole", step.drop(at).map { it.opcode }, hooked.drop(at + 3).map { it.opcode })
        assertEquals("$which: a held trip skips the scroll alone", scroll, reference(hooked[at + 4]))
        assertEquals("$which: and ends the step", at + 5, target(hooked[at + 2]))
        assertEquals(which, Opcode.RETURN_VOID, hooked[at + 5].opcode)
    }

    /** A build that scrolls its row another way keeps Facebook's own behavior and fails nothing. */
    @Test
    fun `a build without those trips is left alone`() {
        val context = PatchContexts.of(listOf(ExtensionDex.classDef(STORIES_ROW_PLACE)))
        assertNull(with(context) { storiesRowAnchors() })
        with(context) { holdStoriesRow() }
    }

    @Test
    fun `each declared build carries the screen with only stories`() {
        val screen = ExtensionDex.stringConstant("$EXTENSION_PACKAGE/settings/StoriesShortcut;", "SCREEN")
        eachBundle { bundle ->
            val type = "L${screen.replace('.', '/')};"
            assertEquals("${bundle.name}: its class", setOf(type), FixtureDex.classes(bundle, setOf(type)).keys)
            assertTrue("${bundle.name}: its manifest entry", manifestNames(bundle, screen))
        }
    }

    /** Whether the base APK's binary manifest holds [name] in its string pool, in either encoding a pool can have. */
    private fun manifestNames(bundle: File, name: String): Boolean = ZipFile(bundle).use { apks ->
        ZipInputStream(apks.getInputStream(apks.getEntry("base.apk"))).use { base ->
            generateSequence { base.nextEntry }.firstOrNull { it.name == "AndroidManifest.xml" }
                ?: throw AssertionError("${bundle.name} has no manifest")
            val bytes = String(base.readBytes(), Charsets.ISO_8859_1)
            listOf(Charsets.UTF_16LE, Charsets.UTF_8).any { String(name.toByteArray(it), Charsets.ISO_8859_1) in bytes }
        }
    }
}
