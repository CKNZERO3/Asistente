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

/**
 * Cliente de Iris Cloud (Cloudflare Worker). Hace UNA sola petición HTTP desde el teléfono: con el
 * modelo "auto" el Worker clasifica la intención con `gemini-decision-1`, elige el modelo y recorre
 * su cadena de respaldo. El teléfono solo reintenta ante fallos de red o 5xx.
 */
class GeminiClient(
    private val modelo: String = IrisModelSelector.MODELO_AUTO
) {

    private data class EntradaCache(val texto: String, val expiraEnMs: Long)

    companion object {
        const val MODELO_POR_DEFECTO = IrisModelSelector.MODELO_AUTO
        private const val BASE = "https://asistente.cristian-nava-ruido.workers.dev/v1beta/models"
        private const val TAG = "IrisGeminiClient"
        private val cuota = CuotaModelos()

        // Timeouts por intento. El presupuesto total queda por debajo del límite global de 30 s de MainActivity.
        private const val TIMEOUT_CONEXION_MS = 5_000
        private const val TIMEOUT_LECTURA_MS = 10_000
        private const val MAX_INTENTOS = 3 // 1 intento + 2 reintentos rápidos
        private const val PRESUPUESTO_TOTAL_MS = 24_000L
        private const val MIN_INTENTO_MS = 2_500L
        private const val PAUSA_REINTENTO_MS = 300L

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
        val claveNorm = "${normalizar(pregunta)}|m=$modeloSolicitado|web=$permitirBusquedaWeb|" +
            "hist=${contextoPrevio.size}|extra=${instruccionesExtra.hashCode()}"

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

    /** "auto" (enrutamiento con Decision 1) salvo que se pida un modelo activo concreto. */
    private fun resolverModelo(solicitado: String): String = when {
        IrisModelSelector.esModeloAutomatico(solicitado) -> IrisModelSelector.MODELO_AUTO
        IrisModelSelector.esModeloPermitido(solicitado) -> solicitado
        else -> IrisModelSelector.MODELO_AUTO
    }

    private suspend fun ejecutarConsultaProtegida(
        pregunta: String,
        contextoPrevio: List<Pair<String, String>>,
        modeloSolicitado: String,
        instruccionesExtra: String,
        permitirBusquedaWeb: Boolean,
        esCompleja: Boolean
    ): Result<String> {
        val solicitado = resolverModelo(modeloSolicitado)

        // Si toda la cadena de la nube estaba agotada hace poco, no se gasta red: se falla al instante
        // para que el procesador responda con el modelo local.
        if (!cuota.disponible(solicitado)) {
            val espera = cuota.segundosRestantes(solicitado)
            return Result.failure(
                HttpException(429, "Cuota agotada temporalmente; reintenta en $espera s.", solicitado, espera)
            )
        }

        val limiteMs = System.currentTimeMillis() + PRESUPUESTO_TOTAL_MS
        var ultimoError: Throwable? = null

        for (intento in 1..MAX_INTENTOS) {
            if (limiteMs - System.currentTimeMillis() < MIN_INTENTO_MS) break
            try {
                respetarEspaciadoMinimo()
                val restanteMs = limiteMs - System.currentTimeMillis()
                if (restanteMs < MIN_INTENTO_MS) break

                val (texto, modeloUsado) = llamar(
                    pregunta = pregunta,
                    historialPrevio = contextoPrevio,
                    modeloSolicitado = solicitado,
                    instruccionesExtra = instruccionesExtra,
                    permitirBusquedaWeb = permitirBusquedaWeb,
                    esCompleja = esCompleja,
                    restanteMs = restanteMs
                )
                cuota.registrarExito(solicitado)
                Log.i(TAG, "Respuesta de la nube con $modeloUsado (intento $intento).")
                registrarTurno(pregunta, texto)
                return Result.success(texto)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                ultimoError = e
                Log.e(TAG, "Nube: HTTP ${e.codigo} con ${e.modelo}: ${e.message?.take(240)}")
                if (e.codigo == 429) {
                    // El límite propio del Worker no significa que los modelos estén agotados.
                    if (!e.message.orEmpty().contains("Worker", ignoreCase = true)) {
                        cuota.registrarAgotada(solicitado, e.retryAfterSegundos)
                    }
                    return Result.failure(e)
                }
                // 4xx (clave, ruta, formato): reintentar no cambia nada. 5xx: sí puede ser pasajero.
                if (e.codigo in 400..499) return Result.failure(e)
            } catch (e: IOException) {
                ultimoError = e
                Log.e(TAG, "Nube: fallo de red o tiempo de espera (${e.javaClass.simpleName}): ${e.message?.take(160)}")
                if (e.message.orEmpty().contains("texto utilizable")) return Result.failure(e)
            } catch (e: Exception) {
                Log.e(TAG, "Nube: no se pudo completar la consulta.", e)
                return Result.failure(e)
            }
            if (intento < MAX_INTENTOS) delay(PAUSA_REINTENTO_MS)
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

    /** Devuelve el texto final y el modelo que respondió (cabecera X-Iris-Modelo del Worker). */
    private fun llamar(
        pregunta: String,
        historialPrevio: List<Pair<String, String>>,
        modeloSolicitado: String,
        instruccionesExtra: String,
        permitirBusquedaWeb: Boolean,
        esCompleja: Boolean,
        restanteMs: Long
    ): Pair<String, String> {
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

        // Sin `tools` ni `thinkingConfig`: el Worker decide si adjunta google_search (solo con
        // gemini-2.5-flash-lite) y ajusta la salida según el modelo elegido.
        val genConfig = JSONObject().apply {
            put("maxOutputTokens", if (esCompleja) 2048 else 700)
            put("temperature", if (esCompleja) 0.5 else 0.4)
        }

        val cuerpo = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", instruccionConFecha(instruccionesExtra)))
                )
            )
            put("contents", contentsArray)
            put("generationConfig", genConfig)
        }

        val url = "$BASE/$modeloSolicitado:generateContent"
        val conexion = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = minOf(TIMEOUT_CONEXION_MS.toLong(), restanteMs).toInt()
            readTimeout = minOf(TIMEOUT_LECTURA_MS.toLong(), restanteMs).toInt()
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (permitirBusquedaWeb) {
                // Permiso del usuario: el Worker solo usa búsqueda si esta cabecera está presente.
                setRequestProperty("X-Iris-Busqueda-Web", "1")
            }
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
                throw HttpException(codigo, mensaje, modeloSolicitado, retryAfter)
            }

            val modeloUsado = conexion.getHeaderField("X-Iris-Modelo")?.takeIf { it.isNotBlank() }
                ?: modeloSolicitado
            val respuesta = conexion.inputStream.bufferedReader().use { it.readText() }
            return extraerTexto(respuesta) to modeloUsado
        } finally {
            conexion.disconnect()
        }
    }

    private fun extraerSegundosReintento(header: String?, mensaje: String): Long? {
        header?.trim()?.toLongOrNull()?.let { if (it > 0) return it }
        val match = Regex("""retry in (\d+(?:\.\d+)?)s""", RegexOption.IGNORE_CASE).find(mensaje)
        return match?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()?.plus(1L)
    }

    private fun instruccionConFecha(instruccionesExtra: String): String {
        val formato = SimpleDateFormat(
            "EEEE d 'de' MMMM 'de' yyyy, HH:mm",
            Locale.forLanguageTag("es")
        )
        val base = "$INSTRUCCION Fecha y hora: ${formato.format(Date())}."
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

    /** Concatena solo el texto final de `candidates[0].content.parts`, ignorando los `thought`. */
    private fun extraerTexto(json: String): String {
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
