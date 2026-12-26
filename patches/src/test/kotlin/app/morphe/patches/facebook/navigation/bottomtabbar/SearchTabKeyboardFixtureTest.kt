/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search tab's keyboard and icon switches on each declared Facebook build (#721): the search
 * screen hands itself to the extension as the tab opens and as it leaves, the tab bar hands it every
 * tapped tab, SearchTab hands it the tab's intent before it returns, and TabTag's icon getter
 * returns what the extension answers for SearchTab's icon, cast back to Facebook's enum. The rest of
 * each method stays as Facebook wrote it.
 */
class SearchTabKeyboardFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun MethodReference.described() =
        "$definingClass->$name(${parameterTypes.joinToString("") { it.toString() }})$returnType"

    private fun Method.same(other: Method) =
        name == other.name && returnType == other.returnType &&
            parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    /** [method]'s register holding parameter [index], `this` being 0 for a method that has one. */
    private fun parameter(method: Method, index: Int): Int {
        val sizes = (if (AccessFlags.STATIC.isSet(method.accessFlags)) emptyList() else listOf(1)) +
            method.parameterTypes.map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
        return method.implementation!!.registerCount - sizes.sum() + sizes.take(index).sum()
    }

    /** Whether [instruction] calls [hook] with [register] as its one argument. */
    private fun calls(instruction: Instruction, hook: String, register: Int): Boolean {
        val called = instruction.called() ?: return false
        if (instruction.opcode != Opcode.INVOKE_STATIC_RANGE || called.described() != hook) return false
        val range = instruction as RegisterRangeInstruction
        return range.registerCount == 1 && range.startRegister == register
    }

    @Test
    fun `the switches' hooks go in on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val screens = FixtureDex.classesHolding(bundle, SEARCH_SCREEN_ANCHOR).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val bars = FixtureDex.classesHolding(bundle, TAB_CLICK_ANCHOR).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val kept = FixtureDex.classes(bundle, setOf(SEARCH_TAB_CLASS, TAB_TAG))
                assertEquals("$name: classes holding \"$SEARCH_SCREEN_ANCHOR\"", 1, screens.size)
                assertEquals("$name: $SEARCH_TAB_CLASS and $TAB_TAG", 2, kept.size)
                val stock: List<ClassDef> = (screens + bars + kept.values).distinctBy { it.type }
                val context = PatchContexts.of((stock + ExtensionDex.classDef(SEARCH_TAB_HOOKS)).distinctBy { it.type })
                val sites = searchTabKeyboardSites()
                // Positive control: the icon getter returns SearchTab's own field, and the screen's onTabEntered is empty.
                assertEquals("$name: onTabEntered", listOf(Opcode.RETURN_VOID), sites.entered.body().map { it.opcode })
                hookSearchTabKeyboard(sites)

                fun patched(method: Method) = context.mutableClassDefBy(method.definingClass).methods.single { it.same(method) }
                for ((site, hook) in listOf(sites.entered to SEARCH_TAB_ENTERED, sites.exited to SEARCH_TAB_EXITED)) {
                    val code = patched(site).body()
                    assertTrue("$name: ${site.definingClass}->${site.name} doesn't start with $hook",
                        calls(code[0], hook, parameter(site, 0)))
                    assertEquals("$name: the rest of ${site.name}", site.body().map { it.opcode }, code.drop(1).map { it.opcode })
                }
                val tap = patched(sites.tapped).body()
                assertTrue("$name: the tap handler doesn't hand its TabTag on first", calls(tap[0], SEARCH_TAB_TAPPED, parameter(sites.tapped, 1)))
                assertEquals(sites.tapped.body().map { it.opcode }, tap.drop(1).map { it.opcode })

                val intent = patched(sites.intent).body()
                assertTrue("$name: the tab's intent doesn't reach the extension before SearchTab returns",
                    calls(intent[sites.intentReturn], SEARCH_TAB_INTENT, parameter(sites.intent, 2)))
                assertEquals(Opcode.RETURN_VOID, intent[sites.intentReturn + 1].opcode)
                assertEquals(sites.intent.body().size + 1, intent.size)

                val icon = patched(sites.icon).body()
                val register = sites.iconRegister
                val after = icon.subList(sites.iconRead + 1, sites.iconRead + 4)
                assertTrue("$name: SearchTab's icon doesn't go through the extension", calls(after[0], SEARCH_TAB_ICON, register))
                assertEquals(Opcode.MOVE_RESULT_OBJECT, after[1].opcode)
                assertEquals(register, (after[1] as OneRegisterInstruction).registerA)
                assertEquals(Opcode.CHECK_CAST, after[2].opcode)
                assertEquals(register, (after[2] as OneRegisterInstruction).registerA)
                assertEquals(sites.iconType, ((after[2] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals(sites.icon.body().size + 3, icon.size)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The extension has each method a hook calls, public and static, so every call resolves at run time. */
    @Test
    fun `the extension answers every hook`() {
        val extension = ExtensionDex.classDef(SEARCH_TAB_HOOKS)
        for (hook in listOf(SEARCH_TAB_ENTERED, SEARCH_TAB_EXITED, SEARCH_TAB_TAPPED, SEARCH_TAB_INTENT, SEARCH_TAB_ICON)) {
            val method = extension.methods.singleOrNull {
                "${extension.type}->${it.name}(${it.parameterTypes.joinToString("") { p -> p.toString() }})${it.returnType}" == hook
            }
            assertNotNull("$SEARCH_TAB_HOOKS has no $hook", method)
            assertTrue(hook, AccessFlags.PUBLIC.isSet(method!!.accessFlags) && AccessFlags.STATIC.isSet(method.accessFlags))
        }
    }
}
