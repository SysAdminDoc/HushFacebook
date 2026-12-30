/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.doubletapskip

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.reels.doubletap.GESTURE_LISTENER
import app.morphe.patches.facebook.reels.doubletap.GESTURE_REACTION
import app.morphe.patches.facebook.reels.doubletap.isGestureReactionComponent
import app.morphe.patches.facebook.reels.doubletap.mountedView
import app.morphe.patches.facebook.reels.doubletap.typesMadeBy
import app.morphe.patches.facebook.shared.MOBILE_CONFIG
import app.morphe.util.ControlFlow
import app.morphe.util.classDefForEachReferencing
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Double tap to skip on each declared Facebook build: the double-tap skip lambda reads its
 * MobileConfig flag once, the player builders read it too, and right after every read the answer
 * goes through the extension into the same register, with the rest of each method as Facebook
 * wrote it. SettingsStatus says the patch is in.
 *
 * Read from 584 (2026-10-24): the lambda `LX/8ab;`, its read at 35 to 38, and the builders
 * `LX/8bK;->A0l` and `LX/8XQ;->A00`. None of those names is used here.
 *
 * 591 has no such lambda (read 2026-12-22), so there the gesture view's own double tap asks the
 * extension to do the skip, where it would go on to the heart and the like.
 */
class DoubleTapSkipFixtureTest {
    private val versions = Fixtures.versions()

    /**
     * Builds whose skip label sits on a helper the gesture view holds behind a Lazy, not on the
     * view: 589 arm64 `LX/0A2J;` (A02), cast in the overlay arm `LX/0AS1;->invoke`.
     * None of the declared builds does since 589 left.
     */
    private val labelHelperBuilds = emptySet<String>()

    /** Builds without a skip of Facebook's, where the extension does it. */
    private val ownSkipBuilds = setOf("591.1.0.61.56")

    private fun same(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
        a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    @Test
    fun `each declared build's skip flag reads ask the extension`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val lambdas = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(lambdas, ::isDoubleTapSkip) }
                if (version in ownSkipBuilds) {
                    assertEquals("$name: double-tap skip lambdas", emptyList<String>(), lambdas.map { it.type })
                    checkOwnSkip(bundle)
                    checked += version
                    continue
                }
                assertEquals("$name: one double-tap skip lambda, found ${lambdas.map { it.type }}", 1, lambdas.size)
                val flag = skipFlag(lambdas.single())

                val owners = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    dex.classes.filterTo(owners) { owner -> owner.methods.any { loadsOf(it, flag).isNotEmpty() } }
                }
                val context = PatchContexts.of(owners + ExtensionDex.classDef(SETTINGS_STATUS))

                // The patch finds the lambda and the reads through the reference index, which hands each
                // walk only the classes naming a skip field or MobileConfig. Before anything changes,
                // each walk has to reach what the full scans above found, or a lambda or player builder
                // Facebook rewrites would go unhooked without a refusal.
                val walkedLambdas = mutableListOf<String>()
                classDefForEachReferencing(names = SKIP_FIELDS.keys) { if (isDoubleTapSkip(it)) walkedLambdas += it.type }
                assertEquals("$name: the skip field walk reaches the lambda", lambdas.map { it.type }, walkedLambdas)
                val walked = mutableSetOf<String>()
                classDefForEachReferencing(types = listOf(MOBILE_CONFIG)) { walked += it.type }
                assertEquals("$name: the MobileConfig walk reaches every class loading the skip flag",
                    emptyList<String>(), owners.map { it.type }.filterNot { it in walked })
                assertFalse("$name: the MobileConfig walk is keyed, so SettingsStatus isn't handed to it", SETTINGS_STATUS in walked)

                val reads = owners.flatMap { owner -> owner.methods.flatMap { readsOf(it, flag) } }
                assertTrue("$name: the lambda and a player builder read the flag, found ${reads.size}", reads.size >= 2)

                // The lambda's one read of its edge, the share of the view's width a double tap skips
                // from (#648), found here by its kept name.
                val lambda = lambdas.single()
                val invoke = skipInvoke(lambda)!!
                val invokeCode = invoke.implementation!!.instructions.toList()
                val edgeReads = invokeCode.indices.filter { at ->
                    val field = fieldOf(invokeCode[at])
                    invokeCode[at].opcode == Opcode.IGET && field != null && field.definingClass == lambda.type &&
                        field.name == "\$edgeWidthPercent" && field.type == "F"
                }
                assertEquals("$name: the lambda reads its edge once", 1, edgeReads.size)
                val edgeRegister = (invokeCode[edgeReads.single()] as TwoRegisterInstruction).registerA

                doubleTapSkipPatch.execute(context)

                val methods = (reads.map { it.method } + invoke).distinctBy { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})" }
                for (method in methods) {
                    val inMethod = reads.filter { same(it.method, method) && it.method.definingClass == method.definingClass }
                    val edge = if (method.definingClass == lambda.type && same(method, invoke)) edgeReads.single() else null
                    val code = method.implementation!!.instructions.toList()
                    val body = context.mutableClassDefBy(method.definingClass).methods.single { same(it, method) }
                        .implementation!!.instructions.toList()
                    val where = "$name: ${method.definingClass}->${method.name}"
                    // Each read, the flag's and the lambda's edge, gets its two instructions right after it.
                    val asks = inMethod.map { Triple(it.result, it.register, SKIP_FLAG_CALL) } +
                        listOfNotNull(edge?.let { Triple(it, edgeRegister, SKIP_EDGE_CALL) })
                    assertEquals("$where: two instructions added after each read", code.size + 2 * asks.size, body.size)
                    val added = mutableSetOf<Int>()
                    asks.sortedBy { it.first }.forEachIndexed { earlier, (after, register, call) ->
                        val at = after + 1 + 2 * earlier
                        val ask = body[at]
                        assertEquals("$where: the ask's form after $after", Opcode.INVOKE_STATIC_RANGE, ask.opcode)
                        assertEquals("$where: the ask after $after", call, (ask as ReferenceInstruction).reference.toString())
                        assertEquals("$where: the ask after $after reads the answer", register,
                            (ask as RegisterRangeInstruction).startRegister)
                        assertEquals("$where: the ask after $after reads one register", 1, ask.registerCount)
                        val answer = body[at + 1]
                        assertEquals("$where: the answer after $after", Opcode.MOVE_RESULT, answer.opcode)
                        assertEquals("$where: the answer's register after $after", register,
                            (answer as OneRegisterInstruction).registerA)
                        added += at
                        added += at + 1
                    }
                    assertEquals("$where: everything else as Facebook wrote it", code.map { it.opcode },
                        body.indices.filterNot { it in added }.map { body[it].opcode })
                }

                checkStatus(name, context.mutableClassDefBy(SETTINGS_STATUS))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun checkStatus(name: String, settingsStatus: ClassDef) {
        val status = settingsStatus.methods.single { it.name == "doubleTapSkip" }.implementation!!.instructions.toList()
        assertEquals("$name: SettingsStatus answers first", listOf(Opcode.CONST_4, Opcode.RETURN), status.take(2).map { it.opcode })
        assertEquals("$name: SettingsStatus says the patch is in", 1L, (status.first() as WideLiteralInstruction).wideLiteral)
    }

    // An insert can push a goto past its reach and widen it, which changes nothing it does.
    private fun kind(instruction: Instruction): Opcode =
        if (instruction.opcode == Opcode.GOTO_16 || instruction.opcode == Opcode.GOTO_32) Opcode.GOTO else instruction.opcode

    /**
     * On [bundle], a build without Facebook's skip, the gesture view's double tap asks its interceptor
     * and then the extension, and only a no from both reaches the heart. A yes from the extension takes
     * the interceptor's way out: the time noted on the view, then true. Read from 591 arm64
     * (2026-12-22): the view `LX/0A8m;`, its listener's `LX/0AGx;->onDoubleTap`, the interceptor
     * `A0a` read at 9, the note of the time at 15 to 17 and the heart at 21.
     */
    private fun checkOwnSkip(bundle: File) {
        val name = bundle.name
        val component = FixtureDex.classesHolding(bundle, GESTURE_REACTION).single(::isGestureReactionComponent)
        val viewType = mountedView(component)!!
        val view = FixtureDex.classes(bundle, setOf(viewType)).getValue(viewType)
        val made = FixtureDex.classes(bundle, typesMadeBy(view)).values
        val fieldTypes = FixtureDex.classes(bundle, view.fields.map { it.type }.toSet()).values
        val listeners = made.filter { it.superclass == GESTURE_LISTENER }
        val doubleTaps = listeners.flatMap { listener -> listener.methods.filter { it.name == "onDoubleTap" } }
        val context = PatchContexts.of((listOf(component, view) + made + fieldTypes + ExtensionDex.classDef(SETTINGS_STATUS)).distinctBy { it.type })
        doubleTapSkipPatch.execute(context)

        fun bodyOf(method: Method) = context.mutableClassDefBy(method.definingClass).methods.single { same(it, method) }
        fun asks(method: Method) = method.implementation!!.instructions.indices(SKIP_TAKES_CALL)
        val hooked = doubleTaps.filter { asks(bodyOf(it)).isNotEmpty() }
        assertEquals("$name: double taps asking the extension", 1, hooked.size)
        val before = hooked.single()
        val after = bodyOf(before)
        val where = "$name: ${before.definingClass}->${before.name}"
        val code = before.implementation!!.instructions.toList()
        val flow = ControlFlow.of(after)
        val body = flow.instructions
        val at = asks(after).single()

        // The ask passes the view it read the interceptor from and the tap.
        val interceptor = code.indices.single { read ->
            code[read].opcode == Opcode.IGET_OBJECT && fieldOf(code[read])!!.let { field ->
                field.definingClass == viewType && isTwoArgumentFunction(fieldTypes.singleOrNull { it.type == field.type })
            }
        }
        assertEquals("$where: the ask's form", Opcode.INVOKE_STATIC, body[at].opcode)
        assertEquals("$where: the view and the tap", listOf((code[interceptor] as TwoRegisterInstruction).registerB,
            before.parameterRegisterNumber(0)), registersOf(body[at]))
        assertEquals("$where: the tap's type", listOf(MOTION_EVENT), before.parameterTypes.map(CharSequence::toString))
        assertEquals("$where: the answer and its check", listOf(Opcode.MOVE_RESULT, Opcode.IF_NEZ), body.subList(at + 1, at + 3).map { it.opcode })
        assertEquals("$where: the check reads the answer", (body[at + 1] as OneRegisterInstruction).registerA,
            (body[at + 2] as OneRegisterInstruction).registerA)

        // No interceptor and its no both come to the ask, and nothing else does.
        val arrivals = body.indices.filter { at in flow.normal[it] }
        assertEquals("$where: what comes to the ask", listOf(Opcode.IF_EQZ, Opcode.IF_EQZ), arrivals.map { body[it].opcode })
        assertTrue("$where: the ask comes after the interceptor's", arrivals.all { it in interceptor + 1 until at })
        // A yes goes where the interceptor's yes goes, which notes the time on the view and answers true.
        val taken = flow.normal[at + 2].single { it != at + 3 }
        assertEquals("$where: a yes leaves the way the interceptor's does", arrivals.max() + 1, taken)
        val way = body.subList(taken, at)
        assertEquals("$where: the way out ends the method", Opcode.RETURN, way.last().opcode)
        assertEquals("$where: the way out notes the time", 1, way.count {
            it.opcode == Opcode.IPUT_WIDE && fieldOf(it)?.definingClass == viewType
        })
        assertEquals("$where: the way out reads the clock", 1, way.count {
            ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "elapsedRealtime"
        })
        assertEquals("$where: everything else as Facebook wrote it", code.map(::kind),
            body.indices.filterNot { it in at..at + 2 }.map { kind(body[it]) })
        checkTapsAfterSkip(name, view, listeners.single { it.type == before.definingClass }, way) { method -> bodyOf(method) }
        checkStatus(name, context.mutableClassDefBy(SETTINGS_STATUS))
    }

    /**
     * Both of [listener]'s single-tap calls ask one static of the gesture [view] about the time a taken
     * double tap noted on the [way] out, and that static asks the extension before anything else.
     */
    private fun checkTapsAfterSkip(name: String, view: ClassDef, listener: ClassDef, way: List<Instruction>, bodyOf: (Method) -> Method) {
        val noted = fieldOf(way.single { it.opcode == Opcode.IPUT_WIDE })!!
        val check = sideTapCheck(view, noted)
        assertNotNull("$name: the check of the last taken double tap", check)
        val where = "$name: ${check!!.definingClass}->${check.name}"
        listOf("onSingleTapUp", "onSingleTapConfirmed").forEach { called ->
            val asks = listener.methods.single { it.name == called }.implementation!!.instructions.count {
                val asked = (it as? ReferenceInstruction)?.reference as? MethodReference
                asked != null && asked.definingClass == check.definingClass && asked.name == check.name &&
                    asked.parameterTypes.map(CharSequence::toString) == check.parameterTypes.map(CharSequence::toString)
            }
            assertEquals("$where: asked by ${listener.type}->$called", 1, asks)
        }
        val facebooks = check.implementation!!.instructions.toList()
        val body = bodyOf(check).implementation!!.instructions.toList()
        assertEquals("$where: asks the extension once, first", listOf(0), body.indices(SKIP_HOLDS_CALL))
        assertEquals("$where: the view and the tap", listOf(check.parameterRegisterNumber(1), check.parameterRegisterNumber(0)),
            registersOf(body[0]))
        assertEquals("$where: a yes is the answer", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN), body.subList(1, 4).map { it.opcode })
        assertEquals("$where: a no goes on to Facebook's", listOf(3, 4), ControlFlow.of(bodyOf(check)).normal[2].sorted())
        assertEquals("$where: Facebook's own as it was", facebooks.map(::kind), body.drop(4).map(::kind))
    }

    private fun Iterable<Instruction>.indices(call: String): List<Int> = withIndex()
        .filter { (it.value as? ReferenceInstruction)?.reference?.toString() == call }.map { it.index }

    private fun fieldOf(instruction: Instruction): FieldReference? = (instruction as? ReferenceInstruction)?.reference as? FieldReference

    private fun ClassDef.textViews() =
        fields.filter { it.type == "Landroid/widget/TextView;" && !AccessFlags.STATIC.isSet(it.accessFlags) }

    /** The types [method] casts to within three instructions of reading one of [view]'s fields. */
    private fun castsAfterReading(method: Method, view: String): List<String> {
        val code = method.implementation?.instructions?.toList() ?: return emptyList()
        return code.indices.filter { code[it].opcode == Opcode.IGET_OBJECT && fieldOf(code[it])?.definingClass == view }
            .flatMap { at -> code.subList(at + 1, minOf(code.size, at + 4)) }
            .filter { it.opcode == Opcode.CHECK_CAST }.map { ((it as ReferenceInstruction).reference as TypeReference).type }
    }

    private fun registersOf(instruction: Instruction): List<Int> = when (instruction) {
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
            instruction.registerF, instruction.registerG).take(instruction.registerCount)
        else -> emptyList()
    }

    private fun isSetVisibility(instruction: Instruction): Boolean {
        if (instruction.opcode != Opcode.INVOKE_VIRTUAL) return false
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        return call.name == "setVisibility" && call.parameterTypes.map(CharSequence::toString) == listOf("I")
    }

    /**
     * #476: the "+5s" or "-10s" over a skipped reel is the one TextView the skip lambda's gesture view
     * keeps. Read from 587 (2026-11-14): the overlay arm (arm64 `LX/0On1;->invoke`, armv7
     * `LX/0Ii7;->invoke`) stores the label it makes and later shows it with setVisibility on the
     * same register. On each declared build that show, and every other setVisibility the patch
     * swaps, becomes the extension's label call with Facebook's registers, and nothing else moves.
     * Builds in [labelHelperBuilds] keep the label on a helper the gesture view makes lazily.
     */
    @Test
    fun `each declared build's skip seconds ask the extension before they show`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val lambdas = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(lambdas, ::isDoubleTapSkip) }
                if (version in ownSkipBuilds) {
                    // The extension shows its own label there, or not, so there's none of Facebook's to ask about.
                    assertEquals("$name: double-tap skip lambdas", 0, lambdas.size)
                    checked += version
                    continue
                }
                val lambda = lambdas.single()
                val flag = skipFlag(lambda)
                val viewTypes = skipInvoke(lambda)!!.implementation!!.instructions.filter { it.opcode == Opcode.INSTANCE_OF }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }.distinct()
                assertEquals("$name: the lambda checks one view, found $viewTypes", 1, viewTypes.size)
                val view = viewTypes.single()

                val owners = mutableListOf<ClassDef>()
                val gestureViews = mutableListOf<ClassDef>()
                val readers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    dex.classes.filterTo(owners) { owner -> owner.methods.any { loadsOf(it, flag).isNotEmpty() } }
                    dex.classes.filterTo(gestureViews) { it.type == view }
                    dex.classes.filterTo(readers) { reader -> reader.methods.any { castsAfterReading(it, view).isNotEmpty() } }
                }
                val ownLabels = gestureViews.single().textViews()
                val labelOwner = if (version in labelHelperBuilds) {
                    assertEquals("$name: $view keeps a TextView of its own", 0, ownLabels.size)
                    // The overlay reads the gesture view's lazy helper and casts it: one cast type keeps
                    // one TextView, made with the Context and the FrameLayout it adds the label to.
                    val cast = readers.flatMap { reader -> reader.methods.flatMap { castsAfterReading(it, view) } }.toSet() - view
                    val helpers = FixtureDex.classes(bundle, cast).values.filter { it.textViews().size == 1 }
                    assertEquals("$name: helpers keeping $view's label", 1, helpers.size)
                    val helper = helpers.single()
                    assertTrue("$name: ${helper.type} isn't made with a Context and the FrameLayout", helper.methods.any {
                        it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) ==
                            listOf("Landroid/content/Context;", "Landroid/widget/FrameLayout;")
                    })
                    helper
                } else {
                    assertEquals("$name: $view keeps one TextView", 1, ownLabels.size)
                    gestureViews.single()
                }
                val label = labelOwner.textViews().single()
                fun isLabel(field: FieldReference?) = field != null && field.definingClass == labelOwner.type && field.name == label.name
                val writers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    dex.classes.filterTo(writers) { writer ->
                        writer.methods.any { method ->
                            method.implementation?.instructions?.any {
                                it.opcode == Opcode.IPUT_OBJECT && fieldOf(it)?.definingClass == labelOwner.type
                            } == true
                        }
                    }
                }

                // Where Facebook shows the label it stored: the first setVisibility on the stored register after the store.
                val shows = mutableMapOf<Method, Int>()
                for (writer in writers.filter { it.type != labelOwner.type }) for (method in writer.methods) {
                    val code = method.implementation?.instructions?.toList() ?: continue
                    code.forEachIndexed { put, instruction ->
                        if (instruction.opcode != Opcode.IPUT_OBJECT || !isLabel(fieldOf(instruction))) return@forEachIndexed
                        val stored = (instruction as TwoRegisterInstruction).registerA
                        val show = (put + 1 until code.size).firstOrNull { isSetVisibility(code[it]) && registersOf(code[it]).first() == stored }
                        if (show != null) shows[method] = show
                    }
                }
                assertTrue("$name: something stores the label and shows it", shows.isNotEmpty())

                val helperPool = if (labelOwner.type == view) emptyList() else readers + labelOwner
                val context = PatchContexts.of((owners + gestureViews + writers + helperPool).distinctBy { it.type } +
                    ExtensionDex.classDef(SETTINGS_STATUS))
                doubleTapSkipPatch.execute(context)

                var swapped = 0
                for (writer in (gestureViews + writers + helperPool).distinctBy { it.type }) for (method in writer.methods) {
                    val code = method.implementation?.instructions?.toList() ?: continue
                    if (code.none { isLabel(fieldOf(it)) }) continue
                    val body = context.mutableClassDefBy(writer.type).methods.single { same(it, method) }
                        .implementation!!.instructions.toList()
                    val where = "$name: ${writer.type}->${method.name}"
                    val inMethod = mutableSetOf<Int>()
                    body.forEachIndexed { at, instruction ->
                        if ((instruction as? ReferenceInstruction)?.reference?.toString() == SKIP_LABEL_CALL) {
                            assertTrue("$where: the label call at $at stands in for a setVisibility", isSetVisibility(code[at]))
                            assertEquals("$where: the label call at $at's form", Opcode.INVOKE_STATIC, instruction.opcode)
                            assertEquals("$where: the label call at $at passes Facebook's registers",
                                registersOf(code[at]), registersOf(instruction))
                            inMethod += at
                        }
                    }
                    assertEquals("$where: everything else as Facebook wrote it",
                        code.indices.filterNot { it in inMethod }.map { code[it].opcode },
                        body.indices.filterNot { it in inMethod }.map { body[it].opcode })
                    assertEquals("$where: the same length", code.size, body.size)
                    shows[method]?.let { assertTrue("$where: the show at $it asks the extension, swapped $inMethod", it in inMethod) }
                    if (writer.type == view || writer.type == labelOwner.type) {
                        assertTrue("$where: the label's owner keeps its own calls", inMethod.isEmpty())
                    }
                    swapped += inMethod.size
                }
                assertTrue("$name: the patch swapped every show it was found to need, found $swapped", swapped >= shows.size)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
