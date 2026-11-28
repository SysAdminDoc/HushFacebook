/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.profile

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Search inside profiles (#622) on every Facebook build the bundle declares, both ABIs of each.
 *
 * The profile screen answers the search button's question, which query to open, with Facebook's
 * empty query, so global search opens. Patched, it asks the extension first and opens what that
 * answers, and falls through to Facebook's own answer on null. The two readers the extension uses,
 * the profile's details and its name, are filled with the screen's fields. The scoped query the
 * extension builds by reflection still has the shapes Facebook's own profile search uses.
 */
class ProfileSearchFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The classes the patch checks the shapes of, with the scope enum the query takes. */
    private fun shapes(bundle: File): List<ClassDef> {
        val named = FixtureDex.classes(bundle, setOf(QUERY_TYPE, PROFILE_MODIFIER_TYPE, TAB_MODIFIER_TYPE,
            RELATIONSHIP_TYPE, IMMUTABLE_MAP_TYPE))
        assertEquals("${bundle.name}: the kept search classes", 5, named.size)
        val query = named.getValue(QUERY_TYPE)
        val constructor = query.methods.singleOrNull(::isScopedQueryConstructor)
        assertTrue("${bundle.name}: GraphSearchQuery has one seven-argument constructor", constructor != null)
        val scope = FixtureDex.classes(bundle, setOf(constructor!!.parameterTypes[1].toString())).values.single()
        assertTrue("${bundle.name}: ${scope.type} is the scope enum with USER", isScopeEnum(scope))
        return named.values.toList() + scope
    }

    private fun screen(bundle: File) {
        val fragment = FixtureDex.classes(bundle, setOf(PROFILE_SCREEN_TYPE)).values.single()
        val provider = fragment.methods.singleOrNull(::isQueryProvider)
        assertTrue("${bundle.name}: the profile screen answers getGraphSearchQuery()", provider != null)
        val stock = provider!!.implementation!!.instructions.toList()
        assertEquals("${bundle.name}: Facebook answers its empty query", listOf(Opcode.SGET_OBJECT, Opcode.RETURN_OBJECT),
            stock.map { it.opcode })
        assertEquals("${bundle.name}: read from GraphSearchQuery itself", QUERY_TYPE,
            ((stock[0] as ReferenceInstruction).reference as FieldReference).definingClass)

        val name = nameFields(fragment)
        assertEquals("${bundle.name}: one field keeps the profile's name", 1, name.size)
        assertEquals("${bundle.name}: the name is a String", STRING, name.single().type)
        val details = detailsFields(fragment)
        assertEquals("${bundle.name}: one field keeps the profile's details", 1, details.size)

        val context = PatchContexts.of((listOf(fragment) + shapes(bundle) + listOf(
            ExtensionDex.classDef(PROFILE_SEARCH_CLASS),
            ExtensionDex.classDef(SETTINGS_STATUS),
        )).distinctBy { it.type })
        profileSearchPatch.execute(context)

        val patched = context.mutableClassDefBy(PROFILE_SCREEN_TYPE).methods.single(::isQueryProvider)
        val code = patched.implementation!!.instructions.toList()
        val self = patched.implementation!!.registerCount - 1
        val where = "${bundle.name}: ProfileFragment.getGraphSearchQuery()"
        assertEquals("$where gains five instructions", stock.size + 5, code.size)
        assertEquals("$where asks the extension first", QUERY, (code[0] as ReferenceInstruction).reference.toString())
        assertEquals("$where: about this screen", self, (code[0] as RegisterRangeInstruction).startRegister)
        assertEquals("$where: with one register", 1, (code[0] as RegisterRangeInstruction).registerCount)
        assertEquals("$where takes the answer", Opcode.MOVE_RESULT_OBJECT, code[1].opcode)
        val answer = (code[1] as OneRegisterInstruction).registerA
        assertEquals("$where: null goes to Facebook's own answer", Opcode.IF_EQZ, code[2].opcode)
        assertEquals("$where: tests the answer", answer, (code[2] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's answer starts after the hook", 5, (code[2] as BuilderOffsetInstruction).target.location.index)
        assertEquals("$where casts the answer", Opcode.CHECK_CAST, code[3].opcode)
        assertEquals("$where: to a query", QUERY_TYPE, ((code[3] as ReferenceInstruction).reference as TypeReference).type)
        assertEquals("$where returns it", Opcode.RETURN_OBJECT, code[4].opcode)
        assertEquals("$where: the answer", answer, (code[4] as OneRegisterInstruction).registerA)
        assertEquals("$where: the rest is Facebook's", stock.map { it.opcode }, code.drop(5).map { it.opcode })

        val extension = context.mutableClassDefBy(PROFILE_SEARCH_CLASS)
        for ((reader, field) in listOf(DETAILS_READER to details.single(), NAME_READER to name.single())) {
            val body = extension.methods.single { it.name == reader }.implementation!!.instructions.toList()
            val at = "${bundle.name}: ProfileSearch.$reader"
            assertEquals("$at reads the screen's field", listOf(Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT),
                body.take(3).map { it.opcode })
            assertEquals("$at: cast to the screen", PROFILE_SCREEN_TYPE,
                ((body[0] as ReferenceInstruction).reference as TypeReference).type)
            assertEquals("$at: the field", field.toString(), ((body[1] as ReferenceInstruction).reference as FieldReference).toString())
            assertEquals("$at: from its parameter", (body[0] as OneRegisterInstruction).registerA,
                (body[1] as TwoRegisterInstruction).registerB)
        }
    }

    @Test
    fun `the extension has the hook and both readers`() {
        val extension = ExtensionDex.classDef(PROFILE_SEARCH_CLASS)
        val hook = extension.methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == QUERY
        }
        assertTrue("the extension has no $QUERY", hook != null && AccessFlags.STATIC.isSet(hook.accessFlags))
        for (reader in listOf(DETAILS_READER, NAME_READER)) {
            assertTrue("the extension has no static $reader(Object)", extension.methods.any { isReader(it, reader) })
        }
    }

    @Test
    fun `each declared build asks the extension which search a profile opens`() = bundles(::screen)
}
