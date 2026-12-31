package com.miasistente.app.backup

import android.content.Context
import android.net.Uri
import com.miasistente.app.BuildConfig
import com.miasistente.app.memoria.MemoriaLocal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface BackupResult {
    data class Exported(val cuadernos: Int, val recuerdos: Int, val bytes: Int) : BackupResult
    data class Restored(val cuadernos: Int, val recuerdos: Int, val exportedAtMs: Long) : BackupResult
    data class Failure(val message: String) : BackupResult
}

class IrisBackupManager(context: Context) {

    private val appContext = context.applicationContext
    private val memoria = MemoriaLocal.get(appContext)

    suspend fun exportarAUri(destino: Uri, password: CharArray): BackupResult =
        withContext(Dispatchers.IO) {
            try {
                val dbSnapshot = memoria.exportarSnapshot()
                val prefsSnapshot = leerPrefsPermitidas()
                val payload = IrisBackupPayload(
                    db = dbSnapshot,
                    prefs = prefsSnapshot,
                    exportedAtMs = System.currentTimeMillis(),
                    appVersion = BuildConfig.VERSION_NAME
                )
                val jsonBytes = IrisBackupCodec.encode(payload)
                val encrypted = IrisBackupCrypto.encrypt(jsonBytes, password)

                val os = appContext.contentResolver.openOutputStream(destino)
                    ?: throw IOException("No se pudo abrir el destino para guardar el respaldo.")
                os.use { it.write(encrypted); it.flush() }

                BackupResult.Exported(
                    cuadernos = dbSnapshot.cuadernos.size,
                    recuerdos = dbSnapshot.memoria.size,
                    bytes = encrypted.size
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupResult.Failure(e.message ?: "No se pudo exportar el respaldo cifrado.")
            }
        }

    suspend fun restaurarDesdeUri(origen: Uri, password: CharArray): BackupResult =
        withContext(Dispatchers.IO) {
            try {
                val input = appContext.contentResolver.openInputStream(origen)
                    ?: throw IOException("No se pudo abrir el archivo de respaldo.")
                val encrypted = input.use { leerLimitado(it, MAX_ENCRYPTED_BYTES) }
                val jsonBytes = IrisBackupCrypto.decrypt(encrypted, password)
                val payload = IrisBackupCodec.decode(jsonBytes)

                memoria.restaurarSnapshot(payload.db)
                restaurarPrefsPermitidas(payload.prefs)

                BackupResult.Restored(
                    cuadernos = payload.db.cuadernos.size,
                    recuerdos = payload.db.memoria.size,
                    exportedAtMs = payload.exportedAtMs
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupResult.Failure(e.message ?: "No se pudo restaurar el respaldo.")
            }
        }

    private fun leerPrefsPermitidas(): Map<String, Map<String, PrefValue>> =
        buildMap {
            ALLOWED_PREFS.forEach { file ->
                val raw = appContext.getSharedPreferences(file, Context.MODE_PRIVATE).all
                val excluidas = EXCLUDED_KEYS[file].orEmpty()
                val filtradas = linkedMapOf<String, PrefValue>()
                raw.forEach { (k, v) ->
                    if (k in excluidas || v == null) return@forEach
                    when (v) {
                        is Boolean -> filtradas[k] = PrefValue.Bool(v)
                        is Int -> filtradas[k] = PrefValue.IntVal(v)
                        is Long -> filtradas[k] = PrefValue.LongVal(v)
                        is Float -> filtradas[k] = PrefValue.FloatVal(v)
                        is String -> filtradas[k] = PrefValue.Str(v)
                        is Set<*> -> filtradas[k] = PrefValue.StrSet(
                            v.filterIsInstance<String>().toLinkedSet()
                        )
                    }
                }
                if (filtradas.isNotEmpty()) put(file, filtradas)
            }
        }

    private fun restaurarPrefsPermitidas(prefsMap: Map<String, Map<String, PrefValue>>) {
        ALLOWED_PREFS.forEach { file ->
            val entries = prefsMap[file] ?: return@forEach
            val excluidas = EXCLUDED_KEYS[file].orEmpty()
            val prefs = appContext.getSharedPreferences(file, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            // Borra solo las claves gestionadas para preservar valores locales excluidos (ej. mic_enabled, mic_asked).
            prefs.all.keys.forEach { key ->
                if (key !in excluidas) editor.remove(key)
            }
            entries.forEach { (k, v) ->
                if (k in excluidas) return@forEach
                when (v) {
                    is PrefValue.Bool -> editor.putBoolean(k, v.value)
                    is PrefValue.IntVal -> editor.putInt(k, v.value)
                    is PrefValue.LongVal -> editor.putLong(k, v.value)
                    is PrefValue.FloatVal -> editor.putFloat(k, v.value)
                    is PrefValue.Str -> editor.putString(k, v.value)
                    is PrefValue.StrSet -> editor.putStringSet(k, LinkedHashSet(v.values))
                }
            }
            if (!editor.commit()) {
                throw IOException("No se pudieron guardar las preferencias restauradas ($file).")
            }
        }
    }

    private fun leerLimitado(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) { "El archivo de respaldo es demasiado grande." }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun List<String>.toLinkedSet(): Set<String> = LinkedHashSet(this)

    companion object {
        private const val MAX_ENCRYPTED_BYTES = 25 * 1024 * 1024

        // Misma allowlist estricta que Auto Backup; nunca incluye asistente_secure_prefs.
        private val ALLOWED_PREFS = listOf(
            "asistente_ajustes",
            "asistente_perfil",
            "iris_inteligencia_prefs",
            "iris_settings_prefs",
            "iris_prefs",
            "iris_history"
        )

        private val EXCLUDED_KEYS: Map<String, Set<String>> = mapOf(
            "iris_prefs" to setOf("mic_enabled", "mic_asked")
        )

        fun suggestedFileName(): String =
            "iris-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".irisbak"
    }
}
