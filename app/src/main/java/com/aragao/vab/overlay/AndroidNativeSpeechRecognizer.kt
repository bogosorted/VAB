package com.aragao.vab.overlay

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Motor de reconhecimento de voz padrão do Android (`SpeechRecognizer`) com ditado contínuo:
 * - Tolera pausas de raciocínio de até 5,5 segundos sem cortar a fala no meio;
 * - Acumula blocos falados entre pausas e exibe tudo ao vivo em `livePartialTranscript`;
 * - Tenta primeiro `createOnDeviceSpeechRecognizer` (Android 12+) com fallback automático para Google Speech (`pt-BR`);
 * - Ao tocar em Parar/Enviar, entrega imediatamente o texto completo acumulado sem perder a última sílaba.
 */
class AndroidNativeSpeechRecognizer(private val context: Context) {

    companion object {
        private const val SILENCE_AFTER_SPEECH_MS = 5500L
        private const val INITIAL_SILENCE_TIMEOUT_MS = 9500L
        private const val WATCHDOG_INTERVAL_MS = 350L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onResultCallback: ((String) -> Unit)? = null
    private var onFallbackCallback: ((String) -> Unit)? = null

    private val accumulatedChunks = mutableListOf<String>()
    private var latestPartial: String = ""
    @Volatile
    private var sessionActive: Boolean = false
    @Volatile
    private var userRequestedStop: Boolean = false
    @Volatile
    private var holdToTalkActive: Boolean = false
    private var sessionSequence: Long = 0L
    private var lastActivityMs: Long = 0L
    private var activeUseOnDevice: Boolean = false
    private var activeAllowCloudFallback: Boolean = true
    private var watchdogRunnable: Runnable? = null
    private var restartRunnable: Runnable? = null
    private var stopFlushRunnable: Runnable? = null
    private var unmuteBeepRunnable: Runnable? = null
    private var emptyRestartCount: Int = 0
    private var busyRetryCount: Int = 0
    private var mutedSystemBeep: Boolean = false
    private var mutedMusicBeep: Boolean = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _livePartialTranscript = MutableStateFlow("")
    val livePartialTranscript: StateFlow<String> = _livePartialTranscript.asStateFlow()

    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
    }

    fun setHoldToTalkActive(holding: Boolean) {
        holdToTalkActive = holding
    }

    fun startListening(
        onFinalTranscript: (String) -> Unit,
        onError: (String) -> Unit,
        holdToTalk: Boolean = false
    ): Boolean {
        if (!isAvailable()) return false
        onResultCallback = onFinalTranscript
        onFallbackCallback = onError
        holdToTalkActive = holdToTalk

        // Atualiza imediatamente para a UI/bolha já entrar no estado "gravando" sem piscar
        _isListening.value = true
        _amplitude.value = 0f
        _livePartialTranscript.value = ""

        val hasGoogleSpeech = SpeechRecognizer.isRecognitionAvailable(context)
        val tryOnDeviceInitially = !hasGoogleSpeech &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        val seq = ++sessionSequence
        sessionActive = true
        userRequestedStop = false

        val startBlock = {
            if (seq == sessionSequence && sessionActive && !userRequestedStop) {
                clearPendingRunnables()
                destroyRecognizerOnly()
                accumulatedChunks.clear()
                latestPartial = ""
                emptyRestartCount = 0
                busyRetryCount = 0
                lastActivityMs = System.currentTimeMillis()
                activeUseOnDevice = tryOnDeviceInitially
                activeAllowCloudFallback = true
                scheduleWatchdog()
                startRecognizerCycle()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            startBlock()
        } else {
            mainHandler.post(startBlock)
        }
        return true
    }

    fun stopListening() {
        holdToTalkActive = false
        mainHandler.post {
            if (!sessionActive) {
                _isListening.value = false
                _amplitude.value = 0f
                return@post
            }
            userRequestedStop = true
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null

            val sr = recognizer
            if (sr != null) {
                runCatching { sr.stopListening() }
                // Garante entrega em até 650ms mesmo se o engine nativo demorar a disparar onResults
                stopFlushRunnable?.let { mainHandler.removeCallbacks(it) }
                stopFlushRunnable = Runnable {
                    if (sessionActive) {
                        finishSessionAndDeliver()
                    }
                }
                mainHandler.postDelayed(stopFlushRunnable!!, 650L)
            } else {
                finishSessionAndDeliver()
            }
        }
    }

    fun cancel() {
        sessionSequence++
        sessionActive = false
        userRequestedStop = true
        holdToTalkActive = false
        onResultCallback = null
        onFallbackCallback = null
        accumulatedChunks.clear()
        latestPartial = ""
        _isListening.value = false
        _amplitude.value = 0f
        _livePartialTranscript.value = ""

        val cleanupBlock = {
            clearPendingRunnables()
            destroyRecognizerOnly()
            restoreBeepStreams()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanupBlock()
        } else {
            mainHandler.post(cleanupBlock)
        }
    }

    private fun startRecognizerCycle(silentRestart: Boolean = false) {
        if (!sessionActive || userRequestedStop) return
        if (silentRestart) {
            suppressBeepStreamsBriefly()
        }
        runCatching {
            val sr = if (silentRestart && recognizer != null) {
                recognizer!!
            } else {
                destroyRecognizerOnly()
                if (activeUseOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context)
                }
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (sessionActive) {
                        _isListening.value = true
                    }
                }

                override fun onBeginningOfSpeech() {
                    if (sessionActive) {
                        _isListening.value = true
                        lastActivityMs = System.currentTimeMillis()
                    }
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (!sessionActive) return
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _amplitude.value = normalized
                    if (rmsdB > 4.5f) {
                        lastActivityMs = System.currentTimeMillis()
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _amplitude.value = 0f
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!sessionActive) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        latestPartial = partial
                        lastActivityMs = System.currentTimeMillis()
                        _livePartialTranscript.value = buildCombinedTranscript()
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!sessionActive) return
                    _amplitude.value = 0f
                    val best = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (best.isNotEmpty()) {
                        appendUniqueChunk(best)
                        latestPartial = ""
                        lastActivityMs = System.currentTimeMillis()
                        _livePartialTranscript.value = buildCombinedTranscript()
                    } else if (latestPartial.isNotBlank()) {
                        appendUniqueChunk(latestPartial)
                        latestPartial = ""
                        _livePartialTranscript.value = buildCombinedTranscript()
                    }

                    emptyRestartCount = 0
                    busyRetryCount = 0
                    if (holdToTalkActive && !userRequestedStop) {
                        // Mantém gravando continuamente até o usuário soltar o botão (estilo WhatsApp)
                        scheduleCycleRestart(150L, silent = true)
                    } else {
                        finishSessionAndDeliver()
                    }
                }

                override fun onError(error: Int) {
                    if (!sessionActive) return
                    _amplitude.value = 0f

                    if (activeUseOnDevice && activeAllowCloudFallback &&
                        SpeechRecognizer.isRecognitionAvailable(context) &&
                        error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        activeUseOnDevice = false
                        activeAllowCloudFallback = false
                        scheduleCycleRestart(80L)
                        return
                    }

                    if (!activeUseOnDevice && activeAllowCloudFallback &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        SpeechRecognizer.isOnDeviceRecognitionAvailable(context) &&
                        error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        activeUseOnDevice = true
                        activeAllowCloudFallback = false
                        scheduleCycleRestart(80L)
                        return
                    }

                    if (latestPartial.isNotBlank()) {
                        appendUniqueChunk(latestPartial)
                        latestPartial = ""
                        _livePartialTranscript.value = buildCombinedTranscript()
                    }

                    val isBenignPause = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

                    if (userRequestedStop) {
                        finishSessionAndDeliver()
                        return
                    }

                    if (isBenignPause) {
                        val hasAnySpeech = accumulatedChunks.isNotEmpty() || latestPartial.isNotBlank()
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                            destroyRecognizerOnly()
                            if (busyRetryCount < 2) {
                                busyRetryCount++
                                scheduleCycleRestart(650L)
                            } else if (hasAnySpeech) {
                                finishSessionAndDeliver()
                            } else {
                                val cb = onFallbackCallback
                                cancel()
                                cb?.invoke("Reconhecedor ocupado")
                            }
                            return
                        }
                        if (holdToTalkActive && !userRequestedStop) {
                            scheduleCycleRestart(220L, silent = true)
                        } else if (hasAnySpeech) {
                            finishSessionAndDeliver()
                        } else {
                            // Sem áudio captado: encerra limpo sem reiniciar ciclo nem repetir "prun, paran"
                            cancel()
                        }
                        return
                    }

                    // Erro real (ex.: rede/áudio): se já captou fala, entrega; senão faz fallback
                    if (buildCombinedTranscript().isNotBlank()) {
                        finishSessionAndDeliver()
                    } else {
                        val cb = onFallbackCallback
                        cancel()
                        cb?.invoke("Erro voz nativa ($error)")
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale("pt", "BR").toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5500)
            }

            recognizer = sr
            sr.startListening(intent)
        }.onFailure { err ->
            if (activeUseOnDevice && activeAllowCloudFallback && SpeechRecognizer.isRecognitionAvailable(context)) {
                activeUseOnDevice = false
                activeAllowCloudFallback = false
                scheduleCycleRestart(80L)
            } else if (!activeUseOnDevice && activeAllowCloudFallback &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                activeUseOnDevice = true
                activeAllowCloudFallback = false
                scheduleCycleRestart(80L)
            } else if (buildCombinedTranscript().isNotBlank()) {
                finishSessionAndDeliver()
            } else {
                val cb = onFallbackCallback
                cancel()
                cb?.invoke(err.message ?: "Falha na voz nativa")
            }
        }
    }

    private fun scheduleWatchdog() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (!sessionActive) return
                if (hasSilenceTimeoutElapsed()) {
                    finishSessionAndDeliver()
                } else {
                    mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
                }
            }
        }
        watchdogRunnable = r
        mainHandler.postDelayed(r, WATCHDOG_INTERVAL_MS)
    }

    private fun hasSilenceTimeoutElapsed(): Boolean {
        if (holdToTalkActive && !userRequestedStop) return false
        val elapsed = System.currentTimeMillis() - lastActivityMs
        val hasAnyText = accumulatedChunks.isNotEmpty() || latestPartial.isNotBlank()
        val limit = if (hasAnyText) SILENCE_AFTER_SPEECH_MS else INITIAL_SILENCE_TIMEOUT_MS
        return elapsed >= limit
    }

    private fun scheduleCycleRestart(delayMs: Long, silent: Boolean = false) {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            if (sessionActive && !userRequestedStop) {
                startRecognizerCycle(silentRestart = silent)
            }
        }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun finishSessionAndDeliver() {
        if (!sessionActive) return
        sessionActive = false
        clearPendingRunnables()
        destroyRecognizerOnly()
        restoreBeepStreams()

        val finalText = buildCombinedTranscript()
        accumulatedChunks.clear()
        latestPartial = ""
        _isListening.value = false
        _amplitude.value = 0f
        _livePartialTranscript.value = ""

        if (finalText.isNotBlank()) {
            onResultCallback?.invoke(finalText)
        }
    }

    private fun appendUniqueChunk(chunk: String) {
        val clean = chunk.trim()
        if (clean.isEmpty()) return
        val last = accumulatedChunks.lastOrNull()
        if (last != null && last.equals(clean, ignoreCase = true)) return
        accumulatedChunks.add(clean)
    }

    private fun buildCombinedTranscript(): String {
        val parts = accumulatedChunks.toMutableList()
        val p = latestPartial.trim()
        if (p.isNotEmpty() && !parts.lastOrNull().equals(p, ignoreCase = true)) {
            parts.add(p)
        }
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun clearPendingRunnables() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        stopFlushRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
        restartRunnable = null
        stopFlushRunnable = null
        unmuteBeepRunnable = null
    }

    private fun suppressBeepStreamsBriefly() {
        val am = audioManager ?: return
        runCatching {
            if (!mutedSystemBeep) {
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                mutedSystemBeep = true
            }
            if (!mutedMusicBeep && !am.isMusicActive) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                mutedMusicBeep = true
            }
        }
        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { restoreBeepStreams() }
        unmuteBeepRunnable = r
        mainHandler.postDelayed(r, 550L)
    }

    private fun restoreBeepStreams() {
        val am = audioManager ?: return
        runCatching {
            if (mutedSystemBeep) {
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
                mutedSystemBeep = false
            }
            if (mutedMusicBeep) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                mutedMusicBeep = false
            }
        }
    }

    private fun destroyRecognizerOnly() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }
}
