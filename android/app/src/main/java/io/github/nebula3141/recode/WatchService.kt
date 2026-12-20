package io.github.nebula3141.recode

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

// Keeps the connection to the PC open while ReCode isn't on screen, so "Claude needs you"
// notifications arrive. Only runs when notifications are turned on in ReCode's settings.
class WatchService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val pc = Repo.pairing.value?.pc ?: "your PC"
        val n = NotificationCompat.Builder(this, Notifier.CH_WATCH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Watching Claude Code on $pc")
            .setContentText("You'll be notified when a session needs you")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifier.openIntent(this, null))
            .build()
        try {
            ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (_: Exception) {
            stopSelf(); return
        }
        Repo.acquire()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Repo.pairing.value == null || !Repo.prefs.notify) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        if (running) Repo.release()
        running = false
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false
            private set

        // Call from the foreground (Android doesn't allow starting this from the background).
        fun sync(ctx: Context) {
            if (Repo.pairing.value != null && Repo.prefs.notify) {
                if (!running) try { ctx.startForegroundService(Intent(ctx, WatchService::class.java)) } catch (_: Exception) { }
            } else stop(ctx)
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WatchService::class.java)) }
    }
}
