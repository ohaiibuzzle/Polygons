package dev.ohaiibuzzle.polygons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Speech to text into the composer. Tries the on-device recognizer, the system default, then installed services (Google first): some phones, e.g. vivo, set no default so the plain recognizer fails with ERROR_CLIENT. */
class Voice(private val ctx: Context, private val onText: (String) -> Unit) : RecognitionListener {
    var listening by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Recognizer factories, each with the package that records the audio (null when the system picks it). */
    private val candidates: List<Pair<String?, () -> SpeechRecognizer>> = buildList {
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) add(null to { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) })
        if (!android.provider.Settings.Secure.getString(ctx.contentResolver, "voice_recognition_service").isNullOrEmpty()) add(null to { SpeechRecognizer.createSpeechRecognizer(ctx) })
        ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .sortedByDescending { it.packageName.startsWith("com.google.") }
            .forEach { add(it.packageName to { SpeechRecognizer.createSpeechRecognizer(ctx, it) }) }
    }
    private var pick = 0
    private var sr: SpeechRecognizer? = null
    private var prefix = ""

    val available get() = candidates.isNotEmpty()

    private var retried = false

    fun start(current: String) {
        prefix = current.trimEnd().let { if (it.isEmpty()) "" else "$it " }
        error = null
        // One live recognizer, reused: destroying and re-binding per tap makes the service drop us with ERROR_SERVER_DISCONNECTED.
        val r = sr ?: candidates[pick].second().also { it.setRecognitionListener(this); sr = it }
        r.cancel()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
        listening = true
    }

    private fun restart(next: Boolean) {
        sr?.destroy()
        sr = null
        if (next) pick++
        start(prefix)
    }

    fun denied() {
        error = "Microphone permission needed"
    }

    fun stop() {
        sr?.stopListening()
    }

    fun destroy() {
        sr?.destroy()
        sr = null
        listening = false
    }

    private fun emit(b: Bundle?) {
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { onText(prefix + it) }
    }

    override fun onPartialResults(b: Bundle?) = emit(b)
    override fun onResults(b: Bundle?) {
        emit(b)
        listening = false
        retried = false
    }

    override fun onError(code: Int) {
        if (!listening) return // the service also reports an error after a final result
        listening = false
        if (code == SpeechRecognizer.ERROR_SERVER_DISCONNECTED && !retried) {
            retried = true
            return restart(next = false)
        }
        if (pick < candidates.lastIndex && code in setOf(SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
            return restart(next = true)
        }
        retried = false
        error = when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "${serviceName()} needs microphone access in system settings"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Offline speech isn't installed for this language"
            else -> "Voice input failed ($code)"
        }
    }

    private fun serviceName() = candidates[pick].first
        ?.let { runCatching { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(it, 0)) } }.getOrNull() }
        ?: "The speech service"

    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rms: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(type: Int, p: Bundle?) {}
}

@Composable
fun rememberVoice(onText: (String) -> Unit): Voice {
    val ctx = LocalContext.current
    val latest by rememberUpdatedState(onText)
    val voice = remember { Voice(ctx.applicationContext) { latest(it) } }
    DisposableEffect(voice) { onDispose(voice::destroy) }
    return voice
}
