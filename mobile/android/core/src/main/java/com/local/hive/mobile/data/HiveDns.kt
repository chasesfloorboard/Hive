package com.local.hive.mobile.data

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress

/**
 * DNS for Hive's own web lookups that resolves YouTube's hosts over encrypted DNS
 * (DoH, Cloudflare) instead of the device resolver.
 *
 * Why: some networks force YouTube into Restricted Mode at the DNS layer — every
 * `*.youtube.com` / `youtubei.googleapis.com` is answered with `restrict.youtube.com`,
 * which refuses the player/search API and breaks streaming. Resolving those hosts
 * through DoH gets the real addresses, so streaming works on the phone alone — PC
 * off, no sign-in, nothing relayed. Only sync stays tied to the PC.
 *
 * Everything that isn't a Google media host (sync over Tailscale, album art, Apple
 * Music / Spotify metadata, IP literals) keeps using the system resolver, and a DoH
 * failure falls back to the system resolver too — so this only ever adds a way to
 * reach YouTube, never removes one.
 */
class HiveDns(private val doh: Dns, private val system: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (!usesDoh(hostname)) return system.lookup(hostname)
        return runCatching { doh.lookup(hostname) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: system.lookup(hostname)
    }

    companion object {
        /** Hosts a network may rewrite to restrict.youtube.com; resolve these via DoH. */
        fun usesDoh(host: String): Boolean {
            val h = host.lowercase()
            return h == "youtube.com" || h.endsWith(".youtube.com") ||
                h == "googlevideo.com" || h.endsWith(".googlevideo.com") ||
                h == "googleapis.com" || h.endsWith(".googleapis.com") ||
                h.endsWith(".ytimg.com") || h.endsWith(".ggpht.com")
        }

        /** The shared instance used by [defaultHttp]/[backgroundHttp], Cloudflare DoH. */
        val shared: Dns by lazy { HiveDns(cloudflareDoh()) }

        private fun cloudflareDoh(): Dns {
            // The resolver host is an IP literal, so the bootstrap never needs system DNS.
            val bootstrap = OkHttpClient.Builder().build()
            return DnsOverHttps.Builder()
                .client(bootstrap)
                .url("https://1.1.1.1/dns-query".toHttpUrl())
                .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
                .build()
        }
    }
}
