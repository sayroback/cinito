package org.cinito.online.cast

/**
 * Port between a TV protocol client and the LAN HTTP bridge that feeds the CiniTo TV receiver.
 * [WebOsCastClient] depends on this narrow surface instead of the whole [CastMediaServer],
 * so it can be exercised without sockets or a published media session.
 */
interface TvBridge {
    fun currentMediaId(): Long
    fun setTvReportListener(expectedMediaId: Long, listener: ((TvBridgeReport) -> Unit)?)
    fun clearTvReportListener(expectedMediaId: Long)
    fun enqueueTvCommand(type: String, positionMs: Long = 0L, audioIndex: Int? = null)
    fun updateSubtitleSelection(index: Int?)
    fun updateAudioSelection(index: Int?)
    fun readSubtitleAsWebVtt(index: Int): Pair<CastSubtitleTrack, String>? = null
}
