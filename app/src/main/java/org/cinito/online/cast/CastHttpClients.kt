package org.cinito.online.cast

import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttpClient base for Cast LAN transports (DLNA SOAP, webOS SSAP, and local HTTP relay).
 * Deriving clients via [newBuilder] reuses the same Dispatcher and ConnectionPool across
 * reconnects and mode switches instead of leaking per-client thread pools.
 */
internal object CastHttpClients {
    val sharedBase: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 16
                },
            )
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
