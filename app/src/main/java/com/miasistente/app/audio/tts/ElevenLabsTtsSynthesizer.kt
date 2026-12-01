package com.miasistente.app.audio.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.miasistente.app.BuildConfig
import com.miasistente.app.data.Ajustes
import com.miasistente.app.data.SecureStorage
import com.miasistente.app.dominio.VoiceSynthesizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ElevenLabsTtsSynthesizer(
    private val storage: SecureStorage,
    private val ajustes: Ajustes,
    private val modelId: String = DEFAULT_MODEL_ID
) : VoiceSynthesizer {

    companion object {
        private const val TAG = "ElevenLabsTTS"
        private const val WORKER_TTS_URL = "https://asistente.cristian-nava-ruido.workers.dev/tts"
        private const val DIRECT_BASE_URL = "https://api.elevenlabs.io/v1/text-to-speech"
        const val DEFAULT_MODEL_ID = "eleven_flash_v2_5"
        private const val SAMPLE_RATE = 24_000
        private const val BYTES_PER_SAMPLE = 2 // PCM 16-bit mono
        private const val READ_CHUNK_SIZE = 4_096
    }

    override val engineId: String = "elevenlabs_cloud"

    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var stopRequested = false

    override fun isAvailable(): Boolean = true

    override suspend fun speak(text: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withContext Result.success(Unit)

        stop()
        stopRequested = false

        val directApiKey = storage.obtenerElevenLabsApiKey()
        try {
            streamPcmAndPlay(
                directApiKey = directApiKey,
                voiceId = ajustes.elevenLabsVoiceId,
                text = cleanText
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            stop()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error reproduciendo stream de ElevenLabs", e)
            Result.failure(e)
        } finally {
            releaseResources()
        }
    }

    private suspend fun streamPcmAndPlay(directApiKey: String?, voiceId: String, text: String) {
        val usarProxyWorker = directApiKey.isNullOrBlank()
        val payload = JSONObject().apply {
            put("text", text)
            put("model_id", modelId)
            if (usarProxyWorker) {
                put("voice_id", voiceId)
                put("output_format", "pcm_$SAMPLE_RATE")
            }
            put(
                "voice_settings",
                JSONObject().apply {
                    put("stability", 0.50)
                    put("similarity_boost", 0.75)
                }
            )
        }

        val endpoint = if (usarProxyWorker) {
            URL(WORKER_TTS_URL)
        } else {
            URL("$DIRECT_BASE_URL/$voiceId/stream?output_format=pcm_$SAMPLE_RATE")
        }

        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "audio/pcm")
            if (usarProxyWorker) {
                if (BuildConfig.APP_TOKEN.isNotBlank()) {
                    setRequestProperty("X-App-Token", BuildConfig.APP_TOKEN)
                }
            } else {
                setRequestProperty("xi-api-key", directApiKey)
            }
        }
        activeConnection = connection

        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

        val code = connection.responseCode
        if (code !in 200..299) {
            val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw IOException("ElevenLabs HTTP $code: ${extractApiError(errorBody) ?: "error de síntesis"}")
        }

        val track = createAudioTrack()
        activeTrack = track
        track.play()

        var totalFramesWritten = 0L
        var carryByte = -1

        connection.inputStream.use { input ->
            val networkBuffer = ByteArray(READ_CHUNK_SIZE)
            val alignedBuffer = ByteArray(READ_CHUNK_SIZE + 2)

            while (!stopRequested) {
                currentCoroutineContext().ensureActive()
                val bytesRead = input.read(networkBuffer)
                if (bytesRead < 0) break
                if (bytesRead == 0) continue

                var offset = 0
                if (carryByte >= 0) {
                    alignedBuffer[0] = carryByte.toByte()
                    carryByte = -1
                    offset = 1
                }

                System.arraycopy(networkBuffer, 0, alignedBuffer, offset, bytesRead)
                val totalAvailable = offset + bytesRead

                // Garantiza alineación exacta de 16 bits (2 bytes por muestra)
                val evenBytes = totalAvailable and 1.inv()
                if (totalAvailable > evenBytes) {
                    carryByte = alignedBuffer[evenBytes].toInt() and 0xFF
                }

                if (evenBytes > 0 && !stopRequested) {
                    val written = track.write(alignedBuffer, 0, evenBytes, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) {
                        throw IOException("AudioTrack.write falló con código $written")
                    }
                    totalFramesWritten += (written / BYTES_PER_SAMPLE)
                }
            }
        }

        if (!stopRequested && totalFramesWritten > 0L) {
            drainPlayback(track, totalFramesWritten)
        }
    }

    private suspend fun drainPlayback(track: AudioTrack, totalFrames: Long) {
        runCatching { track.stop() }
        val maxWaitMs = ((totalFrames * 1000L) / SAMPLE_RATE) + 1_500L
        val deadline = System.currentTimeMillis() + maxWaitMs

        while (!stopRequested && System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val playedFrames = runCatching { track.playbackHeadPosition.toLong() }.getOrDefault(totalFrames)
            if (playedFrames >= totalFrames) break
            delay(25L)
        }
    }

    private fun createAudioTrack(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuffer)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun extractApiError(json: String): String? = try {
        val obj = JSONObject(json)
        obj.optJSONObject("detail")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: obj.optString("detail").takeIf { it.isNotBlank() }
            ?: obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    override fun stop() {
        stopRequested = true
        releaseResources()
    }

    private fun releaseResources() {
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
                track.release()
            }
        }

        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            runCatching { conn.disconnect() }
        }
    }

    override fun close() {
        stop()
    }
}
