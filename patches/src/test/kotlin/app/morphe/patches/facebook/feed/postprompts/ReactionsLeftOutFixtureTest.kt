/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide post prompts' Reactions to leave out of previews hooks (#721) on every Facebook build the
 * bundle declares (arm64 and armv7): PillsBlingBarView hands one feedback's top reactions to its token
 * pile, the class it asks has two loops over top reactions, and the patch asks the extension about
 * each reaction type in both, passes both lists through the fallback, tags each face and lets the
 * token pile skip its draw. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReactionsLeftOutFixtureTest {
    private fun Instruction.call(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun Instruction.registers(): List<Int> = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

    @Test
    fun `each declared build's reaction previews ask the extension about every reaction`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val bar = FixtureDex.classes(bundle, setOf(PILLS_BLING_BAR)).getValue(PILLS_BLING_BAR)
                val handOffs = bar.methods.flatMap { method ->
                    val code = method.implementation?.instructions?.toList() ?: emptyList()
                    code.indices.mapNotNull { pickerHandOff(code, it) }
                }.distinctBy { (pick, set) -> "$pick $set" }
                assertEquals("$name: hand-offs of a feedback's top reactions to a list setter", 1, handOffs.size)
                val (pick, set) = handOffs.single()
                val pile = FixtureDex.classes(bundle, setOf(set.definingClass)).getValue(set.definingClass)
                val setter = pile.methods.single { it.name == set.name && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/util/List;") }
                val face = setter.implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_VIRTUAL }
                    .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
                    .single { it.parameterTypes.isEmpty() && it.returnType == DRAWABLE }
                val loaded = FixtureDex.classes(bundle, setOf(pick.definingClass, face.definingClass))
                val picker = loaded.getValue(pick.definingClass)
                val reaction = loaded.getValue(face.definingClass)

                val loops = picker.methods.mapNotNull { topReactionLoop(it, reaction.type) }
                assertEquals("$name: loops over top reactions in ${picker.type}", 2, loops.size)
                // Negative control: the class's other ImmutableList methods (the trimmed wrappers) aren't taken.
                assertTrue("$name: no ImmutableList method was rejected, so the loop check proves nothing",
                    picker.methods.count { it.returnType == LEFT_OUT_IMMUTABLE_LIST } > loops.size)
                val context = PatchContexts.of(listOf(bar, pile, picker, reaction))
                val sites = findLeftOutSites()
                assertEquals("$name: the loops' class is the one the bar asks", picker.type, sites.picker)
                assertEquals("$name: the no-reaction type is a static of the reaction type", reaction.type, sites.none.type)
                assertEquals("$name: the id is a String field of the reaction type", reaction.type to "Ljava/lang/String;",
                    sites.id.definingClass to sites.id.type)
                leaveOutReactions()

                val ask1 = "${reaction.type}->$LEFT_OUT_FACE(${reaction.type})${reaction.type}"
                val list = "${picker.type}->$LEFT_OUT_LIST($LEFT_OUT_IMMUTABLE_LIST)$LEFT_OUT_IMMUTABLE_LIST"
                for (loop in loops) {
                    val before = loop.method.implementation!!.instructions.toList()
                    val patched = context.mutableClassDefBy(picker.type).methods.single {
                        it.name == loop.method.name &&
                            it.parameterTypes.map(CharSequence::toString) == loop.method.parameterTypes.map(CharSequence::toString)
                    }.implementation!!.instructions.toList()
                    val where = "$name: ${picker.type}->${loop.method.name}"
                    assertEquals("$where: a fresh pass first", LEFT_OUT_PASS, patched[0].call())
                    val asks = patched.indices.filter { patched[it].call() == ask1 }
                    assertEquals("$where: asks about the reaction type once", 1, asks.size)
                    val ask = asks.single()
                    assertEquals("$where: right after Facebook takes the type",
                        listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT),
                        patched.subList(ask - 1, ask + 2).map { it.opcode })
                    assertEquals("$where: hands the type's own register", listOf(loop.register), patched[ask].registers())
                    assertEquals("$where: and takes the answer back into it", loop.register,
                        (patched[ask + 1] as OneRegisterInstruction).registerA)
                    val fallbacks = patched.indices.filter { patched[it].call() == list }
                    assertEquals("$where: every list it returns passes the fallback", loop.returns.size, fallbacks.size)
                    for (at in fallbacks) {
                        val returned = (patched[at + 2] as OneRegisterInstruction).registerA
                        assertEquals("$where: the fallback sits before a return", Opcode.RETURN_OBJECT, patched[at + 2].opcode)
                        assertEquals("$where: handed the returned list", listOf(returned), patched[at].registers())
                        assertEquals("$where: and returns its answer", returned, (patched[at + 1] as OneRegisterInstruction).registerA)
                    }
                    val added = setOf(0, ask, ask + 1) + fallbacks.flatMap { listOf(it, it + 1) }
                    assertEquals("$where: the rest is Facebook's", before.map { it.opcode.kind() },
                        patched.indices.filterNot { it in added }.map { patched[it].opcode.kind() })
                }

                // The face getter tags at each return, and a branch onto a return lands on the tag.
                val tag = "${reaction.type}->$LEFT_OUT_TAG_FACE($DRAWABLE${reaction.type})V"
                val getterBefore = reaction.methods.single { it.name == face.name && it.parameterTypes.isEmpty() && it.returnType == DRAWABLE }
                val getter = context.mutableClassDefBy(reaction.type).methods.single {
                    it.name == face.name && it.parameterTypes.isEmpty() && it.returnType == DRAWABLE
                }
                val getterCode = getter.implementation!!.instructions.toList()
                val tags = getterCode.indices.filter { getterCode[it].call() == tag }
                val returns = getterBefore.implementation!!.instructions.count { it.opcode == Opcode.RETURN_OBJECT }
                assertEquals("$name: face getter: a tag before each return", returns, tags.size)
                val self = getter.implementation!!.registerCount - 1
                for (at in tags) {
                    assertEquals("$name: face getter: the tag sits before a return", Opcode.RETURN_OBJECT, getterCode[at + 1].opcode)
                    assertEquals("$name: face getter: tagged with the returned face and this",
                        listOf((getterCode[at + 1] as OneRegisterInstruction).registerA, self), getterCode[at].registers())
                }
                val flow = ControlFlow.of(getter)
                val jumps = getterCode.indices.filter { getterCode[it] is OffsetInstruction }
                assertTrue("$name: face getter: no branch lands on a return past its tag", jumps.none { from ->
                    flow.normal[from].any { to -> getterCode[to].opcode == Opcode.RETURN_OBJECT && to - 1 in tags }
                })
                val stockCode = getterBefore.implementation!!.instructions.toList()
                val stockFlow = ControlFlow.of(getterBefore)
                val stockJumpsOntoReturn = stockCode.indices.count { from ->
                    stockCode[from] is OffsetInstruction && stockFlow.normal[from].any { stockCode[it].opcode == Opcode.RETURN_OBJECT }
                }
                assertEquals("$name: face getter: each branch Facebook aims at a return lands on its tag", stockJumpsOntoReturn,
                    jumps.count { from -> flow.normal[from].any { it in tags } })

                // The token pile asks before it paints.
                val draw = context.mutableClassDefBy(pile.type).methods.single { isDrawMethod(it, "draw") }
                    .implementation!!.instructions.toList()
                assertEquals("$name: token pile: asks the extension, returns early",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    draw.take(4).map { it.opcode })
                assertEquals("$name: token pile: the question", LEFT_OUT_BLANK, draw[0].call())
                checked += name
            }
        }
        assertTrue("no declared build's bundle was checked", checked.isNotEmpty())
    }

    /** Reads a widened goto as the goto it was, since an insert can push a branch past a short one's reach. */
    private fun Opcode.kind(): Opcode = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this
}
