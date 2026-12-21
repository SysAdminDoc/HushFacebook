/*
 * Modified for Hushfacebook (Facebook), 2026.
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.util

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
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
import app.morphe.patches.facebook.layout.theme.COLOUR_DATA
import app.morphe.patches.facebook.layout.theme.TYPED_VALUE_DATA
import app.morphe.patches.facebook.layout.theme.darkBranchLiterals
import app.morphe.patches.facebook.layout.theme.readColourData
import app.morphe.patches.facebook.media.pip.isHome
import app.morphe.patches.facebook.media.progressbar.scrubberSeekBar
import app.morphe.patches.facebook.misc.screenshots.ADD_FLAGS
import app.morphe.patches.facebook.misc.screenshots.WINDOW
import app.morphe.patches.facebook.misc.screenshots.allowScreenshots
import app.morphe.patches.facebook.media.framestep.touchListenerCandidates
import app.morphe.patches.facebook.media.hdr.OWN_SET_COLOR_MODE
import app.morphe.patches.facebook.media.hdr.OWN_SURFACE_BUILT
import app.morphe.patches.facebook.media.hdr.SET_COLOR_MODE
import app.morphe.patches.facebook.media.hdr.SURFACE_VIEW
import app.morphe.patches.facebook.media.hdr.sendSurfaceViews
import app.morphe.patches.facebook.media.hdr.sendWindowCalls
import app.morphe.patches.facebook.misc.appicons.COMPONENT_CALLS
import app.morphe.patches.facebook.misc.appicons.PACKAGE_MANAGER
import app.morphe.patches.facebook.misc.appicons.componentStandIn
import app.morphe.patches.facebook.misc.appicons.routeComponentCalls
import app.morphe.patches.facebook.misc.haptics.PERFORM
import app.morphe.patches.facebook.misc.haptics.VIEW
import app.morphe.patches.facebook.misc.haptics.turnOffHaptics
import app.morphe.patches.facebook.navigation.bottomtabbar.TAB_TAG
import app.morphe.patches.facebook.navigation.bottomtabbar.darkBarReads
import app.morphe.patches.facebook.navigation.bottomtabbar.isReelsTabBarAnswer
import app.morphe.patches.facebook.navigation.bottomtabbar.isSearchTabBuilder
import app.morphe.patches.facebook.reels.callsBuilder
import app.morphe.patches.facebook.reels.hold.isHoldNuxCheck
import app.morphe.patches.facebook.reels.hold.madeTypes
import app.morphe.patches.facebook.reels.hold.playerCallees
import app.morphe.patches.facebook.reels.hold.stateUpdateMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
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
    fun `a colour lookup leaves unrelated bodies alone and sees a newly added field read`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.readColourData())
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "iget v0, v1, $TYPED_VALUE_DATA")
        assertEquals(1, method.readColourData())
        assertEquals(COLOUR_DATA, (method.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `looking for the video tab leaves unrelated bodies alone`() {
        val method = MutableMethod(stock)
        assertEquals(false, isHome(method, stock, emptyList()))
        assertEquals(false, bodyIsBuilt(method))
    }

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
    fun `the haptics hook leaves unrelated bodies alone and sees a newly added tap`() {
        val method = MutableMethod(stock)
        assertEquals(0 to 0, method.turnOffHaptics())
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "invoke-virtual { v1, v0 }, $VIEW->performHapticFeedback(I)Z")
        assertEquals(1 to 0, method.turnOffHaptics())
        assertEquals(PERFORM, (method.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `the HDR hook leaves unrelated bodies alone and sees a newly added window call`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.sendWindowCalls())
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "invoke-virtual { v1, v0 }, $SET_COLOR_MODE")
        assertEquals(1, method.sendWindowCalls())
        assertEquals(OWN_SET_COLOR_MODE, (method.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `the surface hook leaves unrelated bodies alone and follows a newly added constructor`() {
        val method = MutableMethod(stock)
        assertEquals(0, method.sendSurfaceViews())
        assertEquals(false, bodyIsBuilt(method))

        method.addInstruction(1, "new-instance v0, $SURFACE_VIEW")
        method.addInstruction(2, "invoke-direct { v0, v1 }, $SURFACE_VIEW-><init>(Landroid/content/Context;)V")
        assertEquals(1, method.sendSurfaceViews())
        assertEquals(OWN_SURFACE_BUILT, (method.implementation!!.instructions[3] as ReferenceInstruction).reference.toString())
    }

    @Test
    fun `the icon hook routes an added component call without copying its sibling`() {
        val name = "setComponentEnabledSettings"
        val standIn = componentStandIn(name)
        val owner = ImmutableClassDef(
            stock.definingClass, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(stock, staticListBuilder()),
        )
        val context = PatchContexts.of(listOf(owner, ExtensionDex.classDef(standIn.substringBefore("->"))))
        val methods = context.mutableClassDefBy(owner.type).methods
        val caller = methods.single { it.name == stock.name }
        caller.addInstruction(1, "invoke-virtual { v1, v0 }, $PACKAGE_MANAGER->$name${COMPONENT_CALLS.getValue(name)}")
        assertEquals(1, routeComponentCalls())
        assertEquals(standIn, (caller.implementation!!.instructions[1] as ReferenceInstruction).reference.toString())
        assertEquals(false, bodyIsBuilt(methods.single { it.name == "list" }))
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
    fun `checking for controls in the player reads only its direct calls`() {
        val player = MutableClass(
            ImmutableClassDef(stock.definingClass, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null,
                listOf(stock, ImmutableMethod.of(staticListBuilder()))),
        )
        val caller = player.methods.single { it.name == stock.name }
        val other = player.methods.single { it.name == "list" }
        assertEquals(0, playerCallees(player, caller).size)
        assertEquals(false, bodyIsBuilt(other))
        caller.addInstruction(1, "invoke-static {}, Lapp/Host;->list()Lcom/google/common/collect/ImmutableList;")
        assertEquals(other, playerCallees(player, caller).single())
    }

    @Test
    fun `looking for a dark tab bar does not copy unrelated methods`() {
        val method = MutableMethod(stock)
        assertEquals(0, darkBarReads(method, "Lapp/Tab;").size)
        assertEquals(false, bodyIsBuilt(method))
    }

    @Test
    fun `a tab answer without a paint branch or video id needs no editable body`() {
        val original = MutableMethod(stock)
        original.addInstruction(0, "invoke-interface { v1 }, Lapp/Tab;->visible()Z")
        original.addInstruction(1, "move-result v0")
        val caller = MutableMethod(ImmutableMethod.of(original))
        assertEquals(0, darkBarReads(caller, "Lapp/Tab;").size)
        assertEquals(false, bodyIsBuilt(caller))

        val answer = MutableMethod(
            ImmutableMethod(stock.definingClass, "visible", listOf(ImmutableMethodParameter(TAB_TAG, null, null)),
                "Z", AccessFlags.PUBLIC.value, null, null,
                ImmutableMethodImplementation(2, listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0),
                    ImmutableInstruction11x(Opcode.RETURN, 0)), null, null)),
        )
        assertEquals(false, isReelsTabBarAnswer(answer))
        assertEquals(false, bodyIsBuilt(answer))
    }

    @Test
    fun `scanning a player constructor for state and touch callbacks leaves it alone`() {
        val init = ImmutableMethod(stock.definingClass, "<init>", emptyList(), "V", AccessFlags.PUBLIC.value, null, null,
            stock.implementation)
        val holder = MutableClass(
            ImmutableClassDef(stock.definingClass, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(init)),
        )
        val ctor = holder.methods.single()
        assertEquals(emptyList<String>(), touchListenerCandidates(holder))
        assertEquals(false, bodyIsBuilt(ctor))
        assertEquals(false, isHoldNuxCheck(ctor))
        assertEquals(null, stateUpdateMethod(holder, "Lapp/Update;"))
        assertEquals(emptySet<String>(), madeTypes(holder))
        assertEquals(false, bodyIsBuilt(ctor))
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
