package com.miasistente.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.miasistente.app.dominio.VoiceEngineMode
import java.util.Locale

/** Perfil de voz disponible en ElevenLabs para el asistente. */
data class PerfilVozElevenLabs(
    val nombre: String,
    val descripcion: String,
    val voiceId: String
)

/** Representa el fondo activo del chat (uno de los 10 preestablecidos o una imagen propia). */
data class ConfigFondoChat(
    val presetIndex: Int = 0,
    val customImageUri: String? = null
)

/**
 * Ajustes sencillos del usuario (no secretos), guardados en el teléfono.
 *
 * Los datos secretos (API Key de Gemini) NO van aquí: están en SecureStorage.
 */
class Ajustes(context: Context) {

    private val appContext = context.applicationContext

    private val prefs = appContext
        .getSharedPreferences(NOMBRE_ARCHIVO, Context.MODE_PRIVATE)

    private val legacyUiPrefs = appContext
        .getSharedPreferences(PREFS_UI_LEGADO, Context.MODE_PRIVATE)

    /** Palabra (o frase corta) que activa al asistente. Siempre devuelve algo válido. */
    var palabraClave: String
        get() = normalizar(prefs.getString(CLAVE_PALABRA, null) ?: "")
            .ifEmpty { PALABRA_POR_DEFECTO }
        set(valor) {
            prefs.edit().putString(CLAVE_PALABRA, normalizar(valor)).apply()
        }

    var modoVoz: VoiceEngineMode
        get() = VoiceEngineMode.fromId(prefs.getString(CLAVE_MODO_VOZ, null))
        set(valor) {
            prefs.edit().putString(CLAVE_MODO_VOZ, valor.id).apply()
        }

    var elevenLabsVoiceId: String
        get() {
            val guardado = prefs.getString(CLAVE_VOICE_ID, null)?.takeIf { it.isNotBlank() }
            return if (guardado == null || guardado in LEGACY_VOICE_IDS) {
                VOICE_ID_POR_DEFECTO
            } else {
                guardado
            }
        }
        set(valor) {
            prefs.edit().putString(CLAVE_VOICE_ID, valor.trim()).apply()
        }

    /**
     * Avatar elegido: "preset:0", "preset:1"… (predeterminados) o "custom" (imagen propia,
     * guardada por AvatarRepositorio).
     */
    var avatar: String
        get() = prefs.getString(CLAVE_AVATAR, null) ?: AVATAR_POR_DEFECTO
        set(valor) {
            prefs.edit().putString(CLAVE_AVATAR, valor).apply()
        }

    /** Índice del fondo preestablecido del chat (0..9). */
    var fondoChatPreset: Int
        get() {
            val stored = if (prefs.contains(CLAVE_FONDO_CHAT_PRESET)) {
                prefs.getInt(CLAVE_FONDO_CHAT_PRESET, 0)
            } else {
                legacyUiPrefs.getInt(CLAVE_LEGADO_WALLPAPER, 0)
            }
            return stored.coerceIn(0, TOTAL_FONDOS_CHAT - 1)
        }
        set(valor) {
            val limpio = valor.coerceIn(0, TOTAL_FONDOS_CHAT - 1)
            prefs.edit()
                .putInt(CLAVE_FONDO_CHAT_PRESET, limpio)
                .remove(CLAVE_FONDO_CHAT_URI)
                .apply()
            legacyUiPrefs.edit()
                .putInt(CLAVE_LEGADO_WALLPAPER, limpio)
                .apply()
        }

    /** URI persistente de imagen personalizada para el fondo del chat, o null si usa preset. */
    var fondoChatUri: String?
        get() = prefs.getString(CLAVE_FONDO_CHAT_URI, null)?.takeIf { it.isNotBlank() }
        set(valor) {
            val limpio = valor?.trim()?.takeIf { it.isNotEmpty() }
            prefs.edit().apply {
                if (limpio != null) {
                    putString(CLAVE_FONDO_CHAT_URI, limpio)
                } else {
                    remove(CLAVE_FONDO_CHAT_URI)
                }
            }.apply()
        }

    fun obtenerConfigFondoChat(): ConfigFondoChat = ConfigFondoChat(
        presetIndex = fondoChatPreset,
        customImageUri = fondoChatUri
    )

    companion object {
        const val PALABRA_POR_DEFECTO = "asistente"
        const val AVATAR_POR_DEFECTO = "preset:0"
        const val AVATAR_PERSONALIZADO = "custom"
        const val VOICE_ID_POR_DEFECTO = "33t0ychC4Go66RDSHBiS" // Iris
        const val TOTAL_FONDOS_CHAT = 10

        private val LEGACY_VOICE_IDS = setOf(
            "pNInz6obpgDQGcFmaJgB",
            "21m00Tcm4TlvDq8ikWAM"
        )

        val VOCES_ELEVENLABS = listOf(
            PerfilVozElevenLabs("Iris", "Dulce, cálida y cercana", "33t0ychC4Go66RDSHBiS"),
            PerfilVozElevenLabs("Nilo", "Juvenil y relajado", "9LlSZ7X7IALJKEP6HeXk"),
            PerfilVozElevenLabs("Soren", "Reflexivo y envolvente", "iE7I2QV3R3ewWBiDCMEv")
            // Descomenta y pega los IDs cuando las crees en ElevenLabs:
            // PerfilVozElevenLabs("Alba", "Luminosa y dinámica", "ID_DE_ALBA"),
            // PerfilVozElevenLabs("Vera", "Serena y sofisticada", "ID_DE_VERA"),
            // PerfilVozElevenLabs("Dante", "Confiable y cercano", "ID_DE_DANTE")
        )

        private const val NOMBRE_ARCHIVO = "asistente_ajustes"
        private const val PREFS_UI_LEGADO = "iris_settings_prefs"
        private const val CLAVE_PALABRA = "palabra_clave"
        private const val CLAVE_AVATAR = "avatar"
        private const val CLAVE_MODO_VOZ = "modo_voz"
        private const val CLAVE_VOICE_ID = "elevenlabs_voice_id"
        private const val CLAVE_FONDO_CHAT_PRESET = "fondo_chat_preset"
        private const val CLAVE_FONDO_CHAT_URI = "fondo_chat_uri"
        private const val CLAVE_LEGADO_WALLPAPER = "chat_wallpaper_index"

        /**
         * Deja el texto listo para el reconocedor: minúsculas, solo letras y espacios
         * (se conservan acentos y la ñ), sin espacios repetidos.
         */
        fun normalizar(texto: String): String =
            texto.lowercase(Locale.forLanguageTag("es"))
                .replace(Regex("[^\\p{L} ]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}

/** Observa de forma reactiva el fondo del chat elegido por el usuario. */
@Composable
fun rememberChatWallpaperConfig(context: Context): State<ConfigFondoChat> {
    val ajustes = remember(context) { Ajustes(context) }
    val state = remember(ajustes) { mutableStateOf(ajustes.obtenerConfigFondoChat()) }

    DisposableEffect(context, ajustes) {
        val prefs = context.applicationContext
            .getSharedPreferences("asistente_ajustes", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "fondo_chat_preset" || key == "fondo_chat_uri") {
                state.value = ajustes.obtenerConfigFondoChat()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state.value = ajustes.obtenerConfigFondoChat()
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    return state
}
