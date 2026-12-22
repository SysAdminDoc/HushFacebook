/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.hook

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The held rows hooks on every Facebook build the bundle declares: exactly one class holding the
 * RecyclerBinder's applyReadyBatches trace answers the hook's rule, its row holder and Litho's
 * ComponentTree give the helper its reads, and the patch adds the helper to the holder and puts the
 * extension's answer in front of the if-nez on the holder's own, with the rest of applyReadyBatches
 * left as it was. Exactly one commit step holding Litho's dropped layout log calls the same layout
 * test, and the patch swaps that call for a helper added to ComponentTree and changes nothing else.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HeldInsertsFixtureTest {
    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.call(): String? = ((this as? ReferenceInstruction)?.reference)?.toString()

    private fun Instruction.registers(): List<Int> = when (this) {
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        else -> emptyList()
    }

    /**
     * How many places applyReadyBatches asks the holder's layout check, per build. 589 (arm64
     * `LX/01Tj;->A0W`) asks it once, in the loop over a batch's inserts. 591.1.0.61.56 (arm64
     * `LX/01h5;->A0e`, read 2026-12-22) also asks it in a second loop behind a config flag and of a
     * batch's only insert, with an if-ne against a 1.
     */
    private val siteCounts = mapOf(
        "589.0.0.103.55" to 1,
        "591.1.0.61.56" to 3,
    )

    @Test
    fun `each declared build lets a row in that only an accessibility change holds back`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, APPLY_READY_BATCHES)
                val candidates = owners.associateWith(::heldInsertCandidates).filterValues { it.isNotEmpty() }
                assertEquals("$name: RecyclerBinders among ${owners.map { it.type }}", 1, candidates.size)
                val holderTypes = candidates.values.single().map { it.layoutCheck.definingClass }.toSet()
                val classes = FixtureDex.classes(bundle, holderTypes + COMPONENT_TREE)
                val found = heldInsertSites(candidates.values.single(), classes::get, classes.getValue(COMPONENT_TREE))
                assertNotNull("$name: one layout check among ${candidates.values.single().map { it.layoutCheck }.distinct()}", found)
                val (sites, parts) = found!!
                val site = sites.first()
                assertEquals("$name: every site asks the one check", setOf(site.layoutCheck), sites.map { it.layoutCheck }.toSet())
                assertEquals("$name: every site is in applyReadyBatches", setOf(site.method), sites.map { it.method }.toSet())
                assertEquals("$name: every site reads the one holder field", setOf(site.holderField), sites.map { it.holderField }.toSet())
                assertEquals("$name: places asking the layout check", siteCounts.getValue(version), sites.size)
                val holderType = site.layoutCheck.definingClass
                val holder = classes.getValue(holderType)
                assertEquals("$name: the layouts are the tree's", setOf(COMPONENT_TREE), parts.layouts.map { it.definingClass }.toSet())
                assertEquals("$name: the size test is the layout's", parts.layouts[0].type, parts.fits.definingClass)

                // Litho's commit step runs the same layout test on a layout it finished.
                val tree = classes.getValue(COMPONENT_TREE)
                val dropOwners = FixtureDex.classesHolding(bundle, LAYOUT_DROPPED)
                val drops = dropOwners.mapNotNull { droppedLayoutSite(it, tree) }
                assertEquals("$name: commit steps among ${dropOwners.map { it.type }}", 1, drops.size)
                val drop = drops.single()
                assertEquals("$name: the commit's size test is the holder's", parts.fits, drop.fits)

                val before = site.method.body()
                val commitBefore = drop.method.body()

                // #755: Litho can attach the same row after its media fetcher has closed.
                // Of the two attach callbacks, only one checked for CLOSED before subscribing.
                // 591's Android 9 fetcher asks a string table for its message.
                val message = "Calling method of closed() fetcher"
                val register = FixtureDex.methodsNaming(bundle, message) { method ->
                    method.parameterTypes.size == 1 && method.returnType == "V" &&
                        method.implementation?.instructions?.any {
                            it.call() == "Ljava/util/concurrent/CopyOnWriteArrayList;->add(Ljava/lang/Object;)Z"
                        } == true
                }.single()
                val fetchers = FixtureDex.classesHolding(bundle, message) +
                    FixtureDex.classes(bundle, setOf(register.definingClass)).values
                val close = fetchers.last().methods.single { m ->
                    m.parameterTypes.isEmpty() && m.returnType == "V" && m.implementation?.instructions?.any {
                        it.call() == "Ljava/util/concurrent/CopyOnWriteArrayList;->clear()V"
                    } == true
                }
                val registerCall = register.toString()
                val closeCall = close.toString()
                val effects = FixtureDex.methodsWhere(bundle, { dex -> dex.methodSection.any { it == register || it == close } }) {
                    it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;" &&
                        it.implementation?.instructions?.any { ins -> ins.call() == registerCall || ins.call() == closeCall } == true
                }
                val attach = effects.single { it.body().count { ins -> ins.call() == register.toString() } == 2 }
                val cleanup = effects.single { m -> m.body().any { it.call() == close.toString() } }
                val callbacks = FixtureDex.classes(bundle, setOf(attach.definingClass, cleanup.definingClass)).values
                val context = PatchContexts.of(
                    (owners.filter { it.type != holderType } + holder + tree + dropOwners + fetchers + callbacks)
                        .distinctBy { it.type },
                )
                heldInsertsPatch.execute(context)
                val rebound = context.mutableClassDefBy(attach.definingClass).methods.single {
                    it.name == attach.name && it.parameterTypes.isEmpty() && it.returnType == attach.returnType
                }
                checkMediaAttach(name, register, attach, rebound)
                val release = context.mutableClassDefBy(cleanup.definingClass).methods.single {
                    it.name == cleanup.name && it.parameterTypes.isEmpty() && it.returnType == cleanup.returnType
                }
                checkMediaCleanup(name, register, close, cleanup, release)

                // The helper: static, takes the holder, and reads the tree, both specs, both layouts
                // and the layout's size test, which never compares the accessibility state.
                val helper = context.mutableClassDefBy(holderType).methods.single { it.name == LAID_OUT_HELPER }
                assertTrue("$name: the helper is static", AccessFlags.STATIC.isSet(helper.accessFlags))
                assertEquals("$name: the helper's parameters", listOf(holderType), helper.parameterTypes.map(CharSequence::toString))
                val reads = helper.body().mapNotNull { it.call() }
                for (field in listOf(parts.tree, parts.width, parts.height) + parts.layouts) {
                    assertTrue("$name: the helper reads $field", field.toString() in reads)
                }
                assertEquals("$name: the helper tests each layout", 2, reads.count { it == parts.fits.toString() })

                val patched = context.mutableClassDefBy(site.method.definingClass).methods.single {
                    it.name == site.method.name &&
                        it.parameterTypes.map(CharSequence::toString) == site.method.parameterTypes.map(CharSequence::toString)
                }
                val after = patched.body()
                val flow = ControlFlow.of(patched)
                // Each hook goes in front of its branch, pushed down by the hooks above it.
                val starts = sites.sortedBy { it.index }.mapIndexed { above, it -> it to it.index + 6 * above }
                for ((at, start) in starts) {
                    val added = after.subList(start, start + 6)
                    assertEquals(
                        "$name: the hook at ${at.index}",
                        listOf(Opcode.IF_NEZ, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT),
                        added.map { it.opcode },
                    )
                    assertEquals("$name: the holder read again at ${at.index}", at.holderField.toString(), added[1].call())
                    assertEquals("$name: off the operation", at.op, (added[1] as TwoRegisterInstruction).registerB)
                    assertEquals("$name: the helper", "$holderType->$LAID_OUT_HELPER($holderType)Z", added[2].call())
                    assertEquals("$name: the extension", LET_IN, added[4].call())
                    assertEquals("$name: the holder's own branch after it", before[at.index].opcode, after[start + 6].opcode)
                    assertEquals("$name: on the answer's register", at.answer, (added[0] as OneRegisterInstruction).registerA)
                    assertEquals("$name: which the extension's answer fills", at.answer, (added[5] as OneRegisterInstruction).registerA)
                    // A holder with its layout skips the hook and goes straight to its own branch.
                    val skip = flow.normal[start].single { it != start + 1 }
                    assertEquals("$name: where a laid out holder goes at ${at.index}", start + 6, skip)
                }
                assertEquals("$name: one ask per site", sites.size, after.count { it.call() == LET_IN })
                val hooks = starts.flatMap { (_, start) -> start until start + 6 }.toSet()
                assertEquals("$name: the rest of applyReadyBatches", before.map { it.opcode },
                    after.filterIndexed { index, _ -> index !in hooks }.map { it.opcode })

                // The tree's helper: the test's own answer, then the size test, then the extension.
                val committable = context.mutableClassDefBy(COMPONENT_TREE).methods.single { it.name == COMMITTABLE_HELPER }
                assertTrue("$name: the tree's helper is static", AccessFlags.STATIC.isSet(committable.accessFlags))
                assertEquals("$name: the tree's helper takes the test's parameters",
                    drop.test.parameterTypes.map(CharSequence::toString), committable.parameterTypes.map(CharSequence::toString))
                assertEquals("$name: what the tree's helper calls",
                    listOf(drop.test.toString(), drop.fits.toString(), KEEP_LAYOUT), committable.body().mapNotNull { it.call() })

                // The commit step calls the helper instead, on the same registers, and nothing else moves.
                val commit = context.mutableClassDefBy(drop.method.definingClass).methods.single {
                    it.name == drop.method.name && it.returnType == drop.method.returnType &&
                        it.parameterTypes.map(CharSequence::toString) == drop.method.parameterTypes.map(CharSequence::toString)
                }
                val commitAfter = commit.body()
                assertEquals("$name: the commit's call", committableCall(drop), commitAfter[drop.index].call())
                assertEquals("$name: on the same registers", commitBefore[drop.index].registers(), commitAfter[drop.index].registers())
                assertEquals("$name: the commit's opcodes", commitBefore.map { it.opcode }, commitAfter.map { it.opcode })
                assertEquals("$name: the commit's other references",
                    commitBefore.filterIndexed { index, _ -> index != drop.index }.map { it.call() },
                    commitAfter.filterIndexed { index, _ -> index != drop.index }.map { it.call() })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    // #760: a second removal of the same media card must not try to close its fetcher twice.
    private fun checkMediaCleanup(name: String, register: Method, close: Method, cleanup: Method, patched: Method) {
        val original = cleanup.body()
        val call = original.indices.single { original[it].call() == close.toString() }
        val guard = call - 3
        val before = ControlFlow.of(cleanup)
        val after = ControlFlow.of(patched)
        val bypass = original.indices.single { original[it].opcode == Opcode.GOTO && before.normal[it] == listOf(call) }
        assertEquals("$name: the second cleanup must use the same CLOSED check", listOf(guard), after.normal[bypass])
        val code = patched.body()
        assertEquals(register.body().subList(2, 4).map { it.call() }, code.subList(guard, call - 1).map { it.call() })
        assertEquals("$name: test the fetcher being closed", code[call].registers().single(),
            (code[guard] as TwoRegisterInstruction).registerB)
        assertEquals(Opcode.IF_EQ, code[call - 1].opcode)
        assertEquals("$name: close a live fetcher, skip an already closed one",
            setOf(call, after.normal[call + 1].single()), after.normal[call - 1].toSet())
        assertEquals(original.map { it.opcode }, code.map { it.opcode })
        assertEquals(original.map { it.call() }, code.map { it.call() })
        for (i in original.indices) if (i != bypass) {
            assertEquals("$name: retain every other cleanup branch at $i", before.normal[i], after.normal[i])
        }
    }

    private fun checkMediaAttach(name: String, register: Method, attach: Method, patched: Method) {
        val original = attach.body()
        val code = patched.body()
        val call = original.indices.single {
            original[it].call() == register.toString() && original[it - 3].opcode != Opcode.IF_EQ
        }
        val guard = code.subList(call, call + 3)
        assertEquals("$name: a recycled row must check for CLOSED before adding a listener",
            listOf(Opcode.IGET_OBJECT, Opcode.SGET_OBJECT, Opcode.IF_EQ), guard.map { it.opcode })
        assertEquals("$name: compare the fetcher's own status and CLOSED sentinel",
            register.body().subList(2, 4).map { it.call() }, guard.take(2).map { it.call() })
        val status = guard[0] as TwoRegisterInstruction
        val closed = guard[1] as OneRegisterInstruction
        val branch = guard[2] as TwoRegisterInstruction
        assertEquals("$name: check the registering fetcher", original[call].registers().first(), status.registerB)
        assertEquals(listOf(status.registerA, closed.registerA), listOf(branch.registerA, branch.registerB))
        val live = RegisterLiveness.of(attach).liveInto(call)
        assertTrue("$name: preserve the listener and cleanup arguments",
            branch.registerA != branch.registerB && branch.registerA !in live && branch.registerB !in live)
        val before = ControlFlow.of(attach)
        val after = ControlFlow.of(patched)
        assertEquals("$name: open registers, closed skips only registration and still builds the detach callback",
            setOf(call + 3, call + 4), after.normal[call + 2].toSet())
        assertEquals(original.size + 3, code.size)
        for (i in original.indices) {
            val moved = if (i < call) i else i + 3
            assertEquals("$name: instruction $i", original[i].opcode, code[moved].opcode)
            assertEquals("$name: reference $i", original[i].call(), code[moved].call())
            assertEquals("$name: arguments $i", original[i].registers(), code[moved].registers())
            assertEquals("$name: preserve every switch case and cleanup path from $i",
                before.normal[i].map { if (it <= call) it else it + 3 }, after.normal[moved])
        }
    }
}
