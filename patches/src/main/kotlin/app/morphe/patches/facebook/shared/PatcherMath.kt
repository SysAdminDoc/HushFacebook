/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.shared

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Floating-point math for code that runs while patching (#685).
 *
 * Morphe Manager 2.10.2 and later patch in an OpenJDK 25 build of their own, and on 32-bit ARM phones
 * that JVM's interpreter answers java.lang.Math's pow, exp, log, log10, sqrt, sin, cos, tan and
 * abs(double) with garbage: Math.pow(2.0, 10.0) is 1.0 there. So is whatever calls them before the JIT
 * has compiled it, such as StrictMath.cbrt, hypot, atan2 and rint, and String.format's %f, whose
 * Formatter takes Math.abs of the number. StrictMath.exp and StrictMath.log are plain Java on that JVM
 * and answer right, as they do on ART and on desktop JVMs, so everything here is arithmetic on top of
 * those two. Double.isInfinite and isFinite take Math.abs too. PatcherMathCallsTest keeps the patches
 * off the others.
 */
internal object PatcherMath {
    fun abs(x: Double): Double = if (x < 0.0) -x else x

    /**
     * Whether [x] is a number other than an infinity. Kotlin's isFinite() and the JDK's
     * Double.isInfinite and isFinite all take Math.abs of it, so this compares instead.
     */
    fun isFinite(x: Double): Boolean = x == x && x != Double.POSITIVE_INFINITY && x != Double.NEGATIVE_INFINITY

    /** [base] to the power [exponent], for a positive [base]. */
    fun pow(base: Double, exponent: Double): Double {
        require(base > 0.0) { "PatcherMath.pow takes a positive base" }
        return StrictMath.exp(exponent * StrictMath.log(base))
    }

    /** The cube root: the exp and log estimate, then a Newton step, which brings it to an ulp or two. */
    fun cbrt(x: Double): Double {
        if (x == 0.0 || !isFinite(x)) return x
        val size = abs(x)
        var root = StrictMath.exp(StrictMath.log(size) / 3)
        root -= (root * root * root - size) / (3 * root * root)
        return if (x < 0.0) -root else root
    }

    /** The square root: the exp and log estimate, then a Newton step. */
    fun sqrt(x: Double): Double {
        if (x == 0.0 || x.isNaN() || x == Double.POSITIVE_INFINITY) return x
        if (x < 0.0) return Double.NaN
        val root = StrictMath.exp(StrictMath.log(x) / 2)
        return (root + x / root) / 2
    }

    fun hypot(x: Double, y: Double): Double = sqrt(x * x + y * y)

    /** The angle from the positive x axis to ([x], [y]), in radians from -pi to pi, as Math.atan2 gives it. */
    fun atan2(y: Double, x: Double): Double = when {
        x.isNaN() || y.isNaN() -> Double.NaN
        x > 0.0 -> atan(y / x)
        x < 0.0 -> if (y < 0.0) atan(y / x) - Math.PI else atan(y / x) + Math.PI
        y > 0.0 -> Math.PI / 2
        y < 0.0 -> -Math.PI / 2
        else -> 0.0
    }

    /**
     * The arctangent: the angle halved until it's at most atan(1/8), where the series x - x^3/3 + x^5/5 - ...
     * reaches an ulp within a dozen terms, then doubled back.
     */
    private fun atan(t: Double): Double {
        var x = abs(t)
        val inverted = x > 1.0
        if (inverted) x = 1.0 / x
        var halvings = 0
        while (x > 0.125) {
            x /= 1.0 + sqrt(1.0 + x * x)
            halvings++
        }
        val square = x * x
        var power = x
        var sum = 0.0
        for (n in 1..25 step 2) {
            sum += power / n
            power *= -square
        }
        var angle = sum * (1 shl halvings)
        if (inverted) angle = Math.PI / 2 - angle
        return if (t < 0.0) -angle else angle
    }

    /** [value] with [digits] decimals, rounded half up, as "%.Nf" prints it in Locale.ROOT. */
    fun fixed(value: Double, digits: Int): String =
        BigDecimal(value.toString()).setScale(digits, RoundingMode.HALF_UP).toPlainString()
}
