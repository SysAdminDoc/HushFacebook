/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.reelspeed

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.media.resume.VIDEO_PLAYER_PARAMS
import app.morphe.patches.facebook.media.resume.reportedValues
import app.morphe.patches.facebook.shared.MOBILE_CONFIG
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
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
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Speed on finished live videos on every Facebook build the bundle declares: one gear menu builder,
 * the method holding UNIFIED_PLAYER_VDD_ENGAGEMENT_STATE (from 587, calling a getter that answers
 * true when the state equals it) that casts to the speed row's click handler, and in it one engagement test between a MobileConfig flag's if-nez and a goto onto the
 * speed row. The flag is a MobileConfig read or its cached copy, the tested register is set to 1
 * right after the engagement state compares equal, and the row's isSponsored register holds
 * VideoPlayerParams' isSponsored, as the params' debug dump reports it. Then the patch's hook, run
 * on those classes: four instructions in front of the test, both yeses jumping to the row, and
 * nothing else moved. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReplaySpeedFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    /** A goto keeps its kind unless the patcher had to widen it; the rest compare as they are. */
    private fun shape(code: List<Instruction>) = code.filter { it.opcode != Opcode.NOP }
        .map { if (it.opcode == Opcode.GOTO || it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode }

    /**
     * The body compares the engagement state with a string by equals and answers true when they
     * match: the result is returned, or an if-nez on it jumps to a 1 that's returned.
     */
    private fun answersEngaged(body: List<Instruction>): Boolean {
        val addresses = body.runningFold(0) { address, it -> address + it.codeUnits }
        fun returnsOne(at: Int) = body.getOrNull(at)?.let { it.opcode == Opcode.CONST_4 && (it as NarrowLiteralInstruction).narrowLiteral == 1 } == true &&
            body.getOrNull(at + 1)?.let { it.opcode == Opcode.RETURN && (it as OneRegisterInstruction).registerA == (body[at] as OneRegisterInstruction).registerA } == true
        return body.indices.any { at ->
            val load = body[at]
            val call = body.getOrNull(at + 1) as? FiveRegisterInstruction
            val equals = (call as? ReferenceInstruction)?.reference as? MethodReference
            val result = body.getOrNull(at + 2)
            val next = body.getOrNull(at + 3)
            ((load as? ReferenceInstruction)?.reference as? StringReference)?.string == ENGAGEMENT_STATE &&
                call != null && equals?.name == "equals" && equals.returnType == "Z" &&
                (load as OneRegisterInstruction).registerA in listOf(call.registerC, call.registerD).take(call.registerCount) &&
                result?.opcode == Opcode.MOVE_RESULT && next != null && (next as? OneRegisterInstruction)?.registerA == (result as OneRegisterInstruction).registerA &&
                (next.opcode == Opcode.RETURN ||
                    next.opcode == Opcode.IF_NEZ && returnsOne(addresses.indexOf(addresses[at + 3] + (next as OffsetInstruction).codeOffset)))
        }
    }

    @Test
    fun `each declared build has one gear menu builder, and the hook goes in front of its engagement test`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val paramsClass = FixtureDex.classes(bundle, setOf(VIDEO_PLAYER_PARAMS)).values.single()
                val dumps = paramsClass.methods.filter { m -> REEL_PARAM_STUBS.keys.all { holdsString(m, it) } }
                assertEquals("$name: methods reporting ${REEL_PARAM_STUBS.keys}", 1, dumps.size)
                val sponsored: FieldReference = reportedValues(dumps.single())["isSponsored"]
                    ?: throw AssertionError("$name: the dump doesn't report isSponsored")

                // 586 moved the tap's name into a string table, which the row asks for it.
                val rows = FixtureDex.classesHolding(bundle, GEAR_SPEED_TAP).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val tapTables = rows.associateBy { it.type }
                val tapResolve: (MethodReference) -> Method? = { call -> tapTables[call.definingClass]?.let { resolveStatic(it, call) } }
                val rowTypes = (rows.filter { row -> row.methods.any { !isStringTable(it) && holdsString(it, GEAR_SPEED_TAP) } }.map { it.type } +
                    FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tapTables } }) {
                        it.implementation != null && !isStringTable(it) && !it.definingClass.startsWith(EXTENSION_CLASSES) &&
                            namesString(it, GEAR_SPEED_TAP, tapResolve)
                    }.map { it.definingClass }).toSet()
                assertTrue("$name: no speed row names \"$GEAR_SPEED_TAP\"", rowTypes.isNotEmpty())
                val holders = FixtureDex.classesHolding(bundle, ENGAGEMENT_STATE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                // The Android 9+ build asks a string table for the state instead of holding it (#102).
                val tables = holders.associateBy { it.type }
                val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
                fun rowCasts(method: Method) = method.code().filter { it.opcode == Opcode.CHECK_CAST }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
                    .filter { it in rowTypes }.distinct()
                val naming = holders.flatMap { it.methods }.filter { it.implementation != null && holdsString(it, ENGAGEMENT_STATE) } +
                    FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
                        it.implementation != null && !holdsString(it, ENGAGEMENT_STATE) && rowCasts(it).isNotEmpty() &&
                            namesString(it, ENGAGEMENT_STATE, resolve)
                    }
                // 587 moved the state's compare into an instance ()Z of the player's state, which the
                // builder calls instead of naming the state.
                val getters = holders.flatMap { it.methods }.filter {
                    !AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.isEmpty() && it.returnType == "Z" &&
                        it.implementation != null && answersEngaged(it.code())
                }.mapTo(HashSet()) { it.definingClass to it.name }
                fun asksGetter(instruction: Instruction): Boolean {
                    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
                    return call.parameterTypes.isEmpty() && call.returnType == "Z" && (call.definingClass to call.name) in getters
                }
                val builders = naming.flatMap { method -> rowCasts(method).map { method to it } }.ifEmpty {
                    FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in rowTypes } }) {
                        it.implementation != null && !it.definingClass.startsWith(EXTENSION_CLASSES) &&
                            rowCasts(it).isNotEmpty() && it.code().any(::asksGetter)
                    }.flatMap { method -> rowCasts(method).map { method to it } }
                }
                assertEquals("$name: builders naming \"$ENGAGEMENT_STATE\" casting to a speed row", 1, builders.size)
                val (builder, rowType) = builders.single()
                val builderClass = FixtureDex.classes(bundle, setOf(builder.definingClass)).values.single()

                val site = replaySpeedSite(builder, rowType, sponsored)
                val code = builder.code()
                val flagTest = site.test - 1

                // The if-nez reads a MobileConfig flag, freshly read or cached in a boolean field.
                // 588 reads it through a static helper that only casts the config and asks it (LX/01BN;->A1a).
                fun readsConfig(call: MethodReference?): Boolean {
                    if (call == null) return false
                    if (call.definingClass.contains("mobileconfig")) return true
                    val helper = FixtureDex.classes(bundle, setOf(call.definingClass)).values.singleOrNull()?.methods?.singleOrNull {
                        it.name == call.name && it.returnType == call.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                    } ?: return false
                    val body = helper.implementation?.instructions?.toList().orEmpty()
                    return AccessFlags.STATIC.isSet(helper.accessFlags) && body.size <= 4 &&
                        body.any { it.opcode == Opcode.CHECK_CAST && ((it as ReferenceInstruction).reference as TypeReference).type == MOBILE_CONFIG } &&
                        body.any { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.definingClass == MOBILE_CONFIG }
                }
                // 590 asks one getter for the flag or the state and lays the row right after the test,
                // and its if-nez is the live check (LX/05X1;->A09 on arm64, read 2026-12-13), jumping
                // past the row with the test.
                val fallsIntoRow = site.speedRow == site.test + 1
                assertEquals("$name: the row follows the test", version.startsWith("590."), fallsIntoRow)
                val flagWriters = builder.writersReaching(flagTest, site.flag)
                assertTrue("$name: the flag at $flagTest has no writer", flagWriters.isNotEmpty())
                for (writer in flagWriters) {
                    val instruction = code[writer]
                    val asked = (code[writer - 1] as? ReferenceInstruction)?.reference as? MethodReference
                    val mobileConfig = instruction.opcode == Opcode.MOVE_RESULT && readsConfig(asked)
                    val liveCheck = fallsIntoRow && instruction.opcode == Opcode.MOVE_RESULT && asked?.returnType == "Z" &&
                        asked.parameterTypes.isEmpty()
                    assertTrue("$name: the flag's writer at $writer is ${instruction.opcode}",
                        mobileConfig || liveCheck || instruction.opcode == Opcode.IGET_BOOLEAN)
                }
                assertTrue("$name: the hook's v${site.scratch} is read after the test",
                    site.scratch !in RegisterLiveness.of(builder).liveInto(site.test))

                // The tested register is set to 1 right after the engagement state compares equal, or
                // the getter comparing it answers.
                val compare = code.indices.firstOrNull { at ->
                    ((code[at] as? ReferenceInstruction)?.reference as? StringReference)?.string == ENGAGEMENT_STATE ||
                        tableStringAt(code, at, resolve) == ENGAGEMENT_STATE || asksGetter(code[at])
                } ?: throw AssertionError("$name: the builder doesn't name $ENGAGEMENT_STATE")
                val engagedSet = (compare until minOf(compare + 8, code.size)).any { at ->
                    val instruction = code[at]
                    (instruction.opcode == Opcode.CONST_4 || instruction.opcode == Opcode.CONST_16) &&
                        (instruction as OneRegisterInstruction).registerA == site.engaged &&
                        (instruction as NarrowLiteralInstruction).narrowLiteral == 1
                }
                assertTrue("$name: v${site.engaged} isn't set to 1 after the engagement state compares", engagedSet)

                // The row's isSponsored test reads the field the dump reports, through one move at most.
                val rowTest = code[site.speedRow + 3]
                assertEquals("$name: the row's isSponsored test", site.sponsored, (rowTest as OneRegisterInstruction).registerA)
                val fed = builder.writersReaching(site.speedRow + 3, site.sponsored).all { writer ->
                    val instruction = code[writer]
                    val read = if (instruction.opcode == Opcode.IGET_BOOLEAN) instruction
                    else code[builder.writersReaching(writer, (instruction as TwoRegisterInstruction).registerB).single()]
                    ((read as ReferenceInstruction).reference as FieldReference).name == sponsored.name
                }
                assertTrue("$name: the row's isSponsored isn't ${sponsored.name}", fed)

                // The patch on those classes.
                val extension = ExtensionDex.classDef("Lapp/morphe/extension/facebook/media/ReplaySpeed;")
                val offer = extension.methods.single { it.name == "offerSpeed" }
                assertEquals("$name: offerSpeed's parameters", listOf("I"), offer.parameterTypes.map(CharSequence::toString))
                assertEquals("$name: offerSpeed's answer", "Z", offer.returnType)
                assertTrue("$name: offerSpeed isn't public static",
                    AccessFlags.PUBLIC.isSet(offer.accessFlags) && AccessFlags.STATIC.isSet(offer.accessFlags))
                val rowClasses = FixtureDex.classes(bundle, rowTypes).values
                val context = PatchContexts.of((rows + rowClasses + holders + listOf(builderClass, extension)).distinctBy { it.type })
                context.offerReplaySpeed(sponsored)
                val patched = context.mutableClassDefBy(builder.definingClass).methods.single {
                    it.name == builder.name && it.returnType == builder.returnType &&
                        it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
                }
                val after = patched.code()
                val test = site.test
                assertEquals("$name: the hook", listOf(Opcode.IF_NEZ, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_NEZ, Opcode.IF_EQZ),
                    after.subList(test, test + 5).map { it.opcode })
                assertEquals("$name: the extension's question", OFFER_SPEED, (after[test + 1] as ReferenceInstruction).reference.toString())
                val call = after[test + 1] as RegisterRangeInstruction
                assertEquals("$name: the register handed over", site.sponsored to 1, call.startRegister to call.registerCount)
                assertEquals("$name: the registers the hook reads and writes", listOf(site.engaged, site.scratch, site.scratch, site.engaged),
                    listOf(test, test + 2, test + 3, test + 4).map { (after[it] as OneRegisterInstruction).registerA })

                val flow = ControlFlow.of(patched)
                val row = if (site.speedRow < test) site.speedRow else site.speedRow + 4
                assertEquals("$name: the row after the hook", Opcode.MOVE_RESULT_OBJECT, after[row + 1].opcode)
                assertEquals("$name: an engaged player's jump", row, flow.normal[test].first())
                assertEquals("$name: a yes's jump", row, flow.normal[test + 3].first())
                if (fallsIntoRow) {
                    assertEquals("$name: a live video still skips the row with the test", flow.normal[test + 4].first(), flow.normal[test - 1].first())
                    assertTrue("$name: Facebook's test still falls into the row", row in flow.normal[test + 4])
                } else {
                    assertEquals("$name: Facebook's flag still jumps to the row", row, flow.normal[test - 1].first())
                    assertEquals("$name: Facebook's goto still goes to the row", listOf(row), flow.normal[test + 5])
                }
                assertEquals("$name: the builder's other instructions", shape(code),
                    shape(after.filterIndexed { index, _ -> index !in test until test + 4 }))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }
}
