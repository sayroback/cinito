package org.cinito.online.cast

/**
 * Backwards-compatible facade forwarding to the cohesive Cast protocol modules:
 * [SubtitleFormatConverter], [DlnaXmlProtocol], [UpnpDeviceParser], and [GoogleCastWireCodec].
 */
object CastProtocolUtils {
    fun decodeSubtitleBytes(bytes: ByteArray): String =
        SubtitleFormatConverter.decodeSubtitleBytes(bytes)

    fun srtToWebVtt(rawSrt: String): String =
        SubtitleFormatConverter.srtToWebVtt(rawSrt)

    fun assToWebVtt(rawAss: String): String =
        SubtitleFormatConverter.assToWebVtt(rawAss)

    fun vttToSrt(rawVtt: String): String =
        SubtitleFormatConverter.vttToSrt(rawVtt)

    fun mediaExtensionFor(title: String, mimeType: String): String =
        DlnaXmlProtocol.mediaExtensionFor(title, mimeType)

    fun parseHttpRangeHeader(header: String?, totalLength: Long): LongRange? =
        DlnaXmlProtocol.parseHttpRangeHeader(header, totalLength)

    fun escapeXml(value: String): String =
        DlnaXmlProtocol.escapeXml(value)

    fun dlnaDidlMetadataXml(
        title: String,
        mediaUrl: String,
        mimeType: String,
        subtitleUrl: String? = null,
    ): String = DlnaXmlProtocol.dlnaDidlMetadataXml(title, mediaUrl, mimeType, subtitleUrl)

    fun formatDlnaTime(positionMs: Long): String =
        DlnaXmlProtocol.formatDlnaTime(positionMs)

    fun parseDlnaTimeToMs(raw: String?): Long =
        DlnaXmlProtocol.parseDlnaTimeToMs(raw)

    fun parseUpnpFaultMessage(xml: String): String? =
        DlnaXmlProtocol.parseUpnpFaultMessage(xml)

    fun parseDlnaVolume(xml: String): Float? =
        DlnaXmlProtocol.parseDlnaVolume(xml)

    fun parseDlnaMute(xml: String): Boolean? =
        DlnaXmlProtocol.parseDlnaMute(xml)

    fun parseSsdpLocationUrl(packetText: String): String? =
        UpnpDeviceParser.parseSsdpLocationUrl(packetText)

    fun parseUpnpDeviceDescription(xml: String, locationUrl: String): CastDevice? =
        UpnpDeviceParser.parseUpnpDeviceDescription(xml, locationUrl)

    fun mergeDiscoveredDevice(existing: List<CastDevice>, incoming: CastDevice): List<CastDevice> =
        UpnpDeviceParser.mergeDiscoveredDevice(existing, incoming)

    fun encodeCastMessage(msg: CastWireMessage): ByteArray =
        GoogleCastWireCodec.encodeCastMessage(msg)

    fun decodeCastMessage(payload: ByteArray): CastWireMessage =
        GoogleCastWireCodec.decodeCastMessage(payload)
}
