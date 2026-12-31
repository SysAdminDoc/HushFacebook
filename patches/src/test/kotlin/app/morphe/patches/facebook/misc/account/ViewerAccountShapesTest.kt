/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.account

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.seen.hideSeenPostsPatch
import app.morphe.patches.facebook.media.resume.resumeLongVideosPatch
import app.morphe.patches.facebook.misc.extension.PatchLogCapture
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.stories.seen.viewStoriesAnonymouslyPatch
import app.morphe.patches.facebook.stories.suggested.hideSuggestedStoriesPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The extension's account reader over stand-in session lookups: one that can be told apart fills it,
 * and without one the extension is left saying there's none, which keeps one list for every account.
 */
class ViewerAccountShapesTest {
    private val context = "Landroid/content/Context;"
    private val viewer = "Lfixture/ViewerContext;"

    /** A class with Facebook's lookup: it asks who the Context is for and hands that to [end]. */
    private fun lookup(type: String, end: String = "Lfixture/Sessions;->of($viewer)$FB_USER_SESSION"): ClassDef {
        val method = MutableMethod(
            ImmutableMethod(
                type, "session", listOf(ImmutableMethodParameter(context, null, null)), FB_USER_SESSION,
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(2, emptyList(), null, null),
            ),
        )
        method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                invoke-interface { v0, p0 }, Lfixture/Viewers;->ask($context)$viewer
                move-result-object v0
                invoke-static { v0 }, $end
                move-result-object v0
                return-object v0
            """,
        )
        return ImmutableClassDef(
            type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, emptyList(), listOf(method),
        )
    }

    private fun BytecodePatchContext.code(stub: String): List<Instruction> =
        mutableClassDefBy(VIEWER_ACCOUNT).methods.single { it.name == stub }.implementation!!.instructions.toList()

    private fun BytecodePatchContext.saysPatched() =
        (code("patched").first { it is NarrowLiteralInstruction } as NarrowLiteralInstruction).narrowLiteral == 1

    @Test
    fun `the reader asks Facebook's lookup and says it's there`() {
        val patched = PatchContexts.of(listOf(lookup("Lfixture/B;"), lookup("Lfixture/A;"), ExtensionDex.classDef(VIEWER_ACCOUNT)))
        assertTrue("it said it was there before the patch", !patched.saysPatched())
        assertEquals(emptyList<String>(), PatchLogCapture.warnings { viewerAccountPatch.execute(patched) })

        val code = patched.code("userSession")
        assertEquals(listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), code.take(3).map { it.opcode })
        assertEquals("Lfixture/A;->session($context)$FB_USER_SESSION", (code[0] as ReferenceInstruction).reference.toString())
        assertTrue(patched.saysPatched())
    }

    @Test
    fun `without one lookup to trust the reader stays as it was`() {
        for (classes in listOf(emptyList(), listOf(lookup("Lfixture/A;"), lookup("Lfixture/B;", "Lfixture/Others;->of($viewer)$FB_USER_SESSION")))) {
            val patched = PatchContexts.of(classes + ExtensionDex.classDef(VIEWER_ACCOUNT))
            val before = patched.code("userSession").map { it.opcode }
            val warnings = PatchLogCapture.warnings { viewerAccountPatch.execute(patched) }
            assertEquals(warnings.toString(), 1, warnings.size)
            assertTrue(warnings.single(), warnings.single().contains("one list"))
            assertEquals(before, patched.code("userSession").map { it.opcode })
            assertTrue("it says a lookup is there", !patched.saysPatched())
        }
    }

    @Test
    fun `every patch that keeps such a list brings the reader`() {
        for (owner in listOf(hideSeenPostsPatch, resumeLongVideosPatch, viewStoriesAnonymouslyPatch, hideSuggestedStoriesPatch)) {
            assertTrue("${owner.name} doesn't bring it", viewerAccountPatch in owner.dependencies)
        }
    }
}
