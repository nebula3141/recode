package io.github.nebula3141.recode

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.TlsVersion
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume

// ---------- pairing link (from the QR code on the PC) ----------

data class PairLink(val pc: String, val hosts: List<String>, val port: Int, val pin: String, val code: String)

private val HOST_RE = Regex("^[A-Za-z0-9.-]{1,253}$")

private fun b64url(s: String): ByteArray? = try { Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) } catch (_: Exception) { null }

fun parsePairLink(text: String): PairLink? {
    val u = try { Uri.parse(text.trim()) } catch (_: Exception) { return null }
    if (u.scheme != "recode" || u.host != "pair" || u.getQueryParameter("v") != "1") return null
    val hosts = (u.getQueryParameter("h") ?: "").split(',').map { it.trim() }.filter { HOST_RE.matches(it) }.take(8)
    val port = u.getQueryParameter("p")?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
    val pin = b64url(u.getQueryParameter("k") ?: "")?.takeIf { it.size == 32 } ?: return null
    val code = u.getQueryParameter("c")?.takeIf { b64url(it)?.size == 16 } ?: return null
    if (hosts.isEmpty()) return null
    val pc = (u.getQueryParameter("n") ?: "PC").take(60)
    return PairLink(pc, hosts, port, Base64.encodeToString(pin, Base64.NO_WRAP), code)
}

// ---------- TLS pinned to the PC's key ----------

class PinMismatch : CertificateException("Something answered at this address, but its key doesn't match your PC's. If you made a new certificate in ReCode on the PC, unpair in Settings and pair this phone again.")

// Trusts exactly one public key: the PC's, learned from the QR code. No certificate
// authorities are involved, so neither a rogue CA nor a user-installed one can intercept.
class PinnedTrust(pinB64: String) : X509TrustManager {
    private val pin = Base64.decode(pinB64, Base64.NO_WRAP)

    fun matches(cert: Certificate?): Boolean {
        val c = cert as? X509Certificate ?: return false
        val h = MessageDigest.getInstance("SHA-256").digest(c.publicKey.encoded)
        return MessageDigest.isEqual(h, pin)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty() || !matches(chain[0])) throw PinMismatch()
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Not a server")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

fun pinnedClient(pin: String): OkHttpClient {
    val tm = PinnedTrust(pin)
    val ctx = SSLContext.getInstance("TLSv1.3").apply { init(null, arrayOf(tm), SecureRandom()) }
    return OkHttpClient.Builder()
        .sslSocketFactory(ctx.socketFactory, tm)
        // The name in the URL can't prove anything here (it's an IP or a Tailscale name);
        // what proves it's the PC is the pinned key, checked again on the session.
        .hostnameVerifier { _, session -> runCatching { tm.matches(session.peerCertificates.firstOrNull()) }.getOrDefault(false) }
        .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.RESTRICTED_TLS).tlsVersions(TlsVersion.TLS_1_3).build()))
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS) // pictures over a slow connection
        .retryOnConnectionFailure(true)
        .build()
}

// ---------- API ----------

open class ApiError(val status: Int, message: String) : IOException(message)
class Unpaired : ApiError(401, "This phone is no longer paired with the PC. Pair it again.")

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

class Api(val pairing: Pairing) {
    private val http = pinnedClient(pairing.pin)
    @Volatile var host: String? = pairing.lastHost

    // After a network change: connections made over the old one are dead.
    // Closing them says goodbye over the network, which Android forbids on the main thread.
    suspend fun dropConnections() { host = null; withContext(Dispatchers.IO) { http.connectionPool.evictAll() } }

    private fun url(h: String, path: String) = "https://$h:${pairing.port}$path"

    private fun Response.errorMessage(): String {
        val text = body.string()
        return runCatching { JsonCfg.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            ?: "The PC answered with an error ($code)"
    }

    private suspend fun raw(h: String, method: String, path: String, body: JsonElement?, auth: Boolean = true, requestId: String? = null): JsonElement = withContext(Dispatchers.IO) {
        val rb = Request.Builder().url(url(h, path))
        if (auth) rb.header("Authorization", "Bearer ${pairing.bearer}")
        when (method) {
            "GET" -> rb.get()
            "DELETE" -> rb.delete()
            // The connection can drop after the PC got the request, and OkHttp then sends it
            // again. The PC acts on each id once.
            else -> rb.header("X-Recode-Request", requestId ?: java.util.UUID.randomUUID().toString()).post((body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON_TYPE))
        }
        try {
            http.newCall(rb.build()).execute().use { res ->
                if (res.code == 401 && auth) throw Unpaired()
                if (!res.isSuccessful) throw ApiError(res.code, res.errorMessage())
                JsonCfg.parseToJsonElement(res.body.string())
            }
        } catch (e: SSLException) {
            throw (e.cause as? PinMismatch) ?: (generateSequence(e.cause) { it.cause }.firstOrNull { it is PinMismatch } as? PinMismatch) ?: e
        }
    }

    private suspend fun current(): String = host ?: findHost().first

    // ReCode routes answer { ok, data }.
    suspend fun <T> get(path: String, de: DeserializationStrategy<T>): T =
        JsonCfg.decodeFromJsonElement(de, raw(current(), "GET", path, null).jsonObject["data"]!!)

    suspend fun <T> post(path: String, body: JsonElement, de: DeserializationStrategy<T>, requestId: String? = null): T =
        JsonCfg.decodeFromJsonElement(de, raw(current(), "POST", path, body, requestId = requestId).jsonObject["data"]!!)

    // /remote/v1 routes answer without the { ok, data } wrapper.
    suspend fun enrolApprover(publicKey: ByteArray) {
        raw(current(), "POST", "/remote/v1/approver", kotlinx.serialization.json.buildJsonObject { put("publicKey", kotlinx.serialization.json.JsonPrimitive(Base64.encodeToString(publicKey, Base64.NO_WRAP))) })
    }

    suspend fun post(path: String, body: JsonElement, requestId: String? = null) { raw(current(), "POST", path, body, requestId = requestId) }
    suspend fun delete(path: String) { raw(current(), "DELETE", path, null) }

    suspend fun hello(h: String): Hello = JsonCfg.decodeFromJsonElement(Hello.serializer(), raw(h, "GET", "/remote/v1/hello", null))
    suspend fun unpair() { raw(current(), "POST", "/remote/v1/unpair", null) }

    // Tries the last address that worked, then all of the PC's addresses at once (Wi-Fi,
    // Tailscale name, Tailscale IP); the first to answer with the pinned key wins.
    suspend fun findHost(): Pair<String, Hello> {
        host?.let { h -> try { return h to hello(h) } catch (e: Unpaired) { throw e } catch (_: Exception) { } }
        val r = race(pairing.hosts) { h -> hello(h) }
        host = r.first
        return r
    }

    fun events(h: String, listener: EventSourceListener): EventSource {
        val sseClient = http.newBuilder().readTimeout(70, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
        val req = Request.Builder().url(url(h, "/remote/v1/events")).header("Authorization", "Bearer ${pairing.bearer}").header("Accept", "text/event-stream").build()
        return EventSources.createFactory(sseClient).newEventSource(req, listener)
    }

    companion object {
        // Pairs this phone using the code from the QR. Finds a reachable address first with
        // an unauthenticated ping, so no guess is spent on an address that can't be reached.
        suspend fun pair(link: PairLink, deviceName: String, model: String): Pairing {
            val http = pinnedClient(link.pin)
            suspend fun call(h: String, method: String, path: String, body: String?): String = withContext(Dispatchers.IO) {
                val rb = Request.Builder().url("https://$h:${link.port}$path")
                if (body != null) rb.post(body.toRequestBody(JSON_TYPE)) else rb.get()
                try {
                    http.newCall(rb.build()).execute().use { res ->
                        val text = res.body.string()
                        if (!res.isSuccessful) throw ApiError(res.code, runCatching { JsonCfg.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: "Pairing failed (${res.code})")
                        text
                    }
                } catch (e: SSLException) {
                    throw generateSequence(e as Throwable) { it.cause }.firstOrNull { it is PinMismatch } ?: e
                }
            }
            val (host, _) = race(link.hosts) { h -> call(h, "GET", "/remote/v1/ping", null) }
            val body = kotlinx.serialization.json.buildJsonObject {
                put("code", kotlinx.serialization.json.JsonPrimitive(link.code))
                put("name", kotlinx.serialization.json.JsonPrimitive(deviceName))
                put("model", kotlinx.serialization.json.JsonPrimitive(model))
            }.toString()
            val r = JsonCfg.decodeFromString(PairResult.serializer(), call(host, "POST", "/remote/v1/pair", body))
            return Pairing(pc = r.pc.ifBlank { link.pc }, hosts = link.hosts, port = link.port, pin = link.pin, deviceId = r.deviceId, token = r.token, lastHost = host)
        }

        private suspend fun <T> race(hosts: List<String>, probe: suspend (String) -> T): Pair<String, T> = coroutineScope {
            val ch = Channel<Result<Pair<String, T>>>(hosts.size)
            val jobs = hosts.map { h -> launch { ch.send(runCatching { h to probe(h) }) } }
            var firstError: Throwable? = null
            var pinError: Throwable? = null
            repeat(hosts.size) {
                val r = ch.receive()
                r.onSuccess { v -> jobs.forEach { it.cancel() }; return@coroutineScope v }
                r.onFailure { e ->
                    if (e is Unpaired) { jobs.forEach { it.cancel() }; throw e }
                    if (e is PinMismatch) pinError = e
                    if (e is ApiError && firstError !is ApiError) firstError = e
                    if (firstError == null) firstError = e
                }
            }
            throw (firstError as? ApiError) ?: pinError ?: IOException(
                "Can't reach the PC. Make sure ReCode is running with phone access on, and that this phone is on the same Wi-Fi or connected to Tailscale."
            )
        }
    }
}

// Waits until the event stream ends; cancelling the caller closes it.
suspend fun Api.streamUntilClosed(h: String, onRun: (Run) -> Unit = {}, onUpdate: (LiveUpdate) -> Unit): Throwable? = suspendCancellableCoroutine { cont ->
    val es = events(h, object : EventSourceListener() {
        override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
            if (type == "update") runCatching { JsonCfg.decodeFromString(LiveUpdate.serializer(), data) }.onSuccess(onUpdate)
            else if (type == "job") runCatching { JsonCfg.decodeFromString(Run.serializer(), data) }.onSuccess(onRun)
        }
        override fun onClosed(eventSource: EventSource) { if (cont.isActive) cont.resume(null) }
        override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
            val err: Throwable? = if (response?.code == 401) Unpaired() else t
            if (cont.isActive) cont.resume(err ?: IOException("Disconnected"))
        }
    })
    cont.invokeOnCancellation { es.cancel() }
}

// The PC sends its latest update as soon as the stream opens; null if it has none yet.
suspend fun Api.firstUpdate(h: String): LiveUpdate? = kotlinx.coroutines.withTimeoutOrNull(2500) {
    suspendCancellableCoroutine { cont ->
        val es = events(h, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (type != "update") return
                val u = runCatching { JsonCfg.decodeFromString(LiveUpdate.serializer(), data) }.getOrNull()
                eventSource.cancel()
                if (cont.isActive) cont.resume(u)
            }
            override fun onClosed(eventSource: EventSource) { if (cont.isActive) cont.resume(null) }
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) { if (cont.isActive) cont.resume(null) }
        })
        cont.invokeOnCancellation { es.cancel() }
    }
}
