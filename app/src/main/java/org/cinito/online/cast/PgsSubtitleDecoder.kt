package org.cinito.online.cast

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Blu-ray PGS (`S_HDMV/PGS`) subtitle decoder + indexed-PNG encoder.
 *
 * Stateful per subtitle track: accumulates PCS/PDS/ODS segments across one or more MKV blocks
 * and emits compact indexed PNG data URLs (`data:image/png;base64,...`, typically 1–5 KB) on END
 * segments, plus clear markers when a PCS carries 0 composition objects.
 */
internal class PgsSubtitleDecoder(
    private val trackIndex: Int,
) {
    private data class PaletteColor(val r: Int, val g: Int, val b: Int, val a: Int)
    private data class CompObj(val objectId: Int, val x: Int, val y: Int)
    private data class DecodedBitmap(val width: Int, val height: Int, val pixels: ByteArray)

    private class OdsAssembly(
        var width: Int = 0,
        var height: Int = 0,
        val rle: ByteArrayOutputStream = ByteArrayOutputStream(),
    )

    private val palettes = HashMap<Int, Array<PaletteColor>>()
    private val odsInProgress = HashMap<Int, OdsAssembly>()
    private val decodedObjects = HashMap<Int, DecodedBitmap>()
    private var activePaletteId: Int = 0
    private var pendingObjects: List<CompObj> = emptyList()
    private var pendingPtsMs: Long = -1L
    private var pendingIsClear: Boolean = false

    fun feedBlock(payload: ByteArray, offset: Int, length: Int, ptsMs: Long): List<LiveSubtitleCue> {
        val out = mutableListOf<LiveSubtitleCue>()
        var pos = offset
        val end = offset + length
        while (pos + 3 <= end) {
            val segType = payload[pos].toInt() and 0xFF
            val segLen = ((payload[pos + 1].toInt() and 0xFF) shl 8) or (payload[pos + 2].toInt() and 0xFF)
            pos += 3
            if (pos + segLen > end) break
            when (segType) {
                SEG_PDS -> parsePds(payload, pos, segLen)
                SEG_ODS -> parseOds(payload, pos, segLen)
                SEG_PCS -> parsePcs(payload, pos, segLen, ptsMs)
                SEG_WDS -> Unit // Window definition not required for cropped overlay
                SEG_END -> {
                    flushDisplaySet(ptsMs)?.let { out += it }
                }
                else -> break
            }
            pos += segLen
        }
        return out
    }

    private fun parsePds(data: ByteArray, off: Int, len: Int) {
        if (len < 2) return
        val paletteId = data[off].toInt() and 0xFF
        val pal = palettes.getOrPut(paletteId) {
            Array(256) { PaletteColor(0, 0, 0, 0) }
        }
        var p = off + 2
        val end = off + len
        while (p + 5 <= end) {
            val id = data[p].toInt() and 0xFF
            val yVal = (data[p + 1].toInt() and 0xFF) - 16
            val cr = (data[p + 2].toInt() and 0xFF) - 128
            val cb = (data[p + 3].toInt() and 0xFF) - 128
            val alpha = data[p + 4].toInt() and 0xFF
            val y = yVal.coerceAtLeast(0)
            val r = (1.164 * y + 1.793 * cr).roundToInt().coerceIn(0, 255)
            val g = (1.164 * y - 0.213 * cb - 0.533 * cr).roundToInt().coerceIn(0, 255)
            val b = (1.164 * y + 2.112 * cb).roundToInt().coerceIn(0, 255)
            pal[id] = PaletteColor(r, g, b, alpha)
            p += 5
        }
    }

    private fun parseOds(data: ByteArray, off: Int, len: Int) {
        if (len < 4) return
        val objectId = ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)
        val seqFlag = data[off + 3].toInt() and 0xFF
        val isFirst = (seqFlag and 0x80) != 0
        val isLast = (seqFlag and 0x40) != 0

        val asm = if (isFirst) {
            if (len < 11) return
            val w = ((data[off + 7].toInt() and 0xFF) shl 8) or (data[off + 8].toInt() and 0xFF)
            val h = ((data[off + 9].toInt() and 0xFF) shl 8) or (data[off + 10].toInt() and 0xFF)
            if (w !in 1..MAX_DIM || h !in 1..MAX_DIM || w.toLong() * h > MAX_PIXELS) return
            OdsAssembly(width = w, height = h).also {
                it.rle.write(data, off + 11, len - 11)
                odsInProgress[objectId] = it
            }
        } else {
            val existing = odsInProgress[objectId] ?: return
            if (existing.rle.size() + (len - 4) > MAX_RLE_BYTES) {
                odsInProgress.remove(objectId)
                return
            }
            existing.rle.write(data, off + 4, len - 4)
            existing
        }

        if (isLast) {
            odsInProgress.remove(objectId)
            val pixels = decodeRle(asm.rle.toByteArray(), asm.width, asm.height)
            decodedObjects[objectId] = DecodedBitmap(asm.width, asm.height, pixels)
        }
    }

    private fun parsePcs(data: ByteArray, off: Int, len: Int, ptsMs: Long) {
        if (len < 11) return
        val compState = data[off + 7].toInt() and 0xFF
        if (compState == 0x80) {
            // Epoch Start: reset stale objects
            odsInProgress.clear()
            decodedObjects.clear()
        }
        activePaletteId = data[off + 9].toInt() and 0xFF
        val objCount = data[off + 10].toInt() and 0xFF
        pendingPtsMs = ptsMs
        if (objCount == 0) {
            pendingObjects = emptyList()
            pendingIsClear = true
            return
        }
        pendingIsClear = false
        val objs = ArrayList<CompObj>(objCount)
        var p = off + 11
        val end = off + len
        for (k in 0 until objCount) {
            if (p + 8 > end) break
            val objId = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
            val croppedFlag = data[p + 3].toInt() and 0xFF
            val x = ((data[p + 4].toInt() and 0xFF) shl 8) or (data[p + 5].toInt() and 0xFF)
            val y = ((data[p + 6].toInt() and 0xFF) shl 8) or (data[p + 7].toInt() and 0xFF)
            objs += CompObj(objId, x, y)
            p += if ((croppedFlag and 0x80) != 0) 16 else 8
        }
        pendingObjects = objs
    }

    private fun flushDisplaySet(fallbackPtsMs: Long): LiveSubtitleCue? {
        val pts = if (pendingPtsMs >= 0L) pendingPtsMs else fallbackPtsMs
        if (pendingIsClear) {
            pendingIsClear = false
            pendingObjects = emptyList()
            return LiveSubtitleCue(
                trackIndex = trackIndex,
                startMs = pts,
                endMs = pts,
                text = "",
                isClear = true,
            )
        }
        if (pendingObjects.isEmpty()) return null
        val palette = palettes[activePaletteId] ?: return null
        val drawables = pendingObjects.mapNotNull { obj ->
            val bmp = decodedObjects[obj.objectId] ?: return@mapNotNull null
            obj to bmp
        }
        if (drawables.isEmpty()) return null

        val minX = drawables.minOf { it.first.x }
        val minY = drawables.minOf { it.first.y }
        val maxX = drawables.maxOf { it.first.x + it.second.width }
        val maxY = drawables.maxOf { it.first.y + it.second.height }
        val outW = (maxX - minX).coerceIn(1, MAX_DIM)
        val outH = (maxY - minY).coerceIn(1, MAX_DIM)
        if (outW.toLong() * outH > MAX_PIXELS) return null

        // Find a transparent palette index to fill background
        val bgIdx = palette.indexOfFirst { it.a == 0 }.let { if (it >= 0) it else 0xFF }.toByte()
        val canvas = ByteArray(outW * outH) { bgIdx }
        for ((obj, bmp) in drawables) {
            val dx = obj.x - minX
            val dy = obj.y - minY
            for (row in 0 until bmp.height) {
                val dstY = dy + row
                if (dstY !in 0 until outH) continue
                val srcRow = row * bmp.width
                val dstRow = dstY * outW
                for (col in 0 until bmp.width) {
                    val dstX = dx + col
                    if (dstX !in 0 until outW) continue
                    val px = bmp.pixels[srcRow + col]
                    if (palette[px.toInt() and 0xFF].a > 0) {
                        canvas[dstRow + dstX] = px
                    }
                }
            }
        }

        val pngBytes = encodeIndexedPng(outW, outH, canvas, palette)
        val b64 = Base64.getEncoder().encodeToString(pngBytes)
        pendingObjects = emptyList()
        return LiveSubtitleCue(
            trackIndex = trackIndex,
            startMs = pts,
            endMs = pts + DEFAULT_PGS_MAX_DURATION_MS,
            text = "",
            imageDataUrl = "data:image/png;base64,$b64",
        )
    }

    private fun decodeRle(rle: ByteArray, width: Int, height: Int): ByteArray {
        val pixels = ByteArray(width * height)
        var x = 0
        var y = 0
        var i = 0
        val n = rle.size
        while (i < n && y < height) {
            val b = rle[i++].toInt() and 0xFF
            if (b != 0) {
                if (x < width) pixels[y * width + x] = b.toByte()
                x++
            } else {
                if (i >= n) break
                val f = rle[i++].toInt() and 0xFF
                if (f == 0) {
                    x = 0
                    y++
                    continue
                }
                val mode = f and 0xC0
                val count: Int
                val color: Byte
                when (mode) {
                    0x00 -> {
                        count = f and 0x3F
                        color = 0
                    }
                    0x40 -> {
                        if (i >= n) break
                        count = ((f and 0x3F) shl 8) or (rle[i++].toInt() and 0xFF)
                        color = 0
                    }
                    0x80 -> {
                        if (i >= n) break
                        count = f and 0x3F
                        color = rle[i++]
                    }
                    else -> {
                        if (i + 1 >= n) break
                        count = ((f and 0x3F) shl 8) or (rle[i++].toInt() and 0xFF)
                        color = rle[i++]
                    }
                }
                val rowOff = y * width
                val drawCount = minOf(count, (width - x).coerceAtLeast(0))
                for (k in 0 until drawCount) {
                    pixels[rowOff + x + k] = color
                }
                x += count
            }
        }
        return pixels
    }

    private fun encodeIndexedPng(
        width: Int,
        height: Int,
        pixels: ByteArray,
        palette: Array<PaletteColor>,
    ): ByteArray {
        val out = ByteArrayOutputStream(2048)
        // PNG signature
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        // IHDR: width(4), height(4), bitDepth=8, colorType=3 (indexed), comp=0, filter=0, interlace=0
        val ihdr = ByteArray(13)
        writeIntBe(ihdr, 0, width)
        writeIntBe(ihdr, 4, height)
        ihdr[8] = 8
        ihdr[9] = 3
        writeChunk(out, "IHDR", ihdr)

        // PLTE (256 * 3 bytes) & tRNS (256 bytes)
        val plte = ByteArray(256 * 3)
        val trns = ByteArray(256)
        for (i in 0 until 256) {
            val c = palette[i]
            plte[i * 3] = c.r.toByte()
            plte[i * 3 + 1] = c.g.toByte()
            plte[i * 3 + 2] = c.b.toByte()
            trns[i] = c.a.toByte()
        }
        writeChunk(out, "PLTE", plte)
        writeChunk(out, "tRNS", trns)

        // IDAT: each scanline prefixed with filter byte 0
        val raw = ByteArray(height * (width + 1))
        for (row in 0 until height) {
            val dst = row * (width + 1)
            raw[dst] = 0
            System.arraycopy(pixels, row * width, raw, dst + 1, width)
        }
        val compressed = ByteArrayOutputStream(1024)
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            deflater.setInput(raw)
            deflater.finish()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                compressed.write(buf, 0, n)
            }
        } finally {
            deflater.end()
        }
        writeChunk(out, "IDAT", compressed.toByteArray())
        writeChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val lenBytes = ByteArray(4)
        writeIntBe(lenBytes, 0, data.size)
        out.write(lenBytes)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val crcBytes = ByteArray(4)
        writeIntBe(crcBytes, 0, crc.value.toInt())
        out.write(crcBytes)
    }

    private fun writeIntBe(arr: ByteArray, off: Int, v: Int) {
        arr[off] = ((v ushr 24) and 0xFF).toByte()
        arr[off + 1] = ((v ushr 16) and 0xFF).toByte()
        arr[off + 2] = ((v ushr 8) and 0xFF).toByte()
        arr[off + 3] = (v and 0xFF).toByte()
    }

    companion object {
        const val SEG_PDS = 0x14
        const val SEG_ODS = 0x15
        const val SEG_PCS = 0x16
        const val SEG_WDS = 0x17
        const val SEG_END = 0x80

        private const val MAX_DIM = 1920
        private const val MAX_PIXELS = 1920L * 1080L
        private const val MAX_RLE_BYTES = 512 * 1024
        private const val DEFAULT_PGS_MAX_DURATION_MS = 6_000L

        fun isValidPgsSegmentStart(firstByte: Int): Boolean =
            firstByte == SEG_PDS || firstByte == SEG_ODS || firstByte == SEG_PCS ||
                firstByte == SEG_WDS || firstByte == SEG_END
    }
}
