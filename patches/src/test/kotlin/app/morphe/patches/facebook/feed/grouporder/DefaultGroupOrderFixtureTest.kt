/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.grouporder

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Default group order (D#763) on every declared Facebook build: one method reads the order Facebook
 * remembers for a group, everything that calls it asks one flag first, the order's enum has the
 * three names the extension answers, and the patch, run on those classes, asks the extension first
 * in the flag and at every answer of the reader.
 */
class DefaultGroupOrderFixtureTest {
    /** The names DefaultGroupOrderTest pins for Most relevant, Recent activity and New posts. */
    private val names = listOf("TOP_POSTS", "RECENT_ACTIVITY", "CHRONOLOGICAL")

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    /** Where each jump in [method] lands, by the jump's index. */
    private fun jumps(method: Method): Map<Int, Int> {
        val code = method.body()
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        return code.withIndex().filter { it.value is OffsetInstruction && it.value.opcode.name.let { name -> name.startsWith("if-") || name.startsWith("goto") } }
            .associate { (at, jump) -> at to addresses.indexOf(addresses[at] + (jump as OffsetInstruction).codeOffset) }
    }

    /** The reader, as the patch finds it, and the classes the patch reads to find it. */
    private fun reader(bundle: File): Pair<Method, List<ClassDef>> {
        val holders = FixtureDex.classesHolding(bundle, READS_THE_ORDER)
        val tables = holders.associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        val readers = holders.flatMap { holder -> holder.methods.filter { readsAnOrder(it) && holdsString(it, READS_THE_ORDER) } } +
            FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
                readsAnOrder(it) && !holdsString(it, READS_THE_ORDER) && namesString(it, READS_THE_ORDER, resolve)
            }
        assertEquals("${bundle.name}: methods reading a group's order", 1, readers.size)
        return readers.single() to holders
    }

    @Test
    fun `each declared build remembers a group's order the way the patch reads it, and the patch goes in`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val (reader, holders) = reader(bundle)
                val callers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == reader.definingClass } }) {
                    flagsBefore(it, reader).isNotEmpty()
                }
                // The group page asks for its posts through its own fetch class, whose name is kept.
                assertTrue("$name: the group page's fetch reads it: ${callers.map { it.definingClass }}",
                    callers.any { it.definingClass == "Lcom/facebook/groups/feed/ui/surfacespec/GroupsMallDataFetch;" })
                val flags = callers.flatMap { flagsBefore(it, reader) }
                assertTrue("$name: a caller asks no flag first", flags.none { it == null })
                val flag = flags.filterNotNull().distinctBy { it.toString() }.single()

                val order = FixtureDex.classes(bundle, setOf(reader.returnType)).getValue(reader.returnType)
                val strings = order.methods.single { it.name == "<clinit>" }.let { clinit -> names.filter { holdsString(clinit, it) } }
                assertEquals("$name: the enum's own names", names, strings)

                val types = callers.map { it.definingClass }.toSet() + flag.definingClass + reader.definingClass
                val classes = (FixtureDex.classes(bundle, types).values + holders).distinctBy { it.type }
                val flagBefore = classes.single { it.type == flag.definingClass }.methods.single { it.toString() == flag.toString() }.body()
                val answers = reader.body().count { it.opcode == Opcode.RETURN_OBJECT }
                val context = PatchContexts.of(classes)
                with(context) { openGroupsInTheChosenOrder() }

                assertFlag(name, context, flag, flagBefore)
                assertReader(name, context, reader, answers)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The flag asks the extension first, answers its yes, and otherwise runs as it did. */
    private fun assertFlag(name: String, context: BytecodePatchContext, flag: MethodReference, before: List<Instruction>) {
        val after = context.mutableClassDefBy(flag.definingClass).methods.single { it.toString() == flag.toString() }
        val code = after.body()
        assertEquals("$name: the extension is asked first", "$GROUP_ORDER_CLASS->remembers()Z", code[0].called())
        assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN), code.subList(1, 4).map { it.opcode })
        assertEquals("$name: a no goes on to Facebook's own flag", 4, jumps(after)[2])
        assertEquals("$name: which is as it was", before.map { it.opcode }, code.drop(4).map { it.opcode })
    }

    /** Every answer of the reader goes past the extension first, however it's reached. */
    private fun assertReader(name: String, context: BytecodePatchContext, reader: Method, answers: Int) {
        val after = context.mutableClassDefBy(reader.definingClass).methods.single { it.toString() == reader.toString() }
        val code = after.body()
        val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
        assertEquals("$name: the reader's answers", answers, returns.size)
        val toOrder = nameToOrder(reader)!!
        // The shared lookup takes the constant for an unknown name first and has its answer cast.
        val cast = if (toOrder.fallback == null) 0 else 1
        val jumps = jumps(after)
        for (at in returns) {
            val asked = at - 5 - 2 * cast
            assertEquals("$name: the extension is asked", "$GROUP_ORDER_CLASS->orderFor(Ljava/lang/Object;)Ljava/lang/String;", code[asked].called())
            assertEquals("$name: null keeps Facebook's answer", Opcode.IF_EQZ, code[asked + 2].opcode)
            assertEquals("$name: null keeps Facebook's answer", at, jumps[asked + 2])
            assertEquals("$name: a name becomes the order", toOrder.call.toString(), code[at - 2 - cast].called())
            val answered = (code[at] as OneRegisterInstruction).registerA
            assertEquals("$name: in the register answered", answered, (code[at - 1 - cast] as OneRegisterInstruction).registerA)
            if (cast == 1) {
                assertEquals("$name: an unknown name gets the constant the reader hands over", toOrder.fallback.toString(),
                    (code[at - 4] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the lookup's answer is cast to the order", listOf(Opcode.CHECK_CAST, answered, reader.returnType),
                    code[at - 1].let { listOf(it.opcode, (it as OneRegisterInstruction).registerA, (it as ReferenceInstruction).reference.toString()) })
            }
            assertTrue("$name: the name doesn't overwrite the answer", (code[asked + 1] as OneRegisterInstruction).registerA != answered)
            assertEquals("$name: jumps past the extension to an answer", listOf(asked + 2), jumps.filterValues { it == at }.keys.toList())
        }
    }
}
