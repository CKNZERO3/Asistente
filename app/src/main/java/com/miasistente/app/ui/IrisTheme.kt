package com.miasistente.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
class IrisPalette(
    val isDark: Boolean,
    val background: Brush,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val card: Color,
    val outline: Color,
    val composer: Brush,
    val assistantBubble: Color,
    val scrim: Color,
    val isAmoled: Boolean = false,
    val surfaceElevated: Color = card,
    val neonBlue: Color = Color(0xFF5B8DEF),
    val neonPurple: Color = Color(0xFF8056E8),
    val userBubbleBrush: Brush = IrisAccentGradient,
    val headerGlass: Color = if (isDark) Color(0xFF0A0E24) else Color(0xFFF8F6FF)
)

/** Degradado espectral oficial de 8 paradas reservado para el isotipo y micro-detalles activos. */
val IrisSpectrumColors: List<Color> = listOf(
    Color(0xFFFF696C),
    Color(0xFFFFAD62),
    Color(0xFFF8E983),
    Color(0xFF84E9A5),
    Color(0xFF76E7EE),
    Color(0xFF7B9EFF),
    Color(0xFFBE8DFA),
    Color(0xFFEEA0E3)
)

val IrisSpectrumBrush: Brush = Brush.linearGradient(colors = IrisSpectrumColors)

val IrisAccentGradient: Brush = Brush.linearGradient(
    colors = listOf(Color(0xFF9F77FF), Color(0xFF6F48E5), Color(0xFF4C74E8))
)

/** Paleta Oscura Oficial (coherente con la web oficial y acentos azul/morado neón discretos). */
val IrisDarkPalette = IrisPalette(
    isDark = true,
    isAmoled = false,
    background = Brush.verticalGradient(
        listOf(Color(0xFF080C21), Color(0xFF11102C), Color(0xFF1E1138))
    ),
    text = Color(0xFFF4F0FF),
    muted = Color(0xFFB4A9D1),
    accent = Color(0xFFA78BFA),
    card = Color(0xFF1E1A36),
    outline = Color(0x22FFFFFF),
    composer = Brush.horizontalGradient(listOf(Color(0xFF1D1A36), Color(0xFF241C3F))),
    assistantBubble = Color(0xFF1D1B36),
    scrim = Color.Black.copy(alpha = 0.58f),
    surfaceElevated = Color(0xFF262144),
    neonBlue = Color(0xFF5B8DEF),
    neonPurple = Color(0xFF8056E8),
    userBubbleBrush = Brush.linearGradient(
        listOf(Color(0xFF8C62F5), Color(0xFF6B46DF), Color(0xFF4B72E6))
    ),
    headerGlass = Color(0xFF0A0E24)
)

/** Paleta Negro Puro AMOLED (#000000) con superficies elevadas de alto contraste. */
val IrisAmoledPalette = IrisPalette(
    isDark = true,
    isAmoled = true,
    background = Brush.verticalGradient(
        listOf(Color(0xFF000000), Color(0xFF000000))
    ),
    text = Color(0xFFF4F0FF),
    muted = Color(0xFFA99EC7),
    accent = Color(0xFFA78BFA),
    card = Color(0xFF101018),
    outline = Color(0x26FFFFFF),
    composer = Brush.horizontalGradient(listOf(Color(0xFF10111A), Color(0xFF141221))),
    assistantBubble = Color(0xFF12131D),
    scrim = Color.Black.copy(alpha = 0.72f),
    surfaceElevated = Color(0xFF181926),
    neonBlue = Color(0xFF6898FF),
    neonPurple = Color(0xFF936BF7),
    userBubbleBrush = Brush.linearGradient(
        listOf(Color(0xFF8A5FF5), Color(0xFF6943DC), Color(0xFF4A70E4))
    ),
    headerGlass = Color(0xFF000000)
)

/** Paleta Clara Oficial (porcelana lavanda luminosa con acentos violeta y cobalto). */
val IrisLightPalette = IrisPalette(
    isDark = false,
    isAmoled = false,
    background = Brush.verticalGradient(
        listOf(Color(0xFFF8F6FF), Color(0xFFEFEAFB), Color(0xFFE6DDF8))
    ),
    text = Color(0xFF1C1638),
    muted = Color(0xFF6E6491),
    accent = Color(0xFF7B4FE0),
    card = Color(0xFFFFFFFF),
    outline = Color(0x221C1638),
    composer = Brush.horizontalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF6F2FF))),
    assistantBubble = Color(0xFFFFFFFF),
    scrim = Color.Black.copy(alpha = 0.35f),
    surfaceElevated = Color(0xFFF4F0FF),
    neonBlue = Color(0xFF3A6CE0),
    neonPurple = Color(0xFF7B4FE0),
    userBubbleBrush = Brush.linearGradient(
        listOf(Color(0xFF8355EC), Color(0xFF683CD4), Color(0xFF4168D8))
    ),
    headerGlass = Color(0xFFF8F6FF)
)

val LocalIrisPalette = staticCompositionLocalOf { IrisDarkPalette }

/** Escala tipográfica limpia inspirada en Plus Jakarta Sans e Inter de la web oficial. */
val IrisTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.5.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

/** Catálogo oficial de 10 fondos preestablecidos para el chat de Iris. */
@Immutable
data class IrisChatWallpaper(
    val id: Int,
    val name: String,
    val subtitle: String
)

val IrisChatWallpapers: List<IrisChatWallpaper> = listOf(
    IrisChatWallpaper(0, "Azul espacial", "Profundidad estelar azulada"),
    IrisChatWallpaper(1, "Nebulosa violeta", "Gradiente cósmico Iris"),
    IrisChatWallpaper(2, "Grafito", "Superficie mate de estudio"),
    IrisChatWallpaper(3, "Negro AMOLED", "Negro puro de bajo consumo"),
    IrisChatWallpaper(4, "Gradiente azul profundo", "Transición cobalto nocturna"),
    IrisChatWallpaper(5, "Gradiente morado", "Índigo y amatista sutil"),
    IrisChatWallpaper(6, "Lavanda", "Tono malva suave y sereno"),
    IrisChatWallpaper(7, "Gris minimalista", "Neutro limpio sin distracciones"),
    IrisChatWallpaper(8, "Niebla abstracta", "Ondas translúcidas en azul y violeta"),
    IrisChatWallpaper(9, "Superficie tecnológica oscura", "Retícula geométrica de precisión")
)

/** Renderiza cualquiera de los 10 fondos preestablecidos adaptándose al tema activo. */
@Composable
fun IrisPresetWallpaperCanvas(
    presetIndex: Int,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val index = presetIndex.coerceIn(0, IrisChatWallpapers.lastIndex)
    val baseBrush = rememberWallpaperBrush(index, darkTheme)

    Box(modifier = modifier.background(baseBrush)) {
        when (index) {
            0 -> {
                // Azul espacial: halo orbital azul neón discreto y destellos suaves
                Canvas(Modifier.fillMaxSize()) {
                    val glowColor = if (darkTheme) Color(0xFF4E82F5).copy(alpha = 0.16f)
                    else Color(0xFF5B8DEF).copy(alpha = 0.14f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glowColor, Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.22f),
                            radius = size.maxDimension * 0.55f
                        ),
                        radius = size.maxDimension * 0.55f,
                        center = Offset(size.width * 0.82f, size.height * 0.22f)
                    )
                    val starColor = if (darkTheme) Color.White.copy(alpha = 0.16f)
                    else Color(0xFF3A6CE0).copy(alpha = 0.15f)
                    val points = listOf(
                        Offset(0.18f, 0.16f), Offset(0.72f, 0.14f), Offset(0.32f, 0.38f),
                        Offset(0.84f, 0.46f), Offset(0.14f, 0.68f), Offset(0.64f, 0.76f)
                    )
                    points.forEachIndexed { idx, rel ->
                        drawCircle(
                            color = starColor,
                            radius = if (idx % 2 == 0) 2.2.dp.toPx() else 1.4.dp.toPx(),
                            center = Offset(size.width * rel.x, size.height * rel.y)
                        )
                    }
                }
            }
            1 -> {
                // Nebulosa violeta: luz ambiental violeta y cian tenue
                Canvas(Modifier.fillMaxSize()) {
                    val violetGlow = if (darkTheme) Color(0xFF8056E8).copy(alpha = 0.22f)
                    else Color(0xFF8F64F2).copy(alpha = 0.14f)
                    val blueGlow = if (darkTheme) Color(0xFF4A72E6).copy(alpha = 0.14f)
                    else Color(0xFF6B93F5).copy(alpha = 0.10f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(violetGlow, Color.Transparent),
                            center = Offset(size.width * 0.2f, size.height * 0.28f),
                            radius = size.maxDimension * 0.52f
                        ),
                        radius = size.maxDimension * 0.52f,
                        center = Offset(size.width * 0.2f, size.height * 0.28f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(blueGlow, Color.Transparent),
                            center = Offset(size.width * 0.85f, size.height * 0.78f),
                            radius = size.maxDimension * 0.48f
                        ),
                        radius = size.maxDimension * 0.48f,
                        center = Offset(size.width * 0.85f, size.height * 0.78f)
                    )
                }
            }
            8 -> {
                // Niebla abstracta: ondas atmosféricas suaves en azul y morado
                Canvas(Modifier.fillMaxSize()) {
                    val wave1 = if (darkTheme) Color(0xFF3E6CE0).copy(alpha = 0.18f)
                    else Color(0xFF5B8DEF).copy(alpha = 0.13f)
                    val wave2 = if (darkTheme) Color(0xFF7B4FE0).copy(alpha = 0.20f)
                    else Color(0xFF9B72F7).copy(alpha = 0.14f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(wave1, Color.Transparent),
                            center = Offset(size.width * 0.15f, size.height * 0.75f),
                            radius = size.maxDimension * 0.6f
                        ),
                        radius = size.maxDimension * 0.6f,
                        center = Offset(size.width * 0.15f, size.height * 0.75f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(wave2, Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.3f),
                            radius = size.maxDimension * 0.58f
                        ),
                        radius = size.maxDimension * 0.58f,
                        center = Offset(size.width * 0.82f, size.height * 0.3f)
                    )
                }
            }
            9 -> {
                // Superficie tecnológica oscura: micro-retícula geométrica de baja opacidad
                Canvas(Modifier.fillMaxSize()) {
                    val step = 28.dp.toPx()
                    val lineColor = if (darkTheme) Color(0xFF5B8DEF).copy(alpha = 0.07f)
                    else Color(0xFF4A6CF7).copy(alpha = 0.08f)
                    var x = step
                    while (x < size.width) {
                        drawLine(
                            color = lineColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1f
                        )
                        x += step
                    }
                    var y = step
                    while (y < size.height) {
                        drawLine(
                            color = lineColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                        y += step
                    }
                }
            }
        }
    }
}

private fun rememberWallpaperBrush(index: Int, darkTheme: Boolean): Brush = when (index) {
    // 0: Azul espacial
    0 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF060A1A), Color(0xFF0C1533), Color(0xFF131B45)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEEF3FF), Color(0xFFE3ECFF), Color(0xFFD8E4FF)))
    }
    // 1: Nebulosa violeta
    1 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF080C21), Color(0xFF141132), Color(0xFF24133D)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFF8F6FF), Color(0xFFEDE6FC), Color(0xFFE2D7FA)))
    }
    // 2: Grafito
    2 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF111319), Color(0xFF171A22), Color(0xFF1D212B)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFECEEF3), Color(0xFFE3E6EE), Color(0xFFD9DDE8)))
    }
    // 3: Negro AMOLED
    3 -> Brush.verticalGradient(listOf(Color(0xFF000000), Color(0xFF000000)))
    // 4: Gradiente azul profundo
    4 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF040814), Color(0xFF0A1A3A), Color(0xFF112957)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFE6F0FF), Color(0xFFD7E6FF), Color(0xFFC7DCFF)))
    }
    // 5: Gradiente morado
    5 -> if (darkTheme) {
        Brush.linearGradient(listOf(Color(0xFF0D071E), Color(0xFF1E1042), Color(0xFF301761)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFF1E8FF), Color(0xFFE5D6FF), Color(0xFFD8C4FF)))
    }
    // 6: Lavanda
    6 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF1A142E), Color(0xFF241B40), Color(0xFF2D224F)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFF5F0FF), Color(0xFFECE3FC), Color(0xFFE2D5FA)))
    }
    // 7: Gris minimalista
    7 -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF16171B), Color(0xFF1C1E23)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFF4F5F7), Color(0xFFE8EAEE)))
    }
    // 8: Niebla abstracta
    8 -> if (darkTheme) {
        Brush.linearGradient(listOf(Color(0xFF070B1A), Color(0xFF121433), Color(0xFF1B1238)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFF2F5FF), Color(0xFFECE9FE), Color(0xFFE5E8FC)))
    }
    // 9: Superficie tecnológica oscura
    else -> if (darkTheme) {
        Brush.verticalGradient(listOf(Color(0xFF060913), Color(0xFF0B1021), Color(0xFF0E1429)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEEF2FA), Color(0xFFE4EAF6)))
    }
}
