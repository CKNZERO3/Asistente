package com.miasistente.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.miasistente.app.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Almacena claves de API cifradas con AES-256-GCM respaldado por Android Keystore,
 * sin dependencias externas.
 */
class SecureStorage(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    }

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
        guardarSecreto(KEY_GEMINI_API, clave)
    }

    fun obtenerApiKey(): String? =
        leerSecreto(KEY_GEMINI_API)

    fun tieneApiKey(): Boolean = obtenerApiKey() != null

    fun borrarApiKey() {
        prefs.edit().remove(KEY_GEMINI_API).apply()
    }

    // --- Clave ElevenLabs (TTS) ----------------------------------------------------------

    fun guardarElevenLabsApiKey(clave: String) {
        guardarSecreto(KEY_ELEVENLABS_API, clave)
    }

    fun obtenerElevenLabsApiKey(): String? =
        leerSecreto(KEY_ELEVENLABS_API)

    fun tieneElevenLabsApiKey(): Boolean = obtenerElevenLabsApiKey() != null

    fun borrarElevenLabsApiKey() {
        prefs.edit().remove(KEY_ELEVENLABS_API).apply()
    }

    // --- Claves por proveedor externo (InteligenciaConfig) -------------------------------

    fun guardarApiKey(proveedorId: String, apiKey: String) {
        guardarSecreto(clavePref(proveedorId), apiKey)
    }

    fun obtenerApiKey(proveedorId: String): String =
        leerSecreto(clavePref(proveedorId)).orEmpty()

    fun eliminarApiKey(proveedorId: String) {
        prefs.edit().remove(clavePref(proveedorId)).apply()
    }

    fun tieneApiKey(proveedorId: String): Boolean =
        obtenerApiKey(proveedorId).isNotBlank()

    // --- Cifrado AES-256-GCM con Android Keystore ----------------------------------------

    private fun guardarSecreto(clavePref: String, valor: String) {
        val limpio = valor.trim()
        if (limpio.isEmpty()) {
            prefs.edit().remove(clavePref).apply()
            return
        }
        val cifrado = cifrar(limpio) ?: return
        prefs.edit().putString(clavePref, cifrado).apply()
    }

    private fun leerSecreto(clavePref: String): String? {
        val almacenado = prefs.getString(clavePref, null) ?: return null
        return descifrar(almacenado)?.takeIf { it.isNotBlank() }
    }

    private fun cifrar(textoPlano: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, obtenerOLlaveNueva())
        val iv = cipher.iv
        val bytesCifrados = cipher.doFinal(textoPlano.toByteArray(Charsets.UTF_8))
        val combinado = ByteArray(iv.size + bytesCifrados.size)
        System.arraycopy(iv, 0, combinado, 0, iv.size)
        System.arraycopy(bytesCifrados, 0, combinado, iv.size, bytesCifrados.size)
        Base64.encodeToString(combinado, Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }

    private fun descifrar(base64: String): String? = try {
        val combinado = Base64.decode(base64, Base64.NO_WRAP)
        if (combinado.size <= GCM_IV_LENGTH) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_BITS, combinado, 0, GCM_IV_LENGTH)
        cipher.init(Cipher.DECRYPT_MODE, obtenerOLlaveNueva(), spec)
        val textoBytes = cipher.doFinal(combinado, GCM_IV_LENGTH, combinado.size - GCM_IV_LENGTH)
        String(textoBytes, Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    private fun obtenerOLlaveNueva(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun clavePref(proveedorId: String) = "api_key_$proveedorId"

    private companion object {
        const val FILE_NAME = "asistente_secure_prefs"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "iris_secure_storage_aes_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128
        const val KEY_GEMINI_API = "gemini_api_key"
        const val KEY_ELEVENLABS_API = "elevenlabs_api_key"
    }
}
