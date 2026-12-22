/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.progressbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.media.resume.VIDEO_PLAYER_PARAMS
import app.morphe.patches.facebook.misc.extension.liveAcrossInjection
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keep the progress bar's Reels hooks on every Facebook build the bundle declares: the scrubber's
 * bar info builder asking the extension whether a reel has a bar at all (issue #73), its
 * minimum length check answering yes while kept, so a short reel gets a bar, on the scrubber and on
 * the Reels tab's subclass overriding it (issue #73), its progress update
 * having Facebook's own time writer refresh the time label once the update has moved the bar (never
 * before its position checks, issue #120) after running the passive look where the scrubber's look no
 * longer matches the switch (issue #73), the wait before its next update cut to a frame, the
 * short reel check answering no so the bar isn't faded out, the look selector reporting each look
 * and letting a look that shows the bar take the place of a parked hide (issue #73),
 * and the Reels footer's seek bar status starting and staying VISIBLE, so a playing reel's caption
 * sits above the bar (issue #73), and the Reels registry's hand-over telling the extension which reel
 * the scrubber holds and which is on screen, then whether the light mount ran, with the mount
 * reporting itself and the look selector asking the extension for each look first (issues #90 and
 * #120), and the extension able to run the scrubber's progress update again (#120). Each hook asks the extension, a no lands on Facebook's code, and nothing of Facebook's code
 * moves. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class KeepProgressBarReelsFixtureTest {
    private companion object {
        const val GET_MAX = "Landroid/widget/ProgressBar;->getMax()I"
    }

    /** Whether a build's scrubber registry reads a hide flag first; 589's (`LX/09YJ;->A03`) has none. */
    private val hidesFlag = mapOf("589.0.0.103.55" to false, "591.1.0.61.56" to false)

    /** Builds whose scrubber render puts a number in the registry's register before the read. 590's did (`LX/06sD;->render`), and neither declared build does. */
    private val registryRereads = emptySet<String>()

    /** Whether a build's look selector returns on a null look; 589's goes on to the scrubber's own inlined tail. */
    private val nullLookReturns = mapOf("589.0.0.103.55" to false, "591.1.0.61.56" to false)

    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    /** [instruction]'s opcode, with a goto an insert pushed out of reach (589 `LX/09Yr;->A03`) read as the goto it was. */
    private fun kind(instruction: Instruction): Opcode =
        if (instruction.opcode == Opcode.GOTO_16 || instruction.opcode == Opcode.GOTO_32) Opcode.GOTO else instruction.opcode

    private fun Method.sameAs(other: Method) = name == other.name && returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private class Scrubber(
        val looks: ScrubberLooks,
        val scrubber: ClassDef,
        val progress: ProgressUpdate,
        val tables: (MethodReference) -> Method?,
    ) {
        /** The class with the length checks: the scrubber, or on 585's Android 9 build the base it extends. */
        val checksOn: ClassDef = lengthCheckOwner(scrubber, progress.base, tables)
        val lengthChecks: LengthChecks? = scrubberLengthChecks(checksOn, tables)
    }

    private fun scrubber(bundle: File): Scrubber {
        val holders = FixtureDex.classesHolding(bundle, SCRUBBER_PASSIVE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val looks = vddScrubber(holders, FixtureDex.classesHolding(bundle, SCRUBBER_ACTIVE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        val scrubber = holders.single { it.type == looks.type }
        val progress = progressUpdate(
            FixtureDex.classesHolding(bundle, SCRUBBER_UPDATE).filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        // Up to 583 the update is on the base the scrubber extends, on 584 on the scrubber itself.
        assertEquals("${bundle.name}: the progress update isn't on the class holding the views", scrubberBase(looks), progress.base.type)
        assertTrue("${bundle.name}: ${progress.base.type} isn't the scrubber or its base", progress.base.type in listOfNotNull(scrubber.type, scrubber.superclass))
        // 588 asks a string table for the length checks' surface name.
        val tables = FixtureDex.classesHolding(bundle, LENGTH_CHECK_SURFACE).associateBy { it.type }
        return Scrubber(looks, scrubber, progress) { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
    }

    private fun Instruction.calls(method: Method): Boolean {
        val called = (this as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return called.definingClass == method.definingClass && called.name == method.name && called.returnType == method.returnType &&
            called.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    /** The registry's method, and the class it's on: up to 585 the hand-over's own, on 585's Android 9 build a caller's. */
    private data class Registry(val returns: RegistryReturns, val owner: ClassDef)

    private fun registry(bundle: File, handOver: ReelHandOver): Registry {
        val callers = mutableListOf<ClassDef>()
        val returns = registryReturns(handOver) {
            FixtureDex.forEach(bundle) { dex ->
                if (dex.stringSection.none { it == handOver.method.definingClass }) return@forEach
                for (classDef in dex.classes) {
                    if (classDef.methods.any { method -> method.implementation?.instructions?.any { it.calls(handOver.method) } == true }) {
                        callers += ImmutableClassDef.of(classDef)
                    }
                }
            }
            callers
        }
        val type = returns.method.definingClass
        val owner = callers.firstOrNull { it.type == type } ?: FixtureDex.classes(bundle, setOf(type)).getValue(type)
        return Registry(returns, owner)
    }

    @Test
    fun `each declared build gives a short reel a bar while kept`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val scrubber = found.checksOn
        val check = found.lengthChecks?.minimum
        if (check == null) {
            // 584 has none of its own: the bar info builder works it out, and its hook answers it there.
            assertNotNull("$name: ${scrubber.type} has no length check, and its bar info builder doesn't work one out",
                barInfo(found.progress.base, null).scrubbable)
            return@bundles
        }
        val where = "$name: ${scrubber.type}->${check.name}"
        assertTrue("$where doesn't name \"$LENGTH_CHECK_SURFACE\"", namesString(check, LENGTH_CHECK_SURFACE, found.tables))
        // The hook borrows v0: this, the length and the boolean are the parameter registers.
        assertTrue("$where has no local register for the hook", check.implementation!!.registerCount - 3 >= 1)

        val context = PatchContexts.of(listOf(scrubber))
        val method = context.mutableClassDefBy(scrubber.type).methods.single { it.sameAs(check) }
        val original = method.code()
        method.longEnoughWhileKept()
        val patched = method.code()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: the extension is asked first", BARS_EVERY_REEL, patched[0].reference())
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: a yes answers true", 1, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: and returns it", Opcode.RETURN, patched[4].opcode)
        assertEquals("$where: from the same register", register, (patched[4] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 5), ControlFlow.of(method).normal[2].toSet())
    }

    @Test
    fun `each declared build hooks the length checks a scrubber subclass overrides`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val scrubber = found.checksOn
        // 584 inlined the Reels tab's checks into the bar info builder, which the bar info test covers.
        val lengthChecks = found.lengthChecks ?: return@bundles
        val minimum = lengthChecks.minimum
        val checks = listOf(minimum, lengthChecks.short)
        val superclasses = mutableMapOf<String, String?>()
        val holders = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                superclasses[classDef.type] = classDef.superclass
                if (classDef.type != scrubber.type && classDef.methods.any { method -> checks.any { method.sameAs(it) } }) {
                    holders += ImmutableClassDef.of(classDef)
                }
            }
        }
        val overrides = lengthCheckOverrides(holders, scrubber.type, checks) { superclasses[it] }
        // #73: 582's Reels tab scrubber overrides both checks with a minute's minimum, so a reel under it had no
        // passive look, and the bar showed on every other such reel.
        assertEquals("$name: the checks a class below ${scrubber.type} overrides", checks.map { it.name }.toSet(),
            overrides.map { it.second.name }.toSet())
        val context = PatchContexts.of(holders.filter { holder -> overrides.any { it.first == holder.type } })
        for ((type, check) in overrides) {
            val where = "$name: $type->${check.name}"
            val method = context.mutableClassDefBy(type).methods.single { it.sameAs(check) }
            val original = method.code()
            val longEnough = check.sameAs(minimum)
            if (longEnough) method.longEnoughWhileKept() else method.notShortWhileKept()
            val patched = method.code()
            assertEquals("$where: the extension is asked first", if (longEnough) BARS_EVERY_REEL else NO_FADED_BAR,
                patched[0].reference())
            val register = (patched[1] as OneRegisterInstruction).registerA
            assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
            assertEquals("$where: a yes answers ${if (longEnough) 1 else 0}", if (longEnough) 1 else 0,
                (patched[3] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
            assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 5), ControlFlow.of(method).normal[2].toSet())
        }
    }

    @Test
    fun `each declared build asks the extension whether a reel has a bar at all`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val base = found.progress.base
        val info = barInfo(base, found.lengthChecks?.minimum)
        val where = "$name: ${base.type}->${info.builder.name}"
        val code = info.builder.code()
        val init = code[info.call] as RegisterRangeInstruction
        val parameters = ((code[info.call] as ReferenceInstruction).reference as MethodReference).parameterTypes.map(CharSequence::toString)
        assertEquals("$where: the bar info's constructor", "${info.builder.returnType}-><init>", code[info.call].reference()!!.substringBefore("("))
        assertEquals("$where: what the bar info takes", BAR_INFO_PARAMETERS, parameters.sorted())
        val start = init.startRegister
        val booleans = parameters.indices.filter { parameters[it] == "Z" }.map { start + 1 + it }
        assertEquals("$where: the has-a-bar flag is the first boolean", booleans[0], info.flag)
        assertEquals("$where: the length is the int", start + 1 + parameters.indexOf("I"), info.length)
        val inline = info.scrubbable != null
        if (inline) {
            assertEquals("$where: the checks' answers are the other booleans", booleans.drop(1), listOf(info.scrubbable, info.faded))
            // The Reels tab's own minimum came along, behind a check for its scrubber class.
            val tested = code.filter { it.opcode == Opcode.INSTANCE_OF }.mapNotNull { it.reference() }.toSet()
            val superclasses = mutableMapOf<String, String?>()
            FixtureDex.forEach(bundle) { dex -> dex.classes.forEach { superclasses[it.type] = it.superclass } }
            fun below(type: String?): Boolean = type != null && (type == found.scrubber.type || below(superclasses[type]))
            assertTrue("$where: no check for a class extending ${found.scrubber.type}",
                tested.any { it != found.scrubber.type && below(it) })
        } else {
            assertEquals("$where: no inline answers without inline checks", null, info.faded)
        }
        // #73: the constructor's first flag is the one the scrubber reads before choosing a look, and a no is the
        // invisible look, so the bar never showed on such a reel.
        val selector = lookSelector(base, found.looks)
        val infoClass = FixtureDex.classes(bundle, setOf(info.builder.returnType))[info.builder.returnType]
            ?: error("$where: the bar info's class ${info.builder.returnType} isn't in the APK")
        val constructor = infoClass.methods.single {
            it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == parameters
        }
        // The parameters take the last registers, one each, after this.
        val hasField = constructor.code().first {
            it.opcode == Opcode.IPUT_BOOLEAN &&
                (it as TwoRegisterInstruction).registerA == constructor.implementation!!.registerCount - parameters.size + parameters.indexOf("Z")
        }.reference()
        assertTrue("$where: nothing on the base reads the info's first flag and then picks a look",
            base.methods.any { method ->
                val calls = method.implementation?.instructions?.toList().orEmpty()
                calls.any { it.opcode == Opcode.IGET_BOOLEAN && it.reference() == hasField } &&
                    calls.any { it.reference()?.contains("->${selector.name}(Ljava/lang/Integer;)V") == true }
            })

        val context = PatchContexts.of(listOf(base))
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(info.builder) }
        val original = method.code()
        method.hasBarWhileKept(info)
        val patched = method.code()
        val gained = if (inline) 9 else 2
        assertEquals("$where gains $gained instructions", original.size + gained, patched.size)
        assertEquals("$where: Facebook's code up to the constructor stays", original.take(info.call).map { it.opcode },
            patched.take(info.call).map { it.opcode })
        // 591 moves the constructor's values into its registers after making the info.
        val moves = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16)
        assertEquals("$where: the info is still made right before", Opcode.NEW_INSTANCE,
            patched.take(info.call).last { it.opcode !in moves }.opcode)
        assertEquals("$where: the extension is asked", HAS_BAR, patched[info.call].reference())
        val ask = patched[info.call] as FiveRegisterInstruction
        assertEquals("$where: with the has-a-bar flag and the length", listOf(2, info.flag, info.length),
            listOf(ask.registerCount, ask.registerC, ask.registerD))
        assertEquals("$where: its answer replaces the flag", Opcode.MOVE_RESULT, patched[info.call + 1].opcode)
        assertEquals("$where: in its own register", info.flag, (patched[info.call + 1] as OneRegisterInstruction).registerA)
        if (inline) {
            val at = info.call + 2
            assertEquals("$where: then the minimum is asked", BARS_EVERY_REEL, patched[at].reference())
            val v = (patched[at + 1] as OneRegisterInstruction).registerA
            assertTrue("$where: the hook borrows v$v, which isn't free",
                v < method.localRegisterCount() && v !in RegisterLiveness.of(info.builder).liveInto(info.call))
            assertEquals("$where: a yes makes the reel scrubbable", listOf(Opcode.OR_INT, info.scrubbable, info.scrubbable, v),
                (patched[at + 2] as ThreeRegisterInstruction).let { listOf(it.opcode, it.registerA, it.registerB, it.registerC) })
            assertEquals("$where: then the faded look is asked", NO_FADED_BAR, patched[at + 3].reference())
            assertEquals("$where: into the same local", v, (patched[at + 4] as OneRegisterInstruction).registerA)
            assertEquals("$where: its answer turned over", listOf(Opcode.XOR_INT_LIT8, v, v, 1),
                (patched[at + 5] as TwoRegisterInstruction).let { listOf(it.opcode, it.registerA, it.registerB, (it as NarrowLiteralInstruction).narrowLiteral) })
            assertEquals("$where: a yes keeps the reel from fading", listOf(Opcode.AND_INT, info.faded, info.faded, v),
                (patched[at + 6] as ThreeRegisterInstruction).let { listOf(it.opcode, it.registerA, it.registerB, it.registerC) })
        }
        assertEquals("$where: the constructor and the rest stay", original.drop(info.call).map(::kind),
            patched.drop(info.call + gained).map(::kind))
        val flow = ControlFlow.of(method)
        val into = patched.indices.filter { info.call in flow.normal[it] }
        assertEquals("$where: something reaches the hook other than the new-instance", listOf(info.call - 1), into)
        assertTrue("$where: the hook is in a try block", flow.exceptional[info.call].isEmpty())
    }

    @Test
    fun `each declared build has Facebook's writer refresh the shown time once the bar has moved`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val looks = found.looks
        val progress = found.progress
        val base = progress.base
        val where = "$name: ${base.type}->${progress.update.name}"
        assertTrue("$where doesn't trace \"$SCRUBBER_UPDATE\"", progress.update.code().any { it.reference() == SCRUBBER_UPDATE })
        assertTrue("$name: ${base.type}->${progress.writeTime.name} sets no text",
            progress.writeTime.code().any { it.reference() == TEXT_VIEW_SET_TEXT })
        assertTrue("$name: the writer doesn't reach the views holder the time label is in",
            progress.writeTime.code().any { it.reference()?.startsWith(looks.labelField.substringBefore("->")) == true })
        // Issue #120: the writer moves the bar with no check of its own, so it may run only where Facebook's update
        // has found a usable position and length. The update reads the bar's maximum only past both checks, itself
        // or, on 583, through the base's helper that scales the position to the bar (LX/9gJ;->A01).
        assertTrue("$name: the writer no longer moves the bar", progress.writeTime.code().any { it.reference() == SET_PROGRESS })
        // 585's Android 9 build keeps the update a trace around a private method of the base that does
        // the work, run on the base the update takes, so p0 is the same scrubber in both.
        val body = progress.body
        if (!body.sameAs(progress.update)) {
            assertTrue("$name: ${base.type}->${body.name}, the update's body, isn't a private instance method taking nothing",
                AccessFlags.PRIVATE.isSet(body.accessFlags) && !AccessFlags.STATIC.isSet(body.accessFlags) && body.parameterTypes.isEmpty())
            val runs = progress.update.code().filter { it.reference() == "${base.type}->${body.name}()V" }
            assertEquals("$where: runs of its body", 1, runs.size)
            assertEquals("$where: runs its body on the scrubber it takes",
                listOf(Opcode.INVOKE_DIRECT, progress.update.implementation!!.registerCount - 1),
                listOf(runs.single().opcode, (runs.single() as FiveRegisterInstruction).registerC))
        }
        val at = dragCheck(body, progress)
        val inflow = ControlFlow.of(body)
        val update = body.code()
        val scalers = base.methods.filter { method -> method.implementation?.instructions?.any { it.reference() == GET_MAX } == true }
            .map { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }.toSet()
        val maxReads = update.indices.filter { update[it].reference() == GET_MAX || update[it].reference() in scalers }.toSet()
        assertTrue("$where reads no bar maximum", maxReads.isNotEmpty())
        val reached = mutableSetOf(0)
        val queue = ArrayDeque(listOf(0))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (next in maxReads) continue
            (inflow.normal[next] + inflow.exceptional[next]).forEach { if (reached.add(it)) queue += it }
        }
        assertTrue("$where reaches its drag check without reading the bar's maximum, before its position checks", at !in reached)

        val context = PatchContexts.of(listOf(base))
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(body) }
        val original = method.code()
        method.refreshesTimeWithBar(progress, looks)
        val patched = method.code()
        val local = method.localRegisterCount()
        assertEquals("$where gains nine instructions", original.size + 9, patched.size)
        assertEquals("$where: Facebook's code up to the drag check stays", original.take(at).map { it.opcode },
            patched.take(at).map { it.opcode })
        assertEquals("$where: the scrubber moves into a local through the wide form", Opcode.MOVE_OBJECT_FROM16, patched[at].opcode)
        val register = (patched[at] as TwoRegisterInstruction).registerA
        val bar = (patched[at + 3] as TwoRegisterInstruction).registerA
        val live = RegisterLiveness.of(body).liveInto(at)
        for (borrowed in listOf(register, bar)) {
            assertTrue("$where: the hook writes v$borrowed, which isn't a low local", borrowed < minOf(local, 16))
            assertTrue("$where: the hook borrows v$borrowed, which Facebook reads on", borrowed !in live)
        }
        assertNotEquals("$where: the bar and the label share a register", register, bar)
        assertEquals("$where: from p0", local, (patched[at] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the views holder is read", looks.viewsField, patched[at + 1].reference())
        assertEquals("$where: a missing holder goes on to Facebook", Opcode.IF_EQZ, patched[at + 2].opcode)
        assertEquals("$where: then the bar", looks.barField, patched[at + 3].reference())
        assertEquals("$where: off the views holder", register, (patched[at + 3] as TwoRegisterInstruction).registerB)
        assertEquals("$where: then the time label", looks.labelField, patched[at + 4].reference())
        assertEquals("$where: the extension is asked about the label and its bar", REFRESHES_TIME, patched[at + 5].reference())
        val ask = patched[at + 5] as FiveRegisterInstruction
        assertEquals("$where: in that order", listOf(2, register, bar), listOf(ask.registerCount, ask.registerC, ask.registerD))
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[at + 6].opcode)
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[at + 7].opcode)
        assertEquals("$where: a yes runs Facebook's writer", "${base.type}->${progress.writeTime.name}(${base.type})V",
            patched[at + 8].reference())
        val call = patched[at + 8] as RegisterRangeInstruction
        assertEquals("$where: on this scrubber", listOf(local, 1), listOf(call.startRegister, call.registerCount))
        assertEquals("$where: Facebook's drag check and the rest stay", original.drop(at).map { it.opcode },
            patched.drop(at + 9).map { it.opcode })
        assertEquals("$where: the drag check comes right after the hook", Opcode.SGET_OBJECT, patched[at + 9].opcode)
        val flow = ControlFlow.of(method)
        assertEquals("$where: a missing holder lands on the drag check", setOf(at + 3, at + 9), flow.normal[at + 2].toSet())
        assertEquals("$where: a no lands on the drag check", setOf(at + 8, at + 9), flow.normal[at + 7].toSet())
        val into = patched.indices.filter { at + 9 in flow.normal[it] }.toSet()
        assertEquals("$where: something jumps to the drag check past the hook", setOf(at + 2, at + 7, at + 8), into)
    }

    @Test
    fun `each declared build has the progress update give the bar the switch's look before the time refresh`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val looks = found.looks
        val progress = found.progress
        val base = progress.base
        val where = "$name: ${base.type}->${progress.body.name}"
        // The hook runs the passive look on the scrubber, which takes the active one in its place while kept.
        assertTrue("$name: ${looks.type}->${looks.passive.name} can't be run from the base's update",
            !AccessFlags.PRIVATE.isSet(looks.passive.accessFlags) && !AccessFlags.STATIC.isSet(looks.passive.accessFlags))
        assertTrue("$name: the update's class isn't the scrubber or its base", base.type in listOfNotNull(found.scrubber.type, found.scrubber.superclass))

        val context = PatchContexts.of(listOf(base))
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(progress.body) }
        val original = method.code()
        val at = dragCheck(method, progress)
        val live = RegisterLiveness.of(progress.body).liveInto(at)
        // In the patch's order: the refresh goes in first, and the look check at the same index lands in front of it.
        method.refreshesTimeWithBar(progress, looks)
        method.looksAgainFirst(looks, at)
        val patched = method.code()
        val local = method.localRegisterCount()
        val refresh = at + 11
        assertEquals("$where gains eleven instructions ahead of the refresh's nine", original.size + 20, patched.size)
        // Twenty more instructions can push a goto across the hooks past a short goto's reach, so the
        // assembler writes the long form of the same jump.
        val shapes = { code: List<Instruction> ->
            code.map { if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode }
        }
        assertEquals("$where: Facebook's code up to the drag check stays", shapes(original.take(at)), shapes(patched.take(at)))
        assertEquals("$where: the hook's code",
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INSTANCE_OF, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.IF_EQZ,
                Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CHECK_CAST,
                Opcode.INVOKE_VIRTUAL),
            patched.subList(at, refresh).map { it.opcode })
        val scrubber = (patched[at] as TwoRegisterInstruction).registerA
        assertEquals("$where: from p0", local, (patched[at] as TwoRegisterInstruction).registerB)
        assertEquals("$where: only a scrubber of ${looks.type}", looks.type, patched[at + 1].reference())
        val flag = (patched[at + 1] as TwoRegisterInstruction).registerA
        assertEquals("$where: the instance is checked", scrubber, (patched[at + 1] as TwoRegisterInstruction).registerB)
        for (borrowed in listOf(scrubber, flag)) {
            assertTrue("$where: the hook writes v$borrowed, which isn't a low local", borrowed < minOf(local, 16))
            assertTrue("$where: the hook borrows v$borrowed, which Facebook reads on", borrowed !in live)
        }
        assertNotEquals("$where: the scrubber and the flag share a register", scrubber, flag)
        assertEquals("$where: the views holder", looks.viewsField, patched[at + 3].reference())
        assertEquals("$where: off the scrubber", scrubber, (patched[at + 3] as TwoRegisterInstruction).registerB)
        assertEquals("$where: then the time label", looks.labelField, patched[at + 5].reference())
        assertEquals("$where: the extension is asked about the label", LOOKS_AGAIN, patched[at + 6].reference())
        assertEquals("$where: with the label", listOf(1, flag),
            (patched[at + 6] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })
        assertEquals("$where: its answer is kept", flag, (patched[at + 7] as OneRegisterInstruction).registerA)
        assertEquals("$where: cast for the look", looks.type, patched[at + 9].reference())
        assertEquals("$where: a yes runs the passive look", "${looks.type}->${looks.passive.name}()V", patched[at + 10].reference())
        assertEquals("$where: on this scrubber", listOf(1, scrubber),
            (patched[at + 10] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })
        assertEquals("$where: then the refresh as before", REFRESHES_TIME, patched[refresh + 5].reference())
        assertEquals("$where: Facebook's drag check and the rest stay", shapes(original.drop(at)), shapes(patched.drop(refresh + 9)))
        val flow = ControlFlow.of(method)
        for (no in listOf(at + 2, at + 4, at + 8)) {
            assertEquals("$where: a no at $no goes on to the refresh", setOf(no + 1, refresh), flow.normal[no].toSet())
        }
        assertEquals("$where: the look goes on to the refresh", setOf(refresh), flow.normal[at + 10].toSet())
        assertEquals("$where: something jumps onto the refresh past the hook", setOf(at + 2, at + 4, at + 8, at + 10),
            patched.indices.filter { refresh in flow.normal[it] }.toSet())
        extensionHas(where, LOOKS_AGAIN)
    }

    @Test
    fun `a released bar can read moving playback after scrolling but still honors the scroll guard`() = bundles { bundle ->
        val found = scrubber(bundle)
        val progress = found.progress
        val base = progress.base
        val method = PatchContexts.of(listOf(base)).mutableClassDefBy(base.type).methods.single { it.sameAs(progress.body) }
        method.updateKeptBar(progress, found.looks)
        val code = method.code()
        val check = "$PROGRESS_BAR->checkReleasedBar(Ljava/lang/Object;)Z"
        val moving = "$PROGRESS_BAR->movingAfterRelease(I)Z"
        val at = code.indexOfFirst { it.reference() == check }
        assertTrue("${bundle.name}: missing release check", at > 1)
        fun target(i: Int) = (code[i] as BuilderOffsetInstruction).target.location.index
        fun register(i: Int) = (code[i] as OneRegisterInstruction).registerA
        fun argument(i: Int) = (code[i] as FiveRegisterInstruction).registerC
        val stock = at + 8
        val resumed = target(at + 7)
        assertEquals(listOf(Opcode.IGET_BOOLEAN, Opcode.IF_NEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT,
            Opcode.IF_EQZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT,
            Opcode.IF_NEZ), code.subList(at - 2, stock).map { it.opcode })
        assertEquals(method.localRegisterCount(), argument(at))
        assertEquals(stock, target(at + 2))
        assertEquals(moving, code[at + 5].reference())
        assertEquals(argument(at), argument(at + 3))
        assertEquals(code[resumed - 2].reference(), code[at + 3].reference())
        assertEquals(register(resumed - 1), register(at + 4))
        assertEquals(register(at + 4), argument(at + 5))
        assertEquals(register(at + 1), register(at + 2))
        assertEquals(register(at + 6), register(at + 7))
        val writes = code.indexOfFirst { it.reference() == SET_PROGRESS }
        assertTrue(stock < resumed && resumed < writes && writes < target(at - 1))
        assertTrue(register(at + 4) !in RegisterLiveness.of(method).liveInto(stock))
        extensionHas(bundle.name, check)
        extensionHas(bundle.name, moving)
    }

    @Test
    fun `each declared build moves the kept bar at the extension's wait`() = bundles { bundle ->
        val name = bundle.name
        val progress = scrubber(bundle).progress
        val base = progress.base
        val delay = frameDelay(progress)
        val where = "$name: ${base.type}->${delay.name}"
        assertTrue("$where isn't static", AccessFlags.STATIC.isSet(delay.accessFlags))
        assertTrue("$where isn't asked by the progress update",
            progress.body.code().any { it.reference() == "${base.type}->${delay.name}(${base.type})J" })
        // The hook borrows v0 and v1 for the wide answer: the scrubber is the one parameter register.
        assertTrue("$where has no two local registers for the hook", delay.implementation!!.registerCount - 1 >= 2)

        val context = PatchContexts.of(listOf(base))
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(delay) }
        val original = method.code()
        method.smoothWhileKept()
        val patched = method.code()
        assertEquals("$where gains six instructions", original.size + 6, patched.size)
        assertEquals("$where: the extension is asked first", SMOOTHS_BAR, patched[0].reference())
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register and the next, which aren't locals", register + 1 < method.localRegisterCount())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: a yes asks the extension how long to wait", BAR_WAIT_MS, patched[3].reference())
        assertEquals("$where: as a long", Opcode.MOVE_RESULT_WIDE, patched[4].opcode)
        assertEquals("$where: into the same pair", register, (patched[4] as OneRegisterInstruction).registerA)
        assertEquals("$where: and returns it", Opcode.RETURN_WIDE, patched[5].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(6).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 6), ControlFlow.of(method).normal[2].toSet())
    }

    @Test
    fun `each declared build keeps a short reel from the faded bar while kept`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val scrubber = found.checksOn
        val checks = found.lengthChecks
        if (checks == null) {
            // 584 has none of its own: the bar info builder works it out, and its hook answers it there.
            assertNotNull("$name: ${scrubber.type} has no short reel check, and its bar info builder doesn't work one out",
                barInfo(found.progress.base, null).faded)
            return@bundles
        }
        val check = checks.short
        val where = "$name: ${scrubber.type}->${check.name}"
        assertTrue("$where is the bar's own length check", check.name != checks.minimum.name)
        assertTrue("$where has no local register for the hook", check.implementation!!.registerCount - 3 >= 1)

        val context = PatchContexts.of(listOf(scrubber))
        val method = context.mutableClassDefBy(scrubber.type).methods.single { it.sameAs(check) }
        val original = method.code()
        method.notShortWhileKept()
        val patched = method.code()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: the extension is asked first", NO_FADED_BAR, patched[0].reference())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: a yes answers false", 0, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: and returns it", Opcode.RETURN, patched[4].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 5), ControlFlow.of(method).normal[2].toSet())
    }

    @Test
    fun `each declared build reports the scrubber's look first in its selector`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val selector = lookSelector(found.progress.base, found.looks)
        val where = "$name: ${found.progress.base.type}->${selector.name}"
        // The looks it picks from: 0 passive, 1 and 3 active, 2 faded out, 4 invisible.
        val looks = selector.code().filterIsInstance<NarrowLiteralInstruction>().map { it.narrowLiteral }.toSet()
        assertTrue("$where no longer picks from looks 0 to 4: $looks", looks.containsAll(listOf(0, 1, 2, 3, 4)))

        val context = PatchContexts.of(listOf(found.progress.base))
        val method = context.mutableClassDefBy(found.progress.base.type).methods.single { it.sameAs(selector) }
        val original = method.code()
        method.countsLook()
        val patched = method.code()
        assertEquals("$where: the look goes to the extension first", COUNTS_LOOK, patched[0].reference())
        val call = patched[0] as RegisterRangeInstruction
        assertEquals("$where: from p1", listOf(method.localRegisterCount() + 1, 1), listOf(call.startRegister, call.registerCount))
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(1).map { it.opcode })
    }

    @Test
    fun `each declared build lets a look that shows the bar take a parked hide's place`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val base = found.progress.base
        val selector = lookSelector(base, found.looks)
        val where = "$name: ${base.type}->${selector.name}"
        val skip = sameLookSkip(selector) { FixtureDex.classes(bundle, setOf(it))[it] }
        // #73: the parked look is the state's second Integer, the one the selector stores the look it's asked for in
        // while a reel's player changes. A hide parked as one reel left landed on the next one after its own look
        // was skipped as the one the bar had. The state is made by a constructor taking both looks, or on 583 by a
        // static factory of the state's class (LX/9JM;->A00), which stores them the same way.
        val state = FixtureDex.classes(bundle, setOf(skip.state)).getValue(skip.state)
        val init = state.methods.single { method ->
            (method.name == "<init>" || AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == state.type) &&
                method.parameterTypes.count { it.toString() == "Ljava/lang/Integer;" } == 2
        }
        val parameters = init.parameterTypes.map(CharSequence::toString)
        assertTrue("$where: the state's constructor takes a wide value", parameters.none { it == "J" || it == "D" })
        val second = init.implementation!!.registerCount - parameters.size + parameters.lastIndexOf("Ljava/lang/Integer;")
        val stored = init.code().single { it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerA == second }
        assertEquals("$where: the parked look is the state's second Integer", skip.parked, stored.reference())

        val context = PatchContexts.of(listOf(base))
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(selector) }
        val original = method.code()
        method.replacesParkedLook(skip)
        val patched = method.code()
        val hook = patched.subList(skip.branch, skip.branch + 7)
        assertEquals("$where: the hook's code",
            listOf(Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC,
                Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            hook.map { it.opcode })
        assertEquals("$where: the hook reads the parked look", skip.parked, hook[3].reference())
        assertEquals("$where: and asks the extension", REPLACES_PARKED, hook[4].reference())
        val free = (hook[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$free, which isn't a local", free < method.localRegisterCount())
        assertTrue("$where: the hook writes v$free, which the selector reads later", free !in RegisterLiveness.of(selector).liveInto(skip.branch))
        val call = hook[4] as FiveRegisterInstruction
        assertEquals("$where: with the look asked for and the parked one", listOf(method.implementation!!.registerCount - 1, free),
            listOf(call.registerC, call.registerD))
        // The selector may reject the request after the skip. Only its successful pending-state
        // swap actually replaces the hide. A retry must get a fresh state without counting.
        val written = "$PROGRESS_BAR->parkedLookWritten(Ljava/lang/Integer;Ljava/lang/Integer;Ljava/lang/Integer;)V"
        val report = patched.indexOfFirst { it.reference() == written }
        assertTrue("$where: the selector never reports an accepted parked look", report >= 7)
        val swap = report - 6
        assertEquals("$where: report after a successful swap only",
            listOf(Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CHECK_CAST,
                Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.RETURN_VOID),
            patched.subList(swap, report + 2).map { it.opcode })
        val flow = ControlFlow.of(method)
        val retry = flow.normal[swap + 2].single { it != swap + 3 }
        assertEquals("$where: on failure read the state again", skip.read, patched[retry].reference())
        val old = (patched[swap] as FiveRegisterInstruction).registerD
        assertEquals("$where: compare the old state", old, (patched[retry + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: cast the old state", old, (patched[report - 3] as OneRegisterInstruction).registerA)
        assertEquals("$where: cast to the state type", skip.state, patched[report - 3].reference())
        val current = (patched[report - 2] as TwoRegisterInstruction)
        val parked = (patched[report - 1] as TwoRegisterInstruction)
        assertEquals("$where: both looks come from the old state", listOf(old, old), listOf(current.registerB, parked.registerB))
        assertEquals("$where: the old parked look", skip.parked, patched[report - 1].reference())
        val first = state.fields.single { it.type == "Ljava/lang/Integer;" && !AccessFlags.STATIC.isSet(it.accessFlags) && it.toString() != skip.parked }
        assertEquals("$where: the previous look", first.toString(), patched[report - 2].reference())
        val accepted = patched[report] as FiveRegisterInstruction
        assertEquals("$where: report the previous, requested and parked looks",
            listOf(current.registerA, call.registerC, parked.registerA), listOf(accepted.registerC, accepted.registerD, accepted.registerE))
        assertTrue("$where: the extension has no $written", ExtensionDex.classDef(PROGRESS_BAR).methods.any {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == written &&
                AccessFlags.STATIC.isSet(it.accessFlags)
        })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode },
            (patched.take(skip.branch) + patched.subList(skip.branch + 7, swap + 3) + patched.drop(report + 1)).map { it.opcode })
        assertEquals("$where: a no reaches the skip and a yes the code past it", setOf(skip.branch + 7, skip.branch + 8),
            ControlFlow.of(method).normal[skip.branch + 6].toSet())

        val extension = ExtensionDex.classDef(PROGRESS_BAR).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == REPLACES_PARKED
        }
        assertTrue("$where: the extension has no $REPLACES_PARKED", extension != null && AccessFlags.STATIC.isSet(extension.accessFlags))
    }

    @Test
    fun `each declared build keeps a playing reel's caption above the bar while kept`() = bundles { bundle ->
        val name = bundle.name
        val status = seekBarStatus(FixtureDex.classesHolding(bundle, STATUS_DRAGGING).filterNot { it.type.startsWith(EXTENSION_CLASSES) })
        val owners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            dex.classes.filterTo(owners) { owner -> owner.fields.any { it.type == status.type } }
        }
        val holder = statusHolder(owners, status)
        val owner = owners.single { it.type == holder.type }
        val where = "$name: ${holder.type}"
        val constructor = holder.constructor.code()
        assertEquals("$where doesn't start at $STATUS_HIDDEN", status.hidden, constructor[holder.initialStore - 1].reference())

        val context = PatchContexts.of(listOf(owner))
        val mutable = context.mutableClassDefBy(holder.type).methods
        val init = mutable.single { it.sameAs(holder.constructor) }
        init.startsLifted(holder, status)
        val started = init.code()
        val at = holder.started
        assertEquals("$where: Facebook's start stays", constructor.take(at).map { it.opcode }, started.take(at).map { it.opcode })
        assertEquals("$where: the extension is asked after the start is stored", LIFTS_FOOTER, started[at].reference())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, started[at + 2].opcode)
        assertEquals("$where: a yes loads $STATUS_VISIBLE", status.visible, started[at + 3].reference())
        assertEquals("$where: and stores it", holder.field, started[at + 4].reference())
        assertEquals("$where: Facebook's code after it stays", constructor.drop(at).map { it.opcode },
            started.drop(at + 5).map { it.opcode })

        val update = mutable.single { it.sameAs(holder.update) }
        val original = update.code()
        val store = holder.store
        update.staysLifted(holder, status)
        val patched = update.code()
        val free = (patched[store + 1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook borrows v$free, which it reads or Facebook does",
            free !in listOf(holder.new, holder.old, holder.self) && free !in RegisterLiveness.of(holder.update).liveInto(store + 1))
        assertEquals("$where: Facebook's code up to the store stays", original.take(store + 1).map { it.opcode },
            patched.take(store + 1).map { it.opcode })
        assertEquals("$where: $STATUS_HIDDEN is loaded to compare", status.hidden, patched[store + 1].reference())
        assertEquals("$where: with the new status", holder.new, (patched[store + 2] as TwoRegisterInstruction).registerA)
        assertEquals("$where: the extension is asked", LIFTS_FOOTER, patched[store + 3].reference())
        assertEquals("$where: $STATUS_VISIBLE replaces it", status.visible, patched[store + 6].reference())
        assertEquals("$where: in the new status' register", holder.new, (patched[store + 6] as OneRegisterInstruction).registerA)
        assertEquals("$where: and is stored", holder.field, patched[store + 7].reference())
        val unchanged = patched[store + 8] as TwoRegisterInstruction
        assertEquals("$where: compared with the old status", listOf(holder.old, holder.new), listOf(unchanged.registerA, unchanged.registerB))
        assertEquals("$where: which stops there", Opcode.RETURN_VOID, patched[store + 9].opcode)
        assertEquals("$where: Facebook's code after it stays", original.drop(store + 1).map { it.opcode },
            patched.drop(store + 10).map { it.opcode })
        assertTrue("$where: Facebook's hand-on of the status after the hook went missing",
            patched.drop(store + 10).any { it.reference() == holder.handOn })
        val flow = ControlFlow.of(update)
        for (branch in listOf(store + 2, store + 5, store + 8)) {
            assertTrue("$where: a no at $branch doesn't land on Facebook's code", store + 10 in flow.normal[branch])
        }
        val into = patched.indices.filter { store + 1 in flow.normal[it] }.toSet()
        assertEquals("$where: something jumps past the hook", setOf(store), into)

        // #120: a press of a lifted footer stays lifted while the overlay is kept.
        update.staysLiftedOnPress(holder, status)
        val pressed = update.code()
        val spare = (pressed[store + 1] as OneRegisterInstruction).registerA
        assertTrue("$where: the press hook borrows v$spare, which it reads or Facebook does",
            spare !in listOf(holder.new, holder.old, holder.self) && spare !in RegisterLiveness.of(holder.update).liveInto(store + 1))
        assertEquals("$where: $STATUS_DRAGGING is loaded to compare", status.dragging, pressed[store + 1].reference())
        assertEquals("$where: with the new status", holder.new, (pressed[store + 2] as TwoRegisterInstruction).registerA)
        assertEquals("$where: $STATUS_VISIBLE is loaded to compare", status.visible, pressed[store + 3].reference())
        assertEquals("$where: with the old status", holder.old, (pressed[store + 4] as TwoRegisterInstruction).registerA)
        assertEquals("$where: the extension is asked", KEEPS_OVERLAY, pressed[store + 5].reference())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, pressed[store + 7].opcode)
        assertEquals("$where: $STATUS_VISIBLE goes back", status.visible, pressed[store + 8].reference())
        assertEquals("$where: in the new status' register", holder.new, (pressed[store + 8] as OneRegisterInstruction).registerA)
        assertEquals("$where: and is stored", holder.field, pressed[store + 9].reference())
        assertEquals("$where: which stops there, before the status is handed on", Opcode.RETURN_VOID, pressed[store + 10].opcode)
        // The longer method can need a wider goto than Facebook's, which changes nothing else.
        fun Instruction.widened() = if (opcode == Opcode.GOTO) Opcode.GOTO_16 else opcode
        assertEquals("$where: the code behind it stays", patched.drop(store + 1).map { it.widened() }, pressed.drop(store + 11).map { it.widened() })
        val pressFlow = ControlFlow.of(update)
        for (branch in listOf(store + 2, store + 4, store + 7)) {
            assertTrue("$where: a no at $branch doesn't land on the code behind it", store + 11 in pressFlow.normal[branch])
        }
        assertEquals("$where: something jumps past the press hook", setOf(store), pressed.indices.filter { store + 1 in pressFlow.normal[it] }.toSet())
    }

    /**
     * #649: with Show a reel's time off a playing reel's footer stays HIDDEN, and the caption's and
     * the buttons' columns add no lift under it, so the caption's last line sat on the kept bar.
     * Each column hands its status to the extension before testing it, and its zero becomes the
     * extension's answer for the column's own paused lift.
     */
    @Test
    fun `each declared build asks the extension for room under a playing reel's caption and buttons`() = bundles { bundle ->
        val name = bundle.name
        val status = seekBarStatus(FixtureDex.classesHolding(bundle, STATUS_DRAGGING).filterNot { it.type.startsWith(EXTENSION_CLASSES) })
        val owners = mutableListOf<ClassDef>()
        val sites = mutableListOf<PlayingLift>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.stringSection.none { it == status.type }) return@forEach
            for (classDef in dex.classes) {
                if (classDef.type.startsWith(EXTENSION_CLASSES)) continue
                val found = playingLifts(classDef, status)
                if (found.isEmpty()) continue
                owners += ImmutableClassDef.of(classDef)
                sites += found
            }
        }
        // A footer builder's zero runs on into a move and a subtraction that empty it (#649, S22).
        fun rezeroes(site: PlayingLift) = site.method.code().getOrNull(site.zero + 2)?.opcode == Opcode.SUB_FLOAT_2ADDR
        val (builders, columns) = sites.partition(::rezeroes)
        val named = sites.map { "${it.type}->${it.method.name}" }
        assertEquals("$name: the caption's and the buttons' columns, $named", 2, columns.size)
        assertEquals("$name: the footer builder's own lift, $named", 1, builders.size)
        assertEquals("$name: every paused lift is one call", 1, sites.map { it.liftCall }.distinct().size)
        val context = PatchContexts.of(owners)
        for (site in builders) builderRoom(name, context, site)
        for (site in columns) {
            val where = "$name: ${site.type}->${site.method.name}"
            val method = context.mutableClassDefBy(site.type).methods.single { it.sameAs(site.method) }
            val original = method.code()
            assertEquals("$where: the zero isn't Facebook's const 0", Opcode.CONST_4, original[site.zero].opcode)
            method.roomWhilePlaying(site)
            val patched = method.code()
            val test = site.test
            val zero = site.zero + 1
            val handed = patched[test]
            assertEquals("$where: the status goes to the extension ahead of its test", FOOTER_STATUS, handed.reference())
            assertEquals("$where: the status it's handed", site.status, (handed as RegisterRangeInstruction).startRegister)
            val compare = patched[test + 1] as TwoRegisterInstruction
            assertEquals("$where: the test stays", Opcode.IF_NE, patched[test + 1].opcode)
            assertTrue("$where: and tests that status", site.status in listOf(compare.registerA, compare.registerB))
            val paused = patched[zero] as RegisterRangeInstruction
            assertEquals("$where: the zero is the column's paused lift", site.liftCall, patched[zero].reference())
            assertEquals("$where: with the context Facebook hands it", listOf(site.env, 1), listOf(paused.startRegister, paused.registerCount))
            assertEquals("$where: moved into the lift's register", listOf(Opcode.MOVE_RESULT, site.lift),
                listOf(patched[zero + 1].opcode, (patched[zero + 1] as OneRegisterInstruction).registerA))
            val asked = patched[zero + 2] as RegisterRangeInstruction
            assertEquals("$where: the extension is asked with it", PLAYING_ROOM, patched[zero + 2].reference())
            assertEquals(listOf(site.lift, 1), listOf(asked.startRegister, asked.registerCount))
            assertEquals("$where: its answer is the lift", listOf(Opcode.MOVE_RESULT, site.lift),
                listOf(patched[zero + 3].opcode, (patched[zero + 3] as OneRegisterInstruction).registerA))

            // The longer method can need a wider jump than Facebook's, which changes nothing else.
            fun Instruction.widened() = if (opcode == Opcode.GOTO || opcode == Opcode.GOTO_16) Opcode.GOTO_32 else opcode
            val added = setOf(test, zero + 1, zero + 2, zero + 3)
            val kept = patched.filterIndexed { index, _ -> index !in added }.map { it.widened() }.toMutableList()
            kept[site.zero] = Opcode.CONST_4
            assertEquals("$where: the rest of Facebook's code stays", original.map { it.widened() }, kept)

            val flow = ControlFlow.of(method)
            assertTrue("$where: a status other than VISIBLE lands on the paused lift's call", zero in flow.normal[test + 1])
            val back = site.call + (if (site.call > site.test) 1 else 0) + (if (site.call > site.zero) 3 else 0) + 2
            assertEquals("$where: the paused lift's own call", site.liftCall, patched[back - 2].reference())
            assertEquals("$where: still jumps back to the add, past the hook", setOf(zero + 4), flow.normal[back].toSet())
            for (inside in zero + 1..zero + 3) {
                assertEquals("$where: something jumps into the hook at $inside", setOf(inside - 1),
                    patched.indices.filter { inside in flow.normal[it] }.toSet())
            }
            assertTrue("$where: nothing jumps past the status hook",
                patched.indices.none { it != test && test + 1 in flow.normal[it] })
        }
    }

    /**
     * #649, S22: the footer builder (588 `LX/09qg;->A1B`) lifts the footer itself, as its pause
     * caption lift, and on the S22's layout that's the lift the caption shows; the columns' room never
     * moved it. Its zero runs on into a `move` and a `sub-float/2addr` that empty whatever the zero
     * holds, and Facebook's own tests after the paused lift's call drop the room while a reel plays,
     * so the hook zeroes the `move`'s register itself and jumps straight onto the subtraction, the
     * path a kept paused lift takes.
     */
    private fun builderRoom(name: String, context: BytecodePatchContext, site: PlayingLift) {
        val where = "$name: ${site.type}->${site.method.name}"
        val method = context.mutableClassDefBy(site.type).methods.single { it.sameAs(site.method) }
        val original = method.code()
        assertEquals("$where: the zero isn't Facebook's const 0", Opcode.CONST_4, original[site.zero].opcode)
        assertTrue("$where: the paused lift's call comes after the zero", site.call > site.zero + 2)
        val spare = (original[site.zero + 1] as TwoRegisterInstruction).registerA
        val before = ControlFlow.of(method)
        val dropped = original.indices.filter { it != site.zero && site.zero + 1 in before.normal[it] }.toSet()
        val kept = original.indices.filter { it != site.zero + 1 && site.zero + 2 in before.normal[it] }.toSet()
        method.roomWhilePlaying(site)
        val patched = method.code()
        val test = site.test
        val zero = site.zero + 1
        val handed = patched[test]
        assertEquals("$where: the status goes to the extension ahead of its test", FOOTER_STATUS, handed.reference())
        assertEquals("$where: the status it's handed", site.status, (handed as RegisterRangeInstruction).startRegister)
        assertEquals("$where: the test stays", Opcode.IF_NE, patched[test + 1].opcode)
        val paused = patched[zero] as RegisterRangeInstruction
        assertEquals("$where: the zero is the paused lift", site.liftCall, patched[zero].reference())
        assertEquals("$where: with the context Facebook hands it", listOf(site.env, 1), listOf(paused.startRegister, paused.registerCount))
        assertEquals("$where: moved into the lift's register", listOf(Opcode.MOVE_RESULT, site.lift),
            listOf(patched[zero + 1].opcode, (patched[zero + 1] as OneRegisterInstruction).registerA))
        val asked = patched[zero + 2] as RegisterRangeInstruction
        assertEquals("$where: the extension is asked with it", PLAYING_ROOM, patched[zero + 2].reference())
        assertEquals(listOf(site.lift, 1), listOf(asked.startRegister, asked.registerCount))
        assertEquals("$where: its answer is the lift", listOf(Opcode.MOVE_RESULT, site.lift),
            listOf(patched[zero + 3].opcode, (patched[zero + 3] as OneRegisterInstruction).registerA))
        val zeroed = patched[zero + 4]
        assertTrue("$where: then the move's register is zeroed", zeroed.opcode in setOf(Opcode.CONST_4, Opcode.CONST_16))
        assertEquals(listOf(spare, 0), listOf((zeroed as OneRegisterInstruction).registerA, (zeroed as NarrowLiteralInstruction).narrowLiteral))
        assertTrue("$where: then a jump", patched[zero + 5].opcode in setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32))

        fun Instruction.widened() = if (opcode == Opcode.GOTO || opcode == Opcode.GOTO_16) Opcode.GOTO_32 else opcode
        val added = setOf(test, zero + 1, zero + 2, zero + 3, zero + 4, zero + 5)
        val rest = patched.filterIndexed { index, _ -> index !in added }.map { it.widened() }.toMutableList()
        rest[site.zero] = Opcode.CONST_4
        // An odd number of added code units moves the array payload, and dexlib2 pads it with a nop.
        assertEquals("$where: the rest of Facebook's code stays", original.map { it.widened() }.filter { it != Opcode.NOP },
            rest.filter { it != Opcode.NOP })

        val flow = ControlFlow.of(method)
        assertTrue("$where: a status other than VISIBLE lands on the paused lift's call", zero in flow.normal[test + 1])
        val subtract = patched[zero + 7] as TwoRegisterInstruction
        assertEquals("$where: the room goes straight onto the subtraction", setOf(zero + 7), flow.normal[zero + 5].toSet())
        assertEquals("$where: which takes the zeroed register off the lift", listOf(Opcode.SUB_FLOAT_2ADDR, site.lift, spare),
            listOf(patched[zero + 7].opcode, subtract.registerA, subtract.registerB))
        val call = site.call + 6
        assertEquals("$where: the paused lift's own call", site.liftCall, patched[call].reference())
        assertEquals("$where: its answer in the lift's register", listOf(Opcode.MOVE_RESULT, site.lift),
            listOf(patched[call + 1].opcode, (patched[call + 1] as OneRegisterInstruction).registerA))
        for (inside in zero + 1..zero + 5) {
            assertEquals("$where: something jumps into the hook at $inside", setOf(inside - 1),
                patched.indices.filter { inside in flow.normal[it] }.toSet())
        }
        fun shifted(at: Int) = at + (if (at >= test) 1 else 0) + (if (at > site.zero) 5 else 0)
        assertTrue("$where: Facebook drops the paused lift through the move", dropped.isNotEmpty())
        assertEquals("$where: and still does, never through the hook", dropped.map(::shifted).toSet(),
            patched.indices.filter { zero + 6 in flow.normal[it] }.toSet())
        assertTrue("$where: Facebook keeps the paused lift by jumping onto the subtraction", kept.isNotEmpty())
        assertEquals("$where: and still does, beside the move and the hook", (kept.map(::shifted) + listOf(zero + 5, zero + 6)).toSet(),
            patched.indices.filter { zero + 7 in flow.normal[it] }.toSet())
        assertTrue("$where: nothing jumps past the status hook",
            patched.indices.none { it != test && test + 1 in flow.normal[it] })
    }

    /** #120: a press of the bar asks first, and a yes hands the footer's call its everyday look instead of the seek one. */
    @Test
    fun `each declared build can keep the overlay on a press of the bar`() = bundles { bundle ->
        val name = bundle.name
        val visibility = footerVisibility(FixtureDex.classesHolding(bundle, FOOTER_SEEKING).filterNot { it.type.startsWith(EXTENSION_CLASSES) })
        val owners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            dex.classes.filterTo(owners) { owner -> owner.fields.any { it.type == FUNCTION1 } }
        }
        val seek = footerSeek(owners, visibility)
        val where = "$name: ${seek.type}"
        val original = seek.method.code()
        val at = seek.at
        assertTrue("$where: the footer's call never gets $FOOTER_SHOWN", original.any { it.reference() == visibility.shown })

        val context = PatchContexts.of(listOf(owners.first { it.type == seek.type }))
        val method = context.mutableClassDefBy(seek.type).methods.single { it.sameAs(seek.method) }
        method.keepsOverlayOnPress(seek, visibility)
        val patched = method.code()
        assertEquals("$where: Facebook's code up to the press stays", original.take(at).map { it.opcode }, patched.take(at).map { it.opcode })
        assertEquals("$where: the extension is asked", KEEPS_OVERLAY, patched[at].reference())
        assertEquals("$where: its answer is tested", Opcode.IF_EQZ, patched[at + 2].opcode)
        assertEquals("$where: a yes loads $FOOTER_SHOWN", visibility.shown, patched[at + 3].reference())
        assertEquals("$where: in the register the call reads", seek.register, (patched[at + 3] as OneRegisterInstruction).registerA)
        assertEquals("$where: a no still loads $FOOTER_SEEKING", visibility.seeking, patched[at + 5].reference())
        assertEquals("$where: the call follows it", FUNCTION1_INVOKE, patched[at + 6].reference())
        assertEquals("$where: Facebook's code from the load on stays", original.drop(at).map { it.opcode }, patched.drop(at + 5).map { it.opcode })
        val flow = ControlFlow.of(method)
        assertEquals("$where: a yes goes straight to the call", setOf(at + 6), flow.normal[at + 4].toSet())
        assertEquals("$where: a no reaches Facebook's load", setOf(at + 3, at + 5), flow.normal[at + 2].toSet())
        assertEquals("$where: something jumps past the question", setOf(at - 1), patched.indices.filter { at in flow.normal[it] }.toSet())
    }

    /**
     * #73's reel on screen as the switch goes on: each footer status holder reports itself as it's
     * made, the update handed no event lifts HIDDEN to VISIBLE through Facebook's own store while the
     * bar is kept, and the extension's stub reaches that through a helper on the holder's class.
     */
    @Test
    fun `each declared build lets the extension lift the footer of the reel on screen`() = bundles { bundle ->
        val name = bundle.name
        val status = seekBarStatus(FixtureDex.classesHolding(bundle, STATUS_DRAGGING).filterNot { it.type.startsWith(EXTENSION_CLASSES) })
        val owners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            dex.classes.filterTo(owners) { owner -> owner.fields.any { it.type == status.type } }
        }
        val holder = statusHolder(owners, status)
        val owner = ImmutableClassDef.of(owners.first { it.type == holder.type })
        val where = "$name: ${holder.type}"
        checkFooterLift(owner, holder)
        // Facebook's update tells its events apart by class first, so one handed none does nothing.
        val original = holder.update.code()
        val event = holder.receiver + 1
        val test = original.indexOfFirst { it.opcode == Opcode.INSTANCE_OF }
        assertTrue("$where: the update doesn't test its event first", test in 0..1)
        val tested = (original[test] as TwoRegisterInstruction).registerB
        // 588 copies the event into a low local just before.
        val source = if (test == 0) tested else (original[0] as TwoRegisterInstruction).registerB
        assertEquals("$where: on the event", event, source)
        if (test == 1) assertEquals("$where: through its copy", tested, (original[0] as TwoRegisterInstruction).registerA)

        val context = PatchContexts.of(listOf(owner, ExtensionDex.classDef(PROGRESS_BAR)))
        val methods = context.mutableClassDefBy(holder.type).methods
        val init = methods.single { it.sameAs(holder.constructor) }
        val constructor = init.code()
        init.startsLifted(holder, status)
        init.reportsFooter(holder)
        val made = init.code()
        val at = holder.started
        assertEquals("$where: the holder is reported right after its start is stored", FOOTER_MADE, made[at].reference())
        assertEquals("$where: with itself", (constructor[holder.initialStore] as TwoRegisterInstruction).registerB,
            (made[at] as FiveRegisterInstruction).registerC)
        assertEquals("$where: then the start's lift", LIFTS_FOOTER, made[at + 1].reference())

        val update = methods.single { it.sameAs(holder.update) }
        update.staysLifted(holder, status)
        val stayed = update.code()
        update.liftsWhenAsked(holder, status)
        val patched = update.code()
        // Where the update keeps `this` in a local (588), the entry fills that local, as the jump passes Facebook's copy.
        val copy = if (holder.self == holder.receiver) 0 else 1
        val entry = 10 + copy
        assertEquals("$where: the entry's code",
            listOf(Opcode.IF_NEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ) +
                List(copy) { Opcode.MOVE_OBJECT_FROM16 } +
                listOf(Opcode.IGET_OBJECT, Opcode.SGET_OBJECT, Opcode.IF_NE, Opcode.SGET_OBJECT, Opcode.GOTO, Opcode.RETURN_VOID),
            patched.take(entry).map { if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode })
        assertEquals("$where: the event is what's tested", event, (patched[0] as OneRegisterInstruction).registerA)
        assertEquals("$where: the extension is asked", LIFTS_FOOTER, patched[1].reference())
        if (copy == 1) {
            val move = patched[4] as TwoRegisterInstruction
            assertEquals("$where: the update's `this` goes where the store reads it", listOf(holder.self, holder.receiver),
                listOf(move.registerA, move.registerB))
        }
        val read = 4 + copy
        assertEquals("$where: the status now is read", holder.field, patched[read].reference())
        assertEquals("$where: into the old status' register", holder.old, (patched[read] as TwoRegisterInstruction).registerA)
        assertEquals("$where: off the update itself", holder.self, (patched[read] as TwoRegisterInstruction).registerB)
        assertEquals("$where: compared with $STATUS_HIDDEN", status.hidden, patched[read + 1].reference())
        assertEquals("$where: $STATUS_VISIBLE is the new status", status.visible, patched[read + 3].reference())
        assertEquals("$where: in the new status' register", holder.new, (patched[read + 3] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code after the entry stays", stayed.map { it.opcode }, patched.drop(entry).map { it.opcode })
        val flow = ControlFlow.of(update)
        assertEquals("$where: an event goes to Facebook's code", setOf(1, entry), flow.normal[0].toSet())
        val store = holder.store + entry
        assertEquals("$where: the goto lands on Facebook's store", holder.field, patched[store].reference())
        assertEquals("$where: from the goto", setOf(store), flow.normal[read + 4].toSet())
        for (no in listOf(3, read + 2)) assertTrue("$where: a no at $no returns", read + 5 in flow.normal[no])
        // The jump skips everything Facebook sets before its store, so nothing past the store may read that.
        val filled = setOf(holder.new, holder.old, holder.self, holder.receiver, event)
        assertEquals("$where: Facebook's code past the store reads a register the jump leaves unset", emptySet<Int>(),
            RegisterLiveness.of(holder.update).liveInto(holder.store) - filled)

        fillFooterLift(holder)
        val helper = context.mutableClassDefBy(holder.type).methods.single { it.name == FOOTER_LIFT_HELPER }
        assertTrue("$where: the helper is public and static",
            AccessFlags.PUBLIC.isSet(helper.accessFlags) && AccessFlags.STATIC.isSet(helper.accessFlags))
        val call = helper.code().single { it.opcode == Opcode.INVOKE_VIRTUAL }
        assertEquals("$where: the helper runs the update",
            "${holder.type}->${holder.update.name}(${holder.update.parameterTypes.single()})V", call.reference())
        val stub = context.mutableClassDefBy(PROGRESS_BAR).methods.single(::isLiftFooterStub).code()
        assertEquals("$where: the stub calls the helper", "${holder.type}->$FOOTER_LIFT_HELPER(Ljava/lang/Object;)Z", stub[0].reference())
        assertEquals("$where: and answers what it answers", listOf(Opcode.MOVE_RESULT, Opcode.RETURN), stub.subList(1, 3).map { it.opcode })
        extensionHas(where, FOOTER_MADE)
    }

    @Test
    fun `each declared build hands the scrubber another player's video for the reel while kept`() = bundles { bundle ->
        val name = bundle.name
        val holders = FixtureDex.classesHolding(bundle, SCRUBBER_RENDER).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val read = reelVideoRead(holders)
        val render = read.method
        val where = "$name: ${render.definingClass}->${render.name}"
        val original = render.code()
        assertEquals("$where: the read isn't of a session's video data", read.videoData, original[read.at].reference())
        // The bar's controller is made on the session the read is from (585 `new LX/05Bl;(v9, v10, v14)`),
        // and the helper is handed the registry that controller is made with (#359).
        val session = (original[read.at] as TwoRegisterInstruction).registerB
        val controller = (0 until read.at).lastOrNull {
            original[it].opcode == Opcode.INVOKE_DIRECT && original[it].reference()?.contains("-><init>(${read.sessionClass}${read.registryType}") == true
        }
        assertNotNull("$where: no controller made on the session and registry before the read", controller)
        val made = original[controller!!] as FiveRegisterInstruction
        assertEquals("$where: the controller isn't made on the session the read is from", session, made.registerD)
        val version = Fixtures.versions().single { name.contains("-$it-") }
        assertEquals("$where: gets the registry again before the read", version in registryRereads, read.registryGetter != null)
        if (read.registryGetter == null) {
            assertEquals("$where: or with the registry the helper is handed", read.registry, made.registerE)
        } else {
            // 590 puts a number in the registry's register before the read: the registry the controller
            // is made with comes from the getter the hook calls, into a local nothing reads after the read.
            val writers = render.writersReaching(controller, made.registerE)
            assertTrue("$where: the controller's registry isn't the getter's", writers.isNotEmpty() && writers.all { writer ->
                writer > 0 && original[writer].opcode == Opcode.MOVE_RESULT_OBJECT && original[writer - 1].reference() == read.registryGetter
            })
            assertTrue("$where: the hook's registry v${read.registry} is read after the read or past v15",
                read.registry < 16 && read.registry !in render.liveAcrossInjection(read.at + 1) &&
                    read.registry != read.own && read.registry != read.video)
        }
        val walk = original.mapNotNull { it.reference() }
        for (wanted in listOf(read.sessions, read.keyVideo, read.videoData)) {
            assertTrue("$where: Facebook's own look through every player doesn't read $wanted", wanted in walk)
        }

        // The bar the render returns is made on the video data the read leaves (585 `new LX/0Ayx;`, #359).
        val bar = reelBarReturn(read) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        assertEquals("$where: the bar's return isn't a return", Opcode.RETURN_OBJECT, original[bar.at].opcode)
        val built = (bar.at - 1 downTo read.at).firstOrNull {
            original[it].opcode == Opcode.INVOKE_DIRECT_RANGE || original[it].opcode == Opcode.INVOKE_DIRECT
        }
        assertNotNull("$where: the bar isn't built before it's returned", built)
        assertTrue("$where: the bar isn't built with the video data's type",
            original[built!!].reference()?.startsWith("${bar.barClass}-><init>(") == true &&
                read.dataType in original[built].reference()!!)

        val parents = FixtureDex.classesHolding(bundle, "swipe_right_nux_key")
        val pip = FixtureDex.classesHolding(bundle, "reels_pip_container")
        val media = original.indexOfFirst { it.reference()?.endsWith("()Lcom/facebook/graphql/model/GraphQLMedia;") == true }
        assertTrue("$where: no attachment media in the upload fallback", media >= 6)
        val wrapped = original[media + 3].opcode == Opcode.INVOKE_STATIC
        val getter = if (wrapped) {
            val type = original[media + 3].reference()!!.substringBefore("->")
            FixtureDex.classes(bundle, setOf(type)).values.toList()
        } else emptyList()
        val extension = ExtensionDex.classDef(PROGRESS_BAR)
        // The redraw count is the first state made past the read, before the render gives up without data.
        val redraw = scrubberRedraw(read) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        assertNotNull("$where: no redraw count in the scrubber's render", redraw)
        val givesUp = (redraw!!.at until original.size).first {
            original[it].opcode in setOf(Opcode.IF_NEZ, Opcode.IF_EQZ) && (original[it] as OneRegisterInstruction).registerA == read.own
        }
        val empty = if (original[givesUp].opcode == Opcode.IF_NEZ) givesUp + 1 else {
            ControlFlow.of(render).normal[givesUp].single { it != givesUp + 1 }
        }
        assertEquals("$where: the render doesn't return without video data", Opcode.RETURN_OBJECT, original[empty].opcode)
        val redraws = ExtensionDex.classDef(REEL_BAR_REDRAW)
        val context = PatchContexts.of(
            (holders.filter { it.type == render.definingClass } + parents + pip + getter + extension + redraws).distinctBy { it.type })
        borrowsReelVideo(read, bar, redraw)
        assertUploadVideoId(where, context, render, media)
        assertWindowGate(where, context, parents, pip, render)
        val defer = firstReelDefer(read)
        assertNotNull("$where: expected first-reel defer store in scrubber render", defer)
        val deferAdded = 2
        val owner = context.mutableClassDefBy(render.definingClass)
        val patched = owner.methods.single { it.sameAs(render) }.code()
        val reread = if (read.registryGetter == null) 0 else 2
        val reportAdded = 5
        assertEquals("$where gains ten instructions", original.size + 3 + reread + deferAdded + reportAdded, patched.size)
        if (reread > 0) {
            assertEquals("$where: the registry isn't got again", read.registryGetter, patched[read.at + 1].reference())
            assertEquals("$where: from a static getter", Opcode.INVOKE_STATIC, patched[read.at + 1].opcode)
            assertEquals("$where: into the register the helper is handed", Opcode.MOVE_RESULT_OBJECT, patched[read.at + 2].opcode)
            assertEquals("$where: into the register the helper is handed", read.registry,
                (patched[read.at + 2] as OneRegisterInstruction).registerA)
        }
        val deferred = defer!!.at + 2 + reread + if (redraw.at < defer.at) reportAdded else 0
        assertEquals("$where: first-reel defer isn't handed to the extension", DEFER_FIRST_REEL_BAR, patched[deferred].reference())
        assertEquals("$where: with the equals result register", defer.register, (patched[deferred] as FiveRegisterInstruction).registerC)
        assertEquals("$where: and its answer kept in the same register", Opcode.MOVE_RESULT, patched[deferred + 1].opcode)
        assertEquals("$where: in the same register", defer.register, (patched[deferred + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: right ahead of the flag store", Opcode.IPUT_BOOLEAN, patched[deferred + 2].opcode)
        extensionHas(where, DEFER_FIRST_REEL_BAR)
        val reported = redraw.at + 2 + reread + if (defer.at < redraw.at) deferAdded else 0
        assertEquals("$where: the state isn't reported right after it's made", Opcode.MOVE_RESULT_OBJECT, patched[reported - 1].opcode)
        assertEquals("$where: in the register it's made in", redraw.state, (patched[reported - 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: by whether there's data", Opcode.IF_EQZ, patched[reported].opcode)
        assertEquals("$where: in the read's register", read.own, (patched[reported] as OneRegisterInstruction).registerA)
        assertEquals("$where: with a bar to draw", DRAWS_BAR, patched[reported + 1].reference())
        assertEquals("$where: or in which scope there's none", EMPTY_DRAW_IN, patched[reported + 3].reference())
        assertEquals("$where: not the scope the count is made in", redraw.scope, (patched[reported + 3] as RegisterRangeInstruction).startRegister)
        assertEquals("$where: and that there's none", DRAWS_NOTHING, patched[reported + 4].reference())
        for (told in listOf(reported + 1, reported + 4)) {
            assertEquals("$where: handed the state", redraw.state, (patched[told] as RegisterRangeInstruction).startRegister)
        }
        extensionHas(where, DRAWS_BAR)
        extensionHas(where, EMPTY_DRAW_IN)
        extensionHas(where, DRAWS_NOTHING)
        val stubs = context.mutableClassDefBy(REEL_BAR_REDRAW).methods
        assertEquals("$where: the screen isn't read from the scope", "${redraw.scopeClass}->${redraw.context}()Landroid/content/Context;",
            stubs.single { it.name == DRAWN_IN_STUB }.code()[1].reference())
        assertEquals("$where: the count isn't read from the state", "${redraw.stateClass}->getValue()Ljava/lang/Object;",
            stubs.single { it.name == DRAW_COUNT_STUB }.code()[1].reference())
        assertEquals("$where: or written to it", "${redraw.stateClass}->${redraw.write}(Ljava/lang/Object;)V",
            stubs.single { it.name == SET_DRAW_COUNT_STUB }.code()[1].reference())
        val keyed = bar.at + 2 + reread + deferAdded + reportAdded
        assertEquals("$where: the bar isn't handed to the key helper", bar.helper(read), patched[keyed].reference())
        assertEquals("$where: as the register it's returned in", bar.register, (patched[keyed] as RegisterRangeInstruction).startRegister)
        assertEquals("$where: the bar's return moved", Opcode.RETURN_OBJECT, patched[keyed + 1].opcode)
        val asked = read.at + 1 + reread
        val call = patched[asked] as FiveRegisterInstruction
        assertEquals("$where: the read isn't handed to the helper", read.helper, patched[asked].reference())
        assertEquals("$where: with the read, the registry and the video id", listOf(read.own, read.registry, read.video),
            listOf(call.registerC, call.registerD, call.registerE))
        assertEquals("$where: the helper's answer isn't kept", Opcode.MOVE_RESULT_OBJECT, patched[asked + 1].opcode)
        assertEquals("$where: in the read's register", read.own, (patched[asked + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: the render's own test moved", Opcode.IF_NEZ, patched[asked + 2].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode },
            patched.filterIndexed { at, _ -> at !in read.at + 1..asked + 1 && at !in deferred..deferred + 1 && at !in reported..reported + 4 && at != keyed }.map { it.opcode })
        // Only the built bar reaches the key helper. 588 also returns null through this return, by a jump that has to skip it.
        val patchedFlow = ControlFlow.of(owner.methods.single { it.sameAs(render) })
        assertEquals("$where: with no data the extension isn't told so", setOf(reported + 1, reported + 3), patchedFlow.normal[reported].toSet())
        assertEquals("$where: and Facebook's code goes on after either", listOf(reported + 5, reported + 5),
            listOf(reported + 2, reported + 4).map { patchedFlow.normal[it].single() })
        assertEquals("$where: something other than the bar's constructor reaches the key helper", setOf(keyed - 1),
            patched.indices.filter { keyed in patchedFlow.normal[it] }.toSet())
        val originalFlow = ControlFlow.of(render)
        assertEquals("$where: a jump onto Facebook's return no longer lands on it",
            original.indices.count { it != bar.at - 1 && bar.at in originalFlow.normal[it] },
            patched.indices.count { it != keyed && keyed + 1 in patchedFlow.normal[it] })

        val helper = owner.methods.single { it.name == REEL_VIDEO_HELPER }
        assertEquals("$where: the helper isn't the one called", read.helper,
            "${helper.definingClass}->${helper.name}(${helper.parameterTypes.joinToString("")})${helper.returnType}")
        assertTrue("$where: the helper is public and static",
            AccessFlags.PUBLIC.isSet(helper.accessFlags) && AccessFlags.STATIC.isSet(helper.accessFlags))
        val body = helper.code()
        assertEquals("$where: the viewer's own data isn't answered first", Opcode.IF_NEZ, body[0].opcode)
        assertEquals("$where: then the extension isn't asked", BORROWS_VIDEO, body[1].reference())
        val reads = body.mapNotNull { it.reference() }
        for (wanted in listOf(read.sessions, read.keyClass, read.keyVideo, read.sessionClass, read.videoData)) {
            assertTrue("$where: the helper's walk doesn't use $wanted", wanted in reads)
        }
        val flow = ControlFlow.of(helper)
        val returns = body.indices.filter { body[it].opcode == Opcode.RETURN_OBJECT }
        assertEquals("$where: the helper answers found data or what it was handed", 2, returns.size)
        assertTrue("$where: a no from the extension doesn't answer what it was handed",
            returns.last() in flow.normal[body.indexOfFirst { it.opcode == Opcode.IF_EQZ }])
        assertEquals("$where: found data isn't told to the extension as lent", LENT, body[returns.first() - 1].reference())
        extensionHas(where, BORROWS_VIDEO)
        extensionHas(where, LENT)

        val keyHelper = owner.methods.single { it.name == REEL_KEY_HELPER }
        assertEquals("$where: the key helper isn't the one called", bar.helper(read),
            "${keyHelper.definingClass}->${keyHelper.name}(${keyHelper.parameterTypes.joinToString("")})${keyHelper.returnType}")
        val keyBody = keyHelper.code()
        assertEquals("$where: the key helper doesn't read the bar's video data", bar.barData, keyBody[0].reference())
        assertEquals("$where: then ask the extension", SCRUBBER_KEY, keyBody[1].reference())
        assertEquals("$where: a key is set only when there is one", Opcode.IF_EQZ, keyBody[3].opcode)
        assertEquals("$where: through Litho's own setter", "${bar.component}->$SET_KEY", keyBody[4].reference())
        extensionHas(where, SCRUBBER_KEY)
    }

    private fun assertWindowGate(
        where: String,
        context: BytecodePatchContext,
        parents: List<ClassDef>,
        pip: List<ClassDef>,
        render: Method,
    ) {
        // A PiP expansion can rebuild this parent before the old fragment clears the window flag.
        // Verify the original skip now checks the extension's result and all other checks stay intact.
        val parent = parents.flatMap { it.methods }.single { method ->
            method.name == "render" && method.code().any { it.opcode == Opcode.NEW_INSTANCE && it.reference() == render.definingClass }
        }
        val before = parent.code()
        val after = context.mutableClassDefBy(parent.definingClass).methods.single { it.sameAs(parent) }.code()
        val suppress = "$PROGRESS_BAR->suppressForWindow(ZLjava/lang/Object;)Z"
        val call = after.indexOfFirst { it.reference() == suppress }
        assertTrue("$where: the PiP flag still skips the entire scrubber", call >= 2)
        // 591 tests the flag straight after reading it and keeps the account within the call's reach.
        val direct = after[call - 1].opcode == Opcode.SGET_BOOLEAN
        assertEquals("$where: the account goes to the call as it is", "-591." in where, direct)
        val at = if (direct) call - 1 else call - 2
        assertEquals(Opcode.SGET_BOOLEAN, before[at].opcode)
        assertTrue("$where: the flag isn't the one the PiP handler writes", pip.any { owner ->
            owner.methods.any { m -> m.implementation?.instructions?.any {
                it.opcode == Opcode.SPUT_BOOLEAN && it.reference() == before[at].reference()
            } == true }
        })
        val flag = (before[at] as OneRegisterInstruction).registerA
        val ask = after[call] as FiveRegisterInstruction
        assertEquals(listOf(2, flag), listOf(ask.registerCount, ask.registerC))
        val source = if (direct) {
            before[parent.writersReaching(at, ask.registerD).single()]
        } else {
            val copy = after[call - 1] as TwoRegisterInstruction
            assertEquals(Opcode.MOVE_OBJECT_FROM16, copy.opcode)
            assertEquals(copy.registerA, ask.registerD)
            val session = parent.writersReaching(at, copy.registerB).single()
            assertEquals(Opcode.MOVE_OBJECT_FROM16, before[session].opcode)
            assertEquals((before[session - 1] as TwoRegisterInstruction).registerA, (before[session] as TwoRegisterInstruction).registerB)
            assertEquals(Opcode.CONST_HIGH16, after[call + 2].opcode)
            assertEquals(copy.registerA, (after[call + 2] as OneRegisterInstruction).registerA)
            before[session - 1]
        }
        assertEquals(Opcode.IGET_OBJECT, source.opcode)
        assertEquals("Lcom/facebook/auth/usersession/FbUserSession;", ((source as ReferenceInstruction).reference as FieldReference).type)
        assertEquals(Opcode.MOVE_RESULT, after[call + 1].opcode)
        assertEquals(flag, (after[call + 1] as OneRegisterInstruction).registerA)
        val test = if (direct) call + 2 else call + 3
        assertEquals(Opcode.IF_NEZ, after[test].opcode)
        assertEquals(flag, (after[test] as OneRegisterInstruction).registerA)
        val skip = (after[test] as BuilderOffsetInstruction).target.location.index
        assertTrue("$where: this branch doesn't bypass the scrubber", after.subList(test + 1, skip).any {
            it.reference()?.startsWith("${render.definingClass}-><init>(") == true
        })
        assertEquals(before.map(::kind), (after.take(at + 1) + after.drop(call + 2)).map(::kind))
        extensionHas(where, suppress)
    }

    private fun assertUploadVideoId(where: String, context: BytecodePatchContext, render: Method, media: Int) {
        val signature = "(Ljava/lang/Object;)Ljava/lang/String;"
        extensionHas(where, "$PROGRESS_BAR->uploadVideoId$signature")
        val stub = context.mutableClassDefBy(PROGRESS_BAR).methods.single { it.name == "uploadVideoId" }.code()
        val helper = context.mutableClassDefBy(render.definingClass).methods.single { it.name == "hushfacebookUploadVideoId" }
        assertEquals("$where: the upload lookup is confined to the stub",
            "${render.definingClass}->${helper.name}$signature", stub.first().reference())
        assertEquals("$where: stub returns the result", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
            stub.take(3).map { it.opcode })
        val code = helper.code()
        val source = render.code()
        val calls = code.filter { it is FiveRegisterInstruction }.map { it.reference() }
        assertEquals("$where: exact story, attachment, media and ID reader",
            listOf(source[media - 6].reference(), source[media - 3].reference(), source[media].reference(),
                "Lcom/facebook/graphql/modelutil/BaseModelWithTree;->getCachedString(I)Ljava/lang/String;"), calls)
        assertTrue("$where: read the media ID", code.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == 3355 })
        val flow = ControlFlow.of(helper)
        val tests = code.indices.filter { code[it].opcode == Opcode.IF_EQZ }
        assertEquals("$where: check the model type and each nullable result", 4, tests.size)
        assertEquals(Opcode.INSTANCE_OF, code.first().opcode)
        assertTrue("$where: all missing values return null", tests.all { code.lastIndex - 1 in flow.normal[it] })
        assertEquals(0, (code[code.lastIndex - 1] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(Opcode.RETURN_OBJECT, code.last().opcode)
    }

    private fun extensionHas(where: String, descriptor: String) {
        val method = ExtensionDex.classDef(descriptor.substringBefore("->")).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == descriptor
        }
        assertTrue("$where: the extension has no $descriptor", method != null && AccessFlags.STATIC.isSet(method.accessFlags))
    }

    @Test
    fun `each declared build tells the extension of each reel hand-over and whether the light mount ran`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val looks = found.looks
        val base = found.progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val another = anotherVideo(base, barInfo(base, found.lengthChecks?.minimum).builder.returnType, handOver)
        val owner = holders.single { it.type == handOver.method.definingClass }
        val where = "$name: ${owner.type}->${handOver.method.name}"
        val original = handOver.method.code()
        // #120: past the id's test Facebook skips the reel the scrubber's bar info already holds, by the same id
        // the hook hands the extension, and otherwise binds the scrubber to the reel's player, which runs the
        // light mount the mount hook reports. 583 runs the mount inline instead.
        assertTrue("$where no longer reads the scrubber's bar info", original.drop(handOver.at).any { it.reference() == another.info })
        assertTrue("$where no longer reads the bar info's video id", original.drop(handOver.at).any { it.reference() == another.id })
        assertTrue("$where no longer compares the ids", original.drop(handOver.at).any {
            it.reference() == "Ljava/lang/String;->equals(Ljava/lang/Object;)Z"
        })
        val inline = another.mount.definingClass == owner.type && another.mount.sameAs(handOver.method)
        assertTrue("$where no longer binds the scrubber's player or runs the light mount", inline || original.drop(handOver.at).any { instruction ->
            val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            (instruction.opcode == Opcode.INVOKE_VIRTUAL || instruction.opcode == Opcode.INVOKE_VIRTUAL_RANGE) &&
                call != null && call.returnType == "V" &&
                // 585 binds the player through small calls on the scrubber itself (a start and a bind taking the
                // player's session) instead of one six-parameter call, and the mount sits in a method those reach.
                (call.parameterTypes.size == 6 || call.definingClass == base.type)
        })
        assertEquals("$where: the scrubber's holder field isn't a ${base.type}", base.type, handOver.scrubber.substringAfter(":"))

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.sameAs(handOver.method) }
        val live = RegisterLiveness.of(handOver.method).liveInto(handOver.at)
        method.checksHandOver(handOver)
        method.notesHandOver(handOver, looks, another)
        val patched = method.code()
        val at = handOver.at
        val end = handOver.end + 11
        assertEquals("$where gains twelve instructions", original.size + 12, patched.size)
        assertEquals("$where: Facebook's code up to the id's test stays", original.take(at).map { it.opcode },
            patched.take(at).map { it.opcode })
        assertEquals("$where: the hook's code",
            listOf(Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.CONST_4,
                Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC),
            patched.subList(at, at + 11).map { it.opcode })
        fun registers(index: Int) = (patched[index] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) }
        val scrubber = registers(at)[0]
        assertEquals("$where: the scrubber is taken off Facebook's holder", handOver.holder, registers(at)[1])
        assertEquals("$where: through the field Facebook reads it by", handOver.scrubber, patched[at].reference())
        assertEquals("$where: then its views holder", looks.viewsField, patched[at + 2].reference())
        assertEquals("$where: off the scrubber", scrubber, registers(at + 2)[1])
        val label = registers(at + 2)[0]
        assertEquals("$where: its bar info", another.info, patched[at + 4].reference())
        assertEquals("$where: off the scrubber too", scrubber, registers(at + 4)[1])
        val bar = registers(at + 4)[0]
        assertEquals("$where: no id without bar info", scrubber, (patched[at + 5] as OneRegisterInstruction).registerA)
        assertEquals("$where: and the info's video id", another.id, patched[at + 7].reference())
        assertEquals("$where: off the bar info, where the null was", listOf(scrubber, bar), registers(at + 7))
        assertEquals("$where: its bar", looks.barField, patched[at + 8].reference())
        assertEquals("$where: off the views holder, where the bar info was", listOf(bar, label), registers(at + 8))
        assertEquals("$where: its time label", looks.labelField, patched[at + 9].reference())
        assertEquals("$where: off the views holder, where it was", listOf(label, label), registers(at + 9))
        assertEquals("$where: the extension is asked", HANDS_OVER, patched[at + 10].reference())
        val ask = patched[at + 10] as FiveRegisterInstruction
        assertEquals("$where: with the label, the bar, the held id and the reel's id", listOf(4, label, bar, scrubber, handOver.shown),
            listOf(ask.registerCount, ask.registerC, ask.registerD, ask.registerE, ask.registerF))
        val locals = handOver.method.localRegisterCount()
        // A parameter only once the free locals run out, as on 584.
        val freeLocals = (0 until minOf(locals, 16)).count { it !in live }
        for (borrowed in setOf(scrubber, label, bar)) {
            assertTrue("$where: the hook writes v$borrowed, which isn't a low local or a parameter it needs",
                borrowed < 16 && (borrowed < locals || freeLocals < 3))
            assertTrue("$where: the hook borrows v$borrowed, which Facebook reads on", borrowed !in live)
        }
        assertEquals("$where: three registers borrowed", 3, setOf(scrubber, label, bar).size)
        assertEquals("$where: Facebook's test of the id comes right after the hook", original[at].opcode, patched[at + 11].opcode)
        val flow = ControlFlow.of(method)
        assertEquals("$where: a missing scrubber goes on to Facebook", setOf(at + 2, at + 11), flow.normal[at + 1].toSet())
        assertEquals("$where: a missing views holder goes on to Facebook", setOf(at + 4, at + 11), flow.normal[at + 3].toSet())
        assertEquals("$where: missing bar info asks with no id", setOf(at + 7, at + 8), flow.normal[at + 6].toSet())
        assertEquals("$where: something jumps past the hook", setOf(at + 1, at + 3, at + 10),
            patched.indices.filter { at + 11 in flow.normal[it] }.toSet())
        assertEquals("$where: something jumps onto the hook", setOf(at - 1), patched.indices.filter { at in flow.normal[it] }.toSet())

        assertEquals("$where: the extension is asked at the return", LEFT_ON_LAST_REEL, patched[end].reference())
        assertEquals("$where: with nothing", 0, (patched[end] as FiveRegisterInstruction).registerCount)
        assertEquals("$where: right before it", Opcode.RETURN_VOID, patched[end + 1].opcode)
        assertEquals("$where: something jumps past the return's hook", setOf(end - 1), patched.indices.filter { end in flow.normal[it] }.toSet())
        assertEquals("$where: Facebook's code from the id's test on stays", original.drop(at).map { it.opcode },
            (patched.subList(at + 11, end) + patched.drop(end + 1)).map { it.opcode })
        val reached = mutableSetOf(at)
        val queue = ArrayDeque(listOf(at))
        while (queue.isNotEmpty()) flow.normal[queue.removeFirst()].forEach { if (reached.add(it)) queue += it }
        assertEquals("$where: a way on from the hook returns without asking at the return", setOf(end + 1),
            reached.filter { patched[it].opcode == Opcode.RETURN_VOID }.toSet())
        // 589 jumps onto the return from before the trace when there's no scrubber; that way never handed over.
        assertEquals("$where: something past the hook jumps onto the return, past its ask", emptyList<Int>(),
            patched.indices.filter { it != end && it in reached && end + 1 in flow.normal[it] })
        extensionHas(where, HANDS_OVER)
        extensionHas(where, LEFT_ON_LAST_REEL)
    }

    @Test
    fun `each declared build tells the extension of each registry ask and of a reel with no scrubber`() = bundles { bundle ->
        val name = bundle.name
        val base = scrubber(bundle).progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val (returns, owner) = registry(bundle, handOver)
        val registry = returns.method
        val where = "$name: ${owner.type}->${registry.name}"
        val original = registry.code()
        // #120: a reel that froze with another reel's bar logged no hand-over, so the registry returned at
        // its hide flag or for want of a scrubber holder, both ahead of the hand-over's hook.
        assertTrue("$where: the flag's test isn't ahead of the holder's", returns.test < returns.noHolder)
        val handsOver = if (owner.type == handOver.method.definingClass && registry.sameAs(handOver.method)) handOver.at
            else original.indexOfFirst { it.calls(handOver.method) }
        assertTrue("$where: the holder's test isn't ahead of the hand-over", returns.noHolder < handsOver)
        val flagged = hidesFlag.getValue(Fixtures.versions().single { name.contains("-$it-") })
        assertEquals("$where: a hide flag", flagged, returns.hasFlag)
        // 585's Android 9 build returns there too when the player isn't the Reels one.
        val back = returns.test + 2
        val originalFlow = ControlFlow.of(registry)
        val earlier = original.indices.filter { it < returns.test && back in originalFlow.normal[it] }.toSet()
        if (!flagged) {
            // 589: the key is the registry's Integer parameter, and the flag's register a free local.
            val parameters = registry.parameterTypes.map(CharSequence::toString)
            assertEquals("$where: the reel's key is its Integer", registry.implementation!!.registerCount - parameters.size +
                parameters.indexOf("Ljava/lang/Integer;"), returns.key)
            val locals = registry.implementation!!.registerCount - parameters.size - 1
            assertTrue("$where: the flag's register is a low local", returns.flag < minOf(locals, 16))
            assertTrue("$where: that nothing reads on", returns.flag !in RegisterLiveness.of(registry).liveInto(returns.test))
            // 589's Android 9 build keeps the key in v23, past what the ask's invoke can name.
            assertEquals("$where: a copy of the key only past v15", returns.key > 15, returns.keyCopy != null)
            returns.keyCopy?.let { copy ->
                assertTrue("$where: the copy is another low local", copy < minOf(locals, 16) && copy != returns.flag)
                assertTrue("$where: that nothing reads on either", copy !in RegisterLiveness.of(registry).liveInto(returns.test))
            }
        }

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.sameAs(registry) }
        method.notesNoScrubber(returns)
        method.notesRegistryAsk(returns)
        val patched = method.code()
        val test = returns.test
        // With no flag the hook sets the flag's register to no first, and copies a key past v15 down.
        val set = (if (flagged) 0 else 1) + (if (returns.keyCopy != null) 1 else 0)
        val none = returns.noHolder + 1 + set
        assertEquals("$where gains its instructions", original.size + 4 + set, patched.size)
        if (!flagged) {
            assertEquals("$where: no hide flag", Opcode.CONST_4, patched[test].opcode)
            assertEquals("$where: in the flag's register", returns.flag, (patched[test] as OneRegisterInstruction).registerA)
            assertEquals("$where: as no", 0L, (patched[test] as NarrowLiteralInstruction).wideLiteral)
        }
        returns.keyCopy?.let { copy ->
            val move = patched[test + 1]
            assertEquals("$where: the key is copied down", Opcode.MOVE_OBJECT_FROM16, move.opcode)
            assertEquals("$where: from its register into the copy", listOf(copy, returns.key),
                listOf((move as TwoRegisterInstruction).registerA, move.registerB))
        }
        assertEquals("$where: the extension is asked at the flag's test", REGISTRY_ASKS, patched[test + set].reference())
        val ask = patched[test + set] as FiveRegisterInstruction
        assertEquals("$where: with the flag and the reel's key", listOf(2, returns.flag, returns.keyCopy ?: returns.key),
            listOf(ask.registerCount, ask.registerC, ask.registerD))
        assertEquals("$where: Facebook's test of the flag or the key comes right after", Opcode.IF_EQZ, patched[test + set + 1].opcode)
        assertEquals("$where: on its register", if (flagged) returns.flag else returns.key,
            (patched[test + set + 1] as OneRegisterInstruction).registerA)
        if (flagged) assertEquals("$where: Facebook's return after hiding every bar", Opcode.RETURN_VOID, patched[test + 3].opcode)
        assertEquals("$where: the holder's test is the hook's", Opcode.IF_NEZ, patched[none].opcode)
        assertEquals("$where: on the holder", returns.holder, (patched[none] as OneRegisterInstruction).registerA)
        assertEquals("$where: the extension is told there's no scrubber", NO_SCRUBBER, patched[none + 1].reference())
        assertEquals("$where: with nothing", 0, (patched[none + 1] as FiveRegisterInstruction).registerCount)
        // #120: the hand-over came too early for the scrubber's next load, so the extension keeps its arguments.
        assertEquals("$where: the extension gets the hand-over's arguments", MISSES_HAND_OVER, patched[none + 2].reference())
        val kept = patched[none + 2] as RegisterRangeInstruction
        val registers = registry.implementation!!.registerCount
        assertEquals("$where: all of them, the instance first", listOf(HAND_OVER_PARAMETERS + 1, registers - HAND_OVER_PARAMETERS - 1),
            listOf(kept.registerCount, kept.startRegister))
        assertEquals("$where: Facebook's test for a holder comes right after", Opcode.IF_EQZ, patched[none + 3].opcode)
        val flow = ControlFlow.of(method)
        assertEquals("$where: something jumps onto the ask", setOf(test - 1), patched.indices.filter { test in flow.normal[it] }.toSet())
        assertEquals("$where: something jumps onto the holder's hook", setOf(none - 1),
            patched.indices.filter { none in flow.normal[it] }.toSet())
        assertEquals("$where: a holder doesn't go straight on to Facebook's test", setOf(none + 1, none + 3), flow.normal[none].toSet())
        assertEquals("$where: something jumps onto Facebook's test for a holder", setOf(none, none + 2),
            patched.indices.filter { none + 3 in flow.normal[it] }.toSet())
        if (flagged) {
            assertEquals("$where: no holder no longer returns where the hide does", earlier + setOf(test + 2, none + 3),
                patched.indices.filter { test + 3 in flow.normal[it] }.toSet())
        } else {
            assertEquals("$where: no holder no longer returns", Opcode.RETURN_VOID,
                patched[flow.normal[none + 3].single { it != none + 4 }].opcode)
        }
        assertEquals("$where: Facebook's code changed", original.map(::kind),
            patched.indices.filterNot { it in test..test + set || it in none..none + 2 }.map { kind(patched[it]) })
        extensionHas(where, REGISTRY_ASKS)
        extensionHas(where, NO_SCRUBBER)
        extensionHas(where, MISSES_HAND_OVER)
    }

    @Test
    fun `each declared build tells the extension where the registry's hand-over stops short and keeps the ask`() = bundles { bundle ->
        val name = bundle.name
        val base = scrubber(bundle).progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val owner = holders.single { it.type == handOver.method.definingClass }
        val where = "$name: ${owner.type}->${handOver.method.name}"
        val original = handOver.method.code()
        val stops = shortStops(handOver)
        // #505: a feed video's reel bar stuck on the video before, the registry stopping for the next one with
        // no word, its player not made yet.
        assertEquals("$where: the id's stop isn't right after its test", handOver.at + 1, stops.noId)
        val player = stops.noPlayer - 1
        assertTrue("$where: the player's stop isn't past the id's", player > handOver.at)
        assertEquals("$where: the player's test reads a field right before", Opcode.IGET_OBJECT, original[player - 1].opcode)
        assertTrue("$where: past the player lookup for the reel's origin", original.subList(handOver.at, player).any { instruction ->
            ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.parameterTypes?.any { it.toString() == PLAYER_ORIGIN } == true
        })

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.sameAs(handOver.method) }
        method.notesShortStops(stops)
        val patched = method.code()
        val noId = stops.noId
        val noPlayer = stops.noPlayer + 1
        assertEquals("$where gains two instructions", original.size + 2, patched.size)
        assertEquals("$where: the extension is told the reel has no id", REGISTRY_NO_ID, patched[noId].reference())
        assertEquals("$where: the extension is told the reel has no player", REGISTRY_NO_PLAYER, patched[noPlayer].reference())
        for (hook in listOf(noId, noPlayer)) {
            assertEquals("$where: with nothing", 0, (patched[hook] as FiveRegisterInstruction).registerCount)
        }
        val flow = ControlFlow.of(method)
        assertEquals("$where: something jumps onto the id's hook", setOf(noId - 1), patched.indices.filter { noId in flow.normal[it] }.toSet())
        assertEquals("$where: something jumps onto the player's hook", setOf(noPlayer - 1),
            patched.indices.filter { noPlayer in flow.normal[it] }.toSet())
        val close = handOver.end + 1
        for (hook in listOf(noId, noPlayer)) {
            var index = hook
            val seen = mutableSetOf<Int>()
            while (index != close) {
                assertTrue("$where: the hook at $hook doesn't run straight on to the trace's close", seen.add(index))
                index = flow.normal[index].single()
            }
        }
        assertEquals("$where: the trace's close", original[handOver.end - 1].reference(), patched[close].reference())
        assertEquals("$where: Facebook's code changed", original.map(::kind),
            patched.indices.filterNot { it == noId || it == noPlayer }.map { kind(patched[it]) })

        val (returns, registryOwner) = registry(bundle, handOver)
        val registry = returns.method
        val registryWhere = "$name: ${registryOwner.type}->${registry.name}"
        val registryContext = PatchContexts.of(listOf(registryOwner))
        val asks = registryContext.mutableClassDefBy(registryOwner.type).methods.single { it.sameAs(registry) }
        asks.notesNoScrubber(returns)
        asks.notesRegistryAsk(returns)
        asks.keepsAsk(returns)
        val asked = asks.code()
        val test = returns.test
        assertEquals("$registryWhere: the extension keeps the registry's call first", ASKS_HAND_OVER, asked[test].reference())
        val kept = asked[test] as RegisterRangeInstruction
        val registers = registry.implementation!!.registerCount
        assertEquals("$registryWhere: with all its arguments, the instance first", listOf(HAND_OVER_PARAMETERS + 1, registers - HAND_OVER_PARAMETERS - 1),
            listOf(kept.registerCount, kept.startRegister))
        // With no hide flag (589) the flag's register is set to no in between, and a key past v15 copied down.
        val set = (if (returns.hasFlag) 0 else 1) + (if (returns.keyCopy != null) 1 else 0)
        assertEquals("$registryWhere: then it's told of the ask", REGISTRY_ASKS, asked[test + 1 + set].reference())
        assertEquals("$registryWhere: then Facebook's test of the flag or the key", Opcode.IF_EQZ, asked[test + 2 + set].opcode)
        assertEquals("$registryWhere: something jumps onto the kept call", setOf(test - 1),
            asked.indices.filter { test in ControlFlow.of(asks).normal[it] }.toSet())
        extensionHas(where, REGISTRY_NO_ID)
        extensionHas(where, REGISTRY_NO_PLAYER)
        extensionHas(registryWhere, ASKS_HAND_OVER)
    }

    @Test
    fun `each declared build reports a scrubber's load and keeps a newer holder past an older unload`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val base = found.progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val returns = registry(bundle, handOver).returns
        val another = anotherVideo(base, barInfo(base, found.lengthChecks?.minimum).builder.returnType, handOver)
        val load = scrubberLoad(base, another, returns)
        val clear = holderClear(base, returns)
        assertTrue("$name: the load's trace is gone", load.method.code().any {
            (it as? ReferenceInstruction)?.reference?.let { ref -> (ref as? StringReference)?.string } == SCRUBBER_LOAD
        })
        val context = PatchContexts.of(listOf(base))

        // #120: a scrubber took a reel through its load, with no hand-over and no light mount, and the hold
        // on its bar never ended.
        val loading = context.mutableClassDefBy(base.type).methods.single { it.sameAs(load.method) }
        var where = "$name: ${base.type}->${loading.name}"
        val loadCode = loading.code()
        val live = RegisterLiveness.of(load.method).liveInto(load.at)
        loading.reportsLoad(found.looks, load, another)
        val loaded = loading.code()
        assertEquals("$where: the hook's code",
            listOf(Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT,
                Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC),
            loaded.subList(load.at, load.at + 7).map { it.opcode })
        assertEquals("$where: the bar info is stored right before", another.info, loadCode[load.at - 1].reference())
        assertEquals("$where: the reel's id off that bar info", another.id, loaded[load.at].reference())
        assertEquals("$where: from the register stored", load.info, (loaded[load.at] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the views holder", found.looks.viewsField, loaded[load.at + 2].reference())
        assertEquals("$where: the time label", found.looks.labelField, loaded[load.at + 4].reference())
        assertEquals("$where: the extension is told", LOADS, loaded[load.at + 6].reference())
        val told = loaded[load.at + 6] as FiveRegisterInstruction
        val borrowed = listOf(told.registerC, told.registerD, told.registerE)
        assertEquals("$where: with the label, scrubber and reel", 3, told.registerCount)
        for (register in borrowed) {
            assertTrue("$where: the hook borrows v$register, which Facebook reads on", register !in live)
            assertTrue("$where: the hook writes v$register, which isn't a low local", register < minOf(loading.localRegisterCount(), 16))
        }
        assertEquals("$where: a missing views holder goes on to Facebook", setOf(load.at + 4, load.at + 7),
            ControlFlow.of(loading).normal[load.at + 3].toSet())
        // 589's onLoad has a goto the hook pushes past a plain goto's reach.
        assertEquals("$where: Facebook's code changed", loadCode.kinds(),
            (loaded.take(load.at) + loaded.drop(load.at + 7)).kinds())

        // #120: an older scrubber unloading late cleared the default holder of the one that loaded after it.
        val unloading = context.mutableClassDefBy(base.type).methods.single { it.sameAs(clear.method) }
        where = "$name: ${base.type}->${unloading.name}"
        val unloadCode = unloading.code()
        val liveThere = RegisterLiveness.of(clear.method).liveInto(clear.store) + RegisterLiveness.of(clear.method).liveInto(clear.store + 1)
        val cleared = (unloadCode[clear.store] as TwoRegisterInstruction).registerA
        val nulled = clear.method.writersReaching(clear.store, cleared).map { unloadCode[it] }.single()
        assertEquals("$where: what the store clears with", Opcode.CONST_4 to 0, nulled.opcode to (nulled as NarrowLiteralInstruction).narrowLiteral)
        unloading.keepsNewerHolder(clear, load, returns)
        val unloaded = unloading.code()
        val at = clear.store
        assertEquals("$where: the hook's code",
            listOf(Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            unloaded.subList(at, at + 6).map { it.opcode })
        assertEquals("$where: what the registry holds", returns.defaultHolder, unloaded[at].reference())
        assertEquals("$where: off the registry", clear.registry, (unloaded[at] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the scrubber's own holder", load.ownHolder, unloaded[at + 2].reference())
        assertEquals("$where: the extension is asked", KEEPS_DEFAULT_HOLDER, unloaded[at + 3].reference())
        assertEquals("$where: Facebook's clear follows", Opcode.IPUT_OBJECT to returns.defaultHolder, unloaded[at + 6].opcode to unloaded[at + 6].reference())
        assertEquals("$where: a yes skips only the clear", setOf(at + 6, at + 7), ControlFlow.of(unloading).normal[at + 5].toSet())
        val asked = unloaded[at + 3] as FiveRegisterInstruction
        for (register in listOf(asked.registerC, asked.registerD)) {
            assertTrue("$where: the hook borrows v$register, which Facebook reads on", register !in liveThere)
        }
        assertEquals("$where: Facebook's code changed", unloadCode.kinds(),
            (unloaded.take(at) + unloaded.drop(at + 6)).kinds())
        extensionHas(where, LOADS)
        extensionHas(where, KEEPS_DEFAULT_HOLDER)
    }

    @Test
    fun `each declared build reports the light mount and asks the extension for each look first`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val looks = found.looks
        val base = found.progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val another = anotherVideo(base, barInfo(base, found.lengthChecks?.minimum).builder.returnType, reelHandOver(holders, base.type))
        // Up to 582 the mount is the base's own, on 583 the Reels scrubber registry's hand-over runs it inline.
        val owner = if (another.mount.definingClass == base.type) base else holders.single { it.type == another.mount.definingClass }
        val context = PatchContexts.of(listOf(base, owner).distinctBy { it.type })

        val mount = context.mutableClassDefBy(owner.type).methods.single { it.sameAs(another.mount) }
        var where = "$name: ${owner.type}->${mount.name}"
        val mountCode = mount.code()
        val start = another.start
        val live = RegisterLiveness.of(another.mount).liveInto(start)
        mount.reportsMount(looks, another)
        val mounted = mount.code()
        assertEquals("$where: the hook's code",
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16,
                Opcode.INVOKE_STATIC),
            mounted.subList(start, start + 6).map { it.opcode })
        assertEquals("$where: the mount starts at its trace", SCRUBBER_LIGHT_MOUNT,
            (mountCode[start] as? ReferenceInstruction)?.reference?.let { (it as? StringReference)?.string })
        assertEquals("$where: from the scrubber", another.scrubber, (mounted[start] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the views holder", looks.viewsField, mounted[start + 1].reference())
        assertEquals("$where: the time label", looks.labelField, mounted[start + 3].reference())
        assertEquals("$where: the scrubber itself", another.scrubber, (mounted[start + 4] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the extension is told", MOUNTS, mounted[start + 5].reference())
        val told = mounted[start + 5] as FiveRegisterInstruction
        val borrowed = listOf((mounted[start + 3] as TwoRegisterInstruction).registerA, (mounted[start + 4] as TwoRegisterInstruction).registerA)
        assertEquals("$where: with the label and the scrubber", listOf(2) + borrowed, listOf(told.registerCount, told.registerC, told.registerD))
        for (register in borrowed) {
            assertTrue("$where: the hook writes v$register, which isn't a low local", register < minOf(mount.localRegisterCount(), 16))
            assertTrue("$where: the hook borrows v$register, which Facebook reads on", register !in live)
        }
        assertEquals("$where: Facebook's code stays", mountCode.kinds(),
            (mounted.take(start) + mounted.drop(start + 6)).kinds())
        assertEquals("$where: a missing views holder goes on to Facebook", setOf(start + 3, start + 6),
            ControlFlow.of(mount).normal[start + 2].toSet())
        val mountFlow = ControlFlow.of(another.mount)
        assertEquals("$where: something jumps onto the mount's trace", emptySet<Int>(),
            mountCode.indices.filter { it != start - 1 && start in mountFlow.normal[it] }.toSet())

        val selector = lookSelector(base, looks)
        val method = context.mutableClassDefBy(base.type).methods.single { it.sameAs(selector) }
        where = "$name: ${base.type}->${selector.name}"
        val original = method.code()
        method.countsLook()
        method.asksLook(looks)
        val patched = method.code()
        val look = method.implementation!!.registerCount - 1
        assertEquals("$where: the hook's code",
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16,
                Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.MOVE_OBJECT_FROM16),
            patched.take(8).map { it.opcode })
        assertEquals("$where: the look is read", look, (patched[4] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the extension is asked", LOOK_FOR, patched[5].reference())
        val ask = patched[5] as FiveRegisterInstruction
        assertEquals("$where: with the label and the look", listOf(2, (patched[3] as TwoRegisterInstruction).registerA,
            (patched[4] as TwoRegisterInstruction).registerA), listOf(ask.registerCount, ask.registerC, ask.registerD))
        assertEquals("$where: its answer replaces the look", look, (patched[7] as TwoRegisterInstruction).registerA)
        assertEquals("$where: then the look is counted", COUNTS_LOOK, patched[8].reference())
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(9).map { it.opcode })
        assertEquals("$where: a missing views holder goes on with the look as asked", setOf(3, 8),
            ControlFlow.of(method).normal[2].toSet())
        // The selector returns on a null look before anything else, so a dropped look changes nothing of Facebook's.
        val nullCheck = original.indexOfFirst { it.opcode == Opcode.IF_EQZ && (it as OneRegisterInstruction).registerA == look }
        assertTrue("$where no longer tests the look for null first", nullCheck in 0..2 &&
            original.take(nullCheck).none { it.opcode.name.startsWith("invoke") || it.opcode.name.startsWith("if-") })
        val selectorFlow = ControlFlow.of(selector)
        val onNull = selectorFlow.normal[nullCheck].single { it != nullCheck + 1 }
        val returnsOnNull = nullLookReturns.getValue(Fixtures.versions().single { name.contains("-$it-") })
        assertEquals("$where no longer returns on a null look", returnsOnNull, original[onNull].opcode == Opcode.RETURN_VOID)
        if (!returnsOnNull) {
            // 589 inlines the scrubber's own tail after the base's part (LX/0A4V;->A1U 93): a null look goes
            // there, where a look the bar already has goes too, so a dropped look is that look again.
            assertEquals("$where: a null look goes where the look the bar has does", 1, original.indices.count { at ->
                original[at].opcode == Opcode.IF_EQ && onNull in selectorFlow.normal[at] &&
                    (original[at] as TwoRegisterInstruction).let { look in listOf(it.registerA, it.registerB) }
            })
        }
        extensionHas(where, MOUNTS)
        extensionHas(where, LOOK_FOR)
    }

    /**
     * #120: the update stops for good when it can't draw a reel yet, and after a fast double swipe
     * nothing of Facebook's may start it again, so the extension runs it again until the reel draws.
     * The stub it calls runs the base's own progress update, and that update moves the bar and
     * schedules its next run once it finds the reel's position and length.
     */
    @Test
    fun `each declared build lets the extension run the scrubber's progress update again`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val progress = found.progress
        val base = progress.base
        val where = "$name: ${base.type}->${progress.update.name}"
        checkUpdateAgain(progress)
        // 585's Android 9 build schedules it in the body the update runs.
        val update = progress.update.code() + progress.body.code()
        assertTrue("$where no longer schedules its next run", update.any {
            val call = (it as? ReferenceInstruction)?.reference as? MethodReference
            it.opcode == Opcode.INVOKE_STATIC && call?.definingClass == base.type && call.returnType == "V" &&
                call.parameterTypes.map(CharSequence::toString) == listOf(base.type, "J")
        })

        val context = PatchContexts.of(listOf(base, ExtensionDex.classDef(PROGRESS_BAR)))
        fillUpdateAgain(progress)
        val stub = context.mutableClassDefBy(PROGRESS_BAR).methods.single(::isUpdateAgainStub).code()
        assertEquals("$where: the stub's code", listOf(Opcode.CHECK_CAST, Opcode.INVOKE_STATIC, Opcode.RETURN_VOID),
            stub.map { it.opcode })
        assertEquals("$where: the scrubber is cast to the base", base.type, stub[0].reference())
        assertEquals("$where: the stub runs the update", "${base.type}->${progress.update.name}(${base.type})V", stub[1].reference())
        val call = stub[1] as FiveRegisterInstruction
        assertEquals("$where: on the scrubber it's handed", listOf(1, (stub[0] as OneRegisterInstruction).registerA),
            listOf(call.registerCount, call.registerC))
        extensionHas(where, "$PROGRESS_BAR->$UPDATE_AGAIN_STUB(Ljava/lang/Object;)V")
    }

    /**
     * #426: a scrubber that loads while any list counts as scrolling is marked as hidden for the
     * scroll, and its progress update returns on that mark until the base's setter clears it, which
     * Facebook runs only as a scroll ends. After a tap on a feed reel and a quick swipe one list never
     * reported its end, so the time sat at 0:00. The extension's stub clears a mark it finds with the
     * same setter, and Facebook's setter schedules the update again.
     */
    @Test
    fun `each declared build lets the extension end a scroll the scrubber is still hidden for`() = bundles { bundle ->
        val name = bundle.name
        val progress = scrubber(bundle).progress
        val base = progress.base
        val where = "$name: ${base.type}->${progress.body.name}"
        val scroll = scrollHide(progress) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        assertEquals("$where: the state field is the base's own", base.type, scroll.state.substringBefore("->"))
        assertEquals("$where: the flag is the state's", scroll.stateType, scroll.flag.substringBefore("->"))
        assertTrue("$where: the flag is a boolean", scroll.flag.endsWith(":Z"))
        // The update returns on the flag: its if-nez skips to a return.
        val body = progress.body.code()
        val read = body.indexOfFirst { it.opcode == Opcode.IGET_BOOLEAN && it.reference() == scroll.flag }
        assertEquals("$where: the flag is tested right after it's read", Opcode.IF_NEZ, body[read + 1].opcode)
        // The setter writes the flag from its argument: it builds a state and never reads the old flag.
        val setter = scroll.setter.code()
        assertTrue("$where: ${scroll.setter.name} doesn't build a new state", setter.any {
            (it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                (it.reference() ?: "").startsWith("${scroll.stateType}->") &&
                (it.reference() ?: "").endsWith(")${scroll.stateType}")
        })

        val named = setOf(base.type, scroll.stateType, scroll.value.substringBefore("->"))
        val classes = FixtureDex.classes(bundle, named)
        checkEndScroll(progress, scroll) { classes[it] }
        val context = PatchContexts.of(classes.values.filterNot { it.type == base.type } + base + ExtensionDex.classDef(PROGRESS_BAR))
        fillEndScroll(progress, scroll)
        // d8 leaves the stub no local of its own, so it hands the scrubber to a helper on the base and
        // returns the helper's answer from its parameter's register.
        val stubMethod = context.mutableClassDefBy(PROGRESS_BAR).methods.single(::isEndScrollStub)
        val stub = stubMethod.code()
        val helperName = "${base.type}->$END_SCROLL_HELPER(Ljava/lang/Object;)Z"
        assertEquals("$where: the stub calls the helper", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.RETURN),
            stub.take(3).map { it.opcode })
        assertEquals("$where: the stub calls the helper", helperName, stub[0].reference())
        val parameter = stubMethod.implementation!!.registerCount - 1
        assertEquals("$where: with the scrubber it's handed", listOf(1, parameter),
            (stub[0] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })
        assertEquals("$where: and returns the helper's answer", listOf(parameter, parameter),
            listOf((stub[1] as OneRegisterInstruction).registerA, (stub[2] as OneRegisterInstruction).registerA))

        val helperMethod = context.mutableClassDefBy(base.type).methods.single { it.name == END_SCROLL_HELPER }
        assertTrue("$where: the helper is public static",
            AccessFlags.PUBLIC.isSet(helperMethod.accessFlags) && AccessFlags.STATIC.isSet(helperMethod.accessFlags))
        val helper = helperMethod.code()
        assertEquals("$where: the helper's code", listOf(
            Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST,
            Opcode.IGET_BOOLEAN, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.INVOKE_VIRTUAL, Opcode.CONST_4, Opcode.RETURN,
            // False, for a scrubber that isn't marked.
            Opcode.CONST_4, Opcode.RETURN,
        ), helper.map { it.opcode })
        assertEquals("$where: the scrubber is cast to the base", base.type, helper[0].reference())
        assertEquals("$where: the state is read from the scrubber", scroll.state, helper[1].reference())
        assertEquals("$where: the state is cast to its class", scroll.stateType, helper[4].reference())
        assertEquals("$where: the helper tests the scroll's flag", scroll.flag, helper[5].reference())
        assertEquals("$where: the helper runs the setter", "${base.type}->${scroll.setter.name}(Z)V", helper[8].reference())
        assertEquals("$where: with false", 0, (helper[7] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: and answers true", 1, (helper[9] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: or false", 0, (helper[11] as NarrowLiteralInstruction).narrowLiteral)
        val call = helper[8] as FiveRegisterInstruction
        assertEquals("$where: on the scrubber it's handed", (helper[0] as OneRegisterInstruction).registerA, call.registerC)
        extensionHas(where, "$PROGRESS_BAR->$END_SCROLL_STUB(Ljava/lang/Object;)Z")
    }

    /**
     * #120: a press stops the scrubber's update, and on a bar that takes a touch anywhere only a seek
     * starts it again, so a tap in the kept look froze the bar and its time. The bar's release tells the
     * extension first thing, with the scrubber and the bar, so it can run the update again.
     */
    @Test
    fun `dragging a kept reel skips interim player seeks but keeps the preview and release`() = bundles { bundle ->
        val base = scrubber(bundle).progress.base
        val listeners = mutableListOf<ClassDef>()
        val request = seekRequestOf(bundle)
        val checks = mutableListOf<LiveSeekCheck>()
        FixtureDex.forEach(bundle) { dex ->
            dex.classes.filterTo(listeners) { SEEK_BAR_LISTENER in it.interfaces }
            if (dex.stringSection.any { it == request.type }) {
                for (clazz in dex.classes) {
                    if (!clazz.type.startsWith(EXTENSION_CLASSES)) checks += liveSeekChecks(clazz, request)
                }
            }
        }
        val check = checks.single()
        val release = barRelease(listeners, base.type)
        val listener = listeners.single { it.type == release.method.definingClass }
        val context = PatchContexts.of(listOf(listener))
        val patched = context.mutableClassDefBy(listener.type)
        val progress = patched.methods.single { it.name == "onProgressChanged" }
        val old = progress.code()
        val originalRelease = release.method.code()
        progress.releaseOnly(release, check)
        val now = progress.code()
        val hook = "$PROGRESS_BAR->seekOnRelease(Z)Z"
        val calls = now.indices.filter { now[it].reference() == hook }
        assertEquals("${bundle.name}: both routes still seek while dragging", 2, calls.size)
        for (at in calls) {
            assertEquals(check.live.toString(), now[at - 2].reference())
            assertEquals(Opcode.MOVE_RESULT, now[at - 1].opcode)
            assertEquals(Opcode.MOVE_RESULT, now[at + 1].opcode)
            assertEquals(Opcode.IF_NEZ, now[at + 2].opcode)
            val original = now[at + 3]
            assertEquals(Opcode.INVOKE_VIRTUAL, original.opcode)
            val to = (original as ReferenceInstruction).reference as MethodReference
            assertTrue(to.definingClass.startsWith("LX/"))
            assertEquals(listOf("I"), to.parameterTypes.map(CharSequence::toString))
            assertEquals("V", to.returnType)
            assertEquals(at + 4, (now[at + 2] as BuilderOffsetInstruction).target.location.index)
            assertEquals(Opcode.IF_EQZ, now[at - 3].opcode)
            assertEquals(at + 3, (now[at - 3] as BuilderOffsetInstruction).target.location.index)
        }
        val injected = calls.flatMap { (it - 4)..(it + 2) }.toSet()
        assertEquals(old.map(::kind), now.filterIndexed { i, _ -> i !in injected }.map(::kind))
        assertEquals(originalRelease.map(::kind), patched.methods.single { it.sameAs(release.method) }.code().map(::kind))
        extensionHas(bundle.name, hook)
    }

    @Test
    fun `each declared build tells the extension when the bar is let go`() = bundles { bundle ->
        val name = bundle.name
        val base = scrubber(bundle).progress.base
        val listeners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(listeners) { SEEK_BAR_LISTENER in it.interfaces } }
        val release = barRelease(listeners, base.type)
        val owner = release.method.definingClass
        val where = "$name: $owner->${release.method.name}"
        val original = release.method.code()
        assertTrue("$where no longer reads the scrubber", original.any { it.opcode == Opcode.IGET_OBJECT && it.reference() == release.scrubber })
        assertTrue("$where no longer restarts the update from its seek", original.any {
            val call = (it as? ReferenceInstruction)?.reference as? MethodReference
            it.opcode == Opcode.INVOKE_STATIC && call?.definingClass == base.type && call.returnType == "V" &&
                call.parameterTypes.map(CharSequence::toString) == listOf(base.type, "J")
        })

        val context = PatchContexts.of(listeners.filter { it.type == owner })
        val method = context.mutableClassDefBy(owner).methods.single { it.sameAs(release.method) }
        method.reportsBarRelease(release)
        val patched = method.code()
        assertEquals("$where: the hook's code", listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC),
            patched.take(4).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(4).map { it.opcode })
        val parameters = method.implementation!!.registerCount - 2
        val scrubberRead = patched[0] as TwoRegisterInstruction
        assertEquals("$where: the scrubber is read from p0", parameters, scrubberRead.registerB)
        assertEquals("$where: through the listener's field", release.scrubber, patched[1].reference())
        val read = patched[1] as TwoRegisterInstruction
        assertEquals("$where: on the copy of p0", listOf(scrubberRead.registerA, scrubberRead.registerA), listOf(read.registerA, read.registerB))
        val barRead = patched[2] as TwoRegisterInstruction
        assertEquals("$where: the bar is read from p1", parameters + 1, barRead.registerB)
        assertEquals("$where: the extension hears it", BAR_RELEASED, patched[3].reference())
        val call = patched[3] as FiveRegisterInstruction
        assertEquals("$where: with the scrubber and the bar", listOf(2, read.registerA, barRead.registerA),
            listOf(call.registerCount, call.registerC, call.registerD))
        assertTrue("$where: the hook writes past the locals", maxOf(read.registerA, barRead.registerA) < method.localRegisterCount())
        extensionHas(where, BAR_RELEASED)
    }

    private fun List<Instruction>.kinds() = filter { it.opcode != Opcode.NOP }.map {
        if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode
    }

    private fun seekRequestOf(bundle: File) =
        seekRequest(FixtureDex.classesHolding(bundle, SEEK_REQUEST_FORMAT).filterNot { it.type.startsWith(EXTENSION_CLASSES) })

    private fun ClassDef.own(call: MethodReference): Method = methods.single {
        it.name == call.name && it.returnType == call.returnType &&
            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
    }

    /**
     * #482: the bar's release builds the player's seek request, with false for the flag the seek
     * handler skips a seek on, and right after it the extension gets the request, so the handler's
     * live check can tell this bar's seek from any other.
     */
    @Test
    fun `each declared build tells the extension of the reel bar's seek request`() = bundles { bundle ->
        val name = bundle.name
        val base = scrubber(bundle).progress.base
        val listeners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(listeners) { SEEK_BAR_LISTENER in it.interfaces } }
        val release = barRelease(listeners, base.type)
        val request = seekRequestOf(bundle)
        val owner = release.method.definingClass
        val where = "$name: $owner->${release.method.name}"
        assertEquals("$where: the request's trigger", "${request.type}->${request.trigger.name}:${request.trigger.type}", request.trigger.toString())
        val original = release.method.code()
        val (at, register) = scrubberSeekSite(release.method, request)
        val init = original[at] as FiveRegisterInstruction
        assertEquals("$where: the request takes the trigger, the position and the flag", listOf(4, register), listOf(init.registerCount, init.registerC))
        val flags = release.method.writersReaching(at, init.registerF)
        assertTrue("$where: the request's flag, which the handler skips a seek on, isn't always false", flags.isNotEmpty() && flags.all {
            it >= 0 && original[it].opcode == Opcode.CONST_4 && (original[it] as NarrowLiteralInstruction).narrowLiteral == 0
        })

        val context = PatchContexts.of(listeners.filter { it.type == owner })
        val method = context.mutableClassDefBy(owner).methods.single { it.sameAs(release.method) }
        method.reportsBarRelease(release)
        method.reportsScrubberSeek(request)
        val patched = method.code().drop(4)
        assertEquals("$where: the hook follows the request's constructor", request.init, patched[at].reference())
        assertEquals("$where: the hook's code", Opcode.INVOKE_STATIC, patched[at + 1].opcode)
        assertEquals("$where: the extension hears of the request", SCRUBBER_SEEK, patched[at + 1].reference())
        val call = patched[at + 1] as FiveRegisterInstruction
        assertEquals("$where: on the request and its target in milliseconds", listOf(2, register, init.registerE),
            listOf(call.registerCount, call.registerC, call.registerD))
        assertEquals("$where: Facebook's code stays", original.kinds(), patched.filterIndexed { index, _ -> index != at + 1 }.kinds())
        extensionHas(where, SCRUBBER_SEEK)
        extensionHas(where, EXACT_SEEK)
    }

    /**
     * #482: the seek handler skips a seek on a live video unless the player was marked rewound, which
     * the reel bar never does. In front of the skip the extension gets the check's answer, the request
     * and the player, and its answer takes the check's place. The player's live latency setter is the
     * one that marks it, writing what the player's own seek checks on a live video.
     */
    @Test
    fun `each declared build lets the reel bar seek a live video`() = bundles { bundle ->
        val name = bundle.name
        val request = seekRequestOf(bundle)
        val checks = mutableListOf<LiveSeekCheck>()
        val holders = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.stringSection.none { it == request.type }) return@forEach
            for (classDef in dex.classes) {
                if (classDef.type.startsWith(EXTENSION_CLASSES) || liveSeekChecks(classDef, request).isEmpty()) continue
                val copy = ImmutableClassDef.of(classDef)
                holders += copy
                checks += liveSeekChecks(copy, request)
            }
        }
        assertEquals("$name: the seek handlers skipping a live video's ${request.type}", 1, checks.size)
        val check = checks.single()
        val where = "$name: ${check.method.definingClass}->${check.method.name}"
        checkLiveSeekThrough(check)
        val code = check.method.code()
        assertEquals("$where: the seek is the player's", check.live.definingClass, check.seek.definingClass)
        assertEquals("$where: the seek reads the request the hook is handed", check.request, (code[check.at + 1] as TwoRegisterInstruction).registerB)

        val classes = FixtureDex.classes(bundle, setOf(check.live.definingClass, VIDEO_PLAYER_PARAMS))
        val player = classes.getValue(check.live.definingClass)
        val liveNow = liveNowField(classes.getValue(VIDEO_PLAYER_PARAMS))
        val rewind = liveRewind(player, check, liveNow)
        // The player's seek skips a live video too, unless a check of its own reads what the setter writes.
        val seek = player.own(check.seek)
        val gate = player.own(seek.code().mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .single { it.definingClass == player.type })
        val gateCode = gate.code()
        assertTrue("$where: the player's seek no longer reads $liveNow", gateCode.any { it.opcode == Opcode.IGET_BOOLEAN && it.reference() == liveNow.toString() })
        val rewound = player.own(gateCode.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .single { it.definingClass == player.type && it.returnType == "Z" && it.parameterTypes.isEmpty() })
        val flag = rewound.code().mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
            .single { it.definingClass == player.type }
        assertTrue("$where: ${player.type}->${rewind.setter.name} doesn't write $flag, which the player's seek checks",
            rewind.setter.code().any { it.opcode == Opcode.IGET_OBJECT && it.reference() == flag.toString() })

        val holder = holders.single { it.type == check.method.definingClass }
        val context = PatchContexts.of(listOf(holder))
        val method = context.mutableClassDefBy(holder.type).methods.single { it.sameAs(check.method) }
        method.letsLiveSeekThrough(check)
        val patched = method.code()
        assertEquals("$where: the hook's code", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            patched.subList(check.at, check.at + 3).map { it.opcode })
        assertEquals("$where: the extension answers", LIVE_SEEK_REFUSED, patched[check.at].reference())
        val call = patched[check.at] as FiveRegisterInstruction
        assertEquals("$where: with the check's answer, the request and the player", listOf(3, check.refused, check.request, check.player),
            listOf(call.registerCount, call.registerC, call.registerD, call.registerE))
        assertEquals("$where: in place of the check's", check.refused, (patched[check.at + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code stays", code.kinds(), (patched.take(check.at) + patched.drop(check.at + 2)).kinds())

        val stubs = PatchContexts.of(listOf(ExtensionDex.classDef(PROGRESS_BAR)))
        fillLiveRewound(rewind)
        val stub = stubs.mutableClassDefBy(PROGRESS_BAR).methods.single(::isLiveRewoundStub).code()
        assertEquals("$where: the stub's code", listOf(Opcode.CHECK_CAST, Opcode.INVOKE_VIRTUAL, Opcode.RETURN_VOID), stub.map { it.opcode })
        assertEquals("$where: the player is cast to its class", player.type, stub[0].reference())
        assertEquals("$where: the stub runs the setter", "${player.type}->${rewind.setter.name}(Z)V", stub[1].reference())
        val set = stub[1] as FiveRegisterInstruction
        assertEquals("$where: on the player and the flag it's handed", listOf(2, 0, 1), listOf(set.registerCount, set.registerC, set.registerD))
        extensionHas(where, LIVE_SEEK_REFUSED)
        extensionHas(where, "$PROGRESS_BAR->$LIVE_REWOUND_STUB(Ljava/lang/Object;Z)V")

        // The scrubber search results open a live video with sends its bar's seek straight to the gate
        // the player's seek hands on to, past the handler, so the hook goes in front of the gate's ask.
        val liveGate = liveGate(player, check, liveNow, rewind)
        val atGate = "$name: ${player.type}->${liveGate.method.name}"
        assertEquals("$atGate: the gate is the player's seek's own", gate.name, liveGate.method.name)
        val gateStock = liveGate.method.code()
        assertEquals("$atGate: a no to the ask returns without the seek",
            listOf(Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT, Opcode.IF_NEZ, Opcode.RETURN_VOID),
            gateStock.subList(liveGate.at, liveGate.at + 4).map { it.opcode })
        assertEquals("$atGate: the ask is the rewound check", rewound.name, ((gateStock[liveGate.at] as ReferenceInstruction).reference as MethodReference).name)
        val players = PatchContexts.of(listOf(ImmutableClassDef.of(player)))
        val gateMethod = players.mutableClassDefBy(player.type).methods.single { it.sameAs(liveGate.method) }
        gateMethod.rewindsForTheBar(liveGate)
        val gatePatched = gateMethod.code()
        assertEquals("$atGate: the extension hears of the seek", LIVE_BAR_SEEK, gatePatched[liveGate.at].reference())
        val heard = gatePatched[liveGate.at] as FiveRegisterInstruction
        val self = liveGate.method.implementation!!.registerCount - 4
        assertEquals("$atGate: with the trigger and the player", listOf(2, self + 1, self),
            listOf(heard.registerCount, heard.registerC, heard.registerD))
        assertEquals("$atGate: right in front of the ask", gateStock[liveGate.at].reference(), gatePatched[liveGate.at + 1].reference())
        assertEquals("$atGate: Facebook's code stays", gateStock.kinds(), gatePatched.filterIndexed { index, _ -> index != liveGate.at }.kinds())
        extensionHas(atGate, LIVE_BAR_SEEK)

        // Search results open some live videos with settings that say they aren't live, so the player's
        // conversion of the seek position skips the engine's live offset unless its flag is set.
        val shift = liveShift(player, check) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        val conversion = player.methods.single {
            AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "I" && it.code().any { op ->
                (op as? ReferenceInstruction)?.reference is StringReference && op.reference() == NEGATIVE_SEEK_LOG
            }
        }
        val atShift = "$name: ${player.type}->${conversion.name}"
        val converted = conversion.code()
        val asked = converted.indexOfFirst { it.opcode == Opcode.INVOKE_VIRTUAL && it.reference() == check.live.toString() }
        val flagRead = converted.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.reference() == shift.shift.toString() }
        assertTrue("$atShift: the flag is asked after the live check", asked in 0 until flagRead)
        assertEquals("$atShift: the flag is the one whose set adds the offset",
            "Ljava/util/concurrent/atomic/AtomicBoolean;->get()Z", converted[flagRead + 1].reference())
        val engineAt = converted.indexOfFirst { it.reference() == shift.engine.toString() }
        val offsetAt = converted.indexOfFirst { it.reference() == shift.offset.toString() }
        assertTrue("$atShift: the offset is asked of the engine the getter returns", engineAt in 0 until offsetAt)
        assertEquals("$atShift: the getter takes the player", listOf(player.type), shift.engine.parameterTypes.map(CharSequence::toString))
        assertEquals("$atShift: the offset is the engine's", shift.engine.returnType, shift.offset.definingClass)

        PatchContexts.within(stubs) { fillLiveShift(shift) }
        val offsetStub = stubs.mutableClassDefBy(PROGRESS_BAR).methods.single(::isLiveOffsetStub).code()
        assertEquals("$atShift: the offset stub's code",
            listOf(Opcode.CHECK_CAST, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.IF_EQZ, Opcode.INVOKE_INTERFACE,
                Opcode.MOVE_RESULT_WIDE, Opcode.RETURN_WIDE, Opcode.CONST_WIDE_16, Opcode.RETURN_WIDE),
            offsetStub.map { it.opcode })
        assertEquals("$atShift: the player is cast to its class", player.type, offsetStub[0].reference())
        assertEquals("$atShift: the engine comes from the getter", shift.engine.toString(), offsetStub[1].reference())
        assertEquals("$atShift: the offset is the engine's", shift.offset.toString(), offsetStub[4].reference())
        val shiftStub = stubs.mutableClassDefBy(PROGRESS_BAR).methods.single(::isLiveSeekShiftStub).code()
        assertEquals("$atShift: the flag stub's code, then the stub's own null",
            listOf(Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT, Opcode.CONST_4, Opcode.RETURN_OBJECT), shiftStub.map { it.opcode })
        assertEquals("$atShift: the flag stub reads the flag", shift.shift.toString(), shiftStub[1].reference())
        extensionHas(atShift, "$PROGRESS_BAR->$LIVE_OFFSET_STUB(Ljava/lang/Object;)J")
        extensionHas(atShift, "$PROGRESS_BAR->$LIVE_SEEK_SHIFT_STUB(Ljava/lang/Object;)Ljava/lang/Object;")
    }

    /**
     * #120: a refresh's hand-over can land between the scrubber's unload and its next load, and the load
     * takes no player. The extension keeps the hand-over's arguments and runs it again after the load, with
     * the bar info taken away for the call, since the registry skips a reel the info already holds.
     */
    @Test
    fun `each declared build lets the extension run the registry's hand-over again`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val base = found.progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val (returns) = registry(bundle, handOver)
        val another = anotherVideo(base, barInfo(base, found.lengthChecks?.minimum).builder.returnType, handOver)
        val registry = returns.method
        val where = "$name: ${registry.definingClass}->${registry.name}"
        val named = listOf(registry.definingClass, another.info.substringBefore("->"), another.info.substringAfter(":")) +
            registry.parameterTypes.map(CharSequence::toString)
        val classes = FixtureDex.classes(bundle, named.toSet())
        checkHandOverAgain(returns, another) { classes[it] }
        // The way back to null bar info: the hand-over reads the info, and takes none as another reel.
        val code = handOver.method.code()
        val read = code.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.reference() == another.info }
        assertTrue("$where no longer reads the scrubber's bar info", read >= 0)
        assertEquals("$where no longer tests for no bar info", Opcode.IF_EQZ, code.drop(read + 1).first { it.opcode in setOf(Opcode.IF_EQZ, Opcode.IF_NEZ) }.opcode)

        val context = PatchContexts.of(listOf(ExtensionDex.classDef(PROGRESS_BAR)))
        fillHandOverAgain(returns, another)
        val methods = context.mutableClassDefBy(PROGRESS_BAR).methods
        val again = methods.single(::isHandOverAgainStub).code()
        val types = listOf(registry.definingClass) + registry.parameterTypes.map(CharSequence::toString)
        assertEquals("$where: the stub's code", List(HAND_OVER_PARAMETERS) { Opcode.CHECK_CAST } + listOf(Opcode.INVOKE_VIRTUAL_RANGE, Opcode.RETURN_VOID),
            again.map { it.opcode })
        assertEquals("$where: each argument cast to its type, the int aside", types.dropLast(1), again.take(HAND_OVER_PARAMETERS).map { it.reference() })
        assertEquals("$where: in its own register", (0 until HAND_OVER_PARAMETERS).toList(),
            again.take(HAND_OVER_PARAMETERS).map { (it as OneRegisterInstruction).registerA })
        assertEquals("$where: the stub runs the hand-over", "${registry.definingClass}->${registry.name}(${types.drop(1).joinToString("")})V", again[HAND_OVER_PARAMETERS].reference())
        val call = again[HAND_OVER_PARAMETERS] as RegisterRangeInstruction
        assertEquals("$where: on every argument it's handed", listOf(HAND_OVER_PARAMETERS + 1, 0), listOf(call.registerCount, call.startRegister))

        val held = methods.single(::isHeldBarInfoStub).code()
        assertEquals("$where: the read's code", listOf(Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT), held.take(3).map { it.opcode })
        assertEquals("$where: the read's field", another.info, held[1].reference())
        assertEquals("$where: the read answers what it read", (held[1] as OneRegisterInstruction).registerA, (held[2] as OneRegisterInstruction).registerA)
        val set = methods.single(::isSetBarInfoStub).code()
        assertEquals("$where: the write's code", listOf(Opcode.CHECK_CAST, Opcode.CHECK_CAST, Opcode.IPUT_OBJECT, Opcode.RETURN_VOID), set.map { it.opcode })
        assertEquals("$where: the write's field", another.info, set[2].reference())
        extensionHas(where, "$PROGRESS_BAR->$HAND_OVER_AGAIN_STUB(${MISSES_HAND_OVER.substringAfter("(")}")
        extensionHas(where, "$PROGRESS_BAR->$HELD_BAR_INFO_STUB(Ljava/lang/Object;)Ljava/lang/Object;")
        extensionHas(where, "$PROGRESS_BAR->$SET_BAR_INFO_STUB(Ljava/lang/Object;Ljava/lang/Object;)V")
    }

    /**
     * #632: Facebook moves a feed video's player to another view right after it opens full screen, and
     * the scrubber reloads on the same reel keeping the old player's bus, so a seek finds no player until
     * the registry hands the reel over again, which only a swipe away and back did. The extension has the
     * registry hand a scrubber that reloaded on its reel, with nothing drawn since, that reel again,
     * through a helper on the base that runs the registry's method the way a swipe does, with no key, so
     * the registry takes its default holder, set to the scrubber's own for the call and put back after.
     */
    @Test
    fun `each declared build lets the extension have the registry hand a scrubber its reel again`() = bundles { bundle ->
        val name = bundle.name
        val found = scrubber(bundle)
        val base = found.progress.base
        val holders = FixtureDex.classesHolding(bundle, NEW_REELS_UNIT_SHOWN).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val handOver = reelHandOver(holders, base.type)
        val returns = registry(bundle, handOver).returns
        val another = anotherVideo(base, barInfo(base, found.lengthChecks?.minimum).builder.returnType, handOver)
        val load = scrubberLoad(base, another, returns)
        val registry = returns.method
        val where = "$name: ${base.type}"
        val known = mutableMapOf<String, ClassDef?>(base.type to base)
        val held = heldHandOver(base, load, returns) { type -> known.getOrPut(type) { FixtureDex.classes(bundle, setOf(type))[type] } }

        // What the helper hands the registry is what the registry takes and keeps on the scrubber.
        val types = registry.parameterTypes.map(CharSequence::toString)
        assertEquals("$where: the fields hold the registry's session, reel, host, surface, origin and boxed index",
            listOf(types[1], types[2], types[3], types[4], types[5], "Ljava/lang/Integer;"),
            listOf(held.session, held.reel, held.host, held.surface, held.origin, held.index).map { it.substringAfter(":") })
        val registryCode = registry.code()
        listOf(held.reel, held.host, held.index).forEach { field ->
            assertTrue("$where: the registry stores $field", registryCode.any { it.opcode == Opcode.IPUT_OBJECT && it.reference() == field })
        }
        // 589's registry has no hide flag, so the helper reads none.
        val flagged = returns.hasFlag
        if (flagged) {
            assertEquals("$where: the hide flag is the one the registry tests", registryCode[returns.test - 1].reference(), held.hideFlag)
        } else {
            assertNull("$where: a hide flag the registry doesn't have", held.hideFlag)
        }
        // 589's load finds the registry in a static of its own class it calls on the scrubber.
        val loadCode = load.method.code()
        val finders = loadCode.mapNotNull { call ->
            (call.takeIf { it.opcode == Opcode.INVOKE_STATIC } as? ReferenceInstruction)?.reference as? MethodReference
        }.filter { it.definingClass == load.method.definingClass && it.returnType == registry.definingClass }
            .distinctBy { it.toString() }.mapNotNull { call ->
                val owner = known.getOrPut(call.definingClass) { FixtureDex.classes(bundle, setOf(call.definingClass))[call.definingClass] }
                owner?.methods?.singleOrNull {
                    it.name == call.name && it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                }
            }
        val finding = (listOf(load.method) + finders).map { it.code() }.filter { code ->
            code.indices.any { at -> code[at].reference() == held.lookup && code.getOrNull(at - 2)?.reference() == held.context }
        }
        assertEquals("$where: the load or a static it calls finds the registry by that context and lookup", 1, finding.size)
        assertTrue("$where: on the id ${held.id}", finding.single().any { it is NarrowLiteralInstruction && it.narrowLiteral == held.id })

        val context = PatchContexts.of(listOf(base, ExtensionDex.classDef(PROGRESS_BAR)))
        fillHandOverHeld(base.type, held, returns, load)
        // d8 leaves the stub no local of its own, so it hands the scrubber to a helper on the base.
        val stubMethod = context.mutableClassDefBy(PROGRESS_BAR).methods.single(::isHandOverHeldStub)
        val stub = stubMethod.code()
        assertEquals("$where: the stub calls the helper", listOf(Opcode.INVOKE_STATIC, Opcode.RETURN_VOID), stub.map { it.opcode })
        assertEquals("$where: the stub calls the helper", "${base.type}->$HAND_OVER_HELD_HELPER(Ljava/lang/Object;)V", stub[0].reference())
        val parameter = stubMethod.implementation!!.registerCount - 1
        assertEquals("$where: with the scrubber it's handed", listOf(1, parameter),
            (stub[0] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })

        val helperMethod = context.mutableClassDefBy(base.type).methods.single { it.name == HAND_OVER_HELD_HELPER }
        assertTrue("$where: the helper is public static",
            AccessFlags.PUBLIC.isSet(helperMethod.accessFlags) && AccessFlags.STATIC.isSet(helperMethod.accessFlags))
        assertEquals("$where: the helper's registers, ten locals and the scrubber", 11, helperMethod.implementation!!.registerCount)
        val helper = helperMethod.code()
        // Past the registry's cast, every place sits two earlier with no hide flag to test.
        val f = if (flagged) 0 else 2
        assertEquals("$where: the helper's code", listOf(
            // The registry, found the way the load finds it.
            Opcode.CHECK_CAST, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.CONST, Opcode.INVOKE_STATIC,
            Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST,
        ) + listOfNotNull(
            // Nothing while it hides every bar.
            Opcode.IGET_BOOLEAN.takeIf { flagged }, Opcode.IF_NEZ.takeIf { flagged },
        ) + listOf(
            // The scrubber's session, reel, host, surface and origin, none of the last three missing.
            Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.IF_EQZ,
            Opcode.IGET_OBJECT, Opcode.IF_EQZ,
            // No key, and the reel's index, or 0 with none.
            Opcode.CONST_4, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT, Opcode.GOTO, Opcode.CONST_4,
            // The scrubber's own holder as the default for the hand-over, then the old default back.
            Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.IPUT_OBJECT, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.IPUT_OBJECT,
            Opcode.RETURN_VOID,
        ), helper.map { it.opcode })
        assertEquals("$where: the scrubber is cast to the base", base.type, helper[0].reference())
        assertEquals("$where: its context", held.context, helper[1].reference())
        assertEquals("$where: the registry's id", held.id, (helper[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: the registry's lookup", held.lookup, helper[4].reference())
        assertEquals("$where: on the context and the id", listOf((helper[2] as OneRegisterInstruction).registerA, (helper[3] as OneRegisterInstruction).registerA),
            (helper[4] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) })
        assertEquals("$where: cast to the registry", registry.definingClass, helper[6].reference())
        if (flagged) assertEquals("$where: the hide flag", held.hideFlag, helper[7].reference())
        val fields = listOf(9, 10, 12, 13, 15, 18).map { it - f }
        assertEquals("$where: the arguments' fields", listOf(held.session, held.reel, held.host, held.surface, held.origin, held.index),
            fields.map { helper[it].reference() })
        assertEquals("$where: each in its argument's register", (2..6).toList() + 8,
            fields.map { (helper[it] as TwoRegisterInstruction).registerA })
        assertEquals("$where: no key", 7, (helper[17 - f] as OneRegisterInstruction).registerA)
        assertEquals("$where: the index unboxed", "Ljava/lang/Integer;->intValue()I", helper[20 - f].reference())
        val landings = (if (flagged) mapOf(8 to 29) else emptyMap()) +
            mapOf(11 to 29, 14 to 29, 16 to 29, 19 to 23, 22 to 24).entries.associate { (from, to) -> from - f to to - f }
        assertEquals("$where: the branches land on the return, the index's 0 and the hand-over", landings,
            landings.keys.associateWith { (helper[it] as BuilderOffsetInstruction).target.location.index })
        assertEquals("$where: the default saved, set to the scrubber's own holder and put back",
            listOf(returns.defaultHolder, load.ownHolder, returns.defaultHolder, returns.defaultHolder),
            listOf(24, 25, 26, 28).map { helper[it - f].reference() })
        val scrubber = helperMethod.implementation!!.registerCount - 1
        assertEquals("$where: the saved default in v9, the holder read off the scrubber into its register, and stored",
            listOf(9, scrubber, scrubber, scrubber, 9),
            listOf((helper[24 - f] as TwoRegisterInstruction).registerA, (helper[25 - f] as TwoRegisterInstruction).registerA,
                (helper[25 - f] as TwoRegisterInstruction).registerB, (helper[26 - f] as TwoRegisterInstruction).registerA,
                (helper[28 - f] as TwoRegisterInstruction).registerA))
        val call = helper[27 - f] as RegisterRangeInstruction
        assertEquals("$where: the helper runs the registry's hand-over",
            "${registry.definingClass}->${registry.name}(${types.joinToString("")})V", helper[27 - f].reference())
        assertEquals("$where: on the registry and its eight arguments", listOf(HAND_OVER_PARAMETERS + 1, 0), listOf(call.registerCount, call.startRegister))
        extensionHas(where, "$PROGRESS_BAR->$HAND_OVER_HELD_STUB(Ljava/lang/Object;)V")
    }
}
