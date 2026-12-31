/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredposts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_FIELD
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_STUB
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.treeFieldKey
import app.morphe.patches.facebook.shared.FEED_UNIT_EDGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page a tapped notification opens (#163) on every Facebook build the bundle declares, found the
 * way the patch finds it: one row component, whose render settles on its unit once, with one int for
 * its place and one field for the list it's in. The page's own section builds that row and never
 * names the feed's edge, which is why the feed guard can't see its ads. The hook then asks the
 * extension about each row. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class NotificationFeedAdsFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference

    /** Every class and interface [type] is, itself included. */
    private fun withSupertypes(bundle: java.io.File, type: String): Collection<ClassDef> {
        val found = mutableMapOf<String, ClassDef>()
        var wanted = setOf(type)
        while (wanted.isNotEmpty()) {
            val next = FixtureDex.classes(bundle, wanted)
            found += next
            wanted = next.values.flatMap { listOfNotNull(it.superclass) + it.interfaces }.toSet() - found.keys -
                wanted
        }
        return found.values
    }

    @Test
    fun `each declared build asks the extension about every row of the notification feed`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val rows = FixtureDex.classesHolding(bundle, MINI_FEED_ROW_NAME)
                val adsLists = FixtureDex.classesHolding(bundle, ADS_SUBFEED_SURFACE)
                val sections = adsLists.flatMap { methodsHolding(it, ADS_SUBFEED_SURFACE) }
                    .mapNotNull { fieldGiven(it, ADS_SUBFEED_SURFACE)?.definingClass }.toSet()
                val pool = rows + adsLists + FixtureDex.classes(bundle, sections).values +
                    withSupertypes(bundle, GRAPHQL_STORY) + ExtensionDex.classDef(NOTIFICATION_FEED_ADS)
                val context = PatchContexts.of(pool.distinctBy { it.type })
                val row = with(context) { notificationFeedRow() }
                val component = row.render.definingClass

                // Positive control: the notification feed's own section builds this row, off a list
                // that never names the feed's edge. The guard on addNewEdgeToCollection sees none of it.
                val pages = FixtureDex.classesHolding(bundle, "MiniFeedRootPaginableSection")
                assertEquals("$name: the page's section", 1, pages.size)
                assertTrue("$name: the page's section doesn't build ${row.render.definingClass}", pages.single().methods.any { method ->
                    method.implementation?.instructions?.any {
                        it.opcode == Opcode.NEW_INSTANCE && (it.reference() as TypeReference).type == component
                    } == true
                })
                for (classDef in pages + rows.filter { it.type == component }) {
                    assertFalse("$name: ${classDef.type} names the feed's edge", classDef.methods.any { method ->
                        (listOf(method.returnType) + method.parameterTypes.map(CharSequence::toString)).any { it == FEED_UNIT_EDGE } ||
                            method.implementation?.instructions?.any { FEED_UNIT_EDGE in it.reference().toString() } == true
                    })
                }

                val stock = row.render.code()
                val at = row.unit.at
                assertEquals("$name: the unit's test", listOf(Opcode.IF_NEZ, row.unit.register),
                    listOf(stock[at].opcode, (stock[at] as OneRegisterInstruction).registerA))
                // Facebook's own answer for a row with nothing to draw is no component.
                assertEquals("$name: the place", "I", row.position.type)
                assertEquals("$name: the list's name", "Ljava/lang/String;", row.surface.type)
                assertTrue("$name: the render never reads the row's place", stock.any { it.opcode == Opcode.IGET && it.reference() == row.position })
                assertTrue("$name: the ad mark isn't sponsored_data", row.sponsoredData.code().any {
                    (it as? NarrowLiteralInstruction)?.narrowLiteral == treeFieldKey(SPONSORED_DATA_FIELD)
                })

                with(context) { hookNotificationFeedAds() }
                val patched = with(context) { mutableClassDefBy(component) }.methods
                    .single { it.name == row.render.name && it.parameterTypes.size == 1 && it.returnType == row.render.returnType }
                val code = patched.code()
                val asks = code.indices.filter { code[it].reference().toString() == HIDE_NOTIFICATION_FEED_AD }
                assertEquals("$name: questions asked", 1, asks.size)
                val ask = asks.single()
                val copy = code[ask - 1] as TwoRegisterInstruction
                val self = patched.implementation!!.registerCount - 2
                assertEquals("$name: this, copied down", listOf(Opcode.MOVE_OBJECT_FROM16, self), listOf(code[ask - 1].opcode, copy.registerB))
                val call = code[ask] as FiveRegisterInstruction
                assertEquals("$name: the row and its unit", listOf(copy.registerA, row.unit.register), listOf(call.registerC, call.registerD))
                assertEquals("$name: the answer decides",
                    listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT, Opcode.IF_NEZ),
                    code.subList(ask + 1, ask + 6).map { it.opcode })
                assertEquals("$name: then the render's own test", row.unit.register, (code[ask + 5] as OneRegisterInstruction).registerA)

                val stubs = with(context) { mutableClassDefBy(NOTIFICATION_FEED_ADS) }.methods
                    .filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 1 }.associateBy { it.name }
                for ((stub, field, read) in listOf(
                    Triple(ROW_POSITION_STUB, row.position, Opcode.IGET), Triple(ROW_SURFACE_STUB, row.surface, Opcode.IGET_OBJECT),
                )) {
                    val body = stubs.getValue(stub).code()
                    val p0 = stubs.getValue(stub).implementation!!.registerCount - 1
                    assertEquals("$name: $stub casts the row", listOf(Opcode.CHECK_CAST, component),
                        listOf(body[0].opcode, (body[0].reference() as TypeReference).type))
                    assertEquals("$name: $stub reads the field", read, body[1].opcode)
                    assertEquals("$name: $stub reads the field", field.toString(), (body[1].reference() as FieldReference).toString())
                    assertEquals("$name: $stub in its own register", listOf(p0, p0),
                        (body[1] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                }
                assertTrue("$name: the story's ad mark is asked", stubs.getValue(SPONSORED_DATA_STUB).code().any {
                    it.reference().toString() == row.sponsoredData.toString()
                })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
