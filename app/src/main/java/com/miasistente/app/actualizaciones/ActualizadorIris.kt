package com.miasistente.app.actualizaciones

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.miasistente.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class InfoActualizacion(
    val version: String,
    val notas: String,
    val urlApk: String
)

object ActualizadorIris {

    // Reemplaza con tu usuario y repositorio real de GitHub
    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/TU_USUARIO/TU_REPO/releases/latest"

    private const val PREFS_NAME = "iris_actualizaciones_prefs"
    private const val KEY_ULTIMA_VERSION_VISTA = "ultima_version_vista"
    private const val KEY_NOTAS_PENDIENTES = "notas_pendientes"

    /**
     * Consulta GitHub Releases y devuelve InfoActualizacion si hay una versión mayor a la instalada.
     */
    suspend fun buscarActualizacion(context: Context): InfoActualizacion? = withContext(Dispatchers.IO) {
        try {
            val url = URL(GITHUB_LATEST_RELEASE_URL)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                connectTimeout = 8000
                readTimeout = 8000
            }

            if (conn.responseCode != 200) return@withContext null

            val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(jsonText)

            val tagName = json.optString("tag_name", "").trim()
            val versionRemota = tagName.removePrefix("v").removePrefix("V")
            val versionLocal = BuildConfig.VERSION_NAME.removePrefix("v").removePrefix("V")

            if (versionRemota.isBlank() || !esVersionMayor(versionRemota, versionLocal)) {
                return@withContext null
            }

            val notas = json.optString("body", "").ifBlank {
                "Mejoras generales de rendimiento y estabilidad en Iris."
            }

            // Buscar el archivo .apk dentro de los assets de la Release
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var apkUrl: String? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val nombre = asset.optString("name", "")
                if (nombre.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url", "")
                    break
                }
            }

            if (apkUrl.isNullOrBlank()) return@withContext null

            val info = InfoActualizacion(
                version = versionRemota,
                notas = notas,
                urlApk = apkUrl
            )

            // Guardamos las notas para mostrarlas también cuando abra la app ya actualizada
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_NOTAS_PENDIENTES, notas)
                .apply()

            info
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Comprueba si el usuario acaba de actualizar la app y aún no ha visto el resumen de novedades.
     */
    fun obtenerNovedadesRecienInstaladas(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val versionActual = BuildConfig.VERSION_NAME.removePrefix("v").removePrefix("V")
        val ultimaVista = prefs.getString(KEY_ULTIMA_VERSION_VISTA, null)

        // Primera instalación limpia: registramos la versión base sin mostrar ventana
        if (ultimaVista == null) {
            prefs.edit().putString(KEY_ULTIMA_VERSION_VISTA, versionActual).apply()
            return null
        }

        if (ultimaVista != versionActual) {
            val notas = prefs.getString(KEY_NOTAS_PENDIENTES, null)
            prefs.edit()
                .putString(KEY_ULTIMA_VERSION_VISTA, versionActual)
                .remove(KEY_NOTAS_PENDIENTES)
                .apply()

            if (!notas.isNullOrBlank()) {
                return versionActual to notas
            }
        }
        return null
    }

    /**
     * Descarga el APK con reporte de progreso (0.0f a 1.0f) y lanza el instalador de Android.
     */
    suspend fun descargarEInstalar(
        context: Context,
        urlApk: String,
        onProgreso: (Float) -> Unit,
        onError: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            // 1. Verificar permiso para instalar APKs desde Iris (Android 8+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                withContext(Dispatchers.Main) {
                    val intentPermiso = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intentPermiso)
                    onError("Activa 'Permitir desde esta fuente' para Iris y vuelve a pulsar Actualizar.")
                }
                return@withContext
            }

            // 2. Preparar carpeta limpia en caché
            val carpetaUpdates = File(context.cacheDir, "updates").apply { mkdirs() }
            val archivoApk = File(carpetaUpdates, "iris-update.apk")
            if (archivoApk.exists()) archivoApk.delete()

            // 3. Descargar archivo APK
            val conn = (URL(urlApk).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
            }

            if (conn.responseCode !in 200..299) {
                withContext(Dispatchers.Main) {
                    onError("No se pudo descargar la actualización (HTTP ${conn.responseCode}).")
                }
                return@withContext
            }

            val totalBytes = conn.contentLength.toLong()
            var descargados = 0L

            conn.inputStream.use { input ->
                FileOutputStream(archivoApk).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var bytesLeidos: Int
                    while (input.read(buffer).also { bytesLeidos = it } != -1) {
                        output.write(buffer, 0, bytesLeidos)
                        descargados += bytesLeidos
                        if (totalBytes > 0) {
                            val progreso = (descargados.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            withContext(Dispatchers.Main) { onProgreso(progreso) }
                        }
                    }
                }
            }

            // 4. Lanzar el instalador del sistema usando FileProvider
            withContext(Dispatchers.Main) {
                val apkUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    archivoApk
                )
                val intentInstalar = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intentInstalar)
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                onError("Error al actualizar: ${e.localizedMessage ?: "desconocido"}")
            }
        }
    }

    private fun esVersionMayor(remota: String, local: String): Boolean {
        val partesRemota = remota.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val partesLocal = local.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(partesRemota.size, partesLocal.size)
        for (i in 0 until maxLen) {
            val r = partesRemota.getOrElse(i) { 0 }
            val l = partesLocal.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
