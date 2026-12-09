package com.lumeniptv.app.tv

import com.lumeniptv.app.cast.LocalCastProxy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
private data class TvUploadPayload(
    val mode: String = "url",
    val name: String = "",
    val url: String = "",
    val content: String = ""
)

/**
 * Lightweight local HTTP server for Android TV.
 * Users scan the QR code displayed on the TV with their phone and submit either
 * an M3U/M3U8 URL or raw M3U file content without typing on a TV remote.
 */
class TvPlaylistServer(
    private val onUrlReceived: (name: String, url: String) -> Unit,
    private val onRawContentReceived: (name: String, content: String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var pool = Executors.newCachedThreadPool()

    @Volatile
    var serverUrl: String? = null
        private set

    @Synchronized
    fun start(): String? {
        if (running.get() && serverUrl != null) return serverUrl
        val ip = LocalCastProxy.findLocalIpv4Address() ?: return null
        val ss = ServerSocket(0)
        ss.reuseAddress = true
        serverSocket = ss
        running.set(true)
        if (pool.isShutdown) {
            pool = Executors.newCachedThreadPool()
        }
        val url = "http://$ip:${ss.localPort}"
        serverUrl = url

        Thread({
            while (running.get()) {
                try {
                    val sock = ss.accept()
                    pool.execute { handleClient(sock) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "lumen-tv-qr-server").apply {
            isDaemon = true
            start()
        }
        return url
    }

    @Synchronized
    fun stop() {
        running.set(false)
        serverUrl = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val bis = BufferedInputStream(sock.getInputStream())
            val out = BufferedOutputStream(sock.getOutputStream())

            val headerBytes = readUntilHeadersEnd(bis) ?: return
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val reqParts = lines.firstOrNull()?.split(" ") ?: return
            if (reqParts.size < 2) return
            val method = reqParts[0].uppercase(Locale.ROOT)
            val path = reqParts[1].substringBefore("?")

            var contentLength = 0
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            if (method == "GET" && (path == "/" || path == "/index.html")) {
                sendResponse(out, 200, "OK", "text/html; charset=utf-8", UPLOAD_HTML.toByteArray(Charsets.UTF_8))
                return
            }

            if (method == "POST" && path == "/api/upload") {
                if (contentLength <= 0 || contentLength > 15 * 1024 * 1024) {
                    sendResponse(out, 400, "Bad Request", "application/json", """{"ok":false,"error":"Contenido vacío o demasiado grande"}""".toByteArray())
                    return
                }
                val bodyBytes = ByteArray(contentLength)
                if (!readFully(bis, bodyBytes)) {
                    sendResponse(out, 400, "Bad Request", "application/json", """{"ok":false,"error":"Error leyendo datos"}""".toByteArray())
                    return
                }
                val result = runCatching {
                    val payload = UPLOAD_JSON.decodeFromString<TvUploadPayload>(
                        String(bodyBytes, Charsets.UTF_8)
                    )
                    val name = payload.name.trim()
                    if (payload.mode == "file") {
                        if (payload.content.isBlank()) error("Archivo M3U vacío")
                        onRawContentReceived(name.ifBlank { "Lista desde móvil" }, payload.content)
                    } else {
                        val url = payload.url.trim()
                        if (!url.startsWith("http://") && !url.startsWith("https://")) {
                            error("La URL debe empezar por http:// o https://")
                        }
                        onUrlReceived(name, url)
                    }
                }
                if (result.isSuccess) {
                    sendResponse(out, 200, "OK", "application/json", """{"ok":true}""".toByteArray())
                } else {
                    val msg = (result.exceptionOrNull()?.message ?: "Error").replace("\"", "'")
                    sendResponse(out, 400, "Bad Request", "application/json", """{"ok":false,"error":"$msg"}""".toByteArray())
                }
                return
            }

            sendResponse(out, 404, "Not Found", "text/plain", "Not Found".toByteArray())
        }
    }

    private fun readUntilHeadersEnd(bis: BufferedInputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var matched = 0
        while (out.size() < 32 * 1024) {
            val b = bis.read()
            if (b < 0) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) return out.toByteArray()
        }
        return null
    }

    private fun readFully(bis: BufferedInputStream, dest: ByteArray): Boolean {
        var pos = 0
        while (pos < dest.size) {
            val r = bis.read(dest, pos, dest.size - pos)
            if (r <= 0) return false
            pos += r
        }
        return true
    }

    private fun sendResponse(
        out: BufferedOutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray
    ) {
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    companion object {
        private val UPLOAD_JSON = Json { ignoreUnknownKeys = true }

        private val UPLOAD_HTML = """
<!doctype html>
<html lang="es">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>LumenIPTV · Enviar lista a la TV</title>
<style>
  * { box-sizing: border-box; font-family: system-ui, -apple-system, Segoe UI, sans-serif; }
  body { margin: 0; min-height: 100vh; background: #06080d; color: #f1f5f9; display: flex; align-items: center; justify-content: center; padding: 20px; }
  .card { width: 100%; max-width: 440px; background: #0f1420; border: 1px solid #243047; border-radius: 18px; padding: 24px; box-shadow: 0 20px 50px rgba(0,0,0,.55); }
  h1 { margin: 0 0 6px; font-size: 22px; }
  h1 span { color: #38bdf8; }
  p.sub { margin: 0 0 18px; font-size: 13px; color: #94a3b8; }
  label { display: block; font-size: 12px; color: #94a3b8; margin: 12px 0 6px; font-weight: 600; }
  input[type=text], input[type=url], input[type=file] { width: 100%; padding: 12px; border-radius: 10px; border: 1px solid #26334d; background: #0a0d15; color: #f1f5f9; font-size: 14px; }
  button { width: 100%; margin-top: 16px; padding: 13px; border: 0; border-radius: 12px; background: #38bdf8; color: #06080d; font-weight: 700; font-size: 15px; cursor: pointer; }
  .sep { text-align: center; margin: 18px 0 8px; color: #64748b; font-size: 12px; }
  #msg { margin-top: 14px; font-size: 13px; text-align: center; min-height: 20px; }
  .ok { color: #34d399; } .err { color: #fb7185; }
</style>
</head>
<body>
  <div class="card">
    <h1>Lumen<span>IPTV</span> TV</h1>
    <p class="sub">Envía una lista M3U/M3U8 directamente a tu televisor sin teclear con el mando.</p>
    <label>Nombre de la lista (opcional)</label>
    <input id="name" type="text" placeholder="Ej. TDT España / Deportes" />
    <label>Enlace URL (.m3u / .m3u8)</label>
    <input id="url" type="url" placeholder="https://ejemplo.com/lista.m3u8" />
    <button onclick="sendUrl()">Enviar URL a la TV</button>
    <div class="sep">— o sube un archivo local —</div>
    <input id="file" type="file" accept=".m3u,.m3u8,text/plain" />
    <button style="background:#1c2436;color:#38bdf8;border:1px solid #38bdf866" onclick="sendFile()">Subir archivo M3U a la TV</button>
    <div id="msg"></div>
  </div>
<script>
const msg = document.getElementById('msg');
async function sendUrl() {
  const url = document.getElementById('url').value.trim();
  const name = document.getElementById('name').value.trim();
  if (!url) { msg.className='err'; msg.textContent='Introduce una URL válida.'; return; }
  msg.className=''; msg.textContent='Enviando a la TV...';
  const r = await fetch('/api/upload', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({mode:'url', name, url}) });
  const j = await r.json();
  if (j.ok) { msg.className='ok'; msg.textContent='¡Lista enviada! Ya debería aparecer en tu TV.'; }
  else { msg.className='err'; msg.textContent=j.error || 'Error'; }
}
async function sendFile() {
  const f = document.getElementById('file').files[0];
  if (!f) { msg.className='err'; msg.textContent='Selecciona un archivo .m3u o .m3u8.'; return; }
  const name = document.getElementById('name').value.trim() || f.name;
  const content = await f.text();
  msg.className=''; msg.textContent='Subiendo archivo a la TV...';
  const r = await fetch('/api/upload', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({mode:'file', name, content}) });
  const j = await r.json();
  if (j.ok) { msg.className='ok'; msg.textContent='¡Archivo cargado en tu TV!'; }
  else { msg.className='err'; msg.textContent=j.error || 'Error'; }
}
</script>
</body>
</html>
        """.trimIndent()
    }
}
