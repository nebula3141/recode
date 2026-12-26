package io.github.nebula3141.recode

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// Shapes returned by ReCode's API on the PC (lib/service.js). Unknown fields are ignored and
// missing ones get defaults, so a newer or older PC version still parses.
val JsonCfg = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
    encodeDefaults = false
}

@Serializable
data class Tokens(@SerialName("in") val input: Long = 0, val out: Long = 0, val cr: Long = 0, val cw: Long = 0) {
    val total get() = input + out + cr + cw
}

@Serializable
data class Session(
    val id: String,
    val archived: Boolean = false,
    val title: String = "Untitled session",
    val cwd: String? = null,
    val projectKey: String? = null,
    val gitBranch: String? = null,
    val version: String? = null,
    val permissionMode: String? = null,
    val firstTs: Long? = null,
    val lastTs: Long? = null,
    val lastUserTs: Long? = null,
    val activeMs: Long = 0,
    val segments: List<List<Long>> = emptyList(),
    val prompts: Int = 0,
    val userMsgs: Int = 0,
    val assistantMsgs: Int = 0,
    val toolUses: Int = 0,
    val tokens: Tokens = Tokens(),
    val contextTokens: Long = 0,
    val model: String? = null,
    val firstPrompt: String = "",
    val lastPrompt: String = "",
    val awaySummary: String? = null,
    val awayTs: Long? = null,
    val compactions: Int = 0,
    val subagents: Int = 0,
    val errors: Int = 0,
    val remoteUrl: String? = null,
    val linesAdded: Int = 0,
    val linesRemoved: Int = 0,
    val files: Int = 0,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val note: String = "",
    val tags: List<String> = emptyList(),
    val alias: String = "",
)

@Serializable
data class Live(
    val pid: Int,
    val sessionId: String,
    val cwd: String? = null,
    val name: String? = null,
    val status: String = "unknown", // busy | waiting | idle
    val waitingFor: String? = null,
    val startedAt: Long? = null,
    val updatedAt: Long? = null,
    val remote: Boolean? = null,    // Remote Control connected; null when the PC can't tell
    val remoteUrl: String? = null,
    val extra: List<Int> = emptyList(), // older copies of the same session in other terminals
)

// The claude.ai link to chat with a session, or null if it wouldn't lead anywhere: an ended
// session's link opens a stopped session in the Claude app.
fun linkOf(s: Session?, l: Live?): String? = if (l == null || l.remote == false) null else l.remoteUrl ?: s?.remoteUrl

@Serializable
data class Attention(
    val kind: String, // waiting | finished
    val sessionId: String,
    val pid: Int = 0,
    val cwd: String? = null,
    val waitingFor: String? = null,
    val since: Long? = null,
    val title: String = "Claude Code",
    val approval: Ask? = null, // the oldest request open in this session
    val approvals: Int = 0,
)

// A permission prompt, question or plan waiting for an answer.
@Serializable
data class Ask(
    val id: String,
    val sessionId: String = "",
    val cwd: String? = null,
    val kind: String = "tool", // tool | question | plan
    val tool: String = "",
    val summary: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
)

@Serializable
data class AskPart(val label: String = "", val style: String = "code", val text: String = "") // code | diff | text | path | markdown

@Serializable
data class AskOption(val label: String, val description: String? = null)

@Serializable
data class AskQuestion(val question: String, val header: String? = null, val multiSelect: Boolean = false, val options: List<AskOption> = emptyList())

@Serializable
data class AskDetail(
    val id: String,
    val sessionId: String = "",
    val cwd: String? = null,
    val title: String? = null,
    val kind: String = "tool",
    val tool: String = "",
    val summary: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
    val mode: String? = null,
    val parts: List<AskPart> = emptyList(),
    val questions: List<AskQuestion> = emptyList(),
    val truncated: Boolean = false,
    val hidden: Int = 0,
    val digest: String = "",
)

// Claude answering in the background on the PC, without a terminal.
@Serializable
data class Run(
    val id: String,
    val sessionId: String,
    val isNew: Boolean = false,
    val cwd: String? = null,
    val prompt: String = "",
    val status: String = "running", // running | done | failed | stopped
    val activity: String? = null,
    val text: String = "",
    val startedAt: Long = 0,
    val endedAt: Long? = null,
    val error: String? = null,
    val costUSD: Double? = null,
    val origin: String = "pc",
)

@Serializable
data class Runs(val items: List<Run> = emptyList())

@Serializable
data class TaskWhen(val kind: String = "next", val at: Long? = null, val sessionId: String? = null) // next | at | after

@Serializable
data class QueueTask(
    val id: String,
    val text: String = "",
    val sessionId: String? = null,
    val cwd: String? = null,
    @SerialName("when") val whenTo: TaskWhen = TaskWhen(),
    val status: String = "queued", // queued | running | done | failed | stopped | interrupted | missed
    val note: String? = null,
    val createdAt: Long = 0,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val error: String? = null,
    val result: String? = null,
    val ranIn: String? = null,
    val permissionMode: String? = null,
)

@Serializable
data class Queue(val paused: Boolean = false, val pauseReason: String? = null, val tasks: List<QueueTask> = emptyList())

@Serializable
data class QueueBrief(val waiting: Int = 0, val rev: Long = 0)

@Serializable
data class ImageData(val mediaType: String, val data: String)

// What the phone sends to /api/jobs and /api/queue.
@Serializable
data class RunRequest(
    val text: String,
    val sessionId: String? = null,
    val cwd: String? = null,
    val images: List<ImageData>? = null,
    val model: String? = null,
    val permissionMode: String? = null,
    val effort: String? = null,
    val name: String? = null,
    @SerialName("when") val whenTo: TaskWhen? = null,
)

@Serializable
data class EditedFile(val path: String, val name: String = "", val created: Boolean = false, val adds: Int = 0, val dels: Int = 0, val edits: Int = 0, val ts: Long? = null, val secret: Boolean = false)

@Serializable
data class SessionChanges(val files: List<EditedFile> = emptyList())

@Serializable
data class GitFile(val path: String, val from: String? = null, val state: String = "changed", val staged: Boolean = false, val untracked: Boolean = false, val secret: Boolean = false)

@Serializable
data class GitStatus(val repo: Boolean = false, val branch: String? = null, val upstream: String? = null, val ahead: Int = 0, val behind: Int = 0, val files: List<GitFile> = emptyList(), val more: Int = 0)

@Serializable
data class FileDiff(val path: String = "", val hidden: Boolean = false, val note: String? = null, val lines: List<String> = emptyList(), val truncated: Boolean = false)

@Serializable
data class CostDay(val day: String, val cost: Double = 0.0, @SerialName("in") val input: Long = 0, val out: Long = 0, val cr: Long = 0, val cw: Long = 0)

@Serializable
data class CostRow(val model: String = "", val path: String = "", val name: String = "", val cost: Double = 0.0, @SerialName("in") val input: Long = 0, val out: Long = 0, val cr: Long = 0, val cw: Long = 0) {
    val tokens get() = input + out + cr + cw
}

@Serializable
data class LimitUse(val utilization: Double = 0.0, val resetsAt: Long? = null) // 0..1, seconds

@Serializable
data class Limits(val fiveHour: LimitUse? = null, val sevenDay: LimitUse? = null, val at: Long = 0)

@Serializable
data class Usage(
    val days: List<CostDay> = emptyList(),
    val models: List<CostRow> = emptyList(),
    val projects: List<CostRow> = emptyList(),
    val total: CostRow = CostRow(),
    val today: CostRow = CostRow(),
    val unknown: List<String> = emptyList(),
    val pricedOn: String = "",
    val limits: Limits? = null,
)

@Serializable
data class Project(
    val created: Boolean = false, // made by ReCode, maybe not used yet
    val key: String,
    val path: String,
    val name: String,
    val sessions: Int = 0,
    val resumable: Int = 0,
    val lastTs: Long = 0,
    val activeMs: Long = 0,
    val tokens: Long = 0,
    val prompts: Int = 0,
    val live: Int = 0,
    val lastSessionId: String? = null,
    val exists: Boolean = true,
    val git: Boolean = false,
    val claudeMd: Boolean = false,
)

@Serializable
data class Activity(
    val days: Map<String, Int> = emptyMap(),
    val histDays: Map<String, Int> = emptyMap(),
    val hours: List<Int> = emptyList(),
    val tools: Map<String, Int> = emptyMap(),
    val models: Map<String, Int> = emptyMap(),
)

@Serializable
data class PcSettings(
    val defaultModel: String = "",
    val defaultPermissionMode: String = "",
    val defaultEffort: String = "",
    val defaultRemoteControl: Boolean = false,
    val terminal: String = "wt-tab",
    val hidePatterns: List<String> = emptyList(),
    val showArchived: Boolean = true,
    val remoteElevated: Boolean = false,
    val remoteApprove: Boolean = false,
    val projectsDir: String = "", // where new projects go; set on the PC
)

@Serializable
data class Preset(val id: String, val label: String = "Preset", val opts: JsonObject = JsonObject(emptyMap()))

@Serializable
data class Recovery(
    val sessionId: String,
    val keys: List<String> = emptyList(),
    val at: Long = 0,
    val source: String? = null,
    val status: String? = null,
    val waitingFor: String? = null,
    val cwd: String? = null,
    val title: String = "Session",
)

@Serializable
data class Meta(val rev: Long = 0, val claudeVersion: String? = null, val historyCount: Int = 0, val now: Long = 0, val platform: String? = null)

@Serializable
data class State(
    val sessions: List<Session> = emptyList(),
    val earlier: List<Session> = emptyList(),
    val live: List<Live> = emptyList(),
    val projects: List<Project> = emptyList(),
    val activity: Activity = Activity(),
    val settings: PcSettings = PcSettings(),
    val presets: List<Preset> = emptyList(),
    val meta: Meta = Meta(),
    val recovery: List<Recovery> = emptyList(),
    val attention: List<Attention> = emptyList(),
    val approvals: List<Ask> = emptyList(),
    val jobs: List<Run> = emptyList(),
)

@Serializable
data class Prompt(val t: String = "", val ts: Long? = null, val c: Int = 0)

@Serializable
data class SessionDetail(
    val id: String,
    val archived: Boolean = false,
    val prompts: List<Prompt> = emptyList(),
    val promptTotal: Int = 0,
    val files: List<String> = emptyList(),
    val tools: Map<String, Int> = emptyMap(),
    val models: Map<String, Int> = emptyMap(),
    val turnMs: Long = 0,
    val turns: Int = 0,
    val costUSD: Double = 0.0,
)

@Serializable
data class Entry(
    val k: String, // user | assistant | tool | recap | compact | error
    val ts: Long? = null,
    val text: String? = null,
    val cmd: String? = null,
    val model: String? = null,
    val name: String? = null,
    val summary: String? = null,
    val result: String? = null,
    val err: Boolean = false,
)

@Serializable
data class Transcript(val total: Int = 0, val entries: List<Entry> = emptyList())

@Serializable
data class HistoryEntry(val t: String = "", val ts: Long? = null, val p: String? = null, val s: String? = null)

@Serializable
data class History(val entries: List<HistoryEntry> = emptyList())

@Serializable
data class SearchHit(val id: String, val score: Int = 0, val hits: Int = 0, val snippet: String? = null)

@Serializable
data class SearchResults(val results: List<SearchHit> = emptyList())

@Serializable
data class FolderItem(val name: String, val sessions: Int = 0, val git: Boolean = false)

// A folder inside the projects folder; path is the place in it, like "Work/Apps".
@Serializable
data class Folders(val base: String = "", val path: String = "", val full: String = "", val known: Boolean = false, val sessions: Int = 0, val items: List<FolderItem> = emptyList(), val more: Int = 0)

@Serializable
data class NewProject(val path: String, val name: String = "")

@Serializable
data class DirItem(val path: String, val name: String = "", val kind: String = "dir", val sessions: Int = 0, val lastTs: Long = 0, val git: Boolean = false)

@Serializable
data class DirCompletion(val items: List<DirItem> = emptyList(), val exists: Boolean = false, val resolved: String? = null)

@Serializable
data class Hello(val pc: String = "", val version: String = "", val api: Int = 1, val policy: Policy = Policy(), val features: List<String> = emptyList(), val approverKey: String? = null)

@Serializable
data class Policy(val elevated: Boolean = false, val approve: Boolean = false)

@Serializable
data class PairResult(val deviceId: String, val token: String, val pc: String = "", val api: Int = 1)

@Serializable
data class LiveUpdate(val rev: Long = 0, val upd: String = "", val policy: Policy? = null, val live: List<Live> = emptyList(), val attention: List<Attention> = emptyList(), val approvals: List<Ask> = emptyList(), val jobs: List<Run> = emptyList(), val queue: QueueBrief? = null)

@Serializable
data class CommandPreview(val command: String = "", val known: Boolean? = null)

// What the phone sends to /api/launch and /api/command. Only fields ReCode on the PC accepts
// from a phone (see cleanLaunch in lib/remote.js).
@Serializable
data class LaunchOpts(
    val mode: String = "new", // new | resume | fork | continue
    val sessionId: String? = null,
    val cwd: String? = null,
    val model: String? = null,
    val permissionMode: String? = null,
    val effort: String? = null,
    val name: String? = null,
    val prompt: String? = null,
    val title: String? = null,
    val target: String? = null, // null = terminal on the PC, "desktop" = Claude desktop app
    val remoteControl: Boolean? = null,
    val addDirs: List<String>? = null,
    val restart: Boolean? = null, // close the terminal it's open in first
)

// already: null = a terminal was opened, "running" = it was open, "starting" = it's on its way.
@Serializable
data class LaunchResult(val already: String? = null, val sessionId: String? = null)
