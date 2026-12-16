package com.tvhub

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Decides whether a domain name should be blocked. */
object Blocker {
    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("hub", 0)

    @Volatile private var active: Set<String> = emptySet()
    @Volatile private var big: Set<String> = emptySet()
    @Volatile var allow: Set<String> = emptySet(); private set
    @Volatile var custom: Set<String> = emptySet(); private set
    @Volatile var updating = false; private set

    private val ADS = ("doubleclick.net googlesyndication.com googleadservices.com adservice.google.com " +
        "2mdn.net moatads.com adnxs.com taboola.com outbrain.com criteo.com criteo.net scorecardresearch.com " +
        "amazon-adsystem.com pubmatic.com rubiconproject.com openx.net adsrvr.org casalemedia.com " +
        "advertising.com adform.net yieldmo.com spotxchange.com springserve.com tremorhub.com " +
        "imrworldwide.com demdex.net krxd.net bluekai.com quantserve.com unityads.unity3d.com applovin.com " +
        "mopub.com inmobi.com vungle.com chartboost.com adcolony.com smaato.net supersonicads.com " +
        "ironsrc.com an.facebook.com ads.yahoo.com adsafeprotected.com doubleverify.com media.net " +
        "serving-sys.com app-measurement.com google-analytics.com").split(" ").toSet()

    private val TV = ("samsungads.com samsungacr.com ad.lgappstv.com lgsmartad.com tvinteractive.tv " +
        "samba.tv alphonso.tv ads.roku.com logs.roku.com").split(" ").toSet()

    private val SKIP = setOf("localhost.localdomain", "local", "broadcasthost")
    private val HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

    fun init(c: Context) {
        ctx = c.applicationContext
        custom = (prefs.getStringSet("custom", null) ?: emptySet()).toSet()
        allow = (prefs.getStringSet("allow", null) ?: emptySet()).toSet()
        rebuild()
        Thread {
            val f = File(ctx.filesDir, "hosts.txt")
            if (f.exists()) { big = readHosts(f); rebuild() }
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7L * 86400_000) update()
        }.start()
    }

    fun cat(id: String) = prefs.getBoolean("cat_$id", true)
    fun setCat(id: String, on: Boolean) { prefs.edit().putBoolean("cat_$id", on).apply(); rebuild() }
    fun size() = active.size
    fun lastUpdate(): Long = File(ctx.filesDir, "hosts.txt").let { if (it.exists()) it.lastModified() else 0L }

    private fun rebuild() {
        val s = HashSet<String>()
        if (cat("ads")) s.addAll(ADS)
        if (cat("tv")) s.addAll(TV)
        if (cat("big")) s.addAll(big)
        s.addAll(custom)
        active = s
    }

    fun isBlocked(raw: String): Boolean {
        val n = raw.lowercase().trimEnd('.')
        if (hit(allow, n)) return false
        return hit(active, n)
    }

    private fun hit(set: Set<String>, name: String): Boolean {
        var s = name
        while (true) {
            if (set.contains(s)) return true
            val i = s.indexOf('.')
            if (i < 0) return false
            s = s.substring(i + 1)
        }
    }

    fun clean(raw: String): String? {
        var d = raw.trim().lowercase().removePrefix("http://").removePrefix("https://")
        d = d.substringBefore('/').substringBefore('?').substringBefore(':').removePrefix("www.")
        return if (Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$").matches(d)) d else null
    }

    private fun save() {
        prefs.edit().putStringSet("custom", HashSet(custom)).putStringSet("allow", HashSet(allow)).apply()
    }

    fun block(raw: String): Boolean { val d = clean(raw) ?: return false; custom = custom + d; allow = allow - d; save(); rebuild(); return true }
    fun unblock(d: String) { custom = custom - d; save(); rebuild() }
    fun allowSite(raw: String): Boolean { val d = clean(raw) ?: return false; allow = allow + d; custom = custom - d; save(); rebuild(); return true }
    fun unallow(d: String) { allow = allow - d; save() }

    private fun readHosts(f: File): Set<String> {
        val out = HashSet<String>()
        try {
            f.forEachLine { line ->
                val l = line.substringBefore('#').trim()
                if (l.isNotEmpty()) {
                    val p = l.split(Regex("\\s+"))
                    if (p.size >= 2 && (p[0] == "0.0.0.0" || p[0] == "127.0.0.1")) {
                        val d = p[1].lowercase()
                        if (d.contains('.') && d !in SKIP) out.add(d)
                    }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun update() {
        if (updating) return
        updating = true
        Thread {
            try {
                val con = URL(HOSTS_URL).openConnection() as HttpURLConnection
                con.connectTimeout = 15000
                con.readTimeout = 30000
                val tmp = File(ctx.filesDir, "hosts.tmp")
                con.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                val dst = File(ctx.filesDir, "hosts.txt")
                if (tmp.renameTo(dst)) { big = readHosts(dst); rebuild() }
            } catch (_: Exception) {
            } finally { updating = false }
        }.start()
    }
}
