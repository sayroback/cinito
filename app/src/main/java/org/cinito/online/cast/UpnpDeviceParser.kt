package org.cinito.online.cast

import org.cinito.online.network.NetworkSafety
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URI
import java.util.Locale

/**
 * Pure SSDP / UPnP device description parser and multi-protocol CastDevice merger.
 */
object UpnpDeviceParser {
    private val LG_WORD_REGEX = Regex("""\blg\b""")

    fun parseSsdpLocationUrl(packetText: String): String? {
        for (line in packetText.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("LOCATION:", ignoreCase = true)) {
                val url = trimmed.substringAfter(':').trim()
                val uri = runCatching { URI(url) }.getOrNull() ?: return null
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
                val host = uri.host ?: return null
                if ((scheme == "http" || scheme == "https") && NetworkSafety.isPrivateLanHost(host)) {
                    return url
                }
                return null
            }
        }
        return null
    }

    fun parseUpnpDeviceDescription(xml: String, locationUrl: String): CastDevice? {
        if (xml.isBlank()) return null
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val friendlyName = doc.selectFirst("device > friendlyName")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val manufacturer = doc.selectFirst("device > manufacturer")?.ownText()?.trim().orEmpty()
        val model = doc.selectFirst("device > modelName")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
        val udn = doc.selectFirst("device > udn")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: locationUrl
        val deviceType = doc.selectFirst("device > deviceType")?.ownText().orEmpty()

        val locationUri = runCatching { URI(locationUrl) }.getOrNull() ?: return null
        val locationHost = locationUri.host?.takeIf { NetworkSafety.isPrivateLanHost(it) } ?: return null
        val candidateBaseUri = doc.selectFirst("URLBase")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { URI(it) }.getOrNull() }
            ?.takeIf { uri ->
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                val h = uri.host
                (scheme == "http" || scheme == "https") &&
                    h != null &&
                    h.equals(locationHost, ignoreCase = true) &&
                    NetworkSafety.isPrivateLanHost(h)
            }
        val baseUri = candidateBaseUri ?: locationUri
        val host = locationHost
        val port = if (baseUri.port > 0) baseUri.port else if (baseUri.scheme.equals("https", ignoreCase = true)) 443 else 80

        var avTransportUrl: String? = null
        var renderingControlUrl: String? = null
        var hasWebOsService = false
        var hasDialService = deviceType.contains("dial-multiscreen-org", ignoreCase = true) ||
            deviceType.contains(":dial:", ignoreCase = true)
        for (service in doc.select("service")) {
            val serviceType = service.selectFirst("serviceType")?.ownText().orEmpty()
            if (serviceType.contains("webos-second-screen", ignoreCase = true) ||
                serviceType.contains("lge-com", ignoreCase = true)
            ) {
                hasWebOsService = true
            }
            if (serviceType.contains("dial-multiscreen-org", ignoreCase = true) ||
                serviceType.contains(":dial:", ignoreCase = true)
            ) {
                hasDialService = true
            }
            val controlPath = service.selectFirst("controlURL")?.ownText()?.trim().orEmpty()
            if (controlPath.isEmpty()) continue
            val resolved = runCatching { baseUri.resolve(controlPath).toString() }.getOrNull() ?: continue
            val resolvedHost = runCatching { URI(resolved).host }.getOrNull() ?: continue
            if (!resolvedHost.equals(host, ignoreCase = true) || !NetworkSafety.isPrivateLanHost(resolvedHost)) continue

            when {
                serviceType.contains("AVTransport", ignoreCase = true) -> avTransportUrl = resolved
                serviceType.contains("RenderingControl", ignoreCase = true) -> renderingControlUrl = resolved
            }
        }

        val vendor = inferVendor(
            manufacturer = manufacturer,
            friendlyName = friendlyName,
            model = model.orEmpty(),
            hasWebOsService = hasWebOsService,
        )
        val isLgWebOs = vendor == CastVendor.LG || hasWebOsService
        val isGoogleDial = hasDialService && vendor == CastVendor.Google
        if (avTransportUrl == null && !isLgWebOs && !isGoogleDial) return null

        val protocol = when {
            isLgWebOs -> CastProtocol.WebOs
            isGoogleDial -> CastProtocol.GoogleCast
            else -> CastProtocol.Dlna
        }
        val idPrefix = when (protocol) {
            CastProtocol.WebOs -> "webos"
            CastProtocol.GoogleCast -> "gcast"
            CastProtocol.Dlna -> "dlna"
        }
        val resolvedPort = if (protocol == CastProtocol.GoogleCast) 8009 else port
        return CastDevice(
            id = "$idPrefix:$udn",
            name = friendlyName,
            model = model,
            host = host,
            port = resolvedPort,
            protocol = protocol,
            vendor = vendor,
            avTransportControlUrl = avTransportUrl,
            renderingControlUrl = renderingControlUrl,
            ssapPort = if (isLgWebOs) 3000 else null,
        )
    }

    /** Merges DLNA and SSAP discoveries on the same physical TV into one unified CastDevice entry. */
    fun mergeDiscoveredDevice(existing: List<CastDevice>, incoming: CastDevice): List<CastDevice> {
        val matchIdx = existing.indexOfFirst { prev ->
            prev.id == incoming.id ||
                (prev.host == incoming.host &&
                    ((prev.vendor == CastVendor.LG && incoming.vendor == CastVendor.LG) ||
                        prev.protocol == incoming.protocol ||
                        (prev.protocol == CastProtocol.WebOs && incoming.protocol == CastProtocol.Dlna &&
                            (prev.vendor == CastVendor.LG || incoming.vendor == CastVendor.LG)) ||
                        (incoming.protocol == CastProtocol.WebOs && prev.protocol == CastProtocol.Dlna &&
                            (prev.vendor == CastVendor.LG || incoming.vendor == CastVendor.LG))))
        }
        val next = existing.toMutableList()
        if (matchIdx < 0) {
            next += incoming
        } else {
            val prev = existing[matchIdx]
            val mergedVendor = if (incoming.vendor != CastVendor.Generic) incoming.vendor else prev.vendor
            val mergedProtocol = when {
                mergedVendor == CastVendor.LG || prev.protocol == CastProtocol.WebOs || incoming.protocol == CastProtocol.WebOs ->
                    CastProtocol.WebOs
                else -> incoming.protocol
            }
            val mergedSsapPort = incoming.ssapPort ?: prev.ssapPort
            val mergedPort = when {
                mergedProtocol == CastProtocol.WebOs -> when {
                    incoming.protocol == CastProtocol.WebOs -> incoming.ssapPort ?: incoming.port
                    prev.protocol == CastProtocol.WebOs -> prev.ssapPort ?: prev.port
                    else -> mergedSsapPort ?: prev.port
                }
                else -> incoming.port
            }
            val incomingIsSynthetic = incoming.name == "LG webOS TV (${incoming.host})" ||
                incoming.name == "Chromecast / Google TV (${incoming.host})"
            val mergedName = if (incomingIsSynthetic && prev.name.isNotBlank()) {
                prev.name
            } else {
                incoming.name.ifBlank { prev.name }
            }
            next[matchIdx] = prev.copy(
                id = if (mergedProtocol == CastProtocol.WebOs && incoming.protocol == CastProtocol.WebOs) incoming.id else prev.id,
                name = mergedName,
                model = incoming.model ?: prev.model,
                port = mergedPort,
                protocol = mergedProtocol,
                vendor = mergedVendor,
                avTransportControlUrl = incoming.avTransportControlUrl ?: prev.avTransportControlUrl,
                renderingControlUrl = incoming.renderingControlUrl ?: prev.renderingControlUrl,
                ssapPort = mergedSsapPort,
                hasCiniToTvApp = prev.hasCiniToTvApp || incoming.hasCiniToTvApp,
            )
        }
        return next.sortedWith(
            compareBy<CastDevice> {
                when (it.protocol) {
                    CastProtocol.WebOs -> 0
                    CastProtocol.GoogleCast -> 1
                    CastProtocol.Dlna -> 2
                }
            }.thenBy { it.name.lowercase(Locale.ROOT) },
        )
    }

    private fun inferVendor(
        manufacturer: String,
        friendlyName: String,
        model: String,
        hasWebOsService: Boolean,
    ): CastVendor {
        if (hasWebOsService) return CastVendor.LG
        val mfgLower = manufacturer.lowercase(Locale.ROOT)
        val combined = "$manufacturer $friendlyName $model".lowercase(Locale.ROOT)
        return when {
            "lg electronics" in combined ||
                "lge" in combined ||
                "webos" in combined ||
                "[lg]" in combined ||
                LG_WORD_REGEX.containsMatchIn(mfgLower) -> CastVendor.LG
            "samsung" in combined -> CastVendor.Samsung
            "sony" in combined || "bravia" in combined -> CastVendor.Sony
            "roku" in combined -> CastVendor.Roku
            "google" in combined || "chromecast" in combined -> CastVendor.Google
            else -> CastVendor.Generic
        }
    }
}
