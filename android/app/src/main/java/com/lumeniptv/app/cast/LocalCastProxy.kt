package com.lumeniptv.app.cast

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight local HTTP proxy for Chromecast / Google TV.
 *
 * Solves the three reasons IPTV streams hang on Chromecast Default Media Receiver:
 * 1. Adds CORS headers (`Access-Control-Allow-Origin: *`) required by Chromecast's receiver.
 * 2. Injects per-channel `User-Agent` / `Referer` headers and follows redirects transparently.
 * 3. Automatically converts raw continuous MPEG-TS live streams (common on IPTV panels)
 *    into a live sliding-window HLS playlist (`live.m3u8` + `.ts` segments) so Chromecast
 *    can play them natively, while rewriting existing HLS `.m3u8` playlists through the proxy.
 */
class LocalCastProxy {

    enum class StreamKind {
        HLS,
        MPEG_TS_LIVE,
        DIRECT_VOD
    }

    data class PreparedCastMedia(
        val proxyUrl: String,
        val contentType: String,
        val streamKind: StreamKind
    )

    private data class TsSegment(
        val seq: Int,
        val durationSec: Double,
        val bytes: ByteArray
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    @Volatile
    var port: Int = 0
        private set

    // Active channel upstream headers
    @Volatile
    private var activeUserAgent: String = "LumenIPTV-Android/1.3 (ExoPlayer)"

    @Volatile
    private var activeReferrer: String? = null

    @Volatile
    private var activeBaseUrl: String = ""

    // Live MPEG-TS -> HLS segmenter state
    private val tsRunning = AtomicBoolean(false)
    private var tsThread: Thread? = null
    private val tsSegments = CopyOnWriteArrayList<TsSegment>()
    private val tsSeqCounter = AtomicInteger(1)
    private val tsStreamError = AtomicReference<String?>(null)
    private val tsLock = Object()
    private val segmentMap = ConcurrentHashMap<Int, ByteArray>()

    @Synchronized
    fun start(): Int {
        if (running.get() && port > 0) return port
        val ss = ServerSocket(0)
        ss.reuseAddress = true
        serverSocket = ss
        port = ss.localPort
        running.set(true)
        workerPool = Executors.newCachedThreadPool()

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val socket = ss.accept()
                    workerPool?.execute { handleClient(socket) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "lumen-cast-proxy-accept").apply {
            isDaemon = true
            start()
        }
        return port
    }

    @Synchronized
    fun stop() {
        stopTsSegmenter()
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = 0
        workerPool?.shutdownNow()
        workerPool = null
    }

    fun stopTsSegmenter() {
        tsRunning.set(false)
        tsThread?.interrupt()
        tsThread = null
        tsSegments.clear()
        segmentMap.clear()
        tsStreamError.set(null)
    }

    /**
     * Probes the upstream URL, configures proxy mode (HLS rewrite, live TS-to-HLS, or direct VOD),
     * and returns the LAN URL that Chromecast should load.
     */
    fun prepareChannel(
        url: String,
        userAgent: String?,
        referrer: String?,
        isLiveHint: Boolean
    ): PreparedCastMedia {
        val listenPort = start()
        stopTsSegmenter()

        val ua = userAgent?.takeIf { it.isNotBlank() } ?: "LumenIPTV-Android/1.3 (ExoPlayer)"
        activeUserAgent = ua
        activeReferrer = referrer?.takeIf { it.isNotBlank() }

        val lanIp = findLocalIpv4Address()
            ?: throw IllegalStateException("No se detectó IP local Wi-Fi para transmitir a la TV.")
        val base = "http://$lanIp:$listenPort"
        activeBaseUrl = base

        val detected = probeStreamKind(url, ua, referrer, isLiveHint)
        val effectiveUrl = detected.finalUrl
        val encoded = encodeUrlParam(effectiveUrl)

        return when (detected.kind) {
            StreamKind.HLS -> PreparedCastMedia(
                proxyUrl = "$base/hls.m3u8?u=$encoded",
                contentType = "application/vnd.apple.mpegurl",
                streamKind = StreamKind.HLS
            )

            StreamKind.MPEG_TS_LIVE -> {
                startTsSegmenter(effectiveUrl, ua, referrer)
                PreparedCastMedia(
                    proxyUrl = "$base/live.m3u8?t=${System.currentTimeMillis()}",
                    contentType = "application/vnd.apple.mpegurl",
                    streamKind = StreamKind.MPEG_TS_LIVE
                )
            }

            StreamKind.DIRECT_VOD -> PreparedCastMedia(
                proxyUrl = "$base/stream?u=$encoded",
                contentType = detected.contentType ?: guessVodContentType(effectiveUrl),
                streamKind = StreamKind.DIRECT_VOD
            )
        }
    }

    private data class ProbeResult(
        val kind: StreamKind,
        val finalUrl: String,
        val contentType: String?
    )

    private fun probeStreamKind(
        url: String,
        userAgent: String,
        referrer: String?,
        isLiveHint: Boolean
    ): ProbeResult {
        val lower = url.lowercase(Locale.ROOT)
        // Fast path for obvious VOD containers
        if (lower.contains(".mp4") || lower.contains(".webm") || lower.contains(".mkv")) {
            return ProbeResult(StreamKind.DIRECT_VOD, url, guessVodContentType(url))
        }
        // Fast path for explicit HLS URLs
        if (lower.contains(".m3u8")) {
            return ProbeResult(StreamKind.HLS, url, "application/vnd.apple.mpegurl")
        }
        // Fast path for explicit MPEG-TS live URLs (avoids opening a probe connection on strict 1-connection IPTV panels)
        if (lower.substringBefore("?").endsWith(".ts")) {
            return ProbeResult(StreamKind.MPEG_TS_LIVE, url, "video/mp2t")
        }

        // Otherwise sniff the upstream response (follows redirects, reads up to 512 bytes)
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
            referrer?.let { reqBuilder.header("Referer", it) }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                val ct = resp.header("Content-Type")?.lowercase(Locale.ROOT)?.substringBefore(";")?.trim()
                val body = resp.body

                val head = ByteArray(512)
                val n = if (body != null) readUpTo(body.byteStream(), head) else 0
                val headStr = if (n > 0) String(head, 0, n, Charsets.UTF_8).trimStart() else ""

                val isHls = finalUrl.lowercase(Locale.ROOT).contains(".m3u8") ||
                    ct?.contains("mpegurl") == true ||
                    headStr.startsWith("#EXTM3U")

                val isTs = ct == "video/mp2t" ||
                    ct == "application/octet-stream" && hasTsSyncBytes(head, n) ||
                    hasTsSyncBytes(head, n) ||
                    finalUrl.lowercase(Locale.ROOT).endsWith(".ts")

                when {
                    isHls -> ProbeResult(StreamKind.HLS, finalUrl, "application/vnd.apple.mpegurl")
                    isTs -> ProbeResult(StreamKind.MPEG_TS_LIVE, finalUrl, "video/mp2t")
                    ct?.startsWith("video/") == true && !isLiveHint ->
                        ProbeResult(StreamKind.DIRECT_VOD, finalUrl, ct)
                    isLiveHint -> ProbeResult(StreamKind.MPEG_TS_LIVE, finalUrl, "video/mp2t")
                    else -> ProbeResult(StreamKind.DIRECT_VOD, finalUrl, ct ?: "video/mp4")
                }
            }
        }.getOrElse {
            if (isLiveHint) {
                ProbeResult(StreamKind.MPEG_TS_LIVE, url, "video/mp2t")
            } else {
                ProbeResult(StreamKind.HLS, url, "application/vnd.apple.mpegurl")
            }
        }
    }

    private fun startTsSegmenter(url: String, userAgent: String, referrer: String?) {
        stopTsSegmenter()
        tsRunning.set(true)
        tsSeqCounter.set(1)
        tsStreamError.set(null)

        tsThread = Thread({
            var retryCount = 0
            while (tsRunning.get() && retryCount < 4) {
                try {
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("User-Agent", userAgent)
                        .header("Accept", "*/*")
                    referrer?.let { reqBuilder.header("Referer", it) }

                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful || resp.body == null) {
                            tsStreamError.set("HTTP ${resp.code}")
                            retryCount++
                            Thread.sleep(500)
                            return@use
                        }
                        retryCount = 0
                        runTsPacketLoop(resp.body!!.byteStream())
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (e: Exception) {
                    if (!tsRunning.get()) break
                    tsStreamError.set(e.message ?: "Error de conexión")
                    retryCount++
                    runCatching { Thread.sleep(600) }
                }
            }
        }, "lumen-cast-ts-segmenter").apply {
            isDaemon = true
            start()
        }
    }

    private fun runTsPacketLoop(input: InputStream) {
        val bis = BufferedInputStream(input, 65536)
        val packet = ByteArray(188)
        var synced = false

        var cachedPat: ByteArray? = null
        var cachedPmt: ByteArray? = null
        var pmtPid = -1

        val currentSeg = ByteArrayOutputStream(512 * 1024)
        var segStartMs = System.currentTimeMillis()
        var segHasPat = false
        var segHasPmt = false

        val minSegMs = 1800L
        val maxSegMs = 3500L
        val maxSegBytes = 2 * 1024 * 1024

        while (tsRunning.get()) {
            if (!synced) {
                if (!syncToTsHeader(bis, packet)) break
                synced = true
            } else {
                if (!readFully(bis, packet, 0, 188)) break
                if (packet[0] != 0x47.toByte()) {
                    synced = false
                    continue
                }
            }

            val pid = ((packet[1].toInt() and 0x1F) shl 8) or (packet[2].toInt() and 0xFF)
            val pusi = (packet[1].toInt() and 0x40) != 0
            val afc = (packet[3].toInt() and 0x30) ushr 4
            var isRandomAccess = false
            if ((afc == 2 || afc == 3) && (packet[4].toInt() and 0xFF) > 0) {
                isRandomAccess = (packet[5].toInt() and 0x40) != 0
            }

            if (pid == 0 && pusi) {
                cachedPat = packet.copyOf()
                val extractedPmt = parsePmtPidFromPat(packet)
                if (extractedPmt > 0) pmtPid = extractedPmt
                segHasPat = true
            } else if (pmtPid > 0 && pid == pmtPid && pusi) {
                cachedPmt = packet.copyOf()
                segHasPmt = true
            }

            val elapsed = System.currentTimeMillis() - segStartMs
            val shouldSplit = currentSeg.size() > 64 * 1024 && (
                (elapsed >= minSegMs && (isRandomAccess || (pid == 0 && pusi))) ||
                    elapsed >= maxSegMs ||
                    currentSeg.size() >= maxSegBytes
                )

            if (shouldSplit) {
                val durSec = (elapsed / 1000.0).coerceIn(1.0, 6.0)
                val segBytes = currentSeg.toByteArray()
                publishTsSegment(segBytes, durSec)

                currentSeg.reset()
                segStartMs = System.currentTimeMillis()
                segHasPat = false
                segHasPmt = false

                // Prepend PAT & PMT so Chromecast decoder can start cleanly on every segment
                if (pid != 0) {
                    cachedPat?.let {
                        currentSeg.write(it)
                        segHasPat = true
                    }
                    cachedPmt?.let {
                        currentSeg.write(it)
                        segHasPmt = true
                    }
                }
            }

            // Ensure very first segment also gets PAT/PMT if we already cached them
            if (currentSeg.size() == 0 && pid != 0) {
                if (!segHasPat) cachedPat?.let { currentSeg.write(it); segHasPat = true }
                if (!segHasPmt) cachedPmt?.let { currentSeg.write(it); segHasPmt = true }
            }

            currentSeg.write(packet)
        }
    }

    private fun publishTsSegment(bytes: ByteArray, durationSec: Double) {
        val seq = tsSeqCounter.getAndIncrement()
        val seg = TsSegment(seq = seq, durationSec = durationSec, bytes = bytes)
        segmentMap[seq] = bytes
        tsSegments.add(seg)

        // Keep a rolling window of 8 segments in memory
        while (tsSegments.size > 8) {
            val removed = tsSegments.removeAt(0)
            segmentMap.remove(removed.seq)
        }

        synchronized(tsLock) {
            tsLock.notifyAll()
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 20_000
            val input = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
            val output = BufferedOutputStream(sock.getOutputStream(), 32768)

            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.ROOT)
            val fullTarget = parts[1]

            // Read request headers (keep Range if present)
            var rangeHeader: String? = null
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            if (method == "OPTIONS") {
                sendSimpleResponse(output, 204, "No Content", "text/plain", ByteArray(0))
                return
            }

            val path = fullTarget.substringBefore("?")
            val query = fullTarget.substringAfter("?", "")

            when {
                path == "/live.m3u8" -> handleLiveTsPlaylist(output)
                path.startsWith("/seg/") && path.endsWith(".ts") -> {
                    val id = path.removePrefix("/seg/").removeSuffix(".ts").toIntOrNull()
                    val data = id?.let { segmentMap[it] }
                    if (data != null) {
                        sendSimpleResponse(output, 200, "OK", "video/mp2t", data)
                    } else {
                        sendSimpleResponse(output, 404, "Not Found", "text/plain", "Segment expired".toByteArray())
                    }
                }
                path == "/hls.m3u8" -> {
                    val upstream = parseQueryParam(query, "u")?.let { decodeUrlParam(it) }
                    if (upstream.isNullOrBlank()) {
                        sendSimpleResponse(output, 400, "Bad Request", "text/plain", "Missing u".toByteArray())
                    } else {
                        handleHlsProxy(output, upstream)
                    }
                }
                path == "/stream" -> {
                    val upstream = parseQueryParam(query, "u")?.let { decodeUrlParam(it) }
                    if (upstream.isNullOrBlank()) {
                        sendSimpleResponse(output, 400, "Bad Request", "text/plain", "Missing u".toByteArray())
                    } else {
                        handleBinaryProxy(output, upstream, rangeHeader)
                    }
                }
                else -> sendSimpleResponse(output, 404, "Not Found", "text/plain", "Not Found".toByteArray())
            }
        }
    }

    private fun handleLiveTsPlaylist(output: BufferedOutputStream) {
        // Wait up to 8s for at least 1 segment to be produced
        val deadline = System.currentTimeMillis() + 8000L
        synchronized(tsLock) {
            while (tsSegments.isEmpty() && tsRunning.get() && System.currentTimeMillis() < deadline) {
                val waitMs = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                runCatching { tsLock.wait(waitMs) }
            }
        }

        val snapshot = tsSegments.toList()
        if (snapshot.isEmpty()) {
            val msg = tsStreamError.get() ?: "Stream not ready"
            sendSimpleResponse(output, 503, "Service Unavailable", "text/plain", msg.toByteArray())
            return
        }

        // Expose last 5 segments (standard HLS live sliding window)
        val window = if (snapshot.size > 5) snapshot.takeLast(5) else snapshot
        val targetDuration = window.maxOf { kotlin.math.ceil(it.durationSec).toInt() }.coerceAtLeast(3)
        val firstSeq = window.first().seq

        val m3u8 = buildString {
            append("#EXTM3U\n")
            append("#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:").append(targetDuration).append("\n")
            append("#EXT-X-MEDIA-SEQUENCE:").append(firstSeq).append("\n")
            for (seg in window) {
                append(String.format(Locale.US, "#EXTINF:%.3f,\n", seg.durationSec))
                append(activeBaseUrl).append("/seg/").append(seg.seq).append(".ts\n")
            }
        }

        sendSimpleResponse(
            output,
            200,
            "OK",
            "application/vnd.apple.mpegurl",
            m3u8.toByteArray(Charsets.UTF_8)
        )
    }

    private fun handleHlsProxy(output: BufferedOutputStream, upstreamUrl: String) {
        val reqBuilder = Request.Builder()
            .url(upstreamUrl)
            .header("User-Agent", activeUserAgent)
            .header("Accept", "*/*")
        activeReferrer?.let { reqBuilder.header("Referer", it) }

        runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) {
                    sendSimpleResponse(
                        output,
                        resp.code,
                        resp.message.ifBlank { "Upstream Error" },
                        "text/plain",
                        ByteArray(0)
                    )
                    return
                }
                val finalBase = resp.request.url.toString()
                val text = resp.body!!.string()
                val rewritten = rewriteM3u8Playlist(text, finalBase, activeBaseUrl)
                sendSimpleResponse(
                    output,
                    200,
                    "OK",
                    "application/vnd.apple.mpegurl",
                    rewritten.toByteArray(Charsets.UTF_8)
                )
            }
        }.onFailure { err ->
            sendSimpleResponse(
                output,
                502,
                "Bad Gateway",
                "text/plain",
                (err.message ?: "Proxy error").toByteArray()
            )
        }
    }

    private fun handleBinaryProxy(
        output: BufferedOutputStream,
        upstreamUrl: String,
        rangeHeader: String?
    ) {
        val reqBuilder = Request.Builder()
            .url(upstreamUrl)
            .header("User-Agent", activeUserAgent)
            .header("Accept", "*/*")
        activeReferrer?.let { reqBuilder.header("Referer", it) }
        rangeHeader?.let { reqBuilder.header("Range", it) }

        runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body
                if (body == null) {
                    sendSimpleResponse(output, resp.code, "Error", "text/plain", ByteArray(0))
                    return
                }
                val contentType = resp.header("Content-Type") ?: guessVodContentType(upstreamUrl)
                val contentLength = resp.header("Content-Length")
                val contentRange = resp.header("Content-Range")
                val acceptRanges = resp.header("Accept-Ranges")

                val headerText = buildString {
                    append("HTTP/1.1 ").append(resp.code).append(" ")
                        .append(resp.message.ifBlank { "OK" }).append("\r\n")
                    append("Content-Type: ").append(contentType).append("\r\n")
                    contentLength?.let { append("Content-Length: ").append(it).append("\r\n") }
                    contentRange?.let { append("Content-Range: ").append(it).append("\r\n") }
                    acceptRanges?.let { append("Accept-Ranges: ").append(it).append("\r\n") }
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                    append("Access-Control-Allow-Headers: *\r\n")
                    append("Cache-Control: no-cache\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerText.toByteArray(Charsets.ISO_8859_1))

                val buf = ByteArray(32768)
                val stream = body.byteStream()
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                }
                output.flush()
            }
        }.onFailure {
            runCatching {
                sendSimpleResponse(output, 502, "Bad Gateway", "text/plain", ByteArray(0))
            }
        }
    }

    private fun sendSimpleResponse(
        output: BufferedOutputStream,
        statusCode: Int,
        reason: String,
        contentType: String,
        body: ByteArray
    ) {
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(" ").append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            append("Cache-Control: no-cache, no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) {
            output.write(body)
        }
        output.flush()
    }

    companion object {
        private val URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")

        fun rewriteM3u8Playlist(
            playlistText: String,
            upstreamUrl: String,
            proxyBaseUrl: String
        ): String {
            val baseUri = runCatching { URI(upstreamUrl) }.getOrNull()
            return playlistText.lineSequence().joinToString("\n") { rawLine ->
                val line = rawLine.trimEnd('\r')
                val trimmed = line.trim()
                when {
                    trimmed.isEmpty() -> line
                    trimmed.startsWith("#") -> {
                        if (trimmed.contains("URI=\"")) {
                            URI_ATTR_REGEX.replace(line) { m ->
                                val rel = m.groupValues[1]
                                val resolved = resolveUrl(baseUri, rel)
                                val endpoint = if (isPlaylistUrl(resolved)) "hls.m3u8" else "stream"
                                "URI=\"$proxyBaseUrl/$endpoint?u=${encodeUrlParam(resolved)}\""
                            }
                        } else {
                            line
                        }
                    }
                    else -> {
                        val resolved = resolveUrl(baseUri, trimmed)
                        val endpoint = if (isPlaylistUrl(resolved)) "hls.m3u8" else "stream"
                        "$proxyBaseUrl/$endpoint?u=${encodeUrlParam(resolved)}"
                    }
                }
            }
        }

        private fun resolveUrl(base: URI?, target: String): String {
            if (target.startsWith("http://", ignoreCase = true) ||
                target.startsWith("https://", ignoreCase = true)
            ) {
                return target
            }
            return runCatching { base?.resolve(target)?.toString() }.getOrNull() ?: target
        }

        private fun isPlaylistUrl(url: String): Boolean {
            val path = url.substringBefore("?").lowercase(Locale.ROOT)
            return path.endsWith(".m3u8") || path.endsWith(".m3u")
        }

        fun encodeUrlParam(url: String): String {
            val b64 = runCatching {
                Base64.encodeToString(
                    url.toByteArray(Charsets.UTF_8),
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
            }.getOrElse {
                // Fallback for JVM unit tests where android.util.Base64 is mocked
                java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(url.toByteArray(Charsets.UTF_8))
            }
            return URLEncoder.encode(b64, "UTF-8")
        }

        fun decodeUrlParam(param: String): String? {
            val unescaped = runCatching { URLDecoder.decode(param, "UTF-8") }.getOrNull() ?: return null
            val bytes = runCatching {
                Base64.decode(unescaped, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrElse {
                runCatching { java.util.Base64.getUrlDecoder().decode(unescaped) }.getOrNull()
            } ?: return null
            return String(bytes, Charsets.UTF_8)
        }

        private fun parseQueryParam(query: String, key: String): String? {
            for (pair in query.split("&")) {
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq) == key) {
                    return pair.substring(eq + 1)
                }
            }
            return null
        }

        fun hasTsSyncBytes(buf: ByteArray, len: Int): Boolean {
            if (len < 189) return false
            for (i in 0 until (len - 188).coerceAtMost(188)) {
                if (buf[i] == 0x47.toByte() && buf[i + 188] == 0x47.toByte()) {
                    return true
                }
            }
            return false
        }

        private fun syncToTsHeader(bis: BufferedInputStream, firstPacket: ByteArray): Boolean {
            val windowSize = 188 * 3
            bis.mark(windowSize + 188)
            val window = ByteArray(windowSize)
            if (!readFully(bis, window, 0, window.size)) return false
            var syncOffset = -1
            for (i in 0 until 188) {
                if (window[i] == 0x47.toByte() &&
                    window[i + 188] == 0x47.toByte() &&
                    window[i + 376] == 0x47.toByte()
                ) {
                    syncOffset = i
                    break
                }
            }
            if (syncOffset < 0) {
                for (i in 0 until 188) {
                    if (window[i] == 0x47.toByte()) {
                        syncOffset = i
                        break
                    }
                }
            }
            if (syncOffset < 0) return false
            bis.reset()
            var toSkip = syncOffset.toLong()
            while (toSkip > 0) {
                val skipped = bis.skip(toSkip)
                if (skipped <= 0) {
                    if (bis.read() < 0) return false
                    toSkip--
                } else {
                    toSkip -= skipped
                }
            }
            return readFully(bis, firstPacket, 0, 188)
        }

        private fun parsePmtPidFromPat(packet: ByteArray): Int {
            val afc = (packet[3].toInt() and 0x30) ushr 4
            var offset = 4
            if (afc == 3) {
                val afl = packet[4].toInt() and 0xFF
                offset += 1 + afl
            }
            if (offset >= 180) return -1
            val pointerField = packet[offset].toInt() and 0xFF
            offset += 1 + pointerField
            if (offset + 12 >= 188) return -1
            val tableId = packet[offset].toInt() and 0xFF
            if (tableId != 0x00) return -1
            val sectionLen = ((packet[offset + 1].toInt() and 0x0F) shl 8) or (packet[offset + 2].toInt() and 0xFF)
            val entriesStart = offset + 8
            val entriesEnd = (offset + 3 + sectionLen - 4).coerceAtMost(188)
            var pos = entriesStart
            while (pos + 4 <= entriesEnd) {
                val programNum = ((packet[pos].toInt() and 0xFF) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                val pid = ((packet[pos + 2].toInt() and 0x1F) shl 8) or (packet[pos + 3].toInt() and 0xFF)
                if (programNum != 0 && pid > 0) return pid
                pos += 4
            }
            return -1
        }

        private fun readUpTo(stream: InputStream, buf: ByteArray): Int {
            var total = 0
            while (total < buf.size) {
                val r = stream.read(buf, total, buf.size - total)
                if (r <= 0) break
                total += r
            }
            return total
        }

        private fun readFully(stream: InputStream, buf: ByteArray, offset: Int, len: Int): Boolean {
            var pos = offset
            val end = offset + len
            while (pos < end) {
                val r = stream.read(buf, pos, end - pos)
                if (r <= 0) return false
                pos += r
            }
            return true
        }

        private fun guessVodContentType(url: String): String {
            val lower = url.lowercase(Locale.ROOT)
            return when {
                lower.contains(".mp4") -> "video/mp4"
                lower.contains(".webm") -> "video/webm"
                lower.contains(".mkv") -> "video/x-matroska"
                lower.contains(".ts") -> "video/mp2t"
                lower.contains(".m4s") -> "video/iso.segment"
                lower.contains(".aac") -> "audio/aac"
                else -> "application/octet-stream"
            }
        }

        fun findLocalIpv4Address(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return null
                var fallback: String? = null
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                    val name = ni.name.lowercase(Locale.ROOT)
                    for (addr in ni.inetAddresses.toList()) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth")) {
                                return ip
                            }
                            if (fallback == null) fallback = ip
                        }
                    }
                }
                fallback
            }.getOrNull()
        }
    }
}
