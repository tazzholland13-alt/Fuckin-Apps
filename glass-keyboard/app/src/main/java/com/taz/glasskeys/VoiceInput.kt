package com.taz.glasskeys

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Keeps listening until it is stopped, phrase after phrase, using the phone's own speech service. */
class VoiceInput(private val c: Context, private val heard: (String, Boolean) -> Unit, private val loud: (Float) -> Unit, private val ended: (String?) -> Unit) : RecognitionListener {
    private var sr: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())
    private var quiet = 0; private var faults = 0
    var active = false; private set

    fun start(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { ended("No speech service on this phone"); return false }
        active = true; quiet = 0; faults = 0; listen(); return true
    }

    fun stop() { active = false; main.removeCallbacksAndMessages(null); sr?.destroy(); sr = null }

    private fun listen() {
        if (!active) return
        val s = sr ?: SpeechRecognizer.createSpeechRecognizer(c).also { it.setRecognitionListener(this); sr = it }
        s.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName)
            if (Build.VERSION.SDK_INT >= 33) putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
        })
    }

    private fun again(ms: Long) { main.postDelayed({ listen() }, ms) }
    private fun finish(why: String?) { stop(); ended(why) }
    private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    override fun onPartialResults(b: Bundle?) { val s = text(b); if (active && s.isNotEmpty()) { quiet = 0; heard(s, false) } }
    override fun onResults(b: Bundle?) { if (!active) return; faults = 0; val s = text(b); if (s.isNotEmpty()) { quiet = 0; heard(s, true) } else quiet++; if (quiet > 2) finish(null) else again(40) }
    override fun onRmsChanged(db: Float) = loud(((db + 1) / 10).coerceIn(.1f, 1f))
    override fun onError(code: Int) {
        if (!active) return
        when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (++quiet > 2) finish(null) else again(80)
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> finish("Allow the microphone in Glass Keyboard first")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> finish("Voice needs a connection right now")
            else -> if (++faults > 2) finish("Voice stopped. Tap the mic to try again") else { sr?.destroy(); sr = null; again(250) }
        }
    }
    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(t: Int, b: Bundle?) {}
}
