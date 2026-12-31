/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The addresses Remember Marketplace filters works on (#805) over a stand-in navigation module: which
 * reads count as an address, that a module of another shape is said and left as it was, and that the
 * extension only hears its addresses are hooked when all of them are.
 */
class MarketplaceRouteShapesTest {
    private val opens = method(OPEN_URL, listOf("D", STRING), "return-void")

    private fun method(name: String, parameters: List<String>, smali: String): MutableMethod {
        val ins = parameters.fold(1) { count, type -> count + if (type == "D") 2 else 1 }
        return MutableMethod(
            ImmutableMethod(
                REACT_NAVIGATION, name, parameters.map { ImmutableMethodParameter(it, null, null) }, "V",
                AccessFlags.PUBLIC.value, null, null, ImmutableMethodImplementation(4 + ins, emptyList(), null, null),
            ),
        ).apply { addInstructions(0, smali) }
    }

    /** navigate as 591 reads its map: the key into v0, the map in p4, the entry out in v1. */
    private fun navigates(key: String = ADDRESS_KEY, keyInto: String = "v0", start: String = "", afterTheRead: String = "") = method(
        NAVIGATE, listOf("D", STRING, READABLE_MAP), """
            const-string v0, "moduleName"
            const/4 v1, 0x0
            $start
            const-string $keyInto, "$key"
            invoke-interface { p4, v0 }, $GET_STRING
            move-result-object v1
            $afterTheRead
            if-eqz v1, :done
            const-string v0, "moduleName"
            invoke-interface { p4, v0 }, $GET_STRING
            move-result-object v2
            :done
            return-void
        """,
    )

    private fun module(vararg methods: Method): ClassDef = ImmutableClassDef(
        REACT_NAVIGATION, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, emptyList(), methods.toList(),
    )

    /** What the patch says it couldn't hook, and how many addresses it asks about. */
    private fun watched(vararg methods: Method): Pair<List<String>, Int> {
        val context = PatchContexts.of(listOf(module(*methods), ExtensionDex.classDef(FILTER_MEMORY)))
        val refused = askAboutSearchRoutes()
        val answer = context.mutableClassDefBy(FILTER_MEMORY).methods.single { it.name == ADDRESSES_IN_BUILD }
            .implementation!!.instructions.first() as NarrowLiteralInstruction
        assertEquals("what the extension is told", if (refused.isEmpty()) 1 else 0, answer.narrowLiteral)
        val asked = context.mutableClassDefBy(REACT_NAVIGATION).methods.sumOf { method ->
            method.implementation!!.instructions.count { (it as? ReferenceInstruction)?.reference?.toString() == ROUTE_OPENED }
        }
        return refused to asked
    }

    @Test
    fun `only an entry read under the address's own key counts`() {
        assertEquals(1, addressReads(navigates()).size)
        assertEquals("another entry", 0, addressReads(navigates(key = "title")).size)
        assertEquals("a key in another register", 0, addressReads(navigates(keyInto = "v3")).size)
    }

    @Test
    fun `both ways in are asked about`() {
        assertEquals(emptyList<String>() to 2, watched(opens, navigates()))
    }

    @Test
    fun `a module of another shape is said and the rest is still asked about`() {
        assertEquals(listOf("found no one $OPEN_URL that takes an address") to 1, watched(navigates()))
        assertEquals(listOf("found no one $NAVIGATE that takes a map") to 1, watched(opens))
        assertEquals(listOf("$NAVIGATE reads no \"$ADDRESS_KEY\" from its map") to 1, watched(opens, navigates(key = "title")))
        assertEquals(
            listOf("$NAVIGATE branches onto the use of its \"$ADDRESS_KEY\"") to 1,
            watched(opens, navigates(start = "if-nez v0, :used", afterTheRead = ":used")),
        )
    }

    @Test
    fun `a build without the module is said and nothing else happens`() {
        PatchContexts.of(emptyList())
        assertEquals(listOf("this build has no $REACT_NAVIGATION"), askAboutSearchRoutes())
    }
}
