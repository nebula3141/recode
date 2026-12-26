package io.github.nebula3141.recode

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

sealed interface Conn {
    data object Unpaired : Conn
    data object Connecting : Conn
    data class Online(val host: String, val hello: Hello) : Conn
    data class Offline(val message: String) : Conn
}

// Whether this phone can approve requests on the PC being shown.
enum class Approver { Unknown, Off, NoScreenLock, KeyChanged, Ready }

// The little the widget and the tile need, kept for when there is no connection.
@Serializable
data class Glance(val pc: String = "", val waiting: Int = 0, val working: Int = 0, val at: Long = 0, val titles: List<String> = emptyList())

// The one connection to the PC being shown, shared by the screens and the notification
// service. It stays up while anything holds it (the app on screen, or the watch service) and
// reconnects with backoff, immediately when the network changes.
@SuppressLint("StaticFieldLeak")
object Repo {
    private lateinit var ctx: Context
    lateinit var prefs: Prefs
        private set
    // Everything here runs on the main thread, so state needs no locks.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _vault = MutableStateFlow(Vault())
    val vault: StateFlow<Vault> = _vault
    private val _pairing = MutableStateFlow<Pairing?>(null)
    val pairing: StateFlow<Pairing?> = _pairing
    private val _conn = MutableStateFlow<Conn>(Conn.Unpaired)
    val conn: StateFlow<Conn> = _conn
    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state
    private val _policy = MutableStateFlow(Policy())
    val policy: StateFlow<Policy> = _policy
    private val _features = MutableStateFlow<Set<String>>(emptySet())
    val features: StateFlow<Set<String>> = _features
    private val _approver = MutableStateFlow(Approver.Unknown)
    val approver: StateFlow<Approver> = _approver
    private val _asks = MutableStateFlow<List<Ask>>(emptyList())
    val asks: StateFlow<List<Ask>> = _asks
    // Background runs on the PC, newest first.
    private val _runs = MutableStateFlow<List<Run>>(emptyList())
    val runs: StateFlow<List<Run>> = _runs
    private val _queue = MutableStateFlow(QueueBrief())
    val queue: StateFlow<QueueBrief> = _queue
    // Why this phone was last unpaired without the user asking, shown on the pairing screen.
    private val _removed = MutableStateFlow<String?>(null)
    val removed: StateFlow<String?> = _removed

    private var api: Api? = null
    private var holders = 0
    private var loop: Job? = null
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var refreshJob: Job? = null
    private var enrolJob: Job? = null
    private var costCheckedAt = 0L

    fun init(c: Context) {
        ctx = c.applicationContext
        prefs = Prefs(ctx)
        _vault.value = SecureStore.load(ctx)
        show(_vault.value.current)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { kick.trySend(Unit); scope.launch { onNetwork(network) } }
        })
    }

    // The phone moved to another network (Wi-Fi to mobile, say). The open stream would look
    // alive for up to a minute with nothing coming through, so start it again now.
    private var network: Network? = null
    private var stream: Job? = null
    private suspend fun onNetwork(n: Network) {
        val moved = network != null && network != n
        network = n
        if (moved) { stream?.cancel(); api?.dropConnections() }
    }

    private fun setVault(v: Vault) { _vault.value = v; SecureStore.save(ctx, v) }

    // Start showing this PC: nothing of the previous one may stay on screen.
    private fun show(p: Pairing?) {
        loop?.cancel(); loop = null; refreshJob?.cancel(); enrolJob?.cancel()
        _state.value = null; _asks.value = emptyList(); _runs.value = emptyList(); _queue.value = QueueBrief()
        _policy.value = Policy(); _features.value = emptySet(); _approver.value = Approver.Unknown
        costCheckedAt = 0
        api = p?.let { Api(it) }
        _pairing.value = p
        _conn.value = if (p == null) Conn.Unpaired else Conn.Connecting
    }

    fun paired(p: Pairing) {
        _removed.value = null
        // Pairing the same PC again replaces the old pairing.
        val old = _vault.value.pairings.filter { it.pin == p.pin }
        old.forEach { o -> scope.launch { runCatching { withTimeoutOrNull(5000) { Api(o).unpair() } } }; ApproveKey.delete(o.deviceId) }
        setVault(Vault(_vault.value.pairings - old.toSet() + p, p.deviceId))
        Notifier.clearAll(ctx)
        show(p)
        ensureLoop()
        WatchService.refresh(ctx)
    }

    fun switchTo(deviceId: String) {
        if (_pairing.value?.deviceId == deviceId) return
        val p = _vault.value.pairings.firstOrNull { it.deviceId == deviceId } ?: return
        setVault(_vault.value.copy(active = deviceId))
        Notifier.clearAll(ctx)
        show(p)
        ensureLoop()
        WatchService.refresh(ctx)
    }

    // Forget a PC. Tells it first when it can be reached, so it drops this phone's key too.
    suspend fun unpair(p: Pairing) {
        val a = if (p.deviceId == _pairing.value?.deviceId) api else Api(p)
        if (a != null) runCatching { withTimeoutOrNull(5000) { a.unpair() } }
        forget(p.deviceId)
    }

    private fun forget(deviceId: String) {
        ApproveKey.delete(deviceId)
        val wasShown = _pairing.value?.deviceId == deviceId
        val left = _vault.value.pairings.filter { it.deviceId != deviceId }
        setVault(Vault(left, if (wasShown) left.firstOrNull()?.deviceId else _vault.value.active))
        if (!wasShown) return
        Notifier.clearAll(ctx)
        prefs.glance = ""
        show(_vault.value.current)
        if (left.isEmpty()) WatchService.stop(ctx) else { ensureLoop(); WatchService.refresh(ctx) }
        Glances.changed(ctx)
    }

    private fun removedByPc() {
        val p = _pairing.value ?: return
        forget(p.deviceId)
        _removed.value = "${p.pc} removed this phone, or got a new certificate. Pair again to keep using ReCode with it."
    }

    fun clearRemoved() { _removed.value = null }

    fun acquire() { holders++; ensureLoop() }
    fun release() { holders = maxOf(0, holders - 1); if (holders == 0) { loop?.cancel(); loop = null } }
    fun retryNow() { kick.trySend(Unit); ensureLoop() }

    private fun ensureLoop() {
        if (loop?.isActive == true || holders == 0 || api == null) return
        val a = api!!
        loop = scope.launch {
            var backoff = 1000L
            while (isActive) {
                if (_conn.value !is Conn.Online) _conn.value = Conn.Connecting
                try {
                    val (host, hello) = a.findHost()
                    if (host != _pairing.value?.lastHost) remember(a.pairing.deviceId, host)
                    _conn.value = Conn.Online(host, hello)
                    _features.value = hello.features.toSet()
                    _policy.value = hello.policy
                    enrol(a, hello)
                    refresh()
                    val since = SystemClock.elapsedRealtime()
                    var err: Throwable? = null
                    val s = launch { err = a.streamUntilClosed(host, onRun = { scope.launch { if (api === a) onRun(it) } }) { u -> scope.launch { if (api === a) onUpdate(u) } } }
                    stream = s
                    s.join()
                    val moved = s.isCancelled
                    (err as? Unpaired)?.let { throw it }
                    a.host = null // look for the best address again
                    // A stream that ends right away would otherwise be reopened in a tight loop.
                    if (moved || SystemClock.elapsedRealtime() - since > 5000) backoff = 1000L
                    else { withTimeoutOrNull(backoff) { kick.receive() }; backoff = minOf(backoff * 2, 30_000L) }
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

    private fun remember(deviceId: String, host: String) {
        val np = _vault.value.pairings.map { if (it.deviceId == deviceId) it.copy(lastHost = host) else it }
        runCatching { setVault(_vault.value.copy(pairings = np)) }
        if (_pairing.value?.deviceId == deviceId) _pairing.value = np.first { it.deviceId == deviceId }
    }

    // ---------- this phone's approval key ----------

    private fun enrol(a: Api, known: Hello?) {
        enrolJob?.cancel()
        if (!_policy.value.approve || "approve" !in _features.value) { _approver.value = Approver.Off; return }
        if (!ApproveKey.hasScreenLock(ctx)) { _approver.value = Approver.NoScreenLock; return }
        enrolJob = scope.launch {
            // Tried a few times: one lost request must not leave "Setting up approvals…" there.
            repeat(5) { n -> if (tryEnrol(a, known.takeIf { n == 0 })) return@launch; delay(2000L shl n) }
        }
    }

    private suspend fun tryEnrol(a: Api, known: Hello?): Boolean = runCatching {
        val hello = known ?: a.hello(a.host ?: (_conn.value as? Conn.Online)?.host ?: throw java.io.IOException("Not connected"))
        val id = a.pairing.deviceId
        val mine = withContext(Dispatchers.IO) { ApproveKey.publicKey(id) }
        _approver.value = when {
            hello.approverKey == null -> { a.enrolApprover(mine ?: withContext(Dispatchers.IO) { ApproveKey.create(id) }); Approver.Ready }
            mine != null && ApproveKey.fingerprint(mine) == hello.approverKey -> Approver.Ready
            else -> Approver.KeyChanged // the PC only takes a new key with a new pairing
        }
    }.isSuccess

    // After the user sets a screen lock, or comes back to the app.
    fun checkApprover() { val a = api ?: return; if (_approver.value == Approver.NoScreenLock || _approver.value == Approver.Unknown) if (_conn.value is Conn.Online) enrol(a, null) }

    suspend fun askDetail(id: String): AskDetail = call { get("/api/approvals/$id", AskDetail.serializer()) }

    suspend fun answer(id: String, decision: String, digest: String, message: String? = null, answers: String? = null, signature: String? = null) {
        call {
            post("/api/approvals/$id", buildJsonObject {
                put("decision", decision); put("digest", digest)
                message?.takeIf { it.isNotBlank() }?.let { put("message", it) }
                answers?.let { put("answers", it) }
                signature?.let { put("signature", it) }
            })
        }
        dropAsk(id)
    }

    fun dropAsk(id: String) { _asks.value = _asks.value.filter { it.id != id } }

    // ---------- live state ----------

    suspend fun refresh() {
        val a = api ?: return
        val s = a.get("/api/state", State.serializer())
        if (api !== a) return
        _state.value = s
        _asks.value = s.approvals
        _runs.value = s.jobs
        glance(s.live, s.attention, s.jobs)
        Notifier.onAttention(ctx, s.attention)
        checkCost(a)
    }

    private fun refreshSoon() { refreshJob?.cancel(); refreshJob = scope.launch { delay(400); runCatching { refresh() } } }

    private fun onUpdate(u: LiveUpdate) {
        val p = u.policy
        if (p != null && p != _policy.value) { _policy.value = p; api?.let { enrol(it, null) }; if (!p.approve) _runs.value = emptyList() }
        _asks.value = u.approvals
        u.queue?.let { _queue.value = it }
        val active = u.jobs.associateBy { it.id }
        val mine = _runs.value
        // Updates carry no text; that comes through onRun.
        _runs.value = u.jobs.filter { j -> mine.none { it.id == j.id } } + mine.map { m -> active[m.id]?.copy(text = m.text) ?: m }
        glance(u.live, u.attention, u.jobs)
        Notifier.onAttention(ctx, u.attention)
        val cur = _state.value
        if (cur != null) _state.value = cur.copy(live = u.live, attention = u.attention)
        // Transcripts changed, or a run ended while we weren't listening: fetch everything.
        if (cur == null || u.rev != cur.meta.rev || mine.any { it.status == "running" && it.id !in active }) refreshSoon()
    }

    private fun onRun(r: Run) {
        if (!_policy.value.approve) return
        _runs.value = if (_runs.value.any { it.id == r.id }) _runs.value.map { if (it.id == r.id) r else it } else listOf(r) + _runs.value
    }

    fun started(r: Run) = onRun(r)

    // ---------- widget, tile, cost alert ----------

    private fun glance(live: List<Live>, attention: List<Attention>, runs: List<Run>) {
        val waiting = attention.filter { it.kind == "waiting" }
        val working = live.count { it.status == "busy" } + runs.count { it.status == "running" && waiting.none { w -> w.sessionId == it.sessionId } }
        val g = Glance(_pairing.value?.pc ?: "", waiting.size, working, System.currentTimeMillis(), waiting.take(3).map { it.title.take(80) })
        val old = readGlance()
        if (old != null && old.copy(at = 0) == g.copy(at = 0) && g.at - old.at < 10 * 60_000) return
        prefs.glance = JsonCfg.encodeToString(Glance.serializer(), g)
        Glances.changed(ctx)
    }

    fun readGlance(): Glance? = prefs.glance.takeIf { it.isNotEmpty() }?.let { runCatching { JsonCfg.decodeFromString(Glance.serializer(), it) }.getOrNull() }

    // One short look at the PC for the widget and the tile. False when it can't be reached.
    suspend fun peek(): Boolean {
        if (holders > 0 && _conn.value is Conn.Online) return true
        val a = api ?: return false
        return withTimeoutOrNull(8000) {
            runCatching {
                val (host, _) = a.findHost()
                val u = a.firstUpdate(host)
                if (u != null) glance(u.live, u.attention, u.jobs)
                else { val s = a.get("/api/state", State.serializer()); glance(s.live, s.attention, s.jobs) }
            }.isSuccess
        } ?: false
    }

    private fun checkCost(a: Api) {
        val limit = prefs.costAlert
        if (limit <= 0 || "usage" !in _features.value) return
        val now = SystemClock.elapsedRealtime()
        if (costCheckedAt > 0 && now - costCheckedAt < 15 * 60_000) return
        costCheckedAt = now
        val key = LocalDate.now().toString() + a.pairing.deviceId
        if (prefs.costAlerted == key) return
        scope.launch {
            val today = runCatching { a.get("/api/usage?days=1", Usage.serializer()).today.cost }.getOrNull() ?: return@launch
            if (today >= limit && prefs.costAlerted != key) { prefs.costAlerted = key; Notifier.cost(ctx, today, limit) }
        }
    }

    fun recheckCost() { costCheckedAt = 0; prefs.costAlerted = ""; val a = api ?: return; if (_conn.value is Conn.Online) checkCost(a) }

    // For screens: run a call against the PC.
    suspend fun <T> call(block: suspend Api.() -> T): T {
        val a = api ?: throw Unpaired()
        try {
            return a.block()
        } catch (e: Unpaired) {
            if (api === a) removedByPc()
            throw e
        }
    }

    val deviceName: String get() = Build.MODEL ?: "Android phone"
}
