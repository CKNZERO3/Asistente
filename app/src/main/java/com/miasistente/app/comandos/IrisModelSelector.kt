package com.miasistente.app.comandos

data class SeleccionModelo(
    val modelo: String,
    val categoria: CategoriaTarea,
    val motivo: String
)

enum class CategoriaTarea {
    LIGERA,
    GENERAL,
    COMPLEJA
}

data class PeticionDocumento(
    val titulo: String,
    val formato: String,
    val tema: String
)

/** Ruta de nube que decide `gemini-decision-1` (o, si falla, una heurística local). */
enum class RutaNube(val etiquetaDecision: String) {
    BUSQUEDA_ACTUAL("busqueda_actual"),
    RAZONAMIENTO_COMPLEJO("razonamiento_complejo"),
    CONVERSACION_GENERAL("conversacion_general");

    companion object {
        fun desdeEtiqueta(etiqueta: String?): RutaNube? =
            entries.firstOrNull { it.etiquetaDecision == etiqueta }
    }
}

/** Un modelo de la cadena de respaldo. [conBusqueda] solo se respeta con [IrisModelSelector.MODELO_BUSQUEDA]. */
data class CandidatoNube(
    val modelo: String,
    val conBusqueda: Boolean = false
)

object IrisModelSelector {

    // Modelos activos con cuota gratuita (cuenta de Google AI Studio). RPM · TPM · RPD:
    //   gemini-decision-1      200 RPM · 50K TPM  · 10.000 RPD  (enrutador, 0 tokens de salida)
    //   gemini-3.5-flash-lite   15 RPM · 250K TPM · 500 RPD     (conversación general)
    //   gemini-3.1-flash-lite   15 RPM · 250K TPM · 500 RPD     (respaldo rápido)
    //   gemini-4-hydrogen        5 RPM · 250K TPM · 20 RPD      (razonamiento avanzado)
    //   gemini-3.8-flash         5 RPM · 250K TPM · 20 RPD      (razonamiento avanzado / código)
    //   gemini-3.6-flash         5 RPM · 250K TPM · 20 RPD      (respaldo avanzado)
    //   gemini-2.5-flash-lite   10 RPM · 250K TPM · 20 RPD      (ÚNICO con búsqueda web de Google)
    //   gemma-4-26b-a4b-it      30 RPM · 16K TPM  · 14.400 RPD  (respaldo masivo)
    //   gemma-4-31b-it          30 RPM · 16K TPM  · 14.400 RPD  (respaldo masivo, tareas complejas)
    const val MODELO_DECISION = "gemini-decision-1"
    const val MODELO_AUTO = "auto"

    const val MODELO_GENERAL = "gemini-3.5-flash-lite"
    const val MODELO_LIGERO = "gemini-3.5-flash-lite"
    const val MODELO_LIGERO_ALTERNO = "gemini-3.1-flash-lite"
    const val MODELO_AVANZADO = "gemini-3.8-flash"
    const val MODELO_AVANZADO_ALTERNO = "gemini-4-hydrogen"
    const val MODELO_AVANZADO_RESPALDO = "gemini-3.6-flash"
    const val MODELO_BUSQUEDA = "gemini-2.5-flash-lite"
    const val MODELO_MASIVO = "gemma-4-26b-a4b-it"
    const val MODELO_MASIVO_COMPLEJO = "gemma-4-31b-it"

    /** Modelos de texto permitidos para `generateContent`. Nunca incluye modelos con cuota 0 / 0. */
    private val modelosPermitidos = setOf(
        MODELO_GENERAL,
        MODELO_LIGERO_ALTERNO,
        MODELO_AVANZADO,
        MODELO_AVANZADO_ALTERNO,
        MODELO_AVANZADO_RESPALDO,
        MODELO_BUSQUEDA,
        MODELO_MASIVO,
        MODELO_MASIVO_COMPLEJO
    )

    /** Cuota gratuita 0 / 0 en la cuenta: PROHIBIDO usarlos. */
    val modelosSinCuota: Set<String> = setOf(
        "gemini-2.5-flash",
        "gemini-3.1-pro",
        "gemini-2-flash",
        "gemini-4-neon",
        "gemini-4-carbon",
        "gemini-4-argon"
    )

    // --- Enrutamiento con gemini-decision-1 -------------------------------------------------

    /** Con menos confianza que esto se evita gastar los modelos de cuota escasa (20 RPD). */
    const val UMBRAL_CONFIANZA_RUTA = 0.5

    const val INSTRUCCION_DECISION =
        "Clasifica lo que necesita el usuario en su último mensaje para elegir el modelo de IA adecuado."

    /** Criterios de la pregunta `choice` enviada a `gemini-decision-1` (claves en minúsculas). */
    val CRITERIOS_DECISION: Map<String, String> = linkedMapOf(
        RutaNube.BUSQUEDA_ACTUAL.etiquetaDecision to
            "Necesita datos actuales o en tiempo real de internet: noticias, resultados deportivos, " +
            "precios o cotizaciones, clima, eventos o personas de actualidad.",
        RutaNube.RAZONAMIENTO_COMPLEJO.etiquetaDecision to
            "Programación, depuración, arquitectura de software, análisis profundo, comparativas " +
            "técnicas o problemas de varios pasos.",
        RutaNube.CONVERSACION_GENERAL.etiquetaDecision to
            "Preguntas generales, redacción, resúmenes, traducciones, saludos o charla casual."
    )

    fun esModeloAutomatico(modelo: String): Boolean =
        modelo == MODELO_AUTO || modelo == MODELO_DECISION

    /** REGLA CRÍTICA: `google_search` solo existe (1.500 RPD) en gemini-2.5-flash-lite. */
    fun admiteBusquedaWeb(modelo: String): Boolean = modelo == MODELO_BUSQUEDA

    /** Cadena de modelos para una ruta. Sin permiso de búsqueda, la búsqueda actual pasa a charla general. */
    fun candidatosNube(ruta: RutaNube, busquedaPermitida: Boolean): List<CandidatoNube> {
        val rutaEfectiva =
            if (ruta == RutaNube.BUSQUEDA_ACTUAL && !busquedaPermitida) RutaNube.CONVERSACION_GENERAL else ruta
        return when (rutaEfectiva) {
            RutaNube.BUSQUEDA_ACTUAL -> listOf(
                CandidatoNube(MODELO_BUSQUEDA, conBusqueda = true),
                CandidatoNube(MODELO_GENERAL),
                CandidatoNube(MODELO_LIGERO_ALTERNO)
            )
            RutaNube.RAZONAMIENTO_COMPLEJO -> listOf(
                CandidatoNube(MODELO_AVANZADO),
                CandidatoNube(MODELO_AVANZADO_ALTERNO),
                CandidatoNube(MODELO_AVANZADO_RESPALDO),
                CandidatoNube(MODELO_MASIVO_COMPLEJO),
                CandidatoNube(MODELO_GENERAL)
            )
            RutaNube.CONVERSACION_GENERAL -> listOf(
                CandidatoNube(MODELO_GENERAL),
                CandidatoNube(MODELO_LIGERO_ALTERNO),
                CandidatoNube(MODELO_MASIVO)
            )
        }
    }

    /** Modelo elegido a mano: ese primero y, si falla, el resto de su cadena. */
    fun candidatosParaModelo(modelo: String, busquedaPermitida: Boolean): List<CandidatoNube> {
        val cadena = when {
            modelo == MODELO_BUSQUEDA -> candidatosNube(RutaNube.BUSQUEDA_ACTUAL, busquedaPermitida = true)
            modelo in setOf(MODELO_AVANZADO, MODELO_AVANZADO_ALTERNO, MODELO_AVANZADO_RESPALDO, MODELO_MASIVO_COMPLEJO) ->
                candidatosNube(RutaNube.RAZONAMIENTO_COMPLEJO, busquedaPermitida)
            else -> candidatosNube(RutaNube.CONVERSACION_GENERAL, busquedaPermitida)
        }
        val propio = cadena.firstOrNull { it.modelo == modelo } ?: CandidatoNube(modelo)
        val resto = cadena.filter { it.modelo != modelo }
        return (listOf(propio) + resto).map {
            it.copy(conBusqueda = it.conBusqueda && busquedaPermitida && admiteBusquedaWeb(it.modelo))
        }
    }

    /** Clasificación local de respaldo cuando `gemini-decision-1` no responde. */
    fun clasificarLocal(pregunta: String): RutaNube = when {
        requiereTiempoReal(pregunta) -> RutaNube.BUSQUEDA_ACTUAL
        seleccionar(pregunta).categoria == CategoriaTarea.COMPLEJA -> RutaNube.RAZONAMIENTO_COMPLEJO
        else -> RutaNube.CONVERSACION_GENERAL
    }

    private const val MAX_CARACTERES_TAREA_LIGERA = 1_500

    private val tareasComplejas = Regex(
        """\b(investiga|investigar|investigacion|analiza|analizar|compara|comparar|desarrolla|desarrollar|programa|programar|depura|depurar|arquitectura|disena|planifica|planificar|estrategia|complejo|detalladamente|implementa|implementar|construye|construir|automatiza|automatizar|multi(etapa|paso)|varias etapas|multiples fuentes|informe tecnico|paso a paso)\b"""
    )

    private val tareasLigeras = Regex(
        """\b(resume|resumir|resumen|traduce|traducir|traduccion|corrige|corregir|correccion|extrae|extraer|clasifica|clasificar|reformula|reescribe|simplifica|simplificar|sinonimo|sinonimos|antonimo|antonimos|ortografia)\b|""" +
            """\b(como se dice|en ingles|en espanol|en frances|en portugues|en italiano|en aleman)\b"""
    )

    private const val MAX_CARACTERES_GENERACION = 500

    private val saludos = Regex(
        """^(?:hola|hey|buenas|buenos dias|buenas tardes|buenas noches|gracias|muchas gracias|adios|chao|hasta luego|que tal|como estas|como te va|quien eres|como te llamas)(?:,? iris)?$"""
    )

    private val escrituraCreativa = Regex(
        """^(?:escribe|escribeme|redacta|redactame|genera|generame|inventa|inventame|compon|componme|crea|creame|sugiere|sugiereme|cuentame|dame)\b.*""" +
            """\b(poema|poesia|cuento|chiste|mensaje|correo|email|carta|frase|frases|slogan|saludo|idea|ideas|parrafo|cancion)\b"""
    )

    fun seleccionar(pregunta: String): SeleccionModelo {
        val texto = normalizar(pregunta.trim())

        if (texto.isNotBlank() && tareasComplejas.containsMatchIn(texto)) {
            return SeleccionModelo(
                modelo = MODELO_AVANZADO,
                categoria = CategoriaTarea.COMPLEJA,
                motivo = "La solicitud requiere razonamiento o varios pasos."
            )
        }

        if (
            texto.isNotBlank() &&
            pregunta.length <= MAX_CARACTERES_TAREA_LIGERA &&
            tareasLigeras.containsMatchIn(texto)
        ) {
            return SeleccionModelo(
                modelo = MODELO_LIGERO,
                categoria = CategoriaTarea.LIGERA,
                motivo = "La solicitud es una transformación o consulta breve."
            )
        }

        val sinSignos = texto.trim(' ', '.', ',', ';', ':', '!', '?', '¿', '¡')
        if (
            sinSignos.isNotBlank() &&
            (saludos.matches(sinSignos) ||
                (sinSignos.length <= MAX_CARACTERES_GENERACION && escrituraCreativa.containsMatchIn(sinSignos)))
        ) {
            return SeleccionModelo(
                modelo = MODELO_LIGERO,
                categoria = CategoriaTarea.LIGERA,
                motivo = "Saludo o escritura creativa corta."
            )
        }

        return SeleccionModelo(
            modelo = MODELO_GENERAL,
            categoria = CategoriaTarea.GENERAL,
            motivo = "La solicitud corresponde al uso conversacional general."
        )
    }

    private val tiempoReal = Regex(
        """\b(noticia|noticias|ultima hora|ultimas noticias|titulares|actualidad|en este momento|actualmente|""" +
            """resultado del partido|resultados del partido|resultados de|marcador|quien gano|quien va ganando|gano el|partido de|""" +
            """partidos de|juego de los|liga|campeonato|mundial|copa america|champions|nba|nfl|mlb|formula 1|f1|torneo|""" +
            """clasificacion|tabla de posiciones|precio del|precio de la|precios de|cotizacion|dolar hoy|tasa del dolar|""" +
            """bitcoin|bolsa de valores|acciones de|estreno|estrenos|lanzamiento|elecciones|presidente actual|""" +
            """quien es el actual|quien es la actual|cuantos anos tiene|que edad tiene|esta vivo|murio|fallecio|""" +
            """se caso|novia de|novio de|esposa de|esposo de|ultimo descubrimiento|nuevo descubrimiento|descubrieron|""" +
            """estudio reciente|ultima version|trafico|pronostico|busca en internet|buscar en internet|busca en la web|buscar en la web)\b"""
    )

    private val peticionDocRegex = Regex(
        """^(?:por favor\s+|puedes\s+|podrias\s+)?(?:crea|crear|creame|genera|generame|haz|hazme|exporta|exportar|prepara|preparame|redacta|redactame)\s+""" +
            """(?:un\s+|una\s+|el\s+|la\s+)?(?:archivo\s+|documento\s+)?(pdf|txt|texto|md|markdown)\b""" +
            """(?:\s+(?:llamado|titulado)\s+["«]?([^"»]+?)["»]?)?""" +
            """(?:\s+(?:sobre|de|acerca de|con)\s+(.+))?$"""
    )

    /** Detecta si el usuario pide generar y exportar un documento descargable (.pdf, .txt, .md). */
    fun detectarPeticionDocumento(pregunta: String): PeticionDocumento? {
        val norm = normalizar(pregunta.trim()).trim(' ', '.', '!', '?', '¿', '¡')
        val m = peticionDocRegex.find(norm) ?: return null
        val fmtRaw = m.groupValues[1].trim()
        val formato = when (fmtRaw) {
            "txt", "texto" -> "txt"
            "md", "markdown" -> "md"
            else -> "pdf"
        }
        val tema = m.groupValues[3].trim().ifBlank { pregunta.trim() }
        val titulo = m.groupValues[2].trim()
            .ifBlank { tema.take(42).trim() }
            .replaceFirstChar { it.uppercase() }
            .ifBlank { "Documento_Iris" }
        return PeticionDocumento(titulo = titulo, formato = formato, tema = tema)
    }

    /** La pregunta necesita datos actuales de internet (noticias, deportes, precios, celebridades…). */
    fun requiereTiempoReal(pregunta: String): Boolean =
        tiempoReal.containsMatchIn(normalizar(pregunta))

    /** Modelo de texto con cuota gratuita activa. Los de cuota 0 / 0 y "auto" devuelven false. */
    fun esModeloPermitido(modelo: String): Boolean =
        modelo in modelosPermitidos && modelo !in modelosSinCuota
}
