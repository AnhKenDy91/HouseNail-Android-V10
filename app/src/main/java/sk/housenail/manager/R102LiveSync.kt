package sk.housenail.manager

import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** An opaque change hint, never a permission or a verified business record. */
internal class R102CursorGate {
    private var cursor: String? = null
    fun reset() { cursor = null }
    fun valid(type: String, next: String): Boolean =
        type in setOf("ready", "change") && next.length == 64 &&
            next.all { it in '0'..'9' || it in 'a'..'f' }
    fun accept(type: String, next: String): Boolean {
        if (!valid(type, next) || next == cursor) return false
        cursor = next
        return true
    }
}

/** Full authoritative version vector, read with the same verified account ticket. */
internal data class R102LiveVersion(val epoch: String, val values: List<Long>, val role: String) {
    companion object {
        private val keys = listOf("bookings", "members", "history", "reports", "settings", "waitlist")
        fun read(api: ApiClient, ticket: HNNativeSession.Ticket, identity: String): R102LiveVersion? {
            val value = try { api.callForSession(ticket, "adminLiveVersion", JSONArray()) }
            catch (e: Exception) {
                if (e is ApiClient.AuthException) throw e
                if (e.message == "Unknown action") return null
                throw java.io.IOException("Version check unavailable", e)
            }
            if (!HNNativeSession.isCurrent(ticket)) throw ApiClient.AuthException()
            val role = identity.substringBefore('\n')
            val epoch = value.optString("epoch")
            val validEpoch = runCatching { UUID.fromString(epoch).toString().equals(epoch, ignoreCase = true) }.getOrDefault(false)
            if (value.opt("protocol")?.toString() != "2" || value.optString("role") != role ||
                role !in setOf("owner", "staff") || !validEpoch) throw java.io.IOException("Invalid version response")
            val versions = keys.map { key ->
                (value.opt(key) as? Number)?.toString()?.toLongOrNull()?.takeIf { it >= 0L }
                    ?: throw java.io.IOException("Invalid version counter")
            }
            return R102LiveVersion(epoch, versions, role)
        }
    }
}

// Transport open is not proof of a functioning realtime stream. A valid
// protocol frame extends the handshake deadline to the original hard lease.
internal class R108RealtimeLease {
    private var deadline = 0L
    private var hardDeadline = 0L
    var verified = false
        private set
    fun connecting(now: Long) {
        verified = false
        hardDeadline = 0L
        deadline = now + 15_000L
    }
    fun opened(now: Long) {
        verified = false
        hardDeadline = now + 100_000L
        deadline = now + 8_000L
    }
    fun validFrame() {
        if (verified || hardDeadline == 0L) return
        verified = true
        deadline = hardDeadline
    }
    fun expired(now: Long): Boolean = now >= deadline
    fun reset() { verified = false; deadline = 0L; hardDeadline = 0L }
}

/** Single, foreground-only socket. All callback state is synchronized; no database
 *  requests occur here. Reconnects retain the cursor only within one auth epoch. */
internal class R102ManagerLive : AutoCloseable {
    private val http = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val gate = R102CursorGate()
    private var socket: WebSocket? = null
    private var authEpoch: Long? = null
    private var authCookie: String? = null
    private val liveLease = R108RealtimeLease()
    private var next = 0L
    private var failures = 0
    private var pending = false
    private var closed = false

    @Synchronized fun tick(ticket: HNNativeSession.Ticket?) {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        if (ticket == null || !HNNativeSession.isCurrentCookie(ticket)) {
            retire()
            gate.reset(); authEpoch = null; authCookie = null; pending = false
            failures = 0; next = 0L
            return
        }
        if (authEpoch != ticket.epoch) {
            retire(); gate.reset(); authEpoch = ticket.epoch
            pending = true; failures = 0; next = 0L
        }
        if (authCookie != ticket.cookie) {
            retire(); gate.reset(); authCookie = ticket.cookie; pending = true
            failures = 0; next = 0L
        }
        if (socket != null && liveLease.expired(now)) {
            val opened = liveLease.verified
            retire()
            next = now + (if (opened) 1000L else failureDelay())
        }
        if (socket != null || now < next) return
        val req = Request.Builder().url("wss://housenail.sk/api/admin/live?stream=1")
            .header("Origin", "https://housenail.sk").header("Cookie", ticket.cookie).build()
        liveLease.connecting(now)
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = opened(webSocket)
            override fun onMessage(webSocket: WebSocket, text: String) = message(webSocket, text, ticket)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                ended(webSocket); webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(webSocket)
        })
    }

    private fun failureDelay(): Long {
        failures = minOf(6, failures + 1)
        val ceiling = minOf(300_000L, 10_000L * (1L shl (failures - 1)))
        return ceiling - Random.nextLong(ceiling / 5 + 1)
    }
    private fun retire() { val old = socket; socket = null; liveLease.reset(); old?.cancel() }
    @Synchronized private fun opened(ws: WebSocket) {
        if (ws !== socket || closed) { ws.cancel(); return }
        val now = SystemClock.elapsedRealtime()
        if (liveLease.expired(now)) {
            retire(); next = now + failureDelay(); return
        }
        liveLease.opened(now)
    }
    @Synchronized private fun message(ws: WebSocket, raw: String, ticket: HNNativeSession.Ticket) {
        if (closed || ws !== socket || raw.length > 256 ||
            liveLease.expired(SystemClock.elapsedRealtime())) return
        if (!HNNativeSession.isCurrentCookie(ticket)) {
            retire()
            return
        }
        if (raw == "refresh") { liveLease.validFrame(); failures = 0; pending = true; return }
        val value = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = value.opt("type") as? String ?: return
        val cursor = value.opt("cursor") as? String ?: return
        if (!gate.valid(type, cursor)) return
        liveLease.validFrame()
        failures = 0
        if (gate.accept(type, cursor)) pending = true
    }
    @Synchronized private fun ended(ws: WebSocket) {
        if (ws !== socket) return
        socket = null; liveLease.reset()
        next = SystemClock.elapsedRealtime() + failureDelay()
    }
    @Synchronized fun consumeHint(): Boolean {
        val result = pending; pending = false; return result
    }
    @Synchronized override fun close() {
        closed = true; retire(); gate.reset(); authCookie = null; authEpoch = null; pending = false
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}
