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

/** An opaque change hint, never a permission or a verified business record. */
internal class R102CursorGate {
    private var cursor: String? = null
    fun reset() { cursor = null }
    fun accept(type: String, next: String): Boolean {
        if (type !in setOf("ready", "change") || !next.matches(Regex("[a-f0-9]{64}")) || next == cursor) return false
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

/** Single, foreground-only socket. All callback state is synchronized; no database
 *  requests occur here. Reconnects retain the cursor only within one auth epoch. */
internal class R102ManagerLive : AutoCloseable {
    private val http = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val gate = R102CursorGate()
    private var socket: WebSocket? = null
    private var authEpoch: Long? = null
    private var authCookie: String? = null
    private var lease = 0L
    private var next = 0L
    private var failures = 0
    private var pending = false
    private var closed = false

    @Synchronized fun tick(ticket: HNNativeSession.Ticket?) {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        if (ticket == null || !HNNativeSession.isCurrent(ticket)) {
            retire()
            gate.reset(); authEpoch = null; authCookie = null; pending = false
            failures = 0; next = 0L
            return
        }
        if (authEpoch != ticket.epoch) {
            retire(); gate.reset(); authEpoch = ticket.epoch
            pending = true; failures = 0; next = 0L
        }
        if (authCookie != ticket.cookie) { retire(); authCookie = ticket.cookie; next = 0L }
        if (socket != null && now >= lease) { retire(); next = now + 1000L }
        if (socket != null || now < next) return
        val req = Request.Builder().url("wss://housenail.sk/api/admin/live?stream=1")
            .header("Origin", "https://housenail.sk").header("Cookie", ticket.cookie).build()
        lease = now + 15_000L
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = opened(webSocket)
            override fun onMessage(webSocket: WebSocket, text: String) = message(webSocket, text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                ended(webSocket); webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(webSocket)
        })
    }

    private fun retire() { val old = socket; socket = null; old?.cancel() }
    @Synchronized private fun opened(ws: WebSocket) {
        if (ws !== socket || closed) { ws.cancel(); return }
        lease = SystemClock.elapsedRealtime() + 100_000L
        failures = 0
    }
    @Synchronized private fun message(ws: WebSocket, raw: String) {
        if (closed || ws !== socket || raw.length > 256) return
        if (raw == "refresh") { pending = true; return }
        val value = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = value.opt("type") as? String ?: return
        val cursor = value.opt("cursor") as? String ?: return
        if (gate.accept(type, cursor)) pending = true
    }
    @Synchronized private fun ended(ws: WebSocket) {
        if (ws !== socket) return
        socket = null; failures = minOf(6, failures + 1)
        next = SystemClock.elapsedRealtime() + minOf(300_000L, 10_000L * (1L shl failures))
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
