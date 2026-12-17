package app.netlify.zaynplay.engine

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * (v2.1.77) Real local HTTP proxy / relay on 127.0.0.1, shared by
 * two Settings → Network toggles:
 *
 *  - External Player Proxy: the picked stream is handed to the
 *    external player as a tokenised loopback relay URL
 *    (http://127.0.0.1:<port>/r/<token>/<file>). Every relay fetch
 *    goes through the app's own OkHttp client (app.baseClient), so
 *    the configured DNS-over-HTTPS resolver and the link's own
 *    headers (Referer / Cookie / User-Agent …) apply exactly as
 *    they do for in-app playback. Range requests pass through, and
 *    HLS playlists are rewritten so variant / segment / key / map
 *    URIs (relative or absolute) also come back through the relay
 *    with the same headers. DRM links never reach here — the
 *    caller skips them, as before.
 *  - WebView Proxy: the same server runs in plain HTTP-proxy mode
 *    (absolute-URI requests fetched via app.baseClient, CONNECT
 *    tunnels whose host is resolved through that client's DNS —
 *    i.e. the DoH resolver when one is selected) and the platform
 *    proxy override points the extractor WebView at it.
 *
 * Lifecycle: the server socket binds an ephemeral loopback port on
 * demand (first relay URL, or WebView Proxy switched on / restored
 * at app start). It stops itself after [IDLE_TIMEOUT_MS] with no
 * clients and no relay activity, unless WebView Proxy is holding
 * it open. All state is guarded by [lock] / concurrent maps; the
 * accept and handler threads are daemons from a pool that is shut
 * down with the server, so nothing leaks past a stop.
 *
 * Limits, honestly: DASH (.mpd) manifests are relayed byte-for-byte
 * (their segment URLs are not rewritten), and while the server is
 * running any app on the device could use the plain proxy mode on
 * loopback — the relay paths themselves need the unguessable
 * per-stream token. Nothing here is a VPN: traffic still leaves
 * from the device's own connection, only DNS + headers are the
 * app's.
 */
object ZaynLocalProxy {

    private const val IDLE_TIMEOUT_MS = 30L * 60L * 1000L
    private const val MAX_HEAD_BYTES = 64 * 1024
    private const val MAX_PLAYLIST_BYTES = 16 * 1024 * 1024
    private const val MAX_PROXY_BODY_BYTES = 32 * 1024 * 1024

    private class RelaySession(
        val upstreamUrl: String,
        val headers: Map<String, String>,
        @Volatile var lastUsedAt: Long,
    )

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var pool: java.util.concurrent.ExecutorService? = null
    @Volatile private var boundPort: Int = 0
    @Volatile private var keepAliveForWebView: Boolean = false
    @Volatile private var lastActivityAt: Long = 0L
    private val activeClients = AtomicInteger(0)
    private val sessions = ConcurrentHashMap<String, RelaySession>()
    private val tokenByUpstream = ConcurrentHashMap<String, String>()

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Register [upstreamUrl] (+ its headers) behind a fresh relay
     * token and return the loopback URL to hand to the external
     * player, or null when the server could not start.
     */
    fun relayUrl(upstreamUrl: String, headers: Map<String, String>): String? {
        val port = ensureStarted() ?: return null
        val token = tokenFor(upstreamUrl, headers)
        lastActivityAt = System.currentTimeMillis()
        return "http://127.0.0.1:$port/r/$token/${fileNameFor(upstreamUrl)}"
    }

    /** True when this device's WebView supports a proxy override. */
    fun isWebViewProxySupported(): Boolean = try {
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
    } catch (t: Throwable) {
        false
    }

    /**
     * Apply (or clear) the WebView proxy override. Returns false
     * when enabling was requested but the platform does not support
     * the override or the local server could not start — the caller
     * must then keep the toggle OFF and say so, never fake it.
     */
    fun applyWebViewProxy(enabled: Boolean): Boolean {
        if (!isWebViewProxySupported()) {
            if (enabled) {
                EngineLogger.log("proxy", "WebView proxy override not supported on this device")
            }
            return !enabled
        }
        val direct = Executor { command -> command.run() }
        return try {
            if (enabled) {
                val port = ensureStarted() ?: return false
                keepAliveForWebView = true
                val config = ProxyConfig.Builder()
                    .addProxyRule("127.0.0.1:$port")
                    .addDirect()
                    .setReverseBypassEnabled(true)
                    .build()
                ProxyController.getInstance().setProxyOverride(config, direct, Runnable { })
                EngineLogger.log("proxy", "WebView proxy override applied")
                true
            } else {
                keepAliveForWebView = false
                ProxyController.getInstance().clearProxyOverride(direct, Runnable { })
                EngineLogger.log("proxy", "WebView proxy override cleared")
                stopIfIdleNow()
                true
            }
        } catch (t: Throwable) {
            EngineLogger.log("proxy", "WebView proxy apply failed: ${t.javaClass.simpleName}")
            if (enabled) keepAliveForWebView = false
            false
        }
    }

    // ------------------------------------------------------------------
    // Server lifecycle
    // ------------------------------------------------------------------

    private fun ensureStarted(): Int? {
        synchronized(lock) {
            val existing = serverSocket
            if (existing != null && !existing.isClosed) return boundPort
            return try {
                val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
                socket.soTimeout = 5_000
                val executor = Executors.newCachedThreadPool(ThreadFactory { runnable ->
                    Thread(runnable, "zayn-local-proxy").apply { isDaemon = true }
                })
                serverSocket = socket
                pool = executor
                boundPort = socket.localPort
                lastActivityAt = System.currentTimeMillis()
                executor.execute { acceptLoop(socket, executor) }
                EngineLogger.log("proxy", "local proxy started")
                boundPort
            } catch (t: Throwable) {
                EngineLogger.log("proxy", "local proxy start failed: ${t.javaClass.simpleName}")
                serverSocket = null
                pool = null
                boundPort = 0
                null
            }
        }
    }

    private fun stopLocked() {
        try {
            serverSocket?.close()
        } catch (t: Throwable) {
            // Already closed; stopping continues regardless.
        }
        serverSocket = null
        boundPort = 0
        sessions.clear()
        tokenByUpstream.clear()
        val executor = pool
        pool = null
        executor?.shutdown()
        EngineLogger.log("proxy", "local proxy stopped")
    }

    /** Stop right away when nothing is using the server any more. */
    private fun stopIfIdleNow() {
        synchronized(lock) {
            if (serverSocket == null || keepAliveForWebView) return
            if (activeClients.get() > 0) return
            val now = System.currentTimeMillis()
            val relayRecentlyUsed = sessions.values.any { now - it.lastUsedAt < IDLE_TIMEOUT_MS }
            if (!relayRecentlyUsed) stopLocked()
        }
    }

    private fun acceptLoop(socket: ServerSocket, executor: java.util.concurrent.ExecutorService) {
        while (!socket.isClosed) {
            val client: Socket = try {
                socket.accept()
            } catch (t: Throwable) {
                // Accept timeout (soTimeout) lands here every 5 s and
                // is the idle reaper's tick; a closed socket ends it.
                if (socket.isClosed) break
                reapIdle(socket)
                continue
            }
            activeClients.incrementAndGet()
            try {
                executor.execute {
                    try {
                        handleClient(client)
                    } catch (t: Throwable) {
                        // One bad client must never take the server down.
                    } finally {
                        try {
                            client.close()
                        } catch (t: Throwable) {
                            // Already closed by the handler.
                        }
                        activeClients.decrementAndGet()
                        lastActivityAt = System.currentTimeMillis()
                    }
                }
            } catch (t: Throwable) {
                activeClients.decrementAndGet()
                try {
                    client.close()
                } catch (ignored: Throwable) {
                    // Nothing useful left to do for this client.
                }
            }
        }
    }

    /** Idle reaper, ticked from the accept loop. */
    private fun reapIdle(socket: ServerSocket) {
        val now = System.currentTimeMillis()
        // Expire stale relay sessions even while WebView Proxy holds
        // the server open, so tokens do not accumulate forever.
        val stale = sessions.entries.filter { now - it.value.lastUsedAt >= IDLE_TIMEOUT_MS }
        for ((token, session) in stale) {
            sessions.remove(token)
            tokenByUpstream.remove(upstreamKey(session.upstreamUrl, session.headers), token)
        }
        if (keepAliveForWebView || activeClients.get() > 0) return
        if (now - lastActivityAt < IDLE_TIMEOUT_MS) return
        synchronized(lock) {
            if (serverSocket === socket && !keepAliveForWebView && activeClients.get() == 0 &&
                System.currentTimeMillis() - lastActivityAt >= IDLE_TIMEOUT_MS
            ) {
                stopLocked()
            }
        }
    }

    // ------------------------------------------------------------------
    // Relay sessions
    // ------------------------------------------------------------------

    private fun upstreamKey(url: String, headers: Map<String, String>): String =
        url + "\n" + headers.entries.sortedBy { it.key.lowercase() }
            .joinToString("\n") { it.key.lowercase() + ":" + it.value }

    private fun tokenFor(upstreamUrl: String, headers: Map<String, String>): String {
        val key = upstreamKey(upstreamUrl, headers)
        tokenByUpstream[key]?.let { existing ->
            sessions[existing]?.let { session ->
                session.lastUsedAt = System.currentTimeMillis()
                return existing
            }
        }
        val token = UUID.randomUUID().toString().replace("-", "")
        sessions[token] = RelaySession(upstreamUrl, LinkedHashMap(headers), System.currentTimeMillis())
        val raced = tokenByUpstream.putIfAbsent(key, token)
        if (raced != null && raced != token) {
            sessions.remove(token)
            sessions[raced]?.lastUsedAt = System.currentTimeMillis()
            return raced
        }
        return token
    }

    private fun fileNameFor(url: String): String {
        val path = try {
            URI(url).path ?: ""
        } catch (t: Throwable) {
            ""
        }
        val last = path.substringAfterLast('/').filter {
            it.isLetterOrDigit() || it == '.' || it == '-' || it == '_'
        }
        return when {
            last.contains('.') && last.length > 1 -> last
            path.contains(".m3u8", ignoreCase = true) -> "stream.m3u8"
            last.isNotBlank() -> last
            else -> "stream"
        }
    }

    private fun relayUrlForChild(childUrl: String, headers: Map<String, String>): String {
        val token = tokenFor(childUrl, headers)
        return "http://127.0.0.1:$boundPort/r/$token/${fileNameFor(childUrl)}"
    }

    // ------------------------------------------------------------------
    // HTTP handling
    // ------------------------------------------------------------------

    private class ClientRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    )

    private fun handleClient(client: Socket) {
        client.soTimeout = 120_000
        val input = BufferedInputStream(client.getInputStream())
        val output = BufferedOutputStream(client.getOutputStream())
        val request = readRequestHead(input) ?: return
        lastActivityAt = System.currentTimeMillis()
        when {
            request.method.equals("CONNECT", ignoreCase = true) ->
                handleConnect(request, input, output, client)
            request.target.startsWith("/r/") ->
                handleRelay(request, output)
            request.target.startsWith("http://", ignoreCase = true) ->
                handleAbsoluteProxy(request, input, output)
            else -> writeSimple(output, 400, "Bad Request", "Unsupported proxy request")
        }
        try {
            output.flush()
        } catch (t: Throwable) {
            // Client already gone; the socket close in the caller ends it.
        }
    }

    private fun readRequestHead(input: InputStream): ClientRequest? {
        val head = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (head.size() < MAX_HEAD_BYTES) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            matched = if (b.toByte() == terminator[matched]) matched + 1 else if (b == '\r'.code) 1 else 0
            if (matched == terminator.size) break
        }
        if (head.size() >= MAX_HEAD_BYTES) return null
        val lines = head.toString(Charsets.ISO_8859_1.name()).split("\r\n")
        val first = lines.firstOrNull()?.trim().orEmpty()
        val parts = first.split(" ")
        if (parts.size < 2) return null
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers[name] = if (headers.containsKey(name)) headers[name] + ", " + value else value
        }
        return ClientRequest(parts[0].uppercase(), parts[1], headers)
    }

    /** Relay fetch: token → upstream URL + the link's own headers. */
    private fun handleRelay(request: ClientRequest, output: OutputStream) {
        if (request.method != "GET" && request.method != "HEAD") {
            writeSimple(output, 405, "Method Not Allowed", "Relay is read-only")
            return
        }
        val token = request.target.removePrefix("/r/").substringBefore('/').substringBefore('?')
        val session = sessions[token]
        if (session == null) {
            writeSimple(output, 404, "Not Found", "Unknown or expired relay link")
            return
        }
        session.lastUsedAt = System.currentTimeMillis()
        val builder = Request.Builder().url(session.upstreamUrl)
        var hasUserAgent = false
        for ((name, value) in session.headers) {
            val lower = name.lowercase()
            if (lower == "host" || lower == "content-length" || lower == "connection" ||
                lower == "range" || lower == "accept-encoding"
            ) {
                continue
            }
            if (lower == "user-agent") hasUserAgent = true
            try {
                builder.header(name, value)
            } catch (t: Throwable) {
                // One malformed provider header must not kill the relay.
            }
        }
        if (!hasUserAgent) builder.header("User-Agent", USER_AGENT)
        // Range / conditional headers belong to the external player.
        for (name in listOf("range", "if-range", "if-none-match", "if-modified-since")) {
            request.headers[name]?.let { builder.header(name, it) }
        }
        if (request.method == "HEAD") builder.head() else builder.get()
        executeAndWrite(builder.build(), request.method, output, session)
    }

    /** Plain HTTP-proxy fetch (WebView Proxy mode, http:// targets). */
    private fun handleAbsoluteProxy(request: ClientRequest, input: InputStream, output: OutputStream) {
        val bodyBytes = readRequestBody(request, input)
        if (bodyBytes == null) {
            writeSimple(output, 413, "Payload Too Large", "Proxy request body too large")
            return
        }
        val builder = Request.Builder().url(request.target)
        for ((name, value) in request.headers) {
            if (name == "host" || name == "content-length" || name == "connection" ||
                name == "proxy-connection" || name == "accept-encoding" ||
                name == "proxy-authorization"
            ) {
                continue
            }
            try {
                builder.header(name, value)
            } catch (t: Throwable) {
                // Skip a malformed header rather than failing the page.
            }
        }
        val method = request.method
        val body = when {
            method == "GET" || method == "HEAD" -> null
            else -> bodyBytes.toRequestBody(
                request.headers["content-type"]?.toMediaTypeOrNull(),
            )
        }
        try {
            builder.method(method, body)
        } catch (t: Throwable) {
            writeSimple(output, 400, "Bad Request", "Unsupported method")
            return
        }
        executeAndWrite(builder.build(), method, output, null)
    }

    private fun readRequestBody(request: ClientRequest, input: InputStream): ByteArray? {
        val transferEncoding = request.headers["transfer-encoding"]?.lowercase().orEmpty()
        if (transferEncoding.contains("chunked")) {
            val out = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readAsciiLine(input) ?: return null
                val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: return null
                if (size == 0) {
                    // Trailer lines end with a blank line.
                    while (true) {
                        val trailer = readAsciiLine(input) ?: break
                        if (trailer.isEmpty()) break
                    }
                    break
                }
                if (out.size() + size > MAX_PROXY_BODY_BYTES) return null
                copyExactly(input, out, size)
                readAsciiLine(input) // CRLF after the chunk
            }
            return out.toByteArray()
        }
        val length = request.headers["content-length"]?.toLongOrNull() ?: 0L
        if (length <= 0L) return ByteArray(0)
        if (length > MAX_PROXY_BODY_BYTES) return null
        val out = ByteArrayOutputStream(length.toInt())
        copyExactly(input, out, length.toInt())
        return out.toByteArray()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (line.size() < 8192) {
            val b = input.read()
            if (b < 0) return if (line.size() == 0) null else line.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) line.write(b)
        }
        return line.toString(Charsets.ISO_8859_1.name())
    }

    private fun copyExactly(input: InputStream, out: OutputStream, count: Int) {
        val buffer = ByteArray(16 * 1024)
        var remaining = count
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    /**
     * Fetch upstream through the app client (DoH DNS, shared pool)
     * and stream the answer back. Relayed HLS playlists are
     * rewritten; everything else is byte-for-byte.
     */
    private fun executeAndWrite(
        upstreamRequest: Request,
        clientMethod: String,
        output: OutputStream,
        session: RelaySession?,
    ) {
        val client = app.baseClient.newBuilder()
            .cache(null)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        val response = try {
            client.newCall(upstreamRequest).execute()
        } catch (t: Throwable) {
            EngineLogger.log("proxy", "upstream fetch failed: ${t.javaClass.simpleName}")
            writeSimple(output, 502, "Bad Gateway", "Upstream fetch failed")
            return
        }
        response.use { resp ->
            val body = resp.body
            val finalUrl = resp.request.url.toString()
            val contentType = resp.header("Content-Type") ?: body?.contentType()?.toString()
            val head = StringBuilder()
            head.append("HTTP/1.1 ").append(resp.code).append(' ')
                .append(resp.message.ifBlank { "OK" }).append("\r\n")
            val skip = setOf(
                "connection", "keep-alive", "transfer-encoding",
                "content-length", "content-encoding",
            )
            for (name in resp.headers.names()) {
                if (name.lowercase() in skip) continue
                for (value in resp.headers.values(name)) {
                    head.append(name).append(": ").append(value).append("\r\n")
                }
            }
            if (clientMethod == "HEAD" || body == null) {
                val length = body?.contentLength() ?: -1L
                if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n")
                head.append("Connection: close\r\n\r\n")
                output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                return
            }
            val stream = body.byteStream()
            val looksHls = session != null && resp.code != 206 &&
                (contentType?.contains("mpegurl", ignoreCase = true) == true ||
                    finalUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true))
            if (looksHls) {
                val bytes = readUpTo(stream, MAX_PLAYLIST_BYTES)
                if (bytes != null && bytes.size <= MAX_PLAYLIST_BYTES && isPlaylist(bytes)) {
                    val rewritten = rewritePlaylist(
                        String(bytes, Charsets.UTF_8), finalUrl, session!!.headers,
                    ).toByteArray(Charsets.UTF_8)
                    head.append("Content-Length: ").append(rewritten.size).append("\r\n")
                    head.append("Connection: close\r\n\r\n")
                    output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                    output.write(rewritten)
                    return
                }
                // Not actually a playlist (or too large): stream the
                // bytes already read, then the rest, unchanged.
                val length = body.contentLength()
                if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n")
                head.append("Connection: close\r\n\r\n")
                output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (bytes != null) output.write(bytes)
                copyStream(stream, output)
                return
            }
            // Generic content type but a playlist body: sniff the
            // first bytes only when the body is small enough to hold.
            val length = body.contentLength()
            if (session != null && resp.code != 206 && length in 1..MAX_PLAYLIST_BYTES.toLong() &&
                (contentType == null || contentType.contains("text", ignoreCase = true) ||
                    contentType.contains("octet-stream", ignoreCase = true))
            ) {
                val bytes = readUpTo(stream, MAX_PLAYLIST_BYTES)
                if (bytes != null && isPlaylist(bytes)) {
                    val rewritten = rewritePlaylist(
                        String(bytes, Charsets.UTF_8), finalUrl, session.headers,
                    ).toByteArray(Charsets.UTF_8)
                    head.append("Content-Length: ").append(rewritten.size).append("\r\n")
                    head.append("Connection: close\r\n\r\n")
                    output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                    output.write(rewritten)
                    return
                }
                if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n")
                head.append("Connection: close\r\n\r\n")
                output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (bytes != null) output.write(bytes)
                copyStream(stream, output)
                return
            }
            if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n")
            head.append("Connection: close\r\n\r\n")
            output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            copyStream(stream, output)
        }
    }

    private fun readUpTo(stream: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (out.size() + read > max) {
                // Too large to rewrite: hand back what was read so
                // the caller can stream it plus the remainder. The
                // chunk that crossed the cap is included.
                out.write(buffer, 0, read)
                return out.toByteArray()
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun isPlaylist(bytes: ByteArray): Boolean {
        val text = String(bytes, 0, minOf(bytes.size, 64), Charsets.UTF_8).trimStart()
        return text.startsWith("#EXTM3U")
    }

    /**
     * Rewrite every URI in an HLS playlist — bare URI lines and
     * URI="…" attributes (keys, maps, media renditions) — to a
     * relay URL carrying the same headers. Relative URIs resolve
     * against the playlist's final (post-redirect) URL, and a
     * signed playlist query is re-attached to same-host children
     * exactly as in-app playback does.
     */
    private fun rewritePlaylist(playlist: String, baseUrl: String, headers: Map<String, String>): String {
        val uriAttribute = Regex("URI=\"([^\"]+)\"")
        return playlist.lineSequence().joinToString("\n") { rawLine ->
            val line = rawLine.trimEnd('\r')
            when {
                line.isBlank() -> line
                line.startsWith("#") -> uriAttribute.replace(line) { match ->
                    "URI=\"" + relayChild(match.groupValues[1], baseUrl, headers) + "\""
                }
                else -> relayChild(line.trim(), baseUrl, headers)
            }
        } + (if (playlist.endsWith("\n")) "\n" else "")
    }

    private fun relayChild(uri: String, baseUrl: String, headers: Map<String, String>): String {
        if (uri.isBlank() || uri.startsWith("data:", ignoreCase = true)) return uri
        val resolved = try {
            URI(baseUrl).resolve(uri).toString()
        } catch (t: Throwable) {
            return uri
        }
        if (!resolved.startsWith("http://", ignoreCase = true) &&
            !resolved.startsWith("https://", ignoreCase = true)
        ) {
            return uri
        }
        return relayUrlForChild(ZaynHeaderManager.reattachToken(baseUrl, resolved), headers)
    }

    /** CONNECT tunnel: host resolved through the app client's DNS. */
    private fun handleConnect(
        request: ClientRequest,
        input: InputStream,
        output: OutputStream,
        client: Socket,
    ) {
        val authority = request.target
        val host: String
        val port: Int
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) {
                writeSimple(output, 400, "Bad Request", "Bad CONNECT target")
                return
            }
            host = authority.substring(1, close)
            port = authority.substring(close + 1).removePrefix(":").toIntOrNull() ?: 443
        } else {
            host = authority.substringBeforeLast(':')
            port = authority.substringAfterLast(':', "443").toIntOrNull() ?: 443
        }
        if (host.isBlank()) {
            writeSimple(output, 400, "Bad Request", "Bad CONNECT target")
            return
        }
        val addresses = try {
            app.baseClient.dns.lookup(host)
        } catch (t: Throwable) {
            EngineLogger.log("proxy", "CONNECT DNS lookup failed: ${t.javaClass.simpleName}")
            writeSimple(output, 502, "Bad Gateway", "DNS lookup failed")
            return
        }
        var upstream: Socket? = null
        for (address in addresses) {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(address, port), 15_000)
                upstream = socket
                break
            } catch (t: Throwable) {
                // Try the next resolved address.
            }
        }
        val tunnel = upstream
        if (tunnel == null) {
            writeSimple(output, 502, "Bad Gateway", "Could not connect upstream")
            return
        }
        tunnel.soTimeout = 120_000
        output.write(
            "HTTP/1.1 200 Connection Established\r\nConnection: close\r\n\r\n"
                .toByteArray(Charsets.ISO_8859_1),
        )
        output.flush()
        val upstreamOut = BufferedOutputStream(tunnel.getOutputStream())
        val upstreamIn = BufferedInputStream(tunnel.getInputStream())
        val pump = Thread({
            try {
                copyStream(input, upstreamOut)
            } catch (t: Throwable) {
                // Either side closed; the reverse pump ends the tunnel.
            } finally {
                try {
                    tunnel.shutdownOutput()
                } catch (t: Throwable) {
                    // Tunnel already closed.
                }
            }
        }, "zayn-local-proxy-tunnel")
        pump.isDaemon = true
        pump.start()
        try {
            copyStream(upstreamIn, output)
        } catch (t: Throwable) {
            // Client or upstream closed the tunnel.
        } finally {
            try {
                tunnel.close()
            } catch (t: Throwable) {
                // Already closed.
            }
            try {
                client.shutdownInput()
            } catch (t: Throwable) {
                // Already closed.
            }
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }

    private fun writeSimple(output: OutputStream, code: Int, reason: String, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        try {
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            output.write(body)
            output.flush()
        } catch (t: Throwable) {
            // Client already gone.
        }
    }
}
