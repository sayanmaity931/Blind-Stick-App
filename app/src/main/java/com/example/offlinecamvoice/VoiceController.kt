package com.example.offlinecamvoice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import com.example.offlinecamvoice.db.ContactDao
import com.example.offlinecamvoice.TtsHelper
import com.example.offlinecamvoice.VoskManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

@RequiresApi(Build.VERSION_CODES.O)
class VoiceController(
    private val context: Context,
    private val ttsHelper: TtsHelper,
    private val contactDao: ContactDao,
    private val placeCall: (String) -> Unit,
    private val startDetection: () -> Unit,
    private val stopDetection: () -> Unit,
    private val allowCalls: () -> Boolean,
    private val sendLocation: (String) -> Unit,
    private val startNavigation: (String) -> Unit = {},
    private val stopNavigation: () -> Unit = {},
    private val requestWhereAmI: () -> Unit = {},
    private val triggerSos: () -> Unit = {}
) {
    private val TAG = "VoiceController"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    // Vosk
    private var useVosk = false
    private var vosk: VoskManager? = null

    // Android SpeechRecognizer
    private var speechRecognizer: SpeechRecognizer? = null
    private var isStarting = false
    private val restartDelayMs = 1200L

    // TTS speaking listener - pause recognition while TTS speaks
    private val speakingListener: (Boolean) -> Unit = { speaking ->
        if (speaking) {
            pauseListeningInternal()
            Log.d(TAG, "Paused listening due to TTS speaking")
        } else {
            handler.postDelayed({
                resumeListeningInternal()
                Log.d(TAG, "Resumed listening after TTS")
            }, 300)
        }
    }

    init {
        tryInitVosk()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun tryInitVosk() {
        try {
            val vm = VoskManager(context,
                onResult = { json -> onVoskResult(json) },
                onPartial = { partial -> onVoskPartial(partial) }
            )
            if (vm.initialize()) {
                vosk = vm
                useVosk = true
                Log.d(TAG, "Vosk initialized and will be used")
            } else {
                useVosk = false
                Log.d(TAG, "Vosk not available; will use SpeechRecognizer fallback")
            }
        } catch (e: Exception) {
            useVosk = false
            Log.w(TAG, "Vosk init failed: ${e.message}")
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun startListening() {
        ttsHelper.addOnSpeakingChangedListener(speakingListener)

        if (useVosk && vosk != null) {
            try {
                vosk?.start()
                _isListening.value = true
                Log.d(TAG, "Started Vosk listening")
                return
            } catch (e: Exception) {
                Log.w(TAG, "Vosk start failed, falling back to SpeechRecognizer: ${e.message}")
            }
        }

        createRecognizerIfNeeded()
        resumeListeningInternal()
        Log.d(TAG, "Started SpeechRecognizer fallback listening")
    }

    fun pauseListening() {
        pauseListeningInternal()
    }

    fun resumeListening() {
        resumeListeningInternal()
    }

    fun stopListening() {
        ttsHelper.removeOnSpeakingChangedListener(speakingListener)
        try { if (useVosk && vosk != null) vosk?.stop() } catch (e: Exception) { /* ignore */ }
        destroyRecognizerQuietly()
        _isListening.value = false
        Log.d(TAG, "Stopped listening")
    }

    // Vosk callbacks
    private fun onVoskPartial(partial: String) {
        Log.d(TAG, "Vosk partial: $partial")
    }

    private fun onVoskResult(resultJson: String) {
        Log.d(TAG, "Vosk raw result: $resultJson")
        val text = parseVoskText(resultJson).lowercase().trim()
        if (text.isBlank()) {
            Log.d(TAG, "Vosk result text empty")
            return
        }
        Log.d(TAG, "Vosk recognized text: $text")
        scope.launch { handleRecognizedText(text) }
    }

    private fun parseVoskText(json: String): String {
        return try {
            val jobj = JSONObject(json)
            jobj.optString("text", "")
        } catch (e: Exception) {
            Log.w(TAG, "Vosk JSON parse failed: ${e.message}")
            ""
        }
    }

    // Android SpeechRecognizer flow
    private fun createRecognizerIfNeeded() {
        if (speechRecognizer != null) return
        try {
            destroyRecognizerQuietly()
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                Log.w(TAG, "Speech recognition not available")
                ttsHelper.speak("Speech recognition not available on this device", true)
                return
            }
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).also { sr ->
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        Log.d(TAG, "Recognizer ready for speech")
                        isStarting = false
                        _isListening.value = true
                    }
                    override fun onBeginningOfSpeech() { Log.d(TAG, "Speech began") }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { Log.d(TAG, "Speech ended") }
                    override fun onPartialResults(partialResults: Bundle?) { }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                    override fun onError(error: Int) {
                        Log.w(TAG, "Recognizer error: $error")
                        isStarting = false
                        _isListening.value = false
                        destroyRecognizerQuietly()
                        handler.postDelayed({
                            createRecognizerIfNeeded()
                            startListeningInternal()
                        }, 500)
                    }
                    override fun onResults(results: Bundle?) {
                        Log.d(TAG, "Recognizer results received")
                        isStarting = false
                        _isListening.value = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!matches.isNullOrEmpty()) {
                            val text = matches[0].lowercase().trim() // use first match
                            Log.d(TAG, "SpeechRecognizer recognized: $text")

                            scope.launch { handleRecognizedText(text) }
                        } else {
                            Log.d(TAG, "SpeechRecognizer returned empty results")
                        }
                        handler.postDelayed({ resumeListeningInternal() }, restartDelayMs)
                    }
                })
            }
            Log.d(TAG, "SpeechRecognizer created")
        } catch (e: Exception) {
            Log.e(TAG, "createRecognizer failed: ${e.message}", e)
            handler.postDelayed({ createRecognizerIfNeeded() }, 1000)
        }
    }

    private fun startListeningInternal() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Missing RECORD_AUDIO permission")
            ttsHelper.speak("Microphone permission is required", true)
            return
        }
        if (speechRecognizer == null) createRecognizerIfNeeded()
        try {
            isStarting = true
            val intent = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            speechRecognizer?.startListening(intent)
            Log.d(TAG, "SpeechRecognizer startListening requested")
        } catch (e: Exception) {
            Log.e(TAG, "startListeningInternal failed", e)
            isStarting = false
            destroyRecognizerQuietly()
            handler.postDelayed({ createRecognizerIfNeeded(); startListeningInternal() }, 500)
        }
    }

    private fun resumeListeningInternal() {
        // Ensure this runs on main thread too
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { resumeListeningInternal() }
            return
        }
        if (_isListening.value || isStarting) return
        startListeningInternal()
    }

    private fun pauseListeningInternal() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.stopListening()
        } catch (e: Exception) {
            Log.w(TAG, "Error pausing recognizer: ${e.message}")
        }
        isStarting = false
        _isListening.value = false
    }

    private fun destroyRecognizerQuietly() {
        try { speechRecognizer?.stopListening() } catch (_: Exception) {}
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        speechRecognizer = null
        isStarting = false
        _isListening.value = false
        Log.d(TAG, "SpeechRecognizer destroyed")
    }

    private fun handleRecognizedText(text: String) {
        val lower = text.lowercase().trim()
        Log.d(TAG, "handleRecognizedText: $lower")

        // Navigate to
        if (lower.startsWith("navigate to") || lower.contains("navigate to")) {
            val dest = lower.substringAfter("navigate to").trim()
            if (dest.isNotBlank()) {
                ttsHelper.speak("Navigating to $dest", true)
                startNavigation(dest)
            } else ttsHelper.speak("Please say the destination", true)
            return
        }

        // Where am I
        if (lower.contains("where am i") || lower.contains("where are we")) {
            ttsHelper.speak("Locating you now", true)
            requestWhereAmI()
            return
        }

        // Send my location to ...
        if (lower.startsWith("send my location to") || lower.contains("send my location to") || lower.contains("send location to")) {
            val target = lower.substringAfter("to").trim()
            if (target.isNotBlank()) {
                ttsHelper.speak("Sending location to $target", true)
                sendLocation(target)
            } else ttsHelper.speak("Please say the recipient name", true)
            return
        }

        // Call ...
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
            } else {
                scope.launch {
                    val contact = contactDao.findByName(target)
                    if (contact != null) {
                        ttsHelper.speak("Calling ${contact.name}", true)
                        placeCall(contact.phone)
                    } else ttsHelper.speak("Contact $target not found", true)
                }
            }
            return
        }

        // SOS
        if (lower.contains("sos") || lower.contains("send help") || lower.contains("help me")) {
            ttsHelper.speak("Triggering emergency", true)
            triggerSos()
            return
        }

        // Stop navigation
        if (lower.contains("stop navigation") || lower == "stop" || lower == "cancel navigation") {
            ttsHelper.speak("Stopping navigation", true)
            stopNavigation()
            return
        }

        Log.d(TAG, "No command matched for: $lower")
    }
}