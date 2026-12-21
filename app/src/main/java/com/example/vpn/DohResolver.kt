package com.example.vpn

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

class DohResolver(
    private val socketProtector: (Socket) -> Boolean = { true },
    @Volatile var dohEndpointUrl: String = DEFAULT_DOH_URL,
) {
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    val dohQueries = AtomicLong(0L)
    val lastDohError = java.util.concurrent.atomic.AtomicReference("")

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return when (hostname.lowercase()) {
                "127.0.0.1", "localhost" -> listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
                "cloudflare-dns.com", "1.1.1.1", "1.0.0.1" -> listOf(
                    InetAddress.getByAddress("cloudflare-dns.com", byteArrayOf(1, 1, 1, 1)),
                    InetAddress.getByAddress("cloudflare-dns.com", byteArrayOf(1, 0, 0, 1)),
                )
                "dns.google", "8.8.8.8", "8.8.4.4" -> listOf(
                    InetAddress.getByAddress("dns.google", byteArrayOf(8, 8, 8, 8)),
                    InetAddress.getByAddress("dns.google", byteArrayOf(8, 8, 4, 4)),
                )
                "dns.quad9.net", "9.9.9.9" -> listOf(
                    InetAddress.getByAddress("dns.quad9.net", byteArrayOf(9, 9, 9, 9)),
                )
                else -> {
                    val literal = parseIpv4Literal(hostname)
                    if (literal != null) listOf(literal)
                    else throw UnknownHostException("Blocked non-bootstrap DNS host: $hostname")
                }
            }
        }
    }

    private val dohHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(bootstrapDns)
            .socketFactory(ProtectingSocketFactory(socketProtector))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun buildOkHttpDns(endpointUrl: String = dohEndpointUrl): Dns {
        return object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val lower = hostname.trim().lowercase()
                if (lower == "127.0.0.1" || lower == "localhost") {
                    return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
                }
                val literal = parseIpv4Literal(lower)
                if (literal != null) return listOf(literal)
                val resolved = resolveIpv4(lower, endpointUrl)
                if (resolved.isNotEmpty()) return resolved
                throw UnknownHostException("DoH resolution returned no IPv4 answer for $lower")
            }
        }
    }

    fun resolveRawDnsQuery(wireQuery: ByteArray, endpointUrl: String = dohEndpointUrl): ByteArray? {
        if (wireQuery.size < 12) return null
        return runCatching {
            val request = Request.Builder()
                .url(endpointUrl)
                .header("Accept", DNS_MESSAGE_MIME)
                .header("Content-Type", DNS_MESSAGE_MIME)
                .post(wireQuery.toRequestBody(DNS_MESSAGE_MIME.toMediaType()))
                .build()
            dohHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastDohError.set("HTTP ${response.code}")
                    return@use null
                }
                val bytes = response.body?.bytes()
                if (bytes != null && bytes.size >= 12) {
                    dohQueries.incrementAndGet()
                    lastDohError.set("")
                    bytes
                } else {
                    null
                }
            }
        }.onFailure { err ->
            lastDohError.set(err.message ?: err.javaClass.simpleName)
        }.getOrNull()
    }

    fun resolveIpv4(hostname: String, endpointUrl: String = dohEndpointUrl): List<InetAddress> {
        val cleanHost = hostname.trim().lowercase()
        val now = System.currentTimeMillis()
        cache[cleanHost]?.let { entry ->
            if (entry.expiresAtMs > now && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
        }
        val query = buildDnsQuery(cleanHost, TYPE_A)
        val responseBytes = resolveRawDnsQuery(query, endpointUrl) ?: return emptyList()
        val parsed = parseDnsARecords(cleanHost, responseBytes)
        if (parsed.isNotEmpty()) {
            cache[cleanHost] = CacheEntry(parsed, now + 60_000L)
        }
        return parsed
    }

    fun clearCache() {
        cache.clear()
    }

    private fun buildDnsQuery(hostname: String, qtype: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        val txId = ((System.nanoTime() xor hostname.hashCode().toLong()) and 0xFFFF).toInt()
        out.writeShort(txId)
        out.writeShort(0x0100) // Standard query, recursion desired
        out.writeShort(1) // QDCOUNT
        out.writeShort(0) // ANCOUNT
        out.writeShort(0) // NSCOUNT
        out.writeShort(0) // ARCOUNT
        for (label in hostname.split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.writeByte(bytes.size)
            out.write(bytes)
        }
        out.writeByte(0)
        out.writeShort(qtype)
        out.writeShort(1) // IN class
        return baos.toByteArray()
    }

    private fun parseDnsARecords(hostname: String, packet: ByteArray): List<InetAddress> {
        if (packet.size < 12) return emptyList()
        val buf = ByteBuffer.wrap(packet)
        buf.getShort() // txId
        buf.getShort() // flags
        val qdCount = buf.getShort().toInt() and 0xFFFF
        val anCount = buf.getShort().toInt() and 0xFFFF
        buf.getShort() // nsCount
        buf.getShort() // arCount

        var offset = 12
        repeat(qdCount) {
            offset = skipDnsName(packet, offset)
            offset += 4
            if (offset > packet.size) return emptyList()
        }

        val results = mutableListOf<InetAddress>()
        repeat(anCount) {
            if (offset >= packet.size) return results
            offset = skipDnsName(packet, offset)
            if (offset + 10 > packet.size) return results
            val type = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
            val rdLength = ((packet[offset + 8].toInt() and 0xFF) shl 8) or (packet[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLength > packet.size) return results
            if (type == TYPE_A && rdLength == 4) {
                val ip = byteArrayOf(packet[offset], packet[offset + 1], packet[offset + 2], packet[offset + 3])
                results.add(InetAddress.getByAddress(hostname, ip))
            }
            offset += rdLength
        }
        return results
    }

    private fun skipDnsName(packet: ByteArray, start: Int): Int {
        var idx = start
        while (idx < packet.size) {
            val len = packet[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) return idx + 2
            idx += len + 1
        }
        return packet.size
    }

    private fun parseIpv4Literal(host: String): InetAddress? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value < 0 || value > 255) return null
            bytes[i] = value.toByte()
        }
        return InetAddress.getByAddress(host, bytes)
    }

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    companion object {
        const val DEFAULT_DOH_URL = "https://cloudflare-dns.com/dns-query"
        const val GOOGLE_DOH_URL = "https://dns.google/dns-query"
        const val QUAD9_DOH_URL = "https://dns.quad9.net/dns-query"
        private const val DNS_MESSAGE_MIME = "application/dns-message"
        private const val TYPE_A = 1
    }
}

class ProtectingSocketFactory(
    private val protectFn: (Socket) -> Boolean,
) : SocketFactory() {
    override fun createSocket(): Socket = Socket().also { protectFn(it) }

    override fun createSocket(host: String, port: Int): Socket {
        return Socket().apply {
            protectFn(this)
            connect(java.net.InetSocketAddress(host, port), 10_000)
        }
    }

    override fun createSocket(
        host: String,
        port: Int,
        localHost: InetAddress,
        localPort: Int,
    ): Socket {
        return Socket().apply {
            protectFn(this)
            bind(java.net.InetSocketAddress(localHost, localPort))
            connect(java.net.InetSocketAddress(host, port), 10_000)
        }
    }

    override fun createSocket(host: InetAddress, port: Int): Socket {
        return Socket().apply {
            protectFn(this)
            connect(java.net.InetSocketAddress(host, port), 10_000)
        }
    }

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket {
        return Socket().apply {
            protectFn(this)
            bind(java.net.InetSocketAddress(localAddress, localPort))
            connect(java.net.InetSocketAddress(address, port), 10_000)
        }
    }
}

object LoopbackOnlyDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val h = hostname.trim().lowercase()
        if (h == "127.0.0.1" || h == "localhost") {
            return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        }
        throw UnknownHostException("Strict zero-leak mode blocks direct DNS lookup for $h")
    }
}

fun InetAddress.isIpv4(): Boolean = this is Inet4Address
fun InetAddress.isIpv6(): Boolean = this is Inet6Address
