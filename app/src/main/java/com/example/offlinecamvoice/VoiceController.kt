package com.example.offlinecamvoice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.offlinecamvoice.db.ContactDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class VoiceController(
    private val context: Context,
    private val ttsHelper: TtsHelper,
    private val contactDao: ContactDao,
    private val placeCall: (String) -> Unit,
    private val startDetection: () -> Unit,
    private val stopDetection: () -> Unit,
    private val allowCalls: () -> Boolean,
    private val sendLocation: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var restartJob: Job? = null
    private val restartDelayMs = 1200L

    // When true we have asked startListening; onReadyForSpeech will set _isListening true.
    private var isStarting = false

    // Speaking listener used to pause/resume recognition while Activity speaks.
    private val speakingListener: (Boolean) -> Unit = { speaking ->
        if (speaking) {
            // Pause recognition while TTS speaks (do NOT remove speaking listener)
            pauseListeningInternal()
            Log.d("VoiceController", "Paused listening due to TTS speaking")
        } else {
            // Resume after a short delay so the TTS audio is done
            handler.postDelayed({
                resumeListeningInternal()
                Log.d("VoiceController", "Resumed listening after TTS")
            }, 300)
        }
    }

    fun startListening() {
        // Attach speaking listener and initiate recognition.
        ttsHelper.addOnSpeakingChangedListener(speakingListener)
        resumeListeningInternal()
    }

    /**
     * Pause listening but keep speaking listener attached.
     * Use this for lifecycle onPause so we do not remove the speaking listener.
     */
    fun pauseListening() {
        pauseListeningInternal()
    }

    /**
     * Resume listening after a pause or TTS.
     */
    fun resumeListening() {
        resumeListeningInternal()
    }

    /**
     * Full stop: remove speaking-listener and destroy recognizer.
     * Use on app shutdown (onDestroy) or when you want to fully release resources.
     */
    fun stopListening() {
        ttsHelper.removeOnSpeakingChangedListener(speakingListener)
        restartJob?.cancel()
        destroyRecognizerQuietly()
        scope.cancel()
    }

    private fun createRecognizer() {
        try {
            destroyRecognizerQuietly()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).also { sr ->
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        Log.d("VoiceController", "Recognizer ready for speech")
                        isStarting = false
                        _isListening.value = true // only set when real ready
                    }

                    override fun onBeginningOfSpeech() { Log.d("VoiceController", "Speech began") }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { Log.d("VoiceController", "Speech ended") }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}

                    override fun onError(error: Int) {
                        Log.w("VoiceController", "Recognizer error: $error")
                        isStarting = false
                        _isListening.value = false
                        // attempt safe recreate/backoff
                        destroyRecognizerQuietly()
                        handler.postDelayed({
                            createRecognizer()
                            startListeningInternal()
                        }, 500)
                    }

                    override fun onResults(results: Bundle?) {
                        Log.d("VoiceController", "Recognizer results received")
                        isStarting = false
                        _isListening.value = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (matches != null) handlePhrases(matches)
                        scheduleRestart()
                    }
                })
            }
        } catch (e: Exception) {
            Log.e("VoiceController", "createRecognizer failed", e)
            // try again after short delay
            handler.postDelayed({ createRecognizer() }, 1000)
        }
    }

    private fun startListeningInternal() {
        if (ttsHelper.isSpeaking.value) {
            Log.d("VoiceController", "Skipping startListeningInternal due to TTS speaking")
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.e("VoiceController", "Speech recognition not available")
            ttsHelper.speak("Speech recognition is not available on this device", true)
            return
        }

        if (speechRecognizer == null) {
            createRecognizer()
        }

        try {
            isStarting = true
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            speechRecognizer?.startListening(intent)
            Log.d("VoiceController", "startListeningInternal -> start requested")
            // Do not set _isListening here; wait for onReadyForSpeech
        } catch (e: Exception) {
            Log.e("VoiceController", "startListeningInternal failed", e)
            isStarting = false
            _isListening.value = false
            destroyRecognizerQuietly()
            handler.postDelayed({ createRecognizer(); startListeningInternal() }, 500)
        }
    }

    private fun resumeListeningInternal() {
        // If we already think we're listening or starting, don't restart
        if (_isListening.value || isStarting) return
        startListeningInternal()
    }

    private fun pauseListeningInternal() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.stopListening()
        } catch (e: Exception) {
            Log.e("VoiceController", "Error pausing recognizer", e)
        }
        isStarting = false
        _isListening.value = false
    }

    private fun scheduleRestart() {
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(restartDelayMs)
            pauseListeningInternal()
            if (!ttsHelper.isSpeaking.value) {
                resumeListeningInternal()
                Log.d("VoiceController", "Scheduled restart completed")
            } else {
                Log.d("VoiceController", "Scheduled restart skipped due to TTS speaking")
            }
        }
    }

    private fun destroyRecognizerQuietly() {
        try { speechRecognizer?.stopListening() } catch (_: Exception) {}
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        speechRecognizer = null
        isStarting = false
        _isListening.value = false
    }

    private fun handlePhrases(phrases: List<String>) {
        Log.d("VoiceController", "Received phrases: $phrases")
        for (p in phrases) {
            val lower = p.lowercase().trim()
            Log.d("VoiceController", "Processing phrase: $lower")

            if (lower.startsWith("send my location to ") ||
                lower.contains("send my location to ") ||
                lower.startsWith("send location to ") ||
                lower.contains("send location to ")
            ) {
                val idx = lower.lastIndexOf(" to ")
                val target = if (idx >= 0) lower.substring(idx + 4).trim() else lower.substringAfter("to").trim()
                if (target.isNotBlank()) {
                    ttsHelper.speak("Sending location to $target", true)
                    sendLocation(target)
                } else {
                    ttsHelper.speak("Please say the recipient name", true)
                }
                return
            }

            if (lower.startsWith("call ")) {
                if (!allowCalls()) {
                    ttsHelper.speak("Cannot place calls right now", true)
                    return
                }
                val target = lower.removePrefix("call ").trim()
                val digits = target.filter { it.isDigit() }
                if (digits.length >= 7) {
                    ttsHelper.speak("Calling $digits", true)
                    placeCall(digits)
                    return
                } else {
                    scope.launch {
                        val contact = contactDao.findByName(target)
                        if (contact != null) {
                            ttsHelper.speak("Calling ${contact.name}", true)
                            placeCall(contact.phone)
                        } else {
                            ttsHelper.speak("Contact $target not found", true)
                        }
                    }
                    return
                }
            }
        }
        Log.d("VoiceController", "No matching command found")
    }
}