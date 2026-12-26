package io.github.nebula3141.recode

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

// Updates from ReCode's GitHub releases. A download is installed only if its SHA-256 matches
// the release's SHA256SUMS.txt, it is this app, it is newer, and it is signed with the key
// this copy was signed with. UpdateJob does that by itself while ReCode isn't being used; before
// Android 12, or if Android wants it, the user confirms each one.
object Updater {
    sealed interface Status {
        data object Idle : Status
        data object Checking : Status
        data object Current : Status
        data class Available(val version: String, val notes: String) : Status
        data class Downloading(val version: String, val percent: Int) : Status
        data class Installing(val version: String) : Status
        data class Failed(val message: String) : Status
    }

    @Serializable
    private data class Asset(val name: String = "", @SerialName("browser_download_url") val url: String = "", val size: Long = 0)

    @Serializable
    private data class Release(@SerialName("tag_name") val tag: String = "", val draft: Boolean = false, val prerelease: Boolean = false, val body: String? = null, val assets: List<Asset> = emptyList())

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private var found: Release? = null
    private var session = 0 // the install Android is working on

    // Installing closes ReCode, so it waits until nobody has used it for a while.
    @Volatile var onScreen = false
    @Volatile var leftAt = 0L
    private const val AWAY = 10 * 60_000L
    private fun inUse() = onScreen || (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt < AWAY)
    val canBeAutomatic = Build.VERSION.SDK_INT >= 31
    private fun automatic(ctx: Context, version: String) = canBeAutomatic && Repo.prefs.autoUpdate && canInstall(ctx) && Repo.prefs.updateNeedsTap != version

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followSslRedirects(false).build()
    private const val MAX_APK = 200L shl 20

    // Same numbering as versionCode in app/build.gradle.kts.
    fun code(version: String): Long? = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-rc\.(\d+))?$""").find(version)?.destructured
        ?.let { (a, b, c, rc) -> a.toLong() * 10_000_000 + b.toLong() * 100_000 + c.toLong() * 1_000 + (rc.toLongOrNull() ?: 99) }

    private fun installed(ctx: Context): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    private fun apkOf(r: Release) = r.assets.firstOrNull { it.name.endsWith("-android.apk") }
    private fun sumsOf(r: Release) = r.assets.firstOrNull { it.name == "SHA256SUMS.txt" }

    private suspend fun text(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", "ReCode-Android").build()).execute().use {
            if (!it.isSuccessful) throw IOException("GitHub answered with an error (${it.code})")
            it.body.string()
        }
    }

    // In the background, from UpdateJob. True: a new version is waiting for ReCode to be left alone.
    suspend fun auto(ctx: Context): Boolean {
        if (!Repo.prefs.checkUpdates) return false
        check(ctx, quiet = true)
        val v = (_status.value as? Status.Available)?.version ?: return false
        if (!automatic(ctx, v)) return false
        if (inUse()) return true
        downloadAndInstall(ctx, auto = true)
        return _status.value is Status.Available
    }

    // This is the new version, just installed.
    fun replaced(ctx: Context) {
        if (Repo.prefs.updatingTo == BuildConfig.VERSION_NAME) Notifier.updated(ctx, BuildConfig.VERSION_NAME)
        Repo.prefs.updatingTo = ""
    }

    // Once a day when ReCode opens, if that's on.
    fun checkSometimes(ctx: Context) {
        val p = Repo.prefs
        if (!p.checkUpdates || System.currentTimeMillis() - p.lastUpdateCheck < 24 * 3_600_000L) return
        Repo.scope.launch { check(ctx, quiet = true) }
    }

    suspend fun check(ctx: Context, quiet: Boolean = false) {
        if (_status.value is Status.Downloading || _status.value is Status.Installing || _status.value is Status.Checking) return
        _status.value = Status.Checking
        try {
            val me = installed(ctx)
            val pre = "-" in (me.versionName ?: "") // release candidates also hear about newer ones
            val list = JsonCfg.decodeFromString(ListSerializer(Release.serializer()), text(BuildConfig.RELEASES_URL))
            Repo.prefs.lastUpdateCheck = System.currentTimeMillis()
            val best = list.filter { !it.draft && (pre || !it.prerelease) && apkOf(it) != null && sumsOf(it) != null && code(it.tag) != null }.maxByOrNull { code(it.tag)!! }
            if (best != null && code(best.tag)!! > me.longVersionCode) {
                found = best
                _status.value = Status.Available(best.tag.removePrefix("v"), best.body.orEmpty().take(4000))
                val v = best.tag.removePrefix("v")
                if (quiet && !automatic(ctx, v) && Repo.prefs.updateTold != v) { Repo.prefs.updateTold = v; Notifier.update(ctx, v) }
            } else _status.value = Status.Current
        } catch (e: CancellationException) { _status.value = Status.Idle; throw e
        } catch (e: Exception) {
            _status.value = if (quiet) Status.Idle else Status.Failed("Couldn't check for updates: ${e.message ?: "no connection"}")
        }
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()
    fun allowInstalls(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    suspend fun downloadAndInstall(ctx: Context, auto: Boolean = false) {
        val before = _status.value as? Status.Available ?: return // already on its way
        val r = found ?: return
        val version = r.tag.removePrefix("v")
        val dir = File(ctx.cacheDir, "update")
        try {
            if (!_status.compareAndSet(before, Status.Downloading(version, 0))) return
            val asset = apkOf(r)!!
            val want = text(sumsOf(r)!!.url).lineSequence().map { it.trim().split(Regex("\\s+\\*?"), 2) }.firstOrNull { it.size == 2 && it[1] == asset.name }?.get(0)?.lowercase()
                ?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: throw IOException("The release has no checksum for this file")
            val apk = File(dir, "recode.apk")
            withContext(Dispatchers.IO) {
                dir.deleteRecursively(); dir.mkdirs()
                val sha = MessageDigest.getInstance("SHA-256")
                http.newCall(Request.Builder().url(asset.url).header("User-Agent", "ReCode-Android").build()).execute().use { res ->
                    if (!res.isSuccessful) throw IOException("The download failed (${res.code})")
                    val total = res.body.contentLength().takeIf { it > 0 } ?: asset.size
                    val buf = ByteArray(1 shl 16); var n = 0L
                    res.body.byteStream().use { input ->
                        apk.outputStream().use { out ->
                            while (true) {
                                ensureActive()
                                val k = input.read(buf); if (k < 0) break
                                n += k; if (n > MAX_APK) throw IOException("The download is larger than expected")
                                sha.update(buf, 0, k); out.write(buf, 0, k)
                                if (total > 0) _status.value = Status.Downloading(version, (n * 100 / total).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                }
                if (sha.digest().joinToString("") { "%02x".format(it) } != want) throw IOException("The download doesn't match its published checksum, so it was deleted")
                verify(ctx, apk)
                if (auto && inUse()) { _status.value = before; return@withContext } // opened meanwhile: later
                _status.value = Status.Installing(version)
                Repo.prefs.updatingTo = version
                install(ctx, apk, auto)
            }
        } catch (e: CancellationException) { _status.value = before; throw e
        } catch (e: Exception) {
            _status.value = Status.Failed(e.message ?: "The update failed")
        } finally { withContext(Dispatchers.IO) { dir.deleteRecursively() } }
    }

    private fun signers(p: PackageInfo?): Set<String> = p?.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }?.map { it.toCharsString() }?.toSet() ?: emptySet()

    private fun verify(ctx: Context, apk: File) {
        val p = ctx.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw IOException("The download isn't an Android app")
        val me = installed(ctx)
        if (p.packageName != me.packageName) throw IOException("The download is a different app")
        if (p.longVersionCode <= me.longVersionCode) throw IOException("The download isn't newer than this version")
        if (signers(p).isEmpty() || signers(p).intersect(signers(me)).isEmpty()) throw IOException("The download is signed with a different key. Get it from ReCode's GitHub page instead.")
    }

    private fun install(ctx: Context, apk: File, auto: Boolean) {
        val pi = ctx.packageManager.packageInstaller
        pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName); setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        session = id
        pi.openSession(id).use { s ->
            s.openWrite("recode.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            // The system fills in the result, so this one has to be mutable; it only reaches our own receiver.
            val back = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java).putExtra("auto", auto), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(back.intentSender)
        }
    }

    // Android wants the user to confirm. From the background its screen can't be opened, so say so.
    fun needsTap(ctx: Context) {
        val v = found?.tag?.removePrefix("v") ?: return
        Repo.prefs.updateNeedsTap = v
        result(session, PackageInstaller.STATUS_FAILURE_ABORTED, null)
        if (Repo.prefs.updateTold != v) { Repo.prefs.updateTold = v; Notifier.update(ctx, v) }
    }

    fun result(id: Int, code: Int, message: String?) {
        if (session != 0 && id != session) return // an earlier try that was given up
        _status.value = when (code) {
            PackageInstaller.STATUS_SUCCESS -> Status.Current
            PackageInstaller.STATUS_FAILURE_ABORTED -> found?.let { Status.Available(it.tag.removePrefix("v"), it.body.orEmpty().take(4000)) } ?: Status.Idle
            else -> Status.Failed("Android couldn't install it: ${message ?: "error $code"}")
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (intent.getBooleanExtra("auto", false) && !Updater.onScreen) return Updater.needsTap(ctx)
            @Suppress("DEPRECATION")
            val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            runCatching { ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } else Updater.result(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0), code, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}

// Looks for a new version about twice a day, also when ReCode is closed. Android picks the moment.
class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = Repo.scope.launch {
            val again = try { Updater.auto(applicationContext) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            jobFinished(params, again)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }

    companion object {
        private const val ID = 1

        fun sync(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (!Repo.prefs.checkUpdates) { js.cancel(ID); return }
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, UpdateJob::class.java))
                    .setPeriodic(12 * 3_600_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NOT_ROAMING)
                    .setRequiresBatteryNotLow(true)
                    .setBackoffCriteria(15 * 60_000L, JobInfo.BACKOFF_POLICY_LINEAR)
                    .setPersisted(true)
                    .build()
            )
        }
    }
}
