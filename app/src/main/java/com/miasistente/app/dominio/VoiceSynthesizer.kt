package com.miasistente.app.dominio

enum class VoiceEngineMode(val id: String) {
    CLOUD("cloud"),           // Nube por defecto (ligero en RAM/almacenamiento)
    LOCAL("local"),           // 100 % offline (Sherpa-ONNX: Piper / Kokoro)
    AUTO_HYBRID("auto");      // Nube si hay red; fallback automático a local

    companion object {
        fun fromId(id: String?): VoiceEngineMode =
            entries.firstOrNull { it.id == id } ?: CLOUD
    }
}

sealed interface LocalTtsModelState {
    data object NotInstalled : LocalTtsModelState
    data class Downloading(val progress: Int) : LocalTtsModelState
    data object Ready : LocalTtsModelState
    data class Error(val message: String) : LocalTtsModelState
}

/**
 * Contrato único de síntesis de voz.
 * [speak] es una función de suspensión que retorna solo cuando el audio termina de reproducirse.
 */
interface VoiceSynthesizer : AutoCloseable {
    val engineId: String
    fun isAvailable(): Boolean
    suspend fun speak(text: String): Result<Unit>
    fun stop()
    override fun close()
}
