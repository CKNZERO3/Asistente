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

object IrisModelSelector {

    // Modelos activos 2026 con mayor cuota gratuita y menor latencia:
    // gemini-3.5-flash-lite -> conversación general y tareas ligeras
    // gemini-3.1-flash-lite -> alterno ligero de alta cuota
    // gemini-3.8-flash      -> razonamiento complejo / código
    // gemini-3.5-flash      -> alterno complejo
    const val MODELO_GENERAL = "gemini-3.5-flash-lite"
    const val MODELO_LIGERO = "gemini-3.5-flash-lite"
    const val MODELO_LIGERO_ALTERNO = "gemini-3.1-flash-lite"
    const val MODELO_AVANZADO = "gemini-3.8-flash"
    const val MODELO_AVANZADO_ALTERNO = "gemini-3.5-flash"

    private val modelosPermitidos = setOf(
        MODELO_GENERAL,
        MODELO_LIGERO,
        MODELO_LIGERO_ALTERNO,
        MODELO_AVANZADO,
        MODELO_AVANZADO_ALTERNO,
        "gemini-3.6-flash"
    )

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

    fun esModeloPermitido(modelo: String): Boolean =
        modelo in modelosPermitidos
}
