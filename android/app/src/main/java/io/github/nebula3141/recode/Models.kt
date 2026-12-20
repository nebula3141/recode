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
)

@Serializable
data class Attention(
    val kind: String, // waiting | finished
    val sessionId: String,
    val pid: Int = 0,
    val cwd: String? = null,
    val waitingFor: String? = null,
    val since: Long? = null,
    val title: String = "Claude Code",
)

@Serializable
data class Project(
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
data class DirItem(val path: String, val name: String = "", val kind: String = "dir", val sessions: Int = 0, val lastTs: Long = 0, val git: Boolean = false)

@Serializable
data class DirCompletion(val items: List<DirItem> = emptyList(), val exists: Boolean = false, val resolved: String? = null)

@Serializable
data class Hello(val pc: String = "", val version: String = "", val api: Int = 1, val policy: Policy = Policy())

@Serializable
data class Policy(val elevated: Boolean = false)

@Serializable
data class PairResult(val deviceId: String, val token: String, val pc: String = "", val api: Int = 1)

@Serializable
data class LiveUpdate(val rev: Long = 0, val upd: String = "", val live: List<Live> = emptyList(), val attention: List<Attention> = emptyList())

@Serializable
data class CommandPreview(val command: String = "")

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
)
