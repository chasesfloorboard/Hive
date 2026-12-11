package com.local.hive.mobile.data

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private val sharedBaseHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // Resolve YouTube's hosts over encrypted DNS so streaming survives a network
        // that DNS-blocks YouTube (restrict.youtube.com); everything else uses system DNS.
        .dns(HiveDns.shared)
        .build()
}

private val sharedForegroundHttp: OkHttpClient by lazy {
    sharedBaseHttp.newBuilder()
        .addInterceptor(ForegroundNetwork.interceptor)
        .build()
}

/** The shared foreground HTTP client for Hive's web lookups (Apple Music, Spotify, artwork, lyrics, radio…).
 *  Signals [ForegroundNetwork] so background downloads (Soulseek) yield bandwidth immediately. */
fun defaultHttp(): OkHttpClient = sharedForegroundHttp

/** Shared background HTTP client (same pool/timeouts as [defaultHttp], without signalling [ForegroundNetwork]). */
fun backgroundHttp(): OkHttpClient = sharedBaseHttp
