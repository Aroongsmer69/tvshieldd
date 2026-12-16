package com.tvhub

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONArray
import org.json.JSONObject

/** The little website the phone talks to after scanning the QR code. */
class RemoteServer(private val ctx: Context) : NanoHTTPD(8080) {

    private fun json(code: Response.Status, body: String): Response =
        NanoHTTPD.newFixedLengthResponse(code, "application/json", body).also { it.addHeader("Cache-Control", "no-store") }

    private fun ok(extra: String = "") = json(Response.Status.OK, """{"ok":true$extra}""")
    private fun fail(msg: String) = json(Response.Status.OK, JSONObject().put("ok", false).put("error", msg).toString())

    override fun serve(s: IHTTPSession): Response {
        return try {
            if (s.method == Method.POST) s.parseBody(HashMap<String, String>())
            val p = s.parms
            if (s.uri == "/") {
                val html = ctx.assets.open("remote.html").bufferedReader().readText()
                return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
                    .also { it.addHeader("Cache-Control", "no-store") }
            }
            if (!s.uri.startsWith("/api/")) return NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
            if ((s.headers["x-k"] ?: p["k"]) != Hub.token) {
                return fail("Please scan the QR code on the TV again.")
            }
            when (s.uri) {
                "/api/state" -> json(Response.Status.OK, state().toString())
                "/api/toggle" ->
                    if (Hub.setProtection(p["on"] == "1")) ok() else fail("Look at the TV and choose OK on the pop-up.")
                "/api/net" ->
                    if (Hub.setNetwork(p["on"] == "1")) ok() else fail("Root access wasn’t granted. Approve the pop-up on the TV, then try again.")
                "/api/cat" -> { Blocker.setCat(p["id"] ?: "", p["on"] == "1"); ok() }
                "/api/block" -> if (Blocker.block(p["domain"] ?: "")) ok() else fail("That doesn’t look like a website address.")
                "/api/unblock" -> { Blocker.unblock(p["domain"] ?: ""); ok() }
                "/api/allow" -> if (Blocker.allowSite(p["domain"] ?: "")) ok() else fail("That doesn’t look like a website address.")
                "/api/unallow" -> { Blocker.unallow(p["domain"] ?: ""); ok() }
                "/api/update" -> { Blocker.update(); ok() }
                "/api/launch" -> { Hub.launch(p["pkg"] ?: ""); ok() }
                "/api/pin" -> { Hub.setPinned(p["pkg"] ?: "", p["on"] == "1"); ok() }
                "/api/key" -> {
                    val k = p["key"] ?: ""
                    val h = Hub.onKey
                    when {
                        k == "home" -> { Hub.goHome(); ok() }
                        h != null -> { h(k); ok() }
                        k == "back" -> { Hub.goHome(); ok() }
                        else -> fail("Press Home first to use the arrows.")
                    }
                }
                else -> fail("Unknown request")
            }
        } catch (e: Exception) {
            fail("Something went wrong. Try again.")
        }
    }

    private fun state(): JSONObject {
        val all = Hub.apps()
        val pins = Hub.pinned(all)
        val apps = JSONArray()
        all.forEach { apps.put(JSONObject().put("pkg", it.pkg).put("label", it.label).put("pinned", it.pkg in pins)) }
        return JSONObject()
            .put("ok", true)
            .put("on", Hub.vpnUp)
            .put("net", Hub.netOn)
            .put("ip", Hub.ip())
            .put("ip6", Hub.ip6())
            .put("mode", Hub.netMode)
            .put("blocked", Hub.blocked.get())
            .put("queries", Hub.total.get())
            .put("domains", Blocker.size())
            .put("updating", Blocker.updating)
            .put("updated", Blocker.lastUpdate())
            .put("cats", JSONObject().put("ads", Blocker.cat("ads")).put("tv", Blocker.cat("tv")).put("big", Blocker.cat("big")))
            .put("custom", JSONArray(Blocker.custom.sorted()))
            .put("allow", JSONArray(Blocker.allow.sorted()))
            .put("recent", JSONArray(Hub.recentBlocked()))
            .put("apps", apps)
    }
}
