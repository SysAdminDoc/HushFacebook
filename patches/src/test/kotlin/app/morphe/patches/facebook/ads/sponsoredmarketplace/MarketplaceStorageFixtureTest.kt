/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide the Marketplace feed's hold on the home Facebook saved last time (#643, round 5), on every
 * Facebook build the bundle declares: the home is still saved under the five key prefixes the
 * extension's MarketplaceAdFilter.SAVED_HOMES names, AsyncStorageModule's multiGet hands its keys to
 * one reader whose run() reads catalystLocalStorage, and the patch passes the one key that run()
 * reads into its query through the extension right before it's stored, leaving the rest as it was.
 * Round 5b: PrimedStorageModule's getItem reads Marketplace's disk cache through one getter, and
 * the patch passes that getter's key through the same extension method first thing.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class MarketplaceStorageFixtureTest {
    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    /** GOTO_16 and GOTO_32 read as GOTO, and alignment NOPs drop out: an insert can move either. */
    private fun shape(body: List<Instruction>): List<Opcode> = body.map {
        when (it.opcode) {
            Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
            else -> it.opcode
        }
    }.filter { it != Opcode.NOP }

    private fun calls(instruction: Instruction, reference: String) =
        (instruction as? ReferenceInstruction)?.reference?.toString() == reference

    @Test
    fun `each declared build reads the saved home through one storage reader, and the patch asks about its key`() {
        val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                for (saved in SAVED_HOMES) {
                    assertTrue("$name: nothing names $saved", FixtureDex.classesHolding(bundle, saved).isNotEmpty())
                }
                val module = FixtureDex.classes(bundle, setOf(ASYNC_STORAGE))[ASYNC_STORAGE]
                assertNotNull("$name: no $ASYNC_STORAGE", module)
                val get = multiGet(module!!)
                assertNotNull("$name: no one multiGet", get)
                val type = storageReader(get!!)
                assertNotNull("$name: multiGet hands its keys to no one reader", type)
                val reader = FixtureDex.classes(bundle, setOf(type!!))[type]
                assertNotNull("$name: no $type", reader)
                val run = readerRun(reader!!)
                assertNotNull("$name: $type has no one run()", run)
                // 591's Android 9 build asks a string table for the name.
                val tables = FixtureDex.classesHolding(bundle, "catalystLocalStorage").associateBy { it.type }
                assertTrue("$name: $type's run() reads catalystLocalStorage", namesString(run!!, "catalystLocalStorage") { call ->
                    tables[call.definingClass]?.let { resolveStatic(it, call) }
                })
                assertNull("$name: $type", askedKeyRefusal(run))

                val stock = run.body()
                val stored = askedKey(run)!!
                val key = (stock[stored] as OneRegisterInstruction).registerA
                assertTrue("$name: the key comes from the ReadableArray", calls(stock[stored - 2], ARRAY_STRING))

                val context = PatchContexts.of(listOf(module, reader))
                assertNull("$name: what couldn't be hooked", holdAsyncStorageHomes())
                val after = context.mutableClassDefBy(type).methods
                    .single { it.name == "run" && it.parameterTypes.isEmpty() }.body()
                assertTrue("$name: asks right before the key is stored", calls(after[stored], STORED_KEY))
                assertEquals("$name: about the key", listOf(key), after[stored].namedRegisters())
                assertEquals("$name: the answer takes its place", listOf(Opcode.MOVE_RESULT_OBJECT, key),
                    listOf(after[stored + 1].opcode, (after[stored + 1] as OneRegisterInstruction).registerA))
                assertEquals("$name: then it's stored", listOf(Opcode.APUT_OBJECT, key),
                    listOf(after[stored + 2].opcode, (after[stored + 2] as OneRegisterInstruction).registerA))
                assertEquals("$name: the rest of run() stays", shape(stock),
                    shape(after.filterIndexed { index, _ -> index != stored && index != stored + 1 }))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build reads Marketplace's disk cache through one getter, and the patch asks about its key first`() {
        val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                assertTrue("$name: nothing names the disk cache's keys",
                    FixtureDex.classesHolding(bundle, "MarketplaceDiskCache:").isNotEmpty())
                val module = FixtureDex.classes(bundle, setOf(PRIMED_STORAGE))[PRIMED_STORAGE]
                assertNotNull("$name: no $PRIMED_STORAGE", module)
                val getItem = primedGetItem(module!!)
                assertNotNull("$name: no one getItem", getItem)
                val getter = primedStoreGetter(getItem!!)
                assertNotNull("$name: getItem reads through no one store", getter)
                val type = getter!!.definingClass
                val store = FixtureDex.classes(bundle, setOf(type))[type]
                assertNotNull("$name: no $type", store)
                val method = storeGetter(store!!, getter)
                assertNotNull("$name: $type has no $getter with a body", method)
                assertNull("$name: $type", storeGetterRefusal(method!!))

                val stock = method.body()
                val key = method.implementation!!.registerCount - 1
                val context = PatchContexts.of(listOf(module, store))
                assertNull("$name: what couldn't be hooked", holdPrimedHomes())
                val after = context.mutableClassDefBy(type).methods.single {
                    it.name == method.name && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
                }.body()
                assertTrue("$name: asks first thing", calls(after[0], STORED_KEY))
                assertEquals("$name: about the key, p1", listOf(key), after[0].namedRegisters())
                assertEquals("$name: the answer takes its place", listOf(Opcode.MOVE_RESULT_OBJECT, key),
                    listOf(after[1].opcode, (after[1] as OneRegisterInstruction).registerA))
                assertEquals("$name: the rest of the getter stays", shape(stock), shape(after.drop(2)))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private companion object {
        /**
         * The extension's MarketplaceAdFilter.SAVED_HOMES: the keys Facebook saves the home under (588
         * `0BZw.<init>`), with the prefetch and fnl copies of the top picks from round 5c.
         */
        val SAVED_HOMES = listOf(
            "marketplace_unified_home_cache_v1_",
            "marketplace_home_top_picks_item_cache_key_",
            "marketplace_home_prefetch_disk_cache_manifest_key_",
            "marketplace_prefetch_home_top_picks_item_cache_key_",
            "marketplace_fnl_home_top_picks_item_cache_key_",
        )
    }
}
