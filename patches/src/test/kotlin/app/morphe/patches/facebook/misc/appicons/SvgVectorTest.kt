/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Icon picture's SVG reader (#592): an SVG of plain shapes becomes the vector drawable that draws
 * the same thing in the icon's safe zone, and anything else is refused by name.
 */
class SvgVectorTest {
    private class Refused(message: String) : RuntimeException(message)

    private fun vector(svg: String): Document = svgForeground(svg.toByteArray()) { throw Refused(it) }

    private fun refusal(svg: String): String = try {
        vector(svg)
        fail("drawn: $svg")
        throw AssertionError()
    } catch (refused: Refused) {
        refused.message!!
    }

    private fun svg(body: String, root: String = """viewBox="0 0 24 24"""") =
        """<svg xmlns="http://www.w3.org/2000/svg" xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape" $root>$body</svg>"""

    private fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun Document.paths(): List<Element> =
        documentElement.getElementsByTagName("path").let { list -> (0 until list.length).map { list.item(it) as Element } }

    @Test
    fun `the view box fills the safe zone in the middle of the layer, clipped to it`() {
        val square = vector(svg("""<path d="M0 0h24v24z"/>""")).documentElement
        assertEquals("vector", square.tagName)
        assertEquals("108dp", square.getAttribute("android:width"))
        assertEquals("108dp", square.getAttribute("android:height"))
        // 24 units over the 72 dp safe zone makes the 108 dp layer 36 units, with 6 on each side.
        assertEquals("36", square.getAttribute("android:viewportWidth"))
        assertEquals("36", square.getAttribute("android:viewportHeight"))
        val frame = square.children().single()
        assertEquals("group", frame.tagName)
        assertEquals("6", frame.getAttribute("android:translateX"))
        assertEquals("6", frame.getAttribute("android:translateY"))
        val clip = frame.children().first()
        assertEquals("clip-path", clip.tagName)
        assertEquals("M 0 0 h 24 v 24 h -24 Z", clip.getAttribute("android:pathData"))

        // A wide view box off the origin: its longer side fills the zone and it's centered both ways.
        val wide = vector(svg("""<rect x="10" y="20" width="48" height="24"/>""", """viewBox="10 20 48 24"""")).documentElement
        assertEquals("72", wide.getAttribute("android:viewportWidth"))
        val wideFrame = wide.children().single()
        assertEquals("2", wideFrame.getAttribute("android:translateX"))
        assertEquals("4", wideFrame.getAttribute("android:translateY"))

        // No view box: the width and height make one, in their units.
        val sized = vector(svg("""<path d="M0 0h1v1z"/>""", """width="1in" height="48px"""")).documentElement
        assertEquals("144", sized.getAttribute("android:viewportWidth"))
    }

    @Test
    fun `shapes, colors and transforms come out as a vector drawable draws them`() {
        val drawn = vector(
            svg(
                """
                <title>Logo</title>
                <defs><linearGradient id="unused"/></defs>
                <inkscape:notes>An editor's own element</inkscape:notes>
                <g fill="#123" stroke="none" transform="translate(1,2) scale(2)">
                    <path d="M10-5l2,3.5e1 .5.5zM1 1 2 2" inkscape:label="kept out"/>
                    <rect width="4" height="2" rx="1" style="fill: rgb(255, 0, 0); fill-opacity: 50%"/>
                </g>
                <circle cx="12" cy="12" r="3" fill="currentColor" color="#00ff00" fill-rule="evenodd"/>
                <polygon points="0,0 4,0 4,4" fill="none" stroke="navy" stroke-width="2" stroke-linecap="round"/>
                <line x1="0" y1="0" x2="5" y2="5" stroke="#ff000080"/>
                <g transform="matrix(0 2 -2 0 5 6)" opacity="1"><path d="M0 0H1V1Z" opacity="0.25"/></g>
                <path d="M0 0h1" display="none"/>
                <g visibility="hidden"><path d="M0 0h2v2z"/><path d="M0 0h3v3z" visibility="visible"/></g>
                <path d="M0 0a5 5 0 1 0 10 0" fill="#fff"/>
                """,
            ),
        )
        val paths = drawn.paths()
        assertEquals(8, paths.size)

        val (normalized, rounded, circle, polygon, line) = paths
        val (turned, shown, arc) = paths.drop(5)
        assertEquals("M 10 -5 l 2 35 l 0.5 0.5 z M 1 1 L 2 2", normalized.getAttribute("android:pathData"))
        assertEquals("#ff112233", normalized.getAttribute("android:fillColor"))
        assertFalse(normalized.hasAttribute("android:strokeColor"))
        assertFalse("other vocabularies stay out", normalized.hasAttribute("inkscape:label"))
        val translate = normalized.parentNode.parentNode as Element
        assertEquals("1", translate.getAttribute("android:translateX"))
        assertEquals("2", translate.getAttribute("android:translateY"))
        assertEquals("2", (normalized.parentNode as Element).getAttribute("android:scaleY"))

        assertTrue(rounded.getAttribute("android:pathData").startsWith("M 1 0 H 3 A 1 1 0 0 1 4 1 V 1 A 1 1 0 0 1 3 2"))
        assertEquals("#ffff0000", rounded.getAttribute("android:fillColor"))
        assertEquals("0.5", rounded.getAttribute("android:fillAlpha"))

        assertEquals("M 9 12 A 3 3 0 1 0 15 12 A 3 3 0 1 0 9 12 Z", circle.getAttribute("android:pathData"))
        assertEquals("#ff00ff00", circle.getAttribute("android:fillColor"))
        assertEquals("evenOdd", circle.getAttribute("android:fillType"))

        assertEquals("M 0 0 L 4 0 L 4 4 Z", polygon.getAttribute("android:pathData"))
        assertFalse(polygon.hasAttribute("android:fillColor"))
        assertEquals("#ff000080", polygon.getAttribute("android:strokeColor"))
        assertEquals("2", polygon.getAttribute("android:strokeWidth"))
        assertEquals("round", polygon.getAttribute("android:strokeLineCap"))

        assertFalse("a line has no fill", line.hasAttribute("android:fillColor"))
        assertEquals("#80ff0000", line.getAttribute("android:strokeColor"))

        val matrix = turned.parentNode as Element
        assertEquals("90", matrix.getAttribute("android:rotation"))
        assertEquals("2", matrix.getAttribute("android:scaleX"))
        assertEquals("2", matrix.getAttribute("android:scaleY"))
        assertEquals("5", matrix.getAttribute("android:translateX"))
        assertEquals("0.25", turned.getAttribute("android:fillAlpha"))

        assertEquals("M 0 0 h 3 v 3 z", shown.getAttribute("android:pathData"))
        assertEquals("M 0 0 a 5 5 0 1 0 10 0", arc.getAttribute("android:pathData"))
        assertEquals("#ffffffff", arc.getAttribute("android:fillColor"))
    }

    @Test
    fun `an editor's DOCTYPE is read without fetching anything`() {
        val illustrator = """<?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd">
            ${svg("""<path d="M0 0h24v24z"/>""")}"""
        assertEquals(1, vector(illustrator).paths().size)
        val outside = """<?xml version="1.0"?>
            <!DOCTYPE svg [<!ENTITY secret SYSTEM "file:///nowhere/secret.txt">]>
            ${svg("""<title>&secret;</title><path d="M0 0h24v24z"/>""")}"""
        assertEquals(1, vector(outside).paths().size)
    }

    @Test
    fun `anything a vector drawable can't draw the same way is refused by name`() {
        val cases = mapOf(
            svg("""<text x="0" y="10">Hi</text>""") to "has text in it, which a vector drawable can't draw. Turn the text into shapes",
            svg("""<image href="photo.png" width="24" height="24"/>""") to "has a picture inside it (an <image>)",
            svg("""<path d="M0 0h24v24z" fill="url(#shade)"/>""") to "has a <path> whose fill is a gradient or pattern",
            svg("""<path d="M0 0h24v24z" style="stroke:url(#shade)"/>""") to "has a <path> whose stroke is a gradient or pattern",
            svg("""<style>.a { fill: red }</style><path class="a" d="M0 0h24v24z"/>""") to "styles its shapes from a <style> sheet",
            svg("""<g mask="url(#m)"><path d="M0 0h24v24z"/></g>""") to "has a <g> with a mask",
            svg("""<path d="M0 0h24v24z" clip-path="url(#c)"/>""") to "has a <path> with a clip-path",
            svg("""<path d="M0 0h24v24z" style="filter: url(#blur)"/>""") to "has a <path> with a filter",
            svg("""<path d="M0 0h24" stroke="#000" stroke-dasharray="2 1"/>""") to "has dashed lines",
            svg("""<path d="M0 0h24v24z" transform="skewX(20)"/>""") to "has a <path> whose transform slants it",
            svg("""<path d="M0 0h24v24z" transform="matrix(1 0 1 1 0 0)"/>""") to "has a <path> whose transform slants it",
            svg("""<g opacity="0.5"><path d="M0 0h24v24z"/></g>""") to "has a <g> with an opacity",
            svg("""<path d="M0 0h24v24z" stroke="#000" opacity="0.5"/>""") to "with a fill, a stroke and an opacity",
            svg("""<use href="#a"/>""") to "has a <use>, which a vector drawable can't draw.",
            svg("""<svg><path d="M0 0h24v24z"/></svg>""") to "has an <svg> inside it",
            svg("""<path d="M0 0 L x"/>""") to "has path data that can't be read near",
            svg("""<path d="L0 0"/>""") to "has path data that can't be read near",
            svg("""<path d="M0 0h1" stroke-width="10%"/>""") to "has a stroke-width, \"10%\", that isn't a plain length",
            svg("""<rect width="2mm" height="2"/>""") to "has a width, \"2mm\", that isn't a plain length",
            svg("""<path d="M0 0h1" fill="hotpink"/>""") to "has a fill, \"hotpink\", that isn't a color it can read",
            svg("""<path d="M0 0h1" transform="rotate(1 2)"/>""") to "whose transform, \"rotate(1 2)\", can't be read",
            svg("""<path d="M0 0h1e999"/>""") to "has a number too large to draw.",
            svg("""<path d="M0 0h24v24z" fill="none"/>""") to "draws nothing a vector drawable can show.",
            svg("") to "draws nothing a vector drawable can show.",
            svg("""<path d="M0 0h24v24z"/>""", "") to "has no viewBox, and its width, \"\", isn't a size it can read",
            svg("""<path d="M0 0h24v24z"/>""", """viewBox="0 0 24"""") to "has a viewBox, \"0 0 24\", that isn't four numbers.",
            svg("""<path d="M0 0h24v24z"/>""", """viewBox="0 0 24 24" transform="scale(2)"""") to "has a transform on the <svg> element itself",
            svg("""<path d="M0 0h24v24z"/>""", """viewBox="0 0 24 24" opacity="0.5"""") to "has a <svg> with an opacity",
            "<svg><path d=\"M0 0h1\"></svg>" to "isn't well-formed XML",
            """<html xmlns="http://www.w3.org/1999/xhtml"/>""" to "doesn't start with an <svg> element.",
            svg("<g>".repeat(70) + """<path d="M0 0h1v1z"/>""" + "</g>".repeat(70)) to "has groups nested more than 64 deep.",
        )
        for ((svg, reason) in cases) {
            val message = refusal(svg)
            assertTrue("\"$message\" for $svg", message.contains(reason))
        }
        assertTrue(refusal(svg("x".repeat(MAX_SVG_BYTES))).contains("is larger than 1 MB"))
    }

    @Test
    fun `only a file that starts like XML is taken for an SVG`() {
        assertTrue(looksLikeXml("<svg/>".toByteArray()))
        assertTrue(looksLikeXml(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + "\n  <?xml?>".toByteArray()))
        assertFalse(looksLikeXml("GIF89a".toByteArray()))
        assertFalse(looksLikeXml(ByteArray(0)))
        assertFalse(looksLikeXml("   ".toByteArray()))
    }
}
