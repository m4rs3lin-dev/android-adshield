package com.adshield.blocker.vpn

import android.net.VpnService
import com.adshield.blocker.data.DnsMode
import com.adshield.blocker.data.Prefs
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Пересылает разрешённые DNS-запросы настоящему серверу через защищённые сокеты. */
class UpstreamResolver(
    private val vpn: VpnService,
    private val prefs: () -> Prefs,
    private val systemDns: () -> List<InetAddress>,
) {
    private fun servers(): List<InetAddress> {
        val p = prefs()
        val addresses = when (p.dnsMode) {
            DnsMode.SYSTEM -> return (systemDns().take(2) + FALLBACK).distinct()
            DnsMode.CLOUDFLARE -> listOf("1.1.1.1", "1.0.0.1")
            DnsMode.GOOGLE -> listOf("8.8.8.8", "8.8.4.4")
            DnsMode.QUAD9 -> listOf("9.9.9.9", "149.112.112.112")
            DnsMode.CUSTOM -> listOf(p.customDns)
        }
        // Здесь только IP-литералы, поэтому DNS-запросов getByName не делает.
        return addresses.filter { it.isNotBlank() }.map { InetAddress.getByName(it) }.ifEmpty { FALLBACK }
    }

    /** Возвращает null, если ни один сервер не ответил. */
    fun resolve(query: ByteArray, overTcp: Boolean): ByteArray? {
        for (server in servers()) {
            try {
                return if (overTcp) tcp(query, server) else udp(query, server)
            } catch (_: IOException) {
                // пробуем следующий сервер
            } catch (_: SecurityException) {
            }
        }
        return null
    }

    private fun udp(query: ByteArray, server: InetAddress): ByteArray =
        DatagramSocket().use { socket ->
            if (!vpn.protect(socket)) throw IOException("protect() failed")
            socket.soTimeout = TIMEOUT
            socket.connect(server, 53)
            socket.send(DatagramPacket(query, query.size))
            val buffer = ByteArray(8192)
            val packet = DatagramPacket(buffer, buffer.size)
            do {
                socket.receive(packet)
            } while (packet.length < 12 || buffer[0] != query[0] || buffer[1] != query[1])
            buffer.copyOf(packet.length)
        }

    private fun tcp(query: ByteArray, server: InetAddress): ByteArray =
        Socket().use { socket ->
            socket.bind(InetSocketAddress(0)) // чтобы protect() получил настоящий дескриптор
            if (!vpn.protect(socket)) throw IOException("protect() failed")
            socket.soTimeout = TIMEOUT
            socket.connect(InetSocketAddress(server, 53), TIMEOUT)
            DataOutputStream(socket.getOutputStream()).apply {
                writeShort(query.size)
                write(query)
                flush()
            }
            val input = DataInputStream(socket.getInputStream())
            ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
        }

    private companion object {
        const val TIMEOUT = 2500
        val FALLBACK: List<InetAddress> = listOf(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("8.8.8.8"))
    }
}
