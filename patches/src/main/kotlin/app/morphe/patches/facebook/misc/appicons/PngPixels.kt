/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Icon picture's PNG work (#592): a PNG read into pixels, scaled into the adaptive icon's safe zone
 * at each screen density, and written back out as a PNG, with nothing past the JDK's zlib. Morphe
 * Manager patches on the phone, where there's no javax.imageio or java.awt to do it with.
 */

/** A picture's pixels as straight (not premultiplied) ARGB, row by row from the top left. */
internal class Pixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * A screen density Facebook ships its launcher icon's pictures for, by its folder's qualifier: the
 * pixels an adaptive icon's 108 dp [layer] takes there, and the 72 dp [safeZone] in its middle,
 * two thirds of it, that every home screen shape shows whole.
 */
internal class LauncherDensity(val qualifier: String, val layer: Int, val safeZone: Int)

/** mdpi to xxxhdpi, one dp being 1, 1.5, 2, 3 and 4 pixels. */
internal val LAUNCHER_DENSITIES = listOf(
    LauncherDensity("mdpi", 108, 72),
    LauncherDensity("hdpi", 162, 108),
    LauncherDensity("xhdpi", 216, 144),
    LauncherDensity("xxhdpi", 324, 216),
    LauncherDensity("xxxhdpi", 432, 288),
)

private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

private fun ByteArray.pngByte(at: Int) = this[at].toInt() and 0xff

private fun ByteArray.pngShort(at: Int) = (pngByte(at) shl 8) or pngByte(at + 1)

private fun ByteArray.pngInt(at: Int) = (pngShort(at) shl 16) or pngShort(at + 2)

/**
 * The pixels of [bytes], or null when [pngSize] refuses the file or a palette image names a color
 * past the end of its palette. Every bit depth and color type the PNG spec has is read, interlaced
 * or not, with a tRNS chunk's see-through colors. Sixteen-bit samples keep their high byte, and
 * gamma and color profile chunks are passed over.
 */
internal fun decodePng(bytes: ByteArray): Pixels? {
    val (width, height) = pngSize(bytes) ?: return null
    var depth = 0
    var color = 0
    var interlaced = false
    var palette = IntArray(0)
    var transparency: ByteArray? = null
    val data = ByteArrayOutputStream()
    var offset = SIGNATURE.size
    // pngSize has already checked every chunk's length and checksum and their order.
    chunks@ while (offset + 12 <= bytes.size) {
        val length = bytes.pngInt(offset)
        val at = offset + 8
        when (String(bytes, offset + 4, 4, Charsets.ISO_8859_1)) {
            "IHDR" -> {
                depth = bytes.pngByte(at + 8)
                color = bytes.pngByte(at + 9)
                interlaced = bytes.pngByte(at + 12) == 1
            }
            "PLTE" -> palette = IntArray(length / 3) { index ->
                val entry = at + index * 3
                (0xff shl 24) or (bytes.pngByte(entry) shl 16) or (bytes.pngByte(entry + 1) shl 8) or bytes.pngByte(entry + 2)
            }
            "tRNS" -> transparency = bytes.copyOfRange(at, at + length)
            "IDAT" -> data.write(bytes, at, length)
            "IEND" -> break@chunks
        }
        offset += 12 + length
    }
    val channels = when (color) {
        0, 3 -> 1
        4 -> 2
        2 -> 3
        else -> 4
    }
    val bitsPerPixel = channels * depth
    // A palette's alpha entries, or the one gray or RGB sample that is see-through. A tRNS chunk
    // of the wrong length for its color type is left out, as Android's decoder leaves it.
    val alphas = transparency
    if (color == 3 && alphas != null) {
        for (index in 0 until min(alphas.size, palette.size)) {
            palette[index] = (palette[index] and 0xffffff) or (alphas.pngByte(index) shl 24)
        }
    }
    val grayKey = if (color == 0 && alphas != null && alphas.size == 2) alphas.pngShort(0) else -1
    val rgbKey = if (color == 2 && alphas != null && alphas.size == 6) {
        Triple(alphas.pngShort(0), alphas.pngShort(2), alphas.pngShort(4))
    } else {
        null
    }

    fun sample(line: ByteArray, index: Int): Int = when (depth) {
        16 -> line.pngShort(index * 2)
        8 -> line.pngByte(index)
        else -> {
            val bit = index * depth
            (line.pngByte(bit ushr 3) ushr (8 - depth - (bit and 7))) and ((1 shl depth) - 1)
        }
    }

    fun eight(value: Int) = when (depth) {
        16 -> value ushr 8
        8 -> value
        else -> value * 255 / ((1 shl depth) - 1)
    }

    fun pixel(line: ByteArray, column: Int): Int? {
        val first = column * channels
        return when (color) {
            0 -> {
                val gray = sample(line, first)
                val value = eight(gray)
                ((if (gray == grayKey) 0 else 0xff) shl 24) or (value shl 16) or (value shl 8) or value
            }
            2 -> {
                val (r, g, b) = Triple(sample(line, first), sample(line, first + 1), sample(line, first + 2))
                val alpha = if (rgbKey != null && rgbKey == Triple(r, g, b)) 0 else 0xff
                (alpha shl 24) or (eight(r) shl 16) or (eight(g) shl 8) or eight(b)
            }
            3 -> palette.getOrNull(sample(line, first))
            4 -> {
                val value = eight(sample(line, first))
                (eight(sample(line, first + 1)) shl 24) or (value shl 16) or (value shl 8) or value
            }
            else -> (eight(sample(line, first + 3)) shl 24) or (eight(sample(line, first)) shl 16) or
                (eight(sample(line, first + 1)) shl 8) or eight(sample(line, first + 2))
        }
    }

    val argb = IntArray(width * height)
    // The Sub, Average and Paeth filters look this many bytes back: one pixel, or one byte below 8 bits.
    val stride = max(1, bitsPerPixel / 8)
    val passes = if (interlaced) ADAM7_PASSES else listOf(intArrayOf(0, 0, 1, 1))
    val inflater = Inflater()
    try {
        inflater.setInput(data.toByteArray())
        val filter = ByteArray(1)
        for ((x0, y0, dx, dy) in passes) {
            val columns = if (width > x0) (width - x0 + dx - 1) / dx else 0
            val rows = if (height > y0) (height - y0 + dy - 1) / dy else 0
            if (columns == 0 || rows == 0) continue
            val rowBytes = (columns * bitsPerPixel + 7) / 8
            var previous = ByteArray(rowBytes)
            var line = ByteArray(rowBytes)
            for (row in 0 until rows) {
                if (!inflater.fill(filter) || !inflater.fill(line) || !unfilter(filter[0].toInt(), line, previous, stride)) return null
                val y = y0 + row * dy
                for (column in 0 until columns) argb[y * width + x0 + column * dx] = pixel(line, column) ?: return null
                val done = previous
                previous = line
                line = done
            }
        }
    } catch (damaged: DataFormatException) {
        return null
    } finally {
        inflater.end()
    }
    return Pixels(width, height, argb)
}

/** Adam7's passes: the first column and row each one reads, and its steps across and down. */
private val ADAM7_PASSES = listOf(
    intArrayOf(0, 0, 8, 8), intArrayOf(4, 0, 8, 8), intArrayOf(0, 4, 4, 8), intArrayOf(2, 0, 4, 4),
    intArrayOf(0, 2, 2, 4), intArrayOf(1, 0, 2, 2), intArrayOf(0, 1, 1, 2),
)

/** Inflates exactly [target]'s size into it, false when the stream ends or stalls first. */
private fun Inflater.fill(target: ByteArray): Boolean {
    var at = 0
    while (at < target.size) {
        val count = inflate(target, at, target.size - at)
        if (count == 0 && (finished() || needsInput() || needsDictionary())) return false
        at += count
    }
    return true
}

/** Undoes a scanline's filter [type] in place, from the row above, [previous], already undone. */
private fun unfilter(type: Int, line: ByteArray, previous: ByteArray, stride: Int): Boolean {
    if (type !in 0..4) return false
    for (index in line.indices) {
        val raw = line.pngByte(index)
        val left = if (index >= stride) line.pngByte(index - stride) else 0
        val up = previous.pngByte(index)
        val upLeft = if (index >= stride) previous.pngByte(index - stride) else 0
        line[index] = (raw + predictor(type, left, up, upLeft)).toByte()
    }
    return true
}

private fun predictor(type: Int, left: Int, up: Int, upLeft: Int): Int = when (type) {
    1 -> left
    2 -> up
    3 -> (left + up) ushr 1
    4 -> {
        val estimate = left + up - upLeft
        val toLeft = abs(estimate - left)
        val toUp = abs(estimate - up)
        val toUpLeft = abs(estimate - upLeft)
        if (toLeft <= toUp && toLeft <= toUpLeft) left else if (toUp <= toUpLeft) up else upLeft
    }
    else -> 0
}

/**
 * [picture] scaled, its shape kept, to fit a [box] by [box] square, centered on a see-through
 * [canvas] by [canvas] picture. Shrinking averages the source pixels each new pixel covers by how
 * much of it they cover, and growing blends the nearest two each way. Both work on premultiplied
 * color, so a see-through edge doesn't darken.
 */
internal fun fitPicture(picture: Pixels, box: Int, canvas: Int): Pixels {
    val long = max(picture.width, picture.height)
    val width = max(1, (picture.width.toDouble() * box / long).roundToInt())
    val height = max(1, (picture.height.toDouble() * box / long).roundToInt())
    val across = taps(picture.width, width)
    val down = taps(picture.height, height)
    // Across first, every source row into the new width, four premultiplied channels a pixel.
    val rows = FloatArray(picture.height * width * 4)
    for (y in 0 until picture.height) {
        for (x in 0 until width) {
            var a = 0f
            var r = 0f
            var g = 0f
            var b = 0f
            val weights = across.weights[x]
            for (k in weights.indices) {
                val pixel = picture.argb[y * picture.width + across.first[x] + k]
                val alpha = (pixel ushr 24) * weights[k]
                a += alpha
                r += ((pixel ushr 16) and 0xff) * alpha
                g += ((pixel ushr 8) and 0xff) * alpha
                b += (pixel and 0xff) * alpha
            }
            val at = (y * width + x) * 4
            rows[at] = a
            rows[at + 1] = r
            rows[at + 2] = g
            rows[at + 3] = b
        }
    }
    val out = IntArray(canvas * canvas)
    val left = (canvas - width) / 2
    val top = (canvas - height) / 2
    for (y in 0 until height) {
        val weights = down.weights[y]
        for (x in 0 until width) {
            var a = 0f
            var r = 0f
            var g = 0f
            var b = 0f
            for (k in weights.indices) {
                val at = ((down.first[y] + k) * width + x) * 4
                a += rows[at] * weights[k]
                r += rows[at + 1] * weights[k]
                g += rows[at + 2] * weights[k]
                b += rows[at + 3] * weights[k]
            }
            val alpha = a.roundToInt().coerceIn(0, 255)
            out[(top + y) * canvas + left + x] = if (alpha == 0) 0 else {
                fun channel(sum: Float) = (sum / a).roundToInt().coerceIn(0, 255)
                (alpha shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
            }
        }
    }
    return Pixels(canvas, canvas, out)
}

/** Each new pixel's first source pixel and the weights of it and the ones after, summing to one. */
private class Taps(val first: IntArray, val weights: Array<FloatArray>)

private fun taps(from: Int, to: Int): Taps {
    val scale = to.toDouble() / from
    val first = IntArray(to)
    val weights = Array(to) { index ->
        val raw = if (scale < 1) {
            // The stretch of source pixels this one covers, each weighted by the part of it inside.
            val start = index / scale
            val end = (index + 1) / scale
            val low = floor(start).toInt()
            val high = min(from - 1, ceil(end).toInt() - 1)
            first[index] = low
            DoubleArray(high - low + 1) { k -> min(end, low + k + 1.0) - max(start, low + k.toDouble()) }
        } else {
            val center = (index + 0.5) / scale - 0.5
            val low = floor(center).toInt()
            val part = center - low
            when {
                low < 0 -> doubleArrayOf(1.0).also { first[index] = 0 }
                low >= from - 1 -> doubleArrayOf(1.0).also { first[index] = from - 1 }
                else -> doubleArrayOf(1 - part, part).also { first[index] = low }
            }
        }
        val sum = raw.sum()
        FloatArray(raw.size) { (raw[it] / sum).toFloat() }
    }
    return Taps(first, weights)
}

/**
 * [pixels] as an 8-bit RGBA PNG. Each row takes the filter whose bytes come out smallest in
 * absolute value, the usual guess at what packs best, and the image data goes in one chunk.
 */
internal fun encodePng(pixels: Pixels): ByteArray {
    val rowBytes = pixels.width * 4
    val raw = ByteArray((rowBytes + 1) * pixels.height)
    var previous = ByteArray(rowBytes)
    var line = ByteArray(rowBytes)
    val filtered = Array(5) { ByteArray(rowBytes) }
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) {
            val pixel = pixels.argb[y * pixels.width + x]
            line[x * 4] = (pixel ushr 16).toByte()
            line[x * 4 + 1] = (pixel ushr 8).toByte()
            line[x * 4 + 2] = pixel.toByte()
            line[x * 4 + 3] = (pixel ushr 24).toByte()
        }
        var best = 0
        var bestScore = Long.MAX_VALUE
        for (type in 0..4) {
            val out = filtered[type]
            var score = 0L
            for (index in 0 until rowBytes) {
                val left = if (index >= 4) line.pngByte(index - 4) else 0
                val upLeft = if (index >= 4) previous.pngByte(index - 4) else 0
                val value = (line.pngByte(index) - predictor(type, left, previous.pngByte(index), upLeft)).toByte()
                out[index] = value
                score += abs(value.toInt())
            }
            if (score < bestScore) {
                best = type
                bestScore = score
            }
        }
        val at = y * (rowBytes + 1)
        raw[at] = best.toByte()
        System.arraycopy(filtered[best], 0, raw, at + 1, rowBytes)
        val done = previous
        previous = line
        line = done
    }
    val deflater = Deflater(Deflater.BEST_COMPRESSION)
    val compressed = ByteArrayOutputStream()
    try {
        deflater.setInput(raw)
        deflater.finish()
        val buffer = ByteArray(64 * 1024)
        while (!deflater.finished()) compressed.write(buffer, 0, deflater.deflate(buffer))
    } finally {
        deflater.end()
    }
    val header = ByteArray(13).also {
        it.putPngInt(0, pixels.width)
        it.putPngInt(4, pixels.height)
        it[8] = 8
        it[9] = 6
    }
    return ByteArrayOutputStream().apply {
        write(SIGNATURE)
        writeChunk("IHDR", header)
        writeChunk("IDAT", compressed.toByteArray())
        writeChunk("IEND", ByteArray(0))
    }.toByteArray()
}

private fun ByteArray.putPngInt(at: Int, value: Int) {
    for (k in 0..3) this[at + k] = (value ushr (24 - 8 * k)).toByte()
}

private fun ByteArrayOutputStream.writeChunk(type: String, data: ByteArray) {
    val body = type.toByteArray(Charsets.ISO_8859_1) + data
    val numbers = ByteArray(8)
    numbers.putPngInt(0, data.size)
    numbers.putPngInt(4, CRC32().apply { update(body) }.value.toInt())
    write(numbers, 0, 4)
    write(body)
    write(numbers, 4, 4)
}
