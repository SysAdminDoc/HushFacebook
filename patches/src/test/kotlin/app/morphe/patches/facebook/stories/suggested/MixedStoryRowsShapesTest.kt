/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What counts as the row of several people and its tile's listener (#737), over made-up classes with a control for each rule. */
class MixedStoryRowsShapesTest {
    private val component = "Lfixture/Row;"
    private val model = "Lfixture/RowModel;"
    private val content = "Lfixture/RowContent;"
    private val listener = "Lfixture/RowTile;"
    private val bucket = "Lfixture/RowBucket;"
    private val public = AccessFlags.PUBLIC.value
    private val abstract = public or AccessFlags.ABSTRACT.value

    private fun method(owner: String, name: String, returnType: String, registers: Int, code: List<Instruction>?,
                       parameters: List<String> = emptyList(), flags: Int = public): Method = ImmutableMethod(
        owner, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType, flags, null, null,
        code?.let { ImmutableMethodImplementation(registers, it, null, null) },
    )

    private fun classOf(type: String, vararg methods: Method, fields: List<ImmutableField> = emptyList()): ClassDef =
        ImmutableClassDef(type, public, "Ljava/lang/Object;", null, null, null, fields, methods.toList())

    private fun call(opcode: Opcode, owner: String, name: String, returnType: String, vararg parameters: String): Instruction =
        ImmutableInstruction35c(opcode, 1, 0, 0, 0, 0, 0, ImmutableMethodReference(owner, name, parameters.toList(), returnType))

    private val readList = call(Opcode.INVOKE_INTERFACE, content, "items", IMMUTABLE_LIST)
    private val toModel = call(Opcode.INVOKE_STATIC, model, "of", model, ROW_UNIT)
    private val end = listOf(ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0))

    /** The list read for its size alone: null, or a count. */
    private val counted = listOf(
        readList, ImmutableInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0), ImmutableInstruction21t(Opcode.IF_EQZ, 0, 5),
        call(Opcode.INVOKE_VIRTUAL, IMMUTABLE_LIST, "size", "I"),
    )

    /** The list read for the tiles, whose null test jumps [ahead] code units on. */
    private fun tiles(ahead: Int = 5) = listOf(
        readList, ImmutableInstruction11x(Opcode.MOVE_RESULT_OBJECT, 1), ImmutableInstruction21t(Opcode.IF_EQZ, 1, ahead),
        call(Opcode.INVOKE_VIRTUAL, IMMUTABLE_LIST, "iterator", "Ljava/util/Iterator;"),
    )

    private fun component(code: List<Instruction>, type: String = component) =
        classOf(type, method(type, "render", "Ljava/lang/Object;", 4, code, listOf("Lfixture/Scope;")))

    private val models = listOf(
        classOf(model, method(model, "content", content, 1, null, flags = abstract), method(model, "flag", "Z", 1, null, flags = abstract)),
        classOf(content, method(content, "items", IMMUTABLE_LIST, 1, null, flags = abstract)),
    )

    private fun rowOf(vararg classes: ClassDef): RowList? =
        with(PatchContexts.of(classes.toList() + models + ExtensionDex.classDef(FEED_STORIES))) { rowList() }

    @Test
    fun `the list the tiles come from is taken and the count is left alone`() {
        val code = listOf(toModel) + counted + tiles() + end
        val row = rowOf(component(code))
        assertNotNull(row)
        assertEquals("the second read", 5, row!!.read)
        assertEquals(1, row.register)

        val context = PatchContexts.of(listOf(component(code), tileOf()) + models + ExtensionDex.classDef(FEED_STORIES))
        with(context) { filterMixedStoryRows() }
        val drawn = with(context) { mutableClassDefBy(component) }.methods.single().implementation!!.instructions.toList()
        assertEquals(listOf(7), drawn.indices.filter { (drawn[it] as? ReferenceInstruction)?.reference.toString() == KEPT_IN_ROW })
        val shown = with(context) { mutableClassDefBy(listener) }.methods.single { it.name == "shown" }.implementation!!.instructions.toList()
        assertEquals(listOf(2), shown.indices.filter { (shown[it] as? ReferenceInstruction)?.reference.toString() == TILE_IN_VIEW })
    }

    @Test
    fun `a row that isn't read the way 591 reads it is left alone`() {
        assertNull("no component draws one", rowOf())
        val code = listOf(toModel) + counted + tiles() + end
        assertNull("two components draw one", rowOf(component(code), component(code, "Lfixture/OtherRow;")))
        assertNull("only counted", rowOf(component(listOf(toModel) + counted + end)))
        assertNull("read twice for tiles", rowOf(component(listOf(toModel) + tiles() + tiles() + end)))
        // A jump straight back to the null test would skip the filter.
        val loop = listOf(toModel) + tiles(6) + ImmutableInstruction10t(Opcode.GOTO, -5) + end
        assertNull("a jump past the read", rowOf(component(loop)))
        assertNull("the unit is never turned into the row's model", rowOf(component(counted + tiles() + end)))
    }

    private val asksId = call(Opcode.INVOKE_INTERFACE, bucket, "getId", "Ljava/lang/String;")
    private val nothing = ImmutableInstruction10x(Opcode.RETURN_VOID)
    private val focused = method(listener, "focused", "V", 3, listOf(
        ImmutableInstruction22c(Opcode.IGET_OBJECT, 0, 2, ImmutableFieldReference(listener, "A03", bucket)), asksId,
        ImmutableInstruction21c(Opcode.CONST_STRING, 0, ImmutableStringReference(TILE_FOCUS)), nothing,
    ))
    private val shown = method(listener, "shown", "V", 3, listOf(nothing))
    private fun field(name: String, type: String) = ImmutableField(listener, name, type, public or AccessFlags.FINAL.value, null, null, null)

    private fun tileOf(vararg steps: Method = arrayOf(focused, shown),
                       fields: List<ImmutableField> = listOf(field("A02", "Lfixture/Session;"), field("A03", bucket))) =
        classOf(listener, method(listener, "<init>", "V", 1, listOf(nothing), flags = public or AccessFlags.CONSTRUCTOR.value),
            *steps, fields = fields)

    private fun rowTileOf(vararg classes: ClassDef): RowTile? = with(PatchContexts.of(classes.toList())) { rowTile() }

    @Test
    fun `a tile's listener is its view step and its focus step around one bucket`() {
        val tile = rowTileOf(tileOf())
        assertEquals("shown", tile?.shown?.name)
        assertEquals("A03", tile?.bucket?.name)

        assertNull("no such listener", rowTileOf(classOf("Lfixture/Other;", shown)))
        assertNull("a third step", rowTileOf(tileOf(focused, shown, method(listener, "gone", "V", 3, listOf(nothing)))))
        assertNull("only the focus step", rowTileOf(tileOf(focused)))
        assertNull("two buckets", rowTileOf(tileOf(fields = listOf(field("A03", bucket), field("A04", bucket)))))
        assertNull("no bucket", rowTileOf(tileOf(fields = listOf(field("A02", "Lfixture/Session;")))))
        assertNull("no register to spare", rowTileOf(tileOf(focused, method(listener, "shown", "V", 1, listOf(nothing)))))
    }
}
