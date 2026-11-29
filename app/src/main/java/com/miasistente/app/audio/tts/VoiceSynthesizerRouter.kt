package com.miasistente.app.audio.tts

import android.content.Context
import com.miasistente.app.comandos.Conectividad
import com.miasistente.app.data.Ajustes
import com.miasistente.app.dominio.LocalTtsModelState
import com.miasistente.app.dominio.VoiceEngineMode
import com.miasistente.app.dominio.VoiceSynthesizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VoiceSynthesizerRouter(
    context: Context,
    private val cloudEngine: VoiceSynthesizer,
    private val localEngine: VoiceSynthesizer
) : VoiceSynthesizer {

    private val appContext = context.applicationContext
    private val ajustes = Ajustes(appContext)

    override val engineId: String = "router"

    private val _selectedMode = MutableStateFlow(ajustes.modoVoz)
    val selectedMode: StateFlow<VoiceEngineMode> = _selectedMode.asStateFlow()

    private val _localModelState = MutableStateFlow<LocalTtsModelState>(
        if (localEngine.isAvailable()) LocalTtsModelState.Ready else LocalTtsModelState.NotInstalled
    )
    val localModelState: StateFlow<LocalTtsModelState> = _localModelState.asStateFlow()

    @Volatile
    private var activeEngine: VoiceSynthesizer? = null

    fun setMode(mode: VoiceEngineMode) {
        ajustes.modoVoz = mode
        _selectedMode.value = mode
    }

    fun updateLocalModelState(state: LocalTtsModelState) {
        _localModelState.value = state
    }

    override fun isAvailable(): Boolean = cloudEngine.isAvailable() || localEngine.isAvailable()

    override suspend fun speak(text: String): Result<Unit> {
        if (text.isBlank()) return Result.success(Unit)
        stop()

        val primary = resolvePrimaryEngine()
        val fallback = if (primary === cloudEngine) localEngine else cloudEngine

        if (primary != null && primary.isAvailable()) {
            activeEngine = primary
            val result = primary.speak(text)
            if (result.isSuccess) return result
        }

        // Degradación controlada si falla el motor principal (ej. sin red o sin créditos)
        if (fallback.isAvailable()) {
            activeEngine = fallback
            return fallback.speak(text)
        }

        return Result.failure(IllegalStateException("Ningún motor de voz disponible."))
    }

    private fun resolvePrimaryEngine(): VoiceSynthesizer? {
        val hasNet = Conectividad.hayInternet(appContext)
        return when (_selectedMode.value) {
            VoiceEngineMode.CLOUD -> if (hasNet && cloudEngine.isAvailable()) cloudEngine else null
            VoiceEngineMode.LOCAL -> if (localEngine.isAvailable()) localEngine else null
            VoiceEngineMode.AUTO_HYBRID -> when {
                hasNet && cloudEngine.isAvailable() -> cloudEngine
                localEngine.isAvailable() -> localEngine
                else -> null
            }
        }
    }

    override fun stop() {
        activeEngine?.stop()
        activeEngine = null
    }

    override fun close() {
        stop()
        cloudEngine.close()
        localEngine.close()
    }
}
