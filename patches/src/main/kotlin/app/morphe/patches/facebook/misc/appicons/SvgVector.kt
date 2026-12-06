/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import app.morphe.patches.facebook.shared.PatcherMath
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlin.math.max

/*
 * Icon picture's SVG reader (#592). An SVG drawn from shapes with plain fills and strokes becomes
 * the Android vector drawable that draws the same thing, as the adaptive icon's foreground, with
 * the picture in the layer's safe zone. Anything a vector drawable can't draw the same way, such as
 * text, embedded pictures, gradients, masks, filters, dashes or a slanted transform, is refused by
 * name, so the patch log can say what to change.
 */

private const val SVG_NAMESPACE = "http://www.w3.org/2000/svg"

/** An SVG bigger than this is too much drawing for an icon the launcher redraws. */
internal const val MAX_SVG_BYTES = 1024 * 1024

/** Groups nested deeper than this are refused before they run the reader out of stack. */
private const val MAX_SVG_DEPTH = 64

/** Shapes the reader turns into a path. */
private val SHAPES = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon")

/** Elements that draw nothing unless something refers to them, and every reference to one is refused. */
private val UNDRAWN = setOf(
    "title", "desc", "metadata", "defs", "linearGradient", "radialGradient", "clipPath", "mask", "filter",
    "pattern", "marker", "symbol",
)

/** Named colors an SVG may use, besides #RRGGBB and rgb(). */
private val NAMED_COLORS = mapOf(
    "black" to 0x000000, "white" to 0xffffff, "red" to 0xff0000, "lime" to 0x00ff00, "blue" to 0x0000ff,
    "yellow" to 0xffff00, "cyan" to 0x00ffff, "aqua" to 0x00ffff, "magenta" to 0xff00ff, "fuchsia" to 0xff00ff,
    "silver" to 0xc0c0c0, "gray" to 0x808080, "grey" to 0x808080, "maroon" to 0x800000, "olive" to 0x808000,
    "green" to 0x008000, "purple" to 0x800080, "teal" to 0x008080, "navy" to 0x000080, "orange" to 0xffa500,
    "pink" to 0xffc0cb, "brown" to 0xa52a2a, "gold" to 0xffd700, "darkgray" to 0xa9a9a9, "darkgrey" to 0xa9a9a9,
    "lightgray" to 0xd3d3d3, "lightgrey" to 0xd3d3d3,
)

/** CSS lengths a root width or height may be in, as pixels each. */
private val UNITS = mapOf("" to 1.0, "px" to 1.0, "in" to 96.0, "cm" to 96 / 2.54, "mm" to 96 / 25.4, "pt" to 96 / 72.0, "pc" to 16.0)

private val SVG_NUMBER = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")

/** How many numbers each path command takes per segment. */
private val PATH_ARGUMENTS = mapOf('M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'S' to 4, 'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0)

/**
 * The SVG in [bytes] as a vector drawable for an adaptive icon's 108 dp foreground, with the SVG's
 * view box drawn in the middle two thirds (the 72 dp every home screen shape shows) and clipped to
 * it, as a browser clips it. Anything it can't draw the same way goes to [refuse], in words that
 * follow "the SVG".
 */
internal fun svgForeground(bytes: ByteArray, refuse: (String) -> Nothing): Document {
    if (bytes.size > MAX_SVG_BYTES) refuse("is larger than ${MAX_SVG_BYTES / 1024 / 1024} MB, which is too much drawing for an icon.")
    val svg = parseSvg(bytes) ?: refuse("isn't well-formed XML, so it can't be read.")
    val root = svg.documentElement
    if (root.svgName() != "svg") refuse("doesn't start with an <svg> element.")
    if (root.hasAttribute("transform")) refuse("has a transform on the <svg> element itself, which a vector drawable can't place.")
    val box = viewBox(root, refuse)
    val out = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
    val reader = SvgReader(out, refuse)
    // The view box's longer side fills the 72 dp safe zone, two thirds of the 108 dp layer.
    val side = max(box[2], box[3]) * 1.5
    val vector = out.createElement(VECTOR).apply {
        setAttribute("android:width", "108dp")
        setAttribute("android:height", "108dp")
        setAttribute("android:viewportWidth", reader.number(side))
        setAttribute("android:viewportHeight", reader.number(side))
    }
    out.appendChild(vector)
    val frame = out.createElement("group").apply {
        setAttribute("android:translateX", reader.number((side - box[2]) / 2 - box[0]))
        setAttribute("android:translateY", reader.number((side - box[3]) / 2 - box[1]))
    }
    vector.appendChild(frame)
    frame.appendChild(
        out.createElement("clip-path").apply {
            setAttribute(
                "android:pathData",
                "M ${reader.number(box[0])} ${reader.number(box[1])} h ${reader.number(box[2])} v ${reader.number(box[3])} " +
                    "h ${reader.number(-box[2])} Z",
            )
        },
    )
    reader.children(root, frame, reader.paint(root, Paint()), 1)
    if (reader.drawn == 0) refuse("draws nothing a vector drawable can show.")
    return out
}

/** [bytes] as namespace-aware XML, or null when it isn't. No DTD or entity is fetched from anywhere. */
private fun parseSvg(bytes: ByteArray): Document? {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    // Best effort: Android's parser knows none of these and throws for each, and it fetches nothing anyway.
    for ((feature, on) in listOf(
        XMLConstants.FEATURE_SECURE_PROCESSING to true,
        "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
    )) {
        try {
            factory.setFeature(feature, on)
        } catch (unknown: ParserConfigurationException) {
            // Left as the parser has it.
        }
    }
    return try {
        val builder = factory.newDocumentBuilder()
        // An editor's DOCTYPE names the SVG 1.1 DTD on the web; it reads as empty instead.
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.setErrorHandler(object : ErrorHandler {
            override fun warning(exception: SAXParseException) = Unit
            override fun error(exception: SAXParseException) = throw exception
            override fun fatalError(exception: SAXParseException) = throw exception
        })
        builder.parse(bytes.inputStream())
    } catch (damaged: SAXException) {
        null
    } catch (damaged: IOException) {
        null
    }
}

/** Whether [bytes] starts, past a byte order mark and white space, like an XML document. */
internal fun looksLikeXml(bytes: ByteArray): Boolean {
    var at = if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) 3 else 0
    while (at < bytes.size && bytes[at].toInt().toChar().isWhitespace()) at++
    return at < bytes.size && bytes[at] == '<'.code.toByte()
}

/** This element's name when it's an SVG element, or null for another vocabulary's (an editor's notes). */
private fun Element.svgName(): String? = when (namespaceURI) {
    SVG_NAMESPACE, null -> localName ?: tagName
    else -> null
}

private fun Element.svgChildren(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

/** The view box as x, y, width and height, from viewBox or else the root's width and height. */
private fun viewBox(root: Element, refuse: (String) -> Nothing): DoubleArray {
    val written = root.getAttribute("viewBox").trim()
    if (written.isNotEmpty()) {
        val numbers = written.split(Regex("""[\s,]+""")).map { it.toDoubleOrNull() }
        if (numbers.size != 4 || numbers.any { it == null || !PatcherMath.isFinite(it) }) refuse("has a viewBox, \"$written\", that isn't four numbers.")
        val box = numbers.map { it!! }.toDoubleArray()
        if (box[2] <= 0 || box[3] <= 0) refuse("has a viewBox with no width or height.")
        return box
    }
    fun side(name: String): Double {
        val text = root.getAttribute(name).trim()
        val match = Regex("""(${SVG_NUMBER.pattern})\s*([a-z]*)""").matchEntire(text.lowercase(Locale.ROOT))
        val scale = match?.groupValues?.get(2)?.let { UNITS[it] }
        val value = match?.groupValues?.get(1)?.toDoubleOrNull()
        if (value == null || scale == null || value <= 0 || !PatcherMath.isFinite(value)) {
            refuse("has no viewBox, and its $name, \"$text\", isn't a size it can read. Give the <svg> a viewBox.")
        }
        return value * scale
    }
    return doubleArrayOf(0.0, 0.0, side("width"), side("height"))
}

/** What a shape draws with, inherited from the groups around it. A null fill or stroke is "none". */
private data class Paint(
    val fill: Ink? = Ink.Solid(0xff000000.toInt()),
    val fillOpacity: Double = 1.0,
    val evenOdd: Boolean = false,
    val stroke: Ink? = null,
    val strokeOpacity: Double = 1.0,
    val strokeWidth: Double = 1.0,
    val lineCap: String = "butt",
    val lineJoin: String = "miter",
    val miterLimit: Double = 4.0,
    val color: Int = 0xff000000.toInt(),
    val opacity: Double = 1.0,
    val visible: Boolean = true,
)

/** A fill or stroke color: one color, or the element's `color`. */
private sealed interface Ink {
    class Solid(val argb: Int) : Ink
    object Current : Ink
}

private class SvgReader(val out: Document, val refuse: (String) -> Nothing) {
    /** Shapes written so far. */
    var drawn = 0

    fun children(parent: Element, into: Element, paint: Paint, depth: Int) {
        if (depth > MAX_SVG_DEPTH) refuse("has groups nested more than $MAX_SVG_DEPTH deep.")
        for (child in parent.svgChildren()) element(child, into, paint, depth)
    }

    private fun element(element: Element, into: Element, inherited: Paint, depth: Int) {
        // Another vocabulary's element is an editor's notes (Inkscape's, Sodipodi's, RDF).
        val name = element.svgName() ?: return
        when {
            name in UNDRAWN -> return
            name == "style" -> if (element.textContent.isBlank()) return else refuse(
                "styles its shapes from a <style> sheet, which a vector drawable can't read. Save it with the styles " +
                    "written on each shape.",
            )
            name == "text" -> refuse(
                "has text in it, which a vector drawable can't draw. Turn the text into shapes first (Object to Path in " +
                    "Inkscape, Create Outlines in Illustrator).",
            )
            name == "image" -> refuse("has a picture inside it (an <image>), which a vector drawable can't draw.")
            name == "svg" -> refuse("has an <svg> inside it, which a vector drawable can't place.")
            name != "g" && name !in SHAPES -> refuse("has a <$name>, which a vector drawable can't draw.")
        }
        if (element.property("display") == "none") return
        for (effect in listOf("clip-path", "mask", "filter")) {
            val value = element.property(effect)
            if (value != null && value != "none") refuse("has a <$name> with a $effect, which a vector drawable can't draw.")
        }
        val paint = paint(element, inherited)
        val target = transformed(element, name, into)
        if (name == "g") children(element, target, paint, depth + 1) else shape(element, name, target, paint)
    }

    /** [inherited] with the paint [element] sets of its own. */
    fun paint(element: Element, inherited: Paint): Paint {
        val name = element.svgName()
        // Opacity isn't inherited: a group's fades its shapes together, which a vector drawable can't do.
        var paint = inherited.copy(opacity = 1.0)
        element.property("color")?.let { paint = paint.copy(color = color(it, "color")) }
        element.property("fill")?.let { paint = paint.copy(fill = ink(it, name, "fill")) }
        element.property("stroke")?.let { paint = paint.copy(stroke = ink(it, name, "stroke")) }
        element.property("fill-opacity")?.let { paint = paint.copy(fillOpacity = fraction(it, "fill-opacity")) }
        element.property("stroke-opacity")?.let { paint = paint.copy(strokeOpacity = fraction(it, "stroke-opacity")) }
        element.property("opacity")?.let {
            val opacity = fraction(it, "opacity")
            if (opacity < 1 && name !in SHAPES) {
                refuse(
                    "has a <$name> with an opacity, which a vector drawable can't draw the same way. Put the opacity " +
                        "on each shape instead.",
                )
            }
            paint = paint.copy(opacity = opacity)
        }
        element.property("fill-rule")?.let {
            paint = paint.copy(
                evenOdd = when (it) {
                    "evenodd" -> true
                    "nonzero" -> false
                    else -> refuse("has a fill-rule, \"$it\", that isn't nonzero or evenodd.")
                },
            )
        }
        element.property("stroke-width")?.let { paint = paint.copy(strokeWidth = length(it, "stroke-width")) }
        element.property("stroke-linecap")?.let {
            if (it !in setOf("butt", "round", "square")) refuse("has a stroke-linecap, \"$it\", a vector drawable doesn't have.")
            paint = paint.copy(lineCap = it)
        }
        element.property("stroke-linejoin")?.let {
            if (it !in setOf("miter", "round", "bevel")) refuse("has a stroke-linejoin, \"$it\", a vector drawable doesn't have.")
            paint = paint.copy(lineJoin = it)
        }
        element.property("stroke-miterlimit")?.let { paint = paint.copy(miterLimit = plainNumber(it, "stroke-miterlimit")) }
        element.property("stroke-dasharray")?.let {
            if (it != "none") refuse("has dashed lines, which a vector drawable can't draw.")
        }
        element.property("visibility")?.let { paint = paint.copy(visible = it == "visible") }
        return paint
    }

    /** One group per transform [element] has, each inside the one before, the innermost answered. */
    private fun transformed(element: Element, name: String, into: Element): Element {
        val written = element.getAttribute("transform").trim()
        if (written.isEmpty()) return into
        var target = into
        var rest = written
        val step = Regex("""^\s*([a-zA-Z]+)\s*\(([^)]*)\)\s*,?""")
        fun wrong(): Nothing = refuse("has a <$name> whose transform, \"$written\", can't be read.")
        while (rest.isNotBlank()) {
            val match = step.find(rest) ?: wrong()
            rest = rest.substring(match.range.last + 1)
            val numbers = SVG_NUMBER.findAll(match.groupValues[2]).map { it.value.toDouble() }.toList()
            val group = out.createElement("group")
            when (match.groupValues[1]) {
                "translate" -> {
                    if (numbers.size !in 1..2) wrong()
                    group.setAttribute("android:translateX", number(numbers[0]))
                    group.setAttribute("android:translateY", number(numbers.getOrElse(1) { 0.0 }))
                }
                "scale" -> {
                    if (numbers.size !in 1..2) wrong()
                    group.setAttribute("android:scaleX", number(numbers[0]))
                    group.setAttribute("android:scaleY", number(numbers.getOrElse(1) { numbers[0] }))
                }
                "rotate" -> {
                    if (numbers.size != 1 && numbers.size != 3) wrong()
                    group.setAttribute("android:rotation", number(numbers[0]))
                    if (numbers.size == 3) {
                        group.setAttribute("android:pivotX", number(numbers[1]))
                        group.setAttribute("android:pivotY", number(numbers[2]))
                    }
                }
                "matrix" -> {
                    if (numbers.size != 6) wrong()
                    val (a, b, c, d) = numbers
                    // A group moves, turns and scales along its own axes; a matrix that also slants can't be one.
                    val scaleX = PatcherMath.hypot(a, b)
                    if (scaleX == 0.0 || PatcherMath.abs(a * c + b * d) > 1e-6 * max(1.0, scaleX * PatcherMath.hypot(c, d))) {
                        refuse("has a <$name> whose transform slants it, which a vector drawable can't draw.")
                    }
                    group.setAttribute("android:translateX", number(numbers[4]))
                    group.setAttribute("android:translateY", number(numbers[5]))
                    group.setAttribute("android:rotation", number(Math.toDegrees(PatcherMath.atan2(b, a))))
                    group.setAttribute("android:scaleX", number(scaleX))
                    group.setAttribute("android:scaleY", number((a * d - b * c) / scaleX))
                }
                "skewX", "skewY" -> {
                    if (numbers.size != 1) wrong()
                    if (numbers[0] != 0.0) refuse("has a <$name> whose transform slants it, which a vector drawable can't draw.")
                }
                else -> wrong()
            }
            target.appendChild(group)
            target = group
        }
        return target
    }

    private fun shape(element: Element, name: String, into: Element, paint: Paint) {
        if (!paint.visible) return
        val data = when (name) {
            "path" -> pathData(element.getAttribute("d"))
            "rect" -> rect(element)
            "circle" -> ellipse(element.length("cx"), element.length("cy"), element.length("r").let { it to it })
            "ellipse" -> ellipse(element.length("cx"), element.length("cy"), element.length("rx") to element.length("ry"))
            "line" -> "M ${number(element.length("x1"))} ${number(element.length("y1"))} " +
                "L ${number(element.length("x2"))} ${number(element.length("y2"))}"
            else -> points(element.getAttribute("points"), closed = name == "polygon")
        } ?: return
        val fill = paint.fill?.takeIf { name != "line" }
        val stroke = paint.stroke?.takeIf { paint.strokeWidth > 0 }
        if (fill == null && stroke == null) return
        if (fill != null && stroke != null && paint.opacity < 1) {
            refuse(
                "has a <$name> with a fill, a stroke and an opacity, which a vector drawable can't draw the same way. " +
                    "Use fill-opacity and stroke-opacity instead.",
            )
        }
        val path = out.createElement("path")
        path.setAttribute("android:pathData", data)
        if (fill != null) {
            path.setAttribute("android:fillColor", argb(fill, paint))
            alpha(paint.fillOpacity * paint.opacity)?.let { path.setAttribute("android:fillAlpha", it) }
            if (paint.evenOdd) path.setAttribute("android:fillType", "evenOdd")
        }
        if (stroke != null) {
            path.setAttribute("android:strokeColor", argb(stroke, paint))
            path.setAttribute("android:strokeWidth", number(paint.strokeWidth))
            alpha(paint.strokeOpacity * paint.opacity)?.let { path.setAttribute("android:strokeAlpha", it) }
            if (paint.lineCap != "butt") path.setAttribute("android:strokeLineCap", paint.lineCap)
            if (paint.lineJoin != "miter") path.setAttribute("android:strokeLineJoin", paint.lineJoin)
            if (paint.miterLimit != 4.0) path.setAttribute("android:strokeMiterLimit", number(paint.miterLimit))
        }
        into.appendChild(path)
        drawn++
    }

    private fun alpha(value: Double): String? = value.coerceIn(0.0, 1.0).takeIf { it < 1.0 }?.let { number(it) }

    private fun argb(ink: Ink, paint: Paint): String {
        val value = when (ink) {
            is Ink.Solid -> ink.argb
            Ink.Current -> paint.color
        }
        return "#%08x".format(Locale.ROOT, value)
    }

    private fun rect(element: Element): String? {
        val x = element.length("x")
        val y = element.length("y")
        val width = element.length("width")
        val height = element.length("height")
        if (width <= 0 || height <= 0) return null
        val written = listOf("rx", "ry").map { side -> element.getAttribute(side).trim().takeIf { it.isNotEmpty() && it != "auto" } }
        var rx = written[0]?.let { length(it, "rx") } ?: written[1]?.let { length(it, "ry") } ?: 0.0
        var ry = written[1]?.let { length(it, "ry") } ?: rx
        rx = rx.coerceIn(0.0, width / 2)
        ry = ry.coerceIn(0.0, height / 2)
        if (rx == 0.0 || ry == 0.0) {
            return "M ${number(x)} ${number(y)} H ${number(x + width)} V ${number(y + height)} H ${number(x)} Z"
        }
        val arc = "A ${number(rx)} ${number(ry)} 0 0 1"
        return "M ${number(x + rx)} ${number(y)} H ${number(x + width - rx)} $arc ${number(x + width)} ${number(y + ry)} " +
            "V ${number(y + height - ry)} $arc ${number(x + width - rx)} ${number(y + height)} H ${number(x + rx)} " +
            "$arc ${number(x)} ${number(y + height - ry)} V ${number(y + ry)} $arc ${number(x + rx)} ${number(y)} Z"
    }

    private fun ellipse(cx: Double, cy: Double, radii: Pair<Double, Double>): String? {
        val (rx, ry) = radii
        if (rx <= 0 || ry <= 0) return null
        val arc = "A ${number(rx)} ${number(ry)} 0 1 0"
        return "M ${number(cx - rx)} ${number(cy)} $arc ${number(cx + rx)} ${number(cy)} $arc ${number(cx - rx)} ${number(cy)} Z"
    }

    private fun points(written: String, closed: Boolean): String? {
        val numbers = SVG_NUMBER.findAll(written).map { it.value.toDouble() }.toList()
        if (numbers.size % 2 != 0) refuse("has a polyline or polygon with an odd count of numbers in its points.")
        if (numbers.size < 4) return null
        val pairs = numbers.chunked(2).map { (x, y) -> "${number(x)} ${number(y)}" }
        return "M " + pairs.first() + pairs.drop(1).joinToString("") { " L $it" } + if (closed) " Z" else ""
    }

    /** Path data rewritten with every number spelled out and every command letter written, or null when it's empty. */
    private fun pathData(written: String): String? {
        val text = written.trim()
        if (text.isEmpty()) return null
        var at = 0
        fun skip() {
            while (at < text.length && (text[at].isWhitespace() || text[at] == ',')) at++
        }
        fun wrong(): Nothing = refuse(
            "has path data that can't be read near \"${text.substring(maxOf(0, at - 10), minOf(text.length, at + 10))}\".",
        )
        fun read(): Double {
            skip()
            val match = SVG_NUMBER.find(text, at)?.takeIf { it.range.first == at } ?: wrong()
            at = match.range.last + 1
            return match.value.toDouble()
        }
        fun flag(): Int {
            skip()
            if (at >= text.length || text[at] !in "01") wrong()
            return text[at++] - '0'
        }
        val segments = mutableListOf<String>()
        var command: Char? = null
        while (true) {
            skip()
            if (at >= text.length) break
            val next = text[at]
            if (next.isLetter()) {
                if (next.uppercaseChar() !in PATH_ARGUMENTS) wrong()
                if (command == null && next.uppercaseChar() != 'M') wrong()
                command = next
                at++
            } else {
                // More numbers repeat the command, a moveto's as a lineto; a closepath takes none.
                command = when (command) {
                    null, 'Z', 'z' -> wrong()
                    'M' -> 'L'
                    'm' -> 'l'
                    else -> command
                }
            }
            val letter = command
            val count = PATH_ARGUMENTS.getValue(letter.uppercaseChar())
            val values = (0 until count).map { index ->
                if (letter.uppercaseChar() == 'A' && (index == 3 || index == 4)) flag().toString() else number(read())
            }
            segments += (listOf(letter.toString()) + values).joinToString(" ")
        }
        return segments.joinToString(" ").takeIf { segments.isNotEmpty() }
    }

    private fun ink(value: String, element: String?, what: String): Ink? = when {
        value == "none" || value == "transparent" -> null
        value.equals("currentColor", ignoreCase = true) -> Ink.Current
        value.startsWith("url(") -> refuse("has a <$element> whose $what is a gradient or pattern, which this can't draw. Use plain colors.")
        else -> Ink.Solid(color(value, what))
    }

    /** A color as ARGB: #RGB, #RGBA, #RRGGBB, #RRGGBBAA, rgb() or rgba(), or a common name. */
    private fun color(value: String, what: String): Int {
        val text = value.lowercase(Locale.ROOT)
        fun unread(): Nothing = refuse("has a $what, \"$value\", that isn't a color it can read. Write colors as #RRGGBB.")
        if (text.startsWith("#")) {
            val hex = text.substring(1)
            if (!hex.all { it in "0123456789abcdef" }) unread()
            val full = when (hex.length) {
                3, 4 -> hex.map { "$it$it" }.joinToString("")
                6, 8 -> hex
                else -> unread()
            }
            val rgb = full.substring(0, 6).toInt(16)
            val alpha = if (full.length == 8) full.substring(6).toInt(16) else 0xff
            return (alpha shl 24) or rgb
        }
        val call = Regex("""rgba?\((.*)\)""").matchEntire(text)
        if (call != null) {
            val parts = call.groupValues[1].split(Regex("""[\s,/]+""")).filter { it.isNotEmpty() }
            if (parts.size !in 3..4) unread()
            val channels = parts.take(3).map { part ->
                val number = part.removeSuffix("%").toDoubleOrNull()?.takeIf { PatcherMath.isFinite(it) } ?: unread()
                Math.round((if (part.endsWith("%")) number * 2.55 else number).coerceIn(0.0, 255.0)).toInt()
            }
            val alpha = parts.getOrNull(3)?.let { Math.round(fraction(it, what) * 255).toInt() } ?: 0xff
            return (alpha shl 24) or (channels[0] shl 16) or (channels[1] shl 8) or channels[2]
        }
        return NAMED_COLORS[text]?.let { (0xff shl 24) or it } ?: unread()
    }

    /** A number from 0 to 1, or a percentage. */
    private fun fraction(value: String, what: String): Double {
        val number = value.removeSuffix("%").trim().toDoubleOrNull()?.takeIf { PatcherMath.isFinite(it) }
            ?: refuse("has a $what, \"$value\", that isn't a number.")
        return (if (value.endsWith("%")) number / 100 else number).coerceIn(0.0, 1.0)
    }

    private fun plainNumber(value: String, what: String): Double =
        value.toDoubleOrNull()?.takeIf { PatcherMath.isFinite(it) } ?: refuse("has a $what, \"$value\", that isn't a number.")

    /** A length in the SVG's own units, written plain or in px. */
    private fun length(value: String, what: String): Double =
        value.trim().removeSuffix("px").trim().toDoubleOrNull()?.takeIf { PatcherMath.isFinite(it) }
            ?: refuse("has a $what, \"$value\", that isn't a plain length. Write lengths in the SVG's own units.")

    private fun Element.length(name: String): Double = getAttribute(name).trim().takeIf { it.isNotEmpty() }?.let { length(it, name) } ?: 0.0

    /** A property as the element's style attribute sets it, else as its attribute of the same name, or null for neither or "inherit". */
    private fun Element.property(name: String): String? {
        val styled = getAttribute("style").split(';').firstNotNullOfOrNull { declaration ->
            val colon = declaration.indexOf(':')
            if (colon < 0 || declaration.substring(0, colon).trim().lowercase(Locale.ROOT) != name) {
                null
            } else {
                declaration.substring(colon + 1).replace("!important", "").trim()
            }
        }
        val value = (styled ?: getAttribute(name).trim()).takeIf { it.isNotEmpty() }
        return value?.takeIf { it != "inherit" }
    }

    /** [value] in seven significant digits, spelled out with no exponent. A number too large to draw is refused. */
    fun number(value: Double): String {
        if (!PatcherMath.isFinite(value)) refuse("has a number too large to draw.")
        val text = BigDecimal(value).round(MathContext(7)).stripTrailingZeros().toPlainString()
        return if (text == "-0") "0" else text
    }
}
