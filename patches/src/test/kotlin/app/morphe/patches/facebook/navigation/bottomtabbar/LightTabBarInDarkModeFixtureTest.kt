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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Light tab bar in dark mode (#641) on every Facebook build the bundle declares: the tab bar colour
 * picker and where it builds the other tabs' colours, Facebook's always-light context and the
 * static that hands it back. Then the hook on the picker: the extension is asked right before the
 * constructor call, its no lands on that call, and its yes swaps the context for the light one.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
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
        val types = setOf(pickers.single().definingClass, wrappers.single().definingClass)
        return (FixtureDex.classes(bundle, types).values + makerClasses + controller).distinctBy { it.type }
    }

    @Test
    fun `each declared build has every site, and the hook lands on the colours' constructor call`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in bundles(version)) {
                forgetMatches()
                val name = bundle.name
                val context = PatchContexts.of(classesFor(bundle))
                val sites = with(context) { lightTabBarSites() }
                assertNotNull("$name: Light tab bar in dark mode found everything", sites)
                sites!!

                val stock = sites.picker.body()
                val build = sites.build
                val stockCall = stock[build] as FiveRegisterInstruction
                assertEquals("$name: the colours are made right before", Opcode.NEW_INSTANCE, stock[build - 1].opcode)
                assertEquals("$name: and returned right after", Opcode.RETURN_OBJECT, stock[build + 1].opcode)
                assertEquals("$name: the other tabs' colours take the picker's context", sites.picker.implementation!!.registerCount - 3,
                    stockCall.registerD)
                assertTrue("$name: the light context is a static (Context)Context",
                    sites.lightContext.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/Context;") &&
                        sites.lightContext.returnType == "Landroid/content/Context;")

                with(context) {
                    hookLightTabBarInDarkMode()
                }
                val mutable = context.mutableClassDefBy(sites.picker.definingClass).methods.single { it.sameAs(sites.picker) }
                val picker = mutable.body()
                assertEquals("$name: the picker gains five instructions", stock.size + 5, picker.size)
                assertEquals("$name: Facebook's code before the hook stands", stock.subList(0, build).map { it.opcode },
                    picker.subList(0, build).map { it.opcode })

                assertEquals("$name: the picker asks the extension", "$LIGHT_TAB_BAR->lightTabBar()Z", picker[build].reference())
                val answer = (picker[build + 1] as OneRegisterInstruction).registerA
                assertEquals("$name: and keeps its answer", Opcode.MOVE_RESULT, picker[build + 1].opcode)
                assertNotEquals("$name: the answer doesn't take the colours' register", stockCall.registerC, answer)
                assertNotEquals("$name: nor the context's", stockCall.registerD, answer)
                assertTrue("$name: the answer's register is a local", answer < sites.picker.implementation!!.registerCount - 3)

                val skip = picker[build + 2]
                assertEquals("$name: a no skips the light context", Opcode.IF_EQZ, skip.opcode)
                assertEquals("$name: on the answer", answer, (skip as OneRegisterInstruction).registerA)
                assertEquals("$name: straight to the colours' constructor", build + 5,
                    (skip as BuilderOffsetInstruction).target.location.index)

                val light = picker[build + 3]
                assertEquals("$name: a yes asks for the light context",
                    "${sites.lightContext.definingClass}->${sites.lightContext.name}(Landroid/content/Context;)Landroid/content/Context;",
                    light.reference())
                assertEquals("$name: of the picker's context", stockCall.registerD to 1,
                    (light as RegisterRangeInstruction).startRegister to light.registerCount)
                assertEquals("$name: which takes the context's place", Opcode.MOVE_RESULT_OBJECT, picker[build + 4].opcode)
                assertEquals("$name: in its register", stockCall.registerD, (picker[build + 4] as OneRegisterInstruction).registerA)

                val call = picker[build + 5] as FiveRegisterInstruction
                assertEquals("$name: the colours' constructor follows", stockCall.reference(), (call as Instruction).reference())
                assertEquals("$name: with its registers", stockCall.registerC to stockCall.registerD, call.registerC to call.registerD)
                assertEquals("$name: and the return", Opcode.RETURN_OBJECT, picker[build + 6].opcode)

                // Facebook's own branches land where they did: none on the hook.
                val landings = picker.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }
                assertTrue("$name: a branch of Facebook's lands on the hook: $landings",
                    landings.none { it in build..(build + 4) })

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
