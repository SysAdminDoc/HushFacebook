/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Hide rows in your profile's three-dot menu on every declared build and ABI (#564). The overflow
 * section hands its rows to its data builder once flat and once per category; each of those calls
 * goes through a helper the patch adds to the section's class, which asks ProfileMenu for the rows
 * first, and nothing else in the method moves. ProfileMenu's typeOf stub is filled with the static
 * Facebook itself reads a row's type with, and the getters that unwrap a category's row. A build
 * missing the section changes nothing. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class ProfileMenuFixtureTest {
    private val versions = Fixtures.versions()

    private fun Instruction.reference() = (this as ReferenceInstruction).reference.toString()
    private fun Instruction.loads(string: String) =
        (opcode == Opcode.CONST_STRING || opcode == Opcode.CONST_STRING_JUMBO) &&
            ((this as ReferenceInstruction).reference as StringReference).string == string

    private fun holding(bundle: File, string: String): List<ClassDef> =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    /** The section's class and every class its code calls or names, which the route's checks read. */
    private fun slice(bundle: File): List<ClassDef> {
        val holders = holding(bundle, PROFILE_MENU_SPEC)
        val types = holders.flatMap { it.methods }.flatMap { it.implementation?.instructions ?: emptyList() }
            .flatMap { instruction ->
                when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                    is MethodReference -> listOf(reference.definingClass, reference.returnType) + reference.parameterTypes.map { it.toString() }
                    is TypeReference -> listOf(reference.type)
                    else -> emptyList()
                }
            }.filter { it.startsWith("L") }.toSet()
        // The section's own code names its own class, so keep one copy of each.
        return (holders + FixtureDex.classes(bundle, types).values).distinctBy { it.type }
    }

    private fun contextOf(classes: List<ClassDef>) =
        PatchContexts.of(classes.distinctBy { it.type } + ImmutableClassDef.of(ExtensionDex.classDef(PROFILE_MENU)))

    private fun BytecodePatchContext.patched(method: Method) = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }.implementation!!.instructions.toList()

    private fun BytecodePatchContext.stub() =
        mutableClassDefBy(PROFILE_MENU).methods.single { it.name == PROFILE_MENU_TYPE_OF }.implementation!!.instructions.toList()

    private fun stockStub() =
        ExtensionDex.classDef(PROFILE_MENU).methods.single { it.name == PROFILE_MENU_TYPE_OF }.implementation!!.instructions.toList()

    @Test
    fun `the extension's hook and stub are the ones the patch names`() {
        val menu = ExtensionDex.classDef(PROFILE_MENU)
        val rows = menu.methods.single { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == PROFILE_MENU_ROWS }
        assertTrue("rows isn't public static", AccessFlags.STATIC.isSet(rows.accessFlags) && AccessFlags.PUBLIC.isSet(rows.accessFlags))
        val stub = menu.methods.single { it.name == PROFILE_MENU_TYPE_OF }
        assertTrue("$PROFILE_MENU_TYPE_OF isn't public static", AccessFlags.STATIC.isSet(stub.accessFlags) && AccessFlags.PUBLIC.isSet(stub.accessFlags))
        assertEquals(listOf("Ljava/lang/Object;"), stub.parameterTypes.map { it.toString() })
        assertEquals("Ljava/lang/String;", stub.returnType)
    }

    @Test
    fun `each declared build's profile menu rows go through the extension first`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = slice(bundle)
                val context = contextOf(classes)
                val route = profileMenuRoute()
                val method = route.method
                val before = method.implementation!!.instructions.toList()

                // Positive controls: the section names its flat list and its category lists, reads
                // each row's type with the reader right before it looks for Copy link, and hands
                // the flat list to the setter right after naming it.
                assertTrue("$name: the section doesn't hold \"$PROFILE_MENU_SPEC\"",
                    classes.single { it.type == method.definingClass }.methods.any { m ->
                        m.implementation?.instructions?.any { it.loads(PROFILE_MENU_SPEC) } == true
                    })
                assertTrue("$name: no flat list", before.any { it.loads(PROFILE_MENU_SECTION) })
                assertTrue("$name: no category lists", before.any { it.loads("category_actions_") })
                // 591 names Copy link in the menu's taps as well, where no row is read.
                val copies = before.indices.filter { before[it].loads("COPY_PROFILE_LINK") }
                assertEquals("$name: the reader isn't what Facebook reads a row's type with before Copy link", 1, copies.count { copy ->
                    (maxOf(0, copy - 5) until copy).any { before[it].opcode == Opcode.INVOKE_STATIC && before[it].reference() == route.reader.toString() }
                })
                assertEquals("$name: the reader doesn't take a row", 1, route.reader.parameterTypes.size)
                assertEquals("$name: the reader doesn't answer a string", "Ljava/lang/String;", route.reader.returnType)
                assertEquals("$name: the setter doesn't take a list", listOf("Ljava/util/List;"), route.setter.parameterTypes.map { it.toString() })
                val flat = before.indexOfFirst { it.loads(PROFILE_MENU_SECTION) }
                val firstAfter = (flat until before.size).first { before[it].opcode == Opcode.INVOKE_VIRTUAL && before[it].reference() == route.setter.toString() }
                assertTrue("$name: the flat list's own setter isn't hooked", firstAfter in route.calls)
                assertTrue("$name: no category list is hooked", route.calls.any { it < flat })
                assertEquals("$name: a call to the setter is left out", before.indices.filter {
                    (before[it].opcode == Opcode.INVOKE_VIRTUAL || before[it].opcode == Opcode.INVOKE_VIRTUAL_RANGE) &&
                        before[it].reference() == route.setter.toString()
                }, route.calls)
                assertTrue("$name: no getter unwraps a category's row", route.unwrappers.isNotEmpty())
                route.unwrappers.forEach {
                    assertEquals("$name: $it doesn't answer a row", route.reader.parameterTypes[0].toString(), it.returnType)
                    assertTrue("$name: $it takes something", it.parameterTypes.isEmpty())
                }

                hideProfileMenuRows()

                val after = context.patched(method)
                assertEquals("$name: Facebook's code grew or shrank", before.size, after.size)
                val helper = "${method.definingClass}->$PROFILE_MENU_HELPER(${route.setter.definingClass}Ljava/util/List;)V"
                before.indices.forEach { index ->
                    if (index in route.calls) {
                        assertEquals("$name: call $index isn't the helper", Opcode.INVOKE_STATIC, after[index].opcode)
                        assertEquals("$name: call $index goes elsewhere", helper, after[index].reference())
                        val was = before[index] as FiveRegisterInstruction
                        val now = after[index] as FiveRegisterInstruction
                        assertEquals("$name: call $index hands over other registers",
                            listOf(was.registerC, was.registerD), listOf(now.registerC, now.registerD))
                        assertEquals(2, now.registerCount)
                    } else {
                        assertEquals("$name: instruction $index changed", before[index].opcode, after[index].opcode)
                    }
                }
                val added = context.mutableClassDefBy(method.definingClass).methods.single { it.name == PROFILE_MENU_HELPER }
                assertTrue("$name: the helper isn't static", AccessFlags.STATIC.isSet(added.accessFlags))
                val body = added.implementation!!.instructions.toList()
                assertEquals("$name: the helper does something else",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.RETURN_VOID), body.map { it.opcode })
                assertEquals(PROFILE_MENU_ROWS, body[0].reference())
                assertEquals(route.setter.toString(), body[2].reference())

                // The stub: a row reads straight, a category's item through its getter, anything else is null.
                val stub = context.stub()
                val row = route.reader.parameterTypes[0].toString()
                assertEquals("$name: the stub doesn't check what it's handed", Opcode.INSTANCE_OF, stub[0].opcode)
                assertEquals("$name: the stub checks for another type", row, stub[0].reference())
                assertEquals("$name: the stub reads the type elsewhere", listOf(route.reader.toString()),
                    stub.filter { it.opcode == Opcode.INVOKE_STATIC }.map { it.reference() })
                assertEquals("$name: the stub unwraps through other getters", route.unwrappers.map { it.toString() },
                    stub.filter { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_VIRTUAL }.map { it.reference() })
                assertEquals("$name: an item's type isn't checked before its getter", 1 + route.unwrappers.size,
                    stub.count { it.opcode == Opcode.INSTANCE_OF })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    @Test
    fun `a build missing the profile menu section changes nothing`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val gone = holding(bundle, PROFILE_MENU_SPEC).map { it.type }.toSet()
                val context = contextOf(slice(bundle).filterNot { it.type in gone })
                try {
                    hideProfileMenuRows()
                    fail("$name: a build without the profile menu section was patched")
                } catch (expected: PatchException) {
                    assertTrue("$name: ${expected.message}", expected.message!!.contains(PROFILE_MENU_SPEC))
                }
                assertEquals("$name: the stub changed anyway", stockStub().map { it.opcode }, context.stub().map { it.opcode })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }
}
