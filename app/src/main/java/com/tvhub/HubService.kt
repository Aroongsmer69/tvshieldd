package com.tvhub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps the box awake and the DNS server alive while whole-home mode is on. */
class HubService : Service() {
    private var wl: PowerManager.WakeLock? = null
    private var wf: WifiManager.WifiLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("shield", "TV Shield", NotificationManager.IMPORTANCE_MIN))
            Notification.Builder(this, "shield")
        } else Notification.Builder(this)
        startForeground(1, b.setContentTitle("TV Shield is protecting your network").setSmallIcon(R.drawable.ic_launcher).build())
        if (wl == null) {
            wl = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvshield:dns").apply { acquire() }
            try {
                wf = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                    .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tvshield:wifi").apply { acquire() }
            } catch (_: Exception) {}
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { wl?.release() } catch (_: Exception) {}
        try { wf?.release() } catch (_: Exception) {}
        wl = null; wf = null
        super.onDestroy()
    }
}
