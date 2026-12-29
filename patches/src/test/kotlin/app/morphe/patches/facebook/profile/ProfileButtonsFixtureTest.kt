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
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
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
    private val versions = Fixtures.versions()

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
                val builder = attributeMapBuilder()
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
                hideProfileButtons()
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

    /** The view extensions key read by hand, 2026-12-29: 591 arm64 LX/01In;->A08 and 589 arm64 LX/01HJ;->A09. */
    private val knownExtensionsKey = mapOf(
        "facebook-591.1.0.61.56-arm64-v8a.apkm" to 0x85,
        "facebook-589.0.0.103.55-arm64-v8a.apkm" to 0x85,
    )

    @Test
    fun `each declared build's view extensions key reaches ProfileButtons, on each ABI`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val nodes = FixtureDex.classesHolding(bundle, VIEW_ATTRIBUTES_ERROR)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                assertEquals("$name: one class holds the drawable error", 1, nodes.size)
                val node = nodes.single()
                assertTrue("$name: ${node.type} isn't the Bloks node class", isBloksNode(node))
                // Positive control: the list read before the error goes through one of the child
                // getters the patch already hooks, on the node itself.
                val holder = node.methods.single { holdsString(it, VIEW_ATTRIBUTES_ERROR) }
                val getters = node.methods.filter(::isChildGetter).map { it.name }.toSet()
                val code = holder.implementation!!.instructions.toList()
                val error = code.indexOfFirst {
                    it.opcode == Opcode.CONST_STRING && it.reference() == VIEW_ATTRIBUTES_ERROR
                }
                assertTrue("$name: the error isn't loaded", error > 0)
                val reads = code.subList(0, error).filter {
                    it.opcode == Opcode.INVOKE_VIRTUAL && it.reference().startsWith("${node.type}->") &&
                        it.reference().substringAfter("->").substringBefore('(') in getters
                }
                assertEquals("$name: the view extensions aren't read through one hooked child getter", 1, reads.size)

                val context = PatchContexts.of(nodes + ExtensionDex.classDef(PROFILE_BUTTONS))
                val key = with(context) { fillViewExtensionsKey() }
                println("$name: ${holder.definingClass}->${holder.name} reads its view extensions under 0x${key.toString(16)}")
                assertTrue("$name: the key isn't an attribute key", key in 0..0xFFFF)
                knownExtensionsKey[name]?.let { assertEquals("$name: the key read by hand", it, key) }
                val stub = context.mutableClassDefBy(PROFILE_BUTTONS).methods.single { it.name == VIEW_EXTENSIONS_KEY }
                val answer = stub.implementation!!.instructions.toList()
                assertEquals("$name: ProfileButtons.$VIEW_EXTENSIONS_KEY answers the key",
                    key, (answer.first() as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: ProfileButtons.$VIEW_EXTENSIONS_KEY returns it", Opcode.RETURN, answer[1].opcode)
                checked += version
                abis += name.substringAfter("-$version-").removeSuffix(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `a build without the view attribute step keeps its search buttons and stops the patch only there`() {
        PatchContexts.of(listOf(ExtensionDex.classDef(PROFILE_BUTTONS)))
        try {
            fillViewExtensionsKey()
            fail("a build without the view attribute step got a view extensions key")
        } catch (expected: PatchException) {
            assertTrue(expected.message!!, expected.message!!.contains(VIEW_ATTRIBUTES_ERROR))
        }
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
                    hideProfileButtons()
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
