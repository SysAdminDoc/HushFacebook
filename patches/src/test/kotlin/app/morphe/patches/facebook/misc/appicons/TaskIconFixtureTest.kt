/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.coexist.TASK_LABEL
import app.morphe.patches.facebook.coexist.labelsTaskWithAppName
import app.morphe.patches.facebook.coexist.taskAlreadyLabelled
import app.morphe.patches.facebook.coexist.taskLabels
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * App icon in recent apps, on every Facebook build the bundle declares (#697): Facebook makes its
 * task's description with its gray logo as the picture, and the swap goes in right before that
 * constructor, handing the picture through AppIcon and back in the same register. With App name's
 * swap of the label there too, the picture's goes first, so App name's stays next to the
 * constructor where Clone install looks for it. Nothing of Facebook's code moves. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class TaskIconFixtureTest {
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

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private fun makesTaskDescription(classDef: ClassDef) = classDef.methods.any { method ->
        method.implementation?.instructions?.any {
            it.reference()?.startsWith("Landroid/app/ActivityManager\$TaskDescription;-><init>") == true
        } == true
    }

    private fun holders(bundle: File): List<ClassDef> {
        val holders = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (!classDef.type.startsWith("Lapp/morphe/") && makesTaskDescription(classDef)) holders += ImmutableClassDef.of(classDef)
            }
        }
        return holders
    }

    @Test
    fun `each declared build hands its task's picture through AppIcon`() = bundles { bundle ->
        val name = bundle.name
        val holders = holders(bundle)
        val icons = holders.flatMap { taskIcons(it) }
        assertTrue("$name makes no task description with a picture", icons.isNotEmpty())
        assertTrue("$name: none of them is set with setTaskDescription", icons.any { icon ->
            icon.method.code().any { it.reference() == "Landroid/app/Activity;->setTaskDescription(Landroid/app/ActivityManager\$TaskDescription;)V" }
        })

        val context = PatchContexts.of(holders)
        for (icon in icons.sortedByDescending { it.at }) {
            val where = "$name: ${icon.method.definingClass}->${icon.method.name}"
            val original = icon.method.code()
            val method = context.mutableClassDefBy(icon.method.definingClass).methods.single {
                it.name == icon.method.name && it.returnType == icon.method.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == icon.method.parameterTypes.map(CharSequence::toString)
            }
            method.iconsTaskWithLauncherIcon(icon.at, icon.picture)
            val patched = method.code()
            val at = icon.at
            assertEquals("$where gains two instructions", original.size + 2, patched.size)
            assertEquals("$where: the picture goes to AppIcon", Opcode.INVOKE_STATIC, patched[at].opcode)
            assertEquals("$where: the picture goes to AppIcon", TASK_ICON, patched[at].reference())
            assertEquals("$where: the picture itself", icon.picture, (patched[at] as FiveRegisterInstruction).registerC)
            assertEquals("$where: and comes back", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
            assertEquals("$where: into the same register", icon.picture, (patched[at + 1] as OneRegisterInstruction).registerA)
            assertTrue("$where: the constructor takes it", icon.picture in (patched[at + 2] as FiveRegisterInstruction).let {
                listOf(it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount - 1)
            })
            assertEquals("$where: Facebook's code stays", original.map { it.opcode },
                patched.take(at).map { it.opcode } + patched.drop(at + 2).map { it.opcode })
        }
    }

    /**
     * With App name's swap already in, as the settings patch puts it there first, the picture's goes
     * in front of it: App name's call stays right before the constructor, where Clone install checks
     * for it, and both registers reach the constructor.
     */
    @Test
    fun `the picture's swap goes in front of App name's`() = bundles { bundle ->
        val name = bundle.name
        val holders = holders(bundle)
        val context = PatchContexts.of(holders)
        val both = holders.flatMap { taskIcons(it) }.filter { icon ->
            taskLabels(holders.single { it.type == icon.method.definingClass }).any { it.method == icon.method && it.at == icon.at }
        }
        assertTrue("$name makes no task description with both a label and a picture", both.isNotEmpty())
        for (icon in both.sortedByDescending { it.at }) {
            val where = "$name: ${icon.method.definingClass}->${icon.method.name}"
            val holder = context.mutableClassDefBy(icon.method.definingClass)
            val method = holder.methods.single {
                it.name == icon.method.name && it.returnType == icon.method.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == icon.method.parameterTypes.map(CharSequence::toString)
            }
            val label = taskLabels(holder).single { it.method.name == method.name && it.at == icon.at }
            method.labelsTaskWithAppName(label.at, label.label)
            val labelled = method.code()
            // App name's two instructions moved the constructor on by two.
            val constructor = icon.at + 2
            val again = taskIcons(holder).single { it.method.name == method.name && it.at == constructor }
            method.iconsTaskWithLauncherIcon(again.at, again.picture)
            val patched = method.code()
            assertEquals("$where gains four instructions", labelled.size + 2, patched.size)
            assertEquals("$where: the picture's swap comes first", TASK_ICON, patched[icon.at].reference())
            assertEquals("$where: App name's next", TASK_LABEL, patched[icon.at + 2].reference())
            assertEquals("$where: then the constructor", Opcode.INVOKE_DIRECT, patched[icon.at + 4].opcode)
            assertTrue("$where: Clone install still sees App name's swap", method.taskAlreadyLabelled(icon.at + 4))
        }
    }
}
