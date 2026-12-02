package com.miasistente.app.comandos

import java.text.Normalizer

sealed interface Intencion {
    data class CrearNota(val contenido: String) : Intencion
    data class AbrirAplicacion(val nombreApp: String) : Intencion
    data class ReproducirMusica(val consulta: String) : Intencion
    data class ControlSistema(val accion: String, val valor: String) : Intencion
    data class ConfigurarAlarma(val hora: Int, val minuto: Int, val etiqueta: String = "") : Intencion
    data class ConfigurarTemporizador(val segundos: Int, val etiqueta: String = "") : Intencion
    data class NavegarDestino(val destino: String) : Intencion
    data class LlamarContacto(val objetivo: String) : Intencion
    data class GenerarDocumento(
        val titulo: String,
        val contenido: String,
        val formato: String = "pdf"
    ) : Intencion
    data class ConsultaIA(val pregunta: String) : Intencion
}

data class ResultadoComando(
    val exito: Boolean,
    val mensaje: String,
    val adjuntos: List<com.miasistente.app.ui.ChatAttachment> = emptyList()
)

private val MARCAS = Regex("""\p{Mn}+""")

/** Minúsculas y sin acentos ("Cámara" → "camara"). */
internal fun normalizar(texto: String): String =
    Normalizer.normalize(texto, Normalizer.Form.NFD).replace(MARCAS, "").lowercase()

/** Convierte una frase en una [Intencion]. Lo que no encaje con un comando local va a IA. */
class IntentParser {

    private companion object {
        val CORTESIA = Regex("""^(?:(?:por favor|porfa|puedes|podrias|quiero|necesito|me puedes|me podrias)\s+)+""")
        val COLA = Regex("""\s+(?:por favor|porfa)$""", RegexOption.IGNORE_CASE)

        val LINTERNA_ON = Regex("""^(?:(?:enciende|encender|prende|prender|activa|activar|pon|poner)\s+(?:la\s+|el\s+)?(?:linterna|flash|luz)|linterna\s+(?:on|encendida))$""")
        val LINTERNA_OFF = Regex("""^(?:(?:apaga|apagar|desactiva|desactivar|quita|quitar)\s+(?:la\s+|el\s+)?(?:linterna|flash|luz)|linterna\s+(?:off|apagada))$""")

        val TEMPORIZADOR = Regex(
            """^(?:(?:pon|poner|inicia|iniciar|configura|configurar|crea|crear|activa|activar)\s+(?:un\s+|una\s+)?)?(?:temporizador|cronometro|cuenta regresiva)\s+(?:de\s+|por\s+)?(.+)$"""
        )

        val ALARMA = Regex(
            """^(?:(?:pon|poner|configura|configurar|crea|crear|programa|programar)\s+(?:una\s+|un\s+)?alarma|despiertame)\s+(?:a\s+las\s+|para\s+las\s+|a\s+la\s+|para\s+la\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm|de la manana|de la tarde|de la noche|de la madrugada)?(?:\s+(?:para|con etiqueta|llamada|de)\s+(.+))?$"""
        )

        val BRILLO = Regex(
            """^(?:(sube|subir|aumenta|aumentar|baja|bajar|reduce|reducir|pon|poner|ajusta|ajustar)\s+(?:el\s+)?)?brillo(?:\s+(?:al?|en)\s+(\d{1,3})\s*%?)?$"""
        )

        val VOLUMEN = Regex(
            """^(?:(sube|subir|aumenta|aumentar|baja|bajar|reduce|reducir|pon|poner|ajusta|ajustar|silencia|silenciar)\s+(?:el\s+)?)?volumen(?:\s+(?:al?|en)\s+(\d{1,3})\s*%?)?$"""
        )

        val WIFI = Regex("""^(?:(enciende|encender|activa|activar|apaga|apagar|desactiva|desactivar|abre|abrir)\s+(?:el\s+)?)?wi-?fi$""")
        val BLUETOOTH = Regex("""^(?:(enciende|encender|activa|activar|apaga|apagar|desactiva|desactivar|abre|abrir)\s+(?:el\s+)?)?bluetooth$""")
        val NO_MOLESTAR = Regex("""^(?:(activa|activar|enciende|encender|pon|poner|desactiva|desactivar|apaga|apagar|quita|quitar)\s+(?:el\s+modo\s+)?)?no molestar$""")
        val BATERIA = Regex("""^(?:cual es el |que |dime el )?(?:nivel|porcentaje)\s+de\s+bateria$|^cuanta bateria (?:tengo|queda|hay)$""")

        val MULTIMEDIA = Regex(
            """^(?:(pausa|pausar|deten|detener|para|parar|reanuda|reanudar|continua|continuar|siguiente|anterior|salta|saltar)\s+(?:la\s+)?(?:musica|cancion|pista|reproduccion)|(?:siguiente|anterior)\s+(?:cancion|pista)|pausa\s+la\s+musica|reanuda\s+la\s+musica)$"""
        )
        val MEMORIA_RAM = Regex("""^(?:cuanta\s+(?:memoria\s+)?ram\s+(?:tengo|queda|hay|libre)|estado\s+de\s+(?:la\s+)?ram)$""")
        val ALMACENAMIENTO = Regex("""^(?:cuanto\s+(?:espacio|almacenamiento)\s+(?:tengo|queda|hay|libre)|espacio\s+disponible)$""")

        val NAVEGAR = Regex("""^(?:como llegar a|llevame a|navega(?:r)? (?:a|hasta)|ruta (?:a|hacia)|ir a)\s+(.+)$""")
        val LLAMAR = Regex("""^(?:llama|llamar|haz una llamada|marca)\s+(?:a|al)\s+(.+)$""")

        fun regla(patron: String, crear: (String) -> Intencion) = Regex(patron) to crear

        val REGLAS = listOf(
            regla("""^(?:abre(?:me)?|abrir|ejecuta(?:me)?|ejecutar|lanza) \s*(?:(?:la|el)\s+)?(?:(?:aplicacion|app)\s+)?(?:de\s+)?(.+)$""") {
                Intencion.AbrirAplicacion(it)
            },
            regla("""^(?:(?:pon|poner)(?:me)?(?!\s+(?:una |un |el |la )?(?:alarma|temporizador|cronometro|recordatorio|volumen|brillo|linterna|luz|modo) )|reproduce(?:me)?|reproducir|escuchar) \s*(?:(?:(?:la |el )?(?:musica|cancion|tema)|algo) \s*)?(?:de\s+)?(.*?)(?:\s+(?:en|con|usando)\s+musicolet)?\s*$""") {
                Intencion.ReproducirMusica(it)
            }
        )
    }

    fun parsear(texto: String): Intencion {
        val original = texto.trim()

        ExtractorNota.analizar(original)?.let { peticion ->
            return Intencion.CrearNota(peticion.contenido)
        }

        val norm = normalizar(original)
        val base = if (original.length == norm.length) original else norm
        val k = CORTESIA.find(norm)?.value?.length ?: 0
        val cuerpo = limpiar(norm.substring(k)).replace(COLA, "").trim()
        val cuerpoOriginal = limpiar(base.substring(k)).replace(COLA, "").trim()

        // 1. Linterna
        if (LINTERNA_ON.matches(cuerpo)) return Intencion.ControlSistema("linterna", "encender")
        if (LINTERNA_OFF.matches(cuerpo)) return Intencion.ControlSistema("linterna", "apagar")

        // 2. Temporizador ("pon un temporizador de 10 minutos para el café")
        TEMPORIZADOR.find(cuerpo)?.let { m ->
            parsearTemporizador(m.groupValues[1], cuerpoOriginal)?.let { return it }
        }

        // 3. Alarma ("pon una alarma a las 7:30 para trabajar")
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

        // 4. Controles de sistema (brillo, volumen, wifi, bluetooth, no molestar, batería)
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
                accion.startsWith("sil") -> "0"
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

        if (BATERIA.matches(cuerpo)) {
            return Intencion.ControlSistema("bateria", "consultar")
        }

        MULTIMEDIA.find(cuerpo)?.let { m ->
            val v = m.groupValues[1]
            val accionMedia = when {
                v.startsWith("paus") || v.startsWith("deten") || v.startsWith("par") -> "pausar"
                v.startsWith("reanud") || v.startsWith("contin") -> "reproducir"
                cuerpo.contains("siguiente") || v.startsWith("salt") -> "siguiente"
                cuerpo.contains("anterior") -> "anterior"
                else -> "pausar"
            }
            return Intencion.ControlSistema("multimedia", accionMedia)
        }

        if (MEMORIA_RAM.matches(cuerpo)) return Intencion.ControlSistema("memoria_ram", "consultar")
        if (ALMACENAMIENTO.matches(cuerpo)) return Intencion.ControlSistema("almacenamiento", "consultar")

        // 5. Navegación y llamadas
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

        // 6. Abrir apps y reproducir música
        for ((regla, crear) in REGLAS) {
            val r = regla.find(cuerpo)?.groups?.get(1)?.range ?: continue
            val extraido = if (cuerpoOriginal.length >= r.last + 1) {
                cuerpoOriginal.substring(r.first, r.last + 1)
            } else {
                cuerpo.substring(r.first, r.last + 1)
            }
            return crear(limpiar(limpiar(extraido).replace(COLA, "")))
        }

        return Intencion.ConsultaIA(original)
    }

    fun dividirOrdenesEncadenadas(texto: String): List<String> {
        val limpio = texto.trim()
        if (limpio.length !in 8..160) return listOf(limpio)
        if (ExtractorNota.analizar(limpio) != null || ComandosMemoria.interpretar(limpio) != null) {
            return listOf(limpio)
        }
        val segmentos = limpio
            .split(Regex("""(?i)(?:\s*,\s*|\s+(?:y\s+tambien|y\s+luego|y\s+despues|luego|despues|y)\s+)"""))
            .map { it.trim(' ', '.', ',', ';', '!', '?', '¿', '¡') }
            .filter { it.isNotEmpty() }

        if (segmentos.size !in 2..4) return listOf(limpio)
        val habilidades = HabilidadesLocales()
        val todasLocales = segmentos.all { seg ->
            habilidades.responder(seg) != null || parsear(seg) !is Intencion.ConsultaIA
        }
        return if (todasLocales) segmentos else listOf(limpio)
    }

    private fun parsearTemporizador(restoNorm: String, cuerpoOriginal: String): Intencion.ConfigurarTemporizador? {
        val unidades = Regex("""(\d+)\s*(horas?|hrs?|h|minutos?|mins?|m|segundos?|segs?|s) """).findAll(restoNorm).toList()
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

        // Recuperar acentos del texto original si existen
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
