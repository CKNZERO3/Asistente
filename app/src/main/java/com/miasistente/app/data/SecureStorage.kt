package com.miasistente.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.miasistente.app.BuildConfig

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

    fun guardarApiKey(clave: String) {
        prefs.edit().putString(KEY_GEMINI_API, clave.trim()).apply()
    }

    fun obtenerApiKey(): String? =
        prefs.getString(KEY_GEMINI_API, null)?.takeIf { it.isNotBlank() }

    fun tieneApiKey(): Boolean = obtenerApiKey() != null

    fun borrarApiKey() {
        prefs.edit().remove(KEY_GEMINI_API).apply()
    }

    fun guardarElevenLabsApiKey(clave: String) {
        prefs.edit().putString(KEY_ELEVENLABS_API, clave.trim()).apply()
    }

    fun obtenerElevenLabsApiKey(): String? =
        prefs.getString(KEY_ELEVENLABS_API, null)?.takeIf { it.isNotBlank() }

    fun tieneElevenLabsApiKey(): Boolean = obtenerElevenLabsApiKey() != null

    fun borrarElevenLabsApiKey() {
        prefs.edit().remove(KEY_ELEVENLABS_API).apply()
    }

    private fun crearPrefs(): SharedPreferences =
        try {
            abrirPrefsCifradas()
        } catch (e: Exception) {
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

    private companion object {
        const val FILE_NAME = "asistente_secure_prefs"
        const val KEY_GEMINI_API = "gemini_api_key"
        const val KEY_ELEVENLABS_API = "elevenlabs_api_key"
    }
}
