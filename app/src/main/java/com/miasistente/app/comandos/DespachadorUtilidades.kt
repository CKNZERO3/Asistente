package com.miasistente.app.comandos

import com.miasistente.app.memoria.MemoriaLocal
import com.miasistente.app.ui.ChatAttachment

data class ResultadoDespachoHibrido(
    val manejadoLocalmente: Boolean,
    val resultado: ResultadoComando? = null,
    val escalarANubePrompt: String? = null,
    val capacidadNube: String? = null
)

/**
 * Ejecuta en cadena las utilidades seleccionadas por el enrutador local
 * conectándose directamente con [EjecutorLocal], [GestorNotas], [MemoriaLocal],
 * [ClimaOpenMeteo] y [BuscadorWebLocal].
 */
class DespachadorUtilidades(
    private val parser: IntentParser,
    private val local: EjecutorLocal,
    private val notas: GestorNotas,
    private val memoria: MemoriaLocal,
    private val clima: ClimaOpenMeteo,
    private val buscadorWeb: BuscadorWebLocal = BuscadorWebLocal()
) {

    suspend fun despachar(
        comandoOriginal: String,
        llamadas: List<LlamadaUtilidad>
    ): ResultadoDespachoHibrido {
        if (llamadas.isEmpty()) {
            return ResultadoDespachoHibrido(manejadoLocalmente = false)
        }

        if (llamadas.size == 1 && llamadas.first().tool == RegistroUtilidades.TOOL_RESPONDER) {
            val texto = llamadas.first().args["texto"].orEmpty().trim()
            return if (texto.isNotEmpty()) {
                ResultadoDespachoHibrido(
                    manejadoLocalmente = true,
                    resultado = ResultadoComando(true, texto)
                )
            } else {
                ResultadoDespachoHibrido(manejadoLocalmente = false)
            }
        }

        llamadas.firstOrNull { it.tool == RegistroUtilidades.TOOL_DELEGAR_NUBE }?.let { nube ->
            return ResultadoDespachoHibrido(
                manejadoLocalmente = false,
                escalarANubePrompt = nube.args["prompt"].orEmpty().ifBlank { comandoOriginal },
                capacidadNube = nube.args["capacidad"].orEmpty().ifBlank { "razonamiento" }
            )
        }

        val confirmaciones = mutableListOf<String>()
        val adjuntosGenerados = mutableListOf<ChatAttachment>()
        var huboExito = false

        for (llamada in llamadas) {
            val res = ejecutarUna(llamada, comandoOriginal)
            if (res != null) {
                if (res.exito) huboExito = true
                if (res.mensaje.isNotBlank()) confirmaciones.add(res.mensaje.trim())
                if (res.adjuntos.isNotEmpty()) adjuntosGenerados.addAll(res.adjuntos)
            } else if (llamada.tool == RegistroUtilidades.TOOL_WEB) {
                val q = llamada.args["query"].orEmpty().ifBlank { comandoOriginal }
                return ResultadoDespachoHibrido(
                    manejadoLocalmente = false,
                    escalarANubePrompt = q,
                    capacidadNube = "web"
                )
            }
        }

        return if (confirmaciones.isNotEmpty() || adjuntosGenerados.isNotEmpty()) {
            ResultadoDespachoHibrido(
                manejadoLocalmente = true,
                resultado = ResultadoComando(
                    exito = huboExito,
                    mensaje = confirmaciones.joinToString(" "),
                    adjuntos = adjuntosGenerados
                )
            )
        } else {
            ResultadoDespachoHibrido(manejadoLocalmente = false)
        }
    }

    private suspend fun ejecutarUna(
        llamada: LlamadaUtilidad,
        comandoOriginal: String
    ): ResultadoComando? = when (llamada.tool) {

        RegistroUtilidades.TOOL_SISTEMA -> {
            val accion = llamada.args["accion"].orEmpty().lowercase().trim()
            val valor = llamada.args["valor"].orEmpty().lowercase().trim()
            if (accion == "hora") {
                val hora = HabilidadesLocales().responder("que hora es") ?: "No pude leer la hora."
                ResultadoComando(true, hora)
            } else {
                local.ejecutar(Intencion.ControlSistema(accion, valor))
            }
        }

        RegistroUtilidades.TOOL_ALARMA -> {
            val tipo = llamada.args["tipo"].orEmpty().lowercase().trim()
            val valor = llamada.args["valor"].orEmpty().trim()
            val etiqueta = llamada.args["etiqueta"].orEmpty().trim()

            if (tipo == "temporizador") {
                val segundos = parsearSegundosDesdeValor(valor)
                local.ejecutar(Intencion.ConfigurarTemporizador(segundos, etiqueta))
            } else {
                val (hora, minuto) = parsearHoraMinuto(valor)
                local.ejecutar(Intencion.ConfigurarAlarma(hora, minuto, etiqueta))
            }
        }

        RegistroUtilidades.TOOL_NOTAS -> {
            val accion = llamada.args["accion"].orEmpty().lowercase()
            val contenido = ExtractorNota.limpiar(llamada.args["contenido"].orEmpty())
            val destinoRaw = llamada.args["destino"].orEmpty().trim()
            if (accion == "buscar") {
                val hallazgos = memoria.buscar(contenido, limite = 4)
                val msg = if (hallazgos.isEmpty()) {
                    "No encontré notas sobre «$contenido»."
                } else {
                    "Esto encontré: ${hallazgos.joinToString("; ")}"
                }
                ResultadoComando(true, msg)
            } else {
                val destino = when {
                    destinoRaw.equals("externa", ignoreCase = true) ||
                        destinoRaw.contains("keep", ignoreCase = true) -> DestinoNota.App("keep")
                    destinoRaw.isNotBlank() -> DestinoNota.Cuaderno(destinoRaw)
                    else -> DestinoNota.SinEspecificar
                }
                notas.guardar(PeticionGuardar(contenido, destino))
            }
        }

        RegistroUtilidades.TOOL_APPS -> {
            val accion = llamada.args["accion"].orEmpty().lowercase().trim()
            val objetivo = llamada.args["objetivo"].orEmpty().trim()
            val intencion = when (accion) {
                "navegar" -> Intencion.NavegarDestino(objetivo)
                "llamar" -> Intencion.LlamarContacto(objetivo)
                else -> Intencion.AbrirAplicacion(objetivo)
            }
            local.ejecutar(intencion).also {
                if (it.exito && intencion is Intencion.AbrirAplicacion) {
                    memoria.registrarHabito("apps", objetivo.lowercase())
                }
            }
        }

        RegistroUtilidades.TOOL_MEMORIA -> {
            val accion = llamada.args["accion"].orEmpty().lowercase()
            val dato = llamada.args["dato"].orEmpty().trim()
            if (accion == "recordar" && dato.isNotEmpty()) {
                memoria.recordar(dato)
                ResultadoComando(true, "Anotado en mi memoria: $dato.")
            } else {
                val recuerdos = memoria.buscar(dato, limite = 4)
                val msg = if (recuerdos.isEmpty()) {
                    "No tengo recuerdos guardados sobre eso."
                } else {
                    "Recuerdo esto: ${recuerdos.joinToString("; ")}"
                }
                ResultadoComando(true, msg)
            }
        }

        RegistroUtilidades.TOOL_WEB -> {
            val q = llamada.args["query"].orEmpty().ifBlank { comandoOriginal }
            val ciudad = HabilidadesLocales().peticionClima(q)?.ciudad
            if (!ciudad.isNullOrBlank()) {
                val datos = runCatching { clima.consultar(ciudad) }.getOrNull()
                if (datos != null) ResultadoComando(true, ClimaTexto.resumen(datos)) else null
            } else {
                val busqueda = runCatching { buscadorWeb.buscar(q) }.getOrNull()
                if (busqueda != null && busqueda.items.isNotEmpty()) {
                    ResultadoComando(true, busqueda.comoRespuestaFormateada())
                } else {
                    null
                }
            }
        }

        RegistroUtilidades.TOOL_DOCUMENTO -> {
            val titulo = llamada.args["titulo"].orEmpty().ifBlank { "Documento_Iris" }
            val contenido = llamada.args["contenido"].orEmpty().trim()
            val formato = llamada.args["formato"].orEmpty().ifBlank { "pdf" }
            if (contenido.isBlank()) {
                null
            } else {
                local.ejecutar(Intencion.GenerarDocumento(titulo, contenido, formato))
            }
        }

        else -> null
    }

    private fun parsearSegundosDesdeValor(valor: String): Int {
        val norm = normalizar(valor)
        val soloNumero = norm.toIntOrNull()
        if (soloNumero != null) return soloNumero * 60

        val unidades = Regex("""(\d+)\s*(horas?|hrs?|h|minutos?|mins?|m|segundos?|segs?|s)\b""").findAll(norm).toList()
        if (unidades.isNotEmpty()) {
            return unidades.sumOf { m ->
                val n = m.groupValues[1].toIntOrNull() ?: 0
                when {
                    m.groupValues[2].startsWith("h") -> n * 3600
                    m.groupValues[2].startsWith("m") -> n * 60
                    else -> n
                }
            }
        }
        return Regex("""\d+""").find(norm)?.value?.toIntOrNull()?.times(60) ?: 0
    }

    private fun parsearHoraMinuto(valor: String): Pair<Int, Int> {
        val partes = Regex("""(\d{1,2})(?::(\d{2}))?""").find(valor)
        val h = partes?.groupValues?.get(1)?.toIntOrNull() ?: 7
        val m = partes?.groupValues?.get(2)?.toIntOrNull() ?: 0
        return h to m
    }
}
