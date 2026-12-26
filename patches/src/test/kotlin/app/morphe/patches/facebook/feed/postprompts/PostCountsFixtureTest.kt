/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide post prompts' Hide counts on posts hook (#180) on every Facebook build the bundle declares
 * (arm64 and armv7): the Share button plugin calls one static (Resources, Integer, int) -> String
 * builder, that builder answers "" for no count and looks the rest up as a plural, and the patch
 * puts the extension's question in front of it with the same "" as the early answer. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class PostCountsFixtureTest {
    /**
     * Builds whose Share plugin hands the count to a static (Resources, session, Integer) -> String relay
     * that calls the builder (590's `LX/01yN;->A04`, the builder `A06` with a trailing boolean).
     */
    private val relayBuilds = setOf("591.1.0.61.56")

    private fun Method.code() = implementation!!.instructions.toList()

    private fun Method.sameSignatureAs(other: MethodReference) =
        name == other.name && returnType == other.returnType &&
            parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    @Test
    fun `each declared build's count builder answers through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val plugin = FixtureDex.classes(bundle, setOf(REPOST_BUTTON_PLUGIN))[REPOST_BUTTON_PLUGIN]
                assertNotNull("$name: no $REPOST_BUTTON_PLUGIN", plugin)
                val lookup = { type: String -> FixtureDex.classes(bundle, setOf(type))[type] }
                val relays = countTextRelays(plugin!!, lookup)
                assertEquals("$name: whether the Share plugin hands the count to a relay first", version in relayBuilds, relays.isNotEmpty())
                val calls = countTextCalls(plugin, lookup)
                assertEquals("$name: count builder calls in the Share plugin or its relay", 1, calls.size)
                val call = calls.single()
                val owner = FixtureDex.classes(bundle, setOf(call.definingClass)).getValue(call.definingClass)
                val relayClasses = relays.map { it.definingClass }.distinct().filter { it != owner.type }
                    .map { FixtureDex.classes(bundle, setOf(it)).getValue(it) }
                val builder = owner.methods.single { it.sameSignatureAs(call) }
                assertTrue("$name: the builder isn't static with \"\" and a plural lookup", isCountTextBuilder(builder))

                // Positive control: Facebook's own early answer is const-string "" then return-object of
                // the same register, the answer the hook copies; and nothing branches to the first
                // instruction, so every call runs the hook.
                val original = builder.code()
                val empty = original.indexOfFirst {
                    it.opcode == Opcode.CONST_STRING && ((it as ReferenceInstruction).reference as StringReference).string == ""
                }
                assertTrue("$name: no const-string \"\"", empty >= 0)
                assertEquals("$name: \"\" isn't returned right away", Opcode.RETURN_OBJECT, original[empty + 1].opcode)
                assertEquals("$name: \"\" goes out in another register",
                    (original[empty] as OneRegisterInstruction).registerA, (original[empty + 1] as OneRegisterInstruction).registerA)
                // Negative control: the plugin or relay method that calls the builder is no builder itself.
                val callers = (plugin.methods + relays).filter { method ->
                    method.implementation?.instructions?.any {
                        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let { ref -> isCountTextShape(ref) } == true
                    } == true
                }
                assertTrue("$name: no plugin or relay method calls the builder", callers.isNotEmpty())
                assertFalse("$name: the builder check takes its caller", callers.any(::isCountTextBuilder))

                // The number Facebook writes for the plural, before it goes into the text, is handed
                // over with the count, so it can read short (#721).
                val number = countNumber(builder)
                assertNotNull("$name: the builder's number for its plural wasn't found", number)
                val plural = original.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == QUANTITY_STRING
                }
                assertEquals("$name: the count handed over is the plural's quantity",
                    original[plural].callRegisters()[2], number!!.count)
                assertEquals("$name: the number is put in the plural's array right there",
                    Opcode.FILLED_NEW_ARRAY, original[number.at].opcode)
                assertEquals("$name: the number comes straight from a static call", listOf(Opcode.MOVE_RESULT_OBJECT),
                    listOf(original[number.at - 1].opcode))

                val context = PatchContexts.of(listOf(plugin, owner) + relayClasses)
                hidePostCounts()
                val patchedMethod = context.mutableClassDefBy(owner.type).methods.single { it.sameSignatureAs(call) }
                val patched = patchedMethod.code()
                assertEquals("$name: seven instructions added", original.size + 7, patched.size)
                val asks = patched.indices.filter {
                    ((patched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == POST_COUNT_NUMBER
                }
                assertEquals("$name: number questions", 1, asks.size)
                val ask = asks.single()
                assertEquals("$name: the question sits between the number and the plural's array",
                    listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.FILLED_NEW_ARRAY),
                    patched.subList(ask - 1, ask + 3).map { it.opcode })
                assertEquals("$name: the count and the number go in", listOf(number.count, number.number),
                    (patched[ask] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) })
                assertEquals("$name: the answer takes the number's place", number.number,
                    (patched[ask + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's, past the early answer",
                    original.map { it.opcode }, (patched.subList(5, ask) + patched.subList(ask + 2, patched.size)).map { it.opcode })
                assertEquals("$name: the extension is asked first", HIDE_POST_COUNTS,
                    ((patched[0] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: shape of the early answer",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_STRING, Opcode.RETURN_OBJECT),
                    patched.take(5).map { it.opcode })
                assertEquals("$name: the early answer is the empty text", "",
                    ((patched[3] as ReferenceInstruction).reference as StringReference).string)
                assertEquals("$name: the hook works in v0", listOf(0, 0, 0, 0),
                    listOf(patched[1], patched[2], patched[3], patched[4]).map { (it as OneRegisterInstruction).registerA })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        // Redex names the builder's class separately per ABI, so every declared build has to resolve.
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the number hook`() {
        val type = POST_COUNT_NUMBER.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "postCountNumber" }
        assertNotNull("the extension has no PostPrompts.postCountNumber", hook)
        assertEquals("postCountNumber's shape", POST_COUNT_NUMBER,
            "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("postCountNumber isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
    }

    @Test
    fun `the extension has the hook`() {
        val type = HIDE_POST_COUNTS.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "hidePostCounts" }
        assertNotNull("the extension has no PostPrompts.hidePostCounts", hook)
        assertEquals("hidePostCounts' shape", HIDE_POST_COUNTS,
            "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("hidePostCounts isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
    }
}
