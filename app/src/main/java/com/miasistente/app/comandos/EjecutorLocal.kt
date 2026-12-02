package com.miasistente.app.comandos

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Ejecuta intenciones locales del sistema, reloj, apps, navegación, documentos y música sin internet. */
class EjecutorLocal(context: Context) {

    companion object {
        const val PAQUETE_MUSICOLET = "in.krosbits.musicolet"

        @Volatile private var cache: List<Entrada>? = null
        private val bloqueo = Any()
    }

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val generadorDocumentos = GeneradorDocumentosLocal(appContext)

    private class Candidata(val etiqueta: String, val intent: Intent, val puntaje: Int)

    private class Entrada(
        val etiqueta: String,
        val normalizada: String,
        val paquete: String,
        val clase: String
    )

    fun precalentar() {
        obtenerIndice()
    }

    private fun obtenerIndice(forzar: Boolean = false): List<Entrada> = synchronized(bloqueo) {
        val actual = cache
        if (actual != null && !forzar) actual else cargarIndice().also { cache = it }
    }

    @Suppress("DEPRECATION")
    private fun cargarIndice(): List<Entrada> {
        val filtro = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(filtro, PackageManager.ResolveInfoFlags.of(0))
        } else {
            pm.queryIntentActivities(filtro, 0)
        }
        return apps
            .filter { it.activityInfo.packageName != appContext.packageName }
            .map {
                val etiqueta = it.loadLabel(pm).toString()
                Entrada(etiqueta, normalizar(etiqueta), it.activityInfo.packageName, it.activityInfo.name)
            }
    }

    suspend fun ejecutar(intencion: Intencion): ResultadoComando = when (intencion) {
        is Intencion.CrearNota -> crearNota(intencion.contenido)
        is Intencion.AbrirAplicacion ->
            withContext(Dispatchers.Default) { abrirAplicacion(intencion.nombreApp) }
        is Intencion.ReproducirMusica -> reproducirMusica(intencion.consulta)
        is Intencion.ControlSistema -> controlarSistema(intencion.accion, intencion.valor)
        is Intencion.ConfigurarAlarma -> configurarAlarma(intencion.hora, intencion.minuto, intencion.etiqueta)
        is Intencion.ConfigurarTemporizador -> configurarTemporizador(intencion.segundos, intencion.etiqueta)
        is Intencion.NavegarDestino -> navegarDestino(intencion.destino)
        is Intencion.LlamarContacto -> llamarContacto(intencion.objetivo)
        is Intencion.GenerarDocumento -> generarDocumento(intencion.titulo, intencion.contenido, intencion.formato)
        is Intencion.ConsultaIA ->
            ResultadoComando(false, "Esta consulta necesita conexión con mi servicio de inteligencia.")
    }

    // --- Generación local de documentos (.pdf, .txt, .md) ---------------------------------

    private suspend fun generarDocumento(
        titulo: String,
        contenido: String,
        formato: String
    ): ResultadoComando {
        return generadorDocumentos.generar(titulo, contenido, formato).fold(
            onSuccess = { adjunto ->
                ResultadoComando(
                    exito = true,
                    mensaje = "Aquí tienes tu archivo ${adjunto.name}.",
                    adjuntos = listOf(adjunto)
                )
            },
            onFailure = { err ->
                ResultadoComando(
                    exito = false,
                    mensaje = err.message ?: "No pude generar el documento."
                )
            }
        )
    }

    // --- Control de Sistema (Linterna, Volumen, Brillo, Wi-Fi, Bluetooth, Batería) --------

    private fun controlarSistema(accion: String, valor: String): ResultadoComando = when (accion) {
        "linterna" -> controlarLinterna(valor != "apagar" && valor != "off" && valor != "desactivar")
        "volumen" -> controlarVolumen(valor)
        "brillo" -> controlarBrillo(valor)
        "wifi" -> abrirPanelConectividad(wifi = true, valor = valor)
        "bluetooth" -> abrirPanelConectividad(wifi = false, valor = valor)
        "no_molestar" -> controlarNoMolestar(valor)
        "bateria" -> consultarBateria()
        "multimedia" -> controlarMultimedia(valor)
        "memoria_ram" -> consultarRam()
        "almacenamiento" -> consultarAlmacenamiento()
        else -> ResultadoComando(false, "No pude ejecutar la acción de sistema «$accion».")
    }

    private fun controlarLinterna(encender: Boolean): ResultadoComando = try {
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return ResultadoComando(false, "No pude acceder al control de la linterna.")

        val cameraId = cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            val tieneFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val esTrasera = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            tieneFlash && esTrasera
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ResultadoComando(false, "Este dispositivo no tiene flash disponible.")

        cm.setTorchMode(cameraId, encender)
        ResultadoComando(true, if (encender) "Linterna encendida." else "Linterna apagada.")
    } catch (_: Exception) {
        ResultadoComando(false, "No pude controlar la linterna porque la cámara está en uso.")
    }

    private fun controlarVolumen(valor: String): ResultadoComando = try {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val pct = valor.toIntOrNull()
        when {
            pct != null -> {
                val objetivo = ((pct.coerceIn(0, 100) * max) / 100.0).toInt().coerceIn(0, max)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, objetivo, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Volumen multimedia al ${pct.coerceIn(0, 100)} %.")
            }
            valor == "subir" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Subiendo el volumen.")
            }
            valor == "bajar" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Bajando el volumen.")
            }
            valor == "apagar" || valor == "silenciar" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Volumen silenciado.")
            }
            valor == "activar" || valor == "encender" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Sonido activado.")
            }
            else -> {
                val actualPct = if (max > 0) (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max else 0
                ResultadoComando(true, "El volumen multimedia está al $actualPct %.")
            }
        }
    } catch (_: Exception) {
        ResultadoComando(false, "No pude ajustar el volumen.")
    }

    private fun controlarBrillo(valor: String): ResultadoComando {
        if (!Settings.System.canWrite(appContext)) {
            iniciar(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            return ResultadoComando(true, "Abriendo los ajustes de pantalla para ajustar el brillo.")
        }
        return try {
            val resolver = appContext.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val actual = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val pct = valor.toIntOrNull()
            val nuevo = when {
                pct != null -> ((pct.coerceIn(1, 100) * 255) / 100.0).toInt().coerceIn(5, 255)
                valor == "subir" -> (actual + 50).coerceAtMost(255)
                valor == "bajar" -> (actual - 50).coerceAtLeast(10)
                else -> actual
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, nuevo)
            val pctFinal = (nuevo * 100) / 255
            ResultadoComando(true, "Brillo ajustado al $pctFinal %.")
        } catch (_: Exception) {
            iniciar(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            ResultadoComando(true, "Abriendo los ajustes de pantalla.")
        }
    }

    private fun abrirPanelConectividad(wifi: Boolean, valor: String = "abrir"): ResultadoComando {
        val intent = if (wifi) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
        } else {
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        }
        val nombre = if (wifi) "Wi-Fi" else "Bluetooth"
        val accionTexto = when (valor) {
            "encender", "activar" -> " para activarlo"
            "apagar", "desactivar" -> " para desactivarlo"
            else -> ""
        }
        return if (iniciar(intent)) {
            ResultadoComando(true, "Abriendo el panel de $nombre$accionTexto.")
        } else {
            ResultadoComando(false, "No pude abrir la configuración de $nombre.")
        }
    }

    private fun controlarNoMolestar(valor: String): ResultadoComando {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            iniciar(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return ResultadoComando(false, "Concede acceso a No molestar para que Iris pueda activarlo automáticamente.")
        }
        val apagar = valor == "apagar" || valor == "desactivar"
        nm.setInterruptionFilter(
            if (apagar) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        return ResultadoComando(true, if (apagar) "Modo No molestar desactivado." else "Modo No molestar activado.")
    }

    private fun consultarBateria(): ResultadoComando {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val nivel = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val statusIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = statusIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val cargando = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val sufijo = if (cargando) " (cargando)" else ""
        return ResultadoComando(true, "Tienes un $nivel % de batería$sufijo.")
    }

    private fun controlarMultimedia(valor: String): ResultadoComando = try {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (valor) {
            "pausar" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "reproducir" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "siguiente" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "anterior" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "detener" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        val texto = when (valor) {
            "pausar" -> "Reproducción pausada."
            "reproducir" -> "Reproducción reanudada."
            "siguiente" -> "Siguiente pista."
            "anterior" -> "Pista anterior."
            "detener" -> "Reproducción detenida."
            else -> "Control multimedia enviado."
        }
        ResultadoComando(true, texto)
    } catch (_: Exception) {
        ResultadoComando(false, "No pude controlar la reproducción multimedia.")
    }

    private fun consultarRam(): ResultadoComando {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val libreMb = info.availMem / (1024L * 1024L)
        val totalMb = info.totalMem / (1024L * 1024L)
        return ResultadoComando(true, "Tienes $libreMb MB de RAM disponibles de $totalMb MB totales.")
    }

    private fun consultarAlmacenamiento(): ResultadoComando {
        val stat = StatFs(appContext.filesDir.absolutePath)
        val libreGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
        return ResultadoComando(true, String.format(Locale.US, "Quedan %.1f GB libres en el almacenamiento interno.", libreGb))
    }

    // --- Alarmas y Temporizadores ----------------------------------------------------------

    private fun configurarTemporizador(segundos: Int, etiqueta: String): ResultadoComando {
        if (segundos <= 0) {
            return ResultadoComando(false, "Indica una duración válida para el temporizador.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, segundos)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (etiqueta.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta)
        }
        return if (iniciar(intent)) {
            val tiempo = formatearDuracion(segundos)
            val nombre = if (etiqueta.isNotBlank()) " ($etiqueta)" else ""
            ResultadoComando(true, "Temporizador configurado: $tiempo$nombre.")
        } else {
            ResultadoComando(false, "No encontré una aplicación de reloj compatible para iniciar el temporizador.")
        }
    }

    private fun configurarAlarma(hora: Int, minuto: Int, etiqueta: String): ResultadoComando {
        val h = hora.coerceIn(0, 23)
        val m = minuto.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (etiqueta.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta)
        }
        return if (iniciar(intent)) {
            val horaTexto = String.format(Locale.getDefault(), "%02d:%02d", h, m)
            val nombre = if (etiqueta.isNotBlank()) " ($etiqueta)" else ""
            ResultadoComando(true, "Alarma configurada a las $horaTexto$nombre.")
        } else {
            ResultadoComando(false, "No encontré una aplicación de reloj compatible para poner la alarma.")
        }
    }

    private fun formatearDuracion(totalSegundos: Int): String {
        val horas = totalSegundos / 3600
        val minutos = (totalSegundos % 3600) / 60
        val segundos = totalSegundos % 60
        return buildList {
            if (horas > 0) add(if (horas == 1) "1 hora" else "$horas horas")
            if (minutos > 0) add(if (minutos == 1) "1 minuto" else "$minutos minutos")
            if (segundos > 0) add(if (segundos == 1) "1 segundo" else "$segundos segundos")
        }.joinToString(" y ")
    }

    // --- Navegación GPS y Llamadas ---------------------------------------------------------

    private fun navegarDestino(destino: String): ResultadoComando {
        val limpio = destino.trim()
        if (limpio.isEmpty()) return ResultadoComando(false, "¿A qué lugar quieres ir?")
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(limpio)}")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        return if (iniciar(intent)) {
            ResultadoComando(true, "Iniciando ruta hacia $limpio.")
        } else {
            ResultadoComando(false, "No encontré una aplicación de mapas instalada.")
        }
    }

    private fun llamarContacto(objetivo: String): ResultadoComando {
        val limpio = objetivo.trim()
        if (limpio.isEmpty()) return ResultadoComando(false, "¿A quién quieres llamar?")

        val soloDigitos = limpio.filter { it.isDigit() || it == '+' }
        if (soloDigitos.length >= 3 && limpio.count { it.isLetter() } == 0) {
            val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(soloDigitos)}"))
            return if (iniciar(dial)) {
                ResultadoComando(true, "Marcando al $limpio.")
            } else {
                ResultadoComando(false, "No pude abrir la aplicación de teléfono.")
            }
        }

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            buscarTelefonoContacto(limpio)?.let { numero ->
                val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(numero)}"))
                if (iniciar(dial)) {
                    return ResultadoComando(true, "Preparando llamada a $limpio.")
                }
            }
        }

        return if (iniciar(Intent(Intent.ACTION_DIAL))) {
            ResultadoComando(true, "Abriendo el marcador para llamar a $limpio.")
        } else {
            ResultadoComando(false, "No pude abrir la aplicación de teléfono.")
        }
    }

    private fun buscarTelefonoContacto(nombre: String): String? = try {
        val uri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
            Uri.encode(nombre)
        )
        appContext.contentResolver.query(
            uri,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            null,
            null,
            null
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (_: Exception) {
        null
    }

    // --- Notas: delegar el guardado a una aplicación instalada ----------------------------

    private fun crearNota(texto: String): ResultadoComando {
        if (texto.isBlank()) {
            return ResultadoComando(false, "¿Qué quieres anotar?")
        }

        val compartir = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, texto)
        }

        return try {
            val selector = Intent.createChooser(compartir, "Guardar nota con…").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(selector)
            ResultadoComando(true, "Elige una aplicación de notas para guardar el texto.")
        } catch (_: Exception) {
            ResultadoComando(false, "No pude abrir las aplicaciones disponibles para compartir la nota.")
        }
    }

    // --- Abrir aplicaciones ----------------------------------------------------------------

    private fun abrirAplicacion(nombre: String): ResultadoComando {
        if (nombre.isBlank()) return ResultadoComando(false, "¿Qué aplicación quieres abrir?")
        val trimNombre = nombre.trim()
        if (trimNombre.contains('.') && !trimNombre.contains(' ')) {
            pm.getLaunchIntentForPackage(trimNombre)?.let { intent ->
                return lanzar(intent, "Abriendo $trimNombre")
            }
        }

        val buscado = normalizar(trimNombre)
        if ("musicolet" in buscado) {
            val intent = pm.getLaunchIntentForPackage(PAQUETE_MUSICOLET)
                ?: return ResultadoComando(false, "Musicolet no está instalado.")
            return lanzar(intent, "Abriendo Musicolet")
        }

        val app = buscarApp(buscado)
            ?: return ResultadoComando(false, "No encontré una app llamada «$nombre».")
        return lanzar(app.intent, "Abriendo ${app.etiqueta}")
    }

    private fun buscarApp(buscado: String): Candidata? {
        fun mejor(lista: List<Entrada>): Candidata? {
            val (entrada, puntos) = lista
                .map { it to puntaje(buscado, it.normalizada, it.paquete) }
                .filter { it.second > 0 }
                .maxWithOrNull(
                    compareBy<Pair<Entrada, Int>>({ it.second }, { -it.first.etiqueta.length })
                ) ?: return null
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(entrada.paquete, entrada.clase)
            return Candidata(entrada.etiqueta, intent, puntos)
        }
        return mejor(obtenerIndice()) ?: mejor(obtenerIndice(forzar = true))
    }

    private fun puntaje(q: String, etiqueta: String, paquete: String): Int {
        val qc = q.replace(" ", "")
        val ec = etiqueta.replace(" ", "")
        return when {
            etiqueta == q -> 100
            ec == qc -> 95
            etiqueta.startsWith(q) -> 85
            q in etiqueta -> 70
            etiqueta.length >= 3 && etiqueta in q -> 60
            q.split(" ").all { it in etiqueta } -> 50
            qc.length >= 4 && qc in paquete -> 30
            else -> 0
        }
    }

    // --- Música (Musicolet) ----------------------------------------------------------------

    private fun reproducirMusica(consulta: String): ResultadoComando {
        val abrir = pm.getLaunchIntentForPackage(PAQUETE_MUSICOLET)
            ?: return ResultadoComando(false, "Musicolet no está instalado.")

        if (consulta.isNotBlank()) {
            val buscar = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .setPackage(PAQUETE_MUSICOLET)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                .putExtra(SearchManager.QUERY, consulta)
            if (iniciar(buscar)) {
                return ResultadoComando(true, "Buscando «$consulta» en Musicolet")
            }
        }
        return lanzar(abrir, "Musicolet abierto")
    }

    // --- Utilidades ------------------------------------------------------------------------

    private fun iniciar(intent: Intent): Boolean = try {
        appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }

    private fun lanzar(intent: Intent, exito: String) =
        if (iniciar(intent)) ResultadoComando(true, exito)
        else ResultadoComando(false, "Android no me dejó abrir esa app desde segundo plano.")
}
