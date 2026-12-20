/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The post date under a reel's author (#296): each declared build has one helper that reads the
 * video's creation_time behind a server switch, and the switch's answer goes to the extension
 * before the helper compares it with yes. The Reels tab's song line, which takes the date's spot on
 * most reels, hands its joined line and the reel's story to the extension too (#357).
 */
class ReelPostDateFixtureTest {
    private fun Method.code() = implementation!!.instructions.toList()

    /** How many ways jump to the reel footer's ticker label: 589 builds one ticker for two attribution kinds. */
    private val tickerJumps = mapOf("589.0.0.103.55" to 1, "590.1.0.55.111" to 1)

    /** The reel footer's builder in [bundle], the one method reading the reason-alone flag. */
    private fun footerOf(bundle: File): Method =
        FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG).flatMap { owner -> owner.methods.filter { reasonAloneRead(it) >= 0 } }.single()

    /**
     * The reel's story type in [bundle], as the reel footer words its labels with it. Where the
     * build still has the post date helper (589), its second parameter is the same type.
     */
    private fun storyTypeOf(bundle: File): String {
        val name = bundle.name
        val fromFooter = footerStoryType(footerOf(bundle))
        assertNotNull("$name: the footer words its labels with no one story type", fromFooter)
        val helper = FixtureDex.methodsWhere(bundle, { true }, ::isReelPostDate).singleOrNull()
        if (helper != null) {
            assertEquals("$name: the footer's story type is the date helper's", helper.parameterTypes[1].toString(), fromFooter)
        }
        return fromFooter!!
    }

    /** Whether [version] is a build with no post date line under a reel's author: 590 dropped it. */
    private fun dropsAuthorLine(version: String) = version.substringBefore('.').toInt() >= 590

    @Test
    fun `each declared build hands the post date's server switch to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val helpers = FixtureDex.methodsWhere(bundle, { true }, ::isReelPostDate)
                assertEquals("$name: post date helpers", if (dropsAuthorLine(version)) 0 else 1, helpers.size)
                assertThrows("$name: no helper and no footer must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { showReelPostDate() }
                }
                val storyType = storyTypeOf(bundle)
                if (helpers.isEmpty()) {
                    // 590 draws no line under the author: nothing is hooked for it, the patch says so, and
                    // the story type comes from the footer's labels.
                    val line = PatchContexts.of(FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG)).run { showReelPostDate() }
                    assertEquals("$name: the footer's story type, with no line under the author", ReelPostDateLine(storyType, false), line)
                } else {
                    val helper = helpers.single()
                    val classes = FixtureDex.classes(bundle, setOf(helper.definingClass)).values.toList()
                    val context = PatchContexts.of(classes)
                    assertEquals("$name: the story type is the helper's second parameter, with a line under the author",
                        ReelPostDateLine(helper.parameterTypes[1].toString(), true), showReelPostDate())
                    val patched = context.mutableClassDefBy(helper.definingClass).methods.single {
                        it.name == helper.name &&
                            it.parameterTypes.map(CharSequence::toString) == helper.parameterTypes.map(CharSequence::toString)
                    }.code()
                    val calls = patched.indices.filter {
                        ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == SHOW_POST_DATE
                    }
                    assertEquals("$name: one hook", 1, calls.size)
                    val at = calls.single()
                    // #490: the switch's answer and the reel's story, each the original register or a copy of it
                    // made right before the hook, below v16.
                    val answered = (at - 1 downTo 0).first { patched[it].opcode == Opcode.MOVE_RESULT }
                    val result = (patched[answered] as OneRegisterInstruction).registerA
                    val gate = (patched[answered - 1] as ReferenceInstruction).reference as MethodReference
                    assertEquals("$name: the switch hands back a boolean", "Z", gate.returnType)
                    val switchCopies = (answered + 1 until at).map { patched[it] }
                    assertTrue("$name: only copies between the switch and the hook",
                        switchCopies.all { it.opcode == Opcode.MOVE_FROM16 || it.opcode == Opcode.MOVE_OBJECT_FROM16 })
                    fun switchCopy(register: Int) = switchCopies.lastOrNull { (it as TwoRegisterInstruction).registerA == register }
                        ?.let { (it as TwoRegisterInstruction).registerB } ?: register
                    val switchHook = patched[at] as FiveRegisterInstruction
                    assertEquals("$name: the hook passes two registers", 2, switchHook.registerCount)
                    assertEquals("$name: the switch's answer first", result, switchCopy(switchHook.registerC))
                    val helperStory = switchCopy(switchHook.registerD)
                    // The original helper's story there is its story parameter, or the one copy of it nothing wrote over.
                    val originalGate = postDateGate(helper, creationTimeRead(helper))!!
                    val parameter = helper.implementation!!.registerCount - helper.parameterTypes.sumOf {
                        if (it.toString() == "J" || it.toString() == "D") 2 else 1
                    } + 1
                    val writers = helper.writersReaching(originalGate + 2, helperStory)
                    assertTrue("$name: the hook passes the reel's story", helperStory == parameter && writers == listOf(-1) ||
                        writers.size == 1 && writers.single() >= 0 && helper.code()[writers.single()].opcode in
                        setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) &&
                        (helper.code()[writers.single()] as TwoRegisterInstruction).registerB == parameter &&
                        helper.writersReaching(writers.single(), parameter) == listOf(-1))
                    assertEquals("$name: the extension's answer comes back", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                    assertEquals("$name: into the register passed", switchHook.registerC, (patched[at + 1] as OneRegisterInstruction).registerA)
                    val copiedBack = if (switchHook.registerC == result) 0 else 1
                    if (copiedBack == 1) {
                        assertEquals("$name: and is copied back", Opcode.MOVE_FROM16, patched[at + 2].opcode)
                        assertEquals("$name: into the answer's own register", result, (patched[at + 2] as TwoRegisterInstruction).registerA)
                        assertEquals("$name: from the extension's answer", switchHook.registerC, (patched[at + 2] as TwoRegisterInstruction).registerB)
                    }
                    // Facebook compares the answer with yes right after, and draws nothing for anything else.
                    assertEquals("$name: Facebook branches on the answer next", Opcode.IF_NE, patched[at + 2 + copiedBack].opcode)
                    assertEquals("$name: on the same register", result, (patched[at + 2 + copiedBack] as TwoRegisterInstruction).registerA)
                    assertTrue("$name: the date is read after the switch", creationTimeRead(helper) > originalGate)
                    // #357: the formatter's words, null past what Facebook words, go to the extension with the time.
                    val texts = patched.indices.filter {
                        ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == POST_DATE_TEXT
                    }
                    assertEquals("$name: one wording hook", 1, texts.size)
                    val worded = texts.single()
                    val format = (patched[worded - 2] as ReferenceInstruction).reference as MethodReference
                    assertEquals("$name: the wording hook follows the formatter", "Ljava/lang/String;", format.returnType)
                    assertEquals("$name: a formatter of the time", "J", format.parameterTypes.last().toString())
                    assertEquals("$name: and its move-result-object", Opcode.MOVE_RESULT_OBJECT, patched[worded - 1].opcode)
                    val words = (patched[worded - 1] as OneRegisterInstruction).registerA
                    val formatCall = patched[worded - 2] as FiveRegisterInstruction
                    val hook = patched[worded] as FiveRegisterInstruction
                    assertEquals("$name: the hook takes three registers", 3, hook.registerCount)
                    assertEquals("$name: Facebook's words first", words, hook.registerC)
                    assertEquals("$name: then the time's low half", formatCall.registerF, hook.registerD)
                    assertEquals("$name: and its high half", formatCall.registerG, hook.registerE)
                    assertEquals("$name: the extension's words replace Facebook's", Opcode.MOVE_RESULT_OBJECT, patched[worded + 1].opcode)
                    assertEquals("$name: into the same register", words, (patched[worded + 1] as OneRegisterInstruction).registerA)
                    // Facebook draws nothing for null right after, so a filled-in date reaches the line.
                    assertEquals("$name: Facebook checks the words for null next", Opcode.IF_EQZ, patched[worded + 2].opcode)
                    assertEquals("$name: the same words", words, (patched[worded + 2] as OneRegisterInstruction).registerA)
                    assertTrue("$name: the wording hook comes after the switch's", worded > at)
                    assertEquals("$name: four executable instructions added, and the copies",
                        helper.code().count { it.opcode != Opcode.NOP } + 4 + switchCopies.size + copiedBack, patched.count { it.opcode != Opcode.NOP })
                }
                // #357: on most reels the Reels tab's song line takes that spot, so the date goes in front of it.
                val chipHolders = FixtureDex.classesHolding(bundle, SOUNDTRACK_CHIP)
                val renders = chipHolders.flatMap { owner -> owner.methods.filter(::isAudioLineRender) }
                assertEquals("$name: audio line renders", 1, renders.size)
                val render = renders.single()
                val join = audioLineJoin(render)
                assertTrue("$name: the render joins its song in one call", join >= 0)
                val line = (render.code()[join + 1] as OneRegisterInstruction).registerA
                val story = audioLineStory(render, join + 2, storyType)
                assertNotNull("$name: the render holds the story where it joins the song", story)
                assertThrows("$name: no render must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { reelsTabAudioLine() }
                }
                // #490: the hide gets the reel's story from the one field of the render's own the song's story comes from.
                val field = storyField(render, storyType)
                assertNotNull("$name: the render keeps its story in one field", field)
                val fieldRead = render.code().indexOfFirst { ((it as? ReferenceInstruction)?.reference as? FieldReference)?.toString() == field.toString() }
                assertEquals("$name: the story the song gets is that field's", story, (render.code()[fieldRead] as TwoRegisterInstruction).registerA)
                // In the patch's order: the hide's early return goes in first, and the date still finds its join.
                val audio = PatchContexts.of(chipHolders)
                val audioLine = reelsTabAudioLine()
                audioLine.returnNullWhenStory(HIDE_AUDIO_LINE, field)
                dateReelsTabAudioLine(audioLine, storyType)
                val dated = audio.mutableClassDefBy(render.definingClass).methods.single {
                    it.name == render.name &&
                        it.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString)
                }.code()
                assertEquals("$name: the hide reads the story first", field.toString(),
                    ((dated[1] as ReferenceInstruction).reference as FieldReference).toString())
                assertEquals("$name: the hide's hook still comes first", HIDE_AUDIO_LINE,
                    ((dated[2] as ReferenceInstruction).reference as MethodReference).toString())
                val songHooks = dated.indices.filter {
                    ((dated[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == AUDIO_LINE_TEXT
                }
                assertEquals("$name: one song line hook", 1, songHooks.size)
                val songHook = songHooks.single()
                val passed = dated[songHook] as FiveRegisterInstruction
                assertEquals("$name: the song line hook takes two registers", 2, passed.registerCount)
                // A register the hook reads is the original, or a copy made of it between the join and the hook.
                val datedJoin = audioLineJoin(audioLine)
                assertTrue("$name: the hook goes in right after the join", songHook > datedJoin + 1)
                fun copiedFrom(register: Int) = (datedJoin + 2 until songHook).map { dated[it] }
                    .lastOrNull { it.opcode == Opcode.MOVE_OBJECT_FROM16 && (it as TwoRegisterInstruction).registerA == register }
                    ?.let { (it as TwoRegisterInstruction).registerB } ?: register
                assertEquals("$name: the hook passes the joined line", line, copiedFrom(passed.registerC))
                assertEquals("$name: and the reel's story", story, copiedFrom(passed.registerD))
                assertEquals("$name: the extension's line comes back", Opcode.MOVE_RESULT_OBJECT, dated[songHook + 1].opcode)
                assertEquals("$name: into the register passed", passed.registerC, (dated[songHook + 1] as OneRegisterInstruction).registerA)
                if (passed.registerC != line) {
                    val back = dated[songHook + 2] as TwoRegisterInstruction
                    assertEquals("$name: and is copied back", Opcode.MOVE_OBJECT_FROM16, dated[songHook + 2].opcode)
                    assertEquals("$name: into the line's own register", line, back.registerA)
                    assertEquals("$name: from the extension's answer", passed.registerC, back.registerB)
                }
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #496: each declared build's reel footer reads the flag that leaves a recommendation reason alone
     * on the author's line once, and the hook hands that boolean to the extension before Facebook
     * branches on it.
     */
    @Test
    fun `each declared build hands the reason-alone flag to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG)
                val builders = holders.flatMap { owner -> owner.methods.filter { reasonAloneRead(it) >= 0 } }
                assertEquals("$name: footers reading the flag", 1, builders.size)
                val builder = builders.single()
                assertThrows("$name: no footer must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { keepPostDateBesideReason() }
                }
                val context = PatchContexts.of(holders)
                keepPostDateBesideReason()
                val original = builder.code()
                val read = reasonAloneRead(builder)
                val flag = (original[read] as OneRegisterInstruction).registerA
                val unbox = (original[read - 1] as ReferenceInstruction).reference as MethodReference
                // 589 calls the helper Redex outlines the cast and booleanValue() into.
                val unboxBody = if (unbox.name == "booleanValue") emptyList() else
                    FixtureDex.classes(bundle, setOf(unbox.definingClass)).values.single().methods.single {
                        it.name == unbox.name && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
                    }.code().map { it.opcode to (it as? ReferenceInstruction)?.reference?.toString() }
                assertTrue("$name: the flag is unboxed right before, not $unbox", unbox.name == "booleanValue" ||
                    unboxBody == listOf(Opcode.CHECK_CAST to "Ljava/lang/Boolean;",
                        Opcode.INVOKE_VIRTUAL to "Ljava/lang/Boolean;->booleanValue()Z", Opcode.MOVE_RESULT to null,
                        Opcode.RETURN to null))
                val patched = context.mutableClassDefBy(builder.definingClass).methods.single {
                    it.name == builder.name &&
                        it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
                }.code()
                val calls = patched.indices.filter {
                    ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == REASON_ALONE
                }
                assertEquals("$name: one hook", 1, calls.size)
                val at = calls.single()
                assertEquals("$name: the hook follows the flag's move-result", Opcode.MOVE_RESULT, patched[at - 1].opcode)
                assertEquals("$name: of the same register", flag, (patched[at - 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the hook passes the flag", flag, (patched[at] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: and only the flag", 1, (patched[at] as RegisterRangeInstruction).registerCount)
                assertEquals("$name: the extension's answer comes back", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                assertEquals("$name: into the flag's register", flag, (patched[at + 1] as OneRegisterInstruction).registerA)
                // Facebook branches on the flag within the next few instructions, before anything writes it.
                val branch = (at + 2 until minOf(patched.size, at + 6)).firstOrNull {
                    patched[it].opcode in setOf(Opcode.IF_EQ, Opcode.IF_NE, Opcode.IF_EQZ, Opcode.IF_NEZ)
                }
                assertNotNull("$name: Facebook branches on the flag next", branch)
                assertEquals("$name: on the flag's register", flag, when (val branching = patched[branch!!]) {
                    is TwoRegisterInstruction -> branching.registerA
                    else -> (branching as OneRegisterInstruction).registerA
                })
                assertEquals("$name: two executable instructions added",
                    original.count { it.opcode != Opcode.NOP } + 2, patched.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #520: each declared build's reel footer slots its New-for-you item in at a server place twice,
     * through List.add(int, Object), and every other positioned add in it counts its
     * own place. The hook swaps those two adds, and only them, for the extension call with the same
     * registers, so nothing else in the builder moves.
     */
    @Test
    fun `each declared build hands New for you's two inserts to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        val config = "Lcom/facebook/mobileconfig/factory/MobileConfigUnsafeContext;"
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG)
                val builder = holders.flatMap { owner -> owner.methods.filter { reasonAloneRead(it) >= 0 } }.single()
                assertThrows("$name: no footer must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { slotNewForYou() }
                }
                val original = builder.code()
                val positioned = original.indices.filter {
                    val call = (original[it] as? ReferenceInstruction)?.reference as? MethodReference
                    call != null && call.name == "add" && call.returnType == "V" &&
                        call.parameterTypes.map(CharSequence::toString) == listOf("I", "Ljava/lang/Object;")
                }
                // 588's Android 9 build reads the place through a static (Object, long) int helper that asks the config.
                val outlined = original.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }.filter {
                    it.returnType == "I" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "J")
                }.map { it.definingClass }.toSet()
                val helpers = FixtureDex.classes(bundle, outlined).values.toList()
                val asksConfig = helpers.flatMap { owner ->
                    owner.methods.filter { helper ->
                        helper.implementation?.instructions?.toList().orEmpty().any {
                            val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                            call?.definingClass == config && call.returnType == "J"
                        }
                    }
                }.map { "${it.definingClass}->${it.name}" }.toSet()
                val serverPlaced = positioned.filter { at ->
                    (maxOf(0, at - 20) until at).any {
                        val call = (original[it] as? ReferenceInstruction)?.reference as? MethodReference
                        call?.definingClass == config && call.returnType == "J" ||
                            call?.returnType == "I" && "${call.definingClass}->${call.name}" in asksConfig
                    }
                }
                assertEquals("$name: adds at a place read from the server", 2, serverPlaced.size)
                assertTrue("$name: the builder has positioned adds of its own too", positioned.size > serverPlaced.size)
                assertEquals("$name: the finder", serverPlaced, newForYouInserts(builder) { type -> helpers.firstOrNull { it.type == type } })
                val context = PatchContexts.of((holders + helpers).distinctBy { it.type })
                slotNewForYou()
                val patched = context.mutableClassDefBy(builder.definingClass).methods.single {
                    it.name == builder.name &&
                        it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
                }.code()
                assertEquals("$name: nothing added or taken away", original.size, patched.size)
                val hooked = patched.indices.filter {
                    ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == SLOT_NEW_FOR_YOU
                }
                assertEquals("$name: the hook sits where the server-placed adds were", serverPlaced, hooked)
                for (at in hooked) {
                    assertTrue("$name: a static call at $at",
                        patched[at].opcode == Opcode.INVOKE_STATIC || patched[at].opcode == Opcode.INVOKE_STATIC_RANGE)
                    assertEquals("$name: with the add's list, place and item at $at",
                        original[at].namedRegisters(), patched[at].namedRegisters())
                }
                for (at in original.indices - hooked.toSet()) {
                    assertEquals("$name: instruction $at moved", original[at].opcode, patched[at].opcode)
                }
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #520: a group's video in each declared build's full-screen viewer has an author row of its own
     * that never asks the post date helper for its line. Its render names the poster in one call whose
     * String is the text of both of its name spans, and that String goes to the extension with the
     * story right after the call, so the extension's answer reaches both spans.
     */
    @Test
    fun `each declared build hands a group video's poster to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val helper = FixtureDex.methodsWhere(bundle, { true }, ::isReelPostDate).singleOrNull()
                val storyType = storyTypeOf(bundle)
                val holders = FixtureDex.classesHolding(bundle, GROUP_AUTHOR)
                val renders = holders.flatMap { owner -> owner.methods.filter { groupPosterName(it) >= 0 } }
                assertEquals("$name: group author renders", 1, renders.size)
                val render = renders.single()
                assertEquals("$name: the row's render", "render", render.name)
                val original = render.code()
                assertTrue("$name: the row never asks the post date helper", original.none {
                    val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                    helper != null && call?.definingClass == helper.definingClass && call.name == helper.name
                })
                val spans = original.indices.filter {
                    val call = (original[it] as? ReferenceInstruction)?.reference as? MethodReference
                    original[it].opcode == Opcode.INVOKE_DIRECT && call?.name == "<init>" &&
                        call.parameterTypes.map(CharSequence::toString).drop(1) == listOf("Ljava/lang/CharSequence;", "Ljava/lang/Integer;")
                }
                assertEquals("$name: a name span on each of two ways", 2, spans.size)
                val nameAt = groupPosterName(render)
                val nameRegister = (original[nameAt] as OneRegisterInstruction).registerA
                for (span in spans) {
                    assertEquals("$name: the span at $span reads the poster's name", listOf(nameAt),
                        render.writersReaching(span, original[span].namedRegisters()[2]))
                }
                val call = (original[nameAt - 1] as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: the name comes from a String call", "Ljava/lang/String;", call.returnType)
                val story = storyHeld(render, nameAt + 1, storyType)
                assertNotNull("$name: the render holds the story where it names the poster", story)
                assertThrows("$name: no row must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { dateGroupPoster(storyType) }
                }
                val context = PatchContexts.of(holders)
                dateGroupPoster(storyType)
                val patched = context.mutableClassDefBy(render.definingClass).methods.single {
                    it.name == render.name &&
                        it.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString)
                }
                val code = patched.code()
                val hooks = code.indices.filter {
                    ((code[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == GROUP_POSTER_TEXT
                }
                assertEquals("$name: one poster hook", 1, hooks.size)
                val hook = hooks.single()
                val passed = code[hook] as FiveRegisterInstruction
                assertEquals("$name: the hook takes two registers", 2, passed.registerCount)
                assertTrue("$name: the hook goes in right after the name", hook in nameAt + 1..nameAt + 3)
                fun copiedFrom(register: Int) = (nameAt + 1 until hook).map { code[it] }
                    .lastOrNull { it.opcode == Opcode.MOVE_OBJECT_FROM16 && (it as TwoRegisterInstruction).registerA == register }
                    ?.let { (it as TwoRegisterInstruction).registerB } ?: register
                assertEquals("$name: the hook passes the poster's name", nameRegister, copiedFrom(passed.registerC))
                assertEquals("$name: and the video's story", story, copiedFrom(passed.registerD))
                assertEquals("$name: the extension's name comes back", Opcode.MOVE_RESULT_OBJECT, code[hook + 1].opcode)
                assertEquals("$name: into the register passed", passed.registerC, (code[hook + 1] as OneRegisterInstruction).registerA)
                val last = if (passed.registerC == nameRegister) hook + 1 else hook + 2
                val spanInit = (original[spans.first()] as ReferenceInstruction).reference.toString()
                val datedSpans = code.indices.filter {
                    code[it].opcode == Opcode.INVOKE_DIRECT && (code[it] as? ReferenceInstruction)?.reference?.toString() == spanInit
                }
                assertEquals("$name: both spans are still there", 2, datedSpans.size)
                for (span in datedSpans) {
                    assertEquals("$name: the span at $span reads the extension's name", listOf(last),
                        patched.writersReaching(span, code[span].namedRegisters()[2]))
                }
                assertEquals("$name: only the hook and its copies added",
                    original.count { it.opcode != Opcode.NOP } + (last - nameAt), code.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #496: each declared build's reel footer words every attribution's label with one helper and
     * builds a ticker label from it, and a second method in the helper's class builds the soundtrack's
     * ticker label alone. Both labels go to the extension right before the ticker's new-instance, the
     * footer's with the story it holds and the second one's with the story kept on the way in, and
     * Facebook's own label comes back into its register right after the ticker's constructor.
     */
    @Test
    fun `each declared build hands a silent reel's sound label to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val storyType = storyTypeOf(bundle)
                val holders = FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG)
                val footer = holders.flatMap { owner -> owner.methods.filter { reasonAloneRead(it) >= 0 } }.single()
                val call = subtitleLabelCall(footer, storyType)
                assertTrue("$name: the footer words its labels in one call", call >= 0)
                val helper = (footer.code()[call] as ReferenceInstruction).reference as MethodReference
                val ticker = soundTicker(footer, call)
                assertNotNull("$name: the footer builds a ticker label from its words", ticker)
                assertEquals("$name: ways that jump to the ticker", tickerJumps.getValue(version), jumpsInto(footer, ticker!!.first))
                val story = audioLineStory(footer, ticker!!.first, storyType)
                assertNotNull("$name: the footer holds the story where it builds the label", story)
                // 590 moved the soundtrack's ticker label out of the helper's class, so the patch also
                // looks among the classes that load the soundtrack's type name.
                val helperClasses = (FixtureDex.classes(bundle, setOf(helper.definingClass)).values.toList() +
                    FixtureDex.classesHolding(bundle, SOUNDTRACK_CHIP)).distinctBy { it.type }
                val soundtracks = PatchContexts.of(helperClasses).run { soundtrackTickers(helper, storyType) }
                assertEquals("$name: soundtrack ticker labels", 1, soundtracks.size)
                val soundtrack = soundtracks.single()
                assertTrue("$name: the second helper is the soundtrack's", soundtrack.code().any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "XFBFBShortsSoundtrackTitle"
                })
                assertThrows("$name: no footer must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { dateSoundLabels(storyType) }
                }
                val context = PatchContexts.of((holders + helperClasses).distinctBy { it.type })
                dateSoundLabels(storyType)

                val patchedFooter = context.mutableClassDefBy(footer.definingClass).methods.single {
                    it.name == footer.name &&
                        it.parameterTypes.map(CharSequence::toString) == footer.parameterTypes.map(CharSequence::toString)
                }.code()
                assertSoundHook(name, footer, call, patchedFooter, 0, SOUND_LABEL_TEXT, story)

                val patchedHelper = context.mutableClassDefBy(soundtrack.definingClass).methods.single {
                    it.name == soundtrack.name &&
                        it.parameterTypes.map(CharSequence::toString) == soundtrack.parameterTypes.map(CharSequence::toString)
                }.code()
                assertEquals("$name: the story is kept on the way in", SOUND_STORY,
                    ((patchedHelper[0] as ReferenceInstruction).reference as MethodReference).toString())
                val params = soundtrack.parameterTypes.map(CharSequence::toString)
                val sizes = params.map { if (it == "J" || it == "D") 2 else 1 }
                val storyParameter = soundtrack.implementation!!.registerCount - sizes.sum() + sizes.take(params.indexOf(storyType)).sum()
                assertEquals("$name: from the story parameter's register", listOf(storyParameter), patchedHelper[0].namedRegisters())
                val worded = soundtrack.code().indices.single {
                    ((soundtrack.code()[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == helper.toString()
                }
                assertSoundHook(name, soundtrack, worded, patchedHelper, 1, SOUND_TICKER_TEXT, null)
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * That [patched], [original] after the patch with [shift] instructions put in ahead of [call],
     * hands the label worded at [call] to [hook] with its attribution and [story] right before the
     * ticker's new-instance, and puts the label back right after the ticker's constructor.
     */
    private fun assertSoundHook(name: String, original: Method, call: Int, patched: List<Instruction>, shift: Int, hook: String, story: Int?) {
        val code = original.code()
        assertEquals("$name: the label is a move-result-object", Opcode.MOVE_RESULT_OBJECT, code[call + 1].opcode)
        val label = (code[call + 1] as OneRegisterInstruction).registerA
        val attribution = code[call].namedRegisters()[1]
        val (created, init) = soundTicker(original, call)!!
        assertEquals("$name: the ticker starts with its new-instance", Opcode.NEW_INSTANCE, code[created].opcode)
        // Where the attribution's register is reused before the ticker, a copy made right after the wording stands in.
        val carried = original.writersReaching(created, attribution) != original.writersReaching(call, attribution)
        val added = if (carried) 1 else 0
        val carrier = if (!carried) attribution else {
            val copy = patched[call + shift + 2]
            assertEquals("$name: the attribution is copied right after the wording", Opcode.MOVE_OBJECT_FROM16, copy.opcode)
            assertEquals("$name: from its own register", attribution, (copy as TwoRegisterInstruction).registerB)
            val held = copy.registerA
            assertTrue("$name: into one nothing reads from there on", held !in RegisterLiveness.of(original).liveInto(call + 2))
            val flow = ControlFlow.of(original)
            assertTrue("$name: only the wording leads to the copy", code.indices.none { from ->
                from != call + 1 && call + 2 in flow.normal[from] + flow.exceptional[from]
            })
            val way = leadingTo(flow, created, call + 2)
            assertNotNull("$name: every way to the ticker passes the copy", way)
            assertTrue("$name: and nothing on the way writes it before the ticker's built", (way!! + (created..init)).none { at ->
                code[at].opcode.setsRegister() && code[at].namedRegisters().first().let { written ->
                    written == held || (code[at].opcode.setsWideRegister() && written + 1 == held)
                }
            })
            held
        }
        val hooks = patched.indices.filter { ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == hook }
        assertEquals("$name: one sound label hook in ${original.definingClass}", 1, hooks.size)
        val at = hooks.single()
        val start = created + shift + added
        val keep = patched[start] as TwoRegisterInstruction
        assertEquals("$name: the label is kept first", Opcode.MOVE_OBJECT_FROM16, patched[start].opcode)
        assertEquals("$name: from its own register", label, keep.registerB)
        assertTrue("$name: in one nothing reads there", keep.registerA !in RegisterLiveness.of(original).liveInto(created))
        assertTrue("$name: and not the attribution's carrier", keep.registerA != carrier)
        assertTrue("$name: and nothing writes before the ticker's built",
            (created..init).none { code[it].opcode.setsRegister() && code[it].namedRegisters().first() == keep.registerA })
        fun copiedFrom(register: Int) = (start + 1 until at).map { patched[it] }
            .lastOrNull { it.opcode == Opcode.MOVE_OBJECT_FROM16 && (it as TwoRegisterInstruction).registerA == register }
            ?.let { (it as TwoRegisterInstruction).registerB } ?: register
        val passed = patched[at].namedRegisters()
        assertEquals("$name: the hook passes the label", label, copiedFrom(passed[0]))
        assertEquals("$name: and its attribution", carrier, copiedFrom(passed[1]))
        if (story == null) {
            assertEquals("$name: and nothing else", 2, passed.size)
        } else {
            assertEquals("$name: and the story", story, copiedFrom(passed[2]))
        }
        assertEquals("$name: the extension's label comes back", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
        assertEquals("$name: into the register passed", passed[0], (patched[at + 1] as OneRegisterInstruction).registerA)
        var end = at + 2
        if (passed[0] != label) {
            assertEquals("$name: and is copied back", Opcode.MOVE_OBJECT_FROM16, patched[end].opcode)
            assertEquals("$name: into the label's register", label, (patched[end] as TwoRegisterInstruction).registerA)
            end++
        }
        assertEquals("$name: the ticker's new-instance comes next", Opcode.NEW_INSTANCE, patched[end].opcode)
        assertEquals("$name: into the same register", code[created].namedRegisters(), patched[end].namedRegisters())
        assertEquals("$name: of the same type",
            (code[created] as ReferenceInstruction).reference.toString(), (patched[end] as ReferenceInstruction).reference.toString())
        val patchedInit = end + (init - created)
        assertTrue("$name: its constructor takes the label", label in patched[patchedInit].namedRegisters().drop(1))
        val back = patched[patchedInit + 1] as TwoRegisterInstruction
        assertEquals("$name: Facebook's label comes back after", Opcode.MOVE_OBJECT_FROM16, patched[patchedInit + 1].opcode)
        assertEquals("$name: into the label's register", label, back.registerA)
        assertEquals("$name: from where it was kept", keep.registerA, back.registerB)
        assertEquals("$name: the hook's instructions and the stash added",
            code.count { it.opcode != Opcode.NOP } + (end - start) + 1 + shift + added, patched.count { it.opcode != Opcode.NOP })
        val landings = patched.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }
        assertEquals("$name: a jump to the ticker runs the hook first",
            jumpsInto(original, created), landings.count { it == start })
        assertTrue("$name: and none skips it", landings.none { it in start + 1..end })
    }

    /** How many instructions in [method] jump or fall through to [at] other than the one right before it. */
    private fun jumpsInto(method: Method, at: Int): Int {
        val flow = ControlFlow.of(method)
        return method.code().indices.count { it != at - 1 && at in flow.normal[it] }
    }

    private val moves = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

    /** The instruction in [method] whose value [register] holds at [at], followed back through plain moves. */
    private fun source(method: Method, at: Int, register: Int): Instruction? {
        val writer = method.writersReaching(at, register).singleOrNull()?.takeIf { it >= 0 } ?: return null
        val code = method.code()
        val written = code[writer]
        return if (written.opcode in moves) source(method, writer, (written as TwoRegisterInstruction).registerB) else written
    }

    /** The patched copy of [method] in [context]. */
    private fun patchedMethodOf(context: BytecodePatchContext, method: Method) =
        context.mutableClassDefBy(method.definingClass).methods.single {
            it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }

    private fun patchedOf(context: BytecodePatchContext, method: Method) = patchedMethodOf(context, method).code()

    private fun List<Instruction>.calling(hook: String) =
        indices.filter { ((this[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == hook }

    /**
     * #503: each declared build's Reels tab song line is a chip whose last flag, one of the render's
     * own boolean fields, makes it scroll. In the patch's order, after the hide and the date, that
     * flag goes to the extension right before the chip's constructor and comes back in its register.
     */
    @Test
    fun `each declared build hands the song chip's scrolling flag to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val storyType = storyTypeOf(bundle)
                val chipHolders = FixtureDex.classesHolding(bundle, SOUNDTRACK_CHIP)
                val render = chipHolders.flatMap { owner -> owner.methods.filter(::isAudioLineRender) }.single()
                val original = render.code()
                val chip = audioLineChip(render)
                assertTrue("$name: the render builds its chip past the join", chip > audioLineJoin(render))
                val chipInit = (original[chip] as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: a constructor", "<init>", chipInit.name)
                assertEquals("$name: whose last two parameters are flags", listOf("Z", "Z"),
                    chipInit.parameterTypes.takeLast(2).map(CharSequence::toString))
                val flag = original[chip].namedRegisters().last()
                val read = source(render, chip, flag)
                assertNotNull("$name: the last flag comes from one place", read)
                assertEquals("$name: a boolean field", Opcode.IGET_BOOLEAN, read!!.opcode)
                assertEquals("$name: of the render's own class", render.definingClass,
                    ((read as ReferenceInstruction).reference as FieldReference).definingClass)
                val audio = PatchContexts.of(chipHolders)
                val audioLine = reelsTabAudioLine()
                val other = audio.mutableClassDefBy(render.definingClass).methods.first { audioLineChip(it) < 0 && it.implementation != null }
                assertThrows("$name: a method with no chip must refuse the patch", PatchException::class.java) {
                    stillAudioLine(other)
                }
                audioLine.returnNullWhenStory(HIDE_AUDIO_LINE, storyField(render, storyType))
                dateReelsTabAudioLine(audioLine, storyType)
                val dated = audioLine.implementation!!.instructions.count { it.opcode != Opcode.NOP }
                stillAudioLine(audioLine)
                val patched = patchedOf(audio, render)
                val hooks = patched.calling(AUDIO_LINE_SCROLLS)
                assertEquals("$name: one scrolling hook", 1, hooks.size)
                val at = hooks.single()
                assertEquals("$name: the hook passes the flag", flag, (patched[at] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: and only the flag", 1, (patched[at] as RegisterRangeInstruction).registerCount)
                assertEquals("$name: the extension's answer comes back", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                assertEquals("$name: into the flag's register", flag, (patched[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: right before the chip's constructor", chipInit.toString(),
                    ((patched[at + 2] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: which still takes the flag last", flag, patched[at + 2].namedRegisters().last())
                assertEquals("$name: the song line hook is still there", 1, patched.calling(AUDIO_LINE_TEXT).size)
                assertEquals("$name: two executable instructions added", dated + 2, patched.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #503: each declared build's reel footer asks the post date helper for its row and hands the
     * rows under the author, a List, to one view of (FbUserSession, something, List, Function0,
     * boolean, boolean). Each row the helper answers goes to the extension right after it comes back,
     * and the rows go to it right before that view's constructor, its answer taking their register.
     * In the patch's order the footer's other hooks all still land.
     */
    @Test
    fun `each declared build hands the footer's date row and rows to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val helper = FixtureDex.methodsWhere(bundle, { true }, ::isReelPostDate).singleOrNull()
                val dateClasses = helper?.let { FixtureDex.classes(bundle, setOf(it.definingClass)).values.toList() }.orEmpty()
                val holders = FixtureDex.classesHolding(bundle, REASON_ALONE_FLAG)
                val footer = holders.flatMap { owner -> owner.methods.filter { reasonAloneRead(it) >= 0 } }.single()
                val original = footer.code()
                val asked = if (helper == null) emptyList() else original.indices.filter {
                    val call = (original[it] as? ReferenceInstruction)?.reference as? MethodReference
                    call != null && call.definingClass == helper.definingClass && call.name == helper.name &&
                        call.parameterTypes.map(CharSequence::toString) == helper.parameterTypes.map(CharSequence::toString)
                }
                if (helper == null) {
                    // 590 draws no date line under the author: the footer asks no helper for one, the hook
                    // refuses it, and Clean up Reels leaves it out, while the footer's other hooks go in below.
                    assertTrue("$name: only 590 on has no post date helper", dropsAuthorLine(version))
                    assertThrows("$name: a footer without the date helper must refuse the patch", PatchException::class.java) {
                        PatchContexts.of(holders).run { holdFooterOnDate() }
                    }
                } else {
                    assertTrue("$name: the footer asks the post date helper for its row", asked.isNotEmpty())
                    asked.forEach { assertEquals("$name: and takes its row at $it", Opcode.MOVE_RESULT_OBJECT, original[it + 1].opcode) }
                    val flipper = footerFlipper(footer)
                    assertTrue("$name: the footer builds one view that flips through its rows", flipper >= 0)
                    val flipperInit = (original[flipper] as ReferenceInstruction).reference as MethodReference
                    assertEquals("$name: whose third parameter is the rows", "Ljava/util/List;", flipperInit.parameterTypes[2].toString())
                    val list = original[flipper].namedRegisters()[3]
                    assertThrows("$name: no footer must refuse the patch", PatchException::class.java) {
                        PatchContexts.of(emptyList()).run { holdFooterOnDate() }
                    }
                    assertThrows("$name: a footer without the date helper must refuse the patch", PatchException::class.java) {
                        PatchContexts.of(holders).run { holdFooterOnDate() }
                    }
                    val alone = PatchContexts.of(holders + dateClasses)
                    holdFooterOnDate()
                    val patched = patchedOf(alone, footer)
                    val kept = patched.calling(FOOTER_DATE_ROW)
                    assertEquals("$name: one date row hook for each time the helper is asked", asked.size, kept.size)
                    // A branch onto the instruction after a row lands past its hook (588 has three).
                    val flow = ControlFlow.of(patchedMethodOf(alone, footer))
                    for (at in kept) {
                        assertTrue("$name: only the row's move-result reaches the hook at $at",
                            flow.normal.indices.none { from -> from != at - 1 && at in flow.normal[from] } &&
                                flow.exceptional.none { at in it })
                    }
                    for (at in kept) {
                        val row = (patched[at - 1] as OneRegisterInstruction).registerA
                        assertEquals("$name: the hook follows the row's move-result", Opcode.MOVE_RESULT_OBJECT, patched[at - 1].opcode)
                        assertEquals("$name: of the helper's call", helper.name,
                            ((patched[at - 2] as ReferenceInstruction).reference as MethodReference).name)
                        assertEquals("$name: and passes that row alone", listOf(row), patched[at].namedRegisters())
                    }
                    val handed = patched.calling(FOOTER_ROWS)
                    assertEquals("$name: one rows hook", 1, handed.size)
                    val at = handed.single()
                    assertEquals("$name: the hook passes the rows", listOf(list), patched[at].namedRegisters())
                    assertEquals("$name: the extension's rows come back", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
                    assertEquals("$name: into the rows' register", list, (patched[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: right before the view's constructor", flipperInit.toString(),
                        ((patched[at + 2] as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: which still takes them", list, patched[at + 2].namedRegisters()[3])
                    assertEquals("$name: one instruction per row hook and two for the rows",
                        original.count { it.opcode != Opcode.NOP } + asked.size + 2, patched.count { it.opcode != Opcode.NOP })
                }
                // In the patch's order, beside the footer's other hooks.
                val storyType = storyTypeOf(bundle)
                val call = subtitleLabelCall(footer, storyType)
                val soundHelper = (original[call] as ReferenceInstruction).reference as MethodReference
                val soundClasses = FixtureDex.classes(bundle, setOf(soundHelper.definingClass)).values.toList() + FixtureDex.classesHolding(bundle, SOUNDTRACK_CHIP)
                // 588's Android 9 build reads New for you's place through a static (Object, long) int helper elsewhere.
                val outlined = original.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }.filter {
                    it.returnType == "I" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "J")
                }.map { it.definingClass }.toSet()
                val configHelpers = FixtureDex.classes(bundle, outlined).values.toList()
                val all = PatchContexts.of((holders + dateClasses + soundClasses + configHelpers).distinctBy { it.type })
                keepPostDateBesideReason()
                if (helper != null) holdFooterOnDate()
                dateSoundLabels(storyType)
                slotNewForYou()
                val together = patchedOf(all, footer)
                assertEquals("$name: the reason-alone hook", 1, together.calling(REASON_ALONE).size)
                assertEquals("$name: the date row hooks", asked.size, together.calling(FOOTER_DATE_ROW).size)
                assertEquals("$name: the rows hook", if (helper != null) 1 else 0, together.calling(FOOTER_ROWS).size)
                assertEquals("$name: the sound label hook", 1, together.calling(SOUND_LABEL_TEXT).size)
                assertEquals("$name: the New for you hooks", 2, together.calling(SLOT_NEW_FOR_YOU).size)
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #503: each declared build's reel caption render builds two date rows of the reel's
     * creation_time after the caption, an object of (FbUserSession, long) made from the time it just
     * read, each behind a server switch a few instructions up. Each switch's answer goes to the
     * extension right after its move-result and comes back in that register, before the branch that
     * tests it, and nothing else in the render goes on to the hook. 589 has no switch there, so each
     * row's first instruction hands the extension a yes and skips the row on its no.
     */
    @Test
    fun `each declared build hands the caption date's server switches to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = captionClasses(bundle)
                val renders = classes.flatMap { owner -> owner.methods.filter { rowsOf(it).isNotEmpty() } }
                assertEquals("$name: one caption render dates its caption", 1, renders.size)
                val render = renders.single()
                assertEquals("$name: two caption date rows", 2, rowsOf(render).size)
                assertThrows("$name: no caption render must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(emptyList()).run { dropCaptionDate() }
                }
                val context = PatchContexts.of(classes)
                dropCaptionDate()
                val patched = patchedOf(context, render)
                val hooks = patched.calling(CAPTION_DATE_SHOWS)
                assertEquals("$name: one hook for each caption date row", 2, hooks.size)
                val flow = ControlFlow.of(patchedMethodOf(context, render))
                val rows = rowsOf(patchedMethodOf(context, render))
                // 589 dropped the switches: each row's start asks the extension, handed Facebook's yes.
                val switched = captionDateGates(render).isNotEmpty()
                assertEquals("$name: rows with no switch", if (switched) 0 else 2, captionDateBlocks(render).size)
                for ((at, row) in hooks.zip(rows)) {
                    assertTrue("$name: the hook at $at sits above its row at $row", at < row && row - at <= 24)
                    assertTrue("$name: only the instruction before reaches the hook at $at",
                        flow.normal.indices.none { from -> from != at - 1 && at in flow.normal[from] } &&
                            flow.exceptional.none { at in it })
                    if (switched) {
                        assertEquals("$name: the hook follows a move-result", Opcode.MOVE_RESULT, patched[at - 1].opcode)
                        val switch = (patched[at - 2] as ReferenceInstruction).reference as MethodReference
                        assertEquals("$name: of a switch answering a boolean", "Z", switch.returnType)
                        assertEquals("$name: handed a Function0", "Lkotlin/jvm/functions/Function0;", switch.parameterTypes[1].toString())
                    } else {
                        assertEquals("$name: the hook is handed a yes", 1, (patched[at - 1] as NarrowLiteralInstruction).narrowLiteral)
                        assertTrue("$name: only the row's own tests reach the yes at ${at - 1}",
                            flow.normal.indices.none { from -> from != at - 2 && at - 1 in flow.normal[from] } &&
                                flow.exceptional.none { at - 1 in it })
                    }
                    val result = (patched[at - 1] as OneRegisterInstruction).registerA
                    assertEquals("$name: the hook passes that answer alone", listOf(result), patched[at].namedRegisters())
                    assertEquals("$name: the extension's answer comes back", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                    assertEquals("$name: into the same register", result, (patched[at + 1] as OneRegisterInstruction).registerA)
                    val test = patched[at + 2]
                    assertTrue("$name: and the branch right after tests it", test is OffsetInstruction &&
                        (test as OneRegisterInstruction).registerA == result)
                }
                // #490: the open-caption test above each switch reads the extension's answer instead.
                val opens = patched.calling(CAPTION_DATE_OPEN)
                assertEquals("$name: one open-caption hook above each caption date switch", 2, opens.size)
                val patchedRender = patchedMethodOf(context, render)
                val liveness = RegisterLiveness.of(patchedRender)
                for ((open, at) in opens.zip(hooks)) {
                    assertTrue("$name: the open-caption hook at $open sits above its switch at $at", open < at && at - open <= 24)
                    val flag = patched[open].namedRegisters().single()
                    val writers = patchedRender.writersReaching(open, flag)
                    assertTrue("$name: the hook at $open is handed a flag", writers.isNotEmpty() && writers.all {
                        it >= 0 && patched[it].opcode in setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16, Opcode.IGET_BOOLEAN, Opcode.MOVE_RESULT)
                    })
                    assertEquals("$name: the extension's answer comes back", Opcode.MOVE_RESULT, patched[open + 1].opcode)
                    val answer = (patched[open + 1] as OneRegisterInstruction).registerA
                    assertEquals("$name: and the test reads it", Opcode.IF_EQZ, patched[open + 2].opcode)
                    assertEquals("$name: that answer alone", answer, (patched[open + 2] as OneRegisterInstruction).registerA)
                    val closed = flow.normal[open + 2].single { it != open + 3 }
                    val switchNo = flow.normal[at + 2].single { it != at + 3 }
                    assertEquals("$name: a closed caption skips to where the switch's no goes", switchNo, closed)
                    assertTrue("$name: nothing branches past the hook at $open", (open + 1..open + 2).all { inside ->
                        flow.normal.indices.none { from -> from != inside - 1 && inside in flow.normal[from] } &&
                            flow.exceptional.none { inside in it }
                    })
                    assertTrue("$name: the answer's register held nothing still needed",
                        answer !in liveness.liveInto(open + 3) && answer !in liveness.liveInto(closed))
                }
                val original = render.code()
                // Two instructions per hook, and two more for a row's own yes and its skip.
                assertEquals("$name: two instructions per hook", original.count { it.opcode != Opcode.NOP } + if (switched) 8 else 12,
                    patched.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    private val captionRenderName = "FbShortsViewerDescriptionComponentSpec_Text_Component_"

    /** Read off the dex itself: each (FbUserSession, long) constructor in [method] handed a creation_time read. */
    private fun rowsOf(method: Method): List<Int> {
        val creationTime = "creation_time".hashCode()
        val code = method.code()
        return code.indices.filter { at ->
            val made = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
            code[at].opcode == Opcode.INVOKE_DIRECT && made != null && made.name == "<init>" &&
                made.parameterTypes.map(CharSequence::toString) == listOf("Lcom/facebook/auth/usersession/FbUserSession;", "J") &&
                (maxOf(0, at - 6) until at).any { read ->
                    val call = (code[read] as? ReferenceInstruction)?.reference as? MethodReference
                    call?.name == "getTimeValue" && code.subList(maxOf(0, read - 3), read).any {
                        it.opcode == Opcode.CONST && (it as NarrowLiteralInstruction).narrowLiteral == creationTime
                    }
                }
        }
    }

    /** The classes of [bundle] naming the reel caption's render, and the one asking a string table for it. */
    private fun captionClasses(bundle: File): List<ClassDef> {
        val holders = FixtureDex.classesHolding(bundle, captionRenderName)
        // 588's Android 9 build asks a string table for the name, from a render in another class.
        if (holders.any { owner -> owner.methods.any { rowsOf(it).isNotEmpty() } }) return holders
        val tables = holders.filter { owner -> owner.methods.any { isStringTable(it) && holdsString(it, captionRenderName) } }
            .associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        val asking = if (tables.isEmpty()) emptySet() else FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
            !isStringTable(it) && !holdsString(it, captionRenderName) && namesString(it, captionRenderName, resolve)
        }.map { it.definingClass }.toSet()
        return (holders + FixtureDex.classes(bundle, asking).values).distinctBy { it.type }
    }

    /**
     * #706: each declared build's caption date row words its date in one call of a (Context,
     * FbUserSession, long) formatter. The time is copied right before that call into the second and
     * third of three registers nothing reads there, the words go into the first right after, the three
     * go to the extension, and its answer takes the words' place.
     */
    @Test
    fun `each declared build hands the caption date's words to the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = captionClasses(bundle)
                val render = classes.flatMap { owner -> owner.methods.filter { rowsOf(it).isNotEmpty() } }.single()
                val types = captionDateTypes(render)
                assertEquals("$name: one class of caption date row", 1, types.size)
                val rows = FixtureDex.classes(bundle, types).values.toList()
                assertThrows("$name: a date row's class missing must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(classes).run { wordCaptionDates() }
                }
                val method = rows.single().methods.single { captionDateFormat(it) >= 0 }
                val at = captionDateFormat(method)
                val original = method.code()
                val call = original[at]
                val formatter = (call as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: the row's formatter takes a Context, the session and the time",
                    listOf("Landroid/content/Context;", "Lcom/facebook/auth/usersession/FbUserSession;", "J"),
                    formatter.parameterTypes.map(CharSequence::toString))
                val time = call.namedRegisters()[if (call.opcode == Opcode.INVOKE_STATIC || call.opcode == Opcode.INVOKE_STATIC_RANGE) 2 else 3]
                val words = (original[at + 1] as OneRegisterInstruction).registerA
                val liveness = RegisterLiveness.of(method)

                val context = PatchContexts.of((classes + rows).distinctBy { it.type })
                wordCaptionDates()
                val patched = patchedOf(context, method)
                val hook = patched.calling(CAPTION_DATE_TEXT).single()
                assertEquals("$name: the hook right after the words and their copy", at + 4, hook)
                val copy = patched[at] as TwoRegisterInstruction
                assertEquals("$name: the time copied right before the call", Opcode.MOVE_WIDE_FROM16, patched[at].opcode)
                assertEquals("$name: from the time's register", time, copy.registerB)
                assertEquals("$name: the formatter still called", formatter.toString(),
                    ((patched[at + 1] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: its words taken where they were", words, (patched[at + 2] as OneRegisterInstruction).registerA)
                val start = (patched[hook] as RegisterRangeInstruction).startRegister
                assertEquals("$name: three handed over", 3, (patched[hook] as RegisterRangeInstruction).registerCount)
                assertEquals("$name: the words copied first", Opcode.MOVE_OBJECT_FROM16, patched[at + 3].opcode)
                assertEquals("$name: from where they landed", listOf(start, words),
                    (patched[at + 3] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: the time right after them", start + 1, copy.registerA)
                assertEquals("$name: the answer comes back", Opcode.MOVE_RESULT_OBJECT, patched[hook + 1].opcode)
                assertEquals("$name: in the words' place", words, (patched[hook + 1] as OneRegisterInstruction).registerA)
                assertTrue("$name: the three held nothing still needed or handed to the call", (start..start + 2).none {
                    it in liveness.liveInto(at) || it in liveness.liveInto(at + 2) || it in call.namedRegisters() || it == words
                })
                assertTrue("$name: only the instruction before reaches the call or what follows its words",
                    jumpsInto(method, at) == 0 && jumpsInto(method, at + 2) == 0)
                assertEquals("$name: four instructions added", original.count { it.opcode != Opcode.NOP } + 4,
                    patched.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the hook`() {
        val type = SHOW_POST_DATE.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "showsPostDate" }
        assertNotNull("the extension has no ReelDeclutter.showsPostDate", hook)
        assertEquals("showsPostDate's shape", SHOW_POST_DATE,
            "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("showsPostDate isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        val wording = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "postDateText" }
        assertNotNull("the extension has no ReelDeclutter.postDateText", wording)
        assertEquals("postDateText's shape", POST_DATE_TEXT,
            "${wording!!.definingClass}->${wording.name}(${wording.parameterTypes.joinToString("")})${wording.returnType}")
        assertTrue("postDateText isn't static", AccessFlags.STATIC.isSet(wording.accessFlags))
        val song = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "audioLineText" }
        assertNotNull("the extension has no ReelDeclutter.audioLineText", song)
        assertEquals("audioLineText's shape", AUDIO_LINE_TEXT,
            "${song!!.definingClass}->${song.name}(${song.parameterTypes.joinToString("")})${song.returnType}")
        assertTrue("audioLineText isn't static", AccessFlags.STATIC.isSet(song.accessFlags))
        val reason = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "reasonAlone" }
        assertNotNull("the extension has no ReelDeclutter.reasonAlone", reason)
        assertEquals("reasonAlone's shape", REASON_ALONE,
            "${reason!!.definingClass}->${reason.name}(${reason.parameterTypes.joinToString("")})${reason.returnType}")
        assertTrue("reasonAlone isn't static", AccessFlags.STATIC.isSet(reason.accessFlags))
        for ((method, shape) in listOf(
            "soundLabelText" to SOUND_LABEL_TEXT, "soundStory" to SOUND_STORY, "soundTickerText" to SOUND_TICKER_TEXT,
            "slotNewForYou" to SLOT_NEW_FOR_YOU, "groupPosterText" to GROUP_POSTER_TEXT,
            "audioLineScrolls" to AUDIO_LINE_SCROLLS, "footerDateRow" to FOOTER_DATE_ROW, "footerRows" to FOOTER_ROWS,
            "captionDateShows" to CAPTION_DATE_SHOWS, "hideAudioLine" to HIDE_AUDIO_LINE,
            "captionDateOpen" to CAPTION_DATE_OPEN, "captionDateText" to CAPTION_DATE_TEXT,
        )) {
            val sound = ExtensionDex.classDef(type).methods.singleOrNull { it.name == method }
            assertNotNull("the extension has no ReelDeclutter.$method", sound)
            assertEquals("$method's shape", shape,
                "${sound!!.definingClass}->${sound.name}(${sound.parameterTypes.joinToString("")})${sound.returnType}")
            assertTrue("$method isn't static", AccessFlags.STATIC.isSet(sound.accessFlags))
        }
        // The build fact Clean up Reels flips on a Facebook with no date line under the author (590 on).
        val missing = ExtensionDex.classDef(type).methods.singleOrNull { it.name == AUTHOR_DATE_MISSING }
        assertNotNull("the extension has no ReelDeclutter.$AUTHOR_DATE_MISSING", missing)
        assertEquals("$AUTHOR_DATE_MISSING's shape", "()Z", "(${missing!!.parameterTypes.joinToString("")})${missing.returnType}")
        assertTrue("$AUTHOR_DATE_MISSING isn't static", AccessFlags.STATIC.isSet(missing.accessFlags))
    }
}
