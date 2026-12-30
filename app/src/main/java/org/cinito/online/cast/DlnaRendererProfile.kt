package org.cinito.online.cast

/**
 * Per-vendor/model DLNA renderer behavior profile.
 * Centralizes TV-specific UPnP quirks (such as LG webOS DMRplus timeouts, 701 transition retries,
 * seek-while-paused workarounds, and LG proprietary `X_GetSubtitle`/`X_SetSubtitle` actions)
 * so [DlnaCastClient] stays clean and new TV brands can be tuned declaratively.
 */
data class DlnaRendererProfile(
    val stopBeforeSetUri: Boolean = true,
    val retryOnTransition701: Boolean = true,
    val fallbackEmptyDidlOn714Or402: Boolean = true,
    val seekWhilePausedNeedsPlayFirst: Boolean = true,
    val supportsLgXSubtitleActions: Boolean = true,
    val longSoapReadTimeoutSec: Long = 25L,
) {
    companion object {
        val LgWebOs = DlnaRendererProfile(
            stopBeforeSetUri = true,
            retryOnTransition701 = true,
            fallbackEmptyDidlOn714Or402 = true,
            seekWhilePausedNeedsPlayFirst = true,
            supportsLgXSubtitleActions = true,
            longSoapReadTimeoutSec = 25L,
        )

        /**
         * Conservative default profile that preserves all verified LG/DLNA compatibility
         * workarounds (auto-disabling `X_SetSubtitle`/`X_GetSubtitle` on SOAP 401/501).
         */
        val GenericCompat = DlnaRendererProfile(
            stopBeforeSetUri = true,
            retryOnTransition701 = true,
            fallbackEmptyDidlOn714Or402 = true,
            seekWhilePausedNeedsPlayFirst = true,
            supportsLgXSubtitleActions = true,
            longSoapReadTimeoutSec = 25L,
        )

        fun forDevice(device: CastDevice?): DlnaRendererProfile = when (device?.vendor) {
            CastVendor.LG -> LgWebOs
            else -> GenericCompat
        }
    }
}
