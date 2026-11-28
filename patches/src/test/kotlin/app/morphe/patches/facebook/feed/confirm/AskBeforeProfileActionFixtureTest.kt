/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.confirm

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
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
 * Ask before adding or following from a profile on every declared build and ABI (#564). The one
 * static handler every button at the top of a profile or Page runs starts by handing the extension
 * its descriptor and arguments, and returns right away when the extension holds the tap; otherwise
 * it jumps to Facebook's own first instruction, unmoved. AskBeforeLike's friendship stub is filled
 * with the getters the handler's own FRIEND arm reads the friendship status through, ending in the
 * enum that names CAN_REQUEST. A build missing the handler changes nothing. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class AskBeforeProfileActionFixtureTest {
    private val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()

    private fun Method.stock() = implementation!!.instructions.toList()

    /** [this] without the nop the dex writer puts before a payload to align it. */
    private fun List<Instruction>.unpadded() =
        filterIndexed { i, it -> it.opcode != Opcode.NOP || getOrNull(i + 1)?.opcode?.format?.isPayloadFormat != true }

    /** An opcode with a goto widened by the insert read as the plain goto it was. */
    private fun Instruction.kind() = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode
    private fun Instruction.reference() = (this as ReferenceInstruction).reference.toString()
    private fun Instruction.loads(string: String) =
        (opcode == Opcode.CONST_STRING || opcode == Opcode.CONST_STRING_JUMBO) &&
            ((this as ReferenceInstruction).reference as StringReference).string == string
    private fun Instruction.target() = (this as BuilderOffsetInstruction).target.location.index

    private fun holding(bundle: File, string: String): List<ClassDef> =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    /** The handler's holder and every class its code calls or names, which the route's checks read. */
    private fun slice(bundle: File): List<ClassDef> {
        val holders = holding(bundle, PROFILE_ACTION_LOG)
        val types = holders.flatMap { it.methods }.flatMap { it.implementation?.instructions ?: emptyList() }
            .flatMap { instruction ->
                when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                    is MethodReference -> listOf(reference.definingClass, reference.returnType)
                    is TypeReference -> listOf(reference.type)
                    else -> emptyList()
                }
            }.filter { it.startsWith("L") }.toSet()
        return holders + FixtureDex.classes(bundle, types).values
    }

    private fun contextOf(classes: List<ClassDef>) = PatchContexts.of(
        classes.distinctBy { it.type } + ImmutableClassDef.of(ExtensionDex.classDef(ASK_BEFORE_LIKE)) +
            ExtensionDex.classDef(SETTINGS_STATUS),
    )

    private fun BytecodePatchContext.patched(method: Method) = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }.implementation!!.instructions.toList()

    private fun BytecodePatchContext.stub() =
        mutableClassDefBy(ASK_BEFORE_LIKE).methods.single { it.name == FRIENDSHIP_OF }.implementation!!.instructions.toList()

    private fun stockStub() = ExtensionDex.classDef(ASK_BEFORE_LIKE).methods.single { it.name == FRIENDSHIP_OF }.stock()

    @Test
    fun `the extension's kind and stub are the ones the patch names`() {
        assertEquals(PROFILE_ACTION, ExtensionDex.intConstant(ASK_BEFORE_LIKE, "PROFILE_ACTION"))
        val stub = ExtensionDex.classDef(ASK_BEFORE_LIKE).methods.single { it.name == FRIENDSHIP_OF }
        assertTrue("$FRIENDSHIP_OF isn't static", AccessFlags.STATIC.isSet(stub.accessFlags))
        assertTrue("$FRIENDSHIP_OF isn't public", AccessFlags.PUBLIC.isSet(stub.accessFlags))
        assertEquals(listOf("Ljava/lang/Object;"), stub.parameterTypes.map { it.toString() })
        assertEquals("Ljava/lang/String;", stub.returnType)
    }

    @Test
    fun `each declared build's profile header asks the extension first and reads the friendship status`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = slice(bundle)
                val context = contextOf(classes)
                val handler = context.profileActionHandler()
                assertEquals("$name: the wrong kind", PROFILE_ACTION, handler.kind)
                val method = handler.method
                val before = method.stock()

                // Positive controls: the handler logs a missing action type, is static and void,
                // takes the tapped view first, and its first string is the type it switches on:
                // every arm compares it with one of the types it handles, FRIEND,
                // FOLLOWING_STATUS, LIKE and MESSAGE among them.
                assertTrue("$name: the handler doesn't log \"$PROFILE_ACTION_LOG\"", before.any { it.loads(PROFILE_ACTION_LOG) })
                assertTrue("$name: the handler isn't static", AccessFlags.STATIC.isSet(method.accessFlags))
                assertEquals("$name: the handler isn't void", "V", method.returnType)
                assertEquals("$name: the handler doesn't take the view first", "Landroid/view/View;", method.parameterTypes[0].toString())
                listOf("FRIEND", "FOLLOWING_STATUS", "LIKE", "MESSAGE").forEach { type ->
                    assertTrue("$name: the handler has no $type arm", before.any { it.loads(type) })
                }
                assertTrue("$name: the handler doesn't switch on a hash",
                    before.any { it.opcode == Opcode.SPARSE_SWITCH })

                val route = context.friendshipRoute(method)
                assertTrue("$name: the route starts from ${route.action}, which the handler doesn't take",
                    method.parameterTypes.any { it.toString() == route.action })
                assertEquals("$name: the route doesn't start from the action", route.action, route.getters.first().definingClass)
                route.getters.zipWithNext().forEach { (from, to) ->
                    assertEquals("$name: ${from.name} doesn't lead to ${to.name}", from.returnType, to.definingClass)
                }
                assertEquals("$name: the route ends somewhere other than the status", route.status, route.getters.last().returnType)
                val status = classes.single { it.type == route.status }
                assertEquals("$name: the status isn't an enum", "Ljava/lang/Enum;", status.superclass)
                val names = status.methods.flatMap { it.implementation?.instructions ?: emptyList() }
                    .filter { it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO }
                    .map { ((it as ReferenceInstruction).reference as StringReference).string }
                listOf("ARE_FRIENDS", "CAN_REQUEST", "INCOMING_REQUEST", "OUTGOING_REQUEST").forEach {
                    assertTrue("$name: ${route.status} doesn't name $it", it in names)
                }
                // The FRIEND arm reads the status through the same getters right before its ordinal.
                val friend = before.indexOfFirst { it.loads("FRIEND") }
                val ordinal = (friend until before.size).first {
                    before[it].opcode == Opcode.INVOKE_VIRTUAL && before[it].reference() == "Ljava/lang/Enum;->ordinal()I"
                }
                val read = before.subList(friend, ordinal).filterIsInstance<ReferenceInstruction>()
                    .map { it.reference }.filterIsInstance<MethodReference>().map { it.toString() }
                route.getters.forEach { assertTrue("$name: the FRIEND arm doesn't call $it", it.toString() in read) }

                context.askBeforeProfileAction()

                val old = before.unpadded()
                val after = context.patched(method).unpadded()
                val grown = after.size - old.size
                assertTrue("$name: no hook went in", grown > 0)
                assertEquals("$name: Facebook's own code moved or changed", old.map { it.kind() }, after.drop(grown).map { it.kind() })
                val hook = after.take(grown)
                val call = hook.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC && it.reference() == HOLD }
                assertTrue("$name: the hook doesn't call hold", call > 0)
                assertEquals("$name: the array isn't sized for the instance and every argument",
                    method.parameterTypes.size + 1, (hook[0] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: not every argument goes into the array", method.parameterTypes.size,
                    hook.subList(0, call).count { it.opcode == Opcode.APUT_OBJECT })
                assertEquals("$name: the wrong kind", PROFILE_ACTION, (hook[call - 2] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the wrong descriptor", descriptorOf(method),
                    ((hook[call - 1] as ReferenceInstruction).reference as StringReference).string)
                val args = hook[call] as FiveRegisterInstruction
                assertEquals("$name: hold gets the wrong registers", listOf(0, 1, 2), listOf(args.registerC, args.registerD, args.registerE))
                assertEquals("$name: the answer isn't tested",
                    listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ), hook.subList(call + 1, call + 3).map { it.opcode })
                assertEquals("$name: a no doesn't go to Facebook's code", grown, hook[call + 2].target())
                assertEquals("$name: a held tap doesn't return", listOf(Opcode.RETURN_VOID), hook.drop(call + 3).map { it.opcode })

                // The stub: anything else answers null, the action walks the getters, null-checked,
                // and the status answers its name.
                val stub = context.stub()
                assertEquals("$name: the stub doesn't check what it's handed", Opcode.INSTANCE_OF, stub[0].opcode)
                assertEquals("$name: the stub checks for another type", route.action, stub[0].reference())
                val walked = stub.filter { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_VIRTUAL }
                    .map { it.reference() }
                assertEquals("$name: the stub walks other getters",
                    route.getters.map { it.toString() } + "Ljava/lang/Enum;->name()Ljava/lang/String;", walked)
                assertEquals("$name: a getter's answer goes unchecked", route.getters.size + 1, stub.count { it.opcode == Opcode.IF_EQZ })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    @Test
    fun `a build missing the profile header's handler changes nothing`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val gone = holding(bundle, PROFILE_ACTION_LOG).map { it.type }.toSet()
                val context = contextOf(slice(bundle).filterNot { it.type in gone })
                try {
                    context.askBeforeProfileAction()
                    fail("$name: a build without the profile header's handler was patched")
                } catch (expected: PatchException) {
                    assertTrue("$name: ${expected.message}", expected.message!!.contains(PROFILE_ACTION_LOG))
                }
                assertEquals("$name: the stub changed anyway", stockStub().map { it.opcode }, context.stub().map { it.opcode })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }
}
