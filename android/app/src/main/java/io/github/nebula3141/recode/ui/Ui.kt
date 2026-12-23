package io.github.nebula3141.recode.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.nebula3141.recode.ApiError
import io.github.nebula3141.recode.Ask
import io.github.nebula3141.recode.ImageData
import io.github.nebula3141.recode.JsonCfg
import io.github.nebula3141.recode.LaunchOpts
import io.github.nebula3141.recode.LaunchResult
import io.github.nebula3141.recode.Live
import io.github.nebula3141.recode.Recovery
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Run
import io.github.nebula3141.recode.RunRequest
import io.github.nebula3141.recode.Session
import io.github.nebula3141.recode.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface Route {
    data object Home : Route
    data object Sessions : Route
    data object Running : Route
    data object Projects : Route
    data object More : Route
    data object Prompts : Route
    data object Timeline : Route
    data object Insights : Route
    data object Settings : Route
    data object Tasks : Route
    data object Usage : Route
    data object AddPc : Route
    data class SessionR(val id: String) : Route
    data class Approval(val id: String) : Route
}

val TABS = listOf(Route.Home, Route.Sessions, Route.Tasks, Route.Projects, Route.More)

// A task being written: for an existing session, or a new one in a folder.
data class TaskDraft(val sessionId: String? = null, val cwd: String? = null, val text: String = "", val title: String? = null)

// A launch with Remote Control that we wait on, to hand the session to the Claude app once it
// runs and has its claude.ai link. sessionId is null for a new session or a fork: then it's
// the process that wasn't there before (oldPids). oldLink is the link it had before; Claude
// Code usually reconnects to the same one, so it being old doesn't mean it's dead.
data class Tracking(val sessionId: String?, val cwd: String?, val oldPids: Set<Int>, val oldLink: String?, val title: String, val already: Boolean)

val ELEVATED = setOf("bypassPermissions", "dontAsk", "auto")

// App-wide UI state and actions. Calls go through Repo to the PC; failures become toasts.
class Ui(private val ctx: Context, private val scope: CoroutineScope) {
    val stack = mutableStateListOf<Route>(Route.Home)
    val route get() = stack.last()
    var launchInit by mutableStateOf<LaunchOpts?>(null)
    var tracking by mutableStateOf<Tracking?>(null)
    var reconnect by mutableStateOf<Session?>(null)
    var busy by mutableStateOf(false)
    var task by mutableStateOf<TaskDraft?>(null)

    // Unsent replies survive moving between screens.
    val drafts = mutableStateMapOf<String, String>()
    val pictures = mutableStateMapOf<String, List<ImageData>>()
    var sending by mutableStateOf<String?>(null)

    fun go(r: Route) { if (stack.last() != r) stack.add(r) }
    fun tab(r: Route) { stack.clear(); stack.add(r) }
    fun back(): Boolean { if (stack.size > 1) { stack.removeAt(stack.size - 1); return true }; if (route != Route.Home) { tab(Route.Home); return true }; return false }

    private val state: State? get() = Repo.state.value
    fun liveOf(id: String): Live? = state?.live?.firstOrNull { it.sessionId == id }
    fun session(id: String): Session? = state?.let { s -> s.sessions.firstOrNull { it.id == id } ?: s.earlier.firstOrNull { it.id == id } }

    private fun run(okMsg: String? = null, block: suspend () -> Unit) {
        scope.launch {
            try { block(); okMsg?.let { toast(ctx, it) } } catch (e: Exception) { toast(ctx, e.message ?: "Something went wrong") }
        }
    }

    // Show nothing of the previous PC after switching.
    fun reset() { tab(Route.Home); launchInit = null; tracking = null; reconnect = null; task = null; drafts.clear(); pictures.clear() }

    // A message Claude answers in the background on the PC, in this session or a new one.
    fun send(r: RunRequest, key: String?, onSent: (Run) -> Unit = {}) {
        if (sending != null) return
        sending = key ?: ""
        scope.launch {
            try {
                val run = Repo.call { post("/api/jobs", JsonCfg.encodeToJsonElement(RunRequest.serializer(), r), Run.serializer()) }
                if (key != null) { drafts.remove(key); pictures.remove(key) }
                Repo.started(run)
                onSent(run)
            } catch (e: Exception) { toast(ctx, e.message ?: "Couldn't send it") } finally { sending = null }
        }
    }
    fun stopRun(id: String) = run { Repo.call { post("/api/jobs/$id/stop", JsonObject(emptyMap())) } }

    fun addTask(r: RunRequest, onAdded: () -> Unit) = run("Added to tasks") { Repo.call { post("/api/queue", JsonCfg.encodeToJsonElement(RunRequest.serializer(), r)) }; onAdded() }
    fun taskAction(id: String, action: String, done: () -> Unit) = run { Repo.call { post("/api/queue/$id", buildJsonObject { put("action", action) }) }; done() }
    fun pauseTasks(paused: Boolean, done: () -> Unit) = run { Repo.call { post("/api/queue/pause", buildJsonObject { put("paused", paused) }) }; done() }

    fun deny(ask: Ask) = run("Denied") { answered(ask.id) { Repo.answer(ask.id, "deny", Repo.askDetail(ask.id).digest) } }
    // Someone may have answered on the PC in the meantime: then it just leaves the list.
    suspend fun answered(id: String, block: suspend () -> Unit) { try { block() } catch (e: ApiError) { if (e.status == 410 || e.status == 404) Repo.dropAsk(id); throw e } }

    // PC defaults for new and resumed sessions, with Remote Control on: from a phone, that's
    // how you talk to the session. Modes that skip permission prompts are left out unless the
    // PC allows them for phones.
    fun defaults(): LaunchOpts {
        val st = state?.settings
        val pm = st?.defaultPermissionMode?.takeIf { it.isNotBlank() && (it !in ELEVATED || st.remoteElevated) }
        return LaunchOpts(model = st?.defaultModel?.ifBlank { null }, permissionMode = pm, effort = st?.defaultEffort?.ifBlank { null }, remoteControl = true)
    }

    fun newSession(cwd: String? = null) { launchInit = defaults().copy(mode = "new", cwd = cwd) }
    fun options(s: Session, fork: Boolean = false) { launchInit = defaults().copy(mode = if (fork) "fork" else "resume", sessionId = s.id, cwd = s.cwd, title = s.title) }

    fun resume(s: Session, fork: Boolean = false) = launch(defaults().copy(mode = if (fork) "fork" else "resume", sessionId = s.id, cwd = s.cwd, title = s.title))

    // Closes the terminal(s) it is open in and opens it once, with Remote Control on.
    fun restart(s: Session) = launch(defaults().copy(mode = "resume", sessionId = s.id, cwd = s.cwd, title = s.title, restart = true))

    // The same launch tried again after an error (say, no answer in time) keeps its id, so it
    // can't open a second terminal if the first try did reach the PC.
    private var failed: Triple<LaunchOpts, String, Long>? = null

    fun launch(o: LaunchOpts) {
        if (busy) return
        busy = true
        scope.launch {
            val now = android.os.SystemClock.elapsedRealtime()
            val rid = failed?.takeIf { it.first == o && now - it.third < 5 * 60_000 }?.second ?: java.util.UUID.randomUUID().toString()
            try {
                val pids = state?.live?.flatMap { it.extra + it.pid }?.toSet() ?: emptySet()
                val r = Repo.call { post("/api/launch", JsonCfg.encodeToJsonElement(LaunchOpts.serializer(), o), LaunchResult.serializer(), rid) }
                failed = null
                launchInit = null
                val id = r.sessionId ?: o.sessionId?.takeIf { o.mode == "resume" }
                if (o.remoteControl == true && o.target != "desktop") tracking = Tracking(id, o.cwd, if (r.already != null) emptySet() else pids, id?.let { session(it)?.remoteUrl }, o.title ?: o.name ?: baseName(o.cwd), r.already == "running")
                else if (r.already != null) toast(ctx, "It's already open on the PC")
                else toast(ctx, if (o.target == "desktop") "Opened in the Claude desktop app on the PC" else "Started in a terminal on the PC")
                runCatching { Repo.refresh() }
            } catch (e: Exception) {
                failed = Triple(o, rid, now)
                toast(ctx, e.message ?: "Couldn't start the session")
            } finally { busy = false }
        }
    }

    fun stop(pid: Int) = run("Process stopped") { Repo.call { post("/api/stop", buildJsonObject { put("pid", pid) }) }; Repo.refresh() }
    fun closeExtra(l: Live) = run("Closed the older copies") { l.extra.forEach { pid -> Repo.call { post("/api/stop", buildJsonObject { put("pid", pid) }) } }; Repo.refresh() }
    fun showOnPc(id: String) = run { val r = Repo.call { post("/api/focus", buildJsonObject { put("sessionId", id) }, JsonObject.serializer()) }
        toast(ctx, if ((r["result"] as? JsonPrimitive)?.content == "none") "That session isn't running on the PC" else "Brought to the front on the PC") }
    fun ack(id: String) = run { Repo.call { post("/api/attention/ack", buildJsonObject { put("sessionId", id) }) } }

    fun setMeta(id: String, patch: JsonObject, msg: String? = null) = run(msg) { Repo.call { post("/api/meta/$id", patch) }; Repo.refresh() }
    fun pin(s: Session) = setMeta(s.id, buildJsonObject { put("pinned", !s.pinned) }, if (s.pinned) "Unpinned" else "Pinned")
    fun hide(s: Session) = setMeta(s.id, buildJsonObject { put("hidden", !s.hidden) }, if (s.hidden) "Shown again" else "Hidden")

    fun dismissRecovery(items: List<Recovery>) = run { Repo.call { post("/api/recovery/dismiss", buildJsonObject { put("keys", JsonArray(items.flatMap { it.keys }.map { JsonPrimitive(it) })) }) }; Repo.refresh() }
    fun resumeRecovered(items: List<Recovery>) {
        scope.launch {
            for (r in items) {
                val s = session(r.sessionId) ?: continue
                try { Repo.call { post("/api/launch", JsonCfg.encodeToJsonElement(LaunchOpts.serializer(), defaults().copy(mode = "resume", sessionId = s.id, cwd = s.cwd, title = s.title))) } }
                catch (e: Exception) { toast(ctx, e.message ?: "Couldn't resume"); return@launch }
            }
            toast(ctx, if (items.size == 1) "Resumed on the PC with Remote Control" else "Resumed ${items.size} sessions on the PC")
            runCatching { Repo.refresh() }
        }
    }

    fun savePreset(label: String, o: LaunchOpts, id: String? = null) = run("Preset saved") {
        Repo.call { post("/api/presets", buildJsonObject { id?.let { put("id", it) }; put("label", label); put("opts", JsonCfg.encodeToJsonElement(LaunchOpts.serializer(), o.copy(mode = "new", sessionId = null))) }) }
        Repo.refresh()
    }
    fun deletePreset(id: String) = run("Preset deleted") { Repo.call { delete("/api/presets/$id") }; Repo.refresh() }
    fun rebuild() = run("Index rebuilt") { Repo.call { post("/api/rebuild", JsonObject(emptyMap())) }; Repo.refresh() }
}

val LocalUi = staticCompositionLocalOf<Ui> { error("no Ui") }
