/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction31i
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fix dark text in dark mode's picker (#806) on hand-built code: the adapter is found by what it
 * extends and by the rows it inflates, and a picker of any other shape is left stock.
 */
class PickerTextShapesTest {
    private val adapterType = "Lfixture/Adapter;"
    private val view = "Landroid/view/View;"
    private val group = "Landroid/view/ViewGroup;"
    private val rowParameters = listOf(view, group, "I", "Z")

    private fun method(name: String, parameters: List<String>, returns: String, registers: Int, vararg code: Instruction, owner: String = adapterType) =
        ImmutableMethod(owner, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returns,
            AccessFlags.PUBLIC.value, null, null, ImmutableMethodImplementation(registers, code.toList(), null, null))

    private fun type(name: String, superclass: String, methods: List<Method>): ClassDef =
        ImmutableClassDef(name, AccessFlags.PUBLIC.value, superclass, null, null, null, null, methods)

    private val row = method("A00", rowParameters, "Landroid/widget/TextView;", 6,
        ImmutableInstruction31i(Opcode.CONST, 0, SPINNER_ITEM), ImmutableInstruction31i(Opcode.CONST, 0, SPINNER_LIST_ITEM),
        ImmutableInstruction11x(Opcode.RETURN_OBJECT, 2))

    private fun asked(name: String, target: String = "A00") = method(name, listOf("I", view, group), view, 5,
        ImmutableInstruction11n(Opcode.CONST_4, 0, 0),
        ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 5, 1, 3, 4, 2, 0,
            ImmutableMethodReference(adapterType, target, rowParameters, "Landroid/widget/TextView;")),
        ImmutableInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0),
        ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0))

    private fun adapter(vararg methods: Method, superclass: String = "Landroid/widget/ArrayAdapter;") =
        type(adapterType, superclass, methods.toList())

    private fun manager(vararg makes: String) = type(REACT_PICKER_MANAGER, "Ljava/lang/Object;", listOf(
        method("A0Y", emptyList(), "V", 2, *makes.map { ImmutableInstruction21c(Opcode.NEW_INSTANCE, 0, ImmutableTypeReference(it)) }.toTypedArray(),
            owner = REACT_PICKER_MANAGER)))

    @Test
    fun `the adapter is the one the manager makes over Android's`() {
        val stock = adapter(row, asked("getView"), asked("getDropDownView"))
        val classes = mapOf(adapterType to stock, "Lfixture/Item;" to type("Lfixture/Item;", "Ljava/lang/Object;", emptyList()))
        assertEquals(adapterType, pickerAdapter(manager("Lfixture/Item;", adapterType, "Ljava/util/ArrayList;"), classes::get).type)
        assertThrows(PatchException::class.java) { pickerAdapter(manager("Lfixture/Item;"), classes::get) }
        val other = type("Lfixture/Other;", "Landroid/widget/ArrayAdapter;", emptyList())
        assertThrows(PatchException::class.java) {
            pickerAdapter(manager(adapterType, other.type), (classes + (other.type to other))::get)
        }
    }

    @Test
    fun `both rows come from the one method that names Android's spinner rows`() {
        val rows = pickerRows(adapter(row, asked("getView"), asked("getDropDownView")))
        assertEquals("getView", rows.closed.name)
        assertEquals("getDropDownView", rows.list.name)
        assertThrows("no list row of its own", PatchException::class.java) { pickerRows(adapter(row, asked("getView"))) }
        assertThrows("a row from elsewhere", PatchException::class.java) {
            pickerRows(adapter(row, asked("getView", target = "A01"), asked("getDropDownView")))
        }
        assertThrows("no spinner rows", PatchException::class.java) { pickerRows(adapter(asked("getView"), asked("getDropDownView"))) }
    }

    @Test
    fun `a picker of another shape is left stock and doesn't stop the patch`() {
        val odd = adapter(row, asked("getView"), asked("getDropDownView", target = "A01"))
        val context = PatchContexts.of(listOf(manager(adapterType), odd))
        pickerTextPatch.execute(context)
        assertTrue("a half-hooked picker", context.mutableClassDefBy(adapterType).methods.none { method ->
            method.implementation!!.instructions.any {
                (it as? ReferenceInstruction)?.reference?.toString() in setOf(PICKER_CLOSED_ROW, PICKER_LIST_ROW)
            }
        })
        pickerTextPatch.execute(PatchContexts.of(listOf(odd)))
    }
}
