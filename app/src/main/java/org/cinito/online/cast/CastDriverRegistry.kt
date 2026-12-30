package org.cinito.online.cast

import org.cinito.online.BuildConfig

/**
 * Resolves the protocol driver for a discovered [CastDevice] using [CastDeviceProfileResolver].
 * Keeps transport instantiation decoupled from [CastManager] state orchestration.
 */
internal class CastDriverRegistry(
    private val mediaServer: TvBridge,
    private val ssapKeyStore: SsapKeyStore,
    private val cafAppIdProvider: () -> String = { BuildConfig.CAST_CAF_APP_ID },
    private val customFactory: ((CastDevice, WebOsCastMode, (WebOsCastMode, String, String?) -> Unit) -> CastSessionClient)? = null,
) {
    fun createClient(
        device: CastDevice,
        preferredMode: WebOsCastMode,
        onModeResolved: (WebOsCastMode, String, String?) -> Unit,
    ): CastSessionClient {
        val caps = CastDeviceProfileResolver.resolve(device)
        val configuredCafId = cafAppIdProvider().trim().takeIf { it.isNotEmpty() }
        val effectiveCafId = if (caps.preferCafReceiver) configuredCafId else null
        CastLog.event(
            "Discovery",
            "driver.select",
            "profile" to caps.profile.name,
            "protocol" to device.protocol.name,
            "vendor" to device.vendor.name,
            "model" to device.model,
            "requiresAac" to caps.requiresAacTranscodeForSurround,
            "preferCaf" to caps.preferCafReceiver,
            "cafAppId" to (effectiveCafId ?: "default"),
        )
        customFactory?.let { factory ->
            return factory(device, preferredMode, onModeResolved)
        }
        return when (device.protocol) {
            CastProtocol.GoogleCast -> GoogleCastClient(
                customReceiverAppId = effectiveCafId,
                subtitleVttProvider = mediaServer::readSubtitleAsWebVtt,
            )
            CastProtocol.Dlna -> DlnaCastClient()
            CastProtocol.WebOs -> WebOsCastClient(
                mediaServer = mediaServer,
                ssapKeyStore = ssapKeyStore,
                initialPreferredMode = preferredMode,
                onModeResolved = onModeResolved,
            )
        }
    }
}
