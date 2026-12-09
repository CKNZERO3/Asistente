package com.miasistente.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Paleta de tokens base de Iris alineada con la identidad oficial y acentos azul/morado neón discretos. */
object Paleta {
    val Fondo = Color(0xFF080C21)
    val FondoAmoled = Color(0xFF000000)
    val Tarjeta = Color(0xFF1D1B36)
    val TarjetaAlta = Color(0xFF262144)
    val Contorno = Color(0x26FFFFFF)

    val Texto = Color(0xFFF4F0FF)
    val TextoSuave = Color(0xFFB4A9D1)

    val Primario = Color(0xFFA78BFA)
    val SobrePrimario = Color(0xFFFFFFFF)

    val Verde = Color(0xFF84E9A5)
    val Rojo = Color(0xFFFF696C)
    val Ambar = Color(0xFFFFAD62)
    val Azul = Color(0xFF5B8DEF)
    val Morado = Color(0xFF8056E8)
}

/** Tema Material 3 unificado de Iris (soporta Oscuro oficial, Negro AMOLED y Claro). */
@Composable
fun AsistenteTema(
    darkTheme: Boolean = true,
    amoledMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = Paleta.Primario,
            onPrimary = Paleta.SobrePrimario,
            secondary = Paleta.Azul,
            background = if (amoledMode) Paleta.FondoAmoled else Paleta.Fondo,
            onBackground = Paleta.Texto,
            surface = if (amoledMode) Color(0xFF101018) else Paleta.Tarjeta,
            onSurface = Paleta.Texto,
            surfaceVariant = if (amoledMode) Color(0xFF181926) else Paleta.TarjetaAlta,
            onSurfaceVariant = Paleta.TextoSuave,
            outline = Paleta.Contorno,
            error = Paleta.Rojo
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF7B4FE0),
            onPrimary = Color.White,
            secondary = Color(0xFF3A6CE0),
            background = Color(0xFFF8F6FF),
            onBackground = Color(0xFF1C1638),
            surface = Color.White,
            onSurface = Color(0xFF1C1638),
            surfaceVariant = Color(0xFFF2EEFD),
            onSurfaceVariant = Color(0xFF6E6491),
            outline = Color(0x221C1638),
            error = Color(0xFFD93848)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = IrisTypography,
        content = content
    )
}
