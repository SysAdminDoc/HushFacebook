/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.video

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction3rc
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a post menu is filled, on hand-built code: 585 calls the menu builders' base, 586 calls an
 * interface the base implements, and only a builder taking the player origin opens a post's menu.
 */
class PostMenuShapesTest {
    private val base = "Lfixture/Base;"
    private val fill = "Lfixture/Fill;"
    private val signature = listOf(MENU, VIEW, "Lfixture/Props;", PLAYER_ORIGIN)
    private val baseClass = ImmutableClassDef(base, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", listOf(fill), null, null,
        emptyList<ImmutableField>(), emptyList<ImmutableMethod>())

    private fun call(opcode: Opcode, owner: String, name: String = "B7q", parameters: List<String> = signature) =
        ImmutableInstruction3rc(opcode, 10, parameters.size + 1, ImmutableMethodReference(owner, name, parameters, "V"))

    private fun builder(vararg parameters: String) = ImmutableMethod("Lfixture/Builder;", "A04",
        parameters.map { ImmutableMethodParameter(it, null, null) }, "Ljava/lang/Object;",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, null)

    @Test
    fun `a virtual call on the base fills the menu, as 585 does`() {
        assertTrue(fillsPostMenu(call(Opcode.INVOKE_VIRTUAL_RANGE, base), baseClass, "B7q", signature))
    }

    @Test
    fun `an interface call on an interface of the base fills the menu, as 586 does`() {
        assertTrue(fillsPostMenu(call(Opcode.INVOKE_INTERFACE_RANGE, fill), baseClass, "B7q", signature))
    }

    @Test
    fun `other calls of the same name don't`() {
        assertFalse("an interface the base doesn't implement",
            fillsPostMenu(call(Opcode.INVOKE_INTERFACE_RANGE, "Lfixture/Other;"), baseClass, "B7q", signature))
        assertFalse("a virtual call on the interface",
            fillsPostMenu(call(Opcode.INVOKE_VIRTUAL_RANGE, fill), baseClass, "B7q", signature))
        assertFalse("an override calling its base",
            fillsPostMenu(call(Opcode.INVOKE_SUPER_RANGE, base), baseClass, "B7q", signature))
        assertFalse("another name", fillsPostMenu(call(Opcode.INVOKE_INTERFACE_RANGE, fill, "B7r"), baseClass, "B7q", signature))
        assertFalse("another signature", fillsPostMenu(call(Opcode.INVOKE_INTERFACE_RANGE, fill, parameters = signature.dropLast(1)),
            baseClass, "B7q", signature))
    }

    @Test
    fun `only a builder taking the player origin opens a post's menu`() {
        assertTrue(opensPostMenu(builder(VIEW, "Lfixture/Session;", PLAYER_ORIGIN, "Ljava/lang/Float;"), signature))
        assertFalse("586's builder for promotion and carousel units",
            opensPostMenu(builder(VIEW, "Ljava/lang/Integer;", "Ljava/lang/Runnable;"), signature))
    }

    /** A static viewer menu builder of three parameters, the screen last (p2, v4), with [body]. */
    private fun viewer(body: String) = MutableMethod(
        ImmutableMethod("Lfixture/Viewer;", "A09", listOf("Lfixture/Menu;", "Lfixture/Post;", "Lfixture/Screen;")
            .map { ImmutableMethodParameter(it, null, null) }, "V", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null, null, ImmutableMethodImplementation(5, emptyList(), null, null)),
    ).apply { addInstructionsWithLabels(0, body) }

    private fun screenKeptTo(body: String): Boolean {
        val method = viewer(body)
        val instructions = method.implementation!!.instructions.toList()
        return screenKept(method, instructions, instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }, 4)
    }

    @Test
    fun `the screen may reach the end narrowed or as null, as 590's viewer builder leaves it, but not replaced`() {
        assertTrue("untouched", screenKeptTo("nop\nreturn-void"))
        assertTrue("narrowed by a cast", screenKeptTo("check-cast p2, Lfixture/Narrow;\nreturn-void"))
        assertTrue("dropped to null on one way", screenKeptTo("if-eqz p1, :keep\nconst/4 p2, 0x0\n:keep\nreturn-void"))
        assertTrue("narrowed, then dropped on one way",
            screenKeptTo("check-cast p2, Lfixture/Narrow;\nif-eqz p1, :keep\nconst/4 p2, 0x0\n:keep\nreturn-void"))
        assertFalse("null on every way", screenKeptTo("const/4 p2, 0x0\nreturn-void"))
        assertFalse("replaced by another parameter", screenKeptTo("move-object p2, p1\nreturn-void"))
        assertFalse("replaced on one way", screenKeptTo("if-eqz p1, :keep\nmove-object p2, p1\n:keep\nreturn-void"))
        assertFalse("a cast of something else", screenKeptTo("move-object p2, p1\ncheck-cast p2, Lfixture/Narrow;\nreturn-void"))
    }

    @Test
    fun `the helper takes the screen as an Object and the builder's other leading parameters as they are`() {
        val stock = builder("Lfixture/Menu;", "Lfixture/Post;", "Lfixture/Screen;", "Lfixture/Item;", "I", "Z")
        assertEquals(listOf("Lfixture/Menu;", "Lfixture/Post;", "Ljava/lang/Object;", "Lfixture/Item;", "I"), viewerHelperParameters(stock))
    }
}
