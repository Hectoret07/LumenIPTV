package com.lumeniptv.app.data

object M3uParser {

    private data class PendingMeta(
        var name: String? = null,
        var group: String? = null,
        var logo: String? = null,
        var tvgId: String? = null,
        var tvgName: String? = null,
        var userAgent: String? = null,
        var referrer: String? = null
    )

    fun parse(content: String): List<Channel> {
        val cleaned = content.removePrefix("\uFEFF")
        val channels = mutableListOf<Channel>()
        var pending = PendingMeta()
        val seenIds = mutableMapOf<String, Int>()

        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#EXTM3U")) continue

            if (line.startsWith("#EXTINF:")) {
                val rest = line.removePrefix("#EXTINF:")
                val (attrsPart, titlePart) = splitHeaderAndTitle(rest)
                val attrs = parseAttributes(attrsPart)

                getAttr(attrs, "tvg-id", "channel-id")?.let { pending.tvgId = it }
                getAttr(attrs, "tvg-name")?.let { pending.tvgName = it }
                getAttr(attrs, "tvg-logo", "logo")?.let { pending.logo = it }
                getAttr(attrs, "group-title", "tvg-group", "group")?.let { pending.group = it }
                getAttr(attrs, "user-agent", "http-user-agent")?.let { pending.userAgent = it }
                getAttr(attrs, "http-referrer", "http-referer", "referrer")?.let { pending.referrer = it }

                val trimmedTitle = titlePart.trim()
                if (trimmedTitle.isNotEmpty()) {
                    pending.name = trimmedTitle
                } else if (pending.tvgName != null) {
                    pending.name = pending.tvgName
                }
                continue
            }

            if (line.startsWith("#EXTGRP:")) {
                val g = line.removePrefix("#EXTGRP:").trim()
                if (g.isNotEmpty()) pending.group = g
                continue
            }

            if (line.startsWith("#EXTVLCOPT:")) {
                val opt = line.removePrefix("#EXTVLCOPT:").trim()
                val eq = opt.indexOf('=')
                if (eq > 0) {
                    val key = opt.substring(0, eq).trim().lowercase()
                    val value = opt.substring(eq + 1).trim()
                    when (key) {
                        "http-user-agent" -> pending.userAgent = value
                        "http-referrer", "http-referer" -> pending.referrer = value
                    }
                }
                continue
            }

            if (line.startsWith("#KODIPROP:")) {
                val prop = line.removePrefix("#KODIPROP:").trim()
                val eq = prop.indexOf('=')
                if (eq > 0) {
                    val key = prop.substring(0, eq).trim()
                    val value = prop.substring(eq + 1).trim()
                    if (key.equals("inputstream.adaptive.stream_headers", ignoreCase = true)) {
                        for (pair in value.split('&')) {
                            val peq = pair.indexOf('=')
                            if (peq > 0) {
                                val hk = pair.substring(0, peq).trim().lowercase()
                                val hv = pair.substring(peq + 1).trim()
                                if (hk == "user-agent") pending.userAgent = hv
                                else if (hk == "referer" || hk == "referrer") pending.referrer = hv
                            }
                        }
                    }
                }
                continue
            }

            if (line.startsWith("#")) continue

            val name = pending.name
                ?: pending.tvgName
                ?: deriveNameFromUrl(line)
            val group = pending.group?.takeIf { it.isNotBlank() } ?: "Sin categoría"

            val baseId = "$line|$name"
            val count = (seenIds[baseId] ?: 0) + 1
            seenIds[baseId] = count
            val id = if (count == 1) baseId else "$baseId#$count"

            channels.add(
                Channel(
                    id = id,
                    name = name,
                    url = line,
                    group = group,
                    logo = pending.logo,
                    tvgId = pending.tvgId,
                    tvgName = pending.tvgName,
                    userAgent = pending.userAgent,
                    referrer = pending.referrer
                )
            )
            pending = PendingMeta()
        }

        return channels
    }

    private fun splitHeaderAndTitle(input: String): Pair<String, String> {
        var inDouble = false
        var inSingle = false
        for (i in input.indices) {
            when (input[i]) {
                '"' -> if (!inSingle) inDouble = !inDouble
                '\'' -> if (!inDouble) inSingle = !inSingle
                ',' -> if (!inDouble && !inSingle) {
                    return input.substring(0, i) to input.substring(i + 1)
                }
            }
        }
        return input to ""
    }

    private fun parseAttributes(header: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val n = header.length
        var i = 0
        while (i < n) {
            while (i < n && (header[i].isWhitespace() || header[i] == ',')) i++
            if (i >= n) break

            val keyStart = i
            while (i < n && header[i] != '=' && !header[i].isWhitespace()) i++
            if (i >= n || header[i] != '=') continue

            val key = header.substring(keyStart, i).lowercase()
            i++ // skip '='
            if (i >= n) break

            val value = if (header[i] == '"' || header[i] == '\'') {
                val quote = header[i++]
                val valStart = i
                while (i < n && header[i] != quote) i++
                val v = header.substring(valStart, i)
                if (i < n && header[i] == quote) i++
                v
            } else {
                val valStart = i
                while (i < n && !header[i].isWhitespace()) i++
                header.substring(valStart, i)
            }

            map[key] = value.trim()
        }
        return map
    }

    private fun getAttr(map: Map<String, String>, vararg keys: String): String? {
        for (k in keys) {
            val v = map[k]
            if (!v.isNullOrEmpty()) return v
        }
        return null
    }

    private fun deriveNameFromUrl(url: String): String {
        val lastSeg = url.substringBefore('?').substringAfterLast('/')
        if (lastSeg.isNotBlank()) {
            return lastSeg
                .removeSuffix(".m3u8")
                .removeSuffix(".ts")
                .replace('_', ' ')
                .replace('-', ' ')
        }
        return url.take(40)
    }

    fun demoSampleM3u(): String = """
        #EXTM3U
        #EXTINF:-1 tvg-id="bbb" tvg-name="Big Buck Bunny" group-title="Demos Abiertos (HLS)",Big Buck Bunny — 1080p HLS
        https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8
        #EXTINF:-1 tvg-id="sintel" tvg-name="Sintel" group-title="Demos Abiertos (HLS)",Sintel — Demo VOD HLS
        https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8
        #EXTINF:-1 tvg-id="tears" tvg-name="Tears of Steel" group-title="Demos Abiertos (HLS)",Tears of Steel — HD Demo
        https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8
        #EXTINF:-1 tvg-id="bipbop" tvg-name="Apple BipBop" group-title="Pruebas Audio y Subtítulos",BipBop — Múltiples Pistas Audio y Subtítulos
        https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
        #EXTINF:-1 tvg-id="dw-es" tvg-name="DW Español" tvg-logo="https://upload.wikimedia.org/wikipedia/commons/thumb/7/75/Deutsche_Welle_symbol_2012.svg/240px-Deutsche_Welle_symbol_2012.svg.png" group-title="Noticias Internacionales",DW Español (En Vivo)
        https://dwamdstream104.akamaized.net/hls/live/2015530/dwstream104/index.m3u8
        #EXTINF:-1 tvg-id="france24-es" tvg-name="France 24 Español" tvg-logo="https://upload.wikimedia.org/wikipedia/commons/thumb/8/8a/France24.png/240px-France24.png" group-title="Noticias Internacionales",France 24 Español (En Vivo)
        https://static.france24.com/live/F24_ES_HI_HLS/live_web.m3u8
        #EXTINF:-1 tvg-id="nasa-tv" tvg-name="NASA+ Live" group-title="Ciencia y Espacio",NASA+ (En Vivo)
        https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8
    """.trimIndent()
}
