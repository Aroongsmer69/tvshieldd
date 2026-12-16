package com.tvhub

import android.app.Application
import android.content.Intent
import android.net.VpnService
import java.io.IOException
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger

class AppInfo(val pkg: String, val label: String)

/** Shared brain: stats, settings, app list, and the phone-control server. */
object Hub {
    lateinit var app: Application
    private val prefs get() = app.getSharedPreferences("hub", 0)

    val total = AtomicInteger()
    val blocked = AtomicInteger()
    private val recent = ConcurrentLinkedDeque<String>()
    @Volatile var vpnUp = false
    @Volatile var onKey: ((String) -> Unit)? = null
    private var server: RemoteServer? = null

    private val DEFAULT_PINS = listOf("youtube", "netflix", "onstream", "prime video", "disney", "spotify",
        "plex", "kodi", "vlc", "twitch", "hulu", "hbo", "crunchyroll", "apple tv", "stremio", "jellyfin")

    fun init(a: Application) {
        app = a
        blocked.set(prefs.getInt("blocked", 0))
        Blocker.init(a)
        if (netWanted) { NetDns.start(); Thread { if (su(NORMAL_CMD)) { netMode = "ok"; startMonitor(); startWatchdog() } }.start() }
        try { server = RemoteServer(a).also { it.start(5000, true) } } catch (_: IOException) {}
    }

    val token: String
        get() {
            var t = prefs.getString("token", null)
            if (t == null) {
                t = UUID.randomUUID().toString().replace("-", "").substring(0, 8)
                prefs.edit().putString("token", t).apply()
            }
            return t
        }

    var wanted: Boolean
        get() = prefs.getBoolean("wanted", true)
        set(v) { prefs.edit().putBoolean("wanted", v).apply() }

    fun record(name: String, wasBlocked: Boolean) {
        total.incrementAndGet()
        if (wasBlocked) {
            val n = blocked.incrementAndGet()
            if (n % 25 == 0) prefs.edit().putInt("blocked", n).apply()
            recent.addFirst(name)
            while (recent.size > 40) recent.pollLast()
        }
    }

    fun recentBlocked(): List<String> = recent.toList().distinct().take(20)

    fun ip(): String {
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback || ni.name.startsWith("tun")) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet4Address && !a.isLoopbackAddress) return a.hostAddress ?: continue
                }
            }
        } catch (_: Exception) {}
        return "0.0.0.0"
    }

    fun url() = "http://${ip()}:8080/?k=$token"

    /** Returns false when the TV still needs to approve the one-time VPN prompt. */
    fun setProtection(on: Boolean): Boolean {
        wanted = on
        val i = Intent(app, DnsVpnService::class.java)
        if (on) {
            if (VpnService.prepare(app) != null) return false
            app.startService(i)
        } else {
            app.stopService(i)
            vpnUp = false
        }
        return true
    }

    val netWanted: Boolean get() = prefs.getBoolean("net", false)
    val netOn: Boolean get() = netWanted && NetDns.running

    /** "ok" = filtering, "safe" = filter is down and DNS passes straight through, "off". */
    @Volatile var netMode = "off"
    private var monitor: Thread? = null

    private val PID = "/data/local/tmp/tvshield-wd.pid"
    private val REDIR = "-p udp --dport 53 -j REDIRECT --to-ports ${NetDns.PORT}"
    private val OPEN = "-p udp --dport 53 -j DNAT --to-destination 1.1.1.1:53"
    private val MASQ = "-d 1.1.1.1 -p udp --dport 53 -j MASQUERADE"

    // Normal: send the home's DNS to our own server (IPv6 is best-effort; many kernels lack it).
    private val NORMAL_CMD = "ip6tables -t nat -D PREROUTING $REDIR 2>/dev/null; ip6tables -t nat -I PREROUTING $REDIR 2>/dev/null; " +
        "iptables -t nat -D PREROUTING $OPEN 2>/dev/null; iptables -t nat -D PREROUTING $REDIR 2>/dev/null; iptables -t nat -I PREROUTING $REDIR"
    // Safe mode: our server is down, so pass DNS straight to Cloudflare. Unfiltered, but the internet keeps working.
    private val SAFE_CMD = "echo 1 > /proc/sys/net/ipv4/ip_forward; ip6tables -t nat -D PREROUTING $REDIR 2>/dev/null; " +
        "iptables -t nat -D PREROUTING $REDIR 2>/dev/null; iptables -t nat -D PREROUTING $OPEN 2>/dev/null; iptables -t nat -I PREROUTING $OPEN; " +
        "iptables -t nat -D POSTROUTING $MASQ 2>/dev/null; iptables -t nat -I POSTROUTING $MASQ"
    private val OFF_CMD = "ip6tables -t nat -D PREROUTING $REDIR 2>/dev/null; iptables -t nat -D PREROUTING $REDIR 2>/dev/null; " +
        "iptables -t nat -D PREROUTING $OPEN 2>/dev/null; iptables -t nat -D POSTROUTING $MASQ 2>/dev/null; " +
        "[ -f $PID ] && kill \$(cat $PID) 2>/dev/null; rm -f $PID; true"

    private fun su(cmd: String): Boolean = try {
        Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor() == 0
    } catch (_: Exception) { false }

    /** A tiny root-side loop that outlives this app: if the app dies, it switches the router traffic to safe mode. */
    private fun startWatchdog() {
        val loop = "while true; do pidof com.tvhub >/dev/null || { iptables -t nat -C PREROUTING $OPEN 2>/dev/null || { $SAFE_CMD; }; }; sleep 5; done"
        val cmd = "[ -f $PID ] && kill -0 \$(cat $PID) 2>/dev/null && exit 0; nohup sh -c 'echo \$\$ > $PID; $loop' >/dev/null 2>&1 &"
        try { Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)) } catch (_: Exception) {}
    }

    /** Checks the DNS server every 10 seconds, restarts it if stuck, and falls back to safe mode if it can't recover. */
    private fun startMonitor() {
        if (monitor?.isAlive == true) return
        monitor = Thread {
            while (netWanted) {
                try { Thread.sleep(10000) } catch (_: Exception) {}
                var healthy = NetDns.selfTest()
                if (!healthy) { NetDns.restart(); try { Thread.sleep(500) } catch (_: Exception) {}; healthy = NetDns.selfTest() }
                if (healthy && netMode != "ok") { if (su(NORMAL_CMD)) netMode = "ok" }
                else if (!healthy && netMode != "safe") { if (su(SAFE_CMD)) netMode = "safe" }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    fun keepAlive() {
        if (!netWanted) return
        try { ContextCompat.startForegroundService(app, Intent(app, HubService::class.java)) } catch (_: Exception) {}
    }

    /** Whole-home mode. Returns false if root was not granted. */
    fun setNetwork(on: Boolean): Boolean {
        if (on) {
            NetDns.start()
            if (!su(NORMAL_CMD)) { NetDns.stop(); return false }
            prefs.edit().putBoolean("net", true).apply()
            netMode = "ok"
            startMonitor(); startWatchdog(); keepAlive()
            Thread { su("dumpsys deviceidle whitelist +com.tvhub; settings put global wifi_sleep_policy 2") }.start()
        } else {
            prefs.edit().putBoolean("net", false).apply()
            netMode = "off"
            su(OFF_CMD)
            NetDns.stop()
            app.stopService(Intent(app, HubService::class.java))
        }
        return true
    }

    fun ip6(): String {
        val found = ArrayList<String>()
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback || ni.name.startsWith("tun")) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet6Address && !a.isLinkLocalAddress && !a.isLoopbackAddress)
                        found.add((a.hostAddress ?: continue).substringBefore('%'))
                }
            }
        } catch (_: Exception) {}
        return found.firstOrNull { it.startsWith("2") || it.startsWith("3") } ?: found.firstOrNull() ?: ""
    }

    fun apps(): List<AppInfo> {
        val pm = app.packageManager
        val seen = HashSet<String>()
        val out = ArrayList<AppInfo>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val i = Intent(Intent.ACTION_MAIN).addCategory(cat)
            for (r in pm.queryIntentActivities(i, 0)) {
                val p = r.activityInfo.packageName
                if (p == app.packageName || !seen.add(p)) continue
                out.add(AppInfo(p, r.loadLabel(pm).toString()))
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    fun pinned(all: List<AppInfo>): Set<String> {
        prefs.getStringSet("pins", null)?.let { return it.toSet() }
        return all.filter { a -> DEFAULT_PINS.any { a.label.lowercase().contains(it) } }.map { it.pkg }.toSet()
    }

    fun setPinned(pkg: String, on: Boolean) {
        val cur = pinned(apps()).toMutableSet()
        if (on) cur.add(pkg) else cur.remove(pkg)
        prefs.edit().putStringSet("pins", HashSet(cur)).apply()
    }

    fun launch(pkg: String) {
        val pm = app.packageManager
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(i)
    }

    fun goHome() {
        app.startActivity(Intent(app, LauncherActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
