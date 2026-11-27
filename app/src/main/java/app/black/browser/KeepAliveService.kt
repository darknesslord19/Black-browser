package app.black.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Claude bağlantısı açıkken uygulama arka plana geçse de bağlantıyı canlı tutar. */
class KeepAliveService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("link", "Claude bağlantısı", NotificationManager.IMPORTANCE_LOW)
            )
            Notification.Builder(this, "link")
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val note = builder.setContentTitle("Black Browser")
            .setContentText("Claude bağlantısı açık")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(1, note)
        // Süresiz kilit: eskiden 1 saatte kendiliğinden düşüyor ve bağlantı sessizce kopuyordu.
        if (lock?.isHeld != true) {
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "black:link").apply { setReferenceCounted(false); acquire() }
        }
        // Sistem servisi kapatırsa (bellek baskısı vb.) yeniden başlatmayı dener.
        return START_STICKY
    }

    override fun onDestroy() {
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        super.onDestroy()
    }
}
