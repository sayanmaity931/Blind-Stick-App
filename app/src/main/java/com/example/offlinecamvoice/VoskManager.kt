package com.example.offlinecamvoice

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.*
import java.io.File
import org.vosk.Model
import org.vosk.Recognizer

class VoskManager(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onPartial: (String) -> Unit
) {
    private val TAG = "VoskManager"

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var audioRecord: AudioRecord? = null
    private var job: Job? = null

    private val sampleRate = 16000
    private val bufferSize = AudioRecord.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    )

    /**
     * Checks and prepares the model directory.
     */
    private fun prepareModel(): File? {
        val modelDir = File(context.filesDir, "model")
        if (!modelDir.exists()) {
            Log.w(TAG, "Vosk model not found. Please copy model to ${modelDir.absolutePath}")
            return null
        }
        return modelDir
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun initialize(): Boolean {
        return try {
            val modelPath = prepareModel() ?: return false
            model = Model(modelPath.absolutePath)
            recognizer = Recognizer(model, sampleRate.toFloat())
            Log.d(TAG, "Vosk model loaded successfully")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Vosk initialization failed", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        if (recognizer == null) {
            if (!initialize()) return
        }

        val ar = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )
        audioRecord = ar
        ar.startRecording()

        job = CoroutineScope(Dispatchers.IO).launch {
            val buf = ByteArray(bufferSize)
            try {
                while (isActive) {
                    val read = ar.read(buf, 0, buf.size)
                    if (read > 0) {
                        val isFinal = recognizer?.acceptWaveForm(buf, read) ?: false
                        if (isFinal) {
                            val res = recognizer?.result ?: ""
                            onResult(res)
                        } else {
                            val partial = recognizer?.partialResult ?: ""
                            onPartial(partial)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Vosk audio loop error", e)
            } finally {
                ar.stop()
                ar.release()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
        recognizer?.close()
        recognizer = null
        model?.close()
        model = null
    }
}
