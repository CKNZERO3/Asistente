package com.miasistente.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.miasistente.app.BuildConfig

/**
 * Almacena claves de API de forma cifrada mediante Android Keystore (AES-256-GCM / AES-256-SIV).
 * Soporta tanto las claves predeterminadas (Gemini / ElevenLabs) como proveedores externos por ID.
 */
class SecureStorage(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy { crearPrefs() }

    init {
        if (!tieneApiKey() && BuildConfig.GEMINI_API_KEY.isNotBlank()) {
            guardarApiKey(BuildConfig.GEMINI_API_KEY)
        }
        if (!tieneElevenLabsApiKey() && BuildConfig.ELEVENLABS_API_KEY.isNotBlank()) {
            guardarElevenLabsApiKey(BuildConfig.ELEVENLABS_API_KEY)
        }
    }

    // --- Clave Gemini predeterminada -----------------------------------------------------

    fun guardarApiKey(clave: String) {
        val limpia = clave.trim()
        if (limpia.isEmpty()) {
            borrarApiKey()
            return
        }
        prefs.edit().putString(KEY_GEMINI_API, limpia).apply()
    }

    fun obtenerApiKey(): String? =
        prefs.getString(KEY_GEMINI_API, null)?.takeIf { it.isNotBlank() }

    fun tieneApiKey(): Boolean = obtenerApiKey() != null

    fun borrarApiKey() {
        prefs.edit().remove(KEY_GEMINI_API).apply()
    }

    // --- Clave ElevenLabs (TTS) ----------------------------------------------------------

    fun guardarElevenLabsApiKey(clave: String) {
        val limpia = clave.trim()
        if (limpia.isEmpty()) {
            borrarElevenLabsApiKey()
            return
        }
        prefs.edit().putString(KEY_ELEVENLABS_API, limpia).apply()
    }

    fun obtenerElevenLabsApiKey(): String? =
        prefs.getString(KEY_ELEVENLABS_API, null)?.takeIf { it.isNotBlank() }

    fun tieneElevenLabsApiKey(): Boolean = obtenerElevenLabsApiKey() != null

    fun borrarElevenLabsApiKey() {
        prefs.edit().remove(KEY_ELEVENLABS_API).apply()
    }

    // --- Claves por proveedor externo (InteligenciaConfig) -------------------------------

    fun guardarApiKey(proveedorId: String, apiKey: String) {
        val limpia = apiKey.trim()
        if (limpia.isEmpty()) {
            eliminarApiKey(proveedorId)
            return
        }
        prefs.edit().putString(clavePref(proveedorId), limpia).apply()
    }

    fun obtenerApiKey(proveedorId: String): String =
        prefs.getString(clavePref(proveedorId), null)?.trim().orEmpty()

    fun eliminarApiKey(proveedorId: String) {
        prefs.edit().remove(clavePref(proveedorId)).apply()
    }

    fun tieneApiKey(proveedorId: String): Boolean =
        obtenerApiKey(proveedorId).isNotBlank()

    // --- Inicialización de EncryptedSharedPreferences ------------------------------------

    private fun crearPrefs(): SharedPreferences =
        try {
            abrirPrefsCifradas()
        } catch (_: Exception) {
            appContext.deleteSharedPreferences(FILE_NAME)
            abrirPrefsCifradas()
        }

    private fun abrirPrefsCifradas(): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun clavePref(proveedorId: String) = "api_key_$proveedorId"

    private companion object {
        const val FILE_NAME = "asistente_secure_prefs"
        const val KEY_GEMINI_API = "gemini_api_key"
        const val KEY_ELEVENLABS_API = "elevenlabs_api_key"
    }
}
