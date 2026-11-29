package com.miasistente.app.laboratorio

import android.content.Context
import android.os.SystemClock
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.benchmark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Ejecuta el benchmark oficial de LiteRT-LM (cada llamada crea su propio motor) mientras otra
 * corrutina muestrea RAM, CPU del proceso, temperatura y estado térmico.
 *
 * IMPORTANTE: aquí NO hay respaldo automático. Si pides NPU y no funciona, el resultado sale como
 * fallido con el error real, para no confundir una medición de GPU con una de NPU.
 */
@OptIn(ExperimentalApi::class)
class PruebaRendimiento(contexto: Context) {

    private val context = contexto.applicationContext

    suspend fun ejecutar(
        modelo: File,
        nombreModelo: String,
        backendNombre: String,
        prefill: Int,
        decode: Int,
        repeticion: Int,
        conDisipador: Boolean,
        alMuestra: (MuestraSistema) -> Unit = {}
    ): ResultadoPrueba = coroutineScope {
        val muestreador = MuestreadorSistema(context)
        val muestras = mutableListOf<MuestraSistema>()
        val inicioEpoch = System.currentTimeMillis()
        val t0 = SystemClock.elapsedRealtime()

        val lector = launch(Dispatchers.Default) {
            muestreador.muestrear { m ->
                synchronized(muestras) { muestras.add(m) }
                alMuestra(m)
            }
        }

        var info: BenchmarkInfo? = null
        var error: String? = null
        try {
            info = withContext(Dispatchers.Default) {
                benchmark(
                    modelPath = modelo.absolutePath,
                    backend = crearBackend(backendNombre),
                    prefillTokens = prefill,
                    decodeTokens = decode,
                    cacheDir = context.cacheDir.absolutePath,
                    maxNumTokens = prefill + decode + MARGEN_CONTEXTO
                )
            }
        } catch (e: CancellationException) {
            lector.cancel()
            throw e
        } catch (e: Throwable) {
            error = "${e::class.java.simpleName}: ${e.message ?: "sin detalle"}"
        }

        lector.cancelAndJoin()
        synchronized(muestras) { muestras.add(muestreador.tomarMuestra()) }
        val duracion = (SystemClock.elapsedRealtime() - t0) / 1000.0
        val resultado = info

        ResultadoPrueba(
            modelo = nombreModelo,
            backend = backendNombre,
            inicioEpochMs = inicioEpoch,
            prefillSolicitado = prefill,
            decodeSolicitado = decode,
            repeticion = repeticion,
            conDisipador = conDisipador,
            exito = error == null && resultado != null,
            error = error,
            initSeg = resultado?.initTimeInSecond,
            primerTokenSeg = resultado?.timeToFirstTokenInSecond,
            prefillTokens = resultado?.lastPrefillTokenCount,
            decodeTokens = resultado?.lastDecodeTokenCount,
            prefillTokS = resultado?.lastPrefillTokensPerSecond,
            decodeTokS = resultado?.lastDecodeTokensPerSecond,
            contextoUsado = resultado?.maxNumTokens?.takeIf { it > 0 },
            duracionSeg = duracion,
            muestras = synchronized(muestras) { muestras.toList() }
        )
    }

    // --- Modo "serie": UN motor reutilizado, como funcionará en la app real ---------------------

    private class Medicion<T>(
        val valor: T?,
        val error: String?,
        val inicioEpochMs: Long,
        val duracionSeg: Double,
        val muestras: List<MuestraSistema>
    )

    /** Ejecuta [trabajo] fuera del hilo principal mientras se muestrea el sistema cada segundo. */
    private suspend fun <T> medir(alMuestra: (MuestraSistema) -> Unit, trabajo: () -> T): Medicion<T> =
        coroutineScope {
            val muestreador = MuestreadorSistema(context)
            val muestras = mutableListOf<MuestraSistema>()
            val inicioEpoch = System.currentTimeMillis()
            val t0 = SystemClock.elapsedRealtime()
            val lector = launch(Dispatchers.Default) {
                muestreador.muestrear { m ->
                    synchronized(muestras) { muestras.add(m) }
                    alMuestra(m)
                }
            }
            var valor: T? = null
            var error: String? = null
            try {
                valor = withContext(Dispatchers.Default) { trabajo() }
            } catch (e: CancellationException) {
                lector.cancel()
                throw e
            } catch (e: Throwable) {
                error = "${e::class.java.simpleName}: ${e.message ?: "sin detalle"}"
            }
            lector.cancelAndJoin()
            synchronized(muestras) { muestras.add(muestreador.tomarMuestra()) }
            Medicion(
                valor,
                error,
                inicioEpoch,
                (SystemClock.elapsedRealtime() - t0) / 1000.0,
                synchronized(muestras) { muestras.toList() }
            )
        }

    /**
     * Arranca el motor UNA vez (medido aparte) y prueba varios tamaños de prompt con conversaciones
     * nuevas. Así la compilación de la NPU, que tarda decenas de segundos, no contamina cada medición.
     * Los tokens de entrada/salida que se informan son los REALES que contó el motor.
     */
    suspend fun ejecutarSerie(
        modelo: File,
        nombreModelo: String,
        backendNombre: String,
        prefills: List<Int>,
        decode: Int,
        repeticiones: Int,
        conDisipador: Boolean,
        alMuestra: (MuestraSistema) -> Unit,
        alProgreso: (String) -> Unit,
        alResultado: (ResultadoPrueba) -> Unit
    ) {
        val maxPrefill = prefills.maxOrNull() ?: return
        // Margen del 30 % por si el tokenizador cuenta más tokens de los previstos.
        val contexto = (maxPrefill * 13 / 10) + decode + MARGEN_CONTEXTO

        alProgreso("$backendNombre: arrancando el motor (puede tardar)…")
        ExperimentalFlags.enableBenchmark = true
        val arranque = medir(alMuestra) {
            val nuevo = Engine(
                EngineConfig(
                    modelPath = modelo.absolutePath,
                    backend = crearBackend(backendNombre),
                    maxNumTokens = contexto,
                    cacheDir = context.cacheDir.absolutePath
                )
            )
            try {
                nuevo.initialize()
            } catch (e: Throwable) {
                try {
                    nuevo.close()
                } catch (_: Exception) {
                }
                throw e
            }
            nuevo
        }

        val motor = arranque.valor
        if (motor == null) {
            alResultado(
                resultadoSerie(
                    nombreModelo, backendNombre, prefills.first(), decode, 0, conDisipador,
                    arranque, null, arranque.error ?: "No se pudo arrancar el motor", null, null
                )
            )
            return
        }

        try {
            val charsPorToken = withContext(Dispatchers.Default) { calibrar(motor) }
            var primera = true
            for (prefill in prefills) {
                for (rep in 1..repeticiones) {
                    alProgreso("$backendNombre · prompt ≈$prefill tokens · repetición $rep/$repeticiones")
                    val prompt = construirPrompt(prefill, charsPorToken)
                    val m = medir(alMuestra) {
                        val t = SystemClock.elapsedRealtime()
                        motor.createConversation(ConversationConfig()).use { conversacion ->
                            conversacion.sendMessage(Message.user(prompt), maxOutputToken = decode)
                            Pair(conversacion.getBenchmarkInfo(), (SystemClock.elapsedRealtime() - t) / 1000.0)
                        }
                    }
                    val resultado = resultadoSerie(
                        nombreModelo, backendNombre, prefill, decode, rep, conDisipador,
                        m, m.valor?.first, m.error,
                        if (primera) arranque.duracionSeg else null,
                        m.valor?.second
                    )
                    primera = false
                    alResultado(resultado)
                    if (!resultado.exito) break // si este tamaño falla, pasa al siguiente
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Default) {
                try {
                    motor.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun resultadoSerie(
        nombreModelo: String,
        backend: String,
        prefill: Int,
        decode: Int,
        repeticion: Int,
        conDisipador: Boolean,
        m: Medicion<*>,
        info: BenchmarkInfo?,
        error: String?,
        arranqueMotorSeg: Double?,
        mensajeSeg: Double?
    ) = ResultadoPrueba(
        modelo = nombreModelo,
        backend = backend,
        inicioEpochMs = m.inicioEpochMs,
        prefillSolicitado = prefill,
        decodeSolicitado = decode,
        repeticion = repeticion,
        conDisipador = conDisipador,
        exito = error == null && info != null,
        error = error,
        initSeg = info?.initTimeInSecond,
        primerTokenSeg = info?.timeToFirstTokenInSecond,
        prefillTokens = info?.lastPrefillTokenCount,
        decodeTokens = info?.lastDecodeTokenCount,
        prefillTokS = info?.lastPrefillTokensPerSecond,
        decodeTokS = info?.lastDecodeTokensPerSecond,
        contextoUsado = info?.maxNumTokens?.takeIf { it > 0 },
        duracionSeg = m.duracionSeg,
        muestras = m.muestras,
        modo = "serie",
        arranqueMotorSeg = arranqueMotorSeg,
        mensajeSeg = mensajeSeg
    )

    /** Mide cuántos caracteres de este texto equivalen a un token, para acertar el tamaño del prompt. */
    private fun calibrar(motor: Engine): Double =
        try {
            motor.createConversation(ConversationConfig()).use { conversacion ->
                conversacion.sendMessage(Message.user(textoRepetido(CHARS_CALIBRACION)), maxOutputToken = 1)
                val tokens = conversacion.getBenchmarkInfo().lastPrefillTokenCount
                if (tokens > 0) CHARS_CALIBRACION.toDouble() / tokens else CHARS_POR_TOKEN_DEFECTO
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            CHARS_POR_TOKEN_DEFECTO
        }

    private fun construirPrompt(tokensObjetivo: Int, charsPorToken: Double): String {
        val chars = (tokensObjetivo * charsPorToken).toInt().coerceAtLeast(40)
        return textoRepetido(chars) + "\n\nEscribe un resumen largo y detallado del texto anterior."
    }

    private fun textoRepetido(chars: Int): String {
        val sb = StringBuilder(chars + FRASE.length)
        while (sb.length < chars) sb.append(FRASE)
        return sb.substring(0, chars)
    }

    private fun crearBackend(nombre: String): Backend = when (nombre) {
        "GPU" -> Backend.GPU()
        // Requiere que las librerías de NPU del fabricante vayan dentro de la app y un modelo
        // compilado para esa NPU. Sin eso fallará y el error quedará registrado.
        "NPU" -> Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)
        else -> Backend.CPU(threadCount = HILOS_CPU)
    }

    private companion object {
        const val HILOS_CPU = 4 // igual que ModeloLocal, para que la medición sea comparable
        const val MARGEN_CONTEXTO = 64
        const val CHARS_CALIBRACION = 1200
        const val CHARS_POR_TOKEN_DEFECTO = 3.5
        const val FRASE = "El asistente procesa documentos por bloques y resume cada parte antes de unirlas. "
    }
}
