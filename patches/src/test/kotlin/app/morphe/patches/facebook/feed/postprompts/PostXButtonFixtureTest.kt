/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.treeFieldKey
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hide post prompts' Hide the X on posts hook (#389) on every Facebook build the bundle declares
 * (arm64 and armv7): a class holding "biz_disco_feed_story_easy_hide" keeps a companion in a static
 * field, and that companion has one (props, env) -> Z check reading should_show_easy_hide. The patch
 * sends each of the check's answers through the extension on its own register. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class PostXButtonFixtureTest {
    @Test
    fun `each declared build's X check answers through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val helpers = FixtureDex.classesHolding(bundle, EASY_HIDE_TAG).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                assertFalse("$name: no class holds \"$EASY_HIDE_TAG\"", helpers.isEmpty())
                val companionTypes = helpers.flatMap { helper -> helper.staticFields.map { it.type } }
                    .filter { it.startsWith("L") }.toSet()
                val companions = FixtureDex.classes(bundle, companionTypes).values.toList()
                val headers = reelsRowSlice(bundle)
                val context = PatchContexts.of((helpers + companions + headers).distinctBy { it.type })

                val check = context.findPostXCheck()
                assertTrue("$name: the check doesn't read should_show_easy_hide", isPostXCheck(check))
                assertEquals("$name: the check's answer", "Z", check.returnType)
                val original = check.implementation!!.instructions.toList()
                val returns = original.filter { it.opcode == Opcode.RETURN }.map { (it as OneRegisterInstruction).registerA }
                assertTrue("$name: the check never returns", returns.isNotEmpty())
                assertTrue("$name: the key isn't should_show_easy_hide's", treeFieldKey(EASY_HIDE_FIELD) == 0x452a3ca9)

                context.hidePostX()

                val patched = context.mutableClassDefBy(check.definingClass).methods
                    .single { it.name == check.name && isPostXCheck(it) }.implementation!!.instructions.toList()
                assertEquals("$name: two instructions in front of each return", original.size + 2 * returns.size, patched.size)
                val patchedReturns = patched.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
                assertEquals("$name: returns", returns.size, patchedReturns.size)
                for ((at, answer) in patchedReturns.zip(returns)) {
                    val call = patched[at - 2]
                    assertEquals("$name: the call before return v$answer", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                    assertEquals("$name: the call before return v$answer", SHOW_POST_X,
                        ((call as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: the register handed over", answer, (call as RegisterRangeInstruction).startRegister)
                    assertEquals("$name: the extension's answer", Opcode.MOVE_RESULT, patched[at - 1].opcode)
                    assertEquals("$name: the extension's answer lands where the return reads it", answer,
                        (patched[at - 1] as OneRegisterInstruction).registerA)
                }
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * The Reels row's header (#389): the class the row's main component builds with (session, row
     * model, *, hide handler) has one instance-of, the check that decides on its X, and the patch hands that answer to the
     * extension and writes the reply back into the same register before the if-eqz reads it.
     */
    @Test
    fun `each declared build's Reels row X answers through the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val headers = reelsRowSlice(bundle)
                val easyHide = FixtureDex.classesHolding(bundle, EASY_HIDE_TAG).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val companionTypes = easyHide.flatMap { helper -> helper.staticFields.map { it.type } }
                    .filter { it.startsWith("L") }.toSet()
                val companions = FixtureDex.classes(bundle, companionTypes).values.toList()
                val context = PatchContexts.of((headers + easyHide + companions).distinctBy { it.type })

                val row = context.findReelsRowX()
                val original = row.render.implementation!!.instructions.toList()
                val answer = (original[row.check] as TwoRegisterInstruction).registerA
                assertEquals("$name: the check", Opcode.INSTANCE_OF, original[row.check].opcode)
                assertEquals("$name: what reads the check", Opcode.IF_EQZ, original[row.check + 1].opcode)

                context.hidePostX()

                val patched = context.mutableClassDefBy(row.render.definingClass).methods
                    .single { it.name == row.render.name && it.parameterTypes == row.render.parameterTypes }
                    .implementation!!.instructions.toList()
                assertEquals("$name: two instructions added", original.size + 2, patched.size)
                assertEquals("$name: the check stays", Opcode.INSTANCE_OF, patched[row.check].opcode)
                val call = patched[row.check + 1]
                assertEquals("$name: the call after the check", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$name: the call after the check", SHOW_REELS_ROW_X,
                    ((call as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the register handed over", answer, (call as RegisterRangeInstruction).startRegister)
                assertEquals("$name: one register handed over", 1, call.registerCount)
                assertEquals("$name: the extension's answer", Opcode.MOVE_RESULT, patched[row.check + 2].opcode)
                assertEquals("$name: the answer lands where the if-eqz reads it", answer,
                    (patched[row.check + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the if-eqz follows", Opcode.IF_EQZ, patched[row.check + 3].opcode)
                assertEquals("$name: the if-eqz reads the answer", answer, (patched[row.check + 3] as OneRegisterInstruction).registerA)
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * Both ways to the Reels row header land on the same class where both still work: on a build whose
     * header names itself "ShowcaseFbShortsHeaderComponent" (589), the class the main component builds
     * with (session, row model, *, hide handler) is that one. 590 dropped the name, which is why the
     * patch goes through the main component. Once no read build names its header, drop this test.
     */
    @Test
    fun `the header the main component builds is the one that named itself`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val compared = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val context = PatchContexts.of(reelsRowSlice(bundle).distinctBy { it.type })
                val main = context.findReelsRowMain()
                val header = context.findReelsRowHeader()
                val init = main.methods.single { it.name == "<init>" && holdsString(it, REELS_ROW_MAIN) }
                val params = init.parameterTypes.map { it.toString() }
                val headerInits = header.methods.filter { it.name == "<init>" }.map { m -> m.parameterTypes.map { it.toString() } }
                assertTrue("$name: ${header.type} has no (session, row model, *, hide handler) constructor",
                    headerInits.any { it.size == 4 && it[0] == params[0] && it[1] == params[1] && it[3] == params[4] })
                val byName = FixtureDex.classesHolding(bundle, OLD_HEADER_NAME)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                    .filter { named -> named.methods.any { it.name == "<init>" && holdsString(it, OLD_HEADER_NAME) } }
                if (byName.isNotEmpty()) {
                    assertEquals("$name: the header that names itself", listOf(header.type), byName.map { it.type }.distinct())
                    compared += version
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertTrue("no read build names its header any more, so this test compares nothing: drop it", compared.isNotEmpty())
    }

    private companion object {
        /** The name 589's Reels row header loads in its constructor; 590 has no such string. */
        const val OLD_HEADER_NAME = "ShowcaseFbShortsHeaderComponent"
    }
}

/**
 * The Reels row's main component and the header it builds, sliced from [bundle] the way the patch
 * finds them: the class loading "ShowcaseFbShortsMainComponent", then the header type read off it.
 * 590 no longer names the header itself, so a slice by the header's own name came up empty there.
 */
internal fun reelsRowSlice(bundle: File): List<ClassDef> {
    val mains = FixtureDex.classesHolding(bundle, REELS_ROW_MAIN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    assertFalse("${bundle.name}: no class holds \"$REELS_ROW_MAIN\"", mains.isEmpty())
    val headerTypes = mains.mapNotNull(::reelsRowHeaderType).toSet()
    assertFalse("${bundle.name}: no main component builds a Reels row header", headerTypes.isEmpty())
    return mains + FixtureDex.classes(bundle, headerTypes).values
}
