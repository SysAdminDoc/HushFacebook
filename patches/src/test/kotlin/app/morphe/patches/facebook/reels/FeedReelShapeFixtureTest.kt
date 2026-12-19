/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.RegisterLiveness
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clean up Reels' Show feed reels uncropped hook (#581) on every Facebook build the bundle declares:
 * one static (FbUserSession, ?, ?, ?, F)F sits beside FEED_REEL_SPEC, keeps the video's shape in its
 * last parameter to the end, and the feed reel component asks it (from 590 an instance copy of it).
 * After the patch every return of each hands the answer and the video's shape to the extension and
 * returns what comes back, and no branch skips the hook. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class FeedReelShapeFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun MethodReference.isMethod(method: Method) = definingClass == method.definingClass &&
        name == method.name && returnType == method.returnType &&
        parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)

    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    @Test
    fun `each declared build hands every answer of the feed reel frame helper to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, FEED_REEL_SPEC).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val helpers = feedReelShapers(owners)
                assertEquals("$name: static (FbUserSession, ?, ?, ?, F)F beside \"$FEED_REEL_SPEC\"", 1, helpers.size)
                val helper = helpers.single()
                // 590 keeps an instance copy for the feed reel's render (arm64 `LX/0BLF;->A03`, read
                // 2026-12-13); the static helper serves another caller there.
                val copies = feedReelShaperCopies(owners, helper)
                assertEquals("$name: instance copies of the helper", if (version.startsWith("590.")) 1 else 0, copies.size)
                val shapers = listOf(helper) + copies

                // Positive control: the feed reel component that names the spec asks one of them.
                val callers = owners.flatMap { it.methods }.filter { caller -> caller.body().any { call -> shapers.any { call.called()?.isMethod(it) == true } } }
                assertTrue("$name: nothing beside \"$FEED_REEL_SPEC\" asks the helper", callers.isNotEmpty())

                val context = PatchContexts.of((owners + ExtensionDex.classDef(FEED_REEL_SHAPE)).distinctBy { it.type })
                context.uncropFeedReels()
                for (shaper in shapers) {
                    val original = shaper.body()
                    val video = feedReelVideoRegister(shaper)

                    // Positive controls: the video's shape is read and never written.
                    assertTrue("$name: the helper never reads the video's shape in v$video",
                        original.any { video in registersRead(it) })
                    assertTrue("$name: the helper writes v$video", original.none { writesRegister(it, video) })
                    val patched = context.mutableClassDefBy(shaper.definingClass).methods.single { it.name == shaper.name &&
                        it.parameterTypes.map(CharSequence::toString) == shaper.parameterTypes.map(CharSequence::toString) }.body()

                    val returns = patched.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
                    assertEquals("$name: returns", original.count { it.opcode == Opcode.RETURN }, returns.size)
                    // 590's Android 9 build keeps the shape in v19 of its instance copy (`LX/0BVj;->A03`,
                    // read 2026-12-13), past a four-bit invoke, so each hook copies it down first.
                    val copied = video > 15
                    assertEquals("$name: the shape sits past v15 only in the Android 9 build's copy",
                        name.contains("-minapi") && !AccessFlags.STATIC.isSet(shaper.accessFlags), copied)
                    val hooked = mutableSetOf<Int>()
                    val added = mutableSetOf<Int>()
                    for (index in returns) {
                        val answer = (patched[index] as OneRegisterInstruction).registerA
                        val ask = patched[index - 2]
                        assertEquals("$name: the return at $index isn't handed to the extension",
                            FEED_REEL_SHAPE_HOOK, ask.called()?.let(::described))
                        ask as FiveRegisterInstruction
                        val shape = if (!copied) video else {
                            val copy = patched[index - 3]
                            assertEquals("$name: the shape is copied down before the ask at ${index - 2}", Opcode.MOVE_FROM16, copy.opcode)
                            copy as TwoRegisterInstruction
                            assertEquals("$name: from the parameter", video, copy.registerB)
                            assertTrue("$name: into a low register the return doesn't hand back", copy.registerA <= 15 && copy.registerA != answer)
                            copy.registerA
                        }
                        assertEquals("$name: the extension gets the answer and the video's shape",
                            listOf(answer, shape), listOf(ask.registerC, ask.registerD).take(ask.registerCount))
                        assertEquals("$name: the extension's answer isn't returned", Opcode.MOVE_RESULT, patched[index - 1].opcode)
                        assertEquals("$name: the extension's answer register", answer, (patched[index - 1] as OneRegisterInstruction).registerA)
                        val first = if (copied) index - 3 else index - 2
                        hooked += (first + 1)..index
                        added += first until index
                    }

                    // Every way to a return goes through the extension: no branch lands past the ask.
                    val addresses = patched.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                    patched.withIndex().filter { it.value is OffsetInstruction }.forEach { (index, branch) ->
                        val to = addresses.indexOf(addresses[index] + (branch as OffsetInstruction).codeOffset)
                        assertTrue("$name: the branch at $index skips the hook at $to", to !in hooked)
                    }
                    assertEquals("$name: the rest is Facebook's",
                        original.map { kind(it.opcode) }.filter { it != Opcode.NOP },
                        patched.withIndex().filter { it.index !in added }.map { kind(it.value.opcode) }.filter { it != Opcode.NOP })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * A tall plain feed video (#581): one sizer beside FEED_VIDEO_STYLE builds the frame's VideoSize,
     * whose second argument prints as its height and fourth as its scaled height, and after the patch
     * every build hands both to the extension first and takes the frame's height back.
     */
    @Test
    fun `each declared build hands every feed video frame height to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, FEED_VIDEO_STYLE).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val framers = feedVideoFramers(owners)
                assertEquals("$name: static (Point, sizer, GraphQLStoryAttachment, D, Z) beside \"$FEED_VIDEO_STYLE\"", 1, framers.size)
                val framer = framers.single()
                val size = FixtureDex.classes(bundle, setOf(framer.returnType)).values.single()
                assertEquals("$name: the frame's size prints its height second and its scaled height fourth",
                    listOf("height", "scaledHeight"), argumentLabels(size).let { listOf(it[1], it[3]) })
                val original = framer.body()
                val builds = videoSizeBuilds(framer)
                assertTrue("$name: no VideoSize built", builds.isNotEmpty())
                // Positive control: one build has a frame shorter than the video's own height, kept in its own register.
                assertTrue("$name: every build keeps the frame and the video in one register", builds.any { it.frame != it.video })

                val context = PatchContexts.of((owners + size + ExtensionDex.classDef(FEED_REEL_SHAPE)).distinctBy { it.type })
                context.uncropFeedVideoFrames()
                val patched = context.mutableClassDefBy(framer.definingClass).methods.single { it.name == framer.name &&
                    it.parameterTypes.map(CharSequence::toString) == framer.parameterTypes.map(CharSequence::toString) }.body()

                val after = videoSizeBuilds(context.mutableClassDefBy(framer.definingClass).methods.single { it.name == framer.name &&
                    it.parameterTypes.map(CharSequence::toString) == framer.parameterTypes.map(CharSequence::toString) })
                assertEquals("$name: VideoSize builds after the patch", builds.map { it.frame to it.video }, after.map { it.frame to it.video })
                val hooked = mutableSetOf<Int>()
                for (build in after) {
                    val ask = patched[build.index - 2]
                    assertEquals("$name: the VideoSize at ${build.index} isn't asked about",
                        FEED_VIDEO_FRAME_HOOK, ask.called()?.let(::described))
                    ask as FiveRegisterInstruction
                    assertEquals("$name: the extension gets the frame's and the video's height",
                        listOf(build.frame, build.video), listOf(ask.registerC, ask.registerD).take(ask.registerCount))
                    assertEquals("$name: the extension's height isn't kept", Opcode.MOVE_RESULT, patched[build.index - 1].opcode)
                    assertEquals("$name: the frame's height register", build.frame, (patched[build.index - 1] as OneRegisterInstruction).registerA)
                    hooked += build.index - 1
                    hooked += build.index
                }
                assertNoBranchSkips(name, patched, hooked)
                val asks = after.map { it.index - 2 }.toSet() + after.map { it.index - 1 }
                assertEquals("$name: the rest is Facebook's",
                    original.map { kind(it.opcode) }.filter { it != Opcode.NOP },
                    patched.withIndex().filter { it.index !in asks }.map { kind(it.value.opcode) }.filter { it != Opcode.NOP })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * A tall plain feed video still cut down on 0.27.0 (#581): one method beside FEED_VIDEO_STYLE, the
     * rich video component's render, reads the media's own shape into a wide pair and clamps a shape
     * it settled on elsewhere, after reusing that pair. After the patch each clamp answer the media
     * object still reaches reads the media's shape again and hands both to the extension through four
     * locals nothing reads there, and takes the shape back.
     */
    @Test
    fun `each declared build hands the rich video component's clamped shape and the media's own to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, FEED_VIDEO_STYLE).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                    .distinctBy { it.type }
                val calleeTypes = owners.flatMap { it.methods }.filter { holdsString(it, FEED_VIDEO_STYLE) }.flatMap { it.body() }
                    .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                    .mapNotNull { it.called() }
                    .filter { isMediaShape(it) || (it.returnType == "D" && it.parameterTypes.map(CharSequence::toString) == listOf("D", "D", "D")) }
                    .map { it.definingClass }.toSet() - owners.map { it.type }.toSet()
                val callees = FixtureDex.classes(bundle, calleeTypes).values
                val context = PatchContexts.of((owners + callees + ExtensionDex.classDef(FEED_REEL_SHAPE)).distinctBy { it.type })
                val renders = context.feedVideoRenders()
                assertEquals("$name: methods beside \"$FEED_VIDEO_STYLE\" clamping next to the media's shape", 1, renders.size)
                val (owner, render) = renders.single()
                // Negative control: the sizer's shape answer clamps beside the same string, with no media shape to set beside it.
                assertTrue("$name: no other method beside \"$FEED_VIDEO_STYLE\" calls the clamp",
                    owners.flatMap { it.methods }.any { it.name != render.name && holdsString(it, FEED_VIDEO_STYLE) &&
                        it.body().any { call -> call.called()?.let { c -> c.returnType == "D" && c.parameterTypes.size == 3 } == true } })
                val isClamp = { call: MethodReference ->
                    context.classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }?.let(::isShapeClamp) == true
                }
                val clamps = mediaClamps(render, isClamp)
                assertTrue("$name: no clamp answer beside the media's shape", clamps.isNotEmpty())
                val original = render.body()
                val read = original.indices.single { at ->
                    (original[at].opcode == Opcode.INVOKE_STATIC || original[at].opcode == Opcode.INVOKE_STATIC_RANGE) &&
                        original[at].called()?.let(::isMediaShape) == true
                }
                val pair = (original[read + 1] as OneRegisterInstruction).registerA
                val media = when (val call = original[read]) {
                    is RegisterRangeInstruction -> call.startRegister
                    is FiveRegisterInstruction -> call.registerC
                    else -> -1
                }
                // Positive control: a clamp that isn't handed the media's own pair, the way 0.27.0's hook couldn't see past.
                assertTrue("$name: every clamp in ${render.name} is handed the media's shape itself: $clamps", clamps.any { clamp ->
                    val value = when (val call = original[clamp.answer - 1]) {
                        is RegisterRangeInstruction -> call.startRegister
                        is FiveRegisterInstruction -> call.registerC
                        else -> -1
                    }
                    original.subList(0, clamp.answer - 1).lastOrNull { writesRegister(it, value) }
                        ?.let { (it as? TwoRegisterInstruction)?.registerB } != pair
                })
                val liveness = RegisterLiveness.of(render)
                val live = clamps.map { liveness.liveInto(it.answer + 1) }

                context.uncropFeedVideoRender()
                val patched = context.mutableClassDefBy(owner).methods.single { it.name == render.name &&
                    it.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString) }.body()
                val cover = patched.indices.single { patched[it].called()?.let(::described) == FEED_VIDEO_PREVIEW_HOOK }
                val preview = cover - 3..cover + 1
                assertEquals("$name: five instructions per clamp and preview",
                    original.count { it.opcode != Opcode.NOP } + 5 * (clamps.size + 1), patched.count { it.opcode != Opcode.NOP })
                val previewLive = liveness.liveInto(preview.first)
                val start = (patched[cover] as RegisterRangeInstruction).startRegister
                assertTrue("$name: the preview borrowed a live register", (start..start + 2).none { it in previewLive })
                val hooked = mutableSetOf<Int>()
                clamps.forEachIndexed { k, clamp ->
                    val at = clamp.answer + 1 + 5 * (k + 1)
                    val again = patched[at] as RegisterRangeInstruction
                    assertEquals("$name: the media's shape isn't read again", described(original[read].called()!!), patched[at].called()?.let(::described))
                    assertEquals("$name: the media's shape isn't read from the media", media to 1, again.startRegister to again.registerCount)
                    assertEquals("$name: the media's shape isn't kept", Opcode.MOVE_RESULT_WIDE, patched[at + 1].opcode)
                    val shape = (patched[at + 1] as OneRegisterInstruction).registerA
                    val copy = patched[at + 2] as TwoRegisterInstruction
                    assertEquals("$name: the clamp's answer isn't copied", Opcode.MOVE_WIDE_FROM16, patched[at + 2].opcode)
                    assertEquals("$name: the clamp's answer isn't copied", clamp.register, copy.registerB)
                    assertEquals("$name: the copies aren't side by side", copy.registerA + 2, shape)
                    val borrowed = (copy.registerA..copy.registerA + 3).toSet()
                    assertTrue("$name: a borrowed register is read later: ${borrowed.intersect(live[k])}", borrowed.intersect(live[k]).isEmpty())
                    assertTrue("$name: a borrowed register holds what's copied",
                        borrowed.intersect(setOf(clamp.register, clamp.register + 1, media)).isEmpty())
                    val ask = patched[at + 3] as RegisterRangeInstruction
                    assertEquals("$name: the extension isn't asked", FEED_VIDEO_WHOLE_HOOK, patched[at + 3].called()?.let(::described))
                    assertEquals("$name: the extension isn't handed both", copy.registerA to 4, ask.startRegister to ask.registerCount)
                    assertEquals("$name: the answer isn't taken back", Opcode.MOVE_RESULT_WIDE, patched[at + 4].opcode)
                    assertEquals("$name: the answer isn't taken back", clamp.register, (patched[at + 4] as OneRegisterInstruction).registerA)
                    // Nothing lands inside the hook or on what follows it, so every way out of the clamp is asked.
                    hooked += (at + 1..at + 5)
                }
                assertNoBranchSkips(name, patched, hooked)
                val added = preview.toSet() + clamps.flatMapIndexed { k, clamp ->
                    val at = clamp.answer + 1 + 5 * (k + 1)
                    (at..at + 4).toList()
                }
                assertEquals("$name: the rest is Facebook's",
                    original.map { kind(it.opcode) }.filter { it != Opcode.NOP },
                    patched.withIndex().filter { it.index !in added }.map { kind(it.value.opcode) }.filter { it != Opcode.NOP })
                checked += version
                abis += bundle.name.substringAfter("-$version-").substringBefore(".apkm").substringBefore("-minapi")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * Facebook's shape clamp is shared (#688): the feed reel helper and the rich video component ask
     * it, and so does the feed video sizer every screen that sizes a video through it goes by, the
     * viewer a feed reel opens in among them. A hook inside the clamp changed the answer for all of
     * them, so a reel opened from the feed filled the screen and then shrank to fit. After the feed
     * video hooks the clamp is Facebook's own, and each of its answers the feed's render takes is
     * still handed to the extension right where the render takes it.
     */
    @Test
    fun `each declared build leaves the shared shape clamp to Facebook and asks only in the feed's render`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val reelOwners = FixtureDex.classesHolding(bundle, FEED_REEL_SPEC).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val videoOwners = FixtureDex.classesHolding(bundle, FEED_VIDEO_STYLE).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                    .distinctBy { it.type }
                val helper = feedReelShapers(reelOwners).single()
                val clampOwners = FixtureDex.classes(bundle, shapeClampCalls(helper).map { it.definingClass }.toSet())
                val clamp = shapeClamps(helper) { clampOwners[it] }.single()
                val framer = feedVideoFramers(videoOwners).single()
                val renderCallees = videoOwners.flatMap { it.methods }.filter { holdsString(it, FEED_VIDEO_STYLE) }.flatMap { it.body() }
                    .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                    .mapNotNull { it.called() }
                    .filter { isMediaShape(it) || (it.returnType == "D" && it.parameterTypes.map(CharSequence::toString) == listOf("D", "D", "D")) }
                    .map { it.definingClass }.toSet()
                val owned = (reelOwners + videoOwners).map { it.type }.toSet()
                val more = FixtureDex.classes(bundle, renderCallees + framer.returnType + clampOwners.keys - owned).values

                // Positive control: the clamp is shared, the feed video sizer's shape answer asks it too.
                assertTrue("$name: the feed video sizer's shape answer never asks the clamp",
                    videoOwners.flatMap { it.methods }.filter(::isFeedVideoShaper).any { shaper -> shaper.body().any { it.called()?.isMethod(clamp) == true } })

                val context = PatchContexts.of((reelOwners + videoOwners + more + ExtensionDex.classDef(FEED_REEL_SHAPE)).distinctBy { it.type })
                val (owner, render) = context.feedVideoRenders().single()
                val asked = render.body().count { it.called()?.isMethod(clamp) == true }
                assertTrue("$name: the feed's render never asks the clamp", asked > 0)
                val warnings = mutableListOf<String>()
                context.uncropFeedVideos { warnings += it }
                assertEquals("$name: a feed video hook was refused", emptyList<String>(), warnings)

                val patchedClamp = context.mutableClassDefBy(clamp.definingClass).methods.single { it.name == clamp.name &&
                    it.parameterTypes.map(CharSequence::toString) == clamp.parameterTypes.map(CharSequence::toString) }.body()
                assertTrue("$name: the shared clamp asks the extension, so every caller gets its answer",
                    patchedClamp.none { it.called()?.definingClass == FEED_REEL_SHAPE })
                assertEquals("$name: the shared clamp isn't Facebook's",
                    clamp.body().map { kind(it.opcode) }.filter { it != Opcode.NOP },
                    patchedClamp.map { kind(it.opcode) }.filter { it != Opcode.NOP })

                val patchedRender = context.mutableClassDefBy(owner).methods.single { it.name == render.name &&
                    it.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString) }.body()
                // #581: the preview can take a square override and return before the player
                // clamps anything. Its own ratio has to take the same media shape as the player.
                val preview = patchedRender.indices.single { at ->
                    val call = patchedRender[at].called() ?: return@single false
                    call.name == "<init>" && call.parameterTypes.firstOrNull()?.toString() == "Landroid/net/Uri;" &&
                        call.parameterTypes.takeLast(3).map(CharSequence::toString) == listOf("F", "Z", "Z")
                }
                val constructor = patchedRender[preview] as RegisterRangeInstruction
                val frame = constructor.startRegister + constructor.registerCount - 3
                assertEquals("$name: the square preview still skips the media's shape",
                    FEED_VIDEO_PREVIEW_HOOK, patchedRender[preview - 2].called()?.let(::described))
                assertEquals("$name: the preview didn't take the corrected ratio", Opcode.MOVE_RESULT, patchedRender[preview - 1].opcode)
                assertEquals("$name: the ratio didn't go to the preview", frame, (patchedRender[preview - 1] as OneRegisterInstruction).registerA)
                val ask = patchedRender[preview - 2] as RegisterRangeInstruction
                val copy = patchedRender[preview - 3] as TwoRegisterInstruction
                assertEquals("$name: the cover's own shape isn't copied", frame, copy.registerB)
                assertEquals("$name: the preview uses the wrong arguments", ask.startRegister to 3, copy.registerA to ask.registerCount)
                assertEquals("$name: the source shape isn't beside the cover's", copy.registerA + 1,
                    (patchedRender[preview - 4] as OneRegisterInstruction).registerA)
                val source = patchedRender[preview - 5] as RegisterRangeInstruction
                val player = patchedRender.drop(preview).first { it.called()?.let(::isMediaShape) == true }
                assertEquals("$name: the cover and player read different dimensions",
                    player.called()?.let(::described), patchedRender[preview - 5].called()?.let(::described))
                assertEquals("$name: the preview uses another media object",
                    (player as RegisterRangeInstruction).startRegister, source.startRegister)
                assertNoBranchSkips(name, patchedRender, (preview - 4..preview).toSet())
                val asks = patchedRender.indices.filter { patchedRender[it].called()?.isMethod(clamp) == true }
                assertEquals("$name: the feed's render asks the clamp", asked, asks.size)
                asks.forEach { at ->
                    assertEquals("$name: the clamp's answer at $at in the feed's render isn't handed to the extension",
                        FEED_VIDEO_WHOLE_HOOK, patchedRender.getOrNull(at + 5)?.called()?.let(::described))
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * The viewer a feed reel opens in (#688): one method holds UPDATE_SIZE_AND_TRANSLATION, unboxes
     * where a video goes into the register it hands View.setTranslationY and animates, and gives the
     * view's layout the video's height. After the patch that distance goes to the extension right
     * after it's read, with the view and the height, and comes back into the same register; nothing
     * branches past the ask and the rest is Facebook's.
     */
    @Test
    fun `each declared build hands the feed reel viewer's distance to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, UPDATE_SIZE_AND_TRANSLATION).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                    .distinctBy { it.type }
                val resizers = owners.flatMap { it.methods }.filter { holdsString(it, UPDATE_SIZE_AND_TRANSLATION) }
                assertEquals("$name: methods holding \"$UPDATE_SIZE_AND_TRANSLATION\"", 1, resizers.size)
                val resizer = resizers.single()
                val original = resizer.body()

                // The registers, read from the stock instructions that use them.
                val set = original.indices.single { at ->
                    original[at].called()?.let { it.definingClass == "Landroid/view/View;" && it.name == "setTranslationY" } == true
                }
                val call = original[set] as FiveRegisterInstruction
                val view = call.registerC
                val y = call.registerD
                val layoutHeight = original.indices.single { at ->
                    original[at].opcode == Opcode.IPUT && ((original[at] as ReferenceInstruction).reference as FieldReference)
                        .let { it.definingClass == "Landroid/view/ViewGroup\$LayoutParams;" && it.name == "height" }
                }
                val height = (original[layoutHeight] as TwoRegisterInstruction).registerA
                val read = original.indices.last { it < set && writesRegister(original[it], y) }
                assertEquals("$name: the distance isn't a call's answer", Opcode.MOVE_RESULT, original[read].opcode)
                assertEquals("$name: the distance isn't a float", "F", original[read - 1].called()?.returnType)
                // Positive control: the animated way takes the same distance as the plain one.
                assertTrue("$name: no animation takes the distance",
                    original.subList(read + 1, set).any { it.opcode == Opcode.APUT && (it as ThreeRegisterInstruction).registerA == y })
                assertEquals("$name: the hook's place", ViewerPlacement(read + 1, view, y, height), viewerPlacement(resizer))

                val context = PatchContexts.of((owners + ExtensionDex.classDef(FEED_REEL_SHAPE)).distinctBy { it.type })
                context.evenFeedReelViewer()
                val patched = context.mutableClassDefBy(resizer.definingClass).methods.single { it.name == resizer.name &&
                    it.parameterTypes.map(CharSequence::toString) == resizer.parameterTypes.map(CharSequence::toString) }.body()

                assertEquals("$name: the distance isn't read right before the ask", Opcode.MOVE_RESULT, patched[read].opcode)
                val ask = patched[read + 1]
                assertEquals("$name: the distance isn't handed to the extension", FEED_REEL_VIEWER_HOOK, ask.called()?.let(::described))
                ask as FiveRegisterInstruction
                assertEquals("$name: the extension gets the view, the distance and the video's height",
                    listOf(view, y, height), listOf(ask.registerC, ask.registerD, ask.registerE).take(ask.registerCount))
                assertEquals("$name: the extension's distance isn't kept", Opcode.MOVE_RESULT, patched[read + 2].opcode)
                assertEquals("$name: the distance register", y, (patched[read + 2] as OneRegisterInstruction).registerA)
                assertNoBranchSkips(name, patched, setOf(read + 2, read + 3))
                assertEquals("$name: the rest is Facebook's",
                    original.map { kind(it.opcode) }.filter { it != Opcode.NOP },
                    patched.withIndex().filter { it.index != read + 1 && it.index != read + 2 }.map { kind(it.value.opcode) }.filter { it != Opcode.NOP })
                checked += version
                abis += bundle.name.substringAfter("-$version-").substringBefore(".apkm").substringBefore("-minapi")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the hook`() {
        for (descriptor in listOf(FEED_REEL_SHAPE_HOOK, FEED_VIDEO_FRAME_HOOK, FEED_VIDEO_PREVIEW_HOOK, FEED_VIDEO_WHOLE_HOOK, FEED_REEL_VIEWER_HOOK)) {
            val hook = ExtensionDex.classDef(FEED_REEL_SHAPE).methods.singleOrNull { described(it) == descriptor }
            assertNotNull("the extension has no $descriptor", hook)
            assertTrue("$descriptor isn't public static",
                AccessFlags.STATIC.isSet(hook!!.accessFlags) && AccessFlags.PUBLIC.isSet(hook.accessFlags))
        }
    }

    /** No branch of [patched] lands on an instruction in [hooked], past the extension's ask. */
    private fun assertNoBranchSkips(name: String, patched: List<Instruction>, hooked: Set<Int>) {
        val addresses = patched.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        patched.withIndex().filter { it.value is OffsetInstruction }.forEach { (index, branch) ->
            val to = addresses.indexOf(addresses[index] + (branch as OffsetInstruction).codeOffset)
            assertTrue("$name: the branch at $index skips the hook at $to", to !in hooked)
        }
    }

    /**
     * The labels [size]'s toString prints, in the order of the constructor arguments they come from.
     * The toString reads every field into a register first, then appends each label and the register
     * after it, so a label belongs to the first field register an invoke reads after it. Each field
     * then goes back to the constructor parameter stored in it.
     */
    private fun argumentLabels(size: ClassDef): List<String> {
        val constructor = size.methods.single { it.name == "<init>" }
        val stores = constructor.body().filter { it.opcode == Opcode.IPUT }.associate {
            (((it as ReferenceInstruction).reference as FieldReference).name) to (it as TwoRegisterInstruction).registerA
        }
        // Instance constructor: `this` first, then one register per int.
        val first = constructor.implementation!!.registerCount - 5
        val holding = mutableMapOf<Int, String>()
        val printed = mutableListOf<Pair<String, String>>()
        var label: String? = null
        for (instruction in size.methods.single { it.name == "toString" }.body()) {
            val reference = (instruction as? ReferenceInstruction)?.reference
            if (instruction is FiveRegisterInstruction && label != null) {
                val field = registersRead(instruction).firstNotNullOfOrNull { holding[it] }
                if (field != null) {
                    printed += field to label.substringAfterLast('{').substringAfterLast(' ').removeSuffix("=")
                    label = null
                }
            }
            if (instruction.opcode.setsRegister()) holding.remove((instruction as OneRegisterInstruction).registerA)
            if (instruction.opcode == Opcode.IGET && reference is FieldReference && reference.definingClass == size.type) {
                holding[(instruction as TwoRegisterInstruction).registerA] = reference.name
            }
            if (reference is StringReference) label = reference.string
        }
        return printed.sortedBy { (field, _) -> stores.getValue(field) - first }.map { it.second }
    }

    /** The registers [instruction] reads, as far as this test needs: invoke arguments and the operands of the rest. */
    private fun registersRead(instruction: Instruction): List<Int> = when (instruction) {
        is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
            instruction.registerF, instruction.registerG).take(instruction.registerCount)
        is ThreeRegisterInstruction -> listOf(instruction.registerB, instruction.registerC)
        is TwoRegisterInstruction -> listOf(instruction.registerB)
        else -> emptyList()
    }
}
