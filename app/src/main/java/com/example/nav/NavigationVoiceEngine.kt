package com.example.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.R
import java.util.Locale

/**
 * Zero-permission, offline-capable turn-by-turn spoken guidance using Android TextToSpeech.
 * Uses transient ducking audio focus so music/podcasts dip smoothly during instructions.
 */
class NavigationVoiceEngine(private val context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    @Volatile
    private var isReady = false
    private val pendingSpeeches = ArrayDeque<String>()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null

    init {
        runCatching {
            tts = TextToSpeech(context.applicationContext, this)
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            isReady = false
            return
        }
        val engine = tts ?: return
        val locale = Locale.getDefault()
        val langRes = engine.setLanguage(locale)
        val targetLocale = if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.ITALIAN)
            Locale.ITALIAN
        } else {
            locale
        }
        selectBestInstalledVoice(engine, targetLocale)
        engine.setSpeechRate(0.96f)
        engine.setPitch(0.98f)
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                abandonFocus()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                abandonFocus()
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                abandonFocus()
            }
        })
        isReady = true
        while (pendingSpeeches.isNotEmpty()) {
            val queued = pendingSpeeches.removeFirst()
            speak(queued)
        }
    }

    private fun selectBestInstalledVoice(engine: TextToSpeech, targetLocale: Locale) {
        runCatching {
            val candidates = engine.voices.orEmpty().filter { voice ->
                voice.locale?.language.equals(targetLocale.language, ignoreCase = true) &&
                    !voice.isNetworkConnectionRequired &&
                    voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
            }
            val best = candidates.maxByOrNull { voice ->
                var score = voice.quality
                if (voice.locale?.country.equals(targetLocale.country, ignoreCase = true)) {
                    score += 1000
                }
                val lowerName = voice.name.lowercase(Locale.ROOT)
                if (lowerName.contains("wavenet") || lowerName.contains("neural") || lowerName.contains("hd")) {
                    score += 200
                } else if (lowerName.contains("local")) {
                    score += 50
                }
                score
            }
            if (best != null) {
                engine.voice = best
            }
        }
    }

    private var lastSpokenText: String = ""
    private var lastSpokenMs: Long = 0L
    private var lastSpokenTag: String? = null

    fun speak(text: String, flush: Boolean = false, tag: String? = null) {
        if (text.isBlank()) return
        val engine = tts ?: return
        if (!isReady) {
            if (flush) pendingSpeeches.clear()
            if (pendingSpeeches.size < 3 && pendingSpeeches.lastOrNull() != text) {
                pendingSpeeches.addLast(text)
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!flush) {
            val sameTextSoon = text == lastSpokenText && now - lastSpokenMs < 3500L
            val sameTagSoon = tag != null && tag == lastSpokenTag && now - lastSpokenMs < 4000L
            if (sameTextSoon || sameTagSoon) return
        }
        lastSpokenText = text
        lastSpokenMs = now
        lastSpokenTag = tag
        requestDuckFocus()
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        engine.speak(text, mode, null, "cairn_nav_$now")
    }

    fun stop() {
        pendingSpeeches.clear()
        lastSpokenText = ""
        lastSpokenMs = 0L
        lastSpokenTag = null
        runCatching { tts?.stop() }
        abandonFocus()
    }

    fun shutdown() {
        pendingSpeeches.clear()
        abandonFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isReady = false
    }

    fun formatActionText(step: NavStep): String {
        val resId = when (step.type) {
            NavManeuverType.START -> R.string.nav_dir_start
            NavManeuverType.CONTINUE -> R.string.nav_dir_continue
            NavManeuverType.SLIGHT_LEFT -> R.string.nav_dir_slight_left
            NavManeuverType.LEFT -> R.string.nav_dir_left
            NavManeuverType.SHARP_LEFT -> R.string.nav_dir_sharp_left
            NavManeuverType.SLIGHT_RIGHT -> R.string.nav_dir_slight_right
            NavManeuverType.RIGHT -> R.string.nav_dir_right
            NavManeuverType.SHARP_RIGHT -> R.string.nav_dir_sharp_right
            NavManeuverType.UTURN -> R.string.nav_dir_uturn
            NavManeuverType.ROUNDABOUT -> {
                if (step.roundaboutExit in 1..6) {
                    return context.getString(R.string.nav_dir_roundabout_exit, step.roundaboutExit)
                }
                R.string.nav_dir_roundabout
            }
            NavManeuverType.ARRIVE -> R.string.nav_dir_arrive
        }
        return context.getString(resId)
    }

    /** Combines a maneuver with an immediately following turn ("Gira a destra, poi gira a sinistra"). */
    fun formatChainedActionText(step: NavStep, nextStep: NavStep?): String {
        val first = formatActionText(step)
        if (nextStep == null ||
            nextStep.type == NavManeuverType.START ||
            nextStep.type == NavManeuverType.CONTINUE ||
            nextStep.type == NavManeuverType.ARRIVE
        ) {
            return first
        }
        val secondRaw = formatActionText(nextStep)
        val second = secondRaw.replaceFirstChar { it.lowercase(Locale.getDefault()) }
        return context.getString(R.string.nav_tts_then, first, second)
    }

    fun formatUpcomingSpeech(step: NavStep, distanceMeters: Double, followUpStep: NavStep? = null): String {
        val action = formatChainedActionText(step, followUpStep)
        val roundedM = when {
            distanceMeters >= 1000.0 -> {
                val km = (distanceMeters / 100.0).toInt() / 10.0
                return context.getString(R.string.nav_tts_in_km, String.format(Locale.getDefault(), "%.1f", km), action)
            }
            distanceMeters >= 100.0 -> ((distanceMeters / 50.0).toInt() * 50).coerceAtLeast(100)
            else -> ((distanceMeters / 10.0).toInt() * 10).coerceAtLeast(20)
        }
        return context.getString(R.string.nav_tts_in_m, roundedM, action)
    }

    private fun requestDuckFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                    .also { focusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
    }
}
