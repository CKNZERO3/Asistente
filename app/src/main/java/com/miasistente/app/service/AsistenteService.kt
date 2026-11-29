package com.miasistente.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.miasistente.app.MainActivity
import com.miasistente.app.audio.AudioRecorder
import com.miasistente.app.audio.VoiceDetector
import com.miasistente.app.audio.VoskModelManager
import com.miasistente.app.audio.VoskWakeWord
import com.miasistente.app.audio.WakeWordEngine
import com.miasistente.app.audio.tts.ElevenLabsTtsSynthesizer
import com.miasistente.app.audio.tts.VoiceSynthesizerRouter
import com.miasistente.app.comandos.ProcesadorComandos
import com.miasistente.app.data.Ajustes
import com.miasistente.app.data.SecureStorage
import com.miasistente.app.dominio.AssistantState
import com.miasistente.app.dominio.VoiceSynthesizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale

data class EstadoAudio(
    val capturando: Boolean = false,
    val hayVoz: Boolean = false,
    val nivelDb: Float = -90f,
    val error: String? = null,
    val preparandoModelo: Boolean = false,
    val progresoModelo: Int = -1,
    val palabraClave: String = "",
    val ultimoTexto: String = "",
    val activaciones: Int = 0
)

data class EventoComandoVoz(
    val comandoUsuario: String,
    val respuesta: String
)

private class ModeloDanadoException(causa: Throwable) : Exception(causa)

class AsistenteService : Service() {

    companion object {
        const val ACTION_START = "com.miasistente.app.action.START"
        const val ACTION_STOP = "com.miasistente.app.action.STOP"

        private const val TAG = "AsistenteService"
        private const val CHANNEL_ID = "asistente_escucha"
        private const val NOTIFICATION_ID = 1001
        private const val INTERVALO_UI_MS = 100L
        private const val TIMEOUT_DICTADO_MS = 12_000L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _estadoAudio = MutableStateFlow(EstadoAudio())
        val estadoAudio: StateFlow<EstadoAudio> = _estadoAudio.asStateFlow()

        private val _assistantState = MutableStateFlow(AssistantState.IDLE)
        val assistantState: StateFlow<AssistantState> = _assistantState.asStateFlow()

        private val _eventosComando = MutableSharedFlow<EventoComandoVoz>()
        val eventosComando: SharedFlow<EventoComandoVoz> = _eventosComando.asSharedFlow()

        fun updateAssistantState(state: AssistantState) {
            _assistantState.value = state
        }

        fun start(context: Context) {
            val intent = Intent(context, AsistenteService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AsistenteService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var trabajoInicio: Job? = null

    @Volatile private var grabador: AudioRecorder? = null
    @Volatile private var motor: WakeWordEngine? = null
    @Volatile private var destruido = false
    @Volatile private var escuchandoComandoNativo = false

    private val detector = VoiceDetector()
    private val procesador by lazy { ProcesadorComandos(applicationContext) }
    private val voiceRouter by lazy {
        val ajustes = Ajustes(applicationContext)
        val storage = SecureStorage(applicationContext)
        VoiceSynthesizerRouter(
            context = applicationContext,
            cloudEngine = ElevenLabsTtsSynthesizer(storage = storage, ajustes = ajustes),
            localEngine = object : VoiceSynthesizer {
                override val engineId: String = "local_sherpa_placeholder"
                override fun isAvailable(): Boolean = false
                override suspend fun speak(text: String): Result<Unit> =
                    Result.failure(UnsupportedOperationException("Motor TTS local aún no instalado."))
                override fun stop() = Unit
                override fun close() = Unit
            }
        )
    }

    private var ultimaActualizacionUi = 0L
    private var contadorActivaciones = 0

    override fun onCreate() {
        super.onCreate()
        crearCanalNotificacion()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> iniciarEnPrimerPlano()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun iniciarEnPrimerPlano() {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                crearNotificacion(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo iniciar en primer plano", e)
            _isRunning.value = false
            stopSelf()
            return
        }

        _isRunning.value = true
        Log.d(TAG, "Servicio iniciado")

        if (trabajoInicio?.isActive == true || grabador != null) return
        trabajoInicio = scope.launch { prepararYEscuchar() }
    }

    private suspend fun prepararYEscuchar() {
        val palabra = Ajustes.normalizar(Ajustes(applicationContext).palabraClave)
            .ifEmpty { Ajustes.PALABRA_POR_DEFECTO }

        _estadoAudio.value = EstadoAudio(preparandoModelo = true, palabraClave = palabra)
        _assistantState.update { AssistantState.THINKING }
        detector.reiniciar()
        ultimaActualizacionUi = 0L
        contadorActivaciones = 0

        val nuevoMotor: WakeWordEngine = try {
            cargarMotor(palabra)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModeloDanadoException) {
            Log.e(TAG, "Modelo dañado", e)
            fallar("El modelo de voz estaba dañado. Pulsa Activar para descargarlo de nuevo.")
            return
        } catch (e: IOException) {
            Log.e(TAG, "Fallo al preparar el modelo", e)
            fallar("No pude descargar el modelo de voz (≈ 39 MB). Revisa tu conexión a internet y el espacio libre.")
            return
        } catch (e: LinkageError) {
            Log.e(TAG, "No se pudo cargar la librería nativa", e)
            fallar("No se pudo cargar el motor de voz en este teléfono.")
            return
        } catch (e: Exception) {
            Log.e(TAG, "Error inesperado al preparar el motor", e)
            fallar("Error al preparar el reconocimiento de voz: ${e.message}")
            return
        }

        if (destruido) {
            nuevoMotor.close()
            return
        }
        motor = nuevoMotor
        _estadoAudio.update { it.copy(preparandoModelo = false, progresoModelo = -1) }
        _assistantState.update { AssistantState.IDLE }

        iniciarGrabadorWakeWord()
    }

    private fun iniciarGrabadorWakeWord() {
        if (destruido || grabador != null) return
        detector.reiniciar()
        val nuevoGrabador = AudioRecorder(applicationContext)
        val ok = nuevoGrabador.iniciar(
            onFrame = { muestras, cantidad -> procesarFrame(muestras, cantidad) },
            onError = { mensaje -> fallar(mensaje) }
        )
        if (ok) {
            grabador = nuevoGrabador
        }
    }

    private suspend fun cargarMotor(palabra: String): WakeWordEngine {
        if (!VoskModelManager.estaInstalado(applicationContext)) {
            actualizarProgreso(0)
            VoskModelManager.instalar(applicationContext) { porcentaje ->
                actualizarProgreso(porcentaje)
            }
        }

        actualizarProgreso(-1)
        return withContext(Dispatchers.Default) {
            try {
                VoskWakeWord(
                    VoskModelManager.directorioModelo(applicationContext).absolutePath,
                    palabra
                )
            } catch (e: IOException) {
                VoskModelManager.borrar(applicationContext)
                throw ModeloDanadoException(e)
            }
        }
    }

    private fun actualizarProgreso(porcentaje: Int) {
        _estadoAudio.update { it.copy(preparandoModelo = true, progresoModelo = porcentaje) }
    }

    private fun procesarFrame(muestras: ShortArray, cantidad: Int) {
        if (escuchandoComandoNativo || _assistantState.value == AssistantState.SPEAKING) return

        val voz = detector.procesar(muestras, cantidad)

        if (_isRunning.value &&
            _assistantState.value != AssistantState.THINKING &&
            _assistantState.value != AssistantState.SPEAKING
        ) {
            _assistantState.update {
                if (voz.hayVoz) AssistantState.LISTENING else AssistantState.IDLE
            }
        }

        val motorActual = motor
        val detectada = try {
            motorActual?.procesar(muestras, cantidad, voz.hayVoz) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Fallo en el motor de palabra clave", e)
            false
        }

        val textoMotor = motorActual?.ultimoTexto.orEmpty()
        if (detectada) {
            alDetectarPalabraClave()
            return
        }

        val ahora = SystemClock.elapsedRealtime()
        val actual = _estadoAudio.value
        val cambioDeVoz = voz.hayVoz != actual.hayVoz
        val cambioDeTexto = textoMotor != actual.ultimoTexto

        if (cambioDeVoz || cambioDeTexto || !actual.capturando ||
            ahora - ultimaActualizacionUi >= INTERVALO_UI_MS
        ) {
            ultimaActualizacionUi = ahora
            _estadoAudio.update {
                it.copy(
                    capturando = true,
                    hayVoz = voz.hayVoz,
                    nivelDb = voz.nivelDb,
                    ultimoTexto = textoMotor
                )
            }
        }
    }

    private fun alDetectarPalabraClave() {
        if (escuchandoComandoNativo || destruido) return
        escuchandoComandoNativo = true
        contadorActivaciones++

        voiceRouter.stop()
        grabador?.detener()
        grabador = null

        _assistantState.update { AssistantState.LISTENING }
        _estadoAudio.update {
            it.copy(
                activaciones = contadorActivaciones,
                hayVoz = true,
                ultimoTexto = ""
            )
        }

        scope.launch {
            try {
                delay(120L)
                val comando = transcribirComandoNativo()
                if (comando.isNullOrBlank()) {
                    Log.d(TAG, "Sin comando tras palabra clave; volviendo a modo espera")
                    return@launch
                }

                Log.d(TAG, "¡Comando transcrito! (#$contadorActivaciones) texto=«$comando»")
                _estadoAudio.update { it.copy(ultimoTexto = comando, hayVoz = false) }
                _assistantState.update { AssistantState.THINKING }

                val resultado = procesador.procesar(comando)
                _eventosComando.emit(
                    EventoComandoVoz(comandoUsuario = comando, respuesta = resultado.mensaje)
                )

                _assistantState.update { AssistantState.SPEAKING }
                val ttsResult = voiceRouter.speak(resultado.mensaje)
                if (ttsResult.isFailure) {
                    Log.w(TAG, "No se pudo sintetizar respuesta por voz", ttsResult.exceptionOrNull())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error procesando comando tras activación", e)
            } finally {
                escuchandoComandoNativo = false
                _assistantState.update { AssistantState.IDLE }
                _estadoAudio.update { it.copy(hayVoz = false) }
                if (!destruido && _isRunning.value) {
                    iniciarGrabadorWakeWord()
                }
            }
        }
    }

    private suspend fun transcribirComandoNativo(): String? {
        if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
            Log.w(TAG, "SpeechRecognizer nativo no disponible en este dispositivo")
            return null
        }

        return withTimeoutOrNull(TIMEOUT_DICTADO_MS) {
            withContext(Dispatchers.Main) {
                val resultadoDiferido = CompletableDeferred<String?>()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext)

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _estadoAudio.update { it.copy(capturando = true, hayVoz = true) }
                    }

                    override fun onBeginningOfSpeech() {
                        _estadoAudio.update { it.copy(hayVoz = true) }
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        _estadoAudio.update { it.copy(nivelDb = rmsdB) }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        _estadoAudio.update { it.copy(hayVoz = false) }
                    }

                    override fun onError(error: Int) {
                        Log.d(TAG, "SpeechRecognizer finalizó con código: $error")
                        if (!resultadoDiferido.isCompleted) {
                            resultadoDiferido.complete(null)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val texto = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (!resultadoDiferido.isCompleted) {
                            resultadoDiferido.complete(texto)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val parcial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (!parcial.isNullOrBlank()) {
                            _estadoAudio.update { it.copy(ultimoTexto = parcial) }
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                try {
                    recognizer.startListening(intent)
                    resultadoDiferido.await()
                } finally {
                    runCatching { recognizer.cancel() }
                    runCatching { recognizer.destroy() }
                }
            }
        }
    }

    private fun detenerEscucha() {
        escuchandoComandoNativo = false
        voiceRouter.stop()
        grabador?.detener()
        grabador = null
        motor?.close()
        motor = null
        detector.reiniciar()
        _assistantState.update { AssistantState.IDLE }
        _estadoAudio.update { EstadoAudio(error = it.error) }
    }

    private fun fallar(mensaje: String) {
        Log.e(TAG, "Error: $mensaje")
        _assistantState.update { AssistantState.IDLE }
        _estadoAudio.update {
            it.copy(
                capturando = false,
                hayVoz = false,
                preparandoModelo = false,
                error = mensaje
            )
        }
        stopSelf()
    }

    override fun onDestroy() {
        destruido = true
        scope.cancel()
        detenerEscucha()
        voiceRouter.close()
        _isRunning.value = false
        Log.d(TAG, "Servicio detenido")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun crearCanalNotificacion() {
        val canal = NotificationChannel(
            CHANNEL_ID,
            "Escucha del asistente",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Notificación persistente mientras el asistente está activo"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(canal)
    }

    private fun crearNotificacion(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val palabra = Ajustes(this).palabraClave

        val abrirApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )

        val detener = PendingIntent.getService(
            this, 1,
            Intent(this, AsistenteService::class.java).setAction(ACTION_STOP),
            flags
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Asistente activo")
            .setContentText("Esperando la palabra clave «$palabra»")
            .setContentIntent(abrirApp)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", detener)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
