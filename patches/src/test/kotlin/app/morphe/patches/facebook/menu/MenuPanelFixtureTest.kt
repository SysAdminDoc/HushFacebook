/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.menu

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The side panel's Menu (#184) on every Facebook bundle of every declared build: one method sets the
 * panel up, it asks MobileConfig once whether the panel is the Bloks Menu, and the patch hands that
 * answer to the extension in its own register right before Facebook tests it. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class MenuPanelFixtureTest {
    /**
     * The MobileConfig flag the panel asks per build, read from 583's arm64 and armv7 dex and 584's arm64.
     * 586's was read from both of its bundles, in the panel setup and the bookmarks fragment factory.
     * 588's from the panel setup (`LX/01yX;->A01`) and the factory, the same on both ABIs. 589's
     * from the arm64 factory, which asks a second question before it builds the Bloks page.
     */
    private val bloksPanelFlags = mapOf(
        "585.0.0.47.54" to 0x101019f0058167fL,
        "586.0.0.52.53" to 0x101019f005816c8L,
        "589.0.0.103.55" to 0x1010196005816e1L,
        // 590's panel setup (arm64 `LX/025z;->A02`) and factory, read 2026-12-13.
        "590.1.0.55.111" to 0x1010195005816e6L,
    )

    /** The flag [bundle]'s build asks, by the version in its name. */
    private fun bloksPanelFlag(bundle: String): Long =
        bloksPanelFlags.entries.single { bundle.contains("-${it.key}-") }.value

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    @Test
    fun `each declared bundle asks the extension which Menu goes in the side panel`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val bundles = versions.flatMap { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
        val checked = mutableMapOf<String, String>()
        for (bundle in bundles) {
            val name = bundle.name
            // The panel key's holders too: 586's Android 9 build asks a string table for it.
            val classes = (FixtureDex.classesHolding(bundle, PANEL_SETUP) + FixtureDex.classesHolding(bundle, PANEL_KEY))
                .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
            // 588 asks the flag through a static helper taking the config as an Object.
            val helpers = FixtureDex.classes(bundle, classes.flatMap { it.methods }.flatMap { holder ->
                holder.implementation?.instructions?.toList().orEmpty().mapNotNull { instruction ->
                    instruction.called()?.takeIf {
                        it.returnType == "Z" &&
                            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "J")
                    }?.definingClass
                }
            }.toSet())
            val context = PatchContexts.of((classes + helpers.values).distinctBy { it.type })
            val setups = context.menuPanelSetups()
            assertEquals("$name: methods setting the panel up ${setups.map { "${it.definingClass}->${it.name}" }}", 1, setups.size)
            val method = setups.single()
            val code = method.code()
            val answer = bloksPanelAnswer(method, helpers::get)
            assertNotNull("$name: ${method.definingClass}->${method.name} doesn't ask once whether its panel is the Bloks Menu " +
                "(MobileConfig answers at ${mobileConfigAnswers(code, helpers::get)})", answer)
            // Positive control: the answer is the one for the panel's flag, by its id.
            val flag = code.subList(maxOf(0, answer!! - 4), answer).filterIsInstance<WideLiteralInstruction>()
                .map { it.wideLiteral }
            assertTrue("$name: the answer at $answer isn't for flag ${bloksPanelFlag(name).toString(16)}, saw $flag",
                bloksPanelFlag(name) in flag)
            val register = (code[answer] as OneRegisterInstruction).registerA

            context.askAboutBloksPanel()
            val patched = context.mutableClassDefBy(method.definingClass).methods
                .single { patchedMethod ->
                    patchedMethod.name == method.name &&
                        patchedMethod.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
                }.code()
            assertEquals("$name: two instructions added", code.size + 2, patched.size)
            val ask = patched[answer + 1]
            assertEquals("$name: the extension asked", BLOKS_PANEL, ask.called()?.toString())
            assertEquals("$name: handed the answer",
                listOf(Opcode.INVOKE_STATIC_RANGE, register, 1),
                listOf(ask.opcode, (ask as RegisterRangeInstruction).startRegister, ask.registerCount))
            assertEquals("$name: its answer back in the same register",
                listOf(Opcode.MOVE_RESULT, register),
                listOf(patched[answer + 2].opcode, (patched[answer + 2] as OneRegisterInstruction).registerA))
            assertEquals("$name: Facebook's test right after", listOf(Opcode.IF_EQZ, register),
                listOf(patched[answer + 3].opcode, (patched[answer + 3] as OneRegisterInstruction).registerA))
            val rest = patched.filterIndexed { index, _ -> index != answer + 1 && index != answer + 2 }
            assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, rest.map { it.opcode })
            checked[name] = "${method.definingClass}->${method.name} answer at $answer in v$register"
        }
        assertEquals("a declared bundle went unchecked: $checked", bundles.map { it.name }.toSet(), checked.keys)
        assertTrue("no declared build has a fixture bundle", checked.isNotEmpty())
    }

    /**
     * #184's 0.16.0 report: the native Menu the panel swap asks for is the Menu page, whose factory
     * asks the same flag and builds the Bloks Menu page on a yes. Its answer goes to the extension too.
     */
    @Test
    fun `each declared bundle asks the extension whether the Menu page is the Bloks one`() {
        val versions = Fixtures.versions()
        val bundles = versions.flatMap { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
        val checked = mutableMapOf<String, String>()
        for (bundle in bundles) {
            val name = bundle.name
            val context = PatchContexts.of(FixtureDex.classes(bundle, setOf(MENU_FACTORY)).values.toList())
            val method = context.menuPageFactory()
            assertNotNull("$name: no $MENU_FACTORY->$CREATE_FRAGMENT", method)
            val code = method!!.code()
            val answer = bloksMenuPageAnswer(method)
            assertNotNull("$name: $CREATE_FRAGMENT doesn't ask once whether to build $BLOKS_MENU_PAGE", answer)
            // Positive control: the page asks the panel's flag, by its id.
            val flag = code.subList(maxOf(0, answer!! - 4), answer).filterIsInstance<WideLiteralInstruction>()
                .map { it.wideLiteral }
            assertTrue("$name: the answer at $answer isn't for flag ${bloksPanelFlag(name).toString(16)}, saw $flag",
                bloksPanelFlag(name) in flag)
            val register = (code[answer] as OneRegisterInstruction).registerA

            context.askAboutBloksMenuPage()
            val patched = context.mutableClassDefBy(MENU_FACTORY).methods.single { it.name == CREATE_FRAGMENT }.code()
            assertEquals("$name: two instructions added", code.size + 2, patched.size)
            val ask = patched[answer + 1]
            assertEquals("$name: the extension asked", BLOKS_MENU, ask.called()?.toString())
            assertEquals("$name: handed the answer",
                listOf(Opcode.INVOKE_STATIC_RANGE, register, 1),
                listOf(ask.opcode, (ask as RegisterRangeInstruction).startRegister, ask.registerCount))
            assertEquals("$name: its answer back in the same register",
                listOf(Opcode.MOVE_RESULT, register),
                listOf(patched[answer + 2].opcode, (patched[answer + 2] as OneRegisterInstruction).registerA))
            assertEquals("$name: Facebook's test right after", listOf(Opcode.IF_EQZ, register),
                listOf(patched[answer + 3].opcode, (patched[answer + 3] as OneRegisterInstruction).registerA))
            val built = patched.drop(answer + 4).first { it.opcode == Opcode.NEW_INSTANCE }
            assertEquals("$name: a yes still builds the Bloks page", BLOKS_MENU_PAGE,
                ((built as ReferenceInstruction).reference as TypeReference).type)
            val rest = patched.filterIndexed { index, _ -> index != answer + 1 && index != answer + 2 }
            assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, rest.map { it.opcode })
            checked[name] = "answer at $answer in v$register"
        }
        assertEquals("a declared bundle went unchecked: $checked", bundles.map { it.name }.toSet(), checked.keys)
        assertTrue("no declared build has a fixture bundle", checked.isNotEmpty())
    }

    /**
     * #727: Facebook's own Menu page asks the flag again as it's created, and a yes fills it with the
     * Bloks Menu inside a native shell. Its answer goes to the extension too, on every declared bundle.
     */
    @Test
    fun `each declared bundle asks the extension whether the Menu page holds the Bloks Menu`() {
        val versions = Fixtures.versions()
        val bundles = versions.flatMap { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
        val checked = mutableMapOf<String, String>()
        for (bundle in bundles) {
            val name = bundle.name
            val pages = FixtureDex.classesHolding(bundle, MENU_PAGE_NAME).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
            val built = pages.flatMap { it.methods }.flatMap { method ->
                method.implementation?.instructions?.toList().orEmpty()
                    .filter { it.opcode == Opcode.NEW_INSTANCE }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
            }.toSet()
            val loaders = FixtureDex.classesHolding(bundle, BOOKMARKS_MENU_QUERY)
            val context = PatchContexts.of(
                (pages + loaders + FixtureDex.classes(bundle, built).values).distinctBy { it.type },
            )
            val creates = context.menuPageCreates()
            assertEquals("$name: Menu page creates ${creates.map { "${it.definingClass}->${it.name}" }}", 1, creates.size)
            val method = creates.single()
            val code = method.code()
            val shells = context.bloksMenuShells()
            val answer = bloksShellAnswer(method, shells::contains)
            assertNotNull("$name: ${method.definingClass}->${method.name} doesn't ask once whether to build a Bloks Menu shell " +
                "(shells $shells)", answer)
            val register = (code[answer!!] as OneRegisterInstruction).registerA

            context.askAboutBloksMenuShell()
            val patched = context.mutableClassDefBy(method.definingClass).methods.single { it.name == method.name }.code()
            assertEquals("$name: two instructions added", code.size + 2, patched.size)
            val ask = patched[answer + 1]
            assertEquals("$name: the extension asked", BLOKS_SHELL, ask.called()?.toString())
            assertEquals("$name: handed the answer",
                listOf(Opcode.INVOKE_STATIC_RANGE, register, 1),
                listOf(ask.opcode, (ask as RegisterRangeInstruction).startRegister, ask.registerCount))
            assertEquals("$name: its answer back in the same register",
                listOf(Opcode.MOVE_RESULT, register),
                listOf(patched[answer + 2].opcode, (patched[answer + 2] as OneRegisterInstruction).registerA))
            val test = patched.drop(answer + 3).first { it.opcode != Opcode.CONST_4 && it.opcode != Opcode.CONST_16 }
            assertEquals("$name: Facebook's test of that register comes next", listOf(Opcode.IF_EQZ, register),
                listOf(test.opcode, (test as OneRegisterInstruction).registerA))
            val shell = patched.drop(answer + 3).first { it.opcode == Opcode.NEW_INSTANCE }
            val shellType = ((shell as ReferenceInstruction).reference as TypeReference).type
            assertTrue("$name: a yes still builds the shell, built $shellType", shellType in shells)
            val rest = patched.filterIndexed { index, _ -> index != answer + 1 && index != answer + 2 }
            assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, rest.map { it.opcode })
            checked[name] = "${method.definingClass}->${method.name} answer at $answer in v$register, shell $shellType"
        }
        assertEquals("a declared bundle went unchecked: $checked", bundles.map { it.name }.toSet(), checked.keys)
        assertTrue("no declared build has a fixture bundle", checked.isNotEmpty())
    }

    @Test
    fun `the extension has the hooks the patch calls`() {
        val methods = ExtensionDex.classDef("$EXTENSION_PACKAGE/menu/MenuPanel;").methods
        for ((name, shape) in listOf("bloksPanel" to BLOKS_PANEL, "bloksMenu" to BLOKS_MENU, "bloksShell" to BLOKS_SHELL)) {
            val hook = methods.singleOrNull { it.name == name }
            assertNotNull("the extension has no MenuPanel.$name", hook)
            assertEquals("$name's shape", shape,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }
}
