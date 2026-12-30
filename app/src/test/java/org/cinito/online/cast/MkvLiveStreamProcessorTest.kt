package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MkvLiveStreamProcessorTest {

    @Test
    fun parseHeader_and_patchAudioTracksInPlace_acrossChunkBoundaries() {
        val mkv = buildSyntheticMkv()
        val index = MkvLiveStreamProcessor.parseHeader(mkv)
        assertNotNull(index)
        index!!
        assertEquals(1_000_000L, index.timecodeScaleNs)
        assertEquals(2, index.audioTracks.size)
        assertEquals("eng", index.audioTracks[0].language)
        assertEquals("spa", index.audioTracks[1].language)
        assertEquals(2, index.subtitleTracks.size)
        assertEquals("S_TEXT/UTF8", index.subtitleTracks[0].codecId)
        assertEquals("S_TEXT/ASS", index.subtitleTracks[1].codecId)

        // Stream in tiny 17-byte chunks selecting audio index 1 (Spanish)
        val patched = ByteArray(mkv.size)
        var offset = 0
        var totalMasked = 0
        while (offset < mkv.size) {
            val len = minOf(17, mkv.size - offset)
            val chunk = mkv.copyOfRange(offset, offset + len)
            totalMasked += MkvLiveStreamProcessor.patchAudioTracksInPlace(
                index = index,
                selectedAudioIndex = 1,
                chunkStartOffset = offset.toLong(),
                buffer = chunk,
                length = len,
            )
            System.arraycopy(chunk, 0, patched, offset, len)
            offset += len
        }
        assertEquals(1, totalMasked)
        // Track 0 was masked from 0x02 (Audio) -> 0x10 (Logo)
        assertEquals(0x10, patched[index.audioTracks[0].trackTypeValueOffset.toInt()].toInt() and 0xFF)
        // Track 1 remains 0x02 (Audio)
        assertEquals(0x02, patched[index.audioTracks[1].trackTypeValueOffset.toInt()].toInt() and 0xFF)
        // Reparsing patched MKV sees ONLY Spanish audio track
        val reparsed = MkvLiveStreamProcessor.parseHeader(patched)!!
        assertEquals(1, reparsed.audioTracks.size)
        assertEquals("spa", reparsed.audioTracks[0].language)
    }

    @Test
    fun clusterSubtitleSniffer_extractsSimpleBlockAndBlockGroup_acrossSmallChunks_ignoringVideoNoise() {
        val mkv = buildSyntheticMkv()
        val index = MkvLiveStreamProcessor.parseHeader(mkv)!!
        val sniffer = MkvLiveStreamProcessor.ClusterSubtitleSniffer(index)
        val cues = mutableListOf<LiveSubtitleCue>()
        var offset = 0
        while (offset < mkv.size) {
            val len = minOf(19, mkv.size - offset)
            val chunk = mkv.copyOfRange(offset, offset + len)
            cues += sniffer.feed(chunk, len)
            offset += len
        }
        assertEquals(2, cues.size)

        val enCue = cues.first { it.trackIndex == 0 }
        assertEquals(10_500L, enCue.startMs)
        assertEquals(14_000L, enCue.endMs)
        assertEquals("Hello, friend.", enCue.text)

        val esCue = cues.first { it.trackIndex == 1 }
        assertEquals(12_000L, esCue.startMs)
        assertEquals(14_500L, esCue.endMs)
        assertEquals("Hola,\namigo.", esCue.text)
    }

    @Test
    fun pgsSubtitleDecoder_decodesDisplaySetToValidPngAndClearCue() {
        val decoder = PgsSubtitleDecoder(trackIndex = 1)
        // Build PCS (1 object: objId=0 at 100,900) + PDS (palette 0: idx 1 = opaque white) + ODS (4x2 solid idx 1) + END
        val ds = ByteArrayOutputStream().apply {
            // PCS (0x16), len 19
            write(byteArrayOf(
                0x16, 0x00, 19,
                0x07, 0x80.toByte(), 0x04, 0x38, // 1920x1080
                0x10, 0x00, 0x01, 0x80.toByte(), // fps, compNum, epochStart
                0x00, 0x00, 0x01, // palUpdate, palId=0, objCount=1
                0x00, 0x00, 0x00, 0x00, 0x00, 100, 0x03, 0x84.toByte(), // objId=0, win=0, crop=0, x=100, y=900
            ))
            // PDS (0x14), len 7 (palId=0, ver=0, entry 1 = Y=235, Cr=128, Cb=128, A=255)
            write(byteArrayOf(0x14, 0x00, 7, 0x00, 0x00, 0x01, 235.toByte(), 128.toByte(), 128.toByte(), 255.toByte()))
            // ODS (0x15), len 11 + 8 RLE bytes (4x2 of color 1: 0x00, 0x84, 0x01, 0x00, 0x00 x2)
            val rle = byteArrayOf(0x00, 0x84.toByte(), 0x01, 0x00, 0x00, 0x00, 0x84.toByte(), 0x01, 0x00, 0x00)
            val odsLen = 11 + rle.size
            write(byteArrayOf(
                0x15, ((odsLen shr 8) and 0xFF).toByte(), (odsLen and 0xFF).toByte(),
                0x00, 0x00, 0x00, 0xC0.toByte(), // objId=0, ver=0, first+last
                0x00, 0x00, (4 + rle.size).toByte(),
                0x00, 0x04, 0x00, 0x02, // 4x2
            ))
            write(rle)
            // END (0x80), len 0
            write(byteArrayOf(0x80.toByte(), 0x00, 0x00))
        }.toByteArray()

        val cues = decoder.feedBlock(ds, 0, ds.size, ptsMs = 25_000L)
        assertEquals(1, cues.size)
        assertEquals(1, cues[0].trackIndex)
        assertEquals(25_000L, cues[0].startMs)
        assertTrue(cues[0].imageDataUrl?.startsWith("data:image/png;base64,") == true)

        // Now send clear PCS (objCount=0) + END at 28_000ms
        val clearDs = byteArrayOf(
            0x16, 0x00, 11,
            0x07, 0x80.toByte(), 0x04, 0x38,
            0x10, 0x00, 0x02, 0x00,
            0x00, 0x00, 0x00, // objCount=0
            0x80.toByte(), 0x00, 0x00,
        )
        val clearCues = decoder.feedBlock(clearDs, 0, clearDs.size, ptsMs = 28_000L)
        assertEquals(1, clearCues.size)
        assertTrue(clearCues[0].isClear)
        assertEquals(28_000L, clearCues[0].startMs)
    }

    private fun buildSyntheticMkv(): ByteArray {
        val ebmlHeader = element(0x1A45DFA3L, element(0x4286L, byteArrayOf(1)))
        val info = element(0x1549A966L, element(0x2AD7B1L, byteArrayOf(0x0F, 0x42, 0x40))) // 1_000_000 ns
        val tracksBody = ByteArrayOutputStream().apply {
            // Track 1: Video
            write(trackEntry(1, 0x01, "V_MPEGH/ISO/HEVC", "und", "Video"))
            // Track 2: Audio 0 (English)
            write(trackEntry(2, 0x02, "A_AAC", "eng", "English AAC"))
            // Track 3: Audio 1 (Spanish)
            write(trackEntry(3, 0x02, "A_AAC", "spa", "Español Latino"))
            // Track 4: Sub 0 (English UTF8)
            write(trackEntry(4, 0x11, "S_TEXT/UTF8", "eng", "English"))
            // Track 5: Sub 1 (Spanish ASS)
            write(trackEntry(5, 0x11, "S_TEXT/ASS", "spa", "Español"))
        }.toByteArray()
        val tracks = element(0x1654AE6BL, tracksBody)

        // Cluster at timecode 10_000 ms containing:
        // 1) Noisy fake video SimpleBlock with embedded 0xA3 / 0xA0 / 0x00 bytes
        // 2) Track 4 SimpleBlock (+500ms): "<i>Hello, friend.</i>"
        // 3) Track 5 BlockGroup (+2000ms, duration 2500ms): ASS "0,0,Default,,0,0,0,,{\an8}Hola,\Namigo."
        val clusterBody = ByteArrayOutputStream().apply {
            write(element(0xE7L, byteArrayOf(0x27, 0x10))) // 10_000
            val noisyVideoPayload = byteArrayOf(0x81.toByte(), 0x00, 0x00, 0x80.toByte(), 0xA3.toByte(), 0x85.toByte(), 0x84.toByte(), 0x00, 0x00, 0x00, 0x01, 0xA0.toByte(), 0x84.toByte(), 0x00)
            write(element(0xA3L, noisyVideoPayload))
            write(element(0xA3L, mkvBlockPayload(trackNum = 4, relTc = 500, text = "<i>Hello, friend.</i>")))
            val blockGroupBody = ByteArrayOutputStream().apply {
                write(element(0xA1L, mkvBlockPayload(trackNum = 5, relTc = 2000, text = "0,0,Default,,0,0,0,,{\\an8}Hola,\\Namigo.")))
                write(element(0x9BL, byteArrayOf(0x09, 0xC4.toByte()))) // 2500ms
            }.toByteArray()
            write(element(0xA0L, blockGroupBody))
        }.toByteArray()
        val cluster = element(0x1F43B675L, clusterBody)

        val segmentBody = ByteArrayOutputStream().apply {
            write(info)
            write(tracks)
            write(cluster)
        }.toByteArray()
        val segment = element(0x18538067L, segmentBody)

        return ByteArrayOutputStream().apply {
            write(ebmlHeader)
            write(segment)
        }.toByteArray()
    }

    private fun mkvBlockPayload(trackNum: Int, relTc: Int, text: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x80 or trackNum)
        out.write((relTc shr 8) and 0xFF)
        out.write(relTc and 0xFF)
        out.write(0x00) // flags
        out.write(text.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    private fun trackEntry(num: Int, type: Int, codec: String, lang: String, name: String): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write(element(0xD7L, byteArrayOf(num.toByte())))
            write(element(0x83L, byteArrayOf(type.toByte())))
            write(element(0x86L, codec.toByteArray(Charsets.UTF_8)))
            write(element(0x22B59CL, lang.toByteArray(Charsets.UTF_8)))
            write(element(0x536EL, name.toByteArray(Charsets.UTF_8)))
        }.toByteArray()
        return element(0xAEL, body)
    }

    private fun element(id: Long, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val idBytes = when {
            id <= 0xFFL -> byteArrayOf(id.toByte())
            id <= 0xFFFFL -> byteArrayOf((id shr 8).toByte(), id.toByte())
            id <= 0xFFFFFFL -> byteArrayOf((id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
            else -> byteArrayOf((id shr 24).toByte(), (id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
        }
        out.write(idBytes)
        val sz = body.size
        when {
            sz < 0x7F -> out.write(0x80 or sz)
            sz < 0x3FFF -> {
                out.write(0x40 or (sz shr 8))
                out.write(sz and 0xFF)
            }
            else -> {
                out.write(0x20 or (sz shr 16))
                out.write((sz shr 8) and 0xFF)
                out.write(sz and 0xFF)
            }
        }
        out.write(body)
        assertTrue(out.size() > body.size)
        return out.toByteArray()
    }
}
