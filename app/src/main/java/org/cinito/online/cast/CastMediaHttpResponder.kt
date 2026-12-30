package org.cinito.online.cast

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import okhttp3.OkHttpClient
import okhttp3.Request
import webtor.app.PlaybackItem
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

internal data class MkvStreamHook(
    val headerIndex: MkvHeaderIndex,
    val selectedAudioIndex: Int?,
    val onSubtitleCues: ((List<LiveSubtitleCue>) -> Unit)? = null,
)

/**
 * HTTP/1.1 media, subtitle, and static asset responder used by [CastMediaServer].
 * Centralizes DLNA + CORS headers, loopback HTTP relay, ContentResolver range streaming,
 * and on-the-fly SRT/ASS/WebVTT subtitle serving.
 */
internal class CastMediaHttpResponder(
    private val context: Context?,
    private val localClient: OkHttpClient,
    private val assetReader: (String) -> ByteArray?,
) {
    fun serveAsset(out: OutputStream, isHead: Boolean, assetPath: String, contentType: String) {
        val bytes = assetReader(assetPath)
        if (bytes == null) {
            writeSimpleResponse(out, 404, "Asset Not Found")
            return
        }
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (!isHead) out.write(bytes)
        out.flush()
    }

    fun serveMedia(
        out: OutputStream,
        sourceUri: String?,
        mimeType: String,
        activeSubtitleSrtUrl: String?,
        isHead: Boolean,
        rangeHeader: String?,
        mkvHook: MkvStreamHook? = null,
    ) {
        val source = sourceUri.orEmpty()
        if (source.isBlank()) {
            writeSimpleResponse(out, 404, "No Active Media")
            return
        }
        val scheme = runCatching { java.net.URI(source).scheme }.getOrNull()?.lowercase(Locale.ROOT)
        // `file://` is refused EXCEPT for canonical app-owned remux cache files under `cacheDir/cast_remux`.
        when (scheme) {
            "http" -> relayLoopbackHttp(out, source, mimeType, activeSubtitleSrtUrl, isHead, rangeHeader, mkvHook)
            "content" -> serveContentUri(out, Uri.parse(source), mimeType, activeSubtitleSrtUrl, isHead, rangeHeader, mkvHook)
            "file" -> serveRemuxCacheFile(out, source, mimeType, activeSubtitleSrtUrl, isHead, rangeHeader, mkvHook)
            else -> writeSimpleResponse(out, 400, "Unsupported Source")
        }
    }

    private fun serveRemuxCacheFile(
        out: OutputStream,
        sourceUri: String,
        mimeType: String,
        activeSubtitleSrtUrl: String?,
        isHead: Boolean,
        rangeHeader: String?,
        mkvHook: MkvStreamHook?,
    ) {
        val cacheDir = context?.cacheDir
        val targetFile = runCatching { java.io.File(java.net.URI(sourceUri)).canonicalFile }.getOrNull()
        val allowedRoot = runCatching { cacheDir?.let { java.io.File(it, "cast_remux").canonicalFile } }.getOrNull()
        if (targetFile == null || allowedRoot == null || !targetFile.path.startsWith(allowedRoot.path + java.io.File.separator) || !targetFile.isFile) {
            writeSimpleResponse(out, 400, "Unsupported Source")
            return
        }
        val pfd = runCatching {
            android.os.ParcelFileDescriptor.open(targetFile, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull()
        if (pfd == null) {
            writeSimpleResponse(out, 404, "File Unavailable")
            return
        }
        pfd.use { descriptor ->
            serveDescriptor(
                out = out,
                uri = Uri.fromFile(targetFile),
                fd = descriptor.fileDescriptor,
                declaredSize = targetFile.length(),
                mimeType = mimeType,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
                isHead = isHead,
                rangeHeader = rangeHeader,
                mkvHook = mkvHook,
            )
        }
    }

    fun readRangeHead(sourceUri: String, maxBytes: Int = 256 * 1024): ByteArray? {
        val parsed = runCatching { java.net.URI(sourceUri) }.getOrNull() ?: return null
        if (!CastSafety.isAllowedSourceScheme(parsed.scheme)) return null
        return when (parsed.scheme?.lowercase(Locale.ROOT)) {
            "http" -> {
                if (parsed.host != "127.0.0.1" && parsed.host != "localhost") return null
                val req = Request.Builder()
                    .url(sourceUri)
                    .header("Range", "bytes=0-${maxBytes - 1}")
                    .header("Connection", "close")
                    .get()
                    .build()
                runCatching {
                    localClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        resp.body?.byteStream()?.use { readUpTo(it, maxBytes) }
                    }
                }.getOrNull()
            }
            "content" -> runCatching {
                context?.contentResolver?.openInputStream(Uri.parse(sourceUri))?.use { readUpTo(it, maxBytes) }
            }.getOrNull()
            else -> null
        }
    }

    private fun readUpTo(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val want = minOf(buf.size, maxBytes - total)
            val n = input.read(buf, 0, want)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    fun readSubtitleAsWebVtt(item: PlaybackItem): String? {
        val rawBytes = runCatching { readSmallSourceBytes(item.uri) }.getOrNull() ?: return null
        return SubtitlePipelineService.convertBytes(
            rawBytes = rawBytes,
            fileName = item.name,
            asWebVtt = true,
        )
    }

    fun serveSubtitle(
        out: OutputStream,
        isHead: Boolean,
        item: PlaybackItem,
        asWebVtt: Boolean,
    ) {
        val rawBytes = runCatching { readSmallSourceBytes(item.uri) }.getOrNull()
        if (rawBytes == null) {
            writeSimpleResponse(out, 404, "Subtitle Not Found")
            return
        }
        val payloadText = SubtitlePipelineService.convertBytes(
            rawBytes = rawBytes,
            fileName = item.name,
            asWebVtt = asWebVtt,
        )
        val payloadBytes = payloadText.toByteArray(Charsets.UTF_8)
        val mime = if (asWebVtt) "text/vtt; charset=utf-8" else "text/srt; charset=utf-8"
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: ${payloadBytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Access-Control-Expose-Headers: Content-Length, Content-Type\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (!isHead) {
            out.write(payloadBytes)
        }
        out.flush()
    }

    fun readHttpHeaders(input: InputStream): List<String>? {
        val buf = ByteArrayOutputStream()
        var prev = -1
        var lineEndCount = 0
        while (buf.size() < 16 * 1024) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            if (b == '\n'.code) {
                if (prev == '\r'.code || prev == '\n'.code) {
                    lineEndCount++
                    if (lineEndCount >= 2) break
                } else {
                    lineEndCount = 1
                }
            } else if (b != '\r'.code) {
                lineEndCount = 0
            }
            prev = b
        }
        return buf.toString(Charsets.ISO_8859_1.name())
            .split("\r\n", "\n")
            .filter { it.isNotEmpty() }
    }

    fun writeCorsPreflight(out: OutputStream) {
        val resp = buildString {
            append("HTTP/1.1 204 No Content\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
            append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(resp.toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    fun writeJsonResponse(out: OutputStream, code: Int, bodyJson: String, isHead: Boolean) {
        val bytes = bodyJson.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $code OK\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (!isHead) out.write(bytes)
        out.flush()
    }

    fun writeSimpleResponse(out: OutputStream, code: Int, reason: String) {
        val resp = "HTTP/1.1 $code $reason\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching {
            out.write(resp.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    private fun buildMediaResponseHeaders(
        statusCode: Int,
        statusText: String,
        mimeType: String,
        acceptRanges: String,
        contentLength: String?,
        contentRange: String?,
        includeDlnaFeatures: Boolean,
        activeSubtitleSrtUrl: String?,
    ): String = buildString {
        append("HTTP/1.1 $statusCode $statusText\r\n")
        append("Content-Type: $mimeType\r\n")
        append("Accept-Ranges: $acceptRanges\r\n")
        contentLength?.let { append("Content-Length: $it\r\n") }
        contentRange?.let { append("Content-Range: $it\r\n") }
        append("Access-Control-Allow-Origin: *\r\n")
        append("Access-Control-Allow-Private-Network: true\r\n")
        append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        append("transferMode.dlna.org: Streaming\r\n")
        if (includeDlnaFeatures) {
            append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
        }
        if (!activeSubtitleSrtUrl.isNullOrBlank()) {
            append("CaptionInfo.sec: $activeSubtitleSrtUrl\r\n")
            append("PV-SubtitleLocation: $activeSubtitleSrtUrl\r\n")
        }
        append("Connection: close\r\n\r\n")
    }

    private fun parseContentRangeStart(contentRange: String?): Long {
        if (contentRange.isNullOrBlank()) return 0L
        // Format: "bytes <start>-<end>/<total>"
        val afterBytes = contentRange.trim().substringAfter("bytes ", "")
        return afterBytes.substringBefore('-').trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    }

    private fun relayLoopbackHttp(
        out: OutputStream,
        sourceUrl: String,
        mimeType: String,
        activeSubtitleSrtUrl: String?,
        isHead: Boolean,
        rangeHeader: String?,
        mkvHook: MkvStreamHook? = null,
    ) {
        val parsed = runCatching { java.net.URI(sourceUrl) }.getOrNull()
        if (parsed?.host != "127.0.0.1" && parsed?.host != "localhost") {
            writeSimpleResponse(out, 403, "Invalid Loopback Source")
            return
        }

        val reqBuilder = Request.Builder()
            .url(sourceUrl)
            .header("Connection", "close")
        if (isHead) reqBuilder.head() else reqBuilder.get()
        if (!rangeHeader.isNullOrBlank()) reqBuilder.header("Range", rangeHeader)

        val call = localClient.newCall(reqBuilder.build())
        val resp = try {
            call.execute()
        } catch (_: IOException) {
            writeSimpleResponse(out, 502, "Bad Gateway")
            return
        }
        resp.use { upResp ->
            val statusCode = upResp.code
            val statusText = upResp.message.ifBlank { if (statusCode == 206) "Partial Content" else "OK" }
            val contentLength = upResp.header("Content-Length") ?: upResp.body?.contentLength()?.takeIf { it >= 0L }?.toString()
            val contentRange = upResp.header("Content-Range")
            val upstreamMime = upResp.header("Content-Type")?.takeIf {
                it.isNotBlank() && it != "application/octet-stream"
            }
            val resolvedMime = upstreamMime ?: mimeType
            val headerBlock = buildMediaResponseHeaders(
                statusCode = statusCode,
                statusText = statusText,
                mimeType = resolvedMime,
                acceptRanges = "bytes",
                contentLength = contentLength,
                contentRange = contentRange,
                includeDlnaFeatures = true,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
            )
            out.write(headerBlock.toByteArray(Charsets.ISO_8859_1))

            if (!isHead) {
                val stream = upResp.body?.byteStream()
                if (stream != null) {
                    val buf = ByteArray(64 * 1024)
                    var fileOffset = if (statusCode == 206) parseContentRangeStart(contentRange) else 0L
                    val sniffer = mkvHook?.takeIf {
                        it.headerIndex.subtitleTracks.isNotEmpty() && it.onSubtitleCues != null
                    }?.let { MkvLiveStreamProcessor.ClusterSubtitleSniffer(it.headerIndex) }
                    try {
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            if (mkvHook != null && mkvHook.selectedAudioIndex != null) {
                                val masked = MkvLiveStreamProcessor.patchAudioTracksInPlace(
                                    index = mkvHook.headerIndex,
                                    selectedAudioIndex = mkvHook.selectedAudioIndex,
                                    chunkStartOffset = fileOffset,
                                    buffer = buf,
                                    length = read,
                                )
                                if (masked > 0) {
                                    CastLog.i("Server", "mkv.audio_patch selected=${mkvHook.selectedAudioIndex} masked=$masked offset=$fileOffset")
                                }
                            }
                            out.write(buf, 0, read)
                            if (sniffer != null) {
                                val cues = sniffer.feed(buf, read)
                                if (cues.isNotEmpty()) {
                                    mkvHook?.onSubtitleCues?.invoke(cues)
                                }
                            }
                            fileOffset += read
                        }
                    } catch (_: IOException) {
                        // TV aborted stream connection on seek or stop
                    }
                }
            }
            runCatching { out.flush() }
        }
    }

    private fun serveContentUri(
        out: OutputStream,
        uri: Uri,
        mimeType: String,
        activeSubtitleSrtUrl: String?,
        isHead: Boolean,
        rangeHeader: String?,
        mkvHook: MkvStreamHook? = null,
    ) {
        val resolver = context?.contentResolver
        if (resolver == null) {
            writeSimpleResponse(out, 404, "ContentResolver Unavailable")
            return
        }
        val afd = runCatching { resolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
        if (afd != null) {
            afd.use { descriptor ->
                serveDescriptor(
                    out = out,
                    uri = uri,
                    fd = descriptor.fileDescriptor,
                    declaredSize = descriptor.length.takeIf { it >= 0L } ?: descriptor.parcelFileDescriptor.statSize,
                    mimeType = mimeType,
                    activeSubtitleSrtUrl = activeSubtitleSrtUrl,
                    isHead = isHead,
                    rangeHeader = rangeHeader,
                    mkvHook = mkvHook,
                )
            }
            return
        }
        val pfd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd == null) {
            writeSimpleResponse(out, 404, "File Unavailable")
            return
        }
        pfd.use { descriptor ->
            serveDescriptor(
                out = out,
                uri = uri,
                fd = descriptor.fileDescriptor,
                declaredSize = descriptor.statSize,
                mimeType = mimeType,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
                isHead = isHead,
                rangeHeader = rangeHeader,
                mkvHook = mkvHook,
            )
        }
    }

    private fun serveDescriptor(
        out: OutputStream,
        uri: Uri,
        fd: FileDescriptor,
        declaredSize: Long,
        mimeType: String,
        activeSubtitleSrtUrl: String?,
        isHead: Boolean,
        rangeHeader: String?,
        mkvHook: MkvStreamHook? = null,
    ) {
        val totalLength = declaredSize.takeIf { it >= 0L } ?: queryContentSize(uri) ?: -1L
        if (totalLength <= 0L) {
            if (rangeHeader != null) {
                writeSimpleResponse(out, 416, "Range Not Satisfiable")
                return
            }
            val header = buildMediaResponseHeaders(
                statusCode = 200,
                statusText = "OK",
                mimeType = mimeType,
                acceptRanges = "none",
                contentLength = null,
                contentRange = null,
                includeDlnaFeatures = false,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
            )
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            if (!isHead) {
                runCatching { FileInputStream(fd).use { fis -> copyBounded(fis, out, Long.MAX_VALUE, 0L, mkvHook) } }
            }
            runCatching { out.flush() }
            return
        }

        if (!rangeHeader.isNullOrBlank()) {
            val range = DlnaXmlProtocol.parseHttpRangeHeader(rangeHeader, totalLength)
            if (range == null) {
                val header = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalLength\r\nConnection: close\r\n\r\n"
                out.write(header.toByteArray(Charsets.ISO_8859_1))
                runCatching { out.flush() }
                return
            }
            val len = range.last - range.first + 1L
            val header = buildMediaResponseHeaders(
                statusCode = 206,
                statusText = "Partial Content",
                mimeType = mimeType,
                acceptRanges = "bytes",
                contentLength = len.toString(),
                contentRange = "bytes ${range.first}-${range.last}/$totalLength",
                includeDlnaFeatures = true,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
            )
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            if (!isHead) {
                runCatching {
                    FileInputStream(fd).use { fis ->
                        fis.channel.position(range.first)
                        copyBounded(fis, out, len, range.first, mkvHook)
                    }
                }
            }
            runCatching { out.flush() }
        } else {
            val header = buildMediaResponseHeaders(
                statusCode = 200,
                statusText = "OK",
                mimeType = mimeType,
                acceptRanges = "bytes",
                contentLength = totalLength.toString(),
                contentRange = null,
                includeDlnaFeatures = true,
                activeSubtitleSrtUrl = activeSubtitleSrtUrl,
            )
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            if (!isHead) {
                runCatching { FileInputStream(fd).use { fis -> copyBounded(fis, out, totalLength, 0L, mkvHook) } }
            }
            runCatching { out.flush() }
        }
    }

    private fun readSmallSourceBytes(uriStr: String): ByteArray? {
        val parsed = runCatching { java.net.URI(uriStr) }.getOrNull() ?: return null
        if (!CastSafety.isAllowedSourceScheme(parsed.scheme)) return null
        return when (parsed.scheme?.lowercase(Locale.ROOT)) {
            "http" -> {
                if (parsed.host != "127.0.0.1" && parsed.host != "localhost") return null
                localClient.newCall(Request.Builder().url(uriStr).build()).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.byteStream()?.let { CastSafety.readBounded(it) }
                }
            }
            "content" -> {
                context?.contentResolver?.openInputStream(Uri.parse(uriStr))?.use { CastSafety.readBounded(it) }
            }
            else -> null
        }
    }

    private fun queryContentSize(uri: Uri): Long? = runCatching {
        context?.contentResolver?.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    private fun copyBounded(
        input: InputStream,
        out: OutputStream,
        bytesToCopy: Long,
        startOffset: Long = 0L,
        mkvHook: MkvStreamHook? = null,
    ) {
        val buf = ByteArray(64 * 1024)
        var remaining = bytesToCopy
        var fileOffset = startOffset
        val sniffer = mkvHook?.takeIf {
            it.headerIndex.subtitleTracks.isNotEmpty() && it.onSubtitleCues != null
        }?.let { MkvLiveStreamProcessor.ClusterSubtitleSniffer(it.headerIndex) }
        while (remaining > 0L) {
            val chunk = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, chunk)
            if (n <= 0) break
            if (mkvHook != null && mkvHook.selectedAudioIndex != null) {
                val masked = MkvLiveStreamProcessor.patchAudioTracksInPlace(
                    index = mkvHook.headerIndex,
                    selectedAudioIndex = mkvHook.selectedAudioIndex,
                    chunkStartOffset = fileOffset,
                    buffer = buf,
                    length = n,
                )
                if (masked > 0) {
                    CastLog.i("Server", "mkv.audio_patch selected=${mkvHook.selectedAudioIndex} masked=$masked offset=$fileOffset")
                }
            }
            out.write(buf, 0, n)
            if (sniffer != null) {
                val cues = sniffer.feed(buf, n)
                if (cues.isNotEmpty()) {
                    mkvHook?.onSubtitleCues?.invoke(cues)
                }
            }
            fileOffset += n
            remaining -= n
        }
    }
}
