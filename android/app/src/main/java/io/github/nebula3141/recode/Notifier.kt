package io.github.nebula3141.recode

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner

// "Claude needs you" notifications, like the PC's attention bubble. A notification is posted
// once per session when it starts waiting on you (or finishes, if wanted), and removed when
// that's no longer true. Nothing is posted while ReCode is on screen.
object Notifier {
    const val CH_ATTENTION = "attention"
    const val CH_WATCH = "watch"
    const val EXTRA_SESSION = "session"
    private val shown = mutableMapOf<String, String>() // sessionId -> kind

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ATTENTION, "Claude needs you", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When a Claude Code session on your PC is waiting for you or has finished"
        })
        nm.createNotificationChannel(NotificationChannel(CH_WATCH, "Connection to PC", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown while ReCode keeps watching your sessions in the background"
            setShowBadge(false)
        })
    }

    private fun foreground() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun openIntent(ctx: Context, sessionId: String?): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (sessionId != null) i.putExtra(EXTRA_SESSION, sessionId)
        return PendingIntent.getActivity(ctx, sessionId?.hashCode() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun onAttention(ctx: Context, items: List<Attention>) {
        val prefs = Repo.prefs
        val wanted = items.filter { it.kind == "waiting" || (it.kind == "finished" && prefs.notifyFinished) }
        val nm = NotificationManagerCompat.from(ctx)
        val now = wanted.associate { it.sessionId to it.kind }
        for (id in shown.keys - now.keys) nm.cancel(id.hashCode())
        val allowed = prefs.notify && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        for (a in wanted) {
            if (shown[a.sessionId] == a.kind) continue
            if (!allowed || foreground()) continue
            val title = if (a.kind == "waiting") "Claude needs you" else "Claude finished"
            val text = a.title + (a.waitingFor?.let { " — $it" } ?: "")
            val n = NotificationCompat.Builder(ctx, CH_ATTENTION)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setColor(0xFFE10600.toInt())
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationCompat.Builder(ctx, CH_ATTENTION).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).build())
                .setAutoCancel(true)
                .setContentIntent(openIntent(ctx, a.sessionId))
                .build()
            try { nm.notify(a.sessionId.hashCode(), n) } catch (_: SecurityException) { }
        }
        shown.clear(); shown.putAll(now)
    }

    fun clearAll(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        for (id in shown.keys) nm.cancel(id.hashCode())
        shown.clear()
    }
}
