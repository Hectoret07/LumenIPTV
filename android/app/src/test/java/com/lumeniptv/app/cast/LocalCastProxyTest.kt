package com.lumeniptv.app.cast

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean

class LocalCastProxyTest {

    @Test
    fun rewritesRelativeAndAbsoluteHlsUrlsThroughProxy() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-KEY:METHOD=AES-128,URI="keys/enc.key"
            #EXTINF:4.0,
            seg_001.ts
            #EXTINF:4.0,
            https://cdn.example.com/live/sub.m3u8?token=abc
        """.trimIndent()

        val rewritten = LocalCastProxy.rewriteM3u8Playlist(
            playlistText = m3u8,
            upstreamUrl = "http://iptv.test:8080/live/ch1/index.m3u8",
            proxyBaseUrl = "http://192.168.1.50:9999"
        )

        val lines = rewritten.lines()
        assertTrue(lines[2].startsWith("#EXT-X-KEY:METHOD=AES-128,URI=\"http://192.168.1.50:9999/stream?u="))
        assertTrue(lines[4].startsWith("http://192.168.1.50:9999/stream?u="))
        assertTrue(lines[6].startsWith("http://192.168.1.50:9999/hls.m3u8?u="))

        val segParam = lines[4].substringAfter("?u=")
        assertEquals("http://iptv.test:8080/live/ch1/seg_001.ts", LocalCastProxy.decodeUrlParam(segParam))

        val subParam = lines[6].substringAfter("?u=")
        assertEquals("https://cdn.example.com/live/sub.m3u8?token=abc", LocalCastProxy.decodeUrlParam(subParam))
    }

    @Test
    fun detectsTsSyncBytes() {
        val buf = ByteArray(512)
        buf[5] = 0x47
        buf[5 + 188] = 0x47
        assertTrue(LocalCastProxy.hasTsSyncBytes(buf, buf.size))
    }

    @Test
    fun liveRawTsStreamIsConvertedToCorsHlsPlaylistAndSegments() {
        // Spin up a local mock IPTV server emitting continuous 188-byte MPEG-TS packets
        val mockRunning = AtomicBoolean(true)
        val mockServer = ServerSocket(0)
        val mockPort = mockServer.localPort

        val serverThread = Thread {
            while (mockRunning.get()) {
                try {
                    val sock = mockServer.accept()
                    Thread {
                        sock.use { s ->
                            val out = BufferedOutputStream(s.getOutputStream())
                            val headers = "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n"
                            out.write(headers.toByteArray(Charsets.ISO_8859_1))
                            out.flush()

                            // Build valid-looking 188-byte PAT packet + video packets
                            val pat = ByteArray(188)
                            pat[0] = 0x47
                            pat[1] = 0x40 // PUSI=1, PID=0x0000
                            pat[2] = 0x00
                            pat[3] = 0x10

                            val pkt = ByteArray(188)
                            pkt[0] = 0x47
                            pkt[1] = 0x01 // PID=0x0100
                            pkt[2] = 0x00
                            pkt[3] = 0x10

                            // Stream ~2.2 seconds of TS packets so at least 1 segment cuts cleanly
                            val endAt = System.currentTimeMillis() + 3000L
                            while (mockRunning.get() && System.currentTimeMillis() < endAt) {
                                out.write(pat)
                                repeat(400) { out.write(pkt) }
                                out.flush()
                                Thread.sleep(100)
                            }
                        }
                    }.start()
                } catch (_: Exception) {
                    break
                }
            }
        }.apply { isDaemon = true; start() }

        val proxy = LocalCastProxy()
        try {
            val prepared = proxy.prepareChannel(
                url = "http://127.0.0.1:$mockPort/live/user/pass/12345.ts",
                userAgent = "TestAgent/1.0",
                referrer = null,
                isLiveHint = true
            )
            assertEquals(LocalCastProxy.StreamKind.MPEG_TS_LIVE, prepared.streamKind)
            assertEquals("application/vnd.apple.mpegurl", prepared.contentType)

            // Fetch live.m3u8 via localhost (same port) and verify CORS + segments
            val localM3u8Url = "http://127.0.0.1:${proxy.port}/live.m3u8"
            val http = OkHttpClient()
            http.newCall(Request.Builder().url(localM3u8Url).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("*", resp.header("Access-Control-Allow-Origin"))
                val body = resp.body!!.string()
                assertTrue(body.contains("#EXTM3U"))
                assertTrue(body.contains("/seg/1.ts"))
            }

            // Fetch segment 1 and verify CORS + MPEG-TS sync byte 0x47
            val segUrl = "http://127.0.0.1:${proxy.port}/seg/1.ts"
            http.newCall(Request.Builder().url(segUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("*", resp.header("Access-Control-Allow-Origin"))
                val bytes = resp.body!!.bytes()
                assertTrue(bytes.size >= 188 * 10)
                assertEquals(0x47.toByte(), bytes[0])
                assertEquals(0x47.toByte(), bytes[188])
            }
        } finally {
            proxy.stop()
            mockRunning.set(false)
            runCatching { mockServer.close() }
            serverThread.interrupt()
        }
    }
}
