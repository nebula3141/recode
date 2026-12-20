package io.github.nebula3141.recode

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface Conn {
    data object Unpaired : Conn
    data object Connecting : Conn
    data class Online(val host: String, val hello: Hello) : Conn
    data class Offline(val message: String) : Conn
}

// The one connection to the PC, shared by the screens and the notification service. It stays
// up while anything holds it (the app on screen, or the watch service) and reconnects with
// backoff, immediately when the network changes.
@SuppressLint("StaticFieldLeak")
object Repo {
    private lateinit var ctx: Context
    lateinit var prefs: Prefs
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _pairing = MutableStateFlow<Pairing?>(null)
    val pairing: StateFlow<Pairing?> = _pairing
    private val _conn = MutableStateFlow<Conn>(Conn.Unpaired)
    val conn: StateFlow<Conn> = _conn
    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state
    // Why this phone was last unpaired without the user asking, shown on the pairing screen.
    private val _removed = MutableStateFlow<String?>(null)
    val removed: StateFlow<String?> = _removed
    fun clearRemoved() { _removed.value = null }

    private var api: Api? = null
    private var holders = 0
    private var loop: Job? = null
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var refreshJob: Job? = null

    fun init(c: Context) {
        ctx = c.applicationContext
        prefs = Prefs(ctx)
        setPairing(SecureStore.load(ctx))
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { kick.trySend(Unit) }
        })
    }

    private fun setPairing(p: Pairing?) {
        _pairing.value = p
        api = p?.let { Api(it) }
        if (p == null) { _conn.value = Conn.Unpaired; _state.value = null }
    }

    fun paired(p: Pairing) {
        _removed.value = null
        SecureStore.save(ctx, p)
        setPairing(p)
        restart()
    }

    // Forget the PC. Tells the PC first when it can be reached, so it drops this phone's key too.
    suspend fun unpair() {
        val a = api
        if (a != null) runCatching { withTimeoutOrNull(5000) { a.unpair() } }
        forget()
    }

    private fun forget() {
        loop?.cancel(); loop = null
        SecureStore.clear(ctx)
        setPairing(null)
        Notifier.clearAll(ctx)
        WatchService.stop(ctx)
    }

    private fun removedByPc() {
        val pc = _pairing.value?.pc ?: "The PC"
        forget()
        _removed.value = "$pc removed this phone, or got a new certificate. Pair again to keep using ReCode here."
    }

    fun acquire() { holders++; ensureLoop() }
    fun release() { holders = maxOf(0, holders - 1); if (holders == 0) { loop?.cancel(); loop = null } }
    fun retryNow() { kick.trySend(Unit); ensureLoop() }

    private fun restart() { loop?.cancel(); loop = null; ensureLoop() }

    private fun ensureLoop() {
        if (loop?.isActive == true || holders == 0 || api == null) return
        loop = scope.launch {
            var backoff = 1000L
            while (isActive) {
                val a = api ?: break
                if (_conn.value !is Conn.Online) _conn.value = Conn.Connecting
                try {
                    val (host, hello) = a.findHost()
                    if (host != _pairing.value?.lastHost) _pairing.value?.let { p -> val np = p.copy(lastHost = host); _pairing.value = np; runCatching { SecureStore.save(ctx, np) } }
                    _conn.value = Conn.Online(host, hello)
                    backoff = 1000L
                    refresh()
                    val err = a.streamUntilClosed(host) { onUpdate(it) }
                    if (err is Unpaired) throw err
                    a.host = null // look for the best address again
                } catch (e: Unpaired) {
                    removedByPc()
                    break
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _conn.value = Conn.Offline(e.message ?: "Can't reach the PC")
                    withTimeoutOrNull(backoff) { kick.receive() }
                    backoff = minOf(backoff * 2, 30_000L)
                }
            }
        }
    }

    suspend fun refresh() {
        val a = api ?: return
        val s = a.get("/api/state", State.serializer())
        _state.value = s
        Notifier.onAttention(ctx, s.attention)
    }

    private fun onUpdate(u: LiveUpdate) {
        val cur = _state.value
        if (cur == null || u.rev != cur.meta.rev) {
            // Transcripts changed: fetch the full state, coalescing bursts.
            refreshJob?.cancel()
            refreshJob = scope.launch { delay(400); runCatching { refresh() } }
        } else {
            _state.value = cur.copy(live = u.live, attention = u.attention)
            Notifier.onAttention(ctx, u.attention)
        }
    }

    // For screens: run a call against the PC.
    suspend fun <T> call(block: suspend Api.() -> T): T {
        val a = api ?: throw Unpaired()
        try {
            return a.block()
        } catch (e: Unpaired) {
            removedByPc(); throw e
        }
    }

    val deviceName: String get() = Build.MODEL ?: "Android phone"
}
