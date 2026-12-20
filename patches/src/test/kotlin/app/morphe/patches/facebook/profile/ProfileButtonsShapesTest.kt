/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * How the Bloks GraphQL attribute map builder is found and hooked (#564): a static method answering a
 * Map that holds both of the parser's strings, and a call to ProfileButtons.attributes at each of its
 * returns, on the return's own label so a branch to it goes through the call too. Each rule has a
 * control that must fail it.
 */
class ProfileButtonsShapesTest {
    private val parser = "Lcom/example/Parser;"

    private fun method(
        strings: List<String> = listOf(GQL_ATTRIBUTE_ERROR, GQL_PARSER),
        returnType: String = "Ljava/util/Map;",
        flags: Int = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        name: String = "build",
        definingClass: String = parser,
    ): Method = MutableMethod(
        ImmutableMethod(
            definingClass, name, listOf(ImmutableMethodParameter("Ljava/util/List;", null, null)), returnType, flags,
            null, null, ImmutableMethodImplementation(3, emptyList(), null, null),
        ),
    ).apply {
        addInstructionsWithLabels(
            0,
            """
                if-eqz p0, :empty
                ${strings.joinToString("\n") { "const-string v1, \"$it\"" }}
                const/4 v0, 0x0
                if-nez v0, :done
                :empty
                const/4 v0, 0x0
                :done
                return-object v0
            """.trimIndent(),
        )
    }

    private fun classOf(vararg methods: Method, type: String = parser): ClassDef = ImmutableClassDef(
        type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, emptyList(),
        methods.map { ImmutableMethod.of(it) },
    )

    @Test
    fun `the builder is static, answers a map and holds both strings`() {
        assertTrue(isAttributeMapBuilder(method()))
        assertFalse("an instance method", isAttributeMapBuilder(method(flags = AccessFlags.PUBLIC.value)))
        assertFalse("a list", isAttributeMapBuilder(method(returnType = "Ljava/util/List;")))
        assertFalse("only the error", isAttributeMapBuilder(method(strings = listOf(GQL_ATTRIBUTE_ERROR))))
        assertFalse("only the tag", isAttributeMapBuilder(method(strings = listOf(GQL_PARSER))))
    }

    @Test
    fun `exactly one builder is hooked`() {
        assertEquals("build", PatchContexts.of(listOf(classOf(method()))).run { attributeMapBuilder() }.name)
        for (classes in listOf(
            listOf(classOf(method(strings = listOf(GQL_ATTRIBUTE_ERROR)))),
            listOf(classOf(method()), classOf(method(), type = "Lcom/example/Other;")),
        )) {
            try {
                PatchContexts.of(classes).run { attributeMapBuilder() }
                fail("${classes.size} classes: picked a builder")
            } catch (expected: PatchException) {
                assertTrue(expected.message, expected.message!!.contains(GQL_ATTRIBUTE_ERROR))
            }
        }
    }

    @Test
    fun `the map goes to the extension on every path to the return`() {
        val method = method() as MutableMethod
        val before = method.implementation!!.instructions.toList()
        method.reportAttributes()
        val after = method.implementation!!.instructions.toList()
        assertEquals(before.size + 1, after.size)
        val hook = after.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC_RANGE }
        assertEquals(PROFILE_BUTTONS_ATTRIBUTES, (after[hook] as ReferenceInstruction).reference.toString())
        assertEquals(0, (after[hook] as RegisterRangeInstruction).startRegister)
        assertEquals(Opcode.RETURN_OBJECT, after[hook + 1].opcode)
        // The jump past the empty map lands on the call, never on the return itself.
        val targets = method.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
            .map { it.target.location.index }
        assertTrue(targets.contains(hook))
        assertFalse(targets.contains(hook + 1))
    }

    @Test
    fun `a builder that never returns a map is refused`() {
        val method = MutableMethod(
            ImmutableMethod(
                parser, "build", emptyList(), "Ljava/util/Map;", AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(1, emptyList(), null, null),
            ),
        ).apply { addInstructionsWithLabels(0, "const/4 v0, 0x0\nthrow v0") }
        try {
            method.reportAttributes()
            fail("a method with no return was hooked")
        } catch (expected: PatchException) {
            assertTrue(expected.message, expected.message!!.contains("never returns"))
        }
    }
}
