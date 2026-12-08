package com.miasistente.app.comandos

import android.util.Log
import com.miasistente.app.data.ProveedorIA
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cliente HTTP multi-proveedor (Google Gemini API directa, OpenAI, Groq, Ollama/Local)
 * que opera con las claves cifradas en [com.miasistente.app.data.SecureStorage].
 *
 * Con Gemini directo y el modelo "auto", la intención se clasifica con `gemini-decision-1`
 * (`POST /v1beta/decisions`, 0 tokens de salida) y después se llama a `:generateContent` con la cadena
 * de modelos de esa ruta. `google_search` solo se envía a gemini-2.5-flash-lite.
 */
class ClienteProveedoresIA {

    suspend fun consultar(
        proveedor: ProveedorIA,
        endpoint: String,
        modelo: String,
        apiKey: String,
        pregunta: String,
        instruccionesExtra: String = "",
        permitirBusquedaWeb: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            Result.success(
                when (proveedor) {
                    ProveedorIA.GEMINI_DIRECTO -> consultarGeminiDirecto(
                        baseUrl = normalizarBaseGemini(endpoint),
                        modelo = modelo.ifBlank { proveedor.modeloDefecto },
                        apiKey = apiKey,
                        pregunta = pregunta,
                        instruccionesExtra = instruccionesExtra,
                        permitirBusquedaWeb = permitirBusquedaWeb
                    )
                    ProveedorIA.OPENAI_COMPATIBLE, ProveedorIA.OLLAMA_LOCAL -> consultarOpenAICompatible(
                        endpoint = normalizarEndpointOpenAI(endpoint.ifBlank { proveedor.endpointDefecto }),
                        modelo = modelo.ifBlank { proveedor.modeloDefecto },
                        apiKey = apiKey,
                        requiereKey = proveedor.requiereApiKey,
                        pregunta = pregunta,
                        instruccionesExtra = instruccionesExtra
                    )
                    else -> error("Proveedor no compatible con consulta externa directa.")
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Fallo con el proveedor ${proveedor.id}: ${e.javaClass.simpleName}: ${e.message?.take(240)}")
            Result.failure(e)
        }
    }

    suspend fun probarConexion(
        proveedor: ProveedorIA,
        endpoint: String,
        modelo: String,
        apiKey: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val inicio = System.currentTimeMillis()
        consultar(
            proveedor = proveedor,
            endpoint = endpoint,
            modelo = modelo,
            apiKey = apiKey,
            pregunta = "Responde únicamente con: OK",
            instruccionesExtra = "",
            permitirBusquedaWeb = false
        ).map {
            val ms = System.currentTimeMillis() - inicio
            "Conexión verificada (${ms} ms)"
        }
    }

    // --- Gemini directo ---------------------------------------------------------------------

    private fun consultarGeminiDirecto(
        baseUrl: String,
        modelo: String,
        apiKey: String,
        pregunta: String,
        instruccionesExtra: String,
        permitirBusquedaWeb: Boolean
    ): String {
        if (apiKey.isBlank()) {
            throw HttpException(401, "Falta configurar tu API Key de Google Gemini.", modelo)
        }

        val limiteMs = System.currentTimeMillis() + PRESUPUESTO_TOTAL_MS
        val candidatos = elegirCandidatos(baseUrl, modelo, apiKey, pregunta, permitirBusquedaWeb)

        var ultimoError: Throwable? = null
        var intentos = 0

        for (candidato in candidatos) {
            val restanteMs = limiteMs - System.currentTimeMillis()
            if (restanteMs < MIN_INTENTO_MS || intentos >= MAX_INTENTOS_NUBE) break
            intentos++

            try {
                return llamarGeminiDirecto(
                    baseUrl = baseUrl,
                    modelo = candidato.modelo,
                    apiKey = apiKey,
                    pregunta = pregunta,
                    instruccionesExtra = instruccionesExtra,
                    // REGLA CRÍTICA: google_search solo con gemini-2.5-flash-lite.
                    conBusqueda = candidato.conBusqueda && IrisModelSelector.admiteBusquedaWeb(candidato.modelo),
                    restanteMs = restanteMs
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                ultimoError = e
                Log.w(TAG, "Gemini ${candidato.modelo}: HTTP ${e.codigo}; probando el siguiente modelo.")
                // Con la clave rechazada no sirve probar otros modelos.
                if (e.codigo == 401 || e.codigo == 403) throw e
            } catch (e: IOException) {
                ultimoError = e
                Log.w(TAG, "Gemini ${candidato.modelo}: ${e.javaClass.simpleName}; probando el siguiente modelo.")
            }
        }

        throw ultimoError ?: IOException("No hay un modelo disponible.")
    }

    /** Modelo "auto": decide `gemini-decision-1`; si falla, heurística local. Modelo concreto: ese y su cadena. */
    private fun elegirCandidatos(
        baseUrl: String,
        modelo: String,
        apiKey: String,
        pregunta: String,
        permitirBusquedaWeb: Boolean
    ): List<CandidatoNube> {
        if (!IrisModelSelector.esModeloAutomatico(modelo) && IrisModelSelector.esModeloPermitido(modelo)) {
            return IrisModelSelector.candidatosParaModelo(modelo, permitirBusquedaWeb)
        }
        val ruta = clasificarConDecision(baseUrl, apiKey, pregunta)
            ?: IrisModelSelector.clasificarLocal(pregunta)
        Log.i(TAG, "Ruta elegida: $ruta")
        return IrisModelSelector.candidatosNube(ruta, permitirBusquedaWeb)
    }

    /** `POST /v1beta/decisions` con `gemini-decision-1`. Devuelve null si falla o tarda demasiado. */
    private fun clasificarConDecision(baseUrl: String, apiKey: String, pregunta: String): RutaNube? {
        return try {
            val criterios = JSONObject().also { c ->
                IrisModelSelector.CRITERIOS_DECISION.forEach { (clave, descripcion) -> c.put(clave, descripcion) }
            }
            val cuerpo = JSONObject().apply {
                put("model", IrisModelSelector.MODELO_DECISION)
                put("input", pregunta.take(MAX_CHARS_DECISION))
                put(
                    "questions",
                    JSONObject().put(
                        "ruta",
                        JSONObject().apply {
                            put("type", "choice")
                            put("instructions", IrisModelSelector.INSTRUCCION_DECISION)
                            put("criteria", criterios)
                        }
                    )
                )
            }

            val conexion = (URL(urlDecisions(baseUrl)).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_DECISION_CONEXION_MS
                readTimeout = TIMEOUT_DECISION_LECTURA_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-goog-api-key", apiKey.trim())
            }

            try {
                conexion.outputStream.use { it.write(cuerpo.toString().toByteArray(Charsets.UTF_8)) }
                val codigo = conexion.responseCode
                if (codigo !in 200..299) {
                    Log.w(TAG, "Decision 1 respondió HTTP $codigo; se usa la clasificación local.")
                    return null
                }
                val respuesta = conexion.inputStream.bufferedReader().use { it.readText() }
                interpretarDecision(respuesta)
            } finally {
                conexion.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Decision 1 no disponible (${e.javaClass.simpleName}); se usa la clasificación local.")
            null
        }
    }

    private fun llamarGeminiDirecto(
        baseUrl: String,
        modelo: String,
        apiKey: String,
        pregunta: String,
        instruccionesExtra: String,
        conBusqueda: Boolean,
        restanteMs: Long
    ): String {
        val instruccion = construirSystemPrompt(instruccionesExtra)
        val esGemma = modelo.startsWith("gemma-")

        // Gemma no admite `systemInstruction` de forma fiable: se antepone al mensaje del usuario.
        val textoUsuario = if (esGemma) "Instrucciones para el asistente:\n$instruccion\n\n$pregunta" else pregunta

        val cuerpo = JSONObject().apply {
            if (!esGemma) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruccion)))
                )
            }
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", textoUsuario)))
                )
            )
            // Única herramienta permitida y solo para gemini-2.5-flash-lite (en Gemini 3 y 4 su cuota es 0 / 0
            // y provoca HTTP 400). No se envían functionDeclarations: esta ruta nunca ejecuta llamadas a
            // funciones y combinarlas con google_search también produce HTTP 400.
            if (conBusqueda && IrisModelSelector.admiteBusquedaWeb(modelo)) {
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }
        }

        val url = "$baseUrl/$modelo:generateContent"
        val conexion = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = minOf(TIMEOUT_CONEXION_MS.toLong(), restanteMs).toInt()
            readTimeout = minOf(TIMEOUT_LECTURA_MS.toLong(), restanteMs).toInt()
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("x-goog-api-key", apiKey.trim())
        }

        try {
            conexion.outputStream.use {
                it.write(cuerpo.toString().toByteArray(Charsets.UTF_8))
            }
            val codigo = conexion.responseCode
            if (codigo !in 200..299) {
                val detalle = (conexion.errorStream ?: conexion.inputStreamOrNull())
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw HttpException(codigo, extraerError(detalle) ?: "Error HTTP $codigo", modelo)
            }
            val respuesta = conexion.inputStream.bufferedReader().use { it.readText() }
            return extraerTextoGemini(respuesta)
        } finally {
            conexion.disconnect()
        }
    }

    // --- OpenAI compatible / Ollama ---------------------------------------------------------

    private fun consultarOpenAICompatible(
        endpoint: String,
        modelo: String,
        apiKey: String,
        requiereKey: Boolean,
        pregunta: String,
        instruccionesExtra: String
    ): String {
        if (requiereKey && apiKey.isBlank()) {
            throw HttpException(401, "Falta configurar la API Key del proveedor.", modelo)
        }
        val mensajes = JSONArray().apply {
            put(
                JSONObject()
                    .put("role", "system")
                    .put("content", construirSystemPrompt(instruccionesExtra))
            )
            put(
                JSONObject()
                    .put("role", "user")
                    .put("content", pregunta)
            )
        }
        val cuerpo = JSONObject().apply {
            put("model", modelo)
            put("messages", mensajes)
            put("temperature", 0.5)
        }

        val conexion = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_CONEXION_MS
            // Un servidor local (Ollama) puede tardar más que la nube, pero sin pasar de los 30 s globales.
            readTimeout = TIMEOUT_LECTURA_COMPATIBLE_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            }
        }

        try {
            conexion.outputStream.use {
                it.write(cuerpo.toString().toByteArray(Charsets.UTF_8))
            }
            val codigo = conexion.responseCode
            if (codigo !in 200..299) {
                val detalle = (conexion.errorStream ?: conexion.inputStreamOrNull())
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw HttpException(codigo, extraerError(detalle) ?: "Error HTTP $codigo", modelo)
            }
            val respuesta = conexion.inputStream.bufferedReader().use { it.readText() }
            return extraerTextoOpenAI(respuesta)
        } finally {
            conexion.disconnect()
        }
    }

    private fun construirSystemPrompt(instruccionesExtra: String): String {
        val formato = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale.forLanguageTag("es"))
        val base = "Eres Iris, el asistente personal del usuario en su teléfono. " +
            "Responde siempre en español, con claridad y naturalidad. " +
            "Habla en primera persona como Iris. " +
            "Fecha y hora actuales del usuario: ${formato.format(Date())}."
        val extra = instruccionesExtra.trim()
        return if (extra.isEmpty()) base
        else "$base\n\nInstrucciones personalizadas del usuario (síguelas en tus respuestas):\n$extra"
    }

    private fun HttpURLConnection.inputStreamOrNull() =
        try {
            inputStream
        } catch (_: IOException) {
            null
        }

    companion object {
        private const val TAG = "IrisClienteIA"

        // Timeouts por intento; el presupuesto total queda por debajo de los 30 s de MainActivity.
        private const val TIMEOUT_CONEXION_MS = 5_000
        private const val TIMEOUT_LECTURA_MS = 10_000
        private const val TIMEOUT_LECTURA_COMPATIBLE_MS = 25_000
        private const val TIMEOUT_DECISION_CONEXION_MS = 2_000
        private const val TIMEOUT_DECISION_LECTURA_MS = 2_500
        private const val PRESUPUESTO_TOTAL_MS = 24_000L
        private const val MIN_INTENTO_MS = 2_000L
        private const val MAX_INTENTOS_NUBE = 3 // 1 intento + 2 reintentos rápidos con el siguiente modelo
        private const val MAX_CHARS_DECISION = 4_000

        fun normalizarBaseGemini(raw: String): String {
            val limpia = raw.trim().trimEnd('/')
            return if (limpia.isBlank()) "https://generativelanguage.googleapis.com/v1beta/models"
            else limpia
        }

        /** `https://…/v1beta/models` -> `https://…/v1beta/decisions`. */
        fun urlDecisions(baseModelos: String): String {
            val raiz = baseModelos.trim().trimEnd('/').removeSuffix("/models")
            return "$raiz/decisions"
        }

        /**
         * Lee la respuesta de la API Decisions: `answers.ruta.choice` y `confidence`. Con confianza
         * baja se evitan los modelos de cuota escasa y se usa la conversación general.
         */
        fun interpretarDecision(json: String): RutaNube? {
            val respuesta = JSONObject(json).optJSONObject("answers")?.optJSONObject("ruta") ?: return null
            val ruta = RutaNube.desdeEtiqueta(respuesta.optString("choice")) ?: return null
            val confianza = respuesta.optDouble("confidence", Double.NaN)
            if (!confianza.isNaN() && confianza < IrisModelSelector.UMBRAL_CONFIANZA_RUTA) {
                return RutaNube.CONVERSACION_GENERAL
            }
            return ruta
        }

        fun normalizarEndpointOpenAI(raw: String): String {
            val limpia = raw.trim().trimEnd('/')
            if (limpia.isBlank()) return "https://api.openai.com/v1/chat/completions"
            return if (limpia.endsWith("/chat/completions")) limpia
            else if (limpia.endsWith("/v1")) "$limpia/chat/completions"
            else limpia
        }

        /** Concatena solo el texto final de `candidates[0].content.parts`, ignorando los `thought`. */
        fun extraerTextoGemini(json: String): String {
            val partes = JSONObject(json)
                .optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")

            val texto = buildString {
                if (partes != null) {
                    for (i in 0 until partes.length()) {
                        val parte = partes.optJSONObject(i) ?: continue
                        if (parte.optBoolean("thought", false)) continue
                        append(parte.optString("text").orEmpty())
                    }
                }
            }.trim()

            if (texto.isEmpty()) throw IOException("El proveedor no devolvió texto utilizable.")
            return texto
        }

        fun extraerTextoOpenAI(json: String): String {
            val texto = JSONObject(json)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
                .trim()

            if (texto.isEmpty()) throw IOException("El proveedor no devolvió texto utilizable.")
            return texto
        }

        private fun extraerError(json: String): String? = try {
            JSONObject(json).optJSONObject("error")
                ?.optString("message")
                ?.takeIf { it.isNotBlank() && it != "null" }
        } catch (_: Exception) {
            json.trim().takeIf { it.isNotBlank() }?.take(300)
        }
    }
}
