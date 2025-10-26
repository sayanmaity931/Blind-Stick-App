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
    @Volatile private var tts: TextToSpeech? = null
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking = _isSpeaking.asStateFlow()

    private val pendingSpeaks = mutableListOf<Pair<String, Boolean>>()
    private var isInitialized = false

    init {
        initTts()
    }

    private fun initTts() {
        try { tts?.stop(); tts?.shutdown() } catch (e: Exception) { /* ignore */ }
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
                            Log.d("TtsHelper", "onStart $utteranceId")
                        }
                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.tryEmit(false)
                            listeners.forEach { it(false) }
                            Log.d("TtsHelper", "onDone $utteranceId")
                        }
                        override fun onError(utteranceId: String?) {
                            _isSpeaking.tryEmit(false)
                            listeners.forEach { it(false) }
                            Log.e("TtsHelper", "TTS error $utteranceId")
                        }
                    })
                    isInitialized = true
                    flushPendingSpeaks()
                } catch (e: Exception) {
                    Log.e("TtsHelper", "Setup failed ${e.message}")
                    isInitialized = false
                }
            } else {
                isInitialized = false
                Log.e("TtsHelper", "TTS init failed status=$status")
            }
        }
    }

    fun speak(text: String, flush: Boolean = false) {
        if (!isInitialized || tts == null) {
            pendingSpeaks.add(text to flush)
            Log.d("TtsHelper", "Queued TTS: $text")
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        try {
            val params = Bundle()
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(text, mode, params, utteranceId)
            Log.d("TtsHelper", "TTS speak: $text ($utteranceId)")
        } catch (e: Exception) {
            Log.e("TtsHelper", "Speak failed: ${e.message}")
            if (e is DeadObjectException || e.cause is DeadObjectException) {
                isInitialized = false
                pendingSpeaks.add(text to flush)
                initTts()
            }
        }
    }

    private fun flushPendingSpeaks() {
        val pending = pendingSpeaks.toList()
        pendingSpeaks.clear()
        for ((t, f) in pending) speak(t, f)
    }

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (e: Exception) { /* ignore */ }
        tts = null
        isInitialized = false
        pendingSpeaks.clear()
    }

    fun addOnSpeakingChangedListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
    }
    fun removeOnSpeakingChangedListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun setSpeechRate(rate: Float) {
        try { tts?.setSpeechRate(rate) } catch (e: Exception) { /* ignore */ }
    }
}