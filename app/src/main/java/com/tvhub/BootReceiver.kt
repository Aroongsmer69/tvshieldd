package com.tvhub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        // App.onCreate has already started the phone-control server.
        Hub.keepAlive()
        if (Hub.wanted && VpnService.prepare(c) == null) {
            c.startService(Intent(c, DnsVpnService::class.java))
        }
    }
}
