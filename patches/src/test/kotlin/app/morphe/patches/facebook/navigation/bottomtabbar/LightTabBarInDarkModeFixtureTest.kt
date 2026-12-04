/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.layout.theme.DARK_MODE_ANSWER
import app.morphe.patches.facebook.layout.theme.DarkModeFingerprint
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Light tab bar in dark mode (#641) on every Facebook build the bundle declares: the tab bar colour
 * picker and the other tabs' colours it names, Facebook's always-light context and the static that
 * hands it back. Then the hook in the colours' (Context) constructor, which the tab bar calls itself
 * (the picker only tells the Video tab's set apart, so a hook there never coloured the bar on the
 * S22): the extension is asked first thing, its no lands on Facebook's first instruction, and its
 * yes swaps the context for the light one. The picker stays as it was. Reads the fixture bundles
 * from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class LightTabBarInDarkModeFixtureTest {
    @Before
    @After
    fun forgetMatches() {
        DarkModeFingerprint.clearMatch()
    }

    private val versions = Fixtures.versions()

    private fun bundles(version: String) = Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.reference(): String? = (this as? ReferenceInstruction)?.reference?.toString()

    private fun Method.sameAs(other: Method) = name == other.name && returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    /** The classes the hook reads: the picker's, the light context maker's, its static's and the dark mode controller. */
    private fun classesFor(bundle: File): List<ClassDef> {
        val pickers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == "Lcom/facebook/auth/usersession/FbUserSession;" } }) {
            isTabBarPicker(it)
        }
        assertEquals("${bundle.name}: tab bar colour pickers", 1, pickers.size)
        val makerClasses = FixtureDex.classesHolding(bundle, LIGHT_MODE_CONTEXT)
        val makers = makerClasses.flatMap { it.methods }.filter(::isLightModeContext)
        assertEquals("${bundle.name}: light context makers", 1, makers.size)
        val maker = makers.single()
        val wrappers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == maker.definingClass } }) {
            isLightModeWrapper(it, maker)
        }
        assertEquals("${bundle.name}: statics handing back the light context", 1, wrappers.size)
        val controller = FixtureDex.classesHolding(bundle, "fb.e2e.enable_dark_mode").single()
        val picker = pickers.single()
        val build = otherTabsColours(picker)
        assertNotNull("${bundle.name}: the picker builds the other tabs' colours", build)
        val setType = ((picker.body()[build!!] as ReferenceInstruction).reference as MethodReference).definingClass
        val types = setOf(picker.definingClass, wrappers.single().definingClass, setType)
        return (FixtureDex.classes(bundle, types).values + makerClasses + controller).distinctBy { it.type }
    }

    @Test
    fun `each declared build has every site, and the hook goes first in the colours' constructor`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in bundles(version)) {
                forgetMatches()
                val name = bundle.name
                val context = PatchContexts.of(classesFor(bundle))
                val sites = with(context) { lightTabBarSites() }
                assertNotNull("$name: Light tab bar in dark mode found everything", sites)
                sites!!

                val stockPicker = sites.picker.body()
                val build = otherTabsColours(sites.picker)!!
                assertEquals("$name: the picker builds the other tabs' colours with the hooked constructor",
                    "${sites.colours.definingClass}->${sites.colours.name}(Landroid/content/Context;)V", stockPicker[build].reference())
                assertTrue("$name: the colours' constructor takes just a context", isContextConstructor(sites.colours))
                val stock = sites.colours.body()
                val registers = sites.colours.implementation!!.registerCount
                val ctx = registers - 1
                assertTrue("$name: the light context is a static (Context)Context",
                    sites.lightContext.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/Context;") &&
                        sites.lightContext.returnType == "Landroid/content/Context;")

                with(context) {
                    hookLightTabBarInDarkMode()
                }
                val picker = context.mutableClassDefBy(sites.picker.definingClass).methods.single { it.sameAs(sites.picker) }.body()
                assertEquals("$name: the picker stays as it was", stockPicker.map { it.opcode }, picker.map { it.opcode })
                assertTrue("$name: the picker doesn't ask the extension",
                    picker.none { it.reference() == "$LIGHT_TAB_BAR->lightTabBar()Z" })

                val colours = context.mutableClassDefBy(sites.colours.definingClass).methods.single { it.sameAs(sites.colours) }.body()
                assertEquals("$name: the constructor gains five instructions", stock.size + 5, colours.size)
                assertEquals("$name: Facebook's constructor follows the hook as it was", stock.map { it.opcode },
                    colours.subList(5, colours.size).map { it.opcode })

                assertEquals("$name: the constructor asks the extension first", "$LIGHT_TAB_BAR->lightTabBar()Z", colours[0].reference())
                val answer = (colours[1] as OneRegisterInstruction).registerA
                assertEquals("$name: and keeps its answer", Opcode.MOVE_RESULT, colours[1].opcode)
                assertTrue("$name: in a local, clear of this and the context", answer < registers - 2)

                val skip = colours[2]
                assertEquals("$name: a no skips the light context", Opcode.IF_EQZ, skip.opcode)
                assertEquals("$name: on the answer", answer, (skip as OneRegisterInstruction).registerA)
                assertEquals("$name: straight to Facebook's first instruction", 5, (skip as BuilderOffsetInstruction).target.location.index)

                val light = colours[3]
                assertEquals("$name: a yes asks for the light context",
                    "${sites.lightContext.definingClass}->${sites.lightContext.name}(Landroid/content/Context;)Landroid/content/Context;",
                    light.reference())
                assertEquals("$name: of the constructor's context", ctx to 1,
                    (light as RegisterRangeInstruction).startRegister to light.registerCount)
                assertEquals("$name: which takes the context's place", Opcode.MOVE_RESULT_OBJECT, colours[4].opcode)
                assertEquals("$name: in its register", ctx, (colours[4] as OneRegisterInstruction).registerA)

                // The hook never touches this, which Facebook's first instruction initializes.
                assertEquals("$name: Facebook starts with the super constructor", Opcode.INVOKE_DIRECT, stock.first().opcode)
                assertEquals("$name: on this", registers - 2, (stock.first() as FiveRegisterInstruction).registerC)
                assertTrue("$name: the hook leaves this alone", colours.subList(0, 5).none { instruction ->
                    (instruction as? OneRegisterInstruction)?.registerA == registers - 2 ||
                        (instruction as? RegisterRangeInstruction)?.startRegister == registers - 2
                })

                // Facebook's own branches land where they did: none on the hook.
                val landings = colours.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }
                assertTrue("$name: a branch lands on the hook: $landings", landings.none { it in 0..4 })

                // The switch reads Facebook's own dark mode answer.
                val controller = context.mutableClassDefBy(with(context) { DarkModeFingerprint.method }.definingClass)
                assertTrue("$name: the dark mode answer goes to the extension",
                    controller.methods.any { method -> method.body().any { it.reference() == DARK_MODE_ANSWER } })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
