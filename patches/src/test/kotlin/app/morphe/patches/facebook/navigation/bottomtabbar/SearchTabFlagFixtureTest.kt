/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Search tab on each declared Facebook build (#706): the tab bar's list builder adds SearchTab
 * behind one MobileConfig flag, every method reading that flag in the whole app is one the patch
 * finds, and each read's answer goes through the extension right after its move-result, the rest of
 * each method as Facebook wrote it.
 */
class SearchTabFlagFixtureTest {
    private companion object {
        /** The flag, 589's as probed on 2026-12-12 and 591's on 2026-12-21 (both ABIs carry the same MobileConfig ids). */
        val FLAGS = mapOf("589.0.0.103.55" to 0x101001e01250156L, "591.1.0.61.56" to 0x101001e0125014fL)

        /**
         * Methods reading it, probed with a whole-app scan on 589 and 590 arm64: the tab list builder,
         * the classic top bar's two builders, the newer bar's button list, its Litho render and the
         * search screen's tab-root check.
         */
        const val READERS = 6

        val WIDE_CONSTS = setOf(Opcode.CONST_WIDE, Opcode.CONST_WIDE_32, Opcode.CONST_WIDE_16, Opcode.CONST_WIDE_HIGH16)
        val GOTOS = setOf(Opcode.GOTO_16, Opcode.GOTO_32)
    }

    private fun bundles(check: (File, String) -> Unit) {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle, version)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Method.body() = implementation?.instructions?.toList().orEmpty()

    private fun loads(method: Method, flag: Long) =
        method.body().count { it.opcode in WIDE_CONSTS && (it as WideLiteralInstruction).wideLiteral == flag }

    private fun kind(opcode: Opcode) = if (opcode in GOTOS) Opcode.GOTO else opcode

    /** Tab order knows the Search tab by the class the patch finds the builder adding (#715). */
    @Test
    fun `the extension's Search tab class is the one the builder adds`() {
        val name = ExtensionDex.stringConstant("Lapp/morphe/extension/facebook/navigation/FacebookTabs;", "SEARCH_CLASS")
        assertEquals(SEARCH_TAB_CLASS, "L" + name.replace('.', '/') + ";")
    }

    @Test
    fun `every read of the Search tab flag answers through the extension on each declared build`() = bundles { bundle, version ->
        val builders = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.typeSection.none { it.toString() == SEARCH_TAB_CLASS }) return@forEach
            dex.classes.filter { it.methods.any(::isSearchTabBuilder) }.mapTo(builders) { ImmutableClassDef.of(it) }
        }
        assertEquals("${bundle.name}: tab list builders adding $SEARCH_TAB_CLASS", 1, builders.size)
        // The helpers the builder reads MobileConfig through, which the read check looks into.
        val helperTypes = builders.single().methods.flatMap { it.body() }.mapNotNull {
            ((it as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { call ->
                call.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "J") && call.returnType == "Z"
            }?.definingClass
        }.toSet()
        val helpers = FixtureDex.classes(bundle, helperTypes)
        val known = (builders + helpers.values).associateBy { it.type }
        val builder = builders.single().methods.single(::isSearchTabBuilder)
        val (flag, _) = searchTabGate(builder) { known[it] }
        assertEquals("${bundle.name}: the Search tab flag", FLAGS[version], flag)

        val readers = FixtureDex.methodsWhere(bundle, { true }) { loads(it, flag) > 0 }
        assertEquals("${bundle.name}: methods reading the flag, in the whole app", READERS, readers.size)
        val readerTypes = readers.map { it.definingClass }.toSet()
        val classes = known + FixtureDex.classes(bundle, readerTypes - known.keys)
        val context = PatchContexts.of(classes.values)
        val found = searchTabFlag()
        assertEquals("${bundle.name}: the patch's flag", flag, found.id)
        assertEquals(
            "${bundle.name}: the patch finds every reader",
            readers.map { "${it.definingClass}->${it.name}" }.sorted(),
            found.readers.map { "${it.definingClass}->${it.name}" }.sorted(),
        )

        hookSearchTabFlag(found)
        for (stock in readers) {
            val where = "${bundle.name}: ${stock.definingClass}->${stock.name}"
            val code = stock.body()
            val body = context.mutableClassDefBy(stock.definingClass).methods.single {
                it.name == stock.name && it.parameterTypes.map(CharSequence::toString) == stock.parameterTypes.map(CharSequence::toString)
            }.body()
            val results = code.indices.filter { at ->
                code[at].opcode in WIDE_CONSTS && (code[at] as WideLiteralInstruction).wideLiteral == flag
            }.map { load -> (load + 1..load + 3).first { code[it].opcode == Opcode.MOVE_RESULT } }
            assertEquals("$where: two instructions per read", code.size + 2 * results.size, body.size)
            var shift = 0
            for (at in code.indices) {
                assertEquals("$where: instruction $at", kind(code[at].opcode), kind(body[at + shift].opcode))
                if (at !in results) continue
                val register = (code[at] as OneRegisterInstruction).registerA
                val ask = body[at + shift + 1]
                assertEquals("$where: the hook after $at", SEARCH_TAB_FLAG_HOOK, (ask as ReferenceInstruction).reference.toString())
                ask as RegisterRangeInstruction
                assertEquals("$where: the hook's register after $at", listOf(register, 1), listOf(ask.startRegister, ask.registerCount))
                val answer = body[at + shift + 2]
                assertEquals("$where: the answer after $at", Opcode.MOVE_RESULT, answer.opcode)
                assertEquals("$where: the answer's register after $at", register, (answer as OneRegisterInstruction).registerA)
                shift += 2
            }
        }
    }
}
