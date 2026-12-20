/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.taptoplay

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A held video story's profile picture (#651) on every Facebook build the bundle declares: one story
 * launch built by the ringed picture's component, and one tap that checks for the "unknown" surface,
 * compares the picture's ring with the ring enum's STORIES_RING_SEEN on its way to the component's
 * action, and opens the stories with the profile's id. Then the hook, run on those classes: the
 * extension's answer goes into the ring register right before that compare, and the stories' open
 * label tells the extension whose stories open, with every branch still landing where it did and
 * the rest of the method as it was. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class StoryPicturePromptFixtureTest {
    private fun kind(instruction: Instruction): Opcode = when (instruction.opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> instruction.opcode
    }

    private fun signature(instruction: Instruction): String {
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        return "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}"
    }

    private fun arguments(instruction: Instruction): List<Int> = (instruction as FiveRegisterInstruction).let {
        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
    }

    @Test
    fun `each declared build's picture tap asks the extension which ring it goes by`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (fixture in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = fixture.name
                val components = FixtureDex.classesHolding(fixture, STORY_RING_SURFACE)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val launches = components.flatMap(::storyPictureLaunches)
                assertEquals("$name: story launches built by a picture holding \"$STORY_RING_SURFACE\"", 1, launches.size)
                val launch = launches.single()

                val tapMethods = FixtureDex.methodsWhere(
                    fixture,
                    { dex -> dex.stringSection.any { it == UNKNOWN_SURFACE } && dex.typeSection.any { it == launch.definingClass } },
                ) { pictureTaps(it, launch).isNotEmpty() }
                assertEquals("$name: picture taps checking for the \"$UNKNOWN_SURFACE\" surface", 1, tapMethods.size)
                val tap = pictureTaps(tapMethods.single(), launch).single()
                val tapType = tap.method.definingClass
                val holders = FixtureDex.classes(fixture, setOf(tapType, tap.ringType))
                val tapClass = holders.getValue(tapType)
                val original = tapClass.methods.single {
                    it.name == tap.method.name && it.parameterTypes.map(CharSequence::toString) ==
                        tap.method.parameterTypes.map(CharSequence::toString)
                }.implementation!!.instructions.toList()

                // The compare goes by the ring enum's own STORIES_RING_SEEN, read from the enum's setup.
                val seenRead = (original[tap.seenCompare - 1] as ReferenceInstruction).reference as FieldReference
                val ringEnum = holders.getValue(tap.ringType)
                val setup = ringEnum.methods.single { it.name == "<clinit>" }.implementation!!.instructions.toList()
                val seenName = setup.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "STORIES_RING_SEEN"
                }
                assertTrue("$name: ${tap.ringType} names no STORIES_RING_SEEN", seenName >= 0)
                val stored = setup.drop(seenName).first { it.opcode == Opcode.SPUT_OBJECT }
                assertEquals("$name: the compare's ring", ((stored as ReferenceInstruction).reference as FieldReference).name,
                    seenRead.name)
                // A seen ring lands on the component's action; the surface check's false branch opens the stories.
                val action = (original[tap.prompt] as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the prompt's action", listOf(launch.definingClass, "Lkotlin/jvm/functions/Function0;"),
                    listOf(action.definingClass, action.type))
                val launchAt = (tap.open until original.size).first {
                    val call = (original[it] as? ReferenceInstruction)?.reference as? MethodReference
                    original[it].opcode == Opcode.INVOKE_STATIC && call?.name == launch.name && call.definingClass == launch.definingClass
                }
                assertEquals("$name: the profile is the launch's second argument", tap.owner, arguments(original[launchAt])[1])
                val landings = branchesOf(original)
                val toOpen = landings.filter { it.second == tap.open }.map { it.first }
                assertTrue("$name: only ${toOpen.size} ways into the stories", toOpen.size >= 2)

                // The native profile header launches by bucket id without ever asking the ring enum.
                val header = FixtureDex.classesHolding(fixture, "profile_native_header_picture").single()
                val nativeTap = FixtureDex.methodsWhere(fixture, { dex -> dex.typeSection.any { it == header.type } }) { method ->
                    if (method.name != "invoke") return@methodsWhere false
                    val code = method.implementation?.instructions?.toList() ?: return@methodsWhere false
                    code.indices.any { at ->
                        val field = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
                        field?.definingClass == header.type && field.type == "Lkotlin/jvm/functions/Function1;" &&
                            code.getOrNull(at + 5)?.opcode == Opcode.IGET_BOOLEAN &&
                            code.getOrNull(at + 6)?.opcode == Opcode.IF_NEZ
                    }
                }.single()
                val nativeClass = FixtureDex.classes(fixture, setOf(nativeTap.definingClass)).getValue(nativeTap.definingClass)
                val controller = FixtureDex.classesHolding(fixture, "timeline_story_bucket_id_is_null").single()
                val timeline = controller.methods.filter { holdsString(it, "TimelineStoriesController") }
                val click = timeline.single { !holdsString(it, "load_ui") }
                val preload = timeline.single { it != click }
                val listener = FixtureDex.classesHolding(fixture, "BloksFoaExtensionsGestureListener").single()
                val single = listener.methods.single { it.name == "onSingleTapUp" }
                val dispatch = single.implementation!!.instructions.mapNotNull {
                    (it as? ReferenceInstruction)?.reference as? MethodReference
                }.single { it.definingClass == listener.type && it.parameterTypes.size == 2 }
                val context = PatchContexts.of(
                    components + tapClass + header + nativeClass + controller + listener + ExtensionDex.classDef(STORY_PICTURE_PROMPT),
                )
                hookStoryPicturePrompt()

                // A Bloks Page can skip both picture components. Only a click can show the menu.
                val methods = context.mutableClassDefBy(controller.type).methods
                val code = methods.single { it.name == click.name }.implementation!!.instructions.toList()
                assertEquals("$name: timeline launch guard", Opcode.INVOKE_STATIC_RANGE, code.first().opcode)
                assertEquals(
                    "$STORY_PICTURE_PROMPT->beforeTimelineLaunch(Ljava/lang/String;Ljava/lang/String;)Z",
                    signature(code.first()),
                )
                val args = code.first() as RegisterRangeInstruction
                assertEquals(2, args.registerCount)
                assertEquals(click.implementation!!.registerCount - 3, args.startRegister)
                assertEquals(Opcode.MOVE_RESULT, code[1].opcode)
                assertEquals(Opcode.IF_EQZ, code[2].opcode)
                assertEquals((code[1] as OneRegisterInstruction).registerA, (code[2] as OneRegisterInstruction).registerA)
                assertEquals(4, (code[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals(Opcode.RETURN_VOID, code[3].opcode)
                assertEquals(click.implementation!!.instructions.map(::kind), code.drop(4).map(::kind))
                assertEquals(preload.implementation!!.instructions.map(::kind),
                    methods.single { it.name == preload.name }.implementation!!.instructions.map(::kind))

                // Only read actions when the timeline asks, never in the global tap callback.
                val gestures = context.mutableClassDefBy(listener.type).methods
                val shortTap = gestures.single { it.name == dispatch.name }.implementation!!
                val clicks = shortTap.instructions.toList()
                val finished = "$STORY_PICTURE_PROMPT->tapFinished()V"
                assertEquals(finished, signature(clicks.first()))
                assertEquals("$STORY_PICTURE_PROMPT->tapEnabled()Z", signature(clicks[1]))
                assertEquals(Opcode.MOVE_RESULT, clicks[2].opcode)
                assertEquals(Opcode.IF_EQZ, clicks[3].opcode)
                val start = (clicks[3] as BuilderOffsetInstruction).target.location.index
                assertEquals(5, start)
                val longPress = gestures.single { it.name == "onLongPress" }.implementation!!.instructions.toList()
                val getter = longPress.indexOfFirst { it.opcode == Opcode.INVOKE_VIRTUAL }
                // Facebook uses this same lookup for its own short-tap actions.
                fun keys(list: List<Instruction>) = list.indices.filter {
                    list[it].opcode == Opcode.INVOKE_VIRTUAL && signature(list[it]) == signature(longPress[getter])
                }.map { (list[it - 1] as NarrowLiteralInstruction).narrowLiteral }
                val stockTaps = listener.methods.single { it.name == dispatch.name }.implementation!!.instructions.toList()
                assertEquals("unrelated taps gained an action lookup", keys(stockTaps), keys(clicks))
                assertFalse("unrelated taps read long press actions", keys(clicks).any { it == 35 || it == 61 })
                val menu = context.mutableClassDefBy(STORY_PICTURE_PROMPT).methods.single { it.name == "menuAction" }
                    .implementation!!
                val lookup = menu.instructions.toList()
                assertEquals(Opcode.CHECK_CAST, lookup[0].opcode)
                assertEquals(signature(longPress[getter]), signature(lookup[1]))
                assertEquals(listOf(menu.registerCount - 2, menu.registerCount - 1), arguments(lookup[1]))
                assertEquals(Opcode.MOVE_RESULT_OBJECT, lookup[2].opcode)
                assertEquals(Opcode.RETURN_OBJECT, lookup[3].opcode)
                assertEquals("$STORY_PICTURE_PROMPT->tapped(Landroid/view/GestureDetector\$OnGestureListener;Landroid/view/MotionEvent;)V",
                    signature(clicks[4]))
                assertEquals(listOf(shortTap.registerCount - 1, shortTap.registerCount - 2), arguments(clicks[4]))
                val returns = clicks.indices.filter { clicks[it].opcode == Opcode.RETURN }
                assertTrue(returns.isNotEmpty())
                for (at in returns) assertEquals(finished, signature(clicks[at - 1]))
                assertTrue("a jump bypassed cleanup", branchesOf(clicks).none { it.second in returns })

                val handle = clicks.size - 3
                assertEquals(Opcode.MOVE_EXCEPTION, clicks[handle].opcode)
                assertEquals(finished, signature(clicks[handle + 1]))
                assertEquals(Opcode.THROW, clicks.last().opcode)
                val handler = shortTap.tryBlocks.single().exceptionHandlers.single()
                assertEquals(null, handler.exceptionType)
                assertEquals(clicks.take(handle).sumOf { it.codeUnits }, handler.handlerCodeAddress)
                assertEquals(clicks.take(4).sumOf { it.codeUnits }, shortTap.tryBlocks.single().startCodeAddress)

                val nativeCode = context.mutableClassDefBy(nativeClass.type).methods.single {
                    it.name == nativeTap.name && it.parameterTypes.map(CharSequence::toString) ==
                        nativeTap.parameterTypes.map(CharSequence::toString)
                }.implementation!!.instructions.toList()
                val nativeAsk = nativeCode.indexOfFirst {
                    it.opcode == Opcode.INVOKE_STATIC && signature(it) == "$STORY_PICTURE_PROMPT->headerPrompt(Ljava/lang/String;)Z"
                }
                assertTrue("$name: the native header still opens the held story directly", nativeAsk > 3)
                val bucket = nativeCode[nativeAsk - 1] as TwoRegisterInstruction
                assertEquals(Opcode.IGET_OBJECT, bucket.opcode)
                assertEquals(listOf(bucket.registerA), arguments(nativeCode[nativeAsk]))
                assertEquals(Opcode.MOVE_RESULT, nativeCode[nativeAsk + 1].opcode)
                val branch = nativeCode[nativeAsk + 2] as BuilderOffsetInstruction
                assertEquals(Opcode.IF_NEZ, branch.opcode)
                assertEquals((nativeCode[nativeAsk + 1] as OneRegisterInstruction).registerA,
                    (branch as OneRegisterInstruction).registerA)
                val seenBranch = nativeCode[nativeAsk - 3] as BuilderOffsetInstruction
                assertEquals(Opcode.IF_NEZ, seenBranch.opcode)
                assertEquals("$name: the held story must reach the same action as a seen story",
                    seenBranch.target.location.index, branch.target.location.index)
                val originalBucket = nativeCode[nativeAsk + 3] as TwoRegisterInstruction
                assertEquals(bucket.registerA, originalBucket.registerA)
                assertEquals(bucket.registerB, originalBucket.registerB)
                assertEquals((bucket as ReferenceInstruction).reference, (originalBucket as ReferenceInstruction).reference)


                val patchedCode = context.mutableClassDefBy(tapType).methods.single {
                    it.name == tap.method.name && it.parameterTypes.map(CharSequence::toString) ==
                        tap.method.parameterTypes.map(CharSequence::toString)
                }.implementation!!.instructions.toList()
                val at = tap.seenCompare
                val ask = patchedCode[at]
                assertEquals("$name: the ring hook's opcode", Opcode.INVOKE_STATIC, ask.opcode)
                assertEquals("$name: the ring hook's target", PICTURE_RING, signature(ask))
                assertEquals("$name: the ring hook's arguments", listOf(tap.owner, tap.ring, tap.seen), arguments(ask))
                assertEquals("$name: the answer", listOf(Opcode.MOVE_RESULT_OBJECT, tap.ring),
                    listOf(patchedCode[at + 1].opcode, (patchedCode[at + 1] as OneRegisterInstruction).registerA))
                assertEquals("$name: the answer's cast", listOf(Opcode.CHECK_CAST, tap.ring, tap.ringType),
                    listOf(patchedCode[at + 2].opcode, (patchedCode[at + 2] as OneRegisterInstruction).registerA,
                        ((patchedCode[at + 2] as ReferenceInstruction).reference as TypeReference).type))
                val compare = patchedCode[at + 3]
                assertEquals("$name: the compare follows", Opcode.IF_EQ, compare.opcode)
                assertEquals("$name: the compare's registers",
                    (original[at] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) },
                    (compare as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: a seen ring still reaches the action", tap.prompt + 3,
                    (compare as BuilderOffsetInstruction).target.location.index)

                // The stories' open label: three in from the ring hook, then the extension hears whose they are.
                val open = tap.open + 3
                val told = patchedCode[open]
                assertEquals("$name: the open hook's opcode", Opcode.INVOKE_STATIC, told.opcode)
                assertEquals("$name: the open hook's target", PICTURE_OPENED, signature(told))
                assertEquals("$name: the open hook's argument", listOf(tap.owner), arguments(told))
                assertEquals("$name: the stories still open after it", original[tap.open].opcode, patchedCode[open + 1].opcode)

                // Every branch lands where it did, the ways into the stories on the open hook.
                fun moved(index: Int) = when {
                    index < at -> index
                    index <= tap.open -> index + 3
                    else -> index + 4
                }
                val patchedLandings = patchedCode.withIndex().filter { it.value is BuilderOffsetInstruction }
                    .associate { (index, branch) -> index to (branch as BuilderOffsetInstruction).target.location.index }
                for ((from, to) in landings) {
                    if (original[from].opcode == Opcode.PACKED_SWITCH || original[from].opcode == Opcode.SPARSE_SWITCH) continue
                    val landed = if (to == tap.open) open else moved(to)
                    assertEquals("$name: the branch at $from", landed, patchedLandings[moved(from)])
                }
                val added = setOf(at, at + 1, at + 2, open)
                val stock = original.filter { it.opcode != Opcode.NOP }.map(::kind)
                val kept = patchedCode.filterIndexed { index, _ -> index !in added }.filter { it.opcode != Opcode.NOP }.map(::kind)
                assertEquals("$name: the rest of the method", stock, kept)
                checked += version
            }
        }
        assertEquals("builds checked", versions, checked)
    }
}
