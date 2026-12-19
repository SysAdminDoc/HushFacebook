/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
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
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clean up Reels' Saved videos hook (#404) on every Facebook build the bundle declares: the
 * opens-elsewhere ask Watch again uses names its channel through one sibling returning a String,
 * that sibling and the ask both spell out Saved's channel (so the extension compares against what
 * Facebook really returns), and after the patch the ask hands that channel to the extension right
 * after it lands and returns no on a yes, with the rest of the ask Facebook's. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class SavedVideosFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Method.sameAs(other: Method) = name == other.name && returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)

    /** Every class in [bundle] logging a Watch again tap, calling a method shaped like the ask, or defining one. */
    private fun holders(bundle: java.io.File): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            dex.classes.filterTo(found) { classDef ->
                !classDef.type.startsWith(EXTENSION_PACKAGE) && classDef.methods.any { method ->
                    isOpensElsewhereAsk(method) || WATCH_AGAIN_MARKERS.any { holdsString(method, it) } ||
                        method.body().any { instruction -> instruction.called()?.let(::isOpensElsewhereAsk) == true }
                }
            }
        }
        return found.map(ImmutableClassDef::of)
    }

    @Test
    fun `each declared build's saved videos ask the extension before they open Reels`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = holders(bundle)
                val context = PatchContexts.of(classes)
                val (ask, _) = watchAgainAnchors(context.watchAgainTaps())
                val owner = classes.single { it.type == ask.definingClass }
                val method = owner.methods.single { it.name == ask.name && isOpensElsewhereAsk(it) }
                val channel = channelCall(method, ask)
                assertNotNull("$name: ${described(ask)} names no channel", channel)
                val namer = method.body()[channel!!.call].called()!!
                val sibling = owner.methods.single { it.name == namer.name && it.returnType == namer.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == namer.parameterTypes.map(CharSequence::toString) }
                // Positive control: Saved's channel is what the sibling hands back, and what the ask then says yes to.
                assertTrue("$name: ${described(namer)} never names $SAVED_CHANNEL", holdsString(sibling, SAVED_CHANNEL))
                assertTrue("$name: ${described(ask)} never compares against $SAVED_CHANNEL", holdsString(method, SAVED_CHANNEL))

                // As Clean up Reels runs it: Watch again's hook goes in first, on the same ask.
                assertEquals("$name: both hooks on the ask go in", emptyList<String>(), context.hookWatchAgainAsk())
                val original = method.body()
                val patched = context.mutableClassDefBy(owner.type).methods.single { it.sameAs(method) }.body()
                val at = channel.call + 2
                assertEquals("$name: five instructions added", original.size + 5, patched.size)
                val call = patched[at]
                assertEquals("$name: the channel goes to the extension", STAYS_IN_PLAYER, call.called()?.let(::described))
                call as RegisterRangeInstruction
                assertEquals("$name: from the register Facebook took it in",
                    listOf(1, channel.register), listOf(call.registerCount, call.startRegister))
                val answer = (patched[at + 1] as OneRegisterInstruction).registerA
                assertEquals("$name: the answer is taken", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                assertNotEquals("$name: the answer lands on the channel", channel.register, answer)
                assertEquals("$name: then branched on, set to no and returned",
                    listOf(Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN),
                    listOf(patched[at + 2].opcode, patched[at + 3].opcode, patched[at + 4].opcode))
                assertEquals("$name: all in the answer's register", listOf(answer, answer, answer),
                    (2..4).map { (patched[at + it] as OneRegisterInstruction).registerA })
                assertEquals("$name: the no is false", 0, (patched[at + 3] as NarrowLiteralInstruction).narrowLiteral)
                val addresses = patched.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                assertEquals("$name: Facebook's own answer goes on where it did",
                    addresses[at + 5], addresses[at + 2] + (patched[at + 2] as OffsetInstruction).codeOffset)
                assertEquals("$name: the rest is Facebook's",
                    original.map { it.opcode }, patched.filterIndexed { index, _ -> index !in at until at + 5 }.map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `native Saved skips the channel ask but can take the dashboard player branch`() {
        val checked = mutableSetOf<String>()
        val module = "Lcom/facebook/saved2/react/SaveDashboardModule;"
        val payload = "Lcom/facebook/video/watch/entrypoint/params/parcel/WatchEntryPointParamsParcelablePayload;"
        val marker = "UNIFIED_PLAYER_VDD_IN_WARION"
        for (version in Fixtures.versions()) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val viewers = FixtureDex.classesHolding(bundle, marker)
                val native = viewers.flatMap { it.methods }.single { m ->
                    holdsString(m, marker) && m.parameterTypes.map { it.toString() } == listOf("Ljava/lang/String;") &&
                        m.returnType == "V"
                }
                val original = native.body()
                assertTrue(bundle.name, original.none { it.called()?.let(::isOpensElsewhereAsk) == true })
                val types = FixtureDex.classes(bundle, setOf(module, payload))
                val fallback = types.getValue(module).methods.single { it.name == "launchVideoWithTag" }.body()
                    .mapNotNull { it.called() }.single { it.parameterTypes.size == 5 && it.returnType == "V" }
                val dashboard = FixtureDex.classes(bundle, setOf(fallback.definingClass)).values.single()
                val extension = ExtensionDex.classDef(SAVED_VIDEOS)
                val context = PatchContexts.of(viewers + types.values + dashboard + extension)
                context.keepNativeSavedVideosInPlayer()
                val body = context.mutableClassDefBy(native.definingClass).methods.single { it.sameAs(native) }.body()
                val at = body.indexOfFirst { it.called()?.name == "openSaved" && it.called()?.definingClass == SAVED_VIDEOS }
                assertTrue("${bundle.name}: no native Saved route", at > 1)
                assertEquals("keep the double-tap guard", "Ljava/util/concurrent/atomic/AtomicLong;->set(J)V",
                    body[at - 2].called().toString())
                assertEquals(PLAYER_ORIGIN, ((body[at - 1] as ReferenceInstruction).reference as FieldReference).type)
                val call = body[at] as FiveRegisterInstruction
                assertEquals(4, call.registerCount)
                val registers = original.take(3).associate {
                    ((it as ReferenceInstruction).reference as FieldReference).type to (it as OneRegisterInstruction).registerA
                }
                assertEquals(listOf(registers.getValue("Landroid/content/Context;"), registers.getValue(FB_USER_SESSION),
                    registers.getValue(payload)), listOf(call.registerC, call.registerD, call.registerF))
                assertEquals((body[at - 1] as OneRegisterInstruction).registerA, call.registerE)
                assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    body.slice(at + 1..at + 3).map { it.opcode })
                val addresses = body.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                assertEquals("an unhandled tap continues normally", addresses[at + 4],
                    addresses[at + 2] + (body[at + 2] as OffsetInstruction).codeOffset)
                assertEquals(original.map { it.opcode },
                    body.filterIndexed { i, _ -> i !in at - 1..at + 3 }.map { it.opcode })
                val methods = context.mutableClassDefBy(SAVED_VIDEOS).methods
                val read = methods.single { it.name == "savedId" }.body()
                val match = types.getValue(payload).methods.single { it.returnType == "Ljava/lang/Integer;" &&
                    it.parameterTypes.map { t -> t.toString() } == listOf("Ljava/lang/String;") }.body()
                val fields = match.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
                assertEquals("the selected video id and first story when it's absent",
                    fields.dropWhile { it.type != "Ljava/lang/String;" }.take(3).map { it.toString() },
                    read.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }.map { it.toString() })
                assertEquals(match.mapNotNull { it.called() }.filter { it.definingClass != "Ljava/lang/String;" }.map { it.toString() },
                    read.mapNotNull { it.called()?.toString() })
                val player = methods.single { it.name == "startPlayer" }.body()
                val launch = player.indexOfFirst { it.called()?.toString() == fallback.toString() }
                assertTrue("missing the actual dashboard launch", launch > 0)
                val last = player[launch - 1] as NarrowLiteralInstruction
                assertEquals("use its player path, without a tag", 0, last.narrowLiteral)
                assertEquals((last as OneRegisterInstruction).registerA, (player[launch] as FiveRegisterInstruction).registerG)
                checked += version
            }
        }
        assertEquals(Fixtures.versions(), checked)
    }

    @Test
    fun `the native save sheet sorts the collection models before Facebook adds its own rows`() {
        val checked = mutableSetOf<String>()
        for (version in Fixtures.versions()) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val sheet = FixtureDex.classesHolding(bundle, COLLECTION_SHEET).single()
                val rows = FixtureDex.classesHolding(bundle, COLLECTION_ROW)
                val row = rows.single { owner -> owner.methods.any { it.name == "render" } }
                val models = FixtureDex.classes(bundle, row.fields.map { it.type }.toSet())
                val context = PatchContexts.of(rows + sheet + models.values + ExtensionDex.classDef(SAVED_VIDEOS))
                val before = sheet.methods.single { it.name == "render" }.body()
                context.sortSavedCollections()
                val body = context.mutableClassDefBy(sheet.type).methods.single { it.name == "render" }.body()
                assertEquals(bundle.name, before.size + 2, body.size)
                val at = body.indexOfFirst { it.called()?.toString() == "$SAVED_VIDEOS->collections(Ljava/util/List;)Ljava/util/List;" }
                assertTrue("missing the picker action in ${bundle.name}", at > 0)
                val call = body[at] as RegisterRangeInstruction
                assertEquals(1, call.registerCount)
                assertEquals(Opcode.IGET_OBJECT, body[at - 1].opcode)
                assertEquals((body[at - 1] as OneRegisterInstruction).registerA, call.startRegister)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, body[at + 1].opcode)
                assertEquals(call.startRegister, (body[at + 1] as OneRegisterInstruction).registerA)
                val key = body.drop(at + 2).first { it.opcode == Opcode.FILLED_NEW_ARRAY } as FiveRegisterInstruction
                assertEquals("the models flow into the sheet's own key and recommendation sort", call.startRegister, key.registerC)
                assertEquals("no edits to any other row", before.map { it.opcode },
                    body.filterIndexed { i, _ -> i !in at..at + 1 }.map { it.opcode })
                val getter = context.mutableClassDefBy(SAVED_VIDEOS).methods.single { it.name == "collectionName" }
                    .body().single { it.opcode == Opcode.INVOKE_INTERFACE }.called()!!
                assertEquals("Ljava/lang/String;", getter.returnType)
                assertNotEquals("getId", getter.name)
                assertTrue("use the same label as the native row",
                    row.methods.single { it.name == "render" }.body().count { it.called()?.toString() == getter.toString() } >= 2)
                checked += version
            }
        }
        assertEquals(Fixtures.versions(), checked)
    }

    @Test
    fun `the extension has the hook and compares against Saved's channel`() {
        val hook = ExtensionDex.classDef(SAVED_VIDEOS).methods.singleOrNull { it.name == "staysInPlayer" }
        assertNotNull("the extension has no $STAYS_IN_PLAYER", hook)
        assertEquals("the hook's shape", STAYS_IN_PLAYER, described(hook!!))
        assertTrue("the hook isn't public static",
            AccessFlags.STATIC.isSet(hook.accessFlags) && AccessFlags.PUBLIC.isSet(hook.accessFlags))
        assertTrue("the hook never names $SAVED_CHANNEL", holdsString(hook, SAVED_CHANNEL))
    }
}
