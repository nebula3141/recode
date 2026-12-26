package io.github.nebula3141.recode

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat

// Keeps the connection to the PC open while ReCode isn't on screen, so "Claude needs you"
// notifications arrive. Only runs when notifications are turned on in ReCode's settings.
class WatchService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = Notifier.screen(ctx, intent.action == Intent.ACTION_SCREEN_OFF)
    }

    override fun onCreate() {
        super.onCreate()
        val n = notification(this)
        try {
            ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (_: Exception) {
            stopSelf(); return
        }
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) })
        Repo.acquire()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Repo.pairing.value == null || !Repo.prefs.notify) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        if (running) { Repo.release(); unregisterReceiver(screen) }
        running = false
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false
            private set

        // Android only allows starting this from the foreground, or from BootReceiver.
        fun sync(ctx: Context) {
            if (Repo.pairing.value != null && Repo.prefs.notify && Notifier.allowed(ctx)) {
                if (!running) try { ctx.startForegroundService(Intent(ctx, WatchService::class.java)) } catch (_: Exception) { }
            } else stop(ctx)
        }

        private fun notification(ctx: Context) = NotificationCompat.Builder(ctx, Notifier.CH_WATCH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Watching Claude Code on ${Repo.pairing.value?.pc ?: "your PC"}")
            .setContentText("You'll be notified when a session needs you")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifier.openIntent(ctx))
            .build()

        // The PC being watched changed.
        fun refresh(ctx: Context) {
            if (running) try { NotificationManagerCompat.from(ctx).notify(1, notification(ctx)) } catch (_: SecurityException) { }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WatchService::class.java)) }
    }
}

// Android stops the service when the phone restarts and when ReCode is updated.
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) WatchService.sync(ctx)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.replaced(ctx)
    }
}
