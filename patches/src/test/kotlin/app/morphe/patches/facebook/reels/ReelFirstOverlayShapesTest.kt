/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The first reel's held back overlay (#525) without a Facebook build: which factory counts as the one
 * making the plugin that waits for the reel to end, what the hook leaves in it, and what is refused
 * with nothing written.
 */
class ReelFirstOverlayShapesTest {
    private val plugin = "Lfixture/CompletionPlugin;"

    private fun literal(register: Int, value: Int) = ImmutableInstruction11n(Opcode.CONST_4, register, value)

    private fun back(register: Int) = ImmutableInstruction11x(Opcode.RETURN_OBJECT, register)

    private fun make(register: Int, type: String = plugin) =
        ImmutableInstruction21c(Opcode.NEW_INSTANCE, register, ImmutableTypeReference(type))

    private fun construct(register: Int, type: String = plugin) = ImmutableInstruction35c(
        Opcode.INVOKE_DIRECT, 1, register, 0, 0, 0, 0, ImmutableMethodReference(type, "<init>", emptyList(), "V"),
    )

    /** Facebook's factory: null unless the position (v3) is the first, else a new plugin in v0. */
    private val usual: List<Instruction> = listOf(
        literal(1, 0),
        // Two code units for the if-eqz and one for the return it skips.
        ImmutableInstruction21t(Opcode.IF_EQZ, 3, 3),
        back(1),
        make(0),
        construct(0),
        back(0),
    )

    private fun factory(
        code: List<Instruction> = usual,
        static: Boolean = true,
        returns: String = plugin,
        owner: String = plugin,
        name: String = "make",
    ): Method = ImmutableMethod(
        owner, name, listOf(ImmutableMethodParameter("I", null, null)), returns,
        AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0), null, null,
        ImmutableMethodImplementation(4, code, null, null),
    )

    /** A plugin class naming itself [called], with [factories]. */
    private fun pluginClass(
        vararg factories: Method,
        type: String = plugin,
        called: String = COMPLETION_PLUGIN,
    ): ClassDef = ImmutableClassDef(
        type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null,
        factories.toList() + ImmutableMethod(
            type, "describe", emptyList(), "Ljava/lang/String;", AccessFlags.PUBLIC.value, null, null,
            ImmutableMethodImplementation(
                2, listOf(ImmutableInstruction21c(Opcode.CONST_STRING, 0, ImmutableStringReference(called)), back(0)), null, null,
            ),
        ),
    )

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.hooks() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.let {
        "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == FIRST_REEL_OVERLAY
    } == true

    @Test
    fun `the factory's one new plugin, returned right after its constructor, is the place`() {
        assertEquals(5, completionPluginReturn(factory()))
    }

    @Test
    fun `the hook swaps the plugin for the extension's answer and leaves the null answers alone`() {
        val context = PatchContexts.of(listOf(pluginClass(factory()), pluginClass(type = "Lfixture/Usual;", called = "UnifiedPlayerPluginDescriptor")))
        showFirstReelOverlay()
        val body = context.mutableClassDefBy(plugin).methods.single { it.name == "make" }.body()
        assertEquals(
            listOf(
                Opcode.CONST_4, Opcode.IF_EQZ, Opcode.RETURN_OBJECT, Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT,
                Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST, Opcode.RETURN_OBJECT,
            ),
            body.map { it.opcode },
        )
        assertTrue(body[5].hooks())
        assertEquals(listOf(0, 0, 0), body.subList(6, 9).map { (it as OneRegisterInstruction).registerA })
    }

    @Test
    fun `a factory whose caller isn't shown to take null is refused`() {
        // No other return at all.
        assertNull(completionPluginReturn(factory(listOf(make(0), construct(0), back(0)))))
        // The other return hands back something a call made.
        val other = ImmutableMethodReference("Lfixture/Cache;", "last", emptyList(), plugin)
        assertNull(completionPluginReturn(factory(listOf(
            ImmutableInstruction35c(Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0, other),
            ImmutableInstruction11x(Opcode.MOVE_RESULT_OBJECT, 1),
        ) + usual.drop(1))))
    }

    @Test
    fun `a return that can hold anything but the new plugin is refused`() {
        // v0 is null on the way past the constructor, so one return answers both.
        assertNull(completionPluginReturn(factory(listOf(
            literal(0, 0),
            // Past the new-instance (two units) and the constructor call (three).
            ImmutableInstruction21t(Opcode.IF_EQZ, 3, 7),
            make(0),
            construct(0),
            back(0),
        ))))
        // Two plugins made.
        assertNull(completionPluginReturn(factory(usual + make(0) + construct(0) + back(0))))
        // Something between the constructor and the return.
        assertNull(completionPluginReturn(factory(usual.dropLast(1) + ImmutableInstruction10x(Opcode.NOP) + back(0))))
        // Another class's object is the one made.
        assertNull(completionPluginReturn(factory(usual.take(3) + make(0, "Lfixture/Other;") + construct(0, "Lfixture/Other;") + back(0))))
    }

    @Test
    fun `a method that isn't a static factory of its own class is refused`() {
        assertNull(completionPluginReturn(factory(static = false)))
        assertNull(completionPluginReturn(factory(returns = "Ljava/lang/Object;")))
        assertNull(completionPluginReturn(factory(owner = "Lfixture/Elsewhere;")))
    }

    @Test
    fun `an unknown layout throws and writes nothing`() {
        val second = "Lfixture/SecondPlugin;"
        val layouts = listOf(
            // No plugin by that name, or two.
            listOf(pluginClass(factory(), called = "UnifiedPlayerPluginDescriptor")),
            listOf(pluginClass(factory()), pluginClass(type = second)),
            // The plugin has no factory, or two.
            listOf(pluginClass()),
            listOf(pluginClass(factory(), factory(name = "makeAgain"))),
        )
        for (classes in layouts) {
            val context = PatchContexts.of(classes)
            assertThrows(PatchException::class.java) { showFirstReelOverlay() }
            val hooks = classes.flatMap { context.mutableClassDefBy(it.type).methods }.flatMap { it.body() }.count { it.hooks() }
            assertEquals("a refused layout was written to", 0, hooks)
        }
    }
}
