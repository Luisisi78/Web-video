package com.streamrust.player

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Extracción genérica cuando yt-dlp no soporta la URL:
 * HTML -> media directo / iframes (prof. 3) / endpoints JSON tipo fetch("api/..."+id),
 * con Referer y cookies propagados en cada salto. El stream se verifica
 * (playlist HLS real) antes de entregarlo a Media3 con sus headers.
 */
object WebExtractor {
    const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    data class Result(
        val url: String,
        val headers: Map<String, String>,
        val title: String,
        val via: String
    )

    private data class Page(val url: String, val referer: String?, val depth: Int)
    private data class Fetched(
        val finalUrl: String,
        val body: String,
        val contentType: String
    )

    private val adHosts = listOf(
        "doubleclick", "googlesyndication", "histats", "czernik", "lauansaltire",
        "reliedhounder", "hitlytix", "popads", "propellerads", "adsterra",
        "exoclick", "juicyads", "trafficjunky", "amung.us"
    )

    private val mediaRegex = Regex(
        """(?:https?://|//|/)[^\s"'<>\\]+?\.(?:m3u8|mpd|mp4|webm|m4v|mov)(?:[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val iframeRegex = Regex(
        """<(?:iframe|embed)[^>]+(?:src|data-src)\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val fetchRegex = Regex(
        """(?:fetch|getJSON|axios\.get|\$\.get|\$\.ajax)\s*\(\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val base64Regex = Regex("""[A-Za-z0-9+/=_-]{48,}""")
    private val titleRegex = Regex(
        """<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE
    )

    fun extract(startUrl: String): Result {
        val cookies = mutableMapOf<String, MutableMap<String, String>>()
        val queue = ArrayDeque<Page>()
        val visited = mutableSetOf<String>()
        val errors = mutableListOf<String>()
        queue.add(Page(startUrl, null, 0))

        while (queue.isNotEmpty()) {
            val page = queue.removeFirst()
            if (!visited.add(page.url) || page.depth > 3) continue
            val fetched = try {
                fetch(page.url, page.referer, cookies)
            } catch (e: Exception) {
                errors += "${host(page.url)}: ${e.message}"
                continue
            }
            val html = fetched.body
            val title = titleRegex.find(html)?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotBlank() } ?: "Video"

            // La propia URL ya es un stream.
            if (html.trimStart().startsWith("#EXTM3U")) {
                return Result(
                    fetched.finalUrl, playHeaders(page.referer, cookies, fetched.finalUrl),
                    title, "stream directo"
                )
            }

            // 1) Media embebido (plano, escapado, concatenado o base64).
            for (candidate in mediaCandidates(html, fetched.finalUrl)) {
                val referer = verify(candidate, fetched.finalUrl, page.referer, cookies)
                if (referer != null) {
                    return Result(
                        candidate, playHeaders(referer, cookies, candidate),
                        title, "extraído de ${host(fetched.finalUrl)}"
                    )
                }
            }

            if (page.depth >= 3) continue

            // 2) Endpoints JSON que la página llama con fetch("api/..."+id):
            //    la respuesta trae la URL del reproductor embebido.
            for (apiUrl in apiEndpoints(html, fetched.finalUrl)) {
                if (apiUrl in visited) continue
                val json = try {
                    fetch(apiUrl, fetched.finalUrl, cookies, ajax = true).body
                } catch (e: Exception) {
                    errors += "${host(apiUrl)}: ${e.message}"
                    continue
                }
                for (next in urlsIn(json, fetched.finalUrl)) {
                    if (!isAd(next)) {
                        queue.add(Page(next, fetched.finalUrl, page.depth + 1))
                    }
                }
            }

            // 3) Iframes/embeds, con el Referer correcto de esta página.
            for (match in iframeRegex.findAll(html)) {
                val next = resolve(match.groupValues[1], fetched.finalUrl) ?: continue
                if (!isAd(next) && next !in visited) {
                    queue.add(Page(next, fetched.finalUrl, page.depth + 1))
                }
            }
        }
        throw IllegalStateException(
            "Sin fuente tras seguir iframes/APIs" +
                if (errors.isEmpty()) "." else ": " + errors.distinct().take(3).joinToString("; ")
        )
    }

    private fun mediaCandidates(html: String, base: String): List<String> {
        val variants = mutableListOf(html)
        // Desescapar \u0026, \/, &amp; y unir concatenaciones "a" + "b".
        variants += html
            .replace("\\u0026", "&").replace("\\/", "/")
            .replace("&amp;", "&").replace("\\\"", "\"")
            .replace(Regex("""["']\s*\+\s*["']"""), "")
        // Bloques base64 (atob("...") y similares).
        for (match in base64Regex.findAll(html).take(60)) {
            val raw = match.value
            val decoded = runCatching {
                String(
                    Base64.getDecoder().decode(
                        raw.replace('-', '+').replace('_', '/')
                            .padEnd((raw.length + 3) / 4 * 4, '=')
                    )
                )
            }.getOrNull() ?: continue
            if (decoded.contains("http") || decoded.contains(".m3u8")) {
                variants += decoded.replace("\\u0026", "&").replace("\\/", "/")
            }
        }
        val found = LinkedHashSet<String>()
        for (variant in variants) {
            for (match in mediaRegex.findAll(variant)) {
                val cleaned = match.value.trimEnd(')', ']', '}', ';', ',', '.')
                val absolute = resolve(cleaned, base) ?: continue
                if (!isAd(absolute)) found += absolute
            }
        }
        // HLS/DASH primero: es lo que estos reproductores sirven en vivo.
        return found.sortedWith(
            compareBy<String> {
                val lower = it.lowercase()
                when {
                    ".m3u8" in lower -> 0
                    ".mpd" in lower -> 1
                    else -> 2
                }
            }.thenByDescending { it.length } // firmada (con sig) antes que truncada
        )
    }

    private fun apiEndpoints(html: String, base: String): List<String> {
        val ids = mutableListOf<String>()
        Regex("""[?&]id=(\d+)""").find(base)?.let { ids += it.groupValues[1] }
        Regex("""currentLoadedChannelId\s*=\s*(\d+)""").find(html)
            ?.let { ids += it.groupValues[1] }
        Regex("""loadPlayerChannel\((\d+)\)""").find(html)
            ?.let { ids += it.groupValues[1] }
        val endpoints = LinkedHashSet<String>()
        for (match in fetchRegex.findAll(html)) {
            val path = match.groupValues[1]
            if (path.contains(".js") || path.contains(".css")) continue
            val needsId = path.endsWith("=") || path.endsWith("id=") ||
                (path.contains("?") && !path.substringAfter('?').contains('='))
            if (needsId && ids.isNotEmpty()) {
                for (id in ids.distinct()) {
                    resolve(path + id, base)?.let { endpoints += it }
                }
            } else if (!needsId) {
                resolve(path, base)?.let { endpoints += it }
            }
        }
        return endpoints.filter { !isAd(it) }.take(6)
    }

    private fun urlsIn(text: String, base: String): List<String> {
        val unescaped = text.replace("\\/", "/").replace("\\u0026", "&")
        val found = LinkedHashSet<String>()
        for (match in Regex("""https?://[^\s"'<>\\]+""").findAll(unescaped)) {
            val cleaned = match.value.trimEnd(')', ']', '}', ';', ',')
            resolve(cleaned, base)?.let { found += it }
        }
        return found.toList()
    }

    /** Devuelve el Referer que el stream acepta, o null si no verifica. */
    private fun verify(
        candidate: String,
        pageUrl: String,
        parentReferer: String?,
        cookies: MutableMap<String, MutableMap<String, String>>
    ): String? {
        val referers = listOfNotNull(pageUrl, parentReferer, origin(pageUrl)).distinct()
        for (referer in referers) {
            val ok = runCatching {
                val fetched = fetch(candidate, referer, cookies, maxBytes = 65536)
                val lower = candidate.lowercase()
                when {
                    ".m3u8" in lower -> fetched.body.trimStart().startsWith("#EXTM3U")
                    ".mpd" in lower -> fetched.body.contains("<MPD")
                    else -> fetched.contentType.startsWith("video/")
                }
            }.getOrDefault(false)
            if (ok) return referer
        }
        return null
    }

    private fun playHeaders(
        referer: String?,
        cookies: MutableMap<String, MutableMap<String, String>>,
        streamUrl: String
    ): Map<String, String> {
        val headers = mutableMapOf("User-Agent" to UA)
        if (!referer.isNullOrBlank()) headers["Referer"] = referer
        cookieHeader(cookies, host(streamUrl))?.let { headers["Cookie"] = it }
        return headers
    }

    private fun fetch(
        url: String,
        referer: String?,
        cookies: MutableMap<String, MutableMap<String, String>>,
        ajax: Boolean = false,
        maxBytes: Int = 3_000_000
    ): Fetched {
        var current = url
        var currentReferer = referer
        repeat(8) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty(
                "Accept",
                "text/html,application/xhtml+xml,application/json,*/*;q=0.8"
            )
            conn.setRequestProperty("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
            if (!currentReferer.isNullOrBlank()) {
                conn.setRequestProperty("Referer", currentReferer)
            }
            if (ajax) conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            cookieHeader(cookies, host(current))?.let {
                conn.setRequestProperty("Cookie", it)
            }
            val code = conn.responseCode
            storeCookies(cookies, host(current), conn.headerFields["Set-Cookie"])
            if (code in 301..308) {
                val location = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("HTTP $code sin Location")
                currentReferer = current
                current = resolve(location, current)
                    ?: throw IllegalStateException("Redirect inválido")
                conn.disconnect()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            val type = conn.contentType ?: ""
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (out.size() < maxBytes) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            conn.disconnect()
            return Fetched(current, String(bytes, Charsets.UTF_8), type)
        }
        throw IllegalStateException("Demasiados redirects")
    }

    private fun storeCookies(
        cookies: MutableMap<String, MutableMap<String, String>>,
        host: String,
        setCookie: List<String>?
    ) {
        if (setCookie.isNullOrEmpty()) return
        val jar = cookies.getOrPut(host) { mutableMapOf() }
        for (header in setCookie) {
            val pair = header.substringBefore(';').trim()
            val name = pair.substringBefore('=', "").trim()
            val value = pair.substringAfter('=', "").trim()
            if (name.isNotEmpty()) jar[name] = value
        }
    }

    private fun cookieHeader(
        cookies: Map<String, Map<String, String>>,
        host: String
    ): String? {
        val jar = cookies[host] ?: cookies.entries
            .firstOrNull { host.endsWith(it.key) || it.key.endsWith(host) }?.value
            ?: return null
        if (jar.isEmpty()) return null
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun resolve(candidate: String, base: String): String? {
        val cleaned = candidate.trim().replace("&amp;", "&")
        if (cleaned.isBlank() || cleaned.startsWith("data:") ||
            cleaned.startsWith("javascript:")
        ) return null
        return runCatching {
            val resolved = URL(URL(base), cleaned)
            if (resolved.protocol == "http" || resolved.protocol == "https") {
                resolved.toString()
            } else null
        }.getOrNull()
    }

    private fun host(url: String): String =
        runCatching { URL(url).host }.getOrDefault(url)

    private fun origin(url: String): String? = runCatching {
        val parsed = URL(url)
        "${parsed.protocol}://${parsed.host}/"
    }.getOrNull()

    private fun isAd(url: String): Boolean {
        val host = host(url).lowercase()
        return adHosts.any { it in host }
    }
}
