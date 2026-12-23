package by.langvest.bred.bridge

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

class NativeTts(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var destroyed = false
    private var pendingText: String? = null
    private var utteranceCounter = 0L

    fun speak(text: String) {
        if (text.isBlank()) return
        runOnMain {
            if (destroyed) return@runOnMain
            if (ready) {
                speakNow(text)
            } else if (!failed) {
                pendingText = text
                initIfNeeded()
            }
        }
    }

    fun stop() {
        runOnMain {
            pendingText = null
            if (ready) {
                try {
                    engine?.stop()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun destroy() {
        runOnMain {
            if (destroyed) return@runOnMain
            destroyed = true
            pendingText = null
            ready = false
            try {
                engine?.stop()
                engine?.shutdown()
            } catch (_: Exception) {
            }
            engine = null
        }
    }

    private fun initIfNeeded() {
        if (engine != null || destroyed) return

        var created: TextToSpeech? = null
        try {
            created = TextToSpeech(appContext) { status ->
                // The callback can arrive before the constructor assignment is visible;
                // post to main so `created` is assigned first.
                mainHandler.post {
                    val tts = created
                    if (destroyed) {
                        try {
                            tts?.shutdown()
                        } catch (_: Exception) {
                        }
                        if (engine === tts) engine = null
                        return@post
                    }

                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        engine = tts
                        configure(tts)
                        ready = true
                        val text = pendingText
                        pendingText = null
                        if (text != null) speakNow(text)
                    } else {
                        failed = true
                        pendingText = null
                        try {
                            tts?.shutdown()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: Exception) {
            failed = true
            pendingText = null
            return
        }
        engine = created
    }

    private fun configure(tts: TextToSpeech) {
        try {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (_: Exception) {
        }
        try {
            tts.setSpeechRate(1.2f)
        } catch (_: Exception) {
        }
        try {
            val result = tts.setLanguage(Locale("ru", "RU"))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.getDefault())
            }
        } catch (_: Exception) {
        }
    }

    private fun speakNow(text: String) {
        val tts = engine ?: return
        try {
            tts.stop()
            val utteranceId = "bred-${++utteranceCounter}"
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
        } catch (_: Exception) {
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
