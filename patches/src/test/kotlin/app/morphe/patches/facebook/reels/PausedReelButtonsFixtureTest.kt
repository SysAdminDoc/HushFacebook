/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.search.branchTarget
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The buttons over a paused reel (#665) on every Facebook build the bundle declares: the skip builder's
 * first flag handed to the extension at its entry, and each gray circle's setColor swapped for the
 * extension's, or the circle handed to it after the static that colors it. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class PausedReelButtonsFixtureTest {
    private fun Method.code() = implementation!!.instructions.toList()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun same(a: Method, b: Method) =
        a.name == b.name && a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    private fun abiOf(name: String, version: String) = name.substringAfter("-$version-").substringBefore(".apkm").substringBefore("-minapi")

    /** The video controls' classes in [bundle], and the classes of the statics they call. */
    private fun controlsAndCallees(bundle: java.io.File): Pair<List<ClassDef>, List<ClassDef>> {
        val controls = FixtureDex.classesHolding(bundle, SPEAKER_CONTROLS)
            .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        val calleeTypes = controls.flatMap { it.methods }.flatMap { m -> m.implementation?.instructions?.toList().orEmpty() }
            .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
            .mapNotNull { it.called()?.definingClass }.filterNot { it.startsWith(EXTENSION_PACKAGE) }.toSet() - controls.map { it.type }.toSet()
        return controls to FixtureDex.classes(bundle, calleeTypes).values.toList()
    }

    @Test
    fun `each declared build's skip builder hands the extension its first flag at entry`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val (controls, _) = controlsAndCallees(bundle)
                val holders = controls.flatMap { owner -> methodsHolding(owner, REWIND_KEY).map { owner to it } }
                val found = holders.filter { (_, method) -> skipButtonFlag(method) != null }
                assertEquals("$name: skip builders", 1, found.size)
                // Negative control: the transition list (an instance method) loads the key too, and isn't picked.
                assertTrue("$name: no other holder of the key to check the matcher against",
                    holders.any { (_, other) -> !same(other, found.single().second) && skipButtonFlag(other) == null })
                val (owner, method) = found.single()
                val original = method.code()
                val flag = skipButtonFlag(method)!!
                // The flag is a parameter: the builder writes no register at or above it before the check.
                val check = original.indexOfFirst { it.opcode == Opcode.IF_EQZ && (it as OneRegisterInstruction).registerA == flag }
                assertTrue("$name: the flag is never checked", check >= 0)
                val target = branchTarget(original, check)!!
                assertEquals("$name: the flag's false doesn't skip to a null", Opcode.CONST_4, original[target].opcode)
                assertEquals("$name: the flag's false doesn't return", Opcode.RETURN_OBJECT, original[target + 1].opcode)
                // And the builder's other flags share that null: the forward flag, last, isn't the one picked.
                val parameters = method.parameterTypes.map(CharSequence::toString)
                assertEquals("$name: the builder's flags", listOf("I", "Z", "Z", "Z"), parameters.takeLast(4))
                val last = method.implementation!!.registerCount - 1
                assertTrue("$name: the forward flag was picked", flag != last)

                val context = PatchContexts.of(controls)
                hideSkipButtons()
                val patched = context.mutableClassDefBy(owner.type).methods.single { same(it, method) }.code()
                assertEquals("$name: two instructions added", original.size + 2, patched.size)
                val call = patched[0] as RegisterRangeInstruction
                assertEquals("$name: the extension is asked", VIDEO_SKIP_BUTTONS, (patched[0] as Instruction).called().toString())
                assertEquals("$name: the hook passes one register", 1, call.registerCount)
                assertEquals("$name: the hook reads the flag", flag, call.startRegister)
                assertEquals("$name: the answer goes back in the flag", Opcode.MOVE_RESULT, patched[1].opcode)
                assertEquals("$name: the answer goes back in the flag", flag, (patched[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the check still skips to the null", target + 2, branchTarget(patched, check + 2))
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode }, patched.drop(2).map { it.opcode })
                checked += version
                abis += abiOf(name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /** Builds whose circle builder leaves the color to a shared static: 591 arm64 `LX/09nG;->A00`, through `LX/04pP;->A16`. */
    private val coloredElsewhereBuilds = setOf("591.1.0.61.56")

    @Test
    fun `each declared build's gray circles take their color from the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val (controls, callees) = controlsAndCallees(bundle)
                val setterTypes = (controls + callees).flatMap { it.methods }.flatMap { it.implementation?.instructions?.toList().orEmpty() }
                    .mapNotNull { it.called() }.filter { it.returnType == "V" && it.parameterTypes.firstOrNull()?.toString() == "Landroid/graphics/drawable/GradientDrawable;" }
                    .map { it.definingClass }.toSet()
                val setters = FixtureDex.classes(bundle, setterTypes)
                val context = PatchContexts.of((controls + callees + setters.values).distinctBy { it.type })
                val circles = buttonCircles()
                assertTrue("$name: no circle found", circles.isNotEmpty())
                val originals = circles.associate { (type, method) -> (type + method.name) to method.code() }
                hideButtonCircles()
                var swapped = 0
                for ((type, method) in circles) {
                    val original = originals.getValue(type + method.name)
                    val whole = context.mutableClassDefBy(type).methods.single { same(it, method) }.code()
                    val painted = whole.indices.filter { whole[it].called()?.toString() == VIDEO_BUTTON_CIRCLE_PAINTED }
                    for (at in painted) {
                        val colored = whole[at - 1]
                        assertEquals("$name: the circle just colored", registers(colored).first(), registers(whole[at]).single())
                        val setter = setters.getValue(colored.called()!!.definingClass).methods.single {
                            it.name == colored.called()!!.name && it.parameterTypes.map(CharSequence::toString) == colored.called()!!.parameterTypes.map(CharSequence::toString)
                        }
                        assertTrue("$name: ${setter.name} sets the color", setter.code().any { it.called()?.name == "setColor" })
                        assertTrue("$name: an oval follows", whole.subList(at + 1, minOf(at + 4, whole.size)).any { it.called()?.name == "setShape" })
                        swapped++
                    }
                    assertEquals("$name: circles colored by a shared static", version in coloredElsewhereBuilds, painted.isNotEmpty())
                    val patched = whole.filterIndexed { at, _ -> at !in painted }
                    assertEquals("$name: $type->${method.name} changed length", original.size, patched.size)
                    for (at in original.indices) {
                        val before = original[at]
                        val after = patched[at]
                        if (before.called()?.name == "setColor" && after.called()?.toString() == VIDEO_BUTTON_CIRCLE) {
                            assertEquals("$name: the circle's own registers", registers(before), registers(after))
                            swapped++
                        } else {
                            assertEquals("$name: $type->${method.name} at $at isn't Facebook's", before.opcode, after.opcode)
                        }
                    }
                    // Every setColor left is on something other than a circle: no setShape follows it.
                    assertTrue("$name: a circle kept Facebook's setColor", circleColorCalls(
                        context.mutableClassDefBy(type).methods.single { same(it, method) },
                    ).isEmpty())
                }
                // Two circles per render: one each side of 588's builder call (memoized under two keys) or 589's inline pair.
                assertTrue("$name: no circle swapped", swapped >= 1)
                checked += version
                abis += abiOf(name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /** An opcode with a widened goto read as the plain one (an insert can push a branch past its reach). */
    private fun kind(instruction: Instruction) = when (instruction.opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> instruction.opcode
    }

    @Test
    fun `each declared build's controls hand the speaker's style to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val controls = FixtureDex.classesHolding(bundle, SPEAKER_CONTROLS)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val toggles = FixtureDex.classesHolding(bundle, SOUND_TOGGLE_STRING)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val argumentTypes = toggles.flatMap { it.methods }.filter { it.name == "<init>" }
                    .flatMap { it.parameterTypes.map(CharSequence::toString) }.filter { it.startsWith("LX/") }.toSet() -
                    (controls + toggles).map { it.type }.toSet()
                val arguments = FixtureDex.classes(bundle, argumentTypes).values.toList()
                val styles = arguments.filter(::isToggleStyle)
                assertEquals("$name: the toggle's style enums", 1, styles.size)
                val style = styles.single().type
                // Negative control: the toggle's size is an enum on the same constructor, and isn't a style.
                assertTrue("$name: no other enum on the toggle's constructor to check the matcher against",
                    arguments.any { it.superclass == "Ljava/lang/Enum;" && !isToggleStyle(it) })

                val context = PatchContexts.of((controls + toggles + arguments).distinctBy { it.type })
                val chips = speakerChips()
                assertEquals("$name: the controls' methods building the toggle with a style", 1, chips.size)
                val (owner, method) = chips.single()
                val builds = toggleStyleArguments(method, toggles.map { it.type }.toSet(), setOf(style))
                assertEquals("$name: sound toggles the controls build", 1, builds.size)
                val build = builds.single()
                assertEquals("$name: the style's type", style, build.type)
                val original = method.code().filter { it.opcode != Opcode.NOP }
                val call = method.code().take(build.call).count { it.opcode != Opcode.NOP }
                // The style register is loaded from the style enum on both ways in (the dark chip or the bare icon).
                val loads = original.filter {
                    it.opcode == Opcode.SGET_OBJECT && (it as OneRegisterInstruction).registerA == build.register &&
                        ((it as ReferenceInstruction).reference as FieldReference).type == style
                }
                assertEquals("$name: the style register's loads of the style", 2, loads.size)

                hideSpeakerChip()
                val patched = context.mutableClassDefBy(owner).methods.single { same(it, method) }.code()
                    .filter { it.opcode != Opcode.NOP }
                assertEquals("$name: three instructions added", original.size + 3, patched.size)
                val ask = patched[call]
                assertEquals("$name: the extension is asked", VIDEO_SPEAKER_STYLE, ask.called().toString())
                assertEquals("$name: the extension is handed the style", listOf(build.register), registers(ask))
                assertEquals("$name: the answer isn't moved back", Opcode.MOVE_RESULT_OBJECT, patched[call + 1].opcode)
                assertEquals("$name: the answer goes back in the style's register", build.register,
                    (patched[call + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the answer isn't cast back", Opcode.CHECK_CAST, patched[call + 2].opcode)
                assertEquals("$name: the cast isn't on the style's register", build.register,
                    (patched[call + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the cast isn't to the style", style,
                    ((patched[call + 2] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the constructor doesn't follow", original[call].called().toString(), patched[call + 3].called().toString())
                assertEquals("$name: the constructor's registers changed", registers(original[call]), registers(patched[call + 3]))
                assertEquals("$name: the rest isn't Facebook's", original.map(::kind),
                    (patched.take(call) + patched.drop(call + 3)).map(::kind))
                checked += version
                abis += abiOf(name, version)
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    private fun registers(instruction: Instruction): List<Int> = when (instruction) {
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
            instruction.registerF, instruction.registerG).take(instruction.registerCount)
        else -> emptyList()
    }
}
