package com.miasistente.app.service

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.miasistente.app.audio.tts.ElevenLabsTtsSynthesizer
import com.miasistente.app.audio.tts.VoiceSynthesizerRouter
import com.miasistente.app.data.Ajustes
import com.miasistente.app.data.SecureStorage
import com.miasistente.app.dominio.VoiceSynthesizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

class VozAsistente(context: Context) {
    private val appContext = context.applicationContext

    @Volatile private var listo = false
    private var tts: TextToSpeech? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val localSystemSynthesizer = object : VoiceSynthesizer {
        override val engineId: String = "android_system_tts"
        override fun isAvailable(): Boolean = tts != null
        override suspend fun speak(text: String): Result<Unit> {
            hablarSistema(text)
            return Result.success(Unit)
        }
        override fun stop() {
            runCatching { tts?.stop() }
        }
        override fun close() = Unit
    }

    private val router = VoiceSynthesizerRouter(
        context = appContext,
        cloudEngine = ElevenLabsTtsSynthesizer(
            storage = SecureStorage(appContext),
            ajustes = Ajustes(appContext)
        ),
        localEngine = localSystemSynthesizer
    )

    init {
        tts = TextToSpeech(appContext) { estado ->
            if (estado == TextToSpeech.SUCCESS) {
                val motor = tts
                if (motor != null) {
                    val r = motor.setLanguage(Locale.getDefault())
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        motor.setLanguage(Locale.forLanguageTag("es-ES"))
                    }
                    listo = true
                }
            }
        }
    }

    private suspend fun esperarListo(): TextToSpeech? {
        repeat(30) {
            if (listo) return tts
            delay(100)
        }
        return null
    }

    suspend fun hablar(texto: String) {
        val limpio = limpiarTextoParaVoz(texto)
        if (limpio.isBlank()) return
        _isSpeaking.value = true
        try {
            router.speak(limpio)
        } finally {
            _isSpeaking.value = false
        }
    }

    private suspend fun hablarSistema(limpio: String) {
        val motor = esperarListo() ?: return
        val id = "iris-${System.nanoTime()}"
        val fin = CompletableDeferred<Unit>()

        motor.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId == id) fin.complete(Unit)
            }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?) {
                if (utteranceId == id) fin.complete(Unit)
            }
        })

        val resultado = motor.speak(limpio, TextToSpeech.QUEUE_FLUSH, null, id)
        if (resultado == TextToSpeech.ERROR) return
        withTimeoutOrNull(25_000L) { fin.await() }
    }

    fun detener() {
        router.stop()
        runCatching { tts?.stop() }
        _isSpeaking.value = false
    }

    fun cerrar() {
        detener()
        router.close()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        listo = false
    }

    companion object {
        private val acotacionEntreAsteriscos = Regex("""\*[^*\n]{1,35}\*""")
        private val acotacionEntreCorchetes = Regex("""\[[^\]\n]{1,35}\]""")
        private val acotacionEmocionalParentesis = Regex(
            """\(\s*(?:sonrisa|sonríe|sonriendo|ríe|risas|suspiro|suspirando|guiño|pausa|asiente|emocionada|alegre|amable)\s*\)""",
            RegexOption.IGNORE_CASE
        )
        private val emojisYSymbols = Regex("""[\p{So}\p{Cs}\uFE0F\u200D]""")
        private val simbolosMarkdown = Regex("""[*_`#~]+""")
        private val espaciosMultiples = Regex("""\s{2,}""")

        fun limpiarTextoParaVoz(texto: String): String {
            return texto
                .replace(acotacionEmocionalParentesis, " ")
                .replace(acotacionEntreCorchetes, " ")
                .replace(acotacionEntreAsteriscos) { match ->
                    val contenido = match.value.trim('*').trim()
                    if (contenido.contains(' ') && contenido.split(' ').size > 2) {
                        " $contenido "
                    } else {
                        " "
                    }
                }
                .replace(simbolosMarkdown, "")
                .replace(emojisYSymbols, "")
                .replace(espaciosMultiples, " ")
                .trim()
        }
    }
}
