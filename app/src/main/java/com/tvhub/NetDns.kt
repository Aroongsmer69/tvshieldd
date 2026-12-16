package com.tvhub

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.util.concurrent.Executors

/**
 * A real DNS server for the whole home. Binds to the wildcard address, so it
 * answers over IPv4 and IPv6. With root, firewall rules send port 53 here.
 */
object NetDns {
    const val PORT = 5335
    private const val HEALTH_NAME = "health.tvshield"
    @Volatile private var sock: DatagramSocket? = null
    private var pool = Executors.newFixedThreadPool(16)
    val running: Boolean get() = sock != null

    @Synchronized fun start() {
        if (sock != null) return
        try {
            if (pool.isShutdown) pool = Executors.newFixedThreadPool(16)
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.bind(InetSocketAddress(PORT))
            sock = s
            Thread { loop(s) }.start()
        } catch (_: Exception) {}
    }

    @Synchronized fun stop() {
        sock?.close(); sock = null
        pool.shutdownNow()
    }

    fun restart() { stop(); start() }

    /** True if the server answers a question about itself within 1.5 seconds. */
    fun selfTest(): Boolean {
        if (sock == null) return false
        return try {
            DatagramSocket().use { c ->
                c.soTimeout = 1500
                val q = healthQuery()
                c.send(DatagramPacket(q, q.size, InetAddress.getByName("127.0.0.1"), PORT))
                val r = ByteArray(512)
                c.receive(DatagramPacket(r, r.size))
                true
            }
        } catch (_: Exception) { false }
    }

    private fun healthQuery(): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        for (label in HEALTH_NAME.split('.')) { o.write(label.length); o.write(label.toByteArray()) }
        o.write(0)
        o.write(byteArrayOf(0, 1, 0, 1))
        return o.toByteArray()
    }

    private fun loop(s: DatagramSocket) {
        val buf = ByteArray(4096)
        while (!s.isClosed) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val data = p.data.copyOf(p.length)
                val from = p.socketAddress
                pool.execute { answer(s, data, from) }
            } catch (_: Exception) { if (s.isClosed) break }
        }
    }

    private fun answer(s: DatagramSocket, d: ByteArray, from: SocketAddress) {
        val q = Dns.question(d)
        if (q != null && q.name == HEALTH_NAME) { send(s, Dns.blockedReply(d, q), from); return }
        if (q != null && Blocker.isBlocked(q.name)) {
            Hub.record(q.name, true)
            send(s, Dns.blockedReply(d, q), from)
            return
        }
        if (q != null) Hub.record(q.name, false)
        for (up in listOf("1.1.1.1", "9.9.9.9")) {
            try {
                DatagramSocket().use { u ->
                    // Keep these lookups out of the on-box tunnel so each query is counted once.
                    DnsVpnService.current?.protect(u)
                    u.soTimeout = 2500
                    u.send(DatagramPacket(d, d.size, InetAddress.getByName(up), 53))
                    val r = ByteArray(4096)
                    val dp = DatagramPacket(r, r.size)
                    u.receive(dp)
                    send(s, r.copyOf(dp.length), from)
                }
                return
            } catch (_: Exception) {}
        }
    }

    private fun send(s: DatagramSocket, b: ByteArray, to: SocketAddress) {
        try { s.send(DatagramPacket(b, b.size, to)) } catch (_: Exception) {}
    }
}
