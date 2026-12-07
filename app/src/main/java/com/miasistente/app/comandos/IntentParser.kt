package com.miasistente.app.comandos

import java.text.Normalizer

sealed interface Intencion {
    data class CrearNota(val contenido: String) : Intencion
    data class AbrirAplicacion(val nombreApp: String) : Intencion
    data class CerrarAplicacion(val nombreApp: String, val forzar: Boolean = false) : Intencion
    data class ReproducirMusica(val consulta: String) : Intencion
    data class ControlSistema(val accion: String, val valor: String) : Intencion
    data class ConfigurarAlarma(val hora: Int, val minuto: Int, val etiqueta: String = "") : Intencion
    data class ConfigurarTemporizador(val segundos: Int, val etiqueta: String = "") : Intencion
    data class CancelarAlarmaTemporizador(val tipo: String, val etiqueta: String = "") : Intencion
    data class RedactarExterno(
        val app: String,
        val destinatario: String = "",
        val asunto: String = "",
        val texto: String = "",
        val enviar: Boolean = false
    ) : Intencion
    data class NavegarDestino(val destino: String) : Intencion
    data class LlamarContacto(val objetivo: String) : Intencion
    data class ConsultaIA(val pregunta: String) : Intencion
}

data class ResultadoComando(
    val exito: Boolean,
    val mensaje: String,
    val adjuntos: List<com.miasistente.app.ui.ChatAttachment> = emptyList()
)

private val MARCAS = Regex("\\p{Mn}+")

/** Minúsculas y sin acentos ("Cámara" → "camara"). */
internal fun normalizar(texto: String): String =
    Normalizer.normalize(texto, Normalizer.Form.NFD).replace(MARCAS, "").lowercase()

/**
 * Convierte una frase simple en una [Intencion] determinista (Nivel 0, 0 ms / 0 tokens).
 * Incluye guardia anti-secuestro: si detecta órdenes múltiples, conectores secuenciales
 * o pronombres enclíticos ambiguos ("apágala"), devuelve `null` en [parsearNivel0OrNull]
 * para delegar la frase completa al enrutador local/nube (Nivel 1).
 */
class IntentParser {

    private companion object {
        val CORTESIA = Regex("""^(?:(?:por favor|porfa|puedes|podrias|quiero|necesito|me puedes|me podrias)\s+)+""")
        val COLA = Regex("""\s+(?:por favor|porfa)$""", RegexOption.IGNORE_CASE)

        // Guardia anti-secuestro y desambiguación
        val CONECTORES_SECUENCIALES = Regex(
            """\b(?:y luego|y despues|despues|luego|por ultimo|ademas|tambien|a continuacion|seguidamente)\b"""
        )

        val PRONOMBRES_ENCLITICOS = Regex(
            """\b(?:apagala|apagalo|enciendela|enciendelo|prendela|prendelo|activala|activalo|desactivala|desactivalo|cierrala|cierralo|detenla|detenlo|pausala|pausalo|cancelala|cancelalo|borrala|borralo|enviala|envialo|mandala|mandalo)\b"""
        )

        val VERBOS_ACCION = Regex(
            """\b(?:crea|crear|pon|poner|inicia|iniciar|configura|configurar|programa|programar|enciende|encender|prende|prender|activa|activar|apaga|apagar|desactiva|desactivar|deten|detener|para|parar|pausa|pausar|reanuda|reanudar|anota|anotar|guarda|guardar|apunta|apuntar|abre|abrir|ejecuta|ejecutar|lanza|lanzar|cierra|cerrar|fuerza|forzar|envia|enviar|manda|mandar|escribe|escribir|redacta|redactar|llama|llamar|marca|marcar|navega|navegar|llevame|busca|buscar|sube|subir|baja|bajar|silencia|silenciar|cancela|cancelar|elimina|eliminar|quita|quitar)\b"""
        )

        // Controles simétricos de hardware y sistema
        val LINTERNA_ON = Regex("""^(?:(?:enciende|encender|prende|prender|activa|activar|pon|poner)\s+(?:la\s+|el\s+)?(?:linterna|flash|luz)|linterna\s+(?:on|encendida))$""")
        val LINTERNA_OFF = Regex("""^(?:(?:apaga|apagar|desactiva|desactivar|quita|quitar)\s+(?:la\s+|el\s+)?(?:linterna|flash|luz)|linterna\s+(?:off|apagada))$""")

        val TEMPORIZADOR = Regex(
            """^(?:(?:pon|poner|inicia|iniciar|configura|configurar|crea|crear|activa|activar)\s+(?:un\s+|una\s+)?)?(?:temporizador|cronometro|cuenta regresiva)\s+(?:de\s+|por\s+)?(.+)$"""
        )
        val CANCELAR_TEMPORIZADOR = Regex(
            """^(?:cancela|cancelar|deten|detener|apaga|apagar|para|parar|elimina|eliminar|desactiva|desactivar|quita|quitar)\s+(?:el\s+|la\s+|los\s+)?(?:temporizador(?:es)?|cronometro|cuenta regresiva)(?:\s+(?:de\s+|llamado\s+)?(.+))?$"""
        )

        val ALARMA = Regex(
            """^(?:(?:pon|poner|configura|configurar|crea|crear|programa|programar)\s+(?:una\s+|un\s+)?alarma|despiertame)\s+(?:a\s+las\s+|para\s+las\s+|a\s+la\s+|para\s+la\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm|de la manana|de la tarde|de la noche|de la madrugada)?(?:\s+(?:para|con etiqueta|llamada|de)\s+(.+))?$"""
        )
        val CANCELAR_ALARMA = Regex(
            """^(?:cancela|cancelar|desactiva|desactivar|apaga|apagar|elimina|eliminar|quita|quitar)\s+(?:la\s+|las\s+)?alarma(?:s)?(?:\s+(?:de\s+|llamada\s+)?(.+))?$"""
        )

        val BRILLO = Regex(
            """^(?:(sube|subir|aumenta|aumentar|baja|bajar|reduce|reducir|pon|poner|ajusta|ajustar)\s+(?:el\s+)?)?brillo(?:\s+(?:al?|en)\s+(\d{1,3})\s*%?)?$"""
        )

        val VOLUMEN = Regex(
            """^(?:(sube|subir|aumenta|aumentar|baja|bajar|reduce|reducir|pon|poner|ajusta|ajustar|silencia|silenciar|activa|activar)\s+(?:el\s+)?)?volumen(?:\s+(?:al?|en)\s+(\d{1,3})\s*%?)?$"""
        )

        val WIFI = Regex("""^(?:(enciende|encender|activa|activar|apaga|apagar|desactiva|desactivar|abre|abrir)\s+(?:el\s+)?)?wi-?fi$""")
        val BLUETOOTH = Regex("""^(?:(enciende|encender|activa|activar|apaga|apagar|desactiva|desactivar|abre|abrir)\s+(?:el\s+)?)?bluetooth$""")
        val NO_MOLESTAR = Regex("""^(?:(activa|activar|enciende|encender|pon|poner|desactiva|desactivar|apaga|apagar|quita|quitar)\s+(?:el\s+modo\s+)?)?no molestar$""")
        val BATERIA = Regex("""^(?:cual es el |que |dime el )?(?:nivel|porcentaje)\s+de\s+bateria$|^cuanta bateria (?:tengo|queda|hay)$""")

        val MULTIMEDIA_CONTROL = Regex(
            """^(pausa|pausar|deten|detener|para|parar|reanuda|reanudar|continua|continuar|siguiente|anterior)\s+(?:la\s+|el\s+)?(?:musica|cancion|reproduccion|multimedia|pista|audio|video)$"""
        )

        val FORZAR_CIERRE_APP = Regex(
            """^(?:fuerza(?:\s+el)?\s+cierre|forzar\s+(?:cierre|detencion)|deten\s+por\s+completo)\s+(?:de\s+|la\s+|el\s+)?(?:(?:aplicacion|app)\s+)?(.+)$"""
        )
        val CERRAR_APP = Regex(
            """^(?:cierra|cerrar|sal\s+de|salir\s+de|minimiza|minimizar)\b\s*(?:(?:la|el)\s+)?(?:(?:aplicacion|app)\s+)?(?:de\s+)?(.*)$"""
        )

        val NAVEGAR = Regex("""^(?:como llegar a|llevame a|navega(?:r)? (?:a|hasta)|ruta (?:a|hacia)|ir a)\s+(.+)$""")
        val LLAMAR = Regex("""^(?:llama|llamar|haz una llamada|marca)\s+(?:a|al)\s+(.+)$""")

        fun regla(patron: String, crear: (String) -> Intencion) = Regex(patron) to crear

        val REGLAS = listOf(
            regla("""^(?:abre(?:me)?|abrir|ejecuta(?:me)?|ejecutar|lanza)\b\s*(?:(?:la|el)\s+)?(?:(?:aplicacion|app)\s+)?(?:de\s+)?(.+)$""") {
                Intencion.AbrirAplicacion(it)
            },
            regla("""^(?:(?:pon|poner)(?:me)?(?!\s+(?:una |un |el |la )?(?:alarma|temporizador|cronometro|recordatorio|volumen|brillo|linterna|luz|modo)\b)|reproduce(?:me)?|reproducir|escuchar)\b\s*(?:(?:(?:la |el )?(?:musica|cancion|tema)|algo)\b\s*)?(?:de\s+)?(.*?)(?:\s+(?:en|con|usando)\s+musicolet)?\s*$""") {
                Intencion.ReproducirMusica(it)
            }
        )
    }

    /**
     * Evalúa únicamente reglas deterministas de Nivel 0.
     * Devuelve `null` si la frase contiene múltiples órdenes encadenadas, conectores
     * secuenciales, pronombres enclíticos ambiguos ("apágala") o requiere comprensión IA.
     */
    fun parsearNivel0OrNull(texto: String): Intencion? {
        val original = texto.trim()
        if (original.isEmpty()) return null

        val norm = normalizar(original)
        val base = if (original.length == norm.length) original else norm
        val k = CORTESIA.find(norm)?.value?.length ?: 0
        val cuerpo = limpiar(norm.substring(k)).replace(COLA, "").trim()
        val cuerpoOriginal = limpiar(base.substring(k)).replace(COLA, "").trim()

        // Guardia anti-secuestro: delegar frases compuestas o con pronombres ambiguos al enrutador
        if (esOrdenCompuestaOAmbigua(cuerpo)) {
            return null
        }

        ExtractorNota.analizar(original)?.let { peticion ->
            return Intencion.CrearNota(peticion.contenido)
        }

        // 1. Linterna (simétrica)
        if (LINTERNA_ON.matches(cuerpo)) return Intencion.ControlSistema("linterna", "encender")
        if (LINTERNA_OFF.matches(cuerpo)) return Intencion.ControlSistema("linterna", "apagar")

        // 2. Temporizador (iniciar / detener)
        CANCELAR_TEMPORIZADOR.find(cuerpo)?.let { m ->
            return Intencion.CancelarAlarmaTemporizador("temporizador", m.groupValues[1].trim())
        }
        TEMPORIZADOR.find(cuerpo)?.let { m ->
            parsearTemporizador(m.groupValues[1], cuerpoOriginal)?.let { return it }
        }

        // 3. Alarma (configurar / cancelar)
        CANCELAR_ALARMA.find(cuerpo)?.let { m ->
            return Intencion.CancelarAlarmaTemporizador("alarma", m.groupValues[1].trim())
        }
        ALARMA.find(cuerpo)?.let { m ->
            val horaRaw = m.groupValues[1].toIntOrNull()
            val minRaw = m.groupValues[2].toIntOrNull() ?: 0
            val periodo = m.groupValues[3]
            val etiqueta = m.groupValues[4].trim()
            if (horaRaw != null && horaRaw in 0..23 && minRaw in 0..59) {
                val hora24 = ajustarHora24(horaRaw, periodo)
                return Intencion.ConfigurarAlarma(hora24, minRaw, etiqueta)
            }
        }

        // 4. Controles simétricos de sistema (brillo, volumen, wifi, bluetooth, no molestar, multimedia, batería)
        BRILLO.find(cuerpo)?.let { m ->
            val accion = m.groupValues[1]
            val pct = m.groupValues[2]
            val valor = when {
                pct.isNotEmpty() -> pct
                accion.startsWith("sub") || accion.startsWith("aum") -> "subir"
                accion.startsWith("baj") || accion.startsWith("red") -> "bajar"
                else -> "consultar"
            }
            return Intencion.ControlSistema("brillo", valor)
        }

        VOLUMEN.find(cuerpo)?.let { m ->
            val accion = m.groupValues[1]
            val pct = m.groupValues[2]
            val valor = when {
                pct.isNotEmpty() -> pct
                accion.startsWith("sil") -> "silenciar"
                accion.startsWith("act") -> "encender"
                accion.startsWith("sub") || accion.startsWith("aum") -> "subir"
                accion.startsWith("baj") || accion.startsWith("red") -> "bajar"
                else -> "consultar"
            }
            return Intencion.ControlSistema("volumen", valor)
        }

        WIFI.find(cuerpo)?.let { m ->
            return Intencion.ControlSistema("wifi", normalizarAccionToggle(m.groupValues[1]))
        }

        BLUETOOTH.find(cuerpo)?.let { m ->
            return Intencion.ControlSistema("bluetooth", normalizarAccionToggle(m.groupValues[1]))
        }

        NO_MOLESTAR.find(cuerpo)?.let { m ->
            return Intencion.ControlSistema("no_molestar", normalizarAccionToggle(m.groupValues[1]))
        }

        MULTIMEDIA_CONTROL.find(cuerpo)?.let { m ->
            val verbo = m.groupValues[1]
            val valor = when {
                verbo.startsWith("paus") -> "pausar"
                verbo.startsWith("det") || verbo.startsWith("par") -> "detener"
                verbo.startsWith("rean") || verbo.startsWith("cont") -> "iniciar"
                verbo.startsWith("sig") -> "siguiente"
                verbo.startsWith("ant") -> "anterior"
                else -> "pausar"
            }
            return Intencion.ControlSistema("multimedia", valor)
        }

        if (BATERIA.matches(cuerpo)) {
            return Intencion.ControlSistema("bateria", "consultar")
        }

        // 5. Cierre / Forzar cierre de aplicaciones en 2 pasos
        FORZAR_CIERRE_APP.find(cuerpo)?.let { m ->
            val rango = m.groups[1]?.range
            val objetivo = if (rango != null && cuerpoOriginal.length >= rango.last + 1) {
                cuerpoOriginal.substring(rango.first, rango.last + 1).trim()
            } else {
                m.groupValues[1].trim()
            }
            if (objetivo.isNotEmpty()) return Intencion.CerrarAplicacion(objetivo, forzar = true)
        }

        CERRAR_APP.find(cuerpo)?.let { m ->
            val rango = m.groups[1]?.range
            val objetivo = if (rango != null && cuerpoOriginal.length >= rango.last + 1) {
                cuerpoOriginal.substring(rango.first, rango.last + 1).trim()
            } else {
                m.groupValues[1].trim()
            }
            val limpio = limpiar(objetivo)
            if (limpio.isEmpty() || limpio in setOf("esto", "esta app", "la app", "la aplicacion", "pantalla", "ventana")) {
                return Intencion.CerrarAplicacion("", forzar = false)
            }
            return Intencion.CerrarAplicacion(limpio, forzar = false)
        }

        // 6. Navegación y llamadas
        NAVEGAR.find(cuerpo)?.let { m ->
            val rango = m.groups[1]?.range
            val destino = if (rango != null && cuerpoOriginal.length >= rango.last + 1) {
                cuerpoOriginal.substring(rango.first, rango.last + 1).trim()
            } else {
                m.groupValues[1].trim()
            }
            if (destino.isNotEmpty()) return Intencion.NavegarDestino(destino)
        }

        LLAMAR.find(cuerpo)?.let { m ->
            val rango = m.groups[1]?.range
            val objetivo = if (rango != null && cuerpoOriginal.length >= rango.last + 1) {
                cuerpoOriginal.substring(rango.first, rango.last + 1).trim()
            } else {
                m.groupValues[1].trim()
            }
            if (objetivo.isNotEmpty()) return Intencion.LlamarContacto(objetivo)
        }

        // 7. Abrir apps y reproducir música
        for ((regla, crear) in REGLAS) {
            val r = regla.find(cuerpo)?.groups?.get(1)?.range ?: continue
            val extraido = if (cuerpoOriginal.length >= r.last + 1) {
                cuerpoOriginal.substring(r.first, r.last + 1)
            } else {
                cuerpo.substring(r.first, r.last + 1)
            }
            return crear(limpiar(limpiar(extraido).replace(COLA, "")))
        }

        return null
    }

    /** Compatibilidad directa: devuelve [Intencion.ConsultaIA] cuando Nivel 0 delega al enrutador. */
    fun parsear(texto: String): Intencion =
        parsearNivel0OrNull(texto) ?: Intencion.ConsultaIA(texto.trim())

    /**
     * Divide órdenes encadenadas simples cuando todas las partes son acciones locales
     * deterministas sin pronombres ambiguos ni conectores secuenciales complejos.
     */
    fun dividirOrdenesEncadenadas(texto: String): List<String> {
        val limpio = texto.trim()
        if (limpio.length !in 8..160) return listOf(limpio)
        val norm = normalizar(limpio)
        if (PRONOMBRES_ENCLITICOS.containsMatchIn(norm) || CONECTORES_SECUENCIALES.containsMatchIn(norm)) {
            return listOf(limpio)
        }
        if (ExtractorNota.analizar(limpio) != null || ComandosMemoria.interpretar(limpio) != null) {
            return listOf(limpio)
        }
        val segmentos = limpio
            .split(Regex("""(?i)(?:\s*,\s*|\s+y\s+)"""))
            .map { it.trim(' ', '.', ',', ';', '!', '?', '¿', '¡') }
            .filter { it.isNotEmpty() }

        if (segmentos.size !in 2..4) return listOf(limpio)
        val habilidades = HabilidadesLocales()
        val todasLocales = segmentos.all { seg ->
            habilidades.responder(seg) != null || parsearNivel0OrNull(seg) != null
        }
        return if (todasLocales) segmentos else listOf(limpio)
    }

    /**
     * Detecta si la instrucción contiene múltiples órdenes encadenadas, conectores secuenciales
     * o pronombres enclíticos ("apágala") que requieren contexto conversacional y enrutamiento IA.
     */
    internal fun esOrdenCompuestaOAmbigua(cuerpoNorm: String): Boolean {
        if (PRONOMBRES_ENCLITICOS.containsMatchIn(cuerpoNorm)) return true
        if (CONECTORES_SECUENCIALES.containsMatchIn(cuerpoNorm)) return true

        val cantidadVerbos = VERBOS_ACCION.findAll(cuerpoNorm).count()
        if (cantidadVerbos >= 2) return true

        if (cuerpoNorm.contains(',') && cantidadVerbos >= 1) return true
        if (Regex("""\s+y\s+""").containsMatchIn(cuerpoNorm) && cantidadVerbos >= 2) return true

        return false
    }

    private fun parsearTemporizador(restoNorm: String, cuerpoOriginal: String): Intencion.ConfigurarTemporizador? {
        val unidades = Regex("""(\d+)\s*(horas?|hrs?|h|minutos?|mins?|m|segundos?|segs?|s)\b""").findAll(restoNorm).toList()
        if (unidades.isEmpty()) return null

        var totalSegundos = 0
        for (u in unidades) {
            val cantidad = u.groupValues[1].toIntOrNull() ?: continue
            val unidad = u.groupValues[2]
            totalSegundos += when {
                unidad.startsWith("h") -> cantidad * 3600
                unidad.startsWith("m") -> cantidad * 60
                else -> cantidad
            }
        }
        if (totalSegundos <= 0) return null

        val finTiempo = unidades.last().range.last + 1
        val colaNorm = if (finTiempo < restoNorm.length) restoNorm.substring(finTiempo).trim() else ""
        val prefijoEtiqueta = Regex("""^(?:y\s+)?(?:para\s+(?:el\s+|la\s+|los\s+|las\s+)?|de\s+|llamado\s+|etiqueta\s+)""")
        val etiquetaNorm = colaNorm.replace(prefijoEtiqueta, "").trim()

        val etiquetaFinal = if (etiquetaNorm.isNotEmpty()) {
            val idx = normalizar(cuerpoOriginal).lastIndexOf(etiquetaNorm)
            if (idx >= 0 && idx + etiquetaNorm.length <= cuerpoOriginal.length) {
                cuerpoOriginal.substring(idx, idx + etiquetaNorm.length).trim()
            } else {
                etiquetaNorm
            }
        } else {
            ""
        }

        return Intencion.ConfigurarTemporizador(totalSegundos, etiquetaFinal)
    }

    private fun ajustarHora24(hora: Int, periodo: String): Int = when {
        periodo.contains("tarde") || periodo.contains("noche") || periodo == "pm" ->
            if (hora < 12) hora + 12 else hora
        periodo.contains("madrugada") || periodo == "am" ->
            if (hora == 12) 0 else hora
        else -> hora
    }

    private fun normalizarAccionToggle(verbo: String): String = when {
        verbo.startsWith("apag") || verbo.startsWith("desact") || verbo.startsWith("quit") -> "apagar"
        verbo.startsWith("enc") || verbo.startsWith("act") || verbo.startsWith("pon") -> "encender"
        else -> "abrir"
    }

    private fun limpiar(s: String) = s.trim(' ', '.', ',', ';', ':', '!', '?', '¿', '¡')
}
