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
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Hide Message, Add friend and Follow at the top of profiles (#564) on every declared build and
 * ABI. The one method holding "Unsupported GQL attribute with type " builds the map from each
 * Bloks GraphQL attribute's name to its tree, and after the patch that map goes to
 * ProfileButtons.attributes right before it's returned, on every path to the return, with nothing
 * else in the method moved. A build missing the parser changes nothing. Reads the fixture bundles
 * from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ProfileButtonsFixtureTest {
    private val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()

    private fun Instruction.reference() = (this as ReferenceInstruction).reference.toString()

    private fun holders(bundle: File): List<ClassDef> =
        FixtureDex.classesHolding(bundle, GQL_ATTRIBUTE_ERROR).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
            .distinctBy { it.type }

    private fun BytecodePatchContext.patched(method: Method) = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }.implementation!!

    @Test
    fun `the extension's hook is the one the patch names`() {
        val buttons = ExtensionDex.classDef(PROFILE_BUTTONS)
        val hook = buttons.methods.single {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == PROFILE_BUTTONS_ATTRIBUTES
        }
        assertTrue("attributes isn't public static", AccessFlags.STATIC.isSet(hook.accessFlags) && AccessFlags.PUBLIC.isSet(hook.accessFlags))
    }

    @Test
    fun `each declared build's GraphQL attribute map goes through the extension before it's returned`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val context = PatchContexts.of(holders(bundle))
                val builder = context.attributeMapBuilder()
                // Positive controls: the builder is the parser's, static, answering the map, taking
                // the attribute list and the two functions that name an attribute and its type.
                assertTrue("$name: the builder isn't static", AccessFlags.STATIC.isSet(builder.accessFlags))
                assertEquals("$name: the builder doesn't answer a map", "Ljava/util/Map;", builder.returnType)
                assertTrue("$name: the builder takes no attribute list",
                    builder.parameterTypes.map { it.toString() }.contains("Ljava/util/List;"))
                val before = builder.implementation!!.instructions.toList()
                assertTrue("$name: the builder doesn't log as the GraphQL parser",
                    before.any { it.opcode == Opcode.CONST_STRING && it.reference() == GQL_PARSER })
                val returns = before.indices.filter { before[it].opcode == Opcode.RETURN_OBJECT }
                assertTrue("$name: the builder never returns", returns.isNotEmpty())
                context.hideProfileButtons()
                val implementation = context.patched(builder)
                val after = implementation.instructions.toList()
                assertEquals("$name: the hook isn't one call per return", before.size + returns.size, after.size)
                val hooks = after.indices.filter {
                    after[it].opcode == Opcode.INVOKE_STATIC_RANGE && after[it].reference() == PROFILE_BUTTONS_ATTRIBUTES
                }
                assertEquals("$name: a return goes without the hook", returns.size, hooks.size)
                for (hook in hooks) {
                    val call = after[hook] as RegisterRangeInstruction
                    val returned = after[hook + 1]
                    assertEquals("$name: the hook isn't right before a return", Opcode.RETURN_OBJECT, returned.opcode)
                    assertEquals("$name: the hook is handed another register",
                        (returned as OneRegisterInstruction).registerA, call.startRegister)
                    assertEquals(1, call.registerCount)
                }
                // Every branch that went to a return now goes through its hook first.
                val targets = after.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertTrue("$name: no branch reaches the return", targets.any { it in hooks })
                assertTrue("$name: a branch skips the hook", targets.none { after[it].opcode == Opcode.RETURN_OBJECT })
                // Nothing else moved.
                assertEquals("$name: Facebook's code changed",
                    before.map { it.opcode }, after.filterIndexed { index, _ -> index !in hooks }.map { it.opcode })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    @Test
    fun `a build missing the GraphQL attribute parser changes nothing`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val gone = holders(bundle).map { it.type }.toSet()
                val others = FixtureDex.classesHolding(bundle, GQL_PARSER).filterNot { it.type in gone }.distinctBy { it.type }
                val context = PatchContexts.of(others)
                try {
                    context.hideProfileButtons()
                    fail("$name: a build without the GraphQL attribute parser was patched")
                } catch (expected: PatchException) {
                    assertTrue("$name: ${expected.message}", expected.message!!.contains(GQL_ATTRIBUTE_ERROR))
                }
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }
}
