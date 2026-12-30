package com.adshield.blocker.vpn

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.adshield.blocker.net.DnsMessage
import com.adshield.blocker.net.IpPacket
import com.adshield.blocker.net.PROTO_TCP
import com.adshield.blocker.net.PROTO_UDP
import com.adshield.blocker.net.TcpDns
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Читает пакеты из TUN, фильтрует DNS-запросы и пишет ответы обратно. */
class TunProxy(
    private val tun: ParcelFileDescriptor,
    private val isBlocked: (String) -> Boolean,
    private val useNxdomain: () -> Boolean,
    private val upstream: UpstreamResolver,
    private val onQuery: (domain: String, blocked: Boolean) -> Unit,
    private val onFailure: (TunProxy, Throwable) -> Unit,
) {
    private val output = FileOutputStream(tun.fileDescriptor)
    private val pipe: Array<FileDescriptor> = Os.pipe()

    @Volatile
    private var running = true

    private val pool = ThreadPoolExecutor(
        24, 24, 10, TimeUnit.SECONDS, ArrayBlockingQueue(256), ThreadPoolExecutor.DiscardOldestPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    private val tcp = TcpDns(::write) { query, callback ->
        submit { answer(query, overTcp = true)?.let(callback) }
    }

    private val thread = Thread(::loop, "tun-reader").apply { start() }

    private fun loop() {
        val input = FileInputStream(tun.fileDescriptor)
        val buffer = ByteArray(32767)
        try {
            val tunPoll = StructPollfd().apply {
                fd = tun.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            }
            val stopPoll = StructPollfd().apply {
                fd = pipe[0]
                events = OsConstants.POLLIN.toShort()
            }
            val fds = arrayOf(tunPoll, stopPoll)
            while (running) {
                try {
                    Os.poll(fds, -1)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue else throw e
                }
                if (stopPoll.revents.toInt() != 0) break
                if (tunPoll.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP) != 0) {
                    throw IOException("TUN закрыт")
                }
                if (tunPoll.revents.toInt() and OsConstants.POLLIN != 0) {
                    val length = input.read(buffer)
                    if (length > 0) handle(buffer, length)
                }
            }
        } catch (e: Exception) {
            if (running) {
                Log.e(TAG, "Ошибка чтения TUN", e)
                onFailure(this, e)
            }
        }
    }

    private fun handle(buffer: ByteArray, length: Int) {
        // Повреждённый пакет не должен останавливать весь фильтр.
        try {
            val packet = IpPacket.parse(buffer, length) ?: return
            when (packet.protocol) {
                PROTO_UDP -> if (packet.destinationPort == 53) {
                    submit {
                        answer(packet.payload, overTcp = false)?.let { write(IpPacket.udpReply(packet, it)) }
                    }
                }
                PROTO_TCP -> tcp.handle(packet)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Некорректный пакет", e)
        }
    }

    private fun answer(query: ByteArray, overTcp: Boolean): ByteArray? {
        val question = DnsMessage.parseQuestion(query) ?: return null
        // Канарейка Firefox: NXDOMAIN отключает автоматический DNS-over-HTTPS.
        if (question.name == "use-application-dns.net") {
            return DnsMessage.emptyResponse(query, question, DnsMessage.RCODE_NXDOMAIN)
        }
        val blocked = isBlocked(question.name)
        onQuery(question.name, blocked)
        if (blocked) return DnsMessage.blockedResponse(query, question, useNxdomain())
        return upstream.resolve(query, overTcp)
            ?: DnsMessage.emptyResponse(query, question, DnsMessage.RCODE_SERVFAIL)
    }

    private fun submit(task: () -> Unit) {
        try {
            pool.execute {
                try {
                    task()
                } catch (e: Exception) {
                    Log.w(TAG, "Ошибка обработки запроса", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            // идёт остановка
        }
    }

    private fun write(packet: ByteArray) {
        synchronized(output) {
            if (!running) return
            try {
                output.write(packet)
            } catch (e: IOException) {
                Log.w(TAG, "Не удалось записать в TUN", e)
            }
        }
    }

    fun stop() {
        synchronized(output) { running = false }
        try {
            Os.write(pipe[1], byteArrayOf(1), 0, 1)
        } catch (e: Exception) {
            Log.w(TAG, "pipe", e)
        }
        if (Thread.currentThread() != thread) thread.join(1000)
        pool.shutdownNow()
        runCatching { tun.close() }
        pipe.forEach { runCatching { Os.close(it) } }
    }

    private companion object {
        const val TAG = "TunProxy"
    }
}
