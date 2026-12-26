/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SortedNamesTest {
    @Test
    fun `a sorted table finds every name it holds and none it doesn't`() {
        val names = listOf("", "A", "Lcom/a;", "Lcom/b;", "a", "b\uD83D\uDE00", "b\uFFFD", "z")
        val table = SortedNames(names)
        names.forEachIndexed { index, name -> assertEquals(name, index, table.indexOf(name)) }
        for (missing in listOf("B", "Lcom/ab;", "b", "zz", "\u0000")) {
            assertFalse(missing, table.holds(missing))
            assertNull(missing, table.indexOf(missing))
        }
    }

    @Test
    fun `a table out of order is searched end to end`() {
        val table = SortedNames(listOf("b", "a", "c"))
        assertEquals(1, table.indexOf("a"))
        assertTrue(table.holds("c"))
        assertFalse(table.holds("d"))
    }
}
