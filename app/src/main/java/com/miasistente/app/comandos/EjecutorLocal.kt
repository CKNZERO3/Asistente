package com.miasistente.app.comandos

import android.Manifest
import android.app.NotificationManager
import android.app.SearchManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.miasistente.app.accesibilidad.IrisAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min

/**
 * Ejecuta intenciones locales del sistema, reloj, apps, navegación, multimedia
 * y redacción externa sin depender de la nube.
 */
class EjecutorLocal(context: Context) {

    companion object {
        const val PAQUETE_MUSICOLET = "in.krosbits.musicolet"

        @Volatile private var cache: List<Entrada>? = null
        private val bloqueo = Any()

        /** Mapa de sinónimos funcionales para encontrar apps por categoría o alias. */
        private val SINONIMOS_FUNCIONALES: Map<String, List<String>> = mapOf(
            "correo" to listOf("gmail", "outlook", "protonmail", "samsung email", "k-9", "yahoo mail", "spark"),
            "email" to listOf("gmail", "outlook", "protonmail", "samsung email", "k-9"),
            "mail" to listOf("gmail", "outlook", "protonmail", "samsung email", "k-9"),
            "navegador" to listOf("chrome", "brave", "firefox", "edge", "samsung internet", "opera", "duckduckgo"),
            "browser" to listOf("chrome", "brave", "firefox", "edge", "samsung internet", "opera"),
            "internet" to listOf("chrome", "brave", "firefox", "edge", "samsung internet"),
            "musica" to listOf("musicolet", "spotify", "youtube music", "deezer", "apple music", "vlc"),
            "reproductor" to listOf("musicolet", "spotify", "vlc", "youtube music"),
            "mensajes" to listOf("whatsapp", "telegram", "mensajes", "messages", "signal"),
            "mensajeria" to listOf("whatsapp", "telegram", "mensajes", "signal"),
            "chat" to listOf("whatsapp", "telegram", "messenger", "discord"),
            "redes" to listOf("instagram", "facebook", "vk", "x", "twitter", "tiktok", "threads"),
            "notas" to listOf("keep", "google keep", "notas", "notes", "samsung notes", "notion"),
            "mapas" to listOf("maps", "google maps", "waze"),
            "gps" to listOf("maps", "google maps", "waze"),
            "camara" to listOf("camara", "camera"),
            "fotos" to listOf("fotos", "google photos", "galeria", "gallery"),
            "galeria" to listOf("galeria", "gallery", "fotos", "google photos"),
            "reloj" to listOf("reloj", "clock"),
            "ajustes" to listOf("ajustes", "configuracion", "settings"),
            "configuracion" to listOf("configuracion", "ajustes", "settings"),
            "calculadora" to listOf("calculadora", "calculator"),
            "calendario" to listOf("calendario", "calendar")
        )
    }

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager

    private class Candidata(val etiqueta: String, val paquete: String, val intent: Intent, val puntaje: Int)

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
            pm.queryIntentActivities(
                filtro,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            pm.queryIntentActivities(filtro, PackageManager.MATCH_ALL)
        }
        return apps
            .filter { it.activityInfo.packageName != appContext.packageName }
            .distinctBy { "${it.activityInfo.packageName}/${it.activityInfo.name}" }
            .map {
                val etiqueta = it.loadLabel(pm).toString()
                Entrada(etiqueta, normalizar(etiqueta), it.activityInfo.packageName, it.activityInfo.name)
            }
    }

    suspend fun ejecutar(intencion: Intencion): ResultadoComando = when (intencion) {
        is Intencion.CrearNota -> crearNota(intencion.contenido)
        is Intencion.AbrirAplicacion ->
            withContext(Dispatchers.Default) { abrirAplicacion(intencion.nombreApp) }
        is Intencion.CerrarAplicacion ->
            withContext(Dispatchers.Default) { cerrarAplicacion(intencion.nombreApp, intencion.forzar) }
        is Intencion.ReproducirMusica -> reproducirMusica(intencion.consulta)
        is Intencion.ControlSistema -> controlarSistema(intencion.accion, intencion.valor)
        is Intencion.ConfigurarAlarma -> configurarAlarma(intencion.hora, intencion.minuto, intencion.etiqueta)
        is Intencion.ConfigurarTemporizador -> configurarTemporizador(intencion.segundos, intencion.etiqueta)
        is Intencion.CancelarAlarmaTemporizador -> cancelarAlarmaOTemporizador(intencion.tipo, intencion.etiqueta)
        is Intencion.RedactarExterno ->
            withContext(Dispatchers.Default) {
                redactarExterno(
                    app = intencion.app,
                    destinatario = intencion.destinatario,
                    asunto = intencion.asunto,
                    texto = intencion.texto,
                    enviar = intencion.enviar
                )
            }
        is Intencion.NavegarDestino -> navegarDestino(intencion.destino)
        is Intencion.LlamarContacto -> llamarContacto(intencion.objetivo)
        is Intencion.ConsultaIA ->
            ResultadoComando(false, "Esta consulta necesita conexión con mi servicio de inteligencia.")
    }

    // --- Control Simétrico de Sistema ------------------------------------------------------

    private suspend fun controlarSistema(accion: String, valor: String): ResultadoComando = when (accion) {
        "linterna" -> controlarLinterna(esAccionActivar(valor))
        "volumen" -> controlarVolumen(valor)
        "brillo" -> controlarBrillo(valor)
        "wifi" -> controlarWifi(valor)
        "bluetooth" -> controlarBluetooth(valor)
        "no_molestar" -> controlarNoMolestar(valor)
        "multimedia" -> controlarMultimedia(valor)
        "bateria" -> consultarBateria()
        else -> ResultadoComando(false, "No pude ejecutar la acción de sistema «$accion».")
    }

    private fun esAccionActivar(valor: String): Boolean {
        val v = normalizar(valor)
        return v !in setOf("apagar", "off", "desactivar", "detener", "pausar", "quitar", "false", "0")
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
            valor == "apagar" || valor == "silenciar" || valor == "desactivar" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                ResultadoComando(true, "Volumen silenciado.")
            }
            valor == "encender" || valor == "activar" -> {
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
            if (valor == "encender" || valor == "activar" || valor == "automatico") {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
                return ResultadoComando(true, "Brillo automático activado.")
            }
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
                valor == "bajar" || valor == "apagar" -> (actual - 50).coerceAtLeast(10)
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

    @Suppress("DEPRECATION")
    private suspend fun controlarWifi(valor: String): ResultadoComando {
        val quiereEncender = valor in setOf("encender", "activar", "on")
        val quiereApagar = valor in setOf("apagar", "desactivar", "off")

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && (quiereEncender || quiereApagar)) {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null && runCatching { wm.setWifiEnabled(quiereEncender) }.getOrDefault(false)) {
                return ResultadoComando(true, if (quiereEncender) "Wi-Fi encendido." else "Wi-Fi apagado.")
            }
        }

        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        if (!iniciar(intent)) {
            return ResultadoComando(false, "No pude abrir la configuración de Wi-Fi.")
        }

        if ((quiereEncender || quiereApagar) && IrisAccessibilityService.estaActivo()) {
            delay(550)
            if (IrisAccessibilityService.alternarInterruptorEnPantalla("wi-fi", quiereEncender)) {
                return ResultadoComando(true, if (quiereEncender) "Wi-Fi encendido." else "Wi-Fi apagado.")
            }
        }

        val estadoTexto = when {
            quiereEncender -> "Abriendo el panel de Wi-Fi para activarlo."
            quiereApagar -> "Abriendo el panel de Wi-Fi para desactivarlo."
            else -> "Abriendo el panel de Wi-Fi."
        }
        return ResultadoComando(true, estadoTexto)
    }

    @Suppress("DEPRECATION")
    private suspend fun controlarBluetooth(valor: String): ResultadoComando {
        val quiereEncender = valor in setOf("encender", "activar", "on")
        val quiereApagar = valor in setOf("apagar", "desactivar", "off")

        if ((quiereEncender || quiereApagar) && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val tienePermiso = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            if (tienePermiso) {
                val adapter = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                if (adapter != null) {
                    val ok = runCatching {
                        if (quiereEncender) adapter.enable() else adapter.disable()
                    }.getOrDefault(false)
                    if (ok) {
                        return ResultadoComando(true, if (quiereEncender) "Bluetooth encendido." else "Bluetooth apagado.")
                    }
                }
            }
        }

        if (!iniciar(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))) {
            return ResultadoComando(false, "No pude abrir la configuración de Bluetooth.")
        }

        if ((quiereEncender || quiereApagar) && IrisAccessibilityService.estaActivo()) {
            delay(550)
            if (IrisAccessibilityService.alternarInterruptorEnPantalla("bluetooth", quiereEncender)) {
                return ResultadoComando(true, if (quiereEncender) "Bluetooth encendido." else "Bluetooth apagado.")
            }
        }

        val estadoTexto = when {
            quiereEncender -> "Abriendo ajustes de Bluetooth para activarlo."
            quiereApagar -> "Abriendo ajustes de Bluetooth para desactivarlo."
            else -> "Abriendo configuración de Bluetooth."
        }
        return ResultadoComando(true, estadoTexto)
    }

    private fun controlarNoMolestar(valor: String): ResultadoComando {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            iniciar(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return ResultadoComando(false, "Concede acceso a No molestar para que Iris pueda activarlo automáticamente.")
        }
        val apagar = valor in setOf("apagar", "desactivar", "quitar", "off")
        nm.setInterruptionFilter(
            if (apagar) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        return ResultadoComando(true, if (apagar) "Modo No molestar desactivado." else "Modo No molestar activado.")
    }

    private fun controlarMultimedia(valor: String): ResultadoComando = try {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val v = normalizar(valor)
        val (keyCode, mensaje) = when {
            v in setOf("pausar", "pausa") ->
                KeyEvent.KEYCODE_MEDIA_PAUSE to "Reproducción pausada."
            v in setOf("detener", "apagar", "parar", "stop", "desactivar") ->
                KeyEvent.KEYCODE_MEDIA_STOP to "Reproducción detenida."
            v == "siguiente" ->
                KeyEvent.KEYCODE_MEDIA_NEXT to "Siguiente pista."
            v == "anterior" ->
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Pista anterior."
            else ->
                KeyEvent.KEYCODE_MEDIA_PLAY to "Reproducción iniciada."
        }
        val ahora = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(ahora, ahora, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(ahora, ahora, KeyEvent.ACTION_UP, keyCode, 0))
        ResultadoComando(true, mensaje)
    } catch (_: Exception) {
        ResultadoComando(false, "No pude controlar la reproducción multimedia.")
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

    // --- Alarmas y Temporizadores (Simétricos: configurar y cancelar/detener) --------------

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

    private fun cancelarAlarmaOTemporizador(tipo: String, etiqueta: String): ResultadoComando {
        val esTemporizador = normalizar(tipo).contains("temp")
        return if (esTemporizador) {
            val dismiss = Intent(AlarmClock.ACTION_DISMISS_TIMER).apply {
                if (etiqueta.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta)
            }
            if (iniciar(dismiss) || iniciar(Intent(AlarmClock.ACTION_SHOW_TIMERS))) {
                val sufijo = if (etiqueta.isNotBlank()) " ($etiqueta)" else ""
                ResultadoComando(true, "Temporizador detenido$sufijo.")
            } else {
                ResultadoComando(false, "No encontré un temporizador activo para detener.")
            }
        } else {
            val dismiss = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
                putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT)
                if (etiqueta.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta)
            }
            if (iniciar(dismiss) || iniciar(Intent(AlarmClock.ACTION_SHOW_ALARMS))) {
                val sufijo = if (etiqueta.isNotBlank()) " ($etiqueta)" else ""
                ResultadoComando(true, "Alarma cancelada$sufijo.")
            } else {
                ResultadoComando(false, "No encontré una alarma compatible para cancelar.")
            }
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

    // --- Abrir y Cerrar Aplicaciones (Índice Dinámico con Búsqueda Difusa + 2 Pasos) -------

    private fun abrirAplicacion(nombre: String): ResultadoComando {
        if (nombre.isBlank()) return ResultadoComando(false, "¿Qué aplicación quieres abrir?")
        val buscado = normalizar(nombre)

        if ("musicolet" in buscado) {
            val intent = pm.getLaunchIntentForPackage(PAQUETE_MUSICOLET)
                ?: return ResultadoComando(false, "Musicolet no está instalado.")
            return lanzar(intent, "Abriendo Musicolet")
        }

        val app = buscarApp(buscado)
            ?: return ResultadoComando(false, "No encontré una app llamada «$nombre».")
        return lanzar(app.intent, "Abriendo ${app.etiqueta}")
    }

    /**
     * Cierre de aplicaciones en 2 pasos:
     * 1. Sale al inicio mediante GLOBAL_ACTION_HOME para cerrar la vista activa al instante.
     * 2. Si `forzar == true` y se especifica una app concreta, abre la ficha del sistema
     *    (ACTION_APPLICATION_DETAILS_SETTINGS) y dispara el clic sobre "Forzar detención".
     */
    private suspend fun cerrarAplicacion(nombreApp: String, forzar: Boolean): ResultadoComando {
        val salioAlInicio = IrisAccessibilityService.irAlInicio()
        if (!salioAlInicio) {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            iniciar(home)
        }

        if (!forzar || nombreApp.isBlank()) {
            val etiqueta = if (nombreApp.isNotBlank()) " ($nombreApp)" else ""
            return ResultadoComando(true, "Cerrando la pantalla activa$etiqueta y volviendo al inicio.")
        }

        val app = buscarApp(normalizar(nombreApp))
            ?: return ResultadoComando(false, "No encontré la aplicación «$nombreApp» para forzar su cierre.")

        if (!IrisAccessibilityService.estaActivo()) {
            val detalles = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", app.paquete, null)
            }
            iniciar(detalles)
            return ResultadoComando(
                true,
                "Abriendo información de ${app.etiqueta}. Activa el servicio de accesibilidad de Iris para pulsar «Forzar detención» automáticamente."
            )
        }

        delay(280)
        IrisAccessibilityService.solicitarForzarDetencion(app.etiqueta)
        val detalles = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", app.paquete, null)
        }
        return if (iniciar(detalles)) {
            ResultadoComando(true, "Forzando detención de ${app.etiqueta}.")
        } else {
            ResultadoComando(false, "No pude abrir los ajustes de ${app.etiqueta}.")
        }
    }

    private fun buscarApp(buscado: String): Candidata? {
        val candidatosBusqueda = expandirSinonimos(buscado)

        fun mejor(lista: List<Entrada>): Candidata? {
            var mejorEntrada: Entrada? = null
            var mejorPuntaje = 0

            for (entrada in lista) {
                val puntos = candidatosBusqueda.maxOf { alias ->
                    puntajeDifuso(alias, entrada.normalizada, entrada.paquete)
                }
                if (puntos > mejorPuntaje ||
                    (puntos == mejorPuntaje && puntos > 0 && entrada.etiqueta.length < (mejorEntrada?.etiqueta?.length ?: Int.MAX_VALUE))
                ) {
                    mejorPuntaje = puntos
                    mejorEntrada = entrada
                }
            }

            val elegida = mejorEntrada ?: return null
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(elegida.paquete, elegida.clase)
            return Candidata(elegida.etiqueta, elegida.paquete, intent, mejorPuntaje)
        }

        return mejor(obtenerIndice()) ?: mejor(obtenerIndice(forzar = true))
    }

    private fun expandirSinonimos(buscado: String): List<String> {
        val limpio = buscado.trim()
        val extras = SINONIMOS_FUNCIONALES[limpio].orEmpty()
        return (listOf(limpio) + extras).distinct()
    }

    private fun puntajeDifuso(q: String, etiqueta: String, paquete: String): Int {
        if (q.isEmpty()) return 0
        val qc = q.replace(" ", "")
        val ec = etiqueta.replace(" ", "")
        val paqueteCorto = normalizar(paquete.substringAfterLast('.'))

        return when {
            etiqueta == q -> 100
            ec == qc -> 96
            etiqueta.startsWith(q) -> 88
            q in etiqueta -> 74
            etiqueta.length >= 3 && etiqueta in q -> 64
            q.split(" ").filter { it.isNotBlank() }.all { it in etiqueta } -> 56
            qc.length >= 4 && qc in normalizar(paquete) -> 45
            else -> {
                // Coincidencia aproximada (fuzzy matching) por distancia de Levenshtein
                val distEtiqueta = distanciaLevenshtein(qc, ec)
                val maxLen = maxOf(qc.length, ec.length)
                val similitud = if (maxLen > 0) 1.0 - (distEtiqueta.toDouble() / maxLen) else 0.0
                val distPaquete = if (paqueteCorto.length >= 3) distanciaLevenshtein(qc, paqueteCorto) else 99

                when {
                    qc.length >= 4 && distEtiqueta <= 1 -> 82
                    qc.length >= 5 && distEtiqueta <= 2 && similitud >= 0.68 -> 68
                    qc.length >= 4 && distPaquete <= 1 -> 60
                    similitud >= 0.72 -> (similitud * 80).toInt()
                    else -> 0
                }
            }
        }
    }

    private fun distanciaLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val costo = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + costo)
                prev = temp
            }
        }
        return dp[b.length]
    }

    // --- Redacción y Escritura en Apps Externas (2 Capas) ---------------------------------

    private suspend fun redactarExterno(
        app: String,
        destinatario: String,
        asunto: String,
        texto: String,
        enviar: Boolean
    ): ResultadoComando {
        val appNorm = normalizar(app.trim())
        val destLimpio = destinatario.trim()
        val asuntoLimpio = asunto.trim()
        val textoLimpio = texto.trim()

        if (textoLimpio.isEmpty() && destLimpio.isEmpty()) {
            return ResultadoComando(false, "¿Qué texto quieres escribir o enviar?")
        }

        // Capa 2 directa: inyección en el campo editable visible en la pantalla actual
        if (appNorm in setOf("pantalla", "actual", "aqui", "chat", "activo")) {
            return inyectarEnPantallaActiva(textoLimpio, enviar)
        }

        val candidata = if (appNorm.isNotEmpty()) buscarApp(appNorm) else null
        val pkg = candidata?.paquete.orEmpty()
        val etiquetaApp = candidata?.etiqueta ?: app.ifBlank { "la aplicación" }

        // Canal B: Clientes de Correo (Gmail, Outlook, ProtonMail, Samsung Email, K-9)
        if (esClienteCorreo(appNorm, pkg)) {
            val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                if (destLimpio.contains("@")) {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(destLimpio))
                }
                if (asuntoLimpio.isNotEmpty()) {
                    putExtra(Intent.EXTRA_SUBJECT, asuntoLimpio)
                }
                if (textoLimpio.isNotEmpty()) {
                    putExtra(Intent.EXTRA_TEXT, textoLimpio)
                }
                if (pkg.isNotEmpty()) setPackage(pkg)
            }
            if (iniciar(mailIntent)) {
                return ResultadoComando(true, "Borrador de correo preparado en $etiquetaApp.")
            }
        }

        // Canal C: Navegadores Web (Chrome, Brave, Firefox, Edge, Samsung Internet)
        if (esNavegadorWeb(appNorm, pkg)) {
            val objetivoWeb = textoLimpio.ifBlank { destLimpio }
            val uri = construirUriWeb(objetivoWeb)
            val webIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (pkg.isNotEmpty()) setPackage(pkg)
            }
            if (iniciar(webIntent)) {
                return ResultadoComando(true, "Abriendo «$objetivoWeb» en $etiquetaApp.")
            }
        }

        // Canal A: Mensajería y Redes Sociales (WhatsApp, Telegram, Facebook, Instagram, VK)
        if (destLimpio.isNotEmpty()) {
            if ("whatsapp" in appNorm || "whatsapp" in pkg) {
                val telefono = destLimpio.filter { it.isDigit() }
                if (telefono.length >= 7) {
                    val waUri = Uri.parse("https://wa.me/$telefono?text=${Uri.encode(textoLimpio)}")
                    val waIntent = Intent(Intent.ACTION_VIEW, waUri).apply {
                        if (pkg.isNotEmpty()) setPackage(pkg)
                    }
                    if (iniciar(waIntent)) {
                        return ResultadoComando(true, "Mensaje preparado para $destLimpio en $etiquetaApp.")
                    }
                }
            }
            if ("telegram" in appNorm || "telegram" in pkg) {
                val usuarioTg = destLimpio.removePrefix("@").trim()
                val tgUri = if (usuarioTg.isNotEmpty() && !usuarioTg.contains(" ")) {
                    Uri.parse("https://t.me/$usuarioTg?text=${Uri.encode(textoLimpio)}")
                } else {
                    Uri.parse("tg://msg?text=${Uri.encode(textoLimpio)}")
                }
                val tgIntent = Intent(Intent.ACTION_VIEW, tgUri).apply {
                    if (pkg.isNotEmpty()) setPackage(pkg)
                }
                if (iniciar(tgIntent)) {
                    return ResultadoComando(true, "Mensaje preparado para $destLimpio en $etiquetaApp.")
                }
            }
        }

        // Intent.ACTION_SEND estándar con paquete fijado
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            if (asuntoLimpio.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, asuntoLimpio)
            putExtra(Intent.EXTRA_TEXT, textoLimpio)
            if (pkg.isNotEmpty()) setPackage(pkg)
        }

        if (pkg.isNotEmpty()) {
            if (iniciar(sendIntent)) {
                return ResultadoComando(true, "Texto listo en $etiquetaApp.")
            }
            // Capa 2: Si la app (ej. hilo abierto de Instagram/Facebook/VK) no acepta ACTION_SEND directo,
            // abrir la app e inyectar el texto en el nodo editable mediante IrisAccessibilityService
            if (candidata != null && iniciar(candidata.intent) && IrisAccessibilityService.estaActivo()) {
                delay(750)
                if (IrisAccessibilityService.inyectarTextoEnPantalla(textoLimpio, enviar)) {
                    val verbo = if (enviar) "enviado" else "escrito"
                    return ResultadoComando(true, "Texto $verbo directamente en $etiquetaApp.")
                }
            }
        } else {
            if (IrisAccessibilityService.estaActivo() &&
                IrisAccessibilityService.inyectarTextoEnPantalla(textoLimpio, enviar)
            ) {
                val verbo = if (enviar) "enviado" else "escrito"
                return ResultadoComando(true, "Texto $verbo en el campo activo.")
            }
            val chooser = Intent.createChooser(sendIntent, "Enviar o redactar con…").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { appContext.startActivity(chooser) }.isSuccess) {
                return ResultadoComando(true, "Elige la aplicación donde quieres enviar el texto.")
            }
        }

        return ResultadoComando(false, "No pude abrir $etiquetaApp para redactar el texto.")
    }

    private fun inyectarEnPantallaActiva(texto: String, enviar: Boolean): ResultadoComando {
        if (!IrisAccessibilityService.estaActivo()) {
            return ResultadoComando(
                false,
                "Activa el servicio de accesibilidad de Iris para escribir directamente en la pantalla abierta."
            )
        }
        return if (IrisAccessibilityService.inyectarTextoEnPantalla(texto, enviar)) {
            val verbo = if (enviar) "enviado" else "escrito"
            ResultadoComando(true, "Texto $verbo en la pantalla actual.")
        } else {
            ResultadoComando(false, "No encontré ningún cuadro de texto editable en esta pantalla.")
        }
    }

    private fun esClienteCorreo(appNorm: String, pkg: String): Boolean {
        val claves = listOf("gmail", "outlook", "protonmail", "mail", "correo", "k9", "k-9", "yahoo", "spark")
        return claves.any { it in appNorm || it in pkg }
    }

    private fun esNavegadorWeb(appNorm: String, pkg: String): Boolean {
        val claves = listOf("chrome", "brave", "firefox", "edge", "browser", "navegador", "opera", "duckduckgo", "sbrowser")
        return claves.any { it in appNorm || it in pkg }
    }

    private fun construirUriWeb(entrada: String): Uri {
        val limpio = entrada.trim()
        val pareceUrl = !limpio.contains(" ") &&
            (limpio.startsWith("http://", true) ||
                limpio.startsWith("https://", true) ||
                Regex("""^[a-zA-Z0-9-]+(\.[a-zA-Z]{2,})+(/.*)?$""").matches(limpio))
        return if (pareceUrl) {
            val conEsquema = if (limpio.startsWith("http://", true) || limpio.startsWith("https://", true)) {
                limpio
            } else {
                "https://$limpio"
            }
            Uri.parse(conEsquema)
        } else {
            Uri.parse("https://www.google.com/search?q=${Uri.encode(limpio)}")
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
