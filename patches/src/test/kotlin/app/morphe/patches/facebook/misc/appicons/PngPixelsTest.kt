/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Icon picture's PNG reader, scaler and writer (#592), checked against the JDK's own PNG codec,
 * which the patch can't use on a phone but a test can.
 */
class PngPixelsTest {
    @Test
    fun `it reads what ImageIO writes, interlaced too`() {
        val types = listOf(
            BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_BYTE_INDEXED, BufferedImage.TYPE_BYTE_BINARY,
        )
        for (type in types) for ((width, height) in listOf(1 to 1, 3 to 5, 9 to 9, 37 to 21)) for (interlaced in listOf(false, true)) {
            val image = BufferedImage(width, height, type)
            for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, x * 7919 + y * 104729 + (x * 37 shl 24))
            val case = "type $type, $width by $height, interlaced $interlaced"
            val pixels = decodePng(encode(image, interlaced))
            assertNotNull(case, pixels)
            assertEquals(case, width to height, pixels!!.width to pixels.height)
            assertArrayEquals(case, image.getRGB(0, 0, width, height, null, 0, width), pixels.argb)
        }
    }

    @Test
    fun `gray, sixteen-bit and see-through PNGs read as Android draws them`() {
        // Two gray pixels a byte apart at 16 bits: only the high byte counts.
        val gray16 = png(2, 1, 16, 0, byteArrayOf(0, 0x12, 0x34, 0xab.toByte(), 0xcd.toByte()))
        assertArrayEquals(intArrayOf(0xff121212.toInt(), 0xffababab.toInt()), decodePng(gray16)!!.argb)
        // Four 2-bit grays in one byte, 0 to 3, spread over 0 to 255, with gray 1 see-through.
        val gray2 = png(4, 1, 2, 0, byteArrayOf(0, 0b00011011), chunk("tRNS", byteArrayOf(0, 1)))
        assertArrayEquals(
            intArrayOf(0xff000000.toInt(), 0x00555555, 0xffaaaaaa.toInt(), 0xffffffff.toInt()),
            decodePng(gray2)!!.argb,
        )
        val grayAlpha = png(1, 1, 8, 4, byteArrayOf(0, 0x40, 0x80.toByte()))
        assertArrayEquals(intArrayOf(0x80404040.toInt()), decodePng(grayAlpha)!!.argb)
        // A key color in a 16-bit RGB picture.
        val rgb16 = png(
            2, 1, 16, 2, byteArrayOf(0, 1, 2, 3, 4, 5, 6, 0x10, 0, 0x20, 0, 0x30, 0),
            chunk("tRNS", byteArrayOf(1, 2, 3, 4, 5, 6)),
        )
        assertArrayEquals(intArrayOf(0x00010305, 0xff102030.toInt()), decodePng(rgb16)!!.argb)
        // A palette with a see-through first color and a second color the tRNS chunk leaves opaque.
        val palette = chunk("PLTE", byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66))
        val indexed = png(2, 1, 8, 3, byteArrayOf(0, 0, 1), palette, chunk("tRNS", byteArrayOf(0x40)))
        assertArrayEquals(intArrayOf(0x40112233, 0xff445566.toInt()), decodePng(indexed)!!.argb)
        assertNull("a color past the palette's end", decodePng(png(1, 1, 8, 3, byteArrayOf(0, 2), palette)))
        assertNull("not a PNG", decodePng("<svg/>".toByteArray()))
    }

    @Test
    fun `what it writes, ImageIO reads back pixel for pixel`() {
        val width = 37
        val height = 21
        val argb = IntArray(width * height) { index -> index * 2654435761L.toInt() }
        val bytes = encodePng(Pixels(width, height, argb))
        val read = ImageIO.read(bytes.inputStream())
        assertEquals(width to height, read.width to read.height)
        assertArrayEquals(argb, read.getRGB(0, 0, width, height, null, 0, width))
        assertArrayEquals(argb, decodePng(bytes)!!.argb)
        assertEquals(width to height, pngSize(bytes))
    }

    @Test
    fun `a picture is fitted in the middle, its shape kept, with nothing around it`() {
        val red = Pixels(200, 100, IntArray(200 * 100) { 0xffff0000.toInt() })
        val fitted = fitPicture(red, 72, 108)
        assertEquals(108 to 108, fitted.width to fitted.height)
        for (y in 0 until 108) for (x in 0 until 108) {
            val inside = x in 18 until 90 && y in 36 until 72
            assertEquals("$x, $y", if (inside) 0xffff0000.toInt() else 0, fitted.argb[y * 108 + x])
        }
        // Grown, not only shrunk.
        val small = fitPicture(Pixels(3, 3, IntArray(9) { 0xff00ff00.toInt() }), 288, 432)
        assertEquals(0xff00ff00.toInt(), small.argb[216 * 432 + 216])
        assertEquals(0xff00ff00.toInt(), small.argb[72 * 432 + 72])
        assertEquals(0, small.argb[71 * 432 + 71])
    }

    @Test
    fun `a see-through edge keeps its color instead of going dark`() {
        // White beside see-through black: shrunk by half, each new pixel is half white, not gray.
        val edge = Pixels(4, 1, intArrayOf(0xffffffff.toInt(), 0, 0xffffffff.toInt(), 0))
        val shrunk = fitPicture(edge, 2, 2)
        for (pixel in shrunk.argb.copyOfRange(0, 2)) {
            assertEquals(Integer.toHexString(pixel), 0xffffff, pixel and 0xffffff)
            assertTrue(Integer.toHexString(pixel), (pixel ushr 24) in 127..128)
        }
    }

    private fun encode(image: BufferedImage, interlaced: Boolean): ByteArray = ByteArrayOutputStream().also { out ->
        val writer = ImageIO.getImageWritersByFormatName("png").next()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val param = writer.defaultWriteParam
                param.progressiveMode = if (interlaced) ImageWriteParam.MODE_DEFAULT else ImageWriteParam.MODE_DISABLED
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
    }.toByteArray()

    /** A PNG of [scanlines] as they are (filter bytes included), with [extra] chunks before the image data. */
    private fun png(width: Int, height: Int, depth: Int, color: Int, scanlines: ByteArray, vararg extra: ByteArray): ByteArray {
        val header = chunk(
            "IHDR",
            ByteBuffer.allocate(13).putInt(width).putInt(height).put(byteArrayOf(depth.toByte(), color.toByte(), 0, 0, 0)).array(),
        )
        val data = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(scanlines) } }.toByteArray()
        return SIGNATURE + header + extra.fold(ByteArray(0)) { all, part -> all + part } + chunk("IDAT", data) + chunk("IEND", ByteArray(0))
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray(Charsets.ISO_8859_1) + data
        val crc = CRC32().apply { update(body) }.value.toInt()
        return ByteBuffer.allocate(4).putInt(data.size).array() + body + ByteBuffer.allocate(4).putInt(crc).array()
    }

    private companion object {
        val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    }
}
