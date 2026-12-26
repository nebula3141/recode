package io.github.nebula3141.recode

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

// "Claude needs you" notifications, like the PC's attention bubble. A notification is posted
// once per session when it starts waiting on you (or finishes, if wanted), again for each new
// request, and removed when that's no longer true. Nothing is posted while ReCode is on screen.
//
// A request shows the command or edit itself. "Review" opens it in ReCode, where allowing it
// needs a fingerprint or screen lock; "Deny" works from the notification once the phone is
// unlocked. A locked screen shows only that Claude needs you.
object Notifier {
    const val CH_ATTENTION = "attention"
    const val CH_WATCH = "watch"
    const val CH_INFO = "info"
    const val EXTRA_SESSION = "session"
    const val EXTRA_APPROVAL = "approval"
    const val EXTRA_SCREEN = "screen"
    private const val ID_COST = 2
    private const val ID_UPDATE = 3
    private val shown = mutableMapOf<String, String>() // sessionId -> kind, or the request id
    private val posted = mutableMapOf<String, Pair<Attention, AskDetail?>>() // what is in the shade now
    // Android's own "private" setting still shows everything on the lock screen unless the
    // user turned that off, so ReCode leaves the text out itself while the phone is locked.
    private var screenOff = false
    private fun hush(ctx: Context) = screenOff || ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked

    fun screen(ctx: Context, off: Boolean) {
        screenOff = off
        for ((a, d) in posted.values.toList()) draw(ctx, a, d)
    }

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ATTENTION, "Claude needs you", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When a Claude Code session on your PC is waiting for you or has finished"
        })
        nm.createNotificationChannel(NotificationChannel(CH_WATCH, "Connection to PC", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown while ReCode keeps watching your sessions in the background"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_INFO, "Cost alerts and updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "When a day's estimated cost passes your limit, or a new version of ReCode is out"
        })
    }

    private fun foreground() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || (Build.VERSION.SDK_INT < 33 && NotificationManagerCompat.from(ctx).areNotificationsEnabled())

    fun openIntent(ctx: Context, sessionId: String? = null, approval: String? = null, screen: String? = null): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (sessionId != null) i.putExtra(EXTRA_SESSION, sessionId)
        if (approval != null) i.putExtra(EXTRA_APPROVAL, approval)
        if (screen != null) i.putExtra(EXTRA_SCREEN, screen)
        val code = (approval ?: sessionId ?: screen)?.hashCode() ?: 0
        return PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun keyOf(a: Attention) = if (a.kind == "waiting") a.approval?.id ?: "waiting" else a.kind

    fun onAttention(ctx: Context, items: List<Attention>) {
        val prefs = Repo.prefs
        val wanted = items.filter { it.kind == "waiting" || (it.kind == "finished" && prefs.notifyFinished) }
        val nm = NotificationManagerCompat.from(ctx)
        val now = wanted.associate { it.sessionId to keyOf(it) }
        for (id in shown.keys - now.keys) { nm.cancel(id.hashCode()); posted.remove(id) }
        val fresh = wanted.filter { shown[it.sessionId] != keyOf(it) }
        shown.clear(); shown.putAll(now)
        if (!prefs.notify || !allowed(ctx) || foreground()) { fresh.forEach { nm.cancel(it.sessionId.hashCode()); posted.remove(it.sessionId) }; return }
        for (a in fresh) {
            val ask = a.approval
            if (a.kind != "waiting" || ask == null) { post(ctx, a, null); continue }
            // Fetch what is being asked, so the notification shows it word for word.
            Repo.scope.launch {
                val d = withTimeoutOrNull(5000) { runCatching { Repo.askDetail(ask.id) }.getOrNull() }
                if (shown[a.sessionId] == ask.id && !foreground()) post(ctx, a, d)
            }
        }
    }

    private const val MAX_BODY = 700

    fun bodyOf(d: AskDetail): String = when (d.kind) {
        "question" -> d.questions.joinToString("\n") { q -> q.question + q.options.joinToString("") { "\n• " + it.label } }
        else -> d.parts.filter { it.text.isNotBlank() }.joinToString("\n") { it.text.trim() }
    }

    private fun post(ctx: Context, a: Attention, d: AskDetail?) {
        NotificationManagerCompat.from(ctx).cancel(a.sessionId.hashCode()) // so a new request alerts again
        posted[a.sessionId] = a to d
        draw(ctx, a, d)
    }

    private fun draw(ctx: Context, a: Attention, d: AskDetail?) {
        val ask = a.approval
        if (hush(ctx)) {
            val b = NotificationCompat.Builder(ctx, CH_ATTENTION).setSmallIcon(R.drawable.ic_stat).setContentTitle(if (a.kind == "waiting") "Claude needs you" else "Claude finished")
                .setContentText("Unlock to see more").setColor(0xFFE10600.toInt()).setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(openIntent(ctx, a.sessionId, ask?.id))
            if (ask != null && ask.expiresAt > 0) b.setTimeoutAfter(maxOf(1000L, ask.expiresAt - System.currentTimeMillis()))
            notify(ctx, a.sessionId.hashCode(), b)
            return
        }
        val title = when {
            a.kind != "waiting" -> "Claude finished"
            ask == null -> "Claude needs you"
            ask.kind == "question" -> "Claude has a question"
            ask.kind == "plan" -> "Claude has a plan"
            else -> "Allow ${ask.tool}?"
        }
        val line = when {
            ask != null -> ask.summary.ifBlank { a.title }
            a.kind == "finished" -> Repo.runs.value.firstOrNull { it.sessionId == a.sessionId && it.status == "done" }?.text?.trim()?.ifBlank { null } ?: a.title
            else -> a.title + (a.waitingFor?.let { " — $it" } ?: "")
        }
        val full = d?.let { bodyOf(it) }?.ifBlank { null } ?: line
        val cut = full.length > MAX_BODY || d?.truncated == true
        val b = NotificationCompat.Builder(ctx, CH_ATTENTION)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(line)
            .setSubText(a.title.takeIf { it != line }?.take(60))
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (cut) full.take(MAX_BODY) + "…\n(Open to see all of it)" else full))
            .setColor(0xFFE10600.toInt())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(ctx, CH_ATTENTION).setSmallIcon(R.drawable.ic_stat).setContentTitle(if (a.kind == "waiting") "Claude needs you" else "Claude finished").build())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(ctx, a.sessionId, ask?.id))
            .setDeleteIntent(PendingIntent.getBroadcast(ctx, a.sessionId.hashCode(), Intent(ctx, DismissReceiver::class.java).putExtra(EXTRA_SESSION, a.sessionId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        if (ask != null) {
            b.addAction(0, when (ask.kind) { "question" -> "Answer"; "plan" -> "Read plan"; else -> "Review and allow" }, openIntent(ctx, a.sessionId, ask.id))
            // Denying needs the phone unlocked; before Android 12 that can't be asked for here.
            if (ask.kind == "tool" && Build.VERSION.SDK_INT >= 31) {
                val i = Intent(ctx, DenyReceiver::class.java).putExtra(EXTRA_APPROVAL, ask.id).putExtra(EXTRA_SESSION, a.sessionId)
                val pi = PendingIntent.getBroadcast(ctx, ask.id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(NotificationCompat.Action.Builder(0, "Deny", pi).setAuthenticationRequired(true).build())
            }
            if (ask.expiresAt > 0) b.setTimeoutAfter(maxOf(1000L, ask.expiresAt - System.currentTimeMillis()))
        }
        notify(ctx, a.sessionId.hashCode(), b)
    }

    private fun notify(ctx: Context, id: Int, b: NotificationCompat.Builder) { try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (_: SecurityException) { } }

    fun cancel(ctx: Context, sessionId: String) { posted.remove(sessionId); NotificationManagerCompat.from(ctx).cancel(sessionId.hashCode()) }
    fun dismissed(sessionId: String) { posted.remove(sessionId) }
    // On screen now: tapped notifications must not come back when the phone locks.
    fun opened(ctx: Context) { for (id in posted.keys.toList()) cancel(ctx, id) }

    fun failed(ctx: Context, sessionId: String, message: String) {
        notify(ctx, sessionId.hashCode(), NotificationCompat.Builder(ctx, CH_ATTENTION).setSmallIcon(R.drawable.ic_stat).setContentTitle("Couldn't deny it").setContentText(message)
            .setColor(0xFFE10600.toInt()).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(openIntent(ctx, sessionId)))
    }

    fun cost(ctx: Context, today: Double, limit: Int) {
        if (!allowed(ctx)) return
        notify(ctx, ID_COST, NotificationCompat.Builder(ctx, CH_INFO).setSmallIcon(R.drawable.ic_stat).setColor(0xFFE10600.toInt())
            .setContentTitle("Claude Code passed $$limit today").setContentText(String.format(Locale.US, "About $%.2f so far, at API prices", today))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(openIntent(ctx, screen = "usage")))
    }

    fun update(ctx: Context, version: String) {
        if (!allowed(ctx)) return
        notify(ctx, ID_UPDATE, NotificationCompat.Builder(ctx, CH_INFO).setSmallIcon(R.drawable.ic_stat).setColor(0xFFE10600.toInt())
            .setContentTitle("ReCode $version is out").setContentText("Tap to update").setAutoCancel(true).setContentIntent(openIntent(ctx, screen = "settings")))
    }

    // After an update, which closes ReCode if it was open.
    fun updated(ctx: Context, version: String) {
        if (!allowed(ctx)) return
        notify(ctx, ID_UPDATE, NotificationCompat.Builder(ctx, CH_INFO).setSmallIcon(R.drawable.ic_stat).setColor(0xFFE10600.toInt()).setSilent(true)
            .setContentTitle("ReCode was updated").setContentText("Now on version $version").setAutoCancel(true).setContentIntent(openIntent(ctx)))
    }

    fun clearAll(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        for (id in shown.keys) nm.cancel(id.hashCode())
        shown.clear(); posted.clear()
    }
}

class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) { intent.getStringExtra(Notifier.EXTRA_SESSION)?.let { Notifier.dismissed(it) } }
}

// "Deny" on a notification. Only this app can send it.
class DenyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(Notifier.EXTRA_APPROVAL) ?: return
        val session = intent.getStringExtra(Notifier.EXTRA_SESSION) ?: return
        val done = goAsync()
        Repo.scope.launch {
            try {
                val ok = withTimeoutOrNull(9000) { Repo.answer(id, "deny", Repo.askDetail(id).digest); true }
                if (ok == true) Notifier.cancel(ctx, session) else Notifier.failed(ctx, session, "The PC didn't answer in time")
            } catch (e: ApiError) {
                if (e.status == 404 || e.status == 410) Notifier.cancel(ctx, session) else Notifier.failed(ctx, session, e.message ?: "")
            } catch (e: Exception) {
                Notifier.failed(ctx, session, e.message ?: "Can't reach the PC")
            } finally { done.finish() }
        }
    }
}
