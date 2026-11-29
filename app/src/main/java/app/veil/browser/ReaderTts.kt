package app.veil.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

class ReaderTts(private val context: Context) {
    var speaking by mutableStateOf(false); private set
    var paused by mutableStateOf(false); private set
    var rate by mutableFloatStateOf(1.0f); private set

    private var tts: TextToSpeech? = null
    private var ready = false
    private var chunks: List<String> = emptyList()
    private var index = 0
    private val main = Handler(Looper.getMainLooper())

    fun start(items: List<String>, onUnavailable: () -> Unit = {}) {
        val clean = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) { onUnavailable(); return }
        chunks = clean
        index = 0
        paused = false
        speaking = true
        val engine = tts
        if (engine != null && ready) {
            speakFrom(0)
            return
        }
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    tts?.language = Locale.getDefault()
                    tts?.setSpeechRate(rate)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            val idx = utteranceId?.toIntOrNull() ?: return
                            main.post { index = idx }
                        }
                        override fun onDone(utteranceId: String?) {
                            val idx = utteranceId?.toIntOrNull() ?: return
                            main.post {
                                if (speaking && !paused && idx >= chunks.lastIndex) stop()
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            main.post { stop() }
                        }
                    })
                    if (speaking && !paused) speakFrom(index)
                } else {
                    stop()
                    onUnavailable()
                }
            }
        }
    }

    private fun speakFrom(startIdx: Int) {
        val engine = tts ?: return
        engine.stop()
        engine.setSpeechRate(rate)
        for (i in startIdx until chunks.size) {
            val mode = if (i == startIdx) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunks[i], mode, null, i.toString())
        }
    }

    fun togglePause() {
        if (!speaking) return
        if (paused) {
            paused = false
            speakFrom(index)
        } else {
            paused = true
            tts?.stop()
        }
    }

    fun cycleRate() {
        val rates = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val next = rates[(rates.indexOf(rate) + 1) % rates.size]
        rate = next
        if (speaking && !paused) speakFrom(index)
    }

    fun stop() {
        speaking = false
        paused = false
        chunks = emptyList()
        index = 0
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
