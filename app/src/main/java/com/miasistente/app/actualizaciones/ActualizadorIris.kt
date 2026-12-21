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
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

data class InfoActualizacion(
    val version: String,
    val notas: String,
    val urlApk: String,
    val tamanoBytes: Long = -1L
)

sealed interface ResultadoBusquedaActualizacion {
    data class Disponible(val info: InfoActualizacion) : ResultadoBusquedaActualizacion
    data object Actualizada : ResultadoBusquedaActualizacion
    data class Error(val mensaje: String) : ResultadoBusquedaActualizacion
}

object ActualizadorIris {

    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/CKNZERO3/Asistente/releases/latest"

    private const val MAX_REDIRECCIONES = 5
    private const val PREFS_NAME = "iris_actualizaciones_prefs"
    private const val KEY_ULTIMA_VERSION_VISTA = "ultima_version_vista"
    private const val KEY_VERSION_PENDIENTE = "version_pendiente"
    private const val KEY_NOTAS_PENDIENTES = "notas_pendientes"

    /**
     * Consulta GitHub Releases y distingue entre actualización disponible, app al día o error de red/API.
     */
    suspend fun consultarActualizacion(context: Context): ResultadoBusquedaActualizacion =
        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = abrirConexionConRedirecciones(
                    urlInicial = GITHUB_LATEST_RELEASE_URL,
                    acceptHeader = "application/vnd.github+json",
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 10_000
                )

                val code = conn.responseCode
                when {
                    code == HttpURLConnection.HTTP_NOT_FOUND ->
                        return@withContext ResultadoBusquedaActualizacion.Error(
                            "Aún no hay lanzamientos publicados en GitHub."
                        )
                    code == HttpURLConnection.HTTP_FORBIDDEN || code == 429 ->
                        return@withContext ResultadoBusquedaActualizacion.Error(
                            "GitHub limitó temporalmente las consultas. Inténtalo en unos minutos."
                        )
                    code !in 200..299 ->
                        return@withContext ResultadoBusquedaActualizacion.Error(
                            "No se pudo comprobar actualizaciones (HTTP $code)."
                        )
                }

                val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
                val info = parsearReleaseJson(jsonText, BuildConfig.VERSION_NAME)
                    ?: return@withContext ResultadoBusquedaActualizacion.Actualizada

                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_VERSION_PENDIENTE, info.version)
                    .putString(KEY_NOTAS_PENDIENTES, info.notas)
                    .apply()

                ResultadoBusquedaActualizacion.Disponible(info)
            } catch (_: UnknownHostException) {
                ResultadoBusquedaActualizacion.Error("Sin conexión a internet para buscar actualizaciones.")
            } catch (_: ConnectException) {
                ResultadoBusquedaActualizacion.Error("No se pudo conectar con GitHub.")
            } catch (_: SocketTimeoutException) {
                ResultadoBusquedaActualizacion.Error("Tiempo de espera agotado al buscar actualizaciones.")
            } catch (e: Exception) {
                ResultadoBusquedaActualizacion.Error(
                    "Error al buscar actualizaciones: ${e.localizedMessage ?: "desconocido"}"
                )
            } finally {
                conn?.disconnect()
            }
        }

    /**
     * Devuelve InfoActualizacion si hay una versión mayor a la instalada, o null en caso contrario.
     */
    suspend fun buscarActualizacion(context: Context): InfoActualizacion? =
        (consultarActualizacion(context) as? ResultadoBusquedaActualizacion.Disponible)?.info

    /**
     * Comprueba si el usuario acaba de actualizar la app y aún no ha visto el resumen de novedades.
     */
    fun obtenerNovedadesRecienInstaladas(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val versionActual = normalizarTagVersion(BuildConfig.VERSION_NAME)
        val ultimaVista = prefs.getString(KEY_ULTIMA_VERSION_VISTA, null)

        // Primera instalación limpia: registramos la versión base sin mostrar ventana
        if (ultimaVista == null) {
            prefs.edit().putString(KEY_ULTIMA_VERSION_VISTA, versionActual).apply()
            return null
        }

        if (ultimaVista != versionActual) {
            val notas = prefs.getString(KEY_NOTAS_PENDIENTES, null)
            val versionPendiente = prefs.getString(KEY_VERSION_PENDIENTE, null)
            prefs.edit()
                .putString(KEY_ULTIMA_VERSION_VISTA, versionActual)
                .remove(KEY_NOTAS_PENDIENTES)
                .remove(KEY_VERSION_PENDIENTE)
                .apply()

            if (!notas.isNullOrBlank() &&
                (versionPendiente.isNullOrBlank() || versionPendiente == versionActual)
            ) {
                return versionActual to notas
            }
        }
        return null
    }

    /**
     * Descarga el APK siguiendo redirecciones HTTP (github.com -> objects.githubusercontent.com)
     * con reporte de progreso y lanza el instalador de paquetes de Android mediante FileProvider.
     */
    suspend fun descargarEInstalar(
        context: Context,
        urlApk: String,
        tamanoEsperadoBytes: Long = -1L,
        onProgreso: (Float) -> Unit,
        onError: (String) -> Unit,
        onInstaladorLanzado: () -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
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

            // 2. Preparar carpeta limpia en caché (declarada en @xml/archivos_compartidos)
            val carpetaUpdates = File(context.cacheDir, "updates").apply { mkdirs() }
            val archivoApk = File(carpetaUpdates, "iris-update.apk")
            if (archivoApk.exists()) archivoApk.delete()

            // 3. Descargar archivo APK siguiendo redirecciones manualmente
            conn = abrirConexionConRedirecciones(
                urlInicial = urlApk,
                acceptHeader = "application/octet-stream",
                connectTimeoutMs = 15_000,
                readTimeoutMs = 30_000
            )

            val code = conn.responseCode
            if (code !in 200..299) {
                withContext(Dispatchers.Main) {
                    onError("No se pudo descargar la actualización (HTTP $code).")
                }
                return@withContext
            }

            val headerLength = conn.contentLengthLong
            val totalBytes = when {
                headerLength > 0L -> headerLength
                tamanoEsperadoBytes > 0L -> tamanoEsperadoBytes
                else -> -1L
            }

            if (totalBytes <= 0L) {
                withContext(Dispatchers.Main) { onProgreso(-1f) }
            }

            var descargados = 0L
            var ultimoPorcentaje = -1

            conn.inputStream.use { input ->
                FileOutputStream(archivoApk).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var bytesLeidos: Int
                    while (input.read(buffer).also { bytesLeidos = it } != -1) {
                        output.write(buffer, 0, bytesLeidos)
                        descargados += bytesLeidos
                        if (totalBytes > 0L) {
                            val progreso = (descargados.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val porcentaje = (progreso * 100f).toInt()
                            if (porcentaje != ultimoPorcentaje) {
                                ultimoPorcentaje = porcentaje
                                withContext(Dispatchers.Main) { onProgreso(progreso) }
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (!archivoApk.exists() || archivoApk.length() <= 0L) {
                throw IOException("El archivo APK descargado está vacío.")
            }
            if (totalBytes > 0L && archivoApk.length() < totalBytes) {
                throw IOException("La descarga quedó incompleta (${archivoApk.length()} de $totalBytes bytes).")
            }

            // 4. Lanzar el instalador del sistema usando la autoridad ${applicationId}.archivos
            withContext(Dispatchers.Main) {
                val apkUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.archivos",
                    archivoApk
                )
                val intentInstalar = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intentInstalar)
                onInstaladorLanzado()
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                onError("Error al actualizar: ${e.localizedMessage ?: "desconocido"}")
            }
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parsearReleaseJson(jsonText: String, versionLocalRaw: String): InfoActualizacion? {
        val json = JSONObject(jsonText)
        val tagName = json.optString("tag_name", "").trim()
        val versionRemota = normalizarTagVersion(tagName)
        val versionLocal = normalizarTagVersion(versionLocalRaw)

        if (versionRemota.isBlank() || !esVersionMayor(versionRemota, versionLocal)) {
            return null
        }

        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        var apkSize = -1L

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val nombre = asset.optString("name", "").trim()
            if (nombre.endsWith(".apk", ignoreCase = true)) {
                val url = asset.optString("browser_download_url", "").trim()
                if (url.isNotBlank()) {
                    apkUrl = url
                    apkSize = asset.optLong("size", -1L)
                    break
                }
            }
        }

        val urlFinal = apkUrl ?: return null
        val notas = json.optString("body", "").trim().ifBlank {
            "Mejoras generales de rendimiento y estabilidad en Iris."
        }

        return InfoActualizacion(
            version = versionRemota,
            notas = notas,
            urlApk = urlFinal,
            tamanoBytes = apkSize
        )
    }

    private fun abrirConexionConRedirecciones(
        urlInicial: String,
        acceptHeader: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        var actual = URL(urlInicial)
        repeat(MAX_REDIRECCIONES) {
            val conn = (actual.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", "IrisAndroid/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", acceptHeader)
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirección inválida del servidor (HTTP $code).")
                }
                actual = URL(actual, location)
            } else {
                return conn
            }
        }
        throw IOException("Demasiadas redirecciones al conectar con el servidor.")
    }

    private fun normalizarTagVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    internal fun esVersionMayor(remota: String, local: String): Boolean {
        val baseRemota = normalizarTagVersion(remota).substringBefore('-').substringBefore('+')
        val baseLocal = normalizarTagVersion(local).substringBefore('-').substringBefore('+')
        if (baseRemota.isBlank()) return false

        val partesRemota = baseRemota.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val partesLocal = baseLocal.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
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
