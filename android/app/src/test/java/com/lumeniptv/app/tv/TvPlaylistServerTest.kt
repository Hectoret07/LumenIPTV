package com.lumeniptv.app.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class TvPlaylistServerTest {

    @Test
    fun servesMobileUploadPageAndAcceptsUrlAndRawFile() {
        val gotUrl = AtomicReference<Pair<String, String>?>()
        val gotFile = AtomicReference<Pair<String, String>?>()

        val server = TvPlaylistServer(
            onUrlReceived = { name, url -> gotUrl.set(name to url) },
            onRawContentReceived = { name, content -> gotFile.set(name to content) }
        )

        val base = server.start()
        assertNotNull("Server should start on local LAN IP", base)

        val port = base!!.substringAfterLast(":").toInt()
        val localBase = "http://127.0.0.1:$port"
        val http = OkHttpClient()

        try {
            // 1. GET / serves Cinema Glass HTML upload page
            http.newCall(Request.Builder().url("$localBase/").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val html = resp.body!!.string()
                assertTrue(html.contains("Lumen<span>IPTV</span> TV"))
            }

            // 2. POST URL submission
            val urlJson = """{"mode":"url","name":"Mi TV","url":"https://example.com/tv.m3u8"}"""
            val urlReq = Request.Builder()
                .url("$localBase/api/upload")
                .post(urlJson.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(urlReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("\"ok\":true"))
            }
            assertEquals("Mi TV" to "https://example.com/tv.m3u8", gotUrl.get())

            // 3. POST raw M3U file upload
            val fileJson = """{"mode":"file","name":"Local.m3u","content":"#EXTM3U\n#EXTINF:-1,Test\nhttp://a/b.m3u8"}"""
            val fileReq = Request.Builder()
                .url("$localBase/api/upload")
                .post(fileJson.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(fileReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("\"ok\":true"))
            }
            assertEquals("Local.m3u", gotFile.get()?.first)
            assertTrue(gotFile.get()?.second?.contains("#EXTM3U") == true)
        } finally {
            server.stop()
        }
    }
}
