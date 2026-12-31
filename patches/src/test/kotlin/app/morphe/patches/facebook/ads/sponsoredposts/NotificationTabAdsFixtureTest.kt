/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredposts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.treeFieldKey
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Notifications tab's rows (#163) on every Facebook build the bundle declares, found the way the
 * patch finds them. The getters the extension reads are held to the names of the fields behind them,
 * `rvpv_logging_metadata`, `ad_tracking_token` and `row_type`, in every model that answers them, so
 * the rule rests on Facebook's own mark for an ad and not on a getter that happened to fit. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class NotificationTabAdsFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun Method.reads(field: String) = implementation?.instructions?.any {
        (it as? NarrowLiteralInstruction)?.narrowLiteral == treeFieldKey(field)
    } == true

    @Test
    fun `each declared build asks the extension about every row of the Notifications tab`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, "BUCKET_HEADER") + FixtureDex.classesHolding(bundle, JEWEL_SURFACE)
                val named = holders.flatMap { it.methods }.flatMap { method ->
                    listOfNotNull(
                        method.takeIf(::isTabRowFactory)?.parameterTypes?.single()?.toString(),
                        method.takeIf { holdsString(it, JEWEL_SURFACE) && holdsString(it, AD_CLIENT_TOKEN) }
                            ?.let(::adTokenGetter)?.definingClass,
                    )
                }.toSet()
                val pool = holders + FixtureDex.classes(bundle, named).values + ExtensionDex.classDef(NOTIFICATION_TAB_ADS)
                val context = PatchContexts.of(pool.distinctBy { it.type })
                val rows = with(context) { notificationTabRows() }

                // Positive control: every model behind the two interfaces reads the named field.
                val rowType = rows.metadata.definingClass
                val models = FixtureDex.classesNaming(bundle, rowType).filter { rowType in it.interfaces }
                assertTrue("$name: no model answers a row", models.isNotEmpty())
                for (model in models) {
                    assertTrue("$name: ${model.type} logs from another field", model.methods.any {
                        it.name == rows.metadata.name && it.reads("rvpv_logging_metadata")
                    })
                    assertTrue("$name: ${model.type} types its row by another field", model.methods.any {
                        it.name == rows.rowType.name && it.reads("row_type")
                    })
                }
                val logging = rows.adToken.definingClass
                val tokens = FixtureDex.classesNaming(bundle, logging).filter { logging in it.interfaces }
                assertTrue("$name: no model answers the token", tokens.isNotEmpty())
                for (model in tokens) {
                    assertTrue("$name: ${model.type} answers another field for the ad token", model.methods.any {
                        it.name == rows.adToken.name && it.reads("ad_tracking_token")
                    })
                }
                // Facebook's list of row types has one for ads, and the factory builds nothing for it.
                assertFalse("$name: the factory builds AD rows now", holdsString(rows.factory, "AD"))
                // Nulls are the factory's own answer: it has one for a type it doesn't know.
                val stock = rows.factory.code()

                with(context) { hookNotificationTabAds() }
                val patched = with(context) { mutableClassDefBy(rows.factory.definingClass) }.methods.single(::isTabRowFactory)
                val code = patched.code()
                assertEquals("$name: asked first", HIDE_NOTIFICATION_TAB_AD, code[0].called())
                assertEquals("$name: about the row", listOf(patched.implementation!!.registerCount - 1, 1),
                    (code[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
                assertEquals("$name: null for an ad",
                    listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT), code.subList(1, 5).map { it.opcode })
                assertEquals("$name: then the factory's own code", stock.first().opcode, code[5].opcode)
                // The rows behind the unread count and the next request come from another factory, untouched.
                val asking = with(context) { pool.distinctBy { it.type }.map { mutableClassDefBy(it.type) } }.flatMap { it.methods }
                    .count { method -> method.implementation?.instructions?.any { it.called() == HIDE_NOTIFICATION_TAB_AD } == true }
                assertEquals("$name: methods asking", 1, asking)

                val stubs = with(context) { mutableClassDefBy(NOTIFICATION_TAB_ADS) }.methods
                    .filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 1 }.associateBy { it.name }
                val token = stubs.getValue(AD_TOKEN_STUB).code()
                assertEquals("$name: the token's reads",
                    listOf(rows.metadata.toString(), rows.adToken.toString()), token.mapNotNull { it.called() }.take(2))
                assertEquals("$name: a row with no logging model has no token",
                    listOf(Opcode.CHECK_CAST, Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT, Opcode.IF_EQZ,
                        Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), token.take(7).map { it.opcode })
                val p0 = stubs.getValue(AD_TOKEN_STUB).implementation!!.registerCount - 1
                assertEquals("$name: in its own register", p0, (token[6] as OneRegisterInstruction).registerA)
                val type = stubs.getValue(ROW_TYPE_STUB).code()
                assertEquals("$name: the type's read", rows.rowType.toString(), type.firstNotNullOf { it.called() })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
