/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.shared

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PatcherMath (#685) gives what java.lang.Math gives on a JVM that gets it right, over the ranges the
 * colour and SVG code feeds it.
 */
class PatcherMathTest {
    private fun assertClose(what: String, expected: Double, actual: Double, relative: Double = 1e-14) {
        val error = Math.abs(expected - actual)
        assertTrue("$what: $actual, Math gives $expected", error <= relative * Math.max(1.0, Math.abs(expected)))
    }

    @Test
    fun `pow matches Math pow on both sRGB transfer curves`() {
        for (channel in 0..255) {
            val c = channel / 255.0
            val base = (c + 0.055) / 1.055
            assertClose("pow($base, 2.4)", Math.pow(base, 2.4), PatcherMath.pow(base, 2.4))
        }
        var linear = 0.0031308
        while (linear <= 1.0) {
            assertClose("pow($linear, 1/2.4)", Math.pow(linear, 1 / 2.4), PatcherMath.pow(linear, 1 / 2.4))
            linear += 0.0007
        }
    }

    @Test
    fun `pow refuses a base it can't take`() {
        for (base in listOf(0.0, -0.5)) {
            val refused = runCatching { PatcherMath.pow(base, 2.4) }.exceptionOrNull()
            assertTrue("pow($base) answered", refused is IllegalArgumentException)
        }
    }

    @Test
    fun `roots and hypot match Math`() {
        var x = 1e-6
        while (x < 1e6) {
            assertClose("cbrt($x)", Math.cbrt(x), PatcherMath.cbrt(x))
            assertClose("cbrt(-$x)", Math.cbrt(-x), PatcherMath.cbrt(-x))
            assertClose("sqrt($x)", Math.sqrt(x), PatcherMath.sqrt(x))
            assertClose("hypot($x, 3)", Math.hypot(x, 3.0), PatcherMath.hypot(x, 3.0))
            x *= 1.37
        }
        assertEquals(0.0, PatcherMath.cbrt(0.0), 0.0)
        assertEquals(0.0, PatcherMath.sqrt(0.0), 0.0)
        assertEquals(2.0, PatcherMath.cbrt(8.0), 0.0)
        assertEquals(12.0, PatcherMath.sqrt(144.0), 0.0)
        assertEquals(5.0, PatcherMath.hypot(3.0, 4.0), 0.0)
        assertTrue(PatcherMath.sqrt(-1.0).isNaN())
    }

    @Test
    fun `atan2 matches Math atan2 all the way round`() {
        for (degrees in -179..180) {
            for (radius in listOf(1e-3, 0.5, 2.0, 1e4)) {
                val angle = Math.toRadians(degrees.toDouble())
                val y = radius * Math.sin(angle)
                val x = radius * Math.cos(angle)
                assertClose("atan2($y, $x)", Math.atan2(y, x), PatcherMath.atan2(y, x))
            }
        }
        for ((y, x) in listOf(0.0 to 1.0, 1.0 to 0.0, 0.0 to -1.0, -1.0 to 0.0, 0.0 to 0.0, 1e-300 to 1.0, 1.0 to 1e-300)) {
            assertClose("atan2($y, $x)", Math.atan2(y, x), PatcherMath.atan2(y, x))
        }
        assertTrue(PatcherMath.atan2(Double.NaN, 1.0).isNaN())
    }

    @Test
    fun `abs matches Math abs`() {
        for (x in listOf(-3.7, -0.0, 0.0, 1e-300, -1e300, 2.5)) {
            assertEquals("abs($x)", Math.abs(x), PatcherMath.abs(x), 0.0)
        }
    }

    @Test
    fun `isFinite matches Double isFinite`() {
        val values = listOf(
            0.0, -0.0, 1.5, -2e300, Double.MAX_VALUE, -Double.MAX_VALUE, Double.MIN_VALUE,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
        )
        for (x in values) {
            assertEquals("isFinite($x)", java.lang.Double.isFinite(x), PatcherMath.isFinite(x))
        }
    }

    @Test
    fun `fixed prints every alpha as the old format string did`() {
        for (alpha in 0..255) {
            val value = alpha / 255.0
            assertEquals("alpha $alpha", "%.4f".format(Locale.ROOT, value), PatcherMath.fixed(value, 4))
        }
    }
}
