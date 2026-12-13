/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.fullheight

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_FIELD
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_TYPE
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.storyModelAccessors
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Open comments at full height on every Facebook build the bundle declares. The comment sheet's
 * parameters have one constructor taking a float, and the register the patch computes for it is
 * the one the constructor stores in the parameters' float field. The hook hands that register to
 * the extension as a range call first thing and keeps the answer in it, and nothing of Facebook's
 * code moves. Five split-screen launchers are found, three by the factory Intent they build and
 * two by the reason they log, and a sixth, the video split screen's opener the Reels tab tries
 * next (#501), by what it takes, each a boolean method with a local register; each asks the
 * extension first, a yes answers false, and a no lands on Facebook's first instruction. The comment
 * sheet's "fill the screen?" answer reads one float of the sheet's fragment, and the hook hands it
 * to the extension first (in the override through 583, right after the popover's cast to the
 * sheet's fragment on 584), returning a yes and landing a no on Facebook's next instruction. The comments
 * helper's view setup is found by its trace, its first findViewById on the sheet's views loads the
 * header's id, the sheet's parameters print one boolean after their watch-and-comment label, and the
 * hook hands the views, that id and that boolean (false without parameters) to the extension first
 * through four locals. The popover's dialog setup reads the surface a part-height sheet opened from
 * and compares it with the Reels tab's, and the hook hands the dialog and that surface to the
 * extension in between, ending the setup on a yes and landing a no on Facebook's comparison.
 * The reel description's click handler reads one boolean server gate before its comments tap and
 * tests it right away, and the hook hands that answer to the extension in between and puts the
 * reply back in the register Facebook tests (#269). The split screen's two gates, one for the
 * Comment buttons and one for the comment bars, read the story's ad data and test it right away,
 * and the hook hands what was read to the extension in between and puts the answer back in the
 * register tested (#586). Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class FullHeightCommentsFixtureTest {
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

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private fun holders(bundle: File, string: String) =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_CLASSES) }

    /**
     * The methods naming [SPLIT_SCREEN_GATE], held or asked of a string table, as the patch finds them.
     * 589's Android 9 build has its two gates ask a string table for it (`LX/04sD;->A00`).
     */
    private fun gateNamers(bundle: File): List<Method> {
        val tables = holders(bundle, SPLIT_SCREEN_GATE).associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        return FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
            !isStringTable(it) && namesString(it, SPLIT_SCREEN_GATE, resolve)
        }.distinctBy { it.descriptor() }
    }

    /** [string]'s holders, and the classes asking one of them, a string table, for it, as the patch finds them. */
    private fun namers(bundle: File, string: String): List<ClassDef> {
        val held = holders(bundle, string)
        val tables = held.associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        val asking = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
            !isStringTable(it) && !holdsString(it, string) && namesString(it, string, resolve)
        }.map { it.definingClass }.toSet()
        val holding = held.filter { owner -> owner.methods.any { !isStringTable(it) && holdsString(it, string) } }
        return holding + FixtureDex.classes(bundle, asking).values
    }

    /** The methods naming [string] themselves or asking a string table holding it, as the patch finds them (587's launchers). */
    private fun namingMethods(bundle: File, string: String): List<Method> {
        val tables = holders(bundle, string).associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        return FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
            !isStringTable(it) && namesString(it, string, resolve)
        }
    }

    private fun sheet(bundle: File) {
        val params = FixtureDex.classes(bundle, setOf(POPOVER_PARAMS)).values.single()
        val constructor = sheetConstructor(params)
        val where = "${bundle.name}: ${constructor.descriptor()}"
        val height = floatRegister(constructor)
        val stores = constructor.implementation!!.instructions.filter { instruction ->
            instruction.opcode == Opcode.IPUT &&
                ((instruction as ReferenceInstruction).reference as FieldReference).let {
                    it.definingClass == POPOVER_PARAMS && it.type == "F"
                }
        }
        assertEquals("$where stores one float", 1, stores.size)
        assertEquals("$where: the float stored is the one in v$height", height, (stores.single() as TwoRegisterInstruction).registerA)

        val context = PatchContexts.of(listOf(params))
        val method = context.mutableClassDefBy(POPOVER_PARAMS).methods.single { it.descriptor() == constructor.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.raiseSheet(height)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains two instructions", original.size + 2, patched.size)
        assertEquals("$where: the extension is asked first", Opcode.INVOKE_STATIC_RANGE, patched[0].opcode)
        assertEquals("$where: the extension is asked first", SHEET_HEIGHT, patched[0].reference())
        val call = patched[0] as RegisterRangeInstruction
        assertEquals("$where: with the height", height, call.startRegister)
        assertEquals("$where: and nothing else", 1, call.registerCount)
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[1].opcode)
        assertEquals("$where: in the height's register", height, (patched[1] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(2).map { it.opcode })
    }

    private fun launchers(bundle: File) {
        val name = bundle.name
        val launchers = splitScreenLaunchers(
            (namers(bundle, REEL_FOOTER) + holders(bundle, UNIT_NOT_MEASURED)).distinctBy { it.type },
            namingMethods(bundle, NOT_ENTERED),
        )
        assertEquals("$name: five split-screen launchers", 5, launchers.size)
        assertEquals("$name: three build the split screen's Intent", 3, launchers.count(::buildsSplitScreen))
        val opener = videoSplitScreenOpener(FixtureDex.classes(bundle, setOf(VIDEO_SPLIT_SCREEN)).values.single())
        assertEquals("$name: the video split screen's opener is its launcher's own", VIDEO_SPLIT_SCREEN, opener.definingClass)
        assertTrue(
            "$name: the video split screen's opener ${opener.descriptor()} is one of the five",
            launchers.none { it.descriptor() == opener.descriptor() },
        )

        for (launcher in launchers + opener) {
            val where = "$name: ${launcher.descriptor()}"
            assertEquals("$where answers with a boolean", "Z", launcher.returnType)
            val owner = FixtureDex.classes(bundle, setOf(launcher.definingClass)).values.single()
            val context = PatchContexts.of(listOf(owner))
            val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == launcher.descriptor() }
            val original = method.implementation!!.instructions.toList()
            method.skipSplitScreen()
            val patched = method.implementation!!.instructions.toList()
            assertEquals("$where gains five instructions", original.size + 5, patched.size)
            assertEquals("$where: the extension is asked first", Opcode.INVOKE_STATIC, patched[0].opcode)
            assertEquals("$where: the extension is asked first", SKIP_SPLIT_SCREEN, patched[0].reference())
            assertEquals("$where: with nothing handed over", 0, (patched[0] as FiveRegisterInstruction).registerCount)
            assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[1].opcode)
            val register = (patched[1] as OneRegisterInstruction).registerA
            assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
            assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
            assertEquals("$where: a yes answers false", Opcode.CONST_4, patched[3].opcode)
            assertEquals("$where: a yes answers false", 0, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$where: a yes answers false", Opcode.RETURN, patched[4].opcode)
            assertEquals("$where: the answer returned is the false", register, (patched[4] as OneRegisterInstruction).registerA)
            assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
            assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 5), ControlFlow.of(method).normal[2].toSet())
        }
    }

    private fun fillsScreen(bundle: File) {
        val classes = FixtureDex.classes(bundle, setOf(SIMPLE_POPOVER, UFI_POPOVER))
        val site = fillsScreenSite(classes.getValue(SIMPLE_POPOVER), classes.getValue(UFI_POPOVER))
        val where = "${bundle.name}: ${site.method.descriptor()}"
        val share = shareField(site.method)
        assertEquals("$where reads the share of its own", UFI_POPOVER, share.definingClass)
        assertEquals("$where: the share is a float", "F", share.type)
        val at = site.index
        val owner = site.method.definingClass
        val self = site.method.implementation!!.registerCount - 1
        if (owner == SIMPLE_POPOVER) {
            // 584: the override is folded into the popover's own answer, and the hook follows the
            // one cast of this to the comment sheet's fragment. 585's Android 9 build casts a copy
            // of this made right before the cast.
            val code = site.method.implementation!!.instructions.toList()
            val cast = code[at - 1]
            assertEquals("$where: the hook follows the cast", Opcode.CHECK_CAST, cast.opcode)
            assertEquals("$where: the cast is to the comment sheet's fragment", UFI_POPOVER, cast.reference())
            assertEquals("$where: of the fragment's register", site.fragment, (cast as OneRegisterInstruction).registerA)
            if (site.fragment != self) {
                val copy = code[at - 2]
                assertTrue("$where: v${site.fragment} is a copy of this", copy.opcode == Opcode.MOVE_OBJECT || copy.opcode == Opcode.MOVE_OBJECT_FROM16)
                assertEquals("$where: v${site.fragment} is a copy of this", listOf(site.fragment, self),
                    (copy as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
            }
        } else {
            assertEquals("$where: an override of the comment sheet's fragment", UFI_POPOVER, owner)
            assertEquals("$where: asks first", 0, at)
        }

        val context = PatchContexts.of(listOf(classes.getValue(owner)))
        val method = context.mutableClassDefBy(owner).methods.single { it.descriptor() == site.method.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.fillScreen(site, share)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: the share is read first", Opcode.IGET, patched[at].opcode)
        assertEquals("$where: the share is read first", share.toString(), patched[at].reference())
        val register = (patched[at] as TwoRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertTrue("$where: the hook writes v$register, which is still read", register !in RegisterLiveness.of(site.method).liveInto(at))
        assertEquals("$where: from this fragment", site.fragment, (patched[at] as TwoRegisterInstruction).registerB)
        assertEquals("$where: the extension is asked", Opcode.INVOKE_STATIC, patched[at + 1].opcode)
        assertEquals("$where: the extension is asked", FILLS_SCREEN, patched[at + 1].reference())
        val call = patched[at + 1] as FiveRegisterInstruction
        assertEquals("$where: with the share", listOf(1, register), listOf(call.registerCount, call.registerC))
        assertEquals("$where: its answer is kept", register, (patched[at + 2] as OneRegisterInstruction).registerA)
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[at + 3].opcode)
        assertEquals("$where: a yes is the answer", Opcode.RETURN, patched[at + 4].opcode)
        assertEquals("$where: a yes is the answer", register, (patched[at + 4] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode },
            patched.filterIndexed { index, _ -> index !in at until at + 5 }.map { it.opcode })
        assertEquals("$where: a no lands on Facebook's next instruction", setOf(at + 4, at + 5), ControlFlow.of(method).normal[at + 3].toSet())
    }

    private fun commentViews(bundle: File) {
        val setup = commentViewsSetup(holders(bundle, SET_COMMENT_VIEWS))
        val where = "${bundle.name}: ${setup.descriptor()}"
        val owner = FixtureDex.classes(bundle, setOf(setup.definingClass)).values.single()
        val id = headerId(setup, owner.methods)
        assertEquals("$where: the header's id is one of the app's", 0x7f, id ushr 24)
        val inline = setup.implementation!!.instructions.any { it.reference() == FIND_VIEW }
        if (!inline) {
            // The lookup is outlined: only the setup's own class answers it.
            val alone = runCatching { headerId(setup) }.exceptionOrNull()?.message.orEmpty()
            assertTrue("$where: with no sibling methods there's no header ($alone)", "private view lookups" in alone)
        } else {
            assertEquals("$where: an inline lookup needs no siblings", id, headerId(setup))
        }

        val params = FixtureDex.classes(bundle, setOf(FEEDBACK_PARAMS)).values.single()
        val flag = watchAndCommentField(params)
        assertEquals("$where: the watch-and-comment flag is a boolean", "Z", flag.type)
        assertTrue("$where: the flag is one of the parameters' own fields", params.fields.any { it.name == flag.name && it.type == "Z" })

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == setup.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val paramsRegister = feedbackParamsRegister(setup)
        method.watchHeader(id, paramsRegister, flag)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains seven instructions", original.size + 7, patched.size)
        val first = method.implementation!!.registerCount -
            setup.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 } - 1
        val locals = method.localRegisterCount()
        assertEquals("$where: the sheet's views are moved first", Opcode.MOVE_OBJECT_FROM16, patched[0].opcode)
        val move = patched[0] as TwoRegisterInstruction
        assertEquals("$where: from the first parameter", first + 1, move.registerB)
        assertTrue("$where: the hook writes v${move.registerA}, which isn't a local", move.registerA < locals)
        assertEquals("$where: then the header's id", Opcode.CONST, patched[1].opcode)
        assertEquals("$where: the id Facebook finds the header by", id, (patched[1] as NarrowLiteralInstruction).narrowLiteral)
        val load = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$load, which isn't a local", load < locals)
        val paramsMove = patched[2] as TwoRegisterInstruction
        assertEquals("$where: then the sheet's parameters", Opcode.MOVE_OBJECT_FROM16, patched[2].opcode)
        assertEquals("$where: the parameter typed ${FEEDBACK_PARAMS}", FEEDBACK_PARAMS,
            setup.parameterTypes[paramsMove.registerB - first - 1].toString())
        assertTrue("$where: the hook writes v${paramsMove.registerA}, which isn't a local", paramsMove.registerA < locals)
        assertEquals("$where: the flag starts false", Opcode.CONST_4, patched[3].opcode)
        val flagRegister = (patched[3] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$flagRegister, which isn't a local", flagRegister < locals)
        assertEquals("$where: the flag starts false", 0, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: no parameters, no read", Opcode.IF_EQZ, patched[4].opcode)
        assertEquals("$where: no parameters, no read", paramsMove.registerA, (patched[4] as OneRegisterInstruction).registerA)
        assertEquals("$where: then the flag is read", Opcode.IGET_BOOLEAN, patched[5].opcode)
        assertEquals("$where: then the flag is read", flag.toString(), patched[5].reference())
        val read = patched[5] as TwoRegisterInstruction
        assertEquals("$where: into the flag's register, from the parameters", listOf(flagRegister, paramsMove.registerA),
            listOf(read.registerA, read.registerB))
        assertEquals("$where: no parameters skip the read", setOf(5, 6), ControlFlow.of(method).normal[4].toSet())
        assertEquals("$where: then the extension is handed all three", Opcode.INVOKE_STATIC, patched[6].opcode)
        assertEquals("$where: then the extension is handed all three", WATCH_HEADER, patched[6].reference())
        val call = patched[6] as FiveRegisterInstruction
        assertEquals("$where: the views, the id and the flag", listOf(3, move.registerA, load, flagRegister),
            listOf(call.registerCount, call.registerC, call.registerD, call.registerE))
        assertEquals("$where: four separate locals", 4, setOf(move.registerA, load, paramsMove.registerA, flagRegister).size)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(7).map { it.opcode })
    }

    private fun tapThrough(bundle: File) {
        // 587 moved the setup from the base popover into the comment popover's override.
        val popovers = FixtureDex.classes(bundle, setOf(SIMPLE_POPOVER, UFI_POPOVER)).values.toList()
        assertEquals("${bundle.name}: both popover classes", 2, popovers.size)
        val site = tapThroughSite(popovers)
        val where = "${bundle.name}: ${site.method.descriptor()}"
        val code = site.method.implementation!!.instructions.toList()
        val at = site.index
        assertEquals("$where: the hook follows the surface's unboxing", Opcode.MOVE_RESULT, code[at - 1].opcode)
        assertEquals("$where: the hook follows the surface's unboxing", "Ljava/lang/Number;->intValue()I", code[at - 2].reference())
        assertEquals("$where: Facebook's own tap-through takes the Reels tab's surface", 20,
            (code[at] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$where: and compares it next", Opcode.IF_NE, code[at + 1].opcode)
        assertEquals("$where: the dialog is the one parameter", site.method.implementation!!.registerCount - 1, site.dialog)
        assertEquals("$where: the surface is the one unboxed", (code[at - 1] as OneRegisterInstruction).registerA, site.source)

        val context = PatchContexts.of(popovers)
        val method = context.mutableClassDefBy(site.method.definingClass).methods.single { it.descriptor() == site.method.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.tapThrough(site)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains four instructions", original.size + 4, patched.size)
        assertEquals("$where: the extension is asked", Opcode.INVOKE_STATIC, patched[at].opcode)
        assertEquals("$where: the extension is asked", TAP_THROUGH, patched[at].reference())
        val call = patched[at] as FiveRegisterInstruction
        assertEquals("$where: with the dialog and the surface", listOf(2, site.dialog, site.source),
            listOf(call.registerCount, call.registerC, call.registerD))
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[at + 1].opcode)
        val answer = (patched[at + 1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$answer, which isn't a local", answer < method.localRegisterCount())
        assertTrue("$where: the hook writes v$answer, which is still read", answer !in RegisterLiveness.of(site.method).liveInto(at))
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[at + 2].opcode)
        assertEquals("$where: a yes ends the setup", Opcode.RETURN_VOID, patched[at + 3].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode },
            patched.filterIndexed { index, _ -> index !in at until at + 4 }.map { it.opcode })
        assertEquals("$where: a no lands on Facebook's comparison", setOf(at + 3, at + 4), ControlFlow.of(method).normal[at + 2].toSet())
    }

    private fun description(bundle: File) {
        // 585's Android 9 build asks a string table for the tap's name.
        val tables = holders(bundle, DESCRIPTION_TAP).associateBy { it.type }
        val gate = descriptionGate(holders(bundle, DESCRIPTION_SPLIT)) { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        val where = "${bundle.name}: ${gate.method.descriptor()}"
        val code = gate.method.implementation!!.instructions.toList()
        val at = gate.index
        val split = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == DESCRIPTION_SPLIT }
        assertTrue("$where: the split screen is only tried past the gate", split > at)
        val read = code[at - 2]
        assertEquals("$where: the gate is a server value", MOBILE_CONFIG, ((read as ReferenceInstruction).reference as MethodReference).definingClass)
        assertEquals("$where: read as a boolean", "Z", (read.reference as MethodReference).returnType)
        assertEquals("$where: into the register tested", gate.register, (code[at - 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: tested right after", Opcode.IF_EQZ, code[at].opcode)
        assertEquals("$where: tested right after", gate.register, (code[at] as OneRegisterInstruction).registerA)

        val owner = FixtureDex.classes(bundle, setOf(gate.method.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == gate.method.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.keepDescriptionInPlace(gate)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains two instructions", original.size + 2, patched.size)
        assertEquals("$where: the gate's read keeps its result", Opcode.MOVE_RESULT, patched[at - 1].opcode)
        assertEquals("$where: the extension is asked next", Opcode.INVOKE_STATIC_RANGE, patched[at].opcode)
        assertEquals("$where: the extension is asked next", DESCRIPTION_OPENS_COMMENTS, patched[at].reference())
        val call = patched[at] as RegisterRangeInstruction
        assertEquals("$where: with the gate's answer", listOf(gate.register, 1), listOf(call.startRegister, call.registerCount))
        assertEquals("$where: its answer goes back", Opcode.MOVE_RESULT, patched[at + 1].opcode)
        assertEquals("$where: into the gate's register", gate.register, (patched[at + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: and Facebook tests that", Opcode.IF_EQZ, patched[at + 2].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode },
            patched.filterIndexed { index, _ -> index !in at until at + 2 }.map { it.opcode })
    }

    private fun adGates(bundle: File) {
        val story = FixtureDex.classes(bundle, setOf(GRAPHQL_STORY)).values.single()
        val sponsored = storyModelAccessors(story, SPONSORED_DATA_FIELD, SPONSORED_DATA_TYPE).single()
        val holding = gateNamers(bundle)
        val gates = sponsoredGates(holding, sponsored)
        assertEquals("${bundle.name}: split-screen gates, the Comment buttons' and the comment bars'", 2, gates.size)
        assertTrue("${bundle.name}: every method holding the gate's reason passed, so the check proves nothing", holding.size > gates.size)
        for (gate in gates) {
            val where = "${bundle.name}: ${gate.method.descriptor()}"
            val code = gate.method.implementation!!.instructions.toList()
            val at = gate.index
            val read = (code[at - 2] as ReferenceInstruction).reference as MethodReference
            assertEquals("$where: the ad check reads the story's sponsored data", sponsored.descriptor(), read.descriptor())
            assertEquals("$where: what it read is kept", Opcode.MOVE_RESULT_OBJECT, code[at - 1].opcode)
            assertEquals("$where: in the hook's register", gate.register, (code[at - 1] as OneRegisterInstruction).registerA)
            val test = (at until code.size).first { code[it].opcode == Opcode.IF_EQZ || code[it].opcode == Opcode.IF_NEZ }
            assertEquals("$where: and tested", gate.register, (code[test] as OneRegisterInstruction).registerA)
            assertTrue("$where: past only constants", (at until test).all { code[it].opcode in setOf(Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16) })

            val owner = FixtureDex.classes(bundle, setOf(gate.method.definingClass)).values.single()
            val context = PatchContexts.of(listOf(owner))
            val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == gate.method.descriptor() }
            val original = method.implementation!!.instructions.toList()
            method.splitScreenForAds(gate)
            val patched = method.implementation!!.instructions.toList()
            assertEquals("$where gains two instructions", original.size + 2, patched.size)
            assertEquals("$where: the read keeps its result", Opcode.MOVE_RESULT_OBJECT, patched[at - 1].opcode)
            assertEquals("$where: the extension is asked next", Opcode.INVOKE_STATIC_RANGE, patched[at].opcode)
            assertEquals("$where: the extension is asked next", SPONSORED_GATE, patched[at].reference())
            val call = patched[at] as RegisterRangeInstruction
            assertEquals("$where: with what was read", listOf(gate.register, 1), listOf(call.startRegister, call.registerCount))
            assertEquals("$where: its answer goes back", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
            assertEquals("$where: into the register read", gate.register, (patched[at + 1] as OneRegisterInstruction).registerA)
            assertEquals("$where: which Facebook tests", gate.register, (patched[test + 2] as OneRegisterInstruction).registerA)
            assertEquals("$where: Facebook's code stays", original.map { it.opcode },
                patched.filterIndexed { index, _ -> index !in at until at + 2 }.map { it.opcode })
        }
    }

    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this

    /**
     * The fields [constructor] of [owner] writes its argument [parameter] into, or, when it writes
     * none, the ones the constructor of another class it hands the argument to with `this` does.
     * The host's arguments take one register each, which the patch checks.
     */
    private fun keptIn(bundle: File, owner: String, constructor: Method, parameter: Int, depth: Int = 0): List<String> {
        val self = constructor.localRegisterCount()
        val register = self + 1 + parameter
        val code = constructor.implementation!!.instructions.toList()
        val own = code.filter {
            it is TwoRegisterInstruction && it.registerA == register && it.registerB == self &&
                ((it as ReferenceInstruction).reference as? FieldReference)?.definingClass == owner
        }.mapNotNull { it.reference() }
        if (own.isNotEmpty() || depth >= 8) return own
        return code.flatMap { instruction ->
            val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            if (call == null || call.name != "<init>" || call.definingClass == owner ||
                (instruction.opcode != Opcode.INVOKE_DIRECT && instruction.opcode != Opcode.INVOKE_DIRECT_RANGE)
            ) {
                return@flatMap emptyList()
            }
            val registers = when (instruction) {
                is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
                    instruction.registerF, instruction.registerG).take(instruction.registerCount)
                is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
                else -> emptyList()
            }
            if (registers.firstOrNull() != self) return@flatMap emptyList()
            val types = call.parameterTypes.map { it.toString() }
            if (types.any { it == "J" || it == "D" }) return@flatMap emptyList()
            val handed = registers.indices.drop(1).filter { registers[it] == register }.map { it - 1 }
            val parent = FixtureDex.classes(bundle, setOf(call.definingClass)).values.singleOrNull() ?: return@flatMap emptyList()
            val superConstructor = parent.methods.singleOrNull {
                it.name == "<init>" && it.parameterTypes.map { type -> type.toString() } == types && it.implementation != null
            } ?: return@flatMap emptyList()
            handed.flatMap { keptIn(bundle, parent.type, superConstructor, it, depth + 1) }
        }.distinct()
    }

    private fun hostSites(bundle: File) {
        val story = FixtureDex.classes(bundle, setOf(GRAPHQL_STORY)).values.single()
        val sponsored = storyModelAccessors(story, SPONSORED_DATA_FIELD, SPONSORED_DATA_TYPE).single()
        for (gate in sponsoredGates(gateNamers(bundle), sponsored)) {
            val where = "${bundle.name}: ${gate.method.descriptor()}"
            val sites = splitHostSites(gate.method) { type -> FixtureDex.classes(bundle, setOf(type)).values.singleOrNull() }
            assertTrue("$where: no host object found", sites.isNotEmpty())
            val host = sites.map { it.host }.distinct().single()
            val made = sites.map { it.made }.distinct().single()
            val name = fieldText(made.name)
            val hostClass = FixtureDex.classes(bundle, setOf(host)).values.single()
            val fields = listOf(made.name) + made.carried
            // 590 keeps the name in a superclass's field (LX/070O;->A0T, three classes up from LX/066U;).
            val ancestry = generateSequence(host) { type -> FixtureDex.classes(bundle, setOf(type)).values.singleOrNull()?.superclass }
                .take(16).filter { it != "Ljava/lang/Object;" }.toList()
            assertTrue("$where: the host object's arguments go into fields of its own or its superclasses'",
                fields.all { it.definingClass in ancestry })
            assertEquals("$where: the host name is a String", "Ljava/lang/String;", made.name.type)
            assertEquals("$where: the host object is made with its own arguments",
                "$host-><init>(${fields.joinToString("") { it.type }})V", made.constructor)
            // Its constructor keeps each argument in the field the hook copies it from, itself or
            // through the superclass constructor it hands the argument to.
            val constructor = hostClass.methods.single {
                it.name == "<init>" && "$host-><init>(${it.parameterTypes.joinToString("")})V" == made.constructor
            }
            for ((parameter, field) in fields.withIndex()) {
                assertTrue("$where: argument $parameter is kept in ${field.name}",
                    fieldText(field) in keptIn(bundle, host, constructor, parameter))
            }
            val code = gate.method.implementation!!.instructions.toList()
            val liveness = RegisterLiveness.of(gate.method)
            for (site in sites) {
                val at = "$where at ${site.index}"
                val call = (code[site.index - 3] as ReferenceInstruction).reference as MethodReference
                assertEquals("$at: the viewer config is asked", gate.method.parameterTypes[1].toString(), call.definingClass)
                assertEquals("$at: for the host object", host, call.returnType)
                assertEquals("$at: kept", site.register, (code[site.index - 2] as OneRegisterInstruction).registerA)
                assertEquals("$at: and null-tested", Opcode.IF_EQZ, code[site.index - 1].opcode)
                assertEquals("$at: and null-tested", site.register, (code[site.index - 1] as OneRegisterInstruction).registerA)
                assertEquals("$at: a local for the name and each other argument", fields.size, site.scratch.distinct().size)
                for (scratch in site.scratch) {
                    assertTrue("$at: the hook writes v$scratch, which isn't a local", scratch < gate.method.localRegisterCount())
                    assertTrue("$at: the hook writes v$scratch, which is still read", scratch !in liveness.liveInto(site.index))
                }
                // The gate's answer for the viewer is a static method taking the host object first: the
                // host object's class's up to 589, one taking the superclass keeping the name on 590.
                // Each gate's tests share one call, the later one jumping back to it.
                val statics = code.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                val answer = statics.firstOrNull {
                    ((it as ReferenceInstruction).reference as MethodReference).parameterTypes.firstOrNull()?.toString() in ancestry
                }
                assertTrue("$at: no static takes the host object first; the gate's statics: " +
                    statics.map { it.reference() }.distinct(), answer != null)
                val first = when (answer) {
                    is RegisterRangeInstruction -> answer.startRegister
                    is FiveRegisterInstruction -> answer.registerC
                    else -> -1
                }
                assertEquals("$at: the host object is handed to the answer ${answer!!.reference()}", site.register, first)
                val ref = (answer as ReferenceInstruction).reference as MethodReference
                val answerClass = FixtureDex.classes(bundle, setOf(ref.definingClass)).values.single()
                val decides = answerClass.methods.single { it.descriptor() == ref.descriptor() }
                val readsName = { method: Method ->
                    method.implementation?.instructions?.any { it.opcode == Opcode.IGET_OBJECT && it.reference() == name } == true
                }
                // Or a method of the host object's own classes it asks.
                val asked = decides.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                    .filter { it.definingClass in ancestry }.distinctBy { it.toString() }.mapNotNull { call ->
                        FixtureDex.classes(bundle, setOf(call.definingClass)).values.singleOrNull()?.methods
                            ?.singleOrNull { it.descriptor() == call.descriptor() }
                    }
                assertTrue("$at: that answer (${ref.definingClass}->${ref.name}) reads the host name",
                    readsName(decides) || asked.any(readsName))
            }

            val owner = FixtureDex.classes(bundle, setOf(gate.method.definingClass)).values.single()
            val context = PatchContexts.of(listOf(owner))
            val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == gate.method.descriptor() }
            val original = method.implementation!!.instructions.toList()
            method.splitScreenGate(gate, sites)
            val patched = method.implementation!!.instructions.toList()
            val hookSize = 6 + made.carried.size
            assertEquals("$where gains two instructions for ads and $hookSize a host object", original.size + 2 + hookSize * sites.size, patched.size)
            // Where each hook landed: its own index past every hook found above it.
            val sizes = (sites.map { it.index to hookSize } + (gate.index to 2)).sortedBy { it.first }
            val landed = sizes.mapIndexed { n, (index, _) -> index to index + sizes.take(n).sumOf { it.second } }.toMap()
            assertEquals("$where: the ad check's hook stays", SPONSORED_GATE, patched[landed.getValue(gate.index)].reference())
            val flow = ControlFlow.of(method)
            for (site in sites) {
                val at = landed.getValue(site.index)
                val here = "$where at ${site.index}"
                val named = site.scratch.first()
                assertEquals("$here: the host name is read first", Opcode.IGET_OBJECT, patched[at].opcode)
                assertEquals("$here: the host name is read first", name, patched[at].reference())
                assertEquals("$here: off the host object", listOf(named, site.register),
                    (patched[at] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$here: the extension is asked", SPLIT_SCREEN_HOST, patched[at + 1].reference())
                assertEquals("$here: with the name", listOf(1, named), (patched[at + 1] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })
                assertEquals("$here: its answer is kept", Opcode.MOVE_RESULT_OBJECT, patched[at + 2].opcode)
                assertEquals("$here: its answer is kept", named, (patched[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$here: and null-tested", Opcode.IF_EQZ, patched[at + 3].opcode)
                assertEquals("$here: and null-tested", named, (patched[at + 3] as OneRegisterInstruction).registerA)
                assertEquals("$here: a null lands on Facebook's next instruction", setOf(at + 4, at + hookSize), flow.normal[at + 3].toSet())
                for ((n, field) in made.carried.withIndex()) {
                    val read = patched[at + 4 + n]
                    assertEquals("$here: the old object's ${field.name} is read", fieldText(field), read.reference())
                    assertEquals("$here: the old object's ${field.name} is read", listOf(site.scratch[1 + n], site.register),
                        (read as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                }
                val made1 = at + 4 + made.carried.size
                assertEquals("$here: a host makes a new host object", Opcode.NEW_INSTANCE, patched[made1].opcode)
                assertEquals("$here: a host makes a new host object", host, patched[made1].reference())
                assertEquals("$here: in the old one's register", site.register, (patched[made1] as OneRegisterInstruction).registerA)
                assertEquals("$here: holding that host", Opcode.INVOKE_DIRECT, patched[made1 + 1].opcode)
                assertEquals("$here: holding that host", made.constructor, patched[made1 + 1].reference())
                val init = patched[made1 + 1] as FiveRegisterInstruction
                assertEquals("$here: holding that host and the old object's other arguments", listOf(site.register) + site.scratch,
                    listOf(init.registerC, init.registerD, init.registerE, init.registerF, init.registerG).take(init.registerCount))
                assertEquals("$here: Facebook's instruction follows", code[site.index].opcode.kind(), patched[at + hookSize].opcode.kind())
            }
            val hooks = landed.flatMap { (index, at) -> (at until at + if (index == gate.index) 2 else hookSize).toList() }.toSet()
            assertEquals("$where: Facebook's code stays", original.map { it.opcode.kind() },
                patched.filterIndexed { index, _ -> index !in hooks }.map { it.opcode.kind() })
        }
    }

    @Test
    fun `each declared build hands what the split screen's gates read about an ad to the extension`() = bundles { bundle ->
        adGates(bundle)
    }

    @Test
    fun `each declared build hands the split screen's gates' viewer host to the extension`() = bundles { bundle ->
        hostSites(bundle)
    }

    @Test
    fun `each declared build hands a feed reel description tap's comments gate to the extension`() = bundles { bundle ->
        description(bundle)
    }

    @Test
    fun `each declared build hands a part-height comment sheet's dialog and the surface it opened from to the extension`() = bundles { bundle ->
        tapThrough(bundle)
    }

    @Test
    fun `each declared build hands the comment sheet's views, its header's id and its watch-and-comment flag to the extension as they're set up`() = bundles { bundle ->
        commentViews(bundle)
    }

    @Test
    fun `each declared build hands the comment sheet's height to the extension where its parameters are built`() = bundles { bundle ->
        sheet(bundle)
    }

    @Test
    fun `each declared build asks before each split-screen launcher opens the video above the comments`() = bundles { bundle ->
        launchers(bundle)
    }

    @Test
    fun `each declared build asks before the comment sheet decides whether it fills the screen`() = bundles { bundle ->
        fillsScreen(bundle)
    }
}
