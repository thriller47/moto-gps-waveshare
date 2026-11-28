package com.motogps.android.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * In-memory native audio capturer (`16 kHz`, mono, 16-bit PCM) outputting a standard
 * 44-byte RIFF/WAVE ByteArray ready for Gemma 4 E2B `Content.AudioBytes(...)`.
 */
class MotoAudioRecorder(context: Context) {
    private val appContext = context.applicationContext
    private val stopRequested = AtomicBoolean(false)
    private val recording = AtomicBoolean(false)

    fun isRecording(): Boolean = recording.get()

    fun hasRecordPermission(): Boolean = hasPermission(appContext)

    fun requestStop() {
        stopRequested.set(true)
    }

    /**
     * Records microphone PCM on [Dispatchers.IO] until [requestStop] is called or the
     * automatic [MAX_DURATION_SECONDS] limit is reached, then returns a WAV-wrapped ByteArray.
     */
    suspend fun recordWavUntilStopped(
        onElapsedSecondsChanged: (Int) -> Unit = {}
    ): ByteArray = withContext(Dispatchers.IO) {
        if (!hasPermission(appContext)) {
            throw SecurityException("Permesso microfono (RECORD_AUDIO) non concesso")
        }
        check(recording.compareAndSet(false, true)) {
            "Registrazione vocale già in corso"
        }
        stopRequested.set(false)

        val minBufBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val hardwareBufBytes = maxOf(
            if (minBufBytes > 0) minBufBytes * 2 else READ_CHUNK_BYTES * 2,
            READ_CHUNK_BYTES * 2
        )

        val audioRecord = createAudioRecord(hardwareBufBytes)
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { audioRecord.release() }
            recording.set(false)
            throw IllegalStateException("Impossibile inizializzare il microfono AudioRecord")
        }

        val pcmBuffer = ByteArrayOutputStream(DEFAULT_INITIAL_CAPACITY_BYTES)
        val readChunk = ByteArray(READ_CHUNK_BYTES)
        val startNs = System.nanoTime()
        var lastReportedSecond = -1

        try {
            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("Avvio registrazione AudioRecord non riuscito")
            }

            while (currentCoroutineContext().isActive && !stopRequested.get()) {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val elapsedSec = (elapsedMs / 1000L).toInt().coerceIn(0, MAX_DURATION_SECONDS)
                if (elapsedSec != lastReportedSecond) {
                    lastReportedSecond = elapsedSec
                    onElapsedSecondsChanged(elapsedSec)
                }

                val remainingPcmBytes = MAX_PCM_BYTES - pcmBuffer.size()
                if (elapsedMs >= MAX_DURATION_MS || remainingPcmBytes <= 0) {
                    break
                }

                val toRead = minOf(readChunk.size, remainingPcmBytes)
                val read = audioRecord.read(readChunk, 0, toRead)
                if (read > 0) {
                    pcmBuffer.write(readChunk, 0, read)
                } else if (read < 0) {
                    throw IllegalStateException("Errore lettura audio (codice $read)")
                }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Registrazione vocale annullata")
            }

            val pcmBytes = pcmBuffer.toByteArray()
            if (pcmBytes.size < MIN_VALID_PCM_BYTES) {
                throw IllegalStateException("Audio troppo breve: parla per almeno un istante prima di inviare.")
            }
            return@withContext wrapPcmAsWav(pcmBytes)
        } finally {
            recording.set(false)
            runCatching {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferSizeBytes: Int): AudioRecord =
        AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSizeBytes
        )

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val CHANNEL_COUNT = 1
        const val BITS_PER_SAMPLE = 16
        const val WAV_HEADER_SIZE = 44
        const val MAX_DURATION_SECONDS = 25
        const val MAX_DURATION_MS = MAX_DURATION_SECONDS * 1000L
        const val MAX_PCM_BYTES = SAMPLE_RATE_HZ * CHANNEL_COUNT * (BITS_PER_SAMPLE / 8) * MAX_DURATION_SECONDS
        private const val MIN_VALID_PCM_BYTES = 4_000 // ~125 ms at 16 kHz mono 16-bit
        private const val READ_CHUNK_BYTES = 3_200 // 100 ms read slice for responsive stop/limit handling
        private const val DEFAULT_INITIAL_CAPACITY_BYTES = 64 * 1024

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context.applicationContext,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        fun wrapPcmAsWav(
            pcmBytes: ByteArray,
            sampleRate: Int = SAMPLE_RATE_HZ,
            channels: Int = CHANNEL_COUNT,
            bitsPerSample: Int = BITS_PER_SAMPLE
        ): ByteArray {
            val header = buildWavHeader(
                pcmDataSize = pcmBytes.size,
                sampleRate = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample
            )
            val result = ByteArray(WAV_HEADER_SIZE + pcmBytes.size)
            System.arraycopy(header, 0, result, 0, WAV_HEADER_SIZE)
            System.arraycopy(pcmBytes, 0, result, WAV_HEADER_SIZE, pcmBytes.size)
            return result
        }

        fun buildWavHeader(
            pcmDataSize: Int,
            sampleRate: Int = SAMPLE_RATE_HZ,
            channels: Int = CHANNEL_COUNT,
            bitsPerSample: Int = BITS_PER_SAMPLE
        ): ByteArray {
            require(pcmDataSize >= 0) { "Dimensione PCM negativa" }
            require(sampleRate > 0 && channels > 0 && bitsPerSample > 0 && bitsPerSample % 8 == 0) {
                "Parametri WAV non validi"
            }
            val blockAlign = channels * (bitsPerSample / 8)
            val byteRate = sampleRate * blockAlign
            return ByteBuffer.allocate(WAV_HEADER_SIZE)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    put('R'.code.toByte())
                    put('I'.code.toByte())
                    put('F'.code.toByte())
                    put('F'.code.toByte())
                    putInt(36 + pcmDataSize)
                    put('W'.code.toByte())
                    put('A'.code.toByte())
                    put('V'.code.toByte())
                    put('E'.code.toByte())
                    put('f'.code.toByte())
                    put('m'.code.toByte())
                    put('t'.code.toByte())
                    put(' '.code.toByte())
                    putInt(16)
                    putShort(1.toShort())
                    putShort(channels.toShort())
                    putInt(sampleRate)
                    putInt(byteRate)
                    putShort(blockAlign.toShort())
                    putShort(bitsPerSample.toShort())
                    put('d'.code.toByte())
                    put('a'.code.toByte())
                    put('t'.code.toByte())
                    put('a'.code.toByte())
                    putInt(pcmDataSize)
                }
                .array()
        }
    }
}
