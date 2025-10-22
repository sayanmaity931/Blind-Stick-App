package com.example.offlinecamvoice

import android.content.Context
import android.os.Bundle
import android.os.DeadObjectException
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class TtsHelper(private val context: Context) {
    @Volatile
    private var tts: TextToSpeech? = null
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking = _isSpeaking.asStateFlow()

    // Queue for pending speaks
    private val pendingSpeaks = mutableListOf<Pair<String, Boolean>>()
    private var isInitialized = false

    init {
        initTts()
    }

    private fun initTts() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            Log.w("TtsHelper", "shutdown during init: ${e.message}")
        }
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                try {
                    tts?.language = Locale.getDefault()
                    tts?.setPitch(1.0f)
                    tts?.setSpeechRate(1.0f)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.tryEmit(true)
                            listeners.forEach { it(true) }
                            Log.d("TtsHelper", "TTS started speaking: $utteranceId")
                        }

                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.tryEmit(false)
                            listeners.forEach { it(false) }
                            Log.d("TtsHelper", "TTS finished speaking: $utteranceId")
                        }

                        override fun onError(utteranceId: String?) {
                            _isSpeaking.tryEmit(false)
                            listeners.forEach { it(false) }
                            Log.e("TtsHelper", "TTS error for utterance: $utteranceId")
                        }
                    })
                    isInitialized = true
                    flushPendingSpeaks()
                    Log.d("TtsHelper", "TTS initialized successfully")
                } catch (e: Exception) {
                    isInitialized = false
                    Log.e("TtsHelper", "TTS setup failed: ${e.message}")
                }
            } else {
                isInitialized = false
                Log.e("TtsHelper", "TTS initialization failed with status: $status")
            }
        }
    }

    fun speak(text: String, flush: Boolean = false) {
        if (!isInitialized || tts == null) {
            Log.d("TtsHelper", "TTS not initialized, queuing: $text (flush=$flush)")
            pendingSpeaks.add(text to flush)
            return
        }

        val utteranceId = UUID.randomUUID().toString()
        try {
            val params = Bundle()
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(text, mode, params, utteranceId)
            Log.d("TtsHelper", "Speaking: $text (utteranceId=$utteranceId, flush=$flush)")
        } catch (e: Exception) {
            Log.e("TtsHelper", "Speak failed: ${e.message}")
            if (e is DeadObjectException || e.cause is DeadObjectException) {
                Log.w("TtsHelper", "DeadObjectException, reinitializing TTS")
                isInitialized = false
                pendingSpeaks.add(text to flush)
                initTts()
            }
        }
    }

    private fun flushPendingSpeaks() {
        if (!isInitialized || tts == null) {
            Log.d("TtsHelper", "Cannot flush pending speaks, TTS not initialized")
            return
        }
        val pending = pendingSpeaks.toList() // Copy to avoid concurrent modification
        pendingSpeaks.clear()
        for ((text, flush) in pending) {
            speak(text, flush)
        }
        Log.d("TtsHelper", "Flushed ${pending.size} pending speaks")
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
            Log.d("TtsHelper", "TTS shutdown successfully")
        } catch (e: Exception) {
            Log.w("TtsHelper", "Shutdown exception: ${e.message}")
        } finally {
            tts = null
            isInitialized = false
            pendingSpeaks.clear()
        }
    }

    fun addOnSpeakingChangedListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
        Log.d("TtsHelper", "Added speaking changed listener")
    }

    fun removeOnSpeakingChangedListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
        Log.d("TtsHelper", "Removed speaking changed listener")
    }

}