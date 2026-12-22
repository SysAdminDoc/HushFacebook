/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.downloads.reel.SIDEBAR
import app.morphe.patches.facebook.downloads.reel.VERTICAL_UFI
import app.morphe.patches.facebook.downloads.reel.VERTICAL_UFI_FLAG
import app.morphe.patches.facebook.downloads.reel.hookSidebarLayout
import app.morphe.patches.facebook.downloads.reel.isSidebarBuilder
import app.morphe.patches.facebook.downloads.reel.sidebarAssemblyIndex
import app.morphe.patches.facebook.downloads.reel.sidebarLayoutMethod
import app.morphe.patches.facebook.downloads.reel.sidebarRender
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.util.ControlFlow
import app.morphe.util.namedRegisters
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
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clean up Reels' Hide the speaker button on reels hooks (#190) on every Facebook build the bundle
 * declares (arm64 and armv7). In the video controls, one static check's answer goes straight into an
 * if-eqz that skips the reel sound toggle built with "mute_button_transition_key", and the patch
 * hands that answer to the extension before the branch. In the footer, see the footer test. Reads
 * the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReelSoundButtonFixtureTest {
    /** The Android 9 bundles whose side column is rendered by another method, as 588's was. 589's renders itself, as the phones' do. */
    private val renderedApart = emptySet<String>()

    private fun Method.code() = implementation!!.instructions.toList()

    private fun outsideExtension(type: String) = !type.startsWith(EXTENSION_PACKAGE)

    /**
     * The footer's speaker hook (#190) on every Facebook build the bundle declares (arm64 and
     * armv7): one piece the footer news up calls a builder of the sound toggle (static, or from 586
     * a singleton's), moves its answer and null-checks it, and the patch hands that answer to the
     * extension before the check.
     */
    @Test
    fun `each declared build's reel footer hands the extension the speaker it builds`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val toggleClasses = FixtureDex.classesHolding(bundle, SOUND_TOGGLE_STRING).filter { outsideExtension(it.type) }
                val toggles = toggleClasses.map { it.type }.toSet()
                assertTrue("$name: no class loads the sound toggle's string", toggles.isNotEmpty())
                val footers = FixtureDex.classesHolding(bundle, FOOTER_COMPONENT).filter { outsideExtension(it.type) }.distinctBy { it.type }
                val pieceTypes = footers.flatMap { methodsHolding(it, FOOTER_COMPONENT) }.flatMap(::newInstanceTypes).filter(::outsideExtension).toSet()
                val pieces = FixtureDex.classes(bundle, pieceTypes).values.toList()
                // 586 calls the builder virtually, on a singleton (arm64 LX/0Cii;->A01).
                val callees = FixtureDex.classes(bundle, pieces.flatMap { it.methods }.flatMap(::staticOrVirtualCalls).map { it.definingClass }.toSet())
                val buildsSpeaker = { call: MethodReference ->
                    callees[call.definingClass]?.methods?.any { isCalledBy(it, call) && newInstanceTypes(it).any(toggles::contains) } == true
                }
                val answersNull = { call: MethodReference ->
                    callees[call.definingClass]?.methods?.any { isCalledBy(it, call) && builderAnswersNull(it) } == true
                }
                val found = pieces.flatMap { piece -> piece.methods.flatMap { m -> footerSpeakerBuilds(m, buildsSpeaker, answersNull).map { Triple(piece, m, it) } } }
                assertEquals("$name: pieces of the footer that build the speaker", 1, found.size)
                val (owner, method, build) = found.single()
                val original = method.code()
                // Negative control: the call-move-check shape alone matches more than the speaker, so
                // the builder's toggle is what picks it.
                val shapes = pieces.sumOf { piece -> piece.methods.sumOf { m -> footerSpeakerBuilds(m, { true }, { true }).size } }
                assertTrue("$name: only the speaker's call has the shape, so the toggle check proves nothing", shapes > 1)
                // What takes the builder's answer: 587 hands it straight to the column's add, with no null check.
                // 591 works out the buttons beside it first and null-checks it further on.
                val taker = FOOTER_TAKERS.getValue(version).getValue(abiOf(name, version))
                val next = original[build.call + 2]
                if (taker != null) assertEquals("$name: what takes the builder's answer", taker, next.opcode)
                assertEquals("$name: whether anything takes the answer straight away", taker != null, build.register in next.namedRegisters())
                // Negative control: an answer handed on counts only when the builder answers null itself.
                assertEquals("$name: the speaker is found without the builder's own null", taker == Opcode.IF_EQZ,
                    footerSpeakerBuilds(method, buildsSpeaker) { false }.isNotEmpty())
                // No branch or switch case lands on the null check, so every path to it passes the hook.
                assertTrue("$name: a branch lands on the null check", build.call + 2 !in branchTargets(original))
                val builder = (original[build.call] as ReferenceInstruction).reference as MethodReference
                val static = original[build.call].opcode == Opcode.INVOKE_STATIC || original[build.call].opcode == Opcode.INVOKE_STATIC_RANGE
                assertEquals("$name: the builder is static exactly when it's called that way", static,
                    callees.getValue(builder.definingClass).methods.single { isCalledBy(it, builder) }.let { AccessFlags.STATIC.isSet(it.accessFlags) })

                val context = PatchContexts.of((footers + pieces + callees.values + toggleClasses).distinctBy { it.type })
                hideReelFooterSoundButton()
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == method.name &&
                        it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
                }.code()
                val at = build.call + 2
                assertEquals("$name: three instructions added", original.size + 3, patched.size)
                assertEquals("$name: shape of the hook",
                    listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST, next.opcode),
                    patched.subList(at - 1, at + 4).map { it.opcode })
                val call = patched[at] as RegisterRangeInstruction
                assertEquals("$name: the extension is asked", REEL_FOOTER_SOUND_BUTTON,
                    ((call as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the hook passes one register", 1, call.registerCount)
                assertEquals("$name: the hook reads what was built", build.register, call.startRegister)
                assertEquals("$name: the extension's answer goes back in its register", build.register,
                    (patched[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the answer is cast back to the builder's type", build.type,
                    ((patched[at + 2] as ReferenceInstruction).reference as TypeReference).type)
                // The null check's register, or the add's one argument behind the column it adds to.
                val takes = patched[at + 3].let {
                    when (taker) {
                        null -> build.register
                        Opcode.IF_EQZ -> (it as OneRegisterInstruction).registerA
                        else -> (it as FiveRegisterInstruction).registerD
                    }
                }
                assertEquals("$name: what takes the answer reads the extension's", build.register, takes)
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode },
                    patched.take(at).map { it.opcode } + patched.drop(at + 3).map { it.opcode })

                checked += version
                abis += abiOf(name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * What takes the footer builder's answer, per declared build and ABI. 587 arm64 (read 2026-11-12):
     * LX/0CNe;->render hands LX/0DnE;->A02's answer straight to LX/01PG;->A00 with invoke-virtual.
     * armeabi-v7a (read 2026-11-13): LX/0CN6;->render, instructions 267 to 269, hands LX/0DnT;->A02's
     * answer to LX/01PL;->A00 with invoke-virtual. Null where nothing takes it straight away: 591
     * (read 2026-12-21) null-checks it after working out the buttons beside it.
     */
    private val FOOTER_TAKERS = mapOf<String, Map<String, Opcode?>>(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to Opcode.INVOKE_VIRTUAL,
            "armeabi-v7a" to Opcode.INVOKE_VIRTUAL,
        ),
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to null,
            "armeabi-v7a" to null,
        ),
    )

    /** The ABI a fixture named [name] is built for, the Android 9 build counting as its ABI's. */
    private fun abiOf(name: String, version: String) = name.substringAfter("-$version-").substringBefore(".apkm").substringBefore("-minapi")

    private fun unpadded(code: List<Instruction>) = code.filter { it.opcode != Opcode.NOP }

    /**
     * 585's video controls (both ABIs): the control component's render calls an instance builder on a
     * singleton that holds the key and news up the sound toggle, moves its answer and null-checks it, and
     * the patch hands the answer to the extension before the check.
     */
    private fun checkControlsBuild(bundle: File) {
        val name = bundle.name
        val toggleClasses = FixtureDex.classesHolding(bundle, SOUND_TOGGLE_STRING).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
        val toggles = toggleClasses.map { it.type }.toSet()
        assertTrue("$name: no class loads the sound toggle's string", toggles.isNotEmpty())
        val controls = FixtureDex.classesHolding(bundle, SPEAKER_CONTROLS).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        val callees = FixtureDex.classes(bundle, controls.flatMap { it.methods }.flatMap(::staticOrVirtualCalls).map { it.definingClass }.toSet())
        val buildsSpeaker = { call: MethodReference ->
            callees[call.definingClass]?.methods?.any { buildsControlsSpeaker(it, call, toggles) } == true
        }
        val found = controls.flatMap { control ->
            methodsHolding(control, SPEAKER_CONTROLS).flatMap { m -> controlSpeakerBuilds(m, buildsSpeaker).map { Triple(control, m, it) } }
        }
        // The Android 9 build has no builder either: its controls build the speaker inline.
        assertEquals("$name: whether the controls build the speaker inline", name.contains("-minapi"), found.isEmpty())
        if (found.isEmpty()) return checkInlineSpeaker(name, controls, toggleClasses)
        assertEquals("$name: methods of the controls that build the speaker", 1, found.size)
        val (owner, method, build) = found.single()
        val original = method.code()
        // Negative control: with no sound toggle to build, the same call shape picks nothing.
        val noToggle = { call: MethodReference ->
            callees[call.definingClass]?.methods?.any { buildsControlsSpeaker(it, call, emptySet()) } == true
        }
        assertTrue("$name: the toggle doesn't pick the builder", controlSpeakerBuilds(method, noToggle).isEmpty())
        // No branch or switch case lands on the null check, so every path to it passes the hook.
        assertTrue("$name: a branch lands on the null check", build.call + 2 !in branchTargets(original))
        val context = PatchContexts.of((controls + callees.values + toggleClasses).distinctBy { it.type })
        hideReelSoundButton()
        val patched = context.mutableClassDefBy(owner.type).methods.single {
            it.name == method.name &&
                it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }.code()
        val at = build.call + 2
        assertEquals("$name: three instructions added", unpadded(original).size + 3, unpadded(patched).size)
        assertEquals("$name: shape of the hook",
            listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST, Opcode.IF_EQZ),
            patched.subList(at - 1, at + 4).map { it.opcode })
        val call = patched[at] as RegisterRangeInstruction
        assertEquals("$name: the extension is asked", REEL_FOOTER_SOUND_BUTTON,
            ((call as ReferenceInstruction).reference as MethodReference).toString())
        assertEquals("$name: the hook passes one register", 1, call.registerCount)
        assertEquals("$name: the hook reads what was built", build.register, call.startRegister)
        assertEquals("$name: the extension's answer goes back in its register", build.register,
            (patched[at + 1] as OneRegisterInstruction).registerA)
        assertEquals("$name: the answer is cast back to the builder's type", build.type,
            ((patched[at + 2] as ReferenceInstruction).reference as TypeReference).type)
        assertEquals("$name: the null check reads the extension's answer", build.register,
            (patched[at + 3] as OneRegisterInstruction).registerA)
        assertEquals("$name: the rest is Facebook's", unpadded(original).map { it.opcode },
            unpadded(patched.take(at)).map { it.opcode } + unpadded(patched.drop(at + 3)).map { it.opcode })
    }

    /**
     * 585's Android 9 build: the controls' render news up the sound toggle, wraps it with the key and
     * adds it to the column, all inline with no check, and the patch asks the extension in front of
     * the toggle, jumping past the add on no.
     */
    private fun checkInlineSpeaker(name: String, controls: List<ClassDef>, toggleClasses: List<ClassDef>) {
        val toggles = toggleClasses.map { it.type }.toSet()
        val found = controls.flatMap { control ->
            methodsHolding(control, SPEAKER_CONTROLS).flatMap { m -> inlineSpeakers(m, toggles).map { Triple(control, m, it) } }
        }
        assertEquals("$name: methods of the controls that build the speaker inline", 1, found.size)
        val (owner, method, speaker) = found.single()
        val original = method.code()
        val strings = original.map { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
        // What's skipped is the toggle, its key and its add, and the next transition key comes after.
        assertTrue("$name: the build doesn't start with a sound toggle", original[speaker.start].opcode == Opcode.NEW_INSTANCE &&
            ((original[speaker.start] as ReferenceInstruction).reference as TypeReference).type in toggles)
        assertEquals("$name: transition keys skipped", listOf(SOUND_BUTTON_KEY),
            strings.subList(speaker.start, speaker.add + 1).filterNotNull().filter { it.endsWith("_transition_key") })
        assertTrue("$name: no other component's key after the speaker's add", strings.drop(speaker.add + 1).any { it?.endsWith("_transition_key") == true })
        assertEquals("$name: the add isn't the column's", "add",
            ((original[speaker.add] as ReferenceInstruction).reference as MethodReference).name)
        // Negative control: with no sound toggle to build, the same render picks nothing.
        assertTrue("$name: the toggle doesn't pick the build", inlineSpeakers(method, emptySet()).isEmpty())

        val context = PatchContexts.of((controls + toggleClasses).distinctBy { it.type })
        assertEquals("$name: the controls' hook hands back a site", null, hideReelSoundButton())
        val patched = context.mutableClassDefBy(owner.type).methods.single {
            it.name == method.name &&
                it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }.code()
        // 588 store-less reads a register the build writes after the add, so only the add is skipped.
        assertTrue("$name: the hook goes at the toggle or at the add", speaker.hookAt in setOf(speaker.start, speaker.add))
        assertTrue("$name: a branch lands on the hook", speaker.hookAt !in branchTargets(original))
        val at = speaker.hookAt
        // Payload alignment may drop a NOP after the hook (588 store-less: 2,480 instructions, one fewer padded).
        assertEquals("$name: four instructions added", unpadded(original).size + 4, unpadded(patched).size)
        assertEquals("$name: shape of the hook", listOf(Opcode.CONST_4, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ),
            patched.subList(at, at + 4).map { it.opcode })
        val answer = (patched[at] as OneRegisterInstruction).registerA
        assertEquals("$name: Facebook's yes goes in", 1, (patched[at] as NarrowLiteralInstruction).narrowLiteral)
        val call = patched[at + 1] as RegisterRangeInstruction
        assertEquals("$name: the extension is asked", REEL_SOUND_BUTTON,
            ((call as ReferenceInstruction).reference as MethodReference).toString())
        assertEquals("$name: the hook passes the yes", listOf(1, answer), listOf(call.registerCount, call.startRegister))
        assertEquals("$name: the answer comes back and is branched on", listOf(answer, answer),
            listOf((patched[at + 2] as OneRegisterInstruction).registerA, (patched[at + 3] as OneRegisterInstruction).registerA))
        assertEquals("$name: no jumps past the column's add", speaker.add + 1 + 4, branchTarget(patched, at + 3))
        assertEquals("$name: the rest is Facebook's", unpadded(original).map { it.opcode },
            unpadded(patched.take(at)).map { it.opcode } + unpadded(patched.drop(at + 4)).map { it.opcode })
    }

    @Test
    fun `each declared build's reel viewer asks the extension before it builds the speaker`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, SOUND_BUTTON_KEY)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                    .flatMap { owner -> methodsHolding(owner, SOUND_BUTTON_KEY).map { owner to it } }
                val gated = holders.flatMap { (owner, method) -> soundButtonGates(method).map { Triple(owner, method, it) } }
                if (gated.isEmpty()) {
                    // 585: no check in front of the speaker, the controls hook the builder's answer.
                    checkControlsBuild(bundle)
                    checked += version
                    abis += abiOf(name, version)
                    continue
                }
                assertEquals("$name: checks whose false skips the speaker", 1, gated.size)
                val (owner, method, gate) = gated.single()
                val original = method.code()
                // The check's false skips the speaker's own component: the toggle, the class whose
                // render loads the copyright force-mute string, is built inside the gate.
                val toggles = FixtureDex.classesHolding(bundle, SOUND_TOGGLE_STRING).map { it.type }.toSet()
                assertTrue("$name: no sound toggle built inside the gate", original.subList(gate.branch + 1, gate.target).any {
                    it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type in toggles
                })
                // No branch or switch case lands on the if-eqz itself, so every path to it passes the hook.
                assertTrue("$name: a branch lands on the gate's if-eqz", gate.branch !in branchTargets(original))
                // Negative control: the key's other holder (A1E) loads it with no check in front, and
                // the matcher finds nothing there.
                assertTrue("$name: no other method loads the key to check the matcher against",
                    holders.any { (_, other) -> other != method && soundButtonGates(other).isEmpty() })

                val context = PatchContexts.of(listOf(owner, ExtensionDex.classDef(PAUSED_REEL_BUTTONS)))
                hideReelSoundButton()
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == method.name &&
                        it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
                }.code()
                val at = gate.branch
                assertEquals("$name: four instructions added", original.size + 4, patched.size)
                assertEquals("$name: shape of the hook",
                    listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ),
                    patched.subList(at, at + 5).map { it.opcode })
                // #665: Speaker above the play button is asked first, Hide the speaker last.
                for ((offset, hook) in listOf(0 to VIDEO_CONTROLS_SPEAKER, 2 to REEL_SOUND_BUTTON)) {
                    val call = patched[at + offset] as RegisterRangeInstruction
                    assertEquals("$name: the extension is asked", hook,
                        ((call as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: the hook passes one register", 1, call.registerCount)
                    assertEquals("$name: the hook reads Facebook's answer", gate.answer, call.startRegister)
                    assertEquals("$name: the extension's answer goes back in its register", gate.answer,
                        (patched[at + offset + 1] as OneRegisterInstruction).registerA)
                }
                assertEquals("$name: the branch reads the extension's answer", gate.answer,
                    (patched[at + 4] as OneRegisterInstruction).registerA)
                assertEquals("$name: the branch still skips the speaker", gate.target + 4, branchTarget(patched, at + 4))
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode },
                    patched.take(at).map { it.opcode } + patched.drop(at + 4).map { it.opcode })
                // And the corner is told the controls can build the speaker on this build.
                val stub = context.mutableClassDefBy(PAUSED_REEL_BUTTONS).methods.single { it.name == CONTROLS_SPEAKER_STUB }.code()
                assertEquals("$name: the stub isn't filled in",
                    listOf(Opcode.CONST_4, Opcode.RETURN), stub.take(2).map { it.opcode })
                assertEquals("$name: the stub doesn't answer true", 1, (stub[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
                abis += abiOf(name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        // Redex names the viewer's class separately per ABI, so every declared build has to resolve.
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.firstRegister() = (this as? RegisterRangeInstruction)?.startRegister ?: (this as FiveRegisterInstruction).registerC

    /**
     * Move the speaker above the three dots (#331) on one bundle: the reel's builder marks the reel and
     * offers its corner, the side column hands its arguments to the corner's helper right before the
     * assembly, and the two old places ask before keeping theirs. [downloadFirst] says which of the two
     * patches gets to the layout's flag first, since both hook it.
     */
    private fun checkSideSpeaker(bundle: File, downloadFirst: Boolean) {
        val name = "${bundle.name}, Download ${if (downloadFirst) "first" else "second"}"
        val owned = { string: String -> FixtureDex.classesHolding(bundle, string).filter { outsideExtension(it.type) }.distinctBy { it.type } }
        val footers = owned(FOOTER_COMPONENT)
        val controls = owned(SPEAKER_CONTROLS)
        val sidebars = owned(SIDEBAR)
        val footerMethods = footers.flatMap { methodsHolding(it, FOOTER_COMPONENT) }
        val pieceTypes = footerMethods.flatMap(::newInstanceTypes).filter(::outsideExtension).toSet()
        val pieces = FixtureDex.classes(bundle, pieceTypes).values.toList()
        // The footer's own calls too: 588's reel builder has a static make the side column.
        val calledTypes = ((pieces + controls).flatMap { it.methods } + footerMethods).flatMap(::staticOrVirtualCalls).map { it.definingClass }.toSet()
        val called = FixtureDex.classes(bundle, calledTypes)
        val context = PatchContexts.of(
            (footers + controls + sidebars + pieces + owned(SOUND_TOGGLE_STRING) + owned(VERTICAL_UFI_FLAG) + owned(SOUND_BUTTON_KEY) +
                called.values + ExtensionDex.classDef(PAUSED_REEL_BUTTONS)).distinctBy { it.type },
        )
        val (sidebar, originalRender) = sidebars.flatMap { owner -> owner.methods.filter { isSidebarBuilder(it, owner.methods) }.map { owner to it } }.single()
        val originalAssembly = originalRender.code()[sidebarAssemblyIndex(originalRender.code())]
        val renderOf = { context.mutableClassDefBy(sidebar.type).methods.single { isCalledBy(it, originalRender) } }
        // The layout's flag is read where the side column is rendered: the builder on 585, the method
        // handing it the scoped context on the Android 9 build.
        val (layoutOwner, layoutRender) = sidebarRender(originalRender, name)
        val rendersItself = layoutRender === originalRender
        assertEquals("$name: whether the builder renders itself", name !in renderedApart, rendersItself)
        val layoutBefore = unpadded(layoutRender.code()).size
        val renderedBy = { context.mutableClassDefBy(layoutOwner).methods.single { isCalledBy(it, layoutRender) } }
        // 588's Android 9 build reads the flag in the builder, which its render only hands its fields to.
        val layoutInBuilder = !rendersItself && sidebarLayoutMethod(layoutRender, originalRender) === originalRender
        val layoutOf = if (layoutInBuilder) renderOf else renderedBy

        val controlsSite = hideReelSoundButton()
        val footerSite = hideReelFooterSoundButton()
        if (downloadFirst) hookSidebarLayout(layoutOf(), VERTICAL_UFI)
        moveReelSpeakerAboveMenu(footerSite, controlsSite)
        if (!downloadFirst) hookSidebarLayout(layoutOf(), VERTICAL_UFI)

        // The layout's flag passes through both, back to back, and only through them.
        val layoutCode = layoutOf().code()
        val layout = layoutCode.indices.filter { layoutCode[it].called()?.toString().let { call -> call == VERTICAL_UFI || call == REEL_SPEAKER_LAYOUT } }
        assertEquals("$name: the layout's hooks", 2, layout.size)
        assertEquals("$name: the layout's hooks aren't back to back", layout[0] + 2, layout[1])
        assertEquals("$name: the layout's hooks read different registers", layoutCode[layout[0]].firstRegister(), layoutCode[layout[1]].firstRegister())
        val render = renderOf().code()

        // The helper takes the assembly's own arguments, up to and including the button list.
        val assemblyAt = sidebarAssemblyIndex(render)
        assertEquals("$name: the helper's call became the assembly", originalAssembly.called()?.toString(), render[assemblyAt].called()?.toString())
        val side = render[assemblyAt - 1]
        assertEquals("$name: the helper isn't right before the assembly", SIDE_SPEAKER, side.called()?.name)
        assertEquals("$name: the helper's arguments start elsewhere", render[assemblyAt].firstRegister(), side.firstRegister())
        val taken = render[assemblyAt].called()!!.parameterTypes.map(CharSequence::toString)
        assertTrue("$name: the helper stops short of the button list", (side as RegisterRangeInstruction).registerCount > taken.indexOf("Ljava/util/List;"))
        // Two hooks of two instructions on the layout, one helper call in front of the assembly.
        if (rendersItself) {
            assertEquals("$name: the rest of the side column is Facebook's", unpadded(originalRender.code()).size + 5, unpadded(render).size)
        } else if (layoutInBuilder) {
            assertEquals("$name: the rest of the side column is Facebook's", unpadded(originalRender.code()).size + 5, unpadded(render).size)
            assertEquals("$name: the render is Facebook's", layoutBefore, unpadded(renderedBy().code()).size)
        } else {
            assertEquals("$name: the rest of the side column is Facebook's", unpadded(originalRender.code()).size + 1, unpadded(render).size)
            assertEquals("$name: the rest of the render is Facebook's", layoutBefore + 4, unpadded(layoutCode).size)
        }

        val cornerType = side.called()!!.definingClass
        val corner = context.mutableClassDefBy(cornerType)
        val builder = footerSite.method.code()[footerSite.build.call].called()!!
        // The component holding the reel is the render's class, which names the side column too.
        val component = sidebars.single { it.type == layoutOwner }
        val item = reelItemType(builder, component, originalAssembly.called()!!)
        assertTrue("$name: no reel type", item != null)
        // Negative control: without its fields the side column shares no reel with the builder.
        assertEquals("$name: the side column's fields don't pick the reel", null,
            reelItemType(builder, ImmutableClassDef(component.type, 0, "Ljava/lang/Object;", null, null, null, emptyList(), emptyList()), originalAssembly.called()!!))
        // On the Android 9 build the builder's own class holds no reel.
        if (!rendersItself) assertEquals("$name: the builder's class picks a reel", null, reelItemType(builder, sidebar, originalAssembly.called()!!))

        // The helper builds the speaker through Facebook's builder and the extension, then adds it.
        val helper = corner.methods.single { it.name == SIDE_SPEAKER }.code().mapNotNull { it.called()?.toString() }
        assertEquals("$name: what the helper calls",
            listOf(REEL_CORNER_FOR_SIDE, builder.toString(), REEL_SIDE_SPEAKER, "Ljava/util/List;->add(Ljava/lang/Object;)Z"), helper)
        // It calls the builder the way the corner does: statically on 585, on the builder's one instance
        // from 586 (arm64 LX/0Cii;->A00). A static call to that instance method shifts every argument one
        // register early, and opening the Reels tab crashed on the reel landing where the 0c7s goes.
        val sideCode = corner.methods.single { it.name == SIDE_SPEAKER }.code()
        val builds = sideCode.indexOfFirst { it.called()?.toString() == builder.toString() }
        val own = footerSite.method.code()[footerSite.build.call]
        assertEquals("$name: the helper calls the builder another way", own.opcode, sideCode[builds].opcode)
        assertEquals("$name: the helper passes the builder another number of registers",
            (own as RegisterRangeInstruction).registerCount, (sideCode[builds] as RegisterRangeInstruction).registerCount)
        if (own.opcode != Opcode.INVOKE_STATIC_RANGE) {
            val receiver = sideCode[builds - 1]
            assertEquals("$name: the builder's instance isn't read right before the call", Opcode.SGET_OBJECT, receiver.opcode)
            val instance = (receiver as ReferenceInstruction).reference as FieldReference
            assertEquals("$name: the builder is called on another instance", builder.definingClass, instance.definingClass)
            assertEquals("$name: the builder is called on something else", builder.definingClass, instance.type)
            assertEquals("$name: the instance lands elsewhere", sideCode[builds].firstRegister(), (receiver as OneRegisterInstruction).registerA)
        }

        // The offer asks what makes the side column leave early, on a build where it can.
        val builderParameters = builder.parameterTypes.map(CharSequence::toString)
        val leaves = sideColumnExitAsk(originalRender, layoutRender, sidebarAssemblyIndex(originalRender.code()), builderParameters)
        assertTrue("$name: 585's side column has an early way out", leaves != null)
        // On the Android 9 build one of the two leaves early: 586's render, before it calls the builder
        // (585's BV1, 586's BWe), and 588's builder itself (LX/09wQ;->A01 on LX/0APT;->BhM), which its
        // render calls first thing. Pinned per Android 9 build: the way out, and whether the builder takes it.
        val wayOut = mapOf("-arm64-v8a-minapi28-storeless." to ("BhM" to true))
            .entries.firstOrNull { name.contains(it.key) }?.value
        if (!rendersItself && wayOut != null) {
            val own = earlyExitAsk(originalRender, sidebarAssemblyIndex(originalRender.code()), builderParameters)
            assertEquals("$name: the builder leaves early itself", wayOut.second, own != null)
            assertEquals("$name: the side column's way out", wayOut.first, leaves!!.name)
        }
        val offer = corner.methods.single { it.name == OFFER_SPEAKER }.code().mapNotNull { it.called()?.toString() }
        assertEquals("$name: what the offer calls", listOf(leaves.toString(), REEL_REMEMBER_CORNER), offer)

        // The reel's builder offers each corner as it's made and marks each reel it gives this side column.
        fun columnMakers(method: Method) = if (component.type in newInstanceTypes(method)) listOf(method) else
            staticOrVirtualCalls(method).mapNotNull { call -> called[call.definingClass]?.let { resolveStatic(it, call) } }
                .filter { component.type in newInstanceTypes(it) }
        val (owner, holder) = footers.flatMap { o -> methodsHolding(o, FOOTER_COMPONENT).map { o to it } }
            .single { (_, method) -> cornerType in newInstanceTypes(method) && columnMakers(method).isNotEmpty() }
        val maker = columnMakers(holder).single()
        val reel = context.mutableClassDefBy(owner.type).methods.single { isCalledBy(it, holder) }.code()
        val made = reel.indices.single { reel[it].called()?.let { call -> call.definingClass == cornerType && call.name == "<init>" } == true }
        assertEquals("$name: the corner isn't offered as it's made", OFFER_SPEAKER, reel[made + 1].called()?.name)
        assertEquals("$name: another object is offered", reel[made].firstRegister(), reel[made + 1].firstRegister())
        val marking = context.mutableClassDefBy(maker.definingClass).methods.single { isCalledBy(it, maker) }.code()
        val marked = marking.indices.single { marking[it].called()?.toString() == REEL_SIDE_COLUMN_COMING }
        val written = marking[marked - 1]
        assertEquals("$name: the mark isn't after a field write", Opcode.IPUT_OBJECT, written.opcode)
        val field = (written as ReferenceInstruction).reference as FieldReference
        assertEquals("$name: the mark isn't the side column's", component.type, field.definingClass)
        assertEquals("$name: the mark isn't the reel's", item, field.type)
        assertEquals("$name: the mark reads another register", (written as TwoRegisterInstruction).registerA, marking[marked].firstRegister())
        // The corner is only remembered for a reel already marked, so a static making the column has to run first.
        if (maker !== holder) {
            val stock = holder.code()
            val flow = ControlFlow.of(holder)
            // 588's Android 9 builder calls the static twice, on two ways through (LX/09vW;->A00 at 117 and 621).
            val asked = stock.indices.filter { at -> stock[at].called()?.let { it.definingClass == maker.definingClass && isCalledBy(maker, it) } == true }
            assertTrue("$name: the reel's builder doesn't call the static making the side column", asked.isNotEmpty())
            val cornerMade = stock.indices.single { at -> stock[at].called()?.let { it.definingClass == cornerType && it.name == "<init>" } == true }
            val seen = asked.toMutableSet()
            val pending = ArrayDeque(asked)
            while (pending.isNotEmpty()) flow.normal[pending.removeFirst()].filter(seen::add).forEach(pending::addLast)
            assertTrue("$name: the side column isn't made on the way to the corner", cornerMade in seen)
        }

        // The builder asks before it leaves the speaker to the controls.
        val toggles = owned(SOUND_TOGGLE_STRING).map { it.type }.toSet()
        val builderCode = context.mutableClassDefBy(builder.definingClass).methods.single { isCalledBy(it, builder) }.code()
        val asked = builderCode.indices.single { builderCode[it].called()?.toString() == REEL_FOOTER_LEAVES_SPEAKER }
        assertEquals("$name: shape of the builder's hook", listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            builderCode.subList(asked, asked + 3).map { it.opcode })
        assertEquals("$name: the builder's hook isn't its check", asked + 2, footerSpeakerCheck(builderCode.let { _ ->
            context.mutableClassDefBy(builder.definingClass).methods.single { isCalledBy(it, builder) }
        }, toggles))

        // Each old place asks with the reel from its own arguments, before the hide switch's hook.
        for (site in listOfNotNull(footerSite, controlsSite)) {
            val code = site.method.code()
            val at = site.build.call + 2
            assertEquals("$name: shape of ${site.owner}'s hooks",
                listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST,
                    Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST),
                code.subList(at, at + 7).map { it.opcode })
            assertEquals("$name: ${site.owner} stopped asking", REEL_SPEAKER_STAYS, code[at + 1].called()?.toString())
            assertEquals("$name: ${site.owner} stopped hiding", REEL_FOOTER_SOUND_BUTTON, code[at + 4].called()?.toString())
            val call = code[site.build.call]
            val static = call.opcode == Opcode.INVOKE_STATIC_RANGE
            val reelAt = code[at + 1].firstRegister() + 1 - call.firstRegister() - (if (static) 0 else 1)
            assertEquals("$name: ${site.owner} passes something other than the reel", item, call.called()!!.parameterTypes[reelAt].toString())
        }
    }

    @Test
    fun `each declared build's side column takes the speaker from the corner`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                checkSideSpeaker(bundle, downloadFirst = true)
                checkSideSpeaker(bundle, downloadFirst = false)
                checked += version
                abis += abiOf(bundle.name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the hooks`() {
        for (descriptor in listOf(
            REEL_SOUND_BUTTON, REEL_FOOTER_SOUND_BUTTON, REEL_FOOTER_LEAVES_SPEAKER, REEL_SIDE_COLUMN_COMING, REEL_REMEMBER_CORNER,
            REEL_CORNER_FOR_SIDE, REEL_SIDE_SPEAKER, REEL_SPEAKER_STAYS, REEL_SPEAKER_LAYOUT,
            VIDEO_CONTROLS_SPEAKER, VIDEO_SKIP_BUTTONS, VIDEO_BUTTON_CIRCLE, VIDEO_BUTTON_CIRCLE_PAINTED,
        )) {
            val type = descriptor.substringBefore("->")
            val name = descriptor.substringAfter("->").substringBefore("(")
            val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == name }
            assertNotNull("the extension has no ReelDeclutter.$name", hook)
            assertEquals("$name's shape", descriptor,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }
}
