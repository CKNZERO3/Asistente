package com.miasistente.app.comandos

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.Month
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** El usuario pidió el clima; [ciudad] es null si no dijo de dónde. */
data class PeticionClima(val ciudad: String?)

/**
 * Respuestas que no necesitan ninguna IA: hora, fecha, cálculos y detección de preguntas
 * de clima. Funcionan sin internet y no gastan cuota de Gemini.
 */
class HabilidadesLocales(private val reloj: Clock = Clock.systemDefaultZone()) {

    private companion object {
        val ES: Locale = Locale.forLanguageTag("es")

        val CORTESIA_INICIAL = Regex(
            """^(?:(?:por favor|porfa|puedes|podrias|me puedes|me podrias|decirme|dime|dame|me dices|quiero saber|quisiera saber|necesito saber)\s+)+"""
        )
        val CORTESIA_FINAL = Regex("""\s+(?:por favor|porfa)$""")

        val HORA = Regex("""^(?:que hora (?:es|son)|la hora|hora actual)(?: actual| ahora| ahora mismo)?$""")
        val FECHA = Regex(
            """^(?:que dia es|que fecha es|cual es la fecha|la fecha|a cuantos estamos|en que dia estamos)(?: de hoy| hoy| actual)?$"""
        )

        val PREFIJO_CALCULO = Regex(
            """^(?:cuanto es|cuanto son|cuanto da|cuanto seria|calcula|calcular|resuelve|resolver|cual es el resultado de)\s+"""
        )
        val PORCENTAJE = Regex(
            """^(?:cuanto es )?(?:el )?(\d+(?:[.,]\d+)?)\s*(?:%|por ciento) de (\d+(?:[.,]\d+)?)$"""
        )
        val SOLO_EXPRESION = Regex("""^[0-9.+\-*/() ]+$""")
        val MILES = Regex("""(?<![\d.])\d{1,3}(?:\.\d{3})+(?![\d.])""")

        const val ARTICULO = """(?:(?:el|la)\s+)?"""
        val CLIMA_CON_CIUDAD = Regex(
            """^(?:(?:que|como|cual)\s+(?:es\s+)?(?:esta\s+)?)?${ARTICULO}(?:clima|tiempo|temperatura|pronostico)""" +
                """(?:\s+(?:que\s+)?(?:hace|hara|hay|va a hacer|es|esta))?(?:\s+(?:hoy|ahora|actualmente))?\s+(?:en|de|para)\s+(.+)$"""
        )
        val CLIMA_SIN_CIUDAD = Regex(
            """^(?:(?:que|como|cual)\s+(?:es\s+)?(?:esta\s+)?)?${ARTICULO}(?:clima|tiempo|temperatura|pronostico)""" +
                """(?:\s+(?:que\s+)?(?:hace|hara|hay))?(?:\s+(?:hoy|ahora|actualmente))?$"""
        )
        val LLUVIA = Regex("""^(?:va a llover|llovera|esta lloviendo|llueve)(?:\s+(?:hoy|ahora))?\s+en\s+(.+)$""")
        val CIUDAD_PREFIJO = Regex("""^(?:hoy|ahora|actualmente)\s+(?:en\s+)?""")
        val CIUDAD_SUFIJO = Regex("""\s+(?:hoy|ahora|actualmente)$""")
    }

    private fun limpiar(texto: String): String =
        normalizar(texto)
            .trim(' ', '.', ',', ';', ':', '!', '?', '¿', '¡')
            .replace(Regex("""\s+"""), " ")
            .replace(CORTESIA_FINAL, "")
            .replace(CORTESIA_INICIAL, "")
            .trim()

    /** Hora, fecha, cálculo o utilidad local (0 ms, sin red). Devuelve null si requiere IA. */
    fun responder(texto: String): String? {
        val t = limpiar(texto)
        if (t.isEmpty()) return null
        return hora(t)
            ?: fecha(t)
            ?: calculo(t)
            ?: conversionUnidades(t)
            ?: calculoFechas(t)
            ?: utilidadRapida(t)
    }

    /** Detecta preguntas de clima (de hoy). "mañana" se deja pasar a Gemini. */
    fun peticionClima(texto: String): PeticionClima? {
        val t = limpiar(texto)
        if (t.isEmpty() || Regex("""\bmanana\b""").containsMatchIn(t)) return null

        val ciudad = CLIMA_CON_CIUDAD.find(t)?.groupValues?.get(1)
            ?: LLUVIA.find(t)?.groupValues?.get(1)
        if (ciudad != null) {
            val limpia = ciudad.replace(CIUDAD_PREFIJO, "").replace(CIUDAD_SUFIJO, "").trim()
            return PeticionClima(limpia.ifEmpty { null })
        }
        return if (CLIMA_SIN_CIUDAD.matches(t)) PeticionClima(null) else null
    }

    // --- Hora y fecha ---------------------------------------------------------------------

    private fun hora(t: String): String? {
        if (!HORA.matches(t)) return null
        val ahora = ZonedDateTime.now(reloj)
        val h24 = ahora.hour
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        val periodo = when {
            h24 < 6 -> "de la madrugada"
            h24 < 12 -> "de la mañana"
            h24 < 19 -> "de la tarde"
            else -> "de la noche"
        }
        val minutos = ahora.minute.toString().padStart(2, '0')
        val inicio = if (h12 == 1) "Es la" else "Son las"
        return "$inicio $h12:$minutos $periodo."
    }

    private fun fecha(t: String): String? {
        if (!FECHA.matches(t)) return null
        val hoy = ZonedDateTime.now(reloj)
        val dia: DayOfWeek = hoy.dayOfWeek
        val mes: Month = hoy.month
        return "Hoy es ${dia.getDisplayName(TextStyle.FULL, ES)}, ${hoy.dayOfMonth} de " +
            "${mes.getDisplayName(TextStyle.FULL, ES)} de ${hoy.year}."
    }

    // --- Cálculos -------------------------------------------------------------------------

    private fun calculo(t: String): String? {
        PORCENTAJE.matchEntire(t)?.let { m ->
            val p = m.groupValues[1].replace(',', '.').toDouble()
            val base = m.groupValues[2].replace(',', '.').toDouble()
            return "El ${formatear(p)} % de ${formatear(base)} es ${formatear(p * base / 100)}."
        }

        val tienePrefijo = PREFIJO_CALCULO.containsMatchIn(t)
        var e = t.replace(PREFIJO_CALCULO, "")
        var hayPalabraOperador = false
        fun palabra(patron: String, simbolo: String) {
            val r = Regex(patron)
            if (r.containsMatchIn(e)) {
                hayPalabraOperador = true
                e = e.replace(r, " $simbolo ")
            }
        }
        palabra("""\b(?:multiplicado por|por)\b""", "*")
        palabra("""\b(?:dividido entre|dividido por|entre)\b""", "/")
        palabra("""\bmas\b""", "+")
        palabra("""\bmenos\b""", "-")
        e = e.replace(Regex("""(?<=\d)\s*x\s*(?=\d)"""), " * ")
        e = e.replace(MILES) { it.value.replace(".", "") }
        e = e.replace(Regex("""(?<=\d),(?=\d)"""), ".").trim()

        if (!SOLO_EXPRESION.matches(e)) return null
        val tieneOperadorSimbolo = e.any { it in "+*/" }
        if (!(tienePrefijo || hayPalabraOperador || tieneOperadorSimbolo)) return null

        return try {
            val valor = Evaluador(e).evaluar() ?: return null
            "El resultado es ${formatear(valor)}."
        } catch (_: ArithmeticException) {
            "No se puede dividir entre cero."
        }
    }

    // --- Conversiones físicas y digitales (offline) --------------------------------------

    private fun conversionUnidades(t: String): String? {
        val m = Regex(
            """^(?:cuantos?\s+|convierte\s+|convertir\s+|pasa\s+|pasar\s+)?""" +
                """(-?\d+(?:[.,]\d+)?)\s*(?:grados\s+)?""" +
                """(celsius|centigrados|c|fahrenheit|f|km|kilometros|millas|mi|metros|m|pies|ft|cm|centimetros|pulgadas|in|kg|kilos|kilogramos|libras|lb|gramos|g|onzas|oz|litros|l|galones|gal|gb|gigabytes|mb|megabytes|tb|terabytes)""" +
                """\s+(?:a|en)\s+(?:grados\s+)?""" +
                """(celsius|centigrados|c|fahrenheit|f|km|kilometros|millas|mi|metros|m|pies|ft|cm|centimetros|pulgadas|in|kg|kilos|kilogramos|libras|lb|gramos|g|onzas|oz|litros|l|galones|gal|gb|gigabytes|mb|megabytes|tb|terabytes)$"""
        ).matchEntire(t) ?: return null

        val valor = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val origen = normalizarUnidad(m.groupValues[2])
        val destino = normalizarUnidad(m.groupValues[3])
        if (origen == destino) return null

        val convertido: Double? = when (origen to destino) {
            "c" to "f" -> (valor * 9.0 / 5.0) + 32.0
            "f" to "c" -> (valor - 32.0) * 5.0 / 9.0
            "km" to "mi" -> valor * 0.621371
            "mi" to "km" -> valor * 1.609344
            "m" to "ft" -> valor * 3.28084
            "ft" to "m" -> valor * 0.3048
            "cm" to "in" -> valor / 2.54
            "in" to "cm" -> valor * 2.54
            "kg" to "lb" -> valor * 2.204623
            "lb" to "kg" -> valor * 0.453592
            "g" to "oz" -> valor * 0.035274
            "oz" to "g" -> valor * 28.349523
            "l" to "gal" -> valor * 0.264172
            "gal" to "l" -> valor * 3.785412
            "gb" to "mb" -> valor * 1024.0
            "mb" to "gb" -> valor / 1024.0
            "tb" to "gb" -> valor * 1024.0
            "gb" to "tb" -> valor / 1024.0
            else -> null
        }
        val res = convertido ?: return null
        return "${formatear(valor)} ${etiquetaUnidad(origen)} equivalen a ${formatear(res)} ${etiquetaUnidad(destino)}."
    }

    private fun normalizarUnidad(u: String): String = when (u) {
        "celsius", "centigrados", "c" -> "c"
        "fahrenheit", "f" -> "f"
        "km", "kilometros" -> "km"
        "millas", "mi" -> "mi"
        "metros", "m" -> "m"
        "pies", "ft" -> "ft"
        "cm", "centimetros" -> "cm"
        "pulgadas", "in" -> "in"
        "kg", "kilos", "kilogramos" -> "kg"
        "libras", "lb" -> "lb"
        "gramos", "g" -> "g"
        "onzas", "oz" -> "oz"
        "litros", "l" -> "l"
        "galones", "gal" -> "gal"
        "gb", "gigabytes" -> "gb"
        "mb", "megabytes" -> "mb"
        "tb", "terabytes" -> "tb"
        else -> u
    }

    private fun etiquetaUnidad(u: String): String = when (u) {
        "c" -> "°C"
        "f" -> "°F"
        "km" -> "km"
        "mi" -> "millas"
        "m" -> "m"
        "ft" -> "pies"
        "cm" -> "cm"
        "in" -> "pulgadas"
        "kg" -> "kg"
        "lb" -> "libras"
        "g" -> "g"
        "oz" -> "onzas"
        "l" -> "litros"
        "gal" -> "galones"
        "gb" -> "GB"
        "mb" -> "MB"
        "tb" -> "TB"
        else -> u
    }

    // --- Cálculo de fechas y horas relativas ---------------------------------------------

    private fun calculoFechas(t: String): String? {
        val ahora = ZonedDateTime.now(reloj)
        val hoy = ahora.toLocalDate()

        Regex("""^que hora (?:es|sera) en (\d{1,3})\s*(horas?|hrs?|h|minutos?|mins?|m)$""").matchEntire(t)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            val futuro = if (m.groupValues[2].startsWith("h")) ahora.plusHours(n) else ahora.plusMinutes(n)
            val h24 = futuro.hour
            val h12 = if (h24 % 12 == 0) 12 else h24 % 12
            val min = futuro.minute.toString().padStart(2, '0')
            val periodo = when {
                h24 < 6 -> "de la madrugada"
                h24 < 12 -> "de la mañana"
                h24 < 19 -> "de la tarde"
                else -> "de la noche"
            }
            return "Serán las $h12:$min $periodo."
        }

        Regex("""^cuantos dias faltan para (?:la |el )?(navidad|ano nuevo)$""").matchEntire(t)?.let { m ->
            val objetivo = if (m.groupValues[1] == "navidad") {
                val nav = hoy.withMonth(12).withDayOfMonth(25)
                if (nav.isBefore(hoy)) nav.plusYears(1) else nav
            } else {
                hoy.plusYears(1).withMonth(1).withDayOfMonth(1)
            }
            val dias = java.time.temporal.ChronoUnit.DAYS.between(hoy, objetivo)
            val nombre = if (m.groupValues[1] == "navidad") "Navidad" else "Año Nuevo"
            return if (dias == 0L) "¡Hoy es $nombre!" else "Faltan $dias días para $nombre."
        }

        return null
    }

    // --- Utilidades rápidas offline -------------------------------------------------------

    private fun utilidadRapida(t: String): String? {
        val rng = java.security.SecureRandom()
        if (Regex("""^(?:lanza|tira|echa)\s+(?:una\s+)?moneda$|^cara o (?:sello|cruz)$""").matches(t)) {
            return if (rng.nextBoolean()) "Salió cara." else "Salió sello."
        }
        if (Regex("""^(?:lanza|tira)\s+(?:un\s+)?dado$""").matches(t)) {
            return "Salió el ${rng.nextInt(6) + 1}."
        }
        Regex("""^(?:elige|dame|genera)\s+(?:un\s+)?numero(?:\s+aleatorio)?\s+entre\s+(\d+)\s+y\s+(\d+)$""").matchEntire(t)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return null
            val b = m.groupValues[2].toIntOrNull() ?: return null
            val min = minOf(a, b)
            val max = maxOf(a, b)
            if (max - min > 1_000_000) return null
            return "El número elegido es ${rng.nextInt(max - min + 1) + min}."
        }
        if (Regex("""^(?:genera|crea|dame)\s+(?:una\s+)?contrasena(?:\s+segura)?$""").matches(t)) {
            val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789@#\$%&*!"
            val pass = buildString(14) {
                repeat(14) { append(chars[rng.nextInt(chars.length)]) }
            }
            return "Contraseña generada localmente: $pass"
        }
        return null
    }

    private fun formatear(valor: Double): String {
        if (valor.isNaN() || valor.isInfinite()) throw ArithmeticException()
        return BigDecimal(valor).setScale(6, RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /** Analizador de + - * / y paréntesis. Devuelve null si la expresión no es válida. */
    private class Evaluador(private val s: String) {
        private var i = 0

        fun evaluar(): Double? = try {
            val v = expresion()
            saltar()
            if (i == s.length) v else null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun saltar() { while (i < s.length && s[i] == ' ') i++ }

        private fun expresion(): Double {
            var v = termino()
            while (true) {
                saltar()
                when (if (i < s.length) s[i] else ' ') {
                    '+' -> { i++; v += termino() }
                    '-' -> { i++; v -= termino() }
                    else -> return v
                }
            }
        }

        private fun termino(): Double {
            var v = factor()
            while (true) {
                saltar()
                when (if (i < s.length) s[i] else ' ') {
                    '*' -> { i++; v *= factor() }
                    '/' -> {
                        i++
                        val d = factor()
                        if (d == 0.0) throw ArithmeticException()
                        v /= d
                    }
                    else -> return v
                }
            }
        }

        private fun factor(): Double {
            saltar()
            require(i < s.length)
            return when (s[i]) {
                '-' -> { i++; -factor() }
                '+' -> { i++; factor() }
                '(' -> {
                    i++
                    val v = expresion()
                    saltar()
                    require(i < s.length && s[i] == ')')
                    i++
                    v
                }
                else -> numero()
            }
        }

        private fun numero(): Double {
            val inicio = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            require(i > inicio)
            return s.substring(inicio, i).toDouble() // NumberFormatException es IllegalArgumentException
        }
    }
}
