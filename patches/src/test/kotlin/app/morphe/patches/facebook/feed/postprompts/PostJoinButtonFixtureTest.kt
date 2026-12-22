/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.reels.GROUP_AUTHOR
import app.morphe.util.ControlFlow
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide post prompts' Hide the Join button hooks (#356) on every Facebook build the bundle declares
 * (arm64 and armv7): one group header method carries the appendActionableForumJoinButton trace
 * literal, and the patch returns from its first instruction when the extension says so; one video
 * footer provider carries VideoJoinGroupAttachmentViewModelProvider, and the patch has it answer
 * null first thing the same way. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips
 * without it.
 */
class PostJoinButtonFixtureTest {
    @Test
    fun `each declared build's group header answers through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val headers = FixtureDex.classesHolding(bundle, JOIN_BUTTON_TRACE)
                assertFalse("$name: no class holds \"$JOIN_BUTTON_TRACE\"", headers.isEmpty())
                val bars = FixtureDex.classesHolding(bundle, VIDEO_JOIN_TRACE)
                assertFalse("$name: no class holds \"$VIDEO_JOIN_TRACE\"", bars.isEmpty())
                val classes = (headers + bars).distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val entry = findJoinButtonEntry()
                val bar = findVideoJoinBar()
                val barCode = bar.implementation!!.instructions.toList()
                // Positive control: the provider already answers null itself (a const/4 0 handed to a return-object).
                val nulls = barCode.filter { it.opcode == Opcode.CONST_4 && (it as NarrowLiteralInstruction).narrowLiteral == 0 }
                    .map { (it as OneRegisterInstruction).registerA }.toSet()
                assertTrue("$name: the provider never answers null",
                    barCode.any { it.opcode == Opcode.RETURN_OBJECT && (it as OneRegisterInstruction).registerA in nulls })
                // Negative control: one provider of that shape, and the header entry isn't it.
                assertEquals("$name: more than one provider", 1, classes.sumOf { owner -> owner.methods.count(::isVideoJoinBar) })
                assertFalse("$name: the header entry reads as the provider", isVideoJoinBar(entry))
                assertTrue("$name: the entry isn't an instance method", !AccessFlags.STATIC.isSet(entry.accessFlags))
                val original = entry.implementation!!.instructions.toList()
                // Negative control: no other method of the class takes the entry's shape and trace.
                val owner = classes.single { it.type == entry.definingClass }
                assertEquals("$name: more than one entry on the class", 1, owner.methods.count(::isJoinButtonEntry))
                // Positive control: nothing in the original jumps back to instruction 0, so every call runs the hook.
                assertNotNull(original.first())
                hidePostJoinButton()
                val patched = context.mutableClassDefBy(entry.definingClass).methods
                    .single { it.name == entry.name && it.parameterTypes.size == 5 && it.returnType == "V" && isJoinButtonEntry(it) }
                    .implementation!!.instructions.toList()
                assertEquals("$name: four instructions added", original.size + 4, patched.size)
                assertEquals("$name: the extension is asked first", HIDE_JOIN_BUTTON,
                    ((patched[0] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: shape of the early return",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    patched.take(4).map { it.opcode })
                assertEquals("$name: the hook works in v0", listOf(0, 0),
                    listOf(patched[1], patched[2]).map { (it as OneRegisterInstruction).registerA })
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode }, patched.drop(4).map { it.opcode })
                val patchedBar = context.mutableClassDefBy(bar.definingClass).methods
                    .single { it.name == bar.name && isVideoJoinBar(it) }
                    .implementation!!.instructions.toList()
                assertEquals("$name: the provider asks the extension first", HIDE_VIDEO_JOIN_BAR,
                    ((patchedBar[0] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: shape of the null answer",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT),
                    patchedBar.take(5).map { it.opcode })
                assertEquals("$name: the null is a 0", 0, (patchedBar[3] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the provider's hook works in v0", listOf(0, 0, 0, 0),
                    patchedBar.subList(1, 5).map { (it as OneRegisterInstruction).registerA })
                assertEquals("$name: the rest of the provider is Facebook's", barCode.map { it.opcode }, patchedBar.drop(5).map { it.opcode })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * Where each read build's group reel author line reads its Join flag (#649), read 2026-12-03 from the
     * dex: 588 arm64 `LX/0X81;` and armeabi-v7a `LX/0X82;` at 645 in v23 (jumping to 707), 589 arm64
     * `LX/0VGl;` (build 707827137, and armeabi-v7a 707827136, read 2026-12-05) at 688 in v22, 590 arm64
     * and armeabi-v7a `LX/0XvF;` at 602 in v20 (jumping to 662, read 2026-12-13), 591 arm64 `LX/0Uy5;` at
     * 702 in v20 (jumping to 759, read 2026-12-21). Another build is held to the shape alone.
     */
    private val reelJoinGates = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to "LX/0VGl;->render@688/v22",
            "armeabi-v7a" to "LX/0VGl;->render@688/v22",
        ),
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to "LX/0Uy5;->render@702/v20",
            "armeabi-v7a" to "LX/0Uy5;->render@702/v20",
        ),
    )

    /** The row's add: through ArrayList's own class up to 589 and on 591, through the List interface on 590 (`LX/0XvF;->render` at 661). */
    private val rowAdds = setOf("Ljava/util/AbstractCollection;->add(Ljava/lang/Object;)Z", "Ljava/util/List;->add(Ljava/lang/Object;)Z")

    @Test
    fun `each declared build's group reel asks the extension before it builds its Join button`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in (versions + reelJoinGates.keys).toSet()) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val abi = name.substringAfter("-$version-").substringBefore(".apkm")
                val classes = FixtureDex.classesHolding(bundle, GROUP_AUTHOR)
                assertFalse("$name: no class holds \"$GROUP_AUTHOR\"", classes.isEmpty())
                val context = PatchContexts.of(classes)
                val line = findReelJoinLine()
                val code = line.implementation!!.instructions.toList()
                val gate = reelJoinGate(line)
                val flag = (code[gate] as OneRegisterInstruction).registerA
                val skipTo = ControlFlow.of(line).normal[gate].single { it != gate + 1 }
                reelJoinGates[version]?.get(abi)?.let { expected ->
                    assertEquals("$name: where the Join flag is read", expected, "${line.definingClass}->${line.name}@$gate/v$flag")
                }
                // Positive control: the flag is a yes or a no, written only by the two constants at the top.
                val writers = line.writersReaching(gate, flag)
                assertEquals("$name: the flag's two constants", setOf(0, 1),
                    writers.map { (code[it] as NarrowLiteralInstruction).narrowLiteral }.toSet())
                // Positive control: what the gate skips is the button, the label's getString and an add to the row.
                val skipped = code.subList(gate + 1, skipTo)
                assertTrue("$name: the gate skips no label", skipped.any { called(it) == "Landroid/content/Context;->getString(I)Ljava/lang/String;" })
                assertTrue("$name: the gate skips no add to the row", skipped.any { called(it) in rowAdds })
                // Negative control: nothing jumps onto the gate, so every way to the button passes the hook.
                assertFalse("$name: something jumps onto the gate", gate in jumpTargets(line))

                hideReelJoinButton()
                val patched = context.mutableClassDefBy(line.definingClass).methods
                    .single { it.name == line.name && it.parameterTypes.map(CharSequence::toString) == line.parameterTypes.map(CharSequence::toString) }
                val after = patched.implementation!!.instructions.toList()
                assertEquals("$name: two instructions added", code.size + 2, after.size)
                assertEquals("$name: the extension is asked once", 1, after.count { called(it) == REEL_JOIN_BUTTON })
                assertEquals("$name: the extension is asked right before the gate", REEL_JOIN_BUTTON, called(after[gate]))
                assertEquals("$name: the hook reads the flag", listOf(flag, flag),
                    ((after[gate] as RegisterRangeInstruction).let { listOf(it.startRegister, it.startRegister + it.registerCount - 1) }))
                assertEquals("$name: the answer goes back into the flag", Opcode.MOVE_RESULT to flag,
                    after[gate + 1].opcode to (after[gate + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the gate follows the hook", Opcode.IF_EQZ to flag,
                    after[gate + 2].opcode to (after[gate + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the gate still skips the button", skipTo + 2, ControlFlow.of(patched).normal[gate + 2].single { it != gate + 3 })
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode },
                    after.filterIndexed { at, _ -> at != gate && at != gate + 1 }.map { it.opcode })
                checked += version
                abis += abi
            }
        }
        assertTrue("a declared build has no fixture", checked.containsAll(versions))
        assertEquals("a read build went unchecked", reelJoinGates.keys, checked.intersect(reelJoinGates.keys))
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    private fun called(instruction: com.android.tools.smali.dexlib2.iface.instruction.Instruction): String? =
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    @Test
    fun `the extension has the hook`() {
        val type = HIDE_JOIN_BUTTON.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "hideJoinButton" }
        assertNotNull("the extension has no PostPrompts.hideJoinButton", hook)
        assertEquals("hideJoinButton's shape", HIDE_JOIN_BUTTON,
            "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("hideJoinButton isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        val bar = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "hideVideoJoinBar" }
        assertNotNull("the extension has no PostPrompts.hideVideoJoinBar", bar)
        assertEquals("hideVideoJoinBar's shape", HIDE_VIDEO_JOIN_BAR,
            "${bar!!.definingClass}->${bar.name}(${bar.parameterTypes.joinToString("")})${bar.returnType}")
        assertTrue("hideVideoJoinBar isn't static", AccessFlags.STATIC.isSet(bar.accessFlags))
        val reel = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "reelJoinButton" }
        assertNotNull("the extension has no PostPrompts.reelJoinButton", reel)
        assertEquals("reelJoinButton's shape", REEL_JOIN_BUTTON,
            "${reel!!.definingClass}->${reel.name}(${reel.parameterTypes.joinToString("")})${reel.returnType}")
        assertTrue("reelJoinButton isn't static", AccessFlags.STATIC.isSet(reel.accessFlags))
    }
}
