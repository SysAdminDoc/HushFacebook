/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val CONTEXT_TYPE = "Landroid/content/Context;"
private const val VIEW = "Lfixture/ViewResolver;"
private const val THEME = "Lfixture/ThemeResolver;"
private const val TOKEN = "Lfixture/Token;"
private const val LAMBDA = "Lfixture/TracedColour;"

/**
 * How route one finds the FDS theme resolver without a Facebook build: through FdsColorScheme's
 * wrapper to the view resolver, and from there to the one method it asks for an int. Every shape
 * that would leave the hook on the wrong method stops the patch instead.
 */
class ThemeResolverTest {
    @Before
    @After
    fun forgetMatches() = FdsSchemeResolveFingerprint.clearMatch()

    private fun method(
        owner: String,
        name: String,
        parameters: List<String>,
        registers: Int,
        smali: String,
        static: Boolean = true,
        returnType: String = "I",
    ): Method = MutableMethod(
        ImmutableMethod(
            owner, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType,
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0),
            null, null, ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructionsWithLabels(0, smali) }.let(ImmutableMethod::of)

    private fun classDef(type: String, methods: List<Method>, fields: List<ImmutableField> = emptyList()): ClassDef =
        ImmutableClassDef(type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, fields, methods)

    /** FdsColorScheme's wrapper: reads its context and asks the view resolver for the token's colour. */
    private val scheme = classDef(
        FDS_COLOR_SCHEME,
        listOf(
            method(
                FDS_COLOR_SCHEME, "A00", listOf("Lfixture/Key;"), 4,
                """
                    iget-object v1, p0, $FDS_COLOR_SCHEME->A00:$CONTEXT_TYPE
                    invoke-static { p1 }, Lfixture/Keys;->token(Lfixture/Key;)$TOKEN
                    move-result-object v0
                    invoke-static { v1, v0 }, $VIEW->A01($CONTEXT_TYPE$TOKEN)I
                    move-result v0
                    return v0
                """,
                static = false,
            ),
        ),
        listOf(ImmutableField(FDS_COLOR_SCHEME, "A00", CONTEXT_TYPE, AccessFlags.PUBLIC.value, null, null, null)),
    )

    /** The view resolver: throws on a missing token, otherwise returns what [asks] answers. */
    private fun viewResolver(asks: String) = classDef(
        VIEW,
        listOf(
            method(
                VIEW, "A01", listOf(CONTEXT_TYPE, TOKEN), 4,
                """
                    sget-object v0, $THEME->INSTANCE:$THEME
                    if-eqz p1, :missing
                    $asks
                    move-result v0
                    return v0
                    :missing
                    new-instance v0, Ljava/lang/IllegalStateException;
                    invoke-direct { v0 }, Ljava/lang/IllegalStateException;-><init>()V
                    throw v0
                """,
            ),
        ),
    )

    private val themeResolver = classDef(
        THEME,
        listOf(
            method(THEME, "A00", listOf(CONTEXT_TYPE, TOKEN), 4, "const/4 v0, 0x0\nreturn v0", static = false),
            method(THEME, "A00", listOf(CONTEXT_TYPE, "Lfixture/Other;"), 4, "const/4 v0, 0x0\nreturn v0", static = false),
        ),
    )

    private fun found(vararg classes: ClassDef): String = with(PatchContexts.of(classes.toList())) {
        fdsThemeResolver().let { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
    }

    @Test
    fun `route one's view code hook goes on the resolver the view resolver asks`() {
        val asks = "invoke-virtual { v0, p0, p1 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I"
        assertEquals("$THEME->A00($CONTEXT_TYPE$TOKEN)I", found(scheme, viewResolver(asks), themeResolver))
    }

    /** Negative control: a view resolver that asks two methods for an int could hand either one's answer back. */
    @Test
    fun `a view resolver asking two methods for an int stops the patch`() {
        val asks = """
            invoke-virtual { v0, p0, p1 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I
            move-result v1
            invoke-static { p0, p1 }, $VIEW->A02($CONTEXT_TYPE$TOKEN)I
        """
        val refused = assertThrows(PatchException::class.java) { found(scheme, viewResolver(asks), themeResolver) }
        assertTrue(refused.message, refused.message.orEmpty().contains("calls 2 methods that answer an int"))
    }

    /** Negative control: an int from something other than the context and the token is no colour for the token. */
    @Test
    fun `a resolver that doesn't take the context and the token stops the patch`() {
        val asks = "invoke-virtual { v0, p0, p1 }, $THEME->A00(${CONTEXT_TYPE}Lfixture/Other;)I"
        val refused = assertThrows(PatchException::class.java) { found(scheme, viewResolver(asks), themeResolver) }
        assertTrue(refused.message, refused.message.orEmpty().contains("takes the view resolver's"))
    }

    /**
     * 590's view resolver, cut down: a missing context answers a fallback, a token with its own
     * ColorData answers that without the theme resolver, and the rest ask the theme resolver from
     * two places (590's cache miss and its plain path), every answer boxed and unboxed on the way
     * out. Four locals, so the context is v4 and the token v5.
     */
    private val fastPathResolver = classDef(
        VIEW,
        listOf(
            method(
                VIEW, "A01", listOf(CONTEXT_TYPE, TOKEN), 6,
                """
                    if-nez p0, :table
                    const/4 v2, 0x0
                    :boxed
                    invoke-static { v2 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                    move-result-object v0
                    invoke-virtual { v0 }, Ljava/lang/Number;->intValue()I
                    move-result v0
                    return v0
                    :table
                    sget-object v1, Lfixture/Table;->colours:[$FDS_COLOR_DATA
                    invoke-virtual { p1 }, Ljava/lang/Enum;->ordinal()I
                    move-result v0
                    aget-object v1, v1, v0
                    if-eqz v1, :asked
                    const/4 v0, 0x1
                    invoke-virtual { v1, v0 }, $FDS_COLOR_DATA->A00(Z)I
                    move-result v2
                    goto :boxed
                    :asked
                    sget-object v0, $THEME->INSTANCE:$THEME
                    if-nez p1, :plain
                    invoke-virtual { v0, p0, p1 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I
                    move-result v2
                    goto :boxed
                    :plain
                    invoke-virtual { v0, p0, p1 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I
                    move-result v2
                    goto :boxed
                """,
            ),
        ),
    )

    /** 590's view resolver asks four methods for an int, and the theme resolver twice: the hook still finds it. */
    @Test
    fun `a view resolver with 590's cache and ColorData reads still leads to the theme resolver`() {
        assertEquals("$THEME->A00($CONTEXT_TYPE$TOKEN)I", found(scheme, fastPathResolver, themeResolver))
    }

    /**
     * The colour a token's ColorData answers goes through the hook with the token, right after it's
     * kept, and a second patch's hook goes after the first's, so the last to run has the last word.
     * The jump back to the boxing still leaves after both. 589's view resolver has no such read.
     */
    @Test
    fun `a colour read off a token's ColorData goes through the hook once per patch, in order`() {
        val first = "Lfixture/Amoled;->fds(ILjava/lang/Object;)I"
        val second = "Lfixture/Marks;->fds(ILjava/lang/Object;)I"
        with(PatchContexts.of(listOf(scheme, fastPathResolver, themeResolver))) {
            assertEquals(1, fdsViewResolver().hookColorDataAnswers(TOKEN, first))
            assertEquals(1, fdsViewResolver().hookColorDataAnswers(TOKEN, second))
            val body = mutableClassDefBy(VIEW).methods.single().implementation!!.instructions.toList()
            for ((at, target) in listOf(15 to first, 17 to second)) {
                val call = body[at] as FiveRegisterInstruction
                assertEquals(listOf(Opcode.INVOKE_STATIC, target, 2, 2, 5),
                    listOf(call.opcode, (call as ReferenceInstruction).reference.toString(), call.registerCount, call.registerC, call.registerD))
                assertEquals(listOf(Opcode.MOVE_RESULT, 2), (body[at + 1] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
            }
            assertEquals("the read's own move-result stays in front", Opcode.MOVE_RESULT, body[14].opcode)
            assertEquals("the jump back follows both hooks", Opcode.GOTO, body[19].opcode)
        }
        FdsSchemeResolveFingerprint.clearMatch()
        with(PatchContexts.of(listOf(scheme, viewResolver("invoke-virtual { v0, p0, p1 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I"), themeResolver))) {
            assertEquals("589's view resolver reads no ColorData", 0, fdsViewResolver().hookColorDataAnswers(TOKEN, first))
        }
    }

    /**
     * 590's traced lambda, cut down: the view resolver hands it the context and the token in fields
     * when its trace check says so, and it looks the token's ColorData up, keeps the colour in the
     * token's own register, or asks the theme resolver. Six locals, so this is v6.
     */
    private fun tracedLambda(token: String) = classDef(
        LAMBDA,
        listOf(
            method(
                LAMBDA, "invoke", listOf("Ljava/lang/Object;"), 8,
                """
                    iget-object v5, p0, $LAMBDA->context:Ljava/lang/Object;
                    check-cast v5, $CONTEXT_TYPE
                    if-nez v5, :lookup
                    const/4 v2, 0x0
                    :boxed
                    invoke-static { v2 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                    move-result-object v0
                    return-object v0
                    :lookup
                    sget-object v0, Lfixture/Lookup;->INSTANCE:Lfixture/Lookup;
                    $token
                    check-cast v2, $TOKEN
                    invoke-virtual { v0, v2 }, Lfixture/Lookup;->colorData($TOKEN)$FDS_COLOR_DATA
                    move-result-object v1
                    if-eqz v1, :asked
                    const/4 v0, 0x1
                    invoke-virtual { v1, v0 }, $FDS_COLOR_DATA->A00(Z)I
                    move-result v2
                    goto :boxed
                    :asked
                    sget-object v3, $THEME->INSTANCE:$THEME
                    invoke-virtual { v3, v5, v2 }, $THEME->A00($CONTEXT_TYPE$TOKEN)I
                    move-result v2
                    goto :boxed
                """,
                static = false,
                returnType = "Ljava/lang/Object;",
            ),
        ),
    )

    /**
     * The lambda's colour goes through each patch's hook too. The colour lands in the token's own
     * register, so each hook reads the token again from the lambda's field into a register nothing
     * reads afterwards, and the second patch's hook goes after the first's.
     */
    @Test
    fun `590's traced lambda sends the colour it reads off a ColorData through each hook with its token`() {
        val first = "Lfixture/Amoled;->fds(ILjava/lang/Object;)I"
        val second = "Lfixture/Marks;->fds(ILjava/lang/Object;)I"
        val field = "$LAMBDA->token:Ljava/lang/Object;"
        with(PatchContexts.of(listOf(scheme, fastPathResolver, themeResolver, tracedLambda("iget-object v2, p0, $field")))) {
            hookFdsThemeColours(first)
            hookFdsThemeColours(second)
            val body = mutableClassDefBy(LAMBDA).methods.single().implementation!!.instructions.toList()
            assertEquals("the read's own move-result stays in front", Opcode.MOVE_RESULT, body[15].opcode)
            for ((at, target) in listOf(16 to first, 19 to second)) {
                val load = body[at] as TwoRegisterInstruction
                assertEquals(listOf(Opcode.IGET_OBJECT, 0, 6, field),
                    listOf(load.opcode, load.registerA, load.registerB, (load as ReferenceInstruction).reference.toString()))
                val call = body[at + 1] as FiveRegisterInstruction
                assertEquals(listOf(Opcode.INVOKE_STATIC, target, 2, 2, 0),
                    listOf(call.opcode, (call as ReferenceInstruction).reference.toString(), call.registerCount, call.registerC, call.registerD))
                assertEquals(listOf(Opcode.MOVE_RESULT, 2), (body[at + 2] as OneRegisterInstruction).let { listOf(it.opcode, it.registerA) })
            }
            assertEquals("the jump back follows both hooks", Opcode.GOTO, body[22].opcode)
        }
    }

    /** Negative control: a token the lambda didn't take from a field of its own can't be read again once its register is reused. */
    @Test
    fun `a lambda that loses a token it can't read again stops the patch`() {
        val asked = "invoke-static {}, Lfixture/Tokens;->current()Ljava/lang/Object;\nmove-result-object v2"
        val refused = assertThrows(PatchException::class.java) {
            with(PatchContexts.of(listOf(scheme, fastPathResolver, themeResolver, tracedLambda(asked)))) { hookFdsThemeColours("Lfixture/Amoled;->fds(ILjava/lang/Object;)I") }
        }
        assertTrue(refused.message, refused.message.orEmpty().contains("no field of this to read again"))
    }
}
