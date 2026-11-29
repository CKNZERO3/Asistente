package com.miasistente.app.laboratorio

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.miasistente.app.data.InteligenciaConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LaboratorioViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Context get() = getApplication<Application>().applicationContext
    private val prueba = PruebaRendimiento(app)
    private var trabajo: Job? = null

    val modelos = mutableStateListOf<File>()
    var modeloSel by mutableStateOf<File?>(null)
    var backend by mutableStateOf("CPU")
    var prefill by mutableStateOf(256)
    var decode by mutableStateOf(128)
    var repeticiones by mutableStateOf(2)
    var minutosSostenida by mutableStateOf(10)

    /** Tamaños de prompt de la serie con motor persistente. */
    val series = listOf(
        listOf(256, 1024),
        listOf(256, 1024, 2048),
        listOf(256, 1024, 2048, 4096)
    )
    var serieSel by mutableStateOf(1)

    /** Backends que incluye la tanda. La NPU va desmarcada: con el modelo actual es lenta y gasta mucha RAM. */
    var tandaCpu by mutableStateOf(true)
    var tandaGpu by mutableStateOf(true)
    var tandaNpu by mutableStateOf(false)
    var disipador by mutableStateOf(false)

    var corriendo by mutableStateOf(false)
    var estado by mutableStateOf("Listo")
    var ultimaMuestra by mutableStateOf<MuestraSistema?>(null)
    val resultados = mutableStateListOf<ResultadoPrueba>()

    // --- Modelos -----------------------------------------------------------------------------

    /** Mismo archivo que usa ModeloLocal (se repite aquí para no tocar esa clase). */
    private fun instalado() = File(ctx.filesDir, "modelo_local/modelo_local.litertlm")

    /** Carpeta para copiar más modelos por adb sin reemplazar el instalado en Iris. */
    fun carpetaModelosExterna(): File? = ctx.getExternalFilesDir("modelos")?.also { it.mkdirs() }

    fun refrescarModelos() {
        val lista = mutableListOf<File>()
        val base = instalado()
        if (base.isFile) lista += base
        carpetaModelosExterna()
            ?.listFiles { f -> f.isFile && f.name.endsWith(".litertlm", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.let { lista += it }
        modelos.clear()
        modelos.addAll(lista)
        val actual = modeloSel
        if (actual == null || actual !in lista) modeloSel = lista.firstOrNull()
    }

    fun nombre(f: File): String =
        if (f == instalado()) {
            "instalado:" + InteligenciaConfig(ctx).nombreModeloLocalInstalado.ifBlank { f.name }
        } else {
            f.name
        }

    fun tamanoMb(f: File): Long = f.length() / (1024L * 1024L)

    // --- Ejecución ---------------------------------------------------------------------------

    fun iniciar(sostenida: Boolean) {
        val modelo = modeloSel ?: run {
            estado = "Elige un modelo primero"
            return
        }
        if (corriendo) return
        corriendo = true
        trabajo = viewModelScope.launch {
            try {
                if (!sostenida) {
                    for (rep in 1..repeticiones) {
                        estado = "Ejecutando $rep/$repeticiones…"
                        val r = ejecutarUna(modelo, rep)
                        resultados.add(r)
                        if (!r.exito) break
                    }
                } else {
                    val limite = SystemClock.elapsedRealtime() + minutosSostenida * 60_000L
                    var n = 0
                    while (SystemClock.elapsedRealtime() < limite) {
                        n++
                        val restante = (limite - SystemClock.elapsedRealtime()) / 1000
                        estado = "Prueba sostenida: ejecución $n (quedan ${restante}s)…"
                        val r = ejecutarUna(modelo, n)
                        resultados.add(r)
                        if (!r.exito) break
                    }
                }
                estado = "Terminado"
            } catch (e: CancellationException) {
                estado = "Detenido"
                throw e
            } finally {
                corriendo = false
            }
        }
    }

    private suspend fun ejecutarUna(modelo: File, rep: Int): ResultadoPrueba =
        prueba.ejecutar(
            modelo = modelo,
            nombreModelo = nombre(modelo),
            backendNombre = backend,
            prefill = prefill,
            decode = decode,
            repeticion = rep,
            conDisipador = disipador
        ) { ultimaMuestra = it }

    /**
     * Serie con UN motor reutilizado y prompts de varios tamaños. Con [tanda] repite lo mismo en
     * los backends marcados (CPU, GPU y/o NPU), con una pausa entre ellos para que el teléfono se
     * enfríe un poco.
     */
    fun iniciarSerie(tanda: Boolean) {
        val modelo = modeloSel ?: run {
            estado = "Elige un modelo primero"
            return
        }
        if (corriendo) return
        val backends = if (tanda) {
            listOfNotNull(
                "CPU".takeIf { tandaCpu },
                "GPU".takeIf { tandaGpu },
                "NPU".takeIf { tandaNpu }
            )
        } else {
            listOf(backend)
        }
        if (backends.isEmpty()) {
            estado = "Marca al menos un backend para la tanda"
            return
        }
        val prefills = series[serieSel]
        corriendo = true
        trabajo = viewModelScope.launch {
            try {
                backends.forEachIndexed { i, b ->
                    prueba.ejecutarSerie(
                        modelo = modelo,
                        nombreModelo = nombre(modelo),
                        backendNombre = b,
                        prefills = prefills,
                        decode = decode,
                        repeticiones = repeticiones,
                        conDisipador = disipador,
                        alMuestra = { ultimaMuestra = it },
                        alProgreso = { estado = it },
                        alResultado = { resultados.add(it) }
                    )
                    if (i < backends.lastIndex) {
                        for (s in PAUSA_TANDA_SEG downTo 1) {
                            estado = "Pausa para enfriar antes de ${backends[i + 1]}: ${s}s"
                            delay(1000)
                        }
                    }
                }
                estado = "Serie terminada"
            } catch (e: CancellationException) {
                estado = "Detenido"
                throw e
            } finally {
                corriendo = false
            }
        }
    }

    fun detener() {
        // Una llamada nativa en curso no se puede interrumpir: se detiene al terminar esa ejecución.
        estado = "Deteniendo… (termina la ejecución en curso)"
        trabajo?.cancel()
    }

    fun borrarResultados() {
        if (!corriendo) resultados.clear()
    }

    // --- Exportación -------------------------------------------------------------------------

    private fun infoDispositivo(): JSONObject {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return JSONObject().apply {
            put("fabricante", Build.MANUFACTURER)
            put("modelo", Build.MODEL)
            put("hardware", Build.HARDWARE)
            put("board", Build.BOARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                put("socFabricante", Build.SOC_MANUFACTURER)
                put("socModelo", Build.SOC_MODEL)
            }
            put("androidSdk", Build.VERSION.SDK_INT)
            put("ramTotalMb", mem.totalMem / (1024L * 1024L))
            put("abis", Build.SUPPORTED_ABIS.joinToString())
            put("litertlm", "0.19.1") // versión fijada en app/build.gradle.kts
        }
    }

    /** Una fila por (backend, modo, tamaño de prompt) con medianas de las ejecuciones correctas. */
    fun tablaResumen(): String {
        if (resultados.isEmpty()) return ""
        fun mediana(valores: List<Double>): Double? =
            valores.filter { it.isFinite() }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        fun num(v: Double?, dec: Int = 1): String =
            if (v == null) "?" else String.format(Locale.US, "%.${dec}f", v)

        val correctos = resultados.filter { it.exito }
        return buildString {
            if (correctos.isNotEmpty()) {
                appendLine("backend/modo | prompt real | prefill tok/s | decode tok/s | 1er token s | RSS pico MB | CPU prom %")
                correctos.groupBy { Triple(it.backend, it.modo, it.prefillSolicitado) }.forEach { (clave, g) ->
                    val promptReal = mediana(g.mapNotNull { it.prefillTokens?.toDouble() })
                    appendLine(
                        "${clave.first}/${clave.second} | ${num(promptReal, 0)} | " +
                            "${num(mediana(g.mapNotNull { it.prefillTokS }))} | " +
                            "${num(mediana(g.mapNotNull { it.decodeTokS }))} | " +
                            "${num(mediana(g.mapNotNull { it.primerTokenSeg }), 2)} | " +
                            "${g.mapNotNull { it.rssPicoMb }.maxOrNull() ?: "?"} | " +
                            num(mediana(g.mapNotNull { it.cpuPromPct }), 0)
                    )
                }
            }
            resultados.filter { !it.exito }.forEach {
                appendLine("FALLO ${it.backend}/${it.modo} prompt ${it.prefillSolicitado}: ${it.error}")
            }
        }
    }

    fun resumenTexto(): String = buildString {
        appendLine("=== Laboratorio de rendimiento · Iris ===")
        appendLine(
            "Dispositivo: ${Build.MANUFACTURER} ${Build.MODEL} · ${Build.HARDWARE} · " +
                "Android SDK ${Build.VERSION.SDK_INT}"
        )
        appendLine("LiteRT-LM 0.19.1 · pruebas: ${resultados.size}")
        appendLine()
        appendLine(tablaResumen())
        appendLine()
        resultados.forEachIndexed { i, r ->
            appendLine("[${i + 1}] ${r.resumen()}")
            appendLine()
        }
    }

    fun exportarJson(): String = JSONObject().apply {
        put("generado", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
        put("dispositivo", infoDispositivo())
        put("pruebas", JSONArray(resultados.map { it.aJson() }))
    }.toString(2)

    fun nombreArchivoSugerido(): String =
        "iris_rendimiento_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".json"

    fun guardarEn(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use {
                    it.write(exportarJson().toByteArray(Charsets.UTF_8))
                } != null
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                estado = if (ok) "Archivo guardado" else "No pude guardar el archivo"
            }
        }
    }

    private companion object {
        const val PAUSA_TANDA_SEG = 60
    }
}
