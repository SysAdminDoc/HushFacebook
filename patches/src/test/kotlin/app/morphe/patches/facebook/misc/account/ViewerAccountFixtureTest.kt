/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.account

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.PatchLogCapture
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookupEnd
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The account reader on every Facebook build the bundle declares: each has a session lookup, and the
 * extension's stub calls one of them. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class ViewerAccountFixtureTest {
    @Test
    fun `each declared build fills the account reader`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val abis = mutableListOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val shaped = FixtureDex.methodsWhere(bundle, dexFilter = { true }) { method ->
                    method.returnType == FB_USER_SESSION && AccessFlags.STATIC.isSet(method.accessFlags) &&
                        method.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/Context;")
                }
                val owners = FixtureDex.classes(bundle, shaped.map { it.definingClass }.toSet())
                val lookups = shaped.filter { sessionLookupEnd(owners.getValue(it.definingClass), it) != null }
                assertTrue("$name: no session lookup", lookups.isNotEmpty())

                val context = PatchContexts.of(
                    lookups.map { owners.getValue(it.definingClass) }.distinctBy { it.type } + ExtensionDex.classDef(VIEWER_ACCOUNT),
                )
                val warnings = PatchLogCapture.warnings { viewerAccountPatch.execute(context) }
                assertEquals("$name: the reader wasn't filled", emptyList<String>(), warnings)

                val stubs = context.mutableClassDefBy(VIEWER_ACCOUNT).methods
                fun code(stub: String) = stubs.single { it.name == stub }.implementation!!.instructions.toList()
                val session = code("userSession")
                assertEquals("$name: the stub's call", Opcode.INVOKE_STATIC_RANGE, session[0].opcode)
                assertTrue("$name: the stub doesn't ask a session lookup",
                    (session[0] as ReferenceInstruction).reference.toString() in
                        lookups.map { "${it.definingClass}->${it.name}(Landroid/content/Context;)$FB_USER_SESSION" })
                assertEquals("$name: the stub's answer", Opcode.RETURN_OBJECT, session[2].opcode)
                assertEquals("$name: patched() doesn't answer true", 1,
                    (code("patched")[0] as NarrowLiteralInstruction).narrowLiteral)
                abis += bundle.nameWithoutExtension.substringAfter("-$version-")
            }
        }
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }
}
