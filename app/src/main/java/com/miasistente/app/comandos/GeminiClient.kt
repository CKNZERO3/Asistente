package com.miasistente.app.comandos

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.util.LruCache
import com.miasistente.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class HttpException(
    val codigo: Int,
    mensaje: String,
    val modelo: String,
    val retryAfterSegundos: Long? = null
) : IOException(mensaje) {
    constructor(codigo: Int, mensaje: String) :
        this(codigo, mensaje, IrisModelSelector.MODELO_GENERAL, null)
}

object Conectividad {
    fun hayInternet(context: Context): Boolean {
        val gestor = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return false
        val red = gestor.activeNetwork ?: return false
        val capacidades = gestor.getNetworkCapabilities(red) ?: return false
        return capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

class GeminiClient(
    private val modelo: String = IrisModelSelector.MODELO_GENERAL
) {

    private data class EntradaCache(val texto: String, val expiraEnMs: Long)

    companion object {
        const val MODELO_POR_DEFECTO = IrisModelSelector.MODELO_GENERAL
        private const val BASE = "https://asistente.cristian-nava-ruido.workers.dev/v1beta/models"
        private const val TAG = "IrisGeminiClient"
        private val cuota = CuotaModelos()

        private const val TIMEOUT_CONEXION_MS = 8_000
        private const val TIMEOUT_LECTURA_FLASH_MS = 14_000
        private const val TIMEOUT_LECTURA_COMPLEJA_MS = 30_000

        // Optimización TPM/RPM: historial compacto y espaciado entre ráfagas
        private const val MAX_MENSAJES_HISTORIAL = 4
        private const val MAX_CHARS_TURNO_HISTORIAL = 600
        private const val ESPACIADO_MINIMO_MS = 1_200L
        private const val TTL_CACHE_MS = 10 * 60_000L

        private val ritmoMutex = Mutex()
        @Volatile private var ultimaPeticionMs = 0L

        private val cacheRespuestas = LruCache<String, EntradaCache>(40)
        private val enVuelo = ConcurrentHashMap<String, CompletableDeferred<Result<String>>>()

        private const val INSTRUCCION =
            "Eres Iris, el asistente personal del usuario en su teléfono. " +
            "Responde siempre en español, con claridad y naturalidad. " +
            "Habla en primera persona como Iris. No menciones motores, modelos, " +
            "proveedores ni servicios internos. Adapta la extensión a la complejidad " +
            "de la solicitud; sé concisa en preguntas directas."
    }

    private val historialLock = Any()
    private val historial = ArrayDeque<Pair<String, String>>(MAX_MENSAJES_HISTORIAL)

    fun limpiarHistorial() {
        synchronized(historialLock) {
            historial.clear()
        }
    }

    private fun snapshotHistorial(): List<Pair<String, String>> =
        synchronized(historialLock) { historial.toList() }

    private fun registrarTurno(preguntaUsuario: String, respuestaModelo: String) {
        synchronized(historialLock) {
            historial.addLast("user" to preguntaUsuario.take(MAX_CHARS_TURNO_HISTORIAL))
            historial.addLast("model" to respuestaModelo.take(MAX_CHARS_TURNO_HISTORIAL))
            while (historial.size > MAX_MENSAJES_HISTORIAL) {
                historial.removeFirst()
            }
            while (historial.isNotEmpty() && historial.first().first != "user") {
                historial.removeFirst()
            }
        }
    }

    suspend fun preguntar(
        pregunta: String,
        modeloSolicitado: String = modelo,
        instruccionesExtra: String = "",
        permitirBusquedaWeb: Boolean = false,
        esCompleja: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        val contextoPrevio = snapshotHistorial()
        val claveNorm = "${normalizar(pregunta)}|web=$permitirBusquedaWeb|hist=${contextoPrevio.size}|extra=${instruccionesExtra.hashCode()}"

        // 1. Caché local (0 peticiones API para consultas repetidas sin búsqueda en vivo)
        if (!permitirBusquedaWeb && contextoPrevio.isEmpty()) {
            cacheRespuestas.get(claveNorm)?.let { cached ->
                if (System.currentTimeMillis() < cached.expiraEnMs) {
                    registrarTurno(pregunta, cached.texto)
                    return@withContext Result.success(cached.texto)
                } else {
                    cacheRespuestas.remove(claveNorm)
                }
            }
        }

        // 2. Deduplicación en vuelo (evita gastar 2 llamadas si el usuario pulsa dos veces)
        val nuevoDiferido = CompletableDeferred<Result<String>>()
        val existente = enVuelo.putIfAbsent(claveNorm, nuevoDiferido)
        if (existente != null) {
            return@withContext existente.await()
        }

        val resultado = try {
            ejecutarConsultaProtegida(
                pregunta = pregunta,
                contextoPrevio = contextoPrevio,
                modeloSolicitado = modeloSolicitado,
                instruccionesExtra = instruccionesExtra,
                permitirBusquedaWeb = permitirBusquedaWeb,
                esCompleja = esCompleja
            ).also { res ->
                res.onSuccess { texto ->
                    if (!permitirBusquedaWeb && contextoPrevio.isEmpty()) {
                        cacheRespuestas.put(claveNorm, EntradaCache(texto, System.currentTimeMillis() + TTL_CACHE_MS))
                    }
                }
            }
        } finally {
            enVuelo.remove(claveNorm, nuevoDiferido)
        }

        nuevoDiferido.complete(resultado)
        resultado
    }

    private suspend fun ejecutarConsultaProtegida(
        pregunta: String,
        contextoPrevio: List<Pair<String, String>>,
        modeloSolicitado: String,
        instruccionesExtra: String,
        permitirBusquedaWeb: Boolean,
        esCompleja: Boolean
    ): Result<String> {
        val modeloInicial = modeloSolicitado
            .takeIf(IrisModelSelector::esModeloPermitido)
            ?: if (esCompleja) IrisModelSelector.MODELO_AVANZADO else MODELO_POR_DEFECTO

        // Máximo 2 modelos por petición para no multiplicar llamadas en caso de 429
        val todos = candidatosFallback(modeloInicial).take(2)
        val candidatos = todos.filter(cuota::disponible)
        if (candidatos.isEmpty()) {
            val espera = todos.minOf(cuota::segundosRestantes)
            return Result.failure(
                HttpException(429, "Cuota agotada temporalmente; reintenta en $espera s.", todos.first(), espera)
            )
        }

        var ultimoError: Throwable? = null

        for (indice in candidatos.indices) {
            val modeloActual = candidatos[indice]
            try {
                respetarEspaciadoMinimo()
                val texto = llamarConCompatibilidad(
                    pregunta = pregunta,
                    historialPrevio = contextoPrevio,
                    modelo = modeloActual,
                    instruccionesExtra = instruccionesExtra,
                    permitirBusquedaWeb = permitirBusquedaWeb,
                    esCompleja = esCompleja
                )
                cuota.registrarExito(modeloActual)
                registrarTurno(pregunta, texto)
                return Result.success(texto)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                ultimoError = e
                if (e.codigo == 429 && !e.message.orEmpty().contains("Worker", ignoreCase = true)) {
                    cuota.registrarAgotada(modeloActual, e.retryAfterSegundos)
                }
                val puedeCambiar = indice < candidatos.lastIndex && debeProbarModeloAlternativo(e)
                if (puedeCambiar) {
                    Log.w(TAG, "Modelo $modeloActual devolvió HTTP ${e.codigo}; probando respaldo.")
                    continue
                }
                Log.e(TAG, "Falló $modeloActual con HTTP ${e.codigo}: ${e.message?.take(240)}")
                return Result.failure(e)
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo completar la consulta con $modeloActual.", e)
                return Result.failure(e)
            }
        }

        return Result.failure(ultimoError ?: IOException("No hay un modelo disponible."))
    }

    private suspend fun respetarEspaciadoMinimo() {
        ritmoMutex.withLock {
            val ahora = System.currentTimeMillis()
            val faltante = ESPACIADO_MINIMO_MS - (ahora - ultimaPeticionMs)
            if (faltante > 0L) {
                delay(faltante)
            }
            ultimaPeticionMs = System.currentTimeMillis()
        }
    }

    private fun debeProbarModeloAlternativo(error: HttpException): Boolean {
        val mensaje = error.message.orEmpty()
        return when (error.codigo) {
            404 -> !mensaje.contains("Ruta no encontrada", ignoreCase = true)
            429 -> !mensaje.contains("Worker", ignoreCase = true)
            503 -> true
            else -> false
        }
    }

    private fun candidatosFallback(modeloSolicitado: String): List<String> =
        when (modeloSolicitado) {
            IrisModelSelector.MODELO_AVANZADO ->
                listOf(
                    IrisModelSelector.MODELO_AVANZADO,
                    IrisModelSelector.MODELO_GENERAL
                )
            IrisModelSelector.MODELO_AVANZADO_ALTERNO ->
                listOf(
                    IrisModelSelector.MODELO_AVANZADO_ALTERNO,
                    IrisModelSelector.MODELO_GENERAL
                )
            else ->
                listOf(
                    IrisModelSelector.MODELO_GENERAL,
                    IrisModelSelector.MODELO_LIGERO_ALTERNO
                )
        }.distinct()

    private fun llamarConCompatibilidad(
        pregunta: String,
        historialPrevio: List<Pair<String, String>>,
        modelo: String,
        instruccionesExtra: String,
        permitirBusquedaWeb: Boolean,
        esCompleja: Boolean
    ): String {
        return try {
            llamar(
                pregunta = pregunta,
                historialPrevio = historialPrevio,
                modelo = modelo,
                instruccionesExtra = instruccionesExtra,
                conBusqueda = permitirBusquedaWeb,
                desactivarThinking = !esCompleja,
                esCompleja = esCompleja,
                readTimeoutMs = if (esCompleja) TIMEOUT_LECTURA_COMPLEJA_MS else TIMEOUT_LECTURA_FLASH_MS
            )
        } catch (e: HttpException) {
            if (e.codigo != 400) throw e
            Log.i(TAG, "Reintentando $modelo en modo compatible.")
            llamar(
                pregunta = pregunta,
                historialPrevio = historialPrevio,
                modelo = modelo,
                instruccionesExtra = instruccionesExtra,
                conBusqueda = false,
                desactivarThinking = false,
                esCompleja = esCompleja,
                readTimeoutMs = if (esCompleja) TIMEOUT_LECTURA_COMPLEJA_MS else TIMEOUT_LECTURA_FLASH_MS
            )
        }
    }

    private fun llamar(
        pregunta: String,
        historialPrevio: List<Pair<String, String>>,
        modelo: String,
        instruccionesExtra: String,
        conBusqueda: Boolean,
        desactivarThinking: Boolean,
        esCompleja: Boolean,
        readTimeoutMs: Int
    ): String {
        val contentsArray = JSONArray().apply {
            for ((rol, textoTurno) in historialPrevio) {
                put(
                    JSONObject()
                        .put("role", rol)
                        .put("parts", JSONArray().put(JSONObject().put("text", textoTurno)))
                )
            }
            put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", pregunta)))
            )
        }

        val genConfig = JSONObject().apply {
            put("maxOutputTokens", if (esCompleja) 2048 else 700)
            put("temperature", if (esCompleja) 0.5 else 0.4)
            if (desactivarThinking) {
                put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            }
        }

        val cuerpo = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", instruccionConFecha(instruccionesExtra, conBusqueda)))
                )
            )
            put("contents", contentsArray)
            put("generationConfig", genConfig)
            if (conBusqueda) {
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }
        }

        val url = "$BASE/$modelo:generateContent"
        val conexion = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_CONEXION_MS
            readTimeout = readTimeoutMs
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (BuildConfig.APP_TOKEN.isNotBlank()) {
                setRequestProperty("X-App-Token", BuildConfig.APP_TOKEN)
            }
        }

        try {
            conexion.outputStream.use {
                it.write(cuerpo.toString().toByteArray(Charsets.UTF_8))
            }

            val codigo = conexion.responseCode
            if (codigo !in 200..299) {
                val flujoError = conexion.errorStream ?: conexion.inputStreamOrNull()
                val detalle = flujoError?.bufferedReader()?.use { it.readText() }.orEmpty()
                val mensaje = extraerError(detalle) ?: "Error HTTP $codigo"
                val retryAfter = extraerSegundosReintento(conexion.getHeaderField("Retry-After"), mensaje)
                throw HttpException(codigo, mensaje, modelo, retryAfter)
            }

            val respuesta = conexion.inputStream.bufferedReader().use { it.readText() }
            return extraerTexto(respuesta)
        } finally {
            conexion.disconnect()
        }
    }

    private fun extraerSegundosReintento(header: String?, mensaje: String): Long? {
        header?.trim()?.toLongOrNull()?.let { if (it > 0) return it }
        val match = Regex("""retry in (\d+(?:\.\d+)?)s""", RegexOption.IGNORE_CASE).find(mensaje)
        return match?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()?.plus(1L)
    }

    private fun instruccionConFecha(instruccionesExtra: String, conBusqueda: Boolean): String {
        val formato = SimpleDateFormat(
            "EEEE d 'de' MMMM 'de' yyyy, HH:mm",
            Locale.forLanguageTag("es")
        )
        val reglaWeb = if (conBusqueda) {
            " Usa la búsqueda en internet y responde con los datos más actuales."
        } else {
            ""
        }
        val base = "$INSTRUCCION Fecha y hora: ${formato.format(Date())}.$reglaWeb"
        val extra = instruccionesExtra.trim()
        return if (extra.isEmpty()) base
        else "$base\n\nInstrucciones personalizadas del usuario:\n$extra"
    }

    private fun HttpURLConnection.inputStreamOrNull() =
        try {
            inputStream
        } catch (_: IOException) {
            null
        }

    private fun extraerTexto(json: String): String {
        val partes = JSONObject(json)
            .optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")

        val texto = buildString {
            if (partes != null) {
                for (i in 0 until partes.length()) {
                    val parte = partes.optJSONObject(i) ?: continue
                    append(parte.optString("text").orEmpty())
                }
            }
        }.trim()

        if (texto.isEmpty()) throw IOException("Iris no recibió texto utilizable.")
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
