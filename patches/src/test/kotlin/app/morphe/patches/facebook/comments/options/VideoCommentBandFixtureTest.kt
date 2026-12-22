/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.reels.hold.isReelPillConstructor
import app.morphe.patches.facebook.reels.hold.isReelPillStates
import app.morphe.patches.facebook.reels.hold.pillRender
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hide the video comment box in the Shorts viewer a feed video opens in (#375), on every Facebook
 * build the bundle declares (arm64 and armv7): exactly one method hands on a comment bar it just
 * built. Up to 585 it hands it back, and after the hook it asks the extension right before that
 * return and hands back null on a yes, with Facebook's return the only place a no lands. On 586 it's
 * the root's render, which jumps to where its picks meet, and the hook in front of that goto leaves
 * null in the bar's register on a yes, as the root's own no-bar path does. The root tells the
 * extension first thing that a render starts, hands it the bar its pick got back and the viewer's
 * config right after the pick, and reads one band height (the static that adds 44 dp) twice for the
 * seek bar; after the hook each read hands the extension its dp, and only the read reaches that hook.
 * 588's Android 9+ build picks through a method handing the builder's bar straight back, which stays
 * Facebook's, and its root hands the config to a private helper that makes both reads, so the read
 * hooks go there. The config is loaded once, on every path before the pick, and no other write of its register gets
 * back to the pick (587's armv7 root reuses it on the way to a return). The one caller of vddVideoSlotHeightPx,
 * the viewer's list root, reads the same band height once, the dp it gets is what reaches the height
 * function's band, and after the hook that read hands the extension its dp and the config. The height
 * function itself stays Facebook's, and so does the code around each hook. Reads the fixture bundles
 * from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class VideoCommentBandFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Method.params() = parameterTypes.map(CharSequence::toString)

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    /** The registers an invoke is handed, in order. */
    private fun Instruction.handedAll(): List<Int> = (this as? FiveRegisterInstruction)?.let { call ->
        listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
    } ?: (this as RegisterRangeInstruction).let { call -> (call.startRegister until call.startRegister + call.registerCount).toList() }

    /** The one register a band height read is handed. */
    private fun Instruction.handed() = handedAll().also { assertEquals(1, it.size) }.single()

    /** Opcodes with a goto at any width and no padding nops, as the patcher may widen one or pad a payload. */
    private fun List<Instruction>.opcodes() = map {
        if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode
    }.filter { it != Opcode.NOP }

    /**
     * How many times each declared build's root writes its config's register besides the load, read
     * 2026-11-18: once on both 588 roots (arm64 LX/0Alc;->render 1387, armv7 LX/0Alf;->render 1386,
     * `move-object v13, v0` for a builder argument on the way to a return), and once on the Android 9+
     * build's (LX/0AtF;->render 1085, `move-object v13, v1`, read 2026-11-19). 589 writes it three
     * more times on both phone roots and none on its Android 9 build's (read 2026-12-05 from this test);
     * 590 once on its arm64 root (read 2026-12-13 from this test).
     */
    private val configOverwrites = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to 3,
            "armeabi-v7a" to 3,
            "arm64-v8a-minapi28-storeless" to 0,
        ),
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to 1,
            "armeabi-v7a" to 1,
            "arm64-v8a-minapi28-storeless" to 1,
        ),
    )

    /** How [method] is named in a call of it. */
    private fun called(method: Method) =
        "${method.definingClass}->${method.name}(${method.params().joinToString("")})${method.returnType}"

    private fun configOverwrites(version: String, bundle: String): Int {
        val abi = bundle.substringAfter("-$version-").substringBefore(".apkm")
        return configOverwrites[version]?.get(abi) ?: throw AssertionError("$bundle: no pin for the root's other config writes")
    }

    /** The indices of [method] reachable from [from], [from] included. */
    private fun reachable(method: Method, from: Int, through: Int? = null): Set<Int> {
        val flow = ControlFlow.of(method)
        val seen = mutableSetOf<Int>()
        val next = ArrayDeque(listOf(from))
        while (next.isNotEmpty()) {
            val at = next.removeFirst()
            // A write at [through] ends what came before it, unless it throws first.
            if (seen.add(at)) next += (if (at == through) emptyList() else flow.normal[at]) + flow.exceptional[at]
        }
        return seen
    }

    /** The last instruction of [code] before [at] that writes [register]. */
    private fun lastWrite(code: List<Instruction>, register: Int, at: Int) = (at - 1 downTo 0).first { index ->
        code[index].opcode.setsRegister() && (code[index] as? OneRegisterInstruction)?.registerA == register
    }

    /**
     * The comment bars, the classes that build one, and the classes with the viewer's height function
     * or a call of it in [bundle].
     */
    private fun holders(bundle: File, bars: Set<String>): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            val heights = dex.stringSection.any { it == VDD_SLOT_HEIGHT }
            if (!heights && dex.typeSection.none { it in bars }) return@forEach
            dex.classes.filterTo(found) { classDef ->
                !classDef.type.startsWith(EXTENSION_CLASSES) && (classDef.type in bars || classDef.methods.any {
                    it.name == VDD_SLOT_HEIGHT || videoSlotCalls(it).isNotEmpty() || videoCommentBarReturns(it, bars).isNotEmpty() ||
                        videoCommentBarJumps(it, bars).isNotEmpty()
                })
            }
        }
        return found.map(ImmutableClassDef::of)
    }

    /** The classes [method] calls a static of. */
    private fun staticCallees(method: Method) = method.body().filter {
        it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE
    }.mapNotNull { ((it as ReferenceInstruction).reference as? MethodReference)?.definingClass }.toSet()

    /** Where the original instruction at [at] lands once [inserted] (original index to how many go in front of it) went in. */
    private fun moved(at: Int, inserted: Map<Int, Int>) = at + inserted.filterKeys { it <= at }.values.sum()

    /**
     * Checks [after], [before] with [hook] after each band height read at [reads] and [others] in
     * front of other original indices: the read stays, the hook gets its dp (and its config when
     * [withConfig]) and the answer takes the dp's place, only the read reaches the hook, and the rest
     * is Facebook's. Gives back where everything went in.
     */
    private fun assertBandHooked(
        name: String,
        what: String,
        before: Method,
        after: Method,
        reads: List<Int>,
        hook: String,
        withConfig: Boolean,
        others: Map<Int, Int>,
    ): Map<Int, Int> {
        val code = before.body()
        val patched = after.body()
        val flow = ControlFlow.of(after)
        val inserted = others + reads.associate { it + 2 to if (withConfig) 8 else 2 }
        for (read in reads) {
            val moved = moved(read, inserted)
            assertEquals("$name: $what's band read at $read stays", code[read].called(), patched[moved].called())
            val dp = (patched[moved + 1] as OneRegisterInstruction).registerA
            val config = code[read].handed()
            assertNotEquals("$name: $what's read at $read keeps its dp over its config", config, dp)
            val pass = moved + if (withConfig) 8 else 2
            var viewer = -1
            if (withConfig) {
                val fromList = patched[moved + 2]
                assertEquals("$name: the list reads the entry before any config is marked", Opcode.IGET_OBJECT, fromList.opcode)
                val metadata = (fromList as ReferenceInstruction).reference as FieldReference
                val entry = (patched[moved + 4] as ReferenceInstruction).reference as FieldReference
                assertEquals(before.definingClass, metadata.definingClass)
                assertEquals(metadata.type, entry.definingClass)
                assertEquals("Lcom/facebook/privatesharing/receiver/replybar/fbreels/model/ReplyBarEntryParams;", entry.type)
                assertEquals(Opcode.IF_EQZ, patched[moved + 3].opcode)
                assertEquals(setOf(moved + 4, pass - 2), flow.normal[moved + 3].toSet())
                assertEquals(Opcode.IF_NEZ, patched[moved + 5].opcode)
                assertEquals("$name: a reply entry keeps its first frame before a bar is picked",
                    setOf(pass - 2, pass + 2), flow.normal[moved + 5].toSet())
                assertEquals(Opcode.IF_EQZ, patched[pass - 2].opcode)
                assertEquals(config, (patched[pass - 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: a missing config keeps Facebook's height",
                    setOf(pass - 1, pass + 2), flow.normal[pass - 2].toSet())
                val load = patched[pass - 1]
                assertEquals(Opcode.IGET_OBJECT, load.opcode)
                val source = code.first { it.opcode == Opcode.IGET_OBJECT }
                assertEquals("$name: two viewers can share a cached config, so key the list on its owner",
                    (source as ReferenceInstruction).reference, (load as ReferenceInstruction).reference)
                viewer = (load as TwoRegisterInstruction).registerA
                assertEquals((fromList as TwoRegisterInstruction).registerB, load.registerB)
                assertEquals(fromList.registerA, viewer)
                val scratch = fromList.registerA
                assertFalse("$name: reply check clobbers a live value", scratch in RegisterLiveness.of(before).liveInto(read + 2))
                assertNotEquals(config, scratch)
            }
            assertEquals("$name: $what's read at $read hands its dp to the extension", hook, patched[pass].called())
            assertEquals("$name: $what hands over the height and, for the list, the viewer",
                if (withConfig) listOf(dp, viewer) else listOf(dp), patched[pass].handedAll())
            assertEquals("$name: the answer takes the dp's place", listOf(Opcode.MOVE_RESULT, dp),
                (patched[pass + 1] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
            assertEquals("$name: only $what's read reaches the hook at $read", listOf(moved + 1),
                patched.indices.filter { moved + 2 in flow.normal[it] || moved + 2 in flow.exceptional[it] })
        }
        assertEquals("$name: the extension is asked only after $what's band reads", reads.size,
            patched.count { it.called() == hook })
        val kept = code.indices.map { moved(it, inserted) }.toSet()
        assertEquals("$name: the rest of $what is Facebook's",
            code.opcodes(), patched.filterIndexed { index, _ -> index in kept }.opcodes())
        return inserted
    }

    @Test
    fun `each declared build's Shorts viewer drops the comment bar's band, keeps the video's full height and lowers the seek bar`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val bars = FixtureDex.classesHolding(bundle, VIDEO_COMMENT_BAR)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.map { it.type }.toSet()
                assertTrue("$name: no class names \"$VIDEO_COMMENT_BAR\"", bars.isNotEmpty())
                val held = holders(bundle, bars)

                fun handOffs(find: (Method, Set<String>) -> List<Int>) = held.flatMap { classDef ->
                    classDef.methods.flatMap { method -> find(method, bars).map { Triple(classDef, method, it) } }
                }
                val returned = handOffs(::videoCommentBarReturns)
                val jumped = handOffs(::videoCommentBarJumps)
                val handOff = returned.ifEmpty { jumped }
                assertEquals("$name: methods handing on a comment bar they just built", 1, handOff.size)
                val (builderOwner, builder, at) = handOff.single()
                // 588 builds the bar in a second root too, the post chained into the viewer.
                val chained = if (returned.isEmpty()) emptyList() else jumped
                assertEquals("$name: other roots building the bar for themselves", 1, chained.size)
                // 586 builds the bar inside the root's render and jumps to where the picks meet.
                val inline = builder.body()[at].opcode != Opcode.RETURN_OBJECT
                assertTrue("$name: the bar the builder hands on is one it makes",
                    builder.body().any { it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type in bars })
                // Negative control: a builder of some other class's bar isn't this one.
                assertTrue("$name: a hand-off of another class's bar was taken",
                    videoCommentBarReturns(builder, setOf("LX/other;")).isEmpty() && videoCommentBarJumps(builder, setOf("LX/other;")).isEmpty())

                val root: Method
                val merge: Int
                val bar: Int
                // 588's Android 9+ build picks through a method that hands the builder's bar straight back.
                var picker = builder
                // 587 calls its picker from two branches that jump to one spot where the picks meet.
                var picksMeet = false
                if (inline) {
                    root = builder
                    val code = root.body()
                    assertTrue("$name: the bar goes on by a goto", code[at].opcode in setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32))
                    merge = ControlFlow.of(root).normal[at].single()
                    val barRegisters = videoBarHolders(root, at)
                    assertTrue("$name: the constructor's own register holds the bar", code[at - 1].handedAll().first() in barRegisters)
                    // Where the picks meet, the root asks whether the bar it went on with is the comment bar.
                    val asked = reachable(root, merge).filter {
                        code[it].opcode == Opcode.INSTANCE_OF && ((code[it] as ReferenceInstruction).reference as TypeReference).type in bars
                    }.map { (code[it] as TwoRegisterInstruction).registerB }.toSet()
                    assertEquals("$name: the bars the root asks about after the merge", 1, asked.size)
                    bar = asked.single()
                    assertTrue("$name: the bar the root asks about, v$bar, is the one it built in $barRegisters", bar in barRegisters)
                    // Negative control: the spot where the picks meet doesn't come right after a bar's constructor.
                    assertTrue("$name: the merge passed for a bar's hand-off", videoBarHolders(root, merge).isEmpty())
                } else {
                    val builderCallers = videoBarPickerCallers(builderOwner, builder)
                    assertEquals("$name: callers of the bar builder in its class", 1, builderCallers.size)
                    val caller = builderCallers.single()
                    val callerCode = caller.body()
                    val passes = callerCode.indices.filter { callerCode[it].called() == called(builder) }.all { call ->
                        callerCode[call + 1].opcode == Opcode.MOVE_RESULT_OBJECT && callerCode[call + 2].opcode == Opcode.RETURN_OBJECT &&
                            (callerCode[call + 1] as OneRegisterInstruction).registerA == (callerCode[call + 2] as OneRegisterInstruction).registerA
                    }
                    if (passes) picker = caller
                    assertEquals("$name: the patch's method handing the bar straight back",
                        if (passes) caller.descriptor() else null, videoBarPasser(builderOwner, builder)?.descriptor())
                    val roots = videoBarPickerCallers(builderOwner, picker)
                    assertEquals("$name: callers of the bar picker in its class", 1, roots.size)
                    root = roots.single()
                    // Negative control: the root goes on with the bar, so it doesn't pass for one handing it back.
                    assertNull("$name: the root passed for a method handing the bar straight back", videoBarPasser(builderOwner, picker))
                    val code = root.body()
                    val calls = code.indices.filter { code[it].called() == called(picker) }
                    assertTrue("$name: the root never calls the picker", calls.isNotEmpty())
                    for (pick in calls) {
                        assertEquals("$name: the root keeps the bar it picks at $pick", Opcode.MOVE_RESULT_OBJECT, code[pick + 1].opcode)
                    }
                    assertEquals("$name: the patch's picks", calls, videoBarPicks(root, picker))
                    if (calls.size == 1) {
                        merge = calls.single() + 1
                        bar = (code[merge] as OneRegisterInstruction).registerA
                    } else {
                        picksMeet = true
                        val flow = ControlFlow.of(root)
                        val meets = calls.map { pick ->
                            assertTrue("$name: the pick at $pick goes on by a goto",
                                code[pick + 2].opcode in setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32))
                            flow.normal[pick + 2].single() to (code[pick + 1] as OneRegisterInstruction).registerA
                        }.toSet()
                        assertEquals("$name: where the picks meet and the register they bring the bar in", 1, meets.size)
                        merge = meets.single().first
                        bar = meets.single().second
                        assertEquals("$name: the patch's meeting of the picks", merge to bar, videoBarPickJumps(root, calls))
                        // Where the picks meet, the root asks whether the bar it went on with is the comment bar.
                        val asked = reachable(root, merge).filter {
                            code[it].opcode == Opcode.INSTANCE_OF && ((code[it] as ReferenceInstruction).reference as TypeReference).type in bars
                        }.map { (code[it] as TwoRegisterInstruction).registerB }.toSet()
                        assertEquals("$name: the bars the root asks about after the merge", setOf(bar), asked)
                        // Negative control: the spot where the picks meet doesn't pass for one more pick.
                        assertNull("$name: the merge passed for a pick", videoBarPickJumps(root, calls + merge))
                    }
                }
                val rootCode = root.body()
                val kept = merge + 1
                // The private methods of the root's class it calls, where 588's Android 9+ build reads the band
                // height; its picker is one too and reads it for the reply bar.
                val helpers = builderOwner.methods.filter { method ->
                    AccessFlags.PRIVATE.isSet(method.accessFlags) && method.descriptor() != root.descriptor() &&
                        method.descriptor() != picker.descriptor() && rootCode.any { it.called() == called(method) }
                }
                val listFields = held.filter { owner -> owner.methods.any { videoSlotCalls(it).isNotEmpty() } }
                    .flatMap { it.instanceFields }.map { it.type }.filter { it.startsWith("LX/") }
                val bandClasses = FixtureDex.classes(bundle,
                    (staticCallees(root) + helpers.flatMap(::staticCallees) + listFields) - held.map { it.type }.toSet())
                val classes = held + bandClasses.values
                val bandHeights = classes.flatMap { classDef -> classDef.methods.filter(::isVideoBandHeight) }
                fun isBand(call: MethodReference) = bandHeights.any {
                    it.definingClass == call.definingClass && it.name == call.name && it.params() == call.parameterTypes.map(CharSequence::toString)
                }
                val afterMerge = reachable(root, merge)
                val allReads = videoBandReads(root, ::isBand)
                val ownReads = allReads.filter { it in afterMerge }
                // 586's reply bar reads the band height for itself on its way to the merge, and 587 on the
                // way to its first pick.
                assertEquals("$name: the root's other reads of the band height", if (inline || picksMeet) 1 else 0, allReads.size - ownReads.size)
                val seekBar: Method
                val seekBarCall: Int?
                if (ownReads.isEmpty()) {
                    val reading = helpers.filter { videoBandReads(it, ::isBand).isNotEmpty() }
                    assertEquals("$name: the root's helpers reading the band height", 1, reading.size)
                    seekBar = reading.single()
                    val helperCalls = rootCode.indices.filter { rootCode[it].called() == called(seekBar) }
                    assertEquals("$name: the root's calls of ${seekBar.descriptor()}", 1, helperCalls.size)
                    seekBarCall = helperCalls.single()
                    assertTrue("$name: the root calls ${seekBar.descriptor()} after its pick", seekBarCall in afterMerge && seekBarCall > kept)
                    assertEquals("$name: ${seekBar.descriptor()}'s callers in its class", listOf(root.descriptor()),
                        videoBarPickerCallers(builderOwner, seekBar).map { it.descriptor() })
                    // Negative control: a call the pick doesn't reach isn't the seek bar's.
                    assertNull("$name: a helper call before the pick passed for the seek bar's",
                        outlinedBandReads(builderOwner, root, picker, emptySet(), ::isBand))
                    // Negative control: the picker reads the band height for the reply bar, and isn't the seek bar's.
                    assertNull("$name: the picker passed for the seek bar's helper",
                        outlinedBandReads(builderOwner, root, builder, afterMerge, ::isBand))
                } else {
                    seekBar = root
                    seekBarCall = null
                }
                val seekBarCode = seekBar.body()
                val reads = if (seekBarCall == null) ownReads else videoBandReads(seekBar, ::isBand)
                assertEquals("$name: the seek bar's reads of the band height after the pick", 2, reads.size)
                if (seekBarCall == null) assertTrue("$name: the root reads the band height after its pick", reads.all { it > kept })
                val bandHeight = reads.map { seekBarCode[it].called() }.toSet()
                assertEquals("$name: every read is of the one band height", 1, bandHeight.size)
                val configs = reads.map { seekBarCode[it].handed() }.toSet()
                assertEquals("$name: every read is handed the one config", 1, configs.size)
                val config = if (seekBarCall == null) configs.single() else {
                    // The helper hands every read one of its parameters, which it never writes, and the root hands that the config.
                    val handed = configs.single()
                    val implementation = seekBar.implementation!!
                    val words = seekBar.params().map { if (it == "J" || it == "D") 2 else 1 }.sum() +
                        if (AccessFlags.STATIC.isSet(seekBar.accessFlags)) 0 else 1
                    val slot = handed - (implementation.registerCount - words)
                    assertTrue("$name: ${seekBar.descriptor()} hands its reads v$handed, not a parameter", slot >= 0)
                    assertTrue("$name: ${seekBar.descriptor()} writes its config v$handed", seekBarCode.none {
                        it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == handed
                    })
                    rootCode[seekBarCall].handedAll()[slot]
                }
                val configType = (((seekBarCode[reads.first()] as ReferenceInstruction).reference as MethodReference).parameterTypes.single()).toString()
                val writes = rootCode.indices.filter {
                    rootCode[it].opcode.setsRegister() && (rootCode[it] as? OneRegisterInstruction)?.registerA == config
                }
                val loads = writes.filter { rootCode[it].opcode == Opcode.IGET_OBJECT }
                assertEquals("$name: the root loads its config v$config once", 1, loads.size)
                val load = loads.single()
                assertEquals("$name: of the band height's config type", configType,
                    ((rootCode[load] as ReferenceInstruction).reference as FieldReference).type)
                assertTrue("$name: the config is loaded before the pick", load < merge)
                // 587's armv7 root reuses the config's register for a builder argument on its way to a
                // return; nothing from there gets back to the pick. 590's arm64 root writes it where the
                // load runs again on every way to the pick, as the patch's own check allows.
                val overwrites = writes - load
                assertEquals("$name: the root's other writes of v$config", configOverwrites(version, name), overwrites.size)
                for (overwrite in overwrites) {
                    assertTrue("$name: v$config written at $overwrite reaches the pick", kept !in reachable(root, overwrite, load))
                    // Negative control: a pick right after that write doesn't get the config.
                    assertNull("$name: the write at $overwrite passed for the config",
                        videoConfigLoad(root, config, configType, overwrite + 1))
                }
                assertEquals("$name: the patch's config load", load, videoConfigLoad(root, config, configType, kept))
                // Negative controls: a register written again, another type, or a pick the load doesn't come before.
                assertNull("$name: the bar's register passed for the config", videoConfigLoad(root, bar, configType, kept))
                assertNull("$name: another type passed for the config's", videoConfigLoad(root, config, "LX/other;", kept))
                assertNull("$name: the load passed for one before itself", videoConfigLoad(root, config, configType, load))
                if (inline || picksMeet) {
                    assertEquals("$name: the patch's kept spot", kept, keptAfterMerge(root, merge, bar, config))
                    // Negative control: a register the merge writes first thing can't be the bar.
                    val written = (rootCode[merge] as OneRegisterInstruction).registerA
                    assertTrue("$name: v$written, which the merge writes, passed for the bar",
                        runCatching { keptAfterMerge(root, merge, written, config) }.isFailure)
                }

                val slots = classes.flatMap { classDef -> videoSlotHeights(classDef.methods).map { classDef to it } }
                assertEquals("$name: static $VDD_SLOT_HEIGHT(IIZ Function0)I methods", 1, slots.size)
                val (slotOwner, slot) = slots.single()
                // Negative control: the video's height function doesn't pass for the band height.
                assertFalse("$name: the video's height passed for the band height", isVideoBandHeight(slot))
                assertTrue("$name: Facebook's height takes the band off with a sub-int",
                    slot.body().any { it.opcode == Opcode.SUB_INT_2ADDR || it.opcode == Opcode.SUB_INT })

                val lists = classes.flatMap { classDef -> classDef.methods.filter { videoSlotCalls(it).isNotEmpty() } }
                assertEquals("$name: callers of $VDD_SLOT_HEIGHT", 1, lists.size)
                val list = lists.single()
                val listCode = list.body()
                assertEquals("$name: the list's calls of $VDD_SLOT_HEIGHT", 1, videoSlotCalls(list).size)
                val listReads = videoBandReads(list, ::isBand)
                assertEquals("$name: the list's reads of the band height", 1, listReads.size)
                val listRead = listReads.single()
                assertEquals("$name: the list reads the root's band height", bandHeight.single(), listCode[listRead].called())
                // The band the height function takes off is the read's dp, as a float turned into pixels.
                val slotCall = videoSlotCalls(list).single()
                val dp = (listCode[listRead + 1] as OneRegisterInstruction).registerA
                val px = lastWrite(listCode, listCode[slotCall].handedAll()[1], slotCall)
                assertEquals("$name: the height's band comes from a call's result", Opcode.MOVE_RESULT, listCode[px].opcode)
                assertTrue("$name: that call converts a float from the read's dp v$dp", listCode[px - 1].handedAll().any { register ->
                    val float = lastWrite(listCode, register, px - 1)
                    float > listRead + 1 && listCode[float].opcode == Opcode.INT_TO_FLOAT &&
                        (listCode[float] as TwoRegisterInstruction).registerB == dp
                })
                // Negative control: the root reads no height function, so it isn't the list.
                assertTrue("$name: the root passed for the list", videoSlotCalls(root).isEmpty())

                val state = FixtureDex.classesHolding(bundle, "INITIATING_LOCK").single(::isReelPillStates)
                val speed = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == state.type } }) {
                    isReelPillConstructor(it, state.type)
                }.single()
                val pill = FixtureDex.classes(bundle, setOf(speed.definingClass)).values.single()
                val speedRender = pillRender(pill)!!
                val pillReads = videoBandReads(speedRender, ::isBand)
                assertEquals("$name: a backdrop and a speed pill inset", 2, pillReads.size)
                val context = PatchContexts.of((classes + state + pill).distinctBy { it.type })
                val band = with(context) { videoCommentBand() }
                assertEquals("$name: the patch found another bar picker", builder.descriptor(), band.builder.descriptor())
                assertEquals("$name: the patch found another bar hand-off", at, band.at)
                assertEquals("$name: the patch found another form", inline, band.jumps)
                assertEquals("$name: the patch found another root", root.descriptor(), band.root.descriptor())
                assertEquals("$name: the patch found another picker", picker.descriptor(), band.picker.descriptor())
                assertEquals("$name: the patch found another seek bar", seekBar.descriptor(), band.seekBar.descriptor())
                assertEquals("$name: the patch found another pick", kept, band.kept)
                assertEquals("$name: the patch found another config", config, band.config)
                assertEquals("$name: the patch found another kept bar", bar, band.bar)
                assertEquals("$name: the patch found other band reads", reads, band.reads)
                assertEquals("$name: the patch found another height", slot.descriptor(), band.slot.descriptor())
                assertEquals("$name: the patch found another list", list.descriptor(), band.list.descriptor())
                assertEquals("$name: the patch found another list read", listRead, band.listRead)
                assertEquals("$name: the patch found other roots building the bar",
                    chained.map { it.second.descriptor() to it.third }, band.chained.map { it.render.descriptor() to it.at })
                with(context) { dropVideoCommentBand(band) }

                for (found in band.chained) {
                    val where = "$name: ${found.render.descriptor()}"
                    val original = found.render.body()
                    val hooked = context.mutableClassDefBy(found.owner.type).methods.single { it.descriptor() == found.render.descriptor() }
                    val patched = hooked.body()
                    val flow = ControlFlow.of(hooked)
                    val hook = found.at
                    val free = found.free
                    val barThere = found.bar
                    val merge = ControlFlow.of(found.render).normal[hook].single()
                    assertEquals("$where: it asks right before the bar goes on", DROPS_SHORTS_COMMENT_BAR, patched[hook].called())
                    assertEquals("$where: only the bar's constructor reaches the ask", listOf(hook - 1),
                        patched.indices.filter { hook in flow.normal[it] || hook in flow.exceptional[it] })
                    assertEquals("$where: its answer is kept", listOf(Opcode.MOVE_RESULT, free),
                        (patched[hook + 1] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
                    assertNotEquals("$where: the answer overwrote the bar", barThere, free)
                    assertTrue("$where: the hook writes v$free, which isn't a local", free < hooked.localRegisterCount())
                    assertFalse("$where: it reads v$free after the goto", free in RegisterLiveness.of(found.render).liveInto(hook))
                    assertEquals("$where: tests the answer", listOf(Opcode.IF_EQZ, free),
                        (patched[hook + 2] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
                    // A const/4 can't name a register past v15 (591's Android 9 build keeps the bar in v36).
                    val none = if (barThere > 15) Opcode.CONST_16 else Opcode.CONST_4
                    assertEquals("$where: a yes leaves null in the bar's register", listOf(none, barThere, 0),
                        patched[hook + 3].let { listOf(it.opcode, (it as OneRegisterInstruction).registerA, (it as NarrowLiteralInstruction).narrowLiteral) })
                    assertEquals("$where: a no goes straight to Facebook's goto", setOf(hook + 3, hook + 4), flow.normal[hook + 2].toSet())
                    assertEquals("$where: the goto still lands where it did", setOf(if (merge > hook) merge + 4 else merge), flow.normal[hook + 4].toSet())
                    assertEquals("$where: the rest is Facebook's", original.opcodes(),
                        (patched.subList(0, hook) + patched.drop(hook + 4)).opcodes())
                    // Facebook's own no-bar path brings null to the same spot in the same register.
                    val before = ControlFlow.of(found.render)
                    assertTrue("$where: no path of its own brings null to $merge in v$barThere", original.indices.any { nulled ->
                        nulled != hook && merge in before.normal[nulled] && original[nulled].opcode == none &&
                            (original[nulled] as OneRegisterInstruction).registerA == barThere &&
                            (original[nulled] as NarrowLiteralInstruction).narrowLiteral == 0
                    })
                }

                if (!inline) {
                    val hookedBuilder = context.mutableClassDefBy(builderOwner.type).methods
                        .single { it.name == builder.name && it.params() == builder.params() && it.returnType == builder.returnType }
                    val original = builder.body()
                    val patched = hookedBuilder.body()
                    assertTrue("$name: the picker starts the pick over, which is the root's to do once a render",
                        patched.none { it.called() == PICKING_SHORTS_BAR || it.called() == KEPT_SHORTS_BAR })
                    val hook = at
                    val built = (original[at] as OneRegisterInstruction).registerA
                    assertEquals("$name: the builder asks right before the return", DROPS_SHORTS_COMMENT_BAR, patched[hook].called())
                    assertEquals("$name: its answer is kept", Opcode.MOVE_RESULT, patched[hook + 1].opcode)
                    val free = (patched[hook + 1] as OneRegisterInstruction).registerA
                    assertNotEquals("$name: the answer overwrote the bar", built, free)
                    assertTrue("$name: the hook writes v$free, which isn't a local", free < hookedBuilder.localRegisterCount())
                    assertEquals("$name: tests the answer", Opcode.IF_EQZ, patched[hook + 2].opcode)
                    assertEquals("$name: a yes hands back null", listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT),
                        patched.subList(hook + 3, hook + 5).map { it.opcode })
                    assertEquals("$name: null, from the answer's register", listOf(free, free),
                        patched.subList(hook + 3, hook + 5).map { (it as OneRegisterInstruction).registerA })
                    assertEquals("$name: a no hands back Facebook's bar", built, (patched[hook + 5] as OneRegisterInstruction).registerA)
                    assertEquals("$name: a no lands on Facebook's return", setOf(hook + 3, hook + 5),
                        ControlFlow.of(hookedBuilder).normal[hook + 2].toSet())
                    assertEquals("$name: Facebook's code before the return stays",
                        original.subList(0, at).opcodes(), patched.subList(0, hook).opcodes())
                    assertEquals("$name: Facebook's code from the return on stays",
                        original.drop(at).opcodes(), patched.drop(hook + 5).opcodes())
                }

                val hookedRoot = context.mutableClassDefBy(builderOwner.type).methods
                    .single { it.name == root.name && it.params() == root.params() && it.returnType == root.returnType }
                val rootPatched = hookedRoot.body()
                val rootFlow = ControlFlow.of(hookedRoot)
                assertEquals("$name: the root tells the extension a render starts", PICKING_SHORTS_BAR, rootPatched[0].called())
                val gate = reads.first() - 3
                val seekAfter = context.mutableClassDefBy(seekBar.definingClass).methods.single {
                    it.descriptor() == seekBar.descriptor()
                }
                val choice = "$COMMENT_SHEET_OPTIONS->useShortsBand(Z)Z"
                val picked = seekAfter.body()
                val choose = picked.indexOfFirst { it.called() == choice }
                assertTrue("$name: the native no-bar choice was bypassed", choose >= 0)
                assertEquals(Opcode.IF_NE, picked[choose + 2].opcode)
                val condition = (picked[choose + 2] as TwoRegisterInstruction).registerA
                assertEquals(listOf(condition), picked[choose].handedAll())
                assertEquals(condition, (picked[choose + 1] as OneRegisterInstruction).registerA)
                val noBar = ControlFlow.of(seekAfter).normal[choose + 2].single { it != choose + 3 }
                val insets = picked.drop(noBar).take(32).mapNotNull { (it as? NarrowLiteralInstruction)?.narrowLiteral }
                assertTrue("$name: Facebook's original and V2 scrubbers keep separate insets",
                    3 in insets && 12f.toRawBits() in insets)
                val others = mutableMapOf(0 to 1, kept to 2)
                if (inline) others[at] = 4
                if (seekBarCall == null) others[gate] = 2
                val inserted = assertBandHooked(name, "the root", root, hookedRoot,
                    if (seekBarCall == null) reads else emptyList(), SHORTS_SEEK_BAR_BAND, false, others)
                if (seekBarCall != null) {
                    val hookedHelper = context.mutableClassDefBy(builderOwner.type).methods.single { it.descriptor() == seekBar.descriptor() }
                    assertBandHooked(name, "the root's helper", seekBar, hookedHelper, reads, SHORTS_SEEK_BAR_BAND, false, mapOf(gate to 2))
                }
                if (picker.descriptor() != builder.descriptor()) {
                    val hookedPasser = context.mutableClassDefBy(builderOwner.type).methods.single { it.descriptor() == picker.descriptor() }
                    assertEquals("$name: the method handing the bar back is Facebook's", picker.body().opcodes(), hookedPasser.body().opcodes())
                }
                val met = moved(merge, inserted)
                assertEquals("$name: where the root keeps its pick stays", rootCode[merge].opcode, rootPatched[met].opcode)
                val viewerRead = rootPatched[met + 1]
                assertEquals("$name: the root must mark the viewer even when its config changes",
                    Opcode.IGET_OBJECT, viewerRead.opcode)
                val rootField = (viewerRead as ReferenceInstruction).reference as FieldReference
                val listField = (list.body().first { it.opcode == Opcode.IGET_OBJECT } as ReferenceInstruction).reference as FieldReference
                assertEquals(root.definingClass, rootField.definingClass)
                assertEquals("$name: the root and list have the same viewer type", listField.type, rootField.type)
                assertNotEquals(configType, rootField.type)
                val viewer = (viewerRead as TwoRegisterInstruction).registerA
                assertEquals((rootCode[load] as TwoRegisterInstruction).registerB, viewerRead.registerB)
                assertFalse("$name: the viewer read clobbers a live value", viewer in RegisterLiveness.of(root).liveInto(kept))
                assertEquals(KEPT_SHORTS_BAR, rootPatched[met + 2].called())
                assertEquals("$name: keep the config for the speed pill and the owner for the list",
                    listOf(bar, config, viewer), rootPatched[met + 2].handedAll())
                assertEquals("$name: only the kept bar reaches that hook", listOf(met),
                    rootPatched.indices.filter { met + 1 in rootFlow.normal[it] || met + 1 in rootFlow.exceptional[it] })
                assertEquals("$name: the root hands over its pick once", 1, rootPatched.count { it.called() == KEPT_SHORTS_BAR })
                if (inline) {
                    val goto = moved(at, inserted)
                    val hook = goto - 4
                    assertEquals("$name: the root asks right before the bar goes on", DROPS_SHORTS_COMMENT_BAR, rootPatched[hook].called())
                    assertEquals("$name: only the bar's constructor reaches the ask", listOf(hook - 1),
                        rootPatched.indices.filter { hook in rootFlow.normal[it] || hook in rootFlow.exceptional[it] })
                    assertEquals("$name: its answer is kept", Opcode.MOVE_RESULT, rootPatched[hook + 1].opcode)
                    val free = (rootPatched[hook + 1] as OneRegisterInstruction).registerA
                    assertFalse("$name: the answer v$free overwrote the bar or the config", free == bar || free == config)
                    assertTrue("$name: the hook writes v$free, which isn't a local", free < hookedRoot.localRegisterCount())
                    assertFalse("$name: the root reads v$free after the goto", free in RegisterLiveness.of(root).liveInto(at))
                    assertEquals("$name: tests the answer", listOf(Opcode.IF_EQZ, free),
                        (rootPatched[hook + 2] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
                    assertEquals("$name: a yes leaves null in the bar's register", listOf(Opcode.CONST_4, bar, 0),
                        rootPatched[hook + 3].let { listOf(it.opcode, (it as OneRegisterInstruction).registerA, (it as NarrowLiteralInstruction).narrowLiteral) })
                    assertEquals("$name: a no goes straight to Facebook's goto", setOf(hook + 3, goto), rootFlow.normal[hook + 2].toSet())
                    assertEquals("$name: the goto still takes the bar to where the picks meet", setOf(met), rootFlow.normal[goto].toSet())
                }
                if (picksMeet) {
                    val picks = videoBarPicks(hookedRoot, picker)
                    assertEquals("$name: the root's picks after the hooks", videoBarPicks(root, picker).size, picks.size)
                    for (pick in picks) {
                        assertEquals("$name: the pick at $pick still takes its bar to where the picks meet", setOf(met), rootFlow.normal[pick + 2].toSet())
                    }
                }
                if (inline || picksMeet) {
                    // Facebook's own no-bar path brings null to the merge in the same register.
                    assertTrue("$name: no path of the root's own brings null to the merge in v$bar", (0 until merge).any { nulled ->
                        rootCode[nulled].opcode == Opcode.CONST_4 && (rootCode[nulled] as OneRegisterInstruction).registerA == bar &&
                            (rootCode[nulled] as NarrowLiteralInstruction).narrowLiteral == 0 &&
                            (nulled + 1 until merge).none { lastWrite(rootCode, bar, it + 1) == it } && merge in reachable(root, nulled)
                    })
                }

                val hookedList = context.mutableClassDefBy(list.definingClass).methods
                    .single { it.name == list.name && it.params() == list.params() && it.returnType == list.returnType }
                assertBandHooked(name, "the list", list, hookedList, listOf(listRead), SHORTS_VIDEO_BAND, true, emptyMap())

                val pillAfter = pillRender(context.mutableClassDefBy(pill.type))!!.body()
                val backdrop = pillReads.first()
                val padding = pillReads.last()
                assertEquals("$name: the separate backdrop keeps its height", -6,
                    (pillAfter[backdrop + 2] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: 2x should follow this video's band", SHORTS_VIDEO_BAND, pillAfter[padding + 2].called())
                val room = (pillAfter[padding + 1] as OneRegisterInstruction).registerA
                assertEquals(listOf(room, pillAfter[padding].handed()), pillAfter[padding + 2].handedAll())
                assertEquals(Opcode.MOVE_RESULT, pillAfter[padding + 3].opcode)
                assertEquals(room, (pillAfter[padding + 3] as OneRegisterInstruction).registerA)
                assertTrue("$name: Facebook retains its 16 dp margin", pillAfter.drop(padding + 4).any {
                    it.opcode == Opcode.ADD_INT_LIT8 && (it as TwoRegisterInstruction).registerB == room &&
                        (it as NarrowLiteralInstruction).narrowLiteral == 16
                })
                assertEquals("$name: only the pill reads the lower inset", 1, pillAfter.count { it.called() == SHORTS_VIDEO_BAND })

                val hookedSlot = context.mutableClassDefBy(slotOwner.type).methods
                    .single { it.name == slot.name && it.params() == slot.params() }
                assertEquals("$name: the height function is Facebook's", slot.body().opcodes(), hookedSlot.body().opcodes())
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the Shorts viewer's hooks`() {
        for (descriptor in listOf(PICKING_SHORTS_BAR, DROPS_SHORTS_COMMENT_BAR, KEPT_SHORTS_BAR, SHORTS_SEEK_BAR_BAND, SHORTS_VIDEO_BAND)) {
            val name = descriptor.substringAfter("->").substringBefore("(")
            val hook = ExtensionDex.classDef(descriptor.substringBefore("->")).methods.singleOrNull { it.name == name }
            assertNotNull("the extension has no CommentSheetOptions.$name", hook)
            assertEquals("$name's shape", descriptor,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }
}
