package com.solis.remote.net

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.solis.remote.core.VoiceChunks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Records 16-bit PCM, mono, 8 kHz (the format Android TV voice search expects) and hands it
 * over in 8 KB pieces (0.5 s). Audio goes only to the paired box over the local TLS link.
 */
object VoiceCapture {
    const val SAMPLE_RATE = 8_000
    const val MAX_DURATION_MS = 15_000L

    /** Caller must hold RECORD_AUDIO. Returns when [keepGoing] turns false or the limit is hit. */
    @SuppressLint("MissingPermission")
    suspend fun record(keepGoing: () -> Boolean, onChunk: (ByteArray) -> Unit) = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IllegalStateException("This phone can't record at 8 kHz.")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min, VoiceChunks.MIN_BYTES) * 2,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("The microphone is busy or unavailable.")
        }
        val buffer = ByteArray(VoiceChunks.MIN_BYTES)
        var filled = 0
        val started = System.currentTimeMillis()
        try {
            recorder.startRecording()
            while (keepGoing() && System.currentTimeMillis() - started < MAX_DURATION_MS) {
                ensureActive()
                val n = recorder.read(buffer, filled, buffer.size - filled)
                if (n < 0) break
                filled += n
                if (filled == buffer.size) {
                    onChunk(buffer.copyOf())
                    filled = 0
                }
            }
            if (filled > 0) onChunk(buffer.copyOf(filled))
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
