package com.miasistente.app.comandos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ResultadoWebItem(
    val titulo: String,
    val resumen: String,
    val urlSegura: String,
    val dominio: String
)

data class ResultadoBusquedaWeb(
    val consulta: String,
    val items: List<ResultadoWebItem>
) {
    fun comoContextoParaIa(): String {
        if (items.isEmpty()) return "Sin resultados web encontrados para «$consulta»."
        return items.mapIndexed { idx, item ->
            "${idx + 1}. ${item.titulo} (${item.dominio})\n   Resumen: ${item.resumen}\n   Enlace seguro: ${item.urlSegura}"
        }.joinToString("\n\n")
    }

    fun comoRespuestaFormateada(): String {
        if (items.isEmpty()) {
            return "No encontré resultados verificados en internet para «$consulta»."
        }
        val sb = StringBuilder("Esto encontré en la web sobre «$consulta»:\n\n")
        items.forEach { item ->
            sb.append("• **${item.titulo}** (${item.dominio})\n")
            if (item.resumen.isNotBlank()) {
                sb.append("  ${item.resumen}\n")
            }
            sb.append("  Enlace seguro: ${item.urlSegura}\n\n")
        }
        return sb.toString().trim()
    }
}

class BuscadorWebLocal {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun buscar(consultaRaw: String, maxResultados: Int = 4): ResultadoBusquedaWeb =
        withContext(Dispatchers.IO) {
            val consulta = consultaRaw.trim().take(180)
            if (consulta.isEmpty()) return@withContext ResultadoBusquedaWeb(consultaRaw, emptyList())

            val acumulados = LinkedHashMap<String, ResultadoWebItem>()

            // 1. Búsqueda web general (DuckDuckGo HTML Lite)
            runCatching { buscarDuckDuckGoHtml(consulta, maxResultados) }
                .getOrDefault(emptyList())
                .forEach { acumulados.putIfAbsent(it.urlSegura, it) }

            // 2. Respaldo / enriquecimiento enciclopédico (Wikipedia ES API)
            if (acumulados.size < maxResultados) {
                runCatching { buscarWikipediaEs(consulta, maxResultados - acumulados.size) }
                    .getOrDefault(emptyList())
                    .forEach { acumulados.putIfAbsent(it.urlSegura, it) }
            }

            ResultadoBusquedaWeb(
                consulta = consulta,
                items = acumulados.values.take(maxResultados)
            )
        }

    private fun buscarDuckDuckGoHtml(consulta: String, limite: Int): List<ResultadoWebItem> {
        val encoded = URLEncoder.encode(consulta, "UTF-8")
        val req = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded&kl=es-es")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) IrisAssistant/1.0")
            .header("Accept-Language", "es-ES,es;q=0.9")
            .build()

        val html = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return emptyList()

        val resultados = mutableListOf<ResultadoWebItem>()
        val bloqueRegex = Regex(
            """<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>(.*?)</a>.*?(?:<a[^>]+class="result__snippet"[^>]*>(.*?)</a>|<div[^>]+class="result__snippet"[^>]*>(.*?)</div>)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )

        for (match in bloqueRegex.findAll(html)) {
            val hrefCrudo = match.groupValues[1]
            val titulo = limpiarHtml(match.groupValues[2])
            val snippet = limpiarHtml(match.groupValues[3].ifBlank { match.groupValues[4] })
            val urlLimpia = sanitizarYValidarUrlSegura(extraerDestinoDuckDuckGo(hrefCrudo)) ?: continue
            if (titulo.isBlank()) continue

            val dominio = extraerDominio(urlLimpia) ?: continue
            resultados.add(
                ResultadoWebItem(
                    titulo = titulo.take(110),
                    resumen = snippet.take(240),
                    urlSegura = urlLimpia,
                    dominio = dominio
                )
            )
            if (resultados.size >= limite) break
        }
        return resultados
    }

    private fun buscarWikipediaEs(consulta: String, limite: Int): List<ResultadoWebItem> {
        val encoded = URLEncoder.encode(consulta, "UTF-8")
        val url = "https://es.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&utf8=1&format=json&srlimit=$limite"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "IrisAssistant/1.0 (Android)")
            .build()

        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        if (body.isBlank()) return emptyList()

        val items = JSONObject(body).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        val salida = mutableListOf<ResultadoWebItem>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val titulo = obj.optString("title").trim()
            if (titulo.isEmpty()) continue
            val snippet = limpiarHtml(obj.optString("snippet"))
            val slug = URLEncoder.encode(titulo.replace(' ', '_'), "UTF-8")
            val enlace = sanitizarYValidarUrlSegura("https://es.wikipedia.org/wiki/$slug") ?: continue
            salida.add(
                ResultadoWebItem(
                    titulo = "$titulo — Wikipedia",
                    resumen = snippet.take(240),
                    urlSegura = enlace,
                    dominio = "es.wikipedia.org"
                )
            )
        }
        return salida
    }

    companion object {
        private val DOMINIOS_BLOQUEADOS = setOf(
            "bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "buff.ly",
            "adf.ly", "shorte.st", "doubleclick.net", "googleadservices.com"
        )

        fun extraerDestinoDuckDuckGo(href: String): String {
            val limpio = href.replace("&amp;", "&").trim()
            val idx = limpio.indexOf("uddg=")
            if (idx >= 0) {
                val sub = limpio.substring(idx + 5).substringBefore('&')
                return runCatching { URLDecoder.decode(sub, "UTF-8") }.getOrDefault(limpio)
            }
            return if (limpio.startsWith("//")) "https:$limpio" else limpio
        }

        /** Garantiza protocolo HTTPS, sin credenciales embebidas ni acortadores inseguros. */
        fun sanitizarYValidarUrlSegura(rawUrl: String): String? {
            val candidata = rawUrl.trim()
                .let { if (it.startsWith("http://", ignoreCase = true)) "https://" + it.substring(7) else it }
            if (!candidata.startsWith("https://", ignoreCase = true)) return null

            return try {
                val uri = URI(candidata)
                val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
                if (!uri.userInfo.isNullOrBlank()) return null
                if (host.isBlank() || !host.contains('.')) return null
                if (DOMINIOS_BLOQUEADOS.any { host == it || host.endsWith(".$it") }) return null
                uri.toASCIIString()
            } catch (_: Exception) {
                null
            }
        }

        private fun extraerDominio(httpsUrl: String): String? =
            runCatching { URI(httpsUrl).host?.removePrefix("www.") }.getOrNull()

        private fun limpiarHtml(raw: String): String =
            raw.replace(Regex("<[^>]+>"), " ")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}
