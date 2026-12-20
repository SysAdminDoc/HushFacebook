/*
 * Modified for Hushfacebook (Facebook), 2026.
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.util

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.font.DEFAULT_FROM_STYLE
import app.morphe.patches.facebook.font.OWN_DEFAULT_FROM_STYLE
import app.morphe.patches.facebook.font.sendDefaultReads
import app.morphe.patches.facebook.font.sendLayoutObtains
import app.morphe.patches.facebook.font.sendLineEdges
import app.morphe.patches.facebook.font.sendTextLayouts
import app.morphe.patches.facebook.font.sendTextViews
import app.morphe.patches.facebook.layout.theme.darkBranchLiterals
import app.morphe.patches.facebook.media.progressbar.scrubberSeekBar
import app.morphe.patches.facebook.misc.screenshots.ADD_FLAGS
import app.morphe.patches.facebook.misc.screenshots.WINDOW
import app.morphe.patches.facebook.misc.screenshots.allowScreenshots
import app.morphe.patches.facebook.navigation.bottomtabbar.isSearchTabBuilder
import app.morphe.patches.facebook.reels.callsBuilder
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * A pass that only looks reads a mutable class's methods through [readOnly], so the patcher doesn't
 * build and keep an editable copy of every body it looks at. The view has to read what the dex will
 * hold and stay the same method to every lookup and edit.
 */
class ReadOnlyMethodsTest {
    private val stock = ImmutableMethod(
        "Lapp/Host;", "run", emptyList(), "V", AccessFlags.PUBLIC.value, null, null,
        ImmutableMethodImplementation(
            2,
            listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 1), ImmutableInstruction10x(Opcode.RETURN_VOID)),
            null,
            null,
        ),
    )

    @Test
    fun `the font hook leaves unrelated bodies alone and sees a newly added default read`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.sendDefaultReads { false })
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "invoke-static { v0 }, $DEFAULT_FROM_STYLE")
        assertEquals(1, method.sendDefaultReads { false })
        assertEquals(OWN_DEFAULT_FROM_STYLE, (method.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `layout and view hooks leave non matching siblings alone`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.sendLayoutObtains())
        assertEquals(false, bodyIsBuilt(method))
        assertEquals(emptyList<String>(), method.sendTextLayouts())
        assertEquals(false, bodyIsBuilt(method))
        assertEquals(0, method.sendLineEdges())
        assertEquals(false, bodyIsBuilt(method))
        assertEquals(0, method.sendTextViews())
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `the screenshot hook leaves unrelated bodies alone and sees a newly added flag call`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.allowScreenshots())
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "invoke-virtual { v1, v0 }, $WINDOW->addFlags(I)V")
        assertEquals(1, method.allowScreenshots())
        assertEquals(ADD_FLAGS, (method.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `checking a static helper for feed strings leaves its body alone`() {
        val method = staticListBuilder()
        assertEquals(false, isStringTable(method))
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `looking for dark colours leaves unrelated bodies alone`() {
        val method = MutableMethod(stock)
        assertEquals(emptyList<Int>(), method.darkBranchLiterals("Lapp/Theme;->dark()Z"))
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `looking for the scrubber leaves unrelated bodies alone`() {
        val owner = MutableClass(
            ImmutableClassDef("Lapp/Host;", AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(stock)),
        )
        assertThrows(PatchException::class.java) { scrubberSeekBar(owner, "Lapp/Host;->bar:Landroid/view/View;") }
        assertEquals(false, bodyIsBuilt(owner.methods.single()))
    }

    @Test
    fun `checking a list builder for the search tab leaves its body alone`() {
        val method = staticListBuilder()
        assertEquals(false, isSearchTabBuilder(method))
        assertEquals(false, bodyIsBuilt(method))
    }

    private fun staticListBuilder() = MutableMethod(
        ImmutableMethod(
            "Lapp/Host;", "list", emptyList(), "Lcom/google/common/collect/ImmutableList;",
            AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(
                1, listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)), null, null,
            ),
        ),
    )

    @Test
    fun `looking for the search pill sees an edit without copying non callers`() {
        val method = MutableMethod(stock)
        val builder = staticListBuilder()
        assertEquals(false, callsBuilder(method, builder))
        assertEquals(false, bodyIsBuilt(method))
        method.addInstruction(0, "invoke-static { }, $builder")
        assertEquals(true, callsBuilder(method, builder))
    }

    @Test
    fun `reading through the view builds no body`() {
        val method = MutableMethod(stock)
        assertEquals(listOf(Opcode.CONST_4, Opcode.RETURN_VOID), method.readOnly().implementation!!.instructions.map { it.opcode })
        assertNotNull("this patcher doesn't say whether a body was built, so the view is off", bodyIsBuilt(method))
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `a plain read builds the body the view leaves alone`() {
        val method = MutableMethod(stock)
        method.implementation!!.instructions.count()
        assertEquals(true, bodyIsBuilt(method))
    }

    @Test
    fun `the view reads an edit made after it was taken`() {
        val method = MutableMethod(stock)
        val view = method.readOnly()
        assertEquals(2, view.implementation!!.instructions.count())
        method.addInstruction(0, "const/4 v1, 0x0")
        assertEquals(listOf(Opcode.CONST_4, Opcode.CONST_4, Opcode.RETURN_VOID), view.implementation!!.instructions.map { it.opcode })
    }

    @Test
    fun `the view is the same method to lookups and edits`() {
        val owner = MutableClass(
            ImmutableClassDef("Lapp/Host;", AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(stock)),
        )
        val method = owner.methods.single()
        val view = method.readOnly()
        assertEquals(method, view)
        assertEquals(method.hashCode(), view.hashCode())
        assertEquals(method.toString(), view.toString())
        assertSame(method, owner.findMutableMethodOf(view))
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `a method that isn't mutable is read as it is`() {
        assertSame(stock, stock.readOnly())
    }
}
