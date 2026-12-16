package com.tvhub

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 255) shl 8) or (b[o + 1].toInt() and 255)

/** Tiny DNS helpers: read the question, build a "blocked" answer, wrap in IPv4/UDP. */
object Dns {
    class Q(val name: String, val type: Int, val end: Int)

    fun question(d: ByteArray): Q? {
        if (d.size < 17 || u16(d, 4) < 1) return null
        var i = 12
        val sb = StringBuilder()
        while (i < d.size) {
            val l = d[i].toInt() and 255
            if (l == 0) { i++; break }
            if (l and 0xC0 != 0 || i + 1 + l > d.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(d, i + 1, l, Charsets.ISO_8859_1))
            i += 1 + l
        }
        if (i + 4 > d.size) return null
        return Q(sb.toString().lowercase(), u16(d, i), i + 4)
    }

    /** Answers A with 0.0.0.0 and AAAA with :: so apps give up instantly. */
    fun blockedReply(d: ByteArray, q: Q): ByteArray {
        val ans = q.type == 1 || q.type == 28
        val o = ByteArrayOutputStream()
        o.write(d, 0, 2)
        o.write(0x81); o.write(0x80)
        o.write(0); o.write(1)
        o.write(0); o.write(if (ans) 1 else 0)
        o.write(0); o.write(0); o.write(0); o.write(0)
        o.write(d, 12, q.end - 12)
        if (ans) {
            o.write(0xC0); o.write(0x0C)
            o.write(0); o.write(q.type)
            o.write(0); o.write(1)
            o.write(byteArrayOf(0, 0, 0, 60))
            val rl = if (q.type == 1) 4 else 16
            o.write(0); o.write(rl)
            o.write(ByteArray(rl))
        }
        return o.toByteArray()
    }

    fun wrap(src: ByteArray, dst: ByteArray, sp: Int, dp: Int, payload: ByteArray): ByteArray {
        val total = 28 + payload.size
        val b = ByteArray(total)
        b[0] = 0x45
        b[2] = (total shr 8).toByte(); b[3] = total.toByte()
        b[6] = 0x40; b[8] = 64; b[9] = 17
        System.arraycopy(src, 0, b, 12, 4)
        System.arraycopy(dst, 0, b, 16, 4)
        var sum = 0
        for (i in 0 until 20 step 2) sum += u16(b, i)
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        val ck = sum.inv() and 0xFFFF
        b[10] = (ck shr 8).toByte(); b[11] = ck.toByte()
        b[20] = (sp shr 8).toByte(); b[21] = sp.toByte()
        b[22] = (dp shr 8).toByte(); b[23] = dp.toByte()
        val ul = 8 + payload.size
        b[24] = (ul shr 8).toByte(); b[25] = ul.toByte()
        System.arraycopy(payload, 0, b, 28, payload.size)
        return b
    }
}

/**
 * A local DNS sinkhole. The box's DNS traffic is routed into a private tunnel;
 * blocked names get a dead-end answer, everything else is forwarded upstream.
 */
class DnsVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private val pool = Executors.newFixedThreadPool(8)
    private val upstreams = listOf("1.1.1.1", "9.9.9.9")

    companion object { @Volatile var current: DnsVpnService? = null }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (!running) start()
        return START_STICKY
    }

    private fun start() {
        val b = Builder().setSession("TV Shield").setMtu(1500)
            .addAddress("10.7.0.1", 32)
            .addDnsServer("10.7.0.2")
            .addRoute("10.7.0.2", 32)
        // Catch apps that ignore the system DNS and talk to well-known resolvers directly.
        listOf("8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "149.112.112.112",
            "208.67.222.222", "208.67.220.220").forEach { b.addRoute(it, 32) }
        val fd = b.establish() ?: return
        tun = fd
        current = this
        running = true
        Hub.vpnUp = true
        Thread { loop(fd) }.start()
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val inp = FileInputStream(fd.fileDescriptor)
        val out = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            while (running) {
                val n = inp.read(buf)
                if (n < 0) break
                if (n == 0) { Thread.sleep(20); continue }
                handle(buf.copyOf(n), out)
            }
        } catch (_: Exception) {}
        if (running) stopSelf()
    }

    private fun handle(p: ByteArray, out: FileOutputStream) {
        if (p.size < 28 || (p[0].toInt() shr 4) != 4 || p[9].toInt() != 17) return
        val ihl = (p[0].toInt() and 15) * 4
        if (ihl + 8 > p.size) return
        val sPort = u16(p, ihl)
        val dPort = u16(p, ihl + 2)
        if (dPort != 53) return
        val len = u16(p, ihl + 4) - 8
        if (len <= 12 || ihl + 8 + len > p.size) return
        val dns = p.copyOfRange(ihl + 8, ihl + 8 + len)
        val src = p.copyOfRange(12, 16)
        val dst = p.copyOfRange(16, 20)
        val q = Dns.question(dns)
        if (q != null && Blocker.isBlocked(q.name)) {
            Hub.record(q.name, true)
            send(out, Dns.wrap(dst, src, dPort, sPort, Dns.blockedReply(dns, q)))
        } else {
            if (q != null) Hub.record(q.name, false)
            pool.execute { forward(dns, out, src, dst, sPort, dPort) }
        }
    }

    private fun forward(dns: ByteArray, out: FileOutputStream, src: ByteArray, dst: ByteArray, sPort: Int, dPort: Int) {
        for (up in upstreams) {
            try {
                DatagramSocket().use { s ->
                    protect(s) // keep our own lookups out of the tunnel
                    s.soTimeout = 2500
                    s.send(DatagramPacket(dns, dns.size, InetAddress.getByName(up), 53))
                    val r = ByteArray(4096)
                    val dp = DatagramPacket(r, r.size)
                    s.receive(dp)
                    send(out, Dns.wrap(dst, src, dPort, sPort, r.copyOf(dp.length)))
                }
                return
            } catch (_: Exception) {}
        }
    }

    private fun send(out: FileOutputStream, pkt: ByteArray) {
        try { synchronized(out) { out.write(pkt) } } catch (_: Exception) {}
    }

    private fun stopTunnel() {
        running = false
        Hub.vpnUp = false
        current = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() { stopTunnel(); super.onRevoke() }
    override fun onDestroy() { stopTunnel(); super.onDestroy() }
}
