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
import com.aragao.vab.core.ai.SpeechTranscriptAccumulator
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
        private const val READY_TIMEOUT_MS = 2800L

        fun describeError(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Microfone indisponível"
            SpeechRecognizer.ERROR_CLIENT -> "Erro no cliente de voz"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Sem permissão de microfone"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Sem conexão para voz"
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nenhuma fala captada"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Reconhecedor ocupado"
            SpeechRecognizer.ERROR_SERVER -> "Serviço de voz indisponível"
            else -> "Falha na voz ($code)"
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onResultCallback: ((String) -> Unit)? = null
    private var onFallbackCallback: ((String) -> Unit)? = null

    private val transcriptAccumulator = SpeechTranscriptAccumulator()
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
    private var stopGraceRunnable: Runnable? = null
    private var stopFlushRunnable: Runnable? = null
    private var unmuteBeepRunnable: Runnable? = null
    private var readyTimeoutRunnable: Runnable? = null
    private var emptyRestartCount: Int = 0
    private var busyRetryCount: Int = 0
    private var cycleReady: Boolean = false
    private var readyRetryDone: Boolean = false
    private var mutedSystemBeep: Boolean = false
    private var mutedMusicBeep: Boolean = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isReadyForSpeech = MutableStateFlow(false)
    val isReadyForSpeech: StateFlow<Boolean> = _isReadyForSpeech.asStateFlow()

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
        _isReadyForSpeech.value = false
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
                transcriptAccumulator.clear()
                emptyRestartCount = 0
                busyRetryCount = 0
                cycleReady = false
                readyRetryDone = false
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
                // Dá 350ms de margem antes de cortar o microfone para a última palavra terminar de entrar no buffer
                stopGraceRunnable?.let { mainHandler.removeCallbacks(it) }
                stopGraceRunnable = Runnable {
                    if (sessionActive) {
                        runCatching { recognizer?.stopListening() }
                    }
                }
                mainHandler.postDelayed(stopGraceRunnable!!, 350L)

                // Aguarda até 1.6s pelo onResults final com a última sílaba antes de forçar a entrega
                stopFlushRunnable?.let { mainHandler.removeCallbacks(it) }
                stopFlushRunnable = Runnable {
                    if (sessionActive) {
                        finishSessionAndDeliver()
                    }
                }
                mainHandler.postDelayed(stopFlushRunnable!!, 1600L)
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
        transcriptAccumulator.clear()
        _isListening.value = false
        _isReadyForSpeech.value = false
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
        cycleReady = false
        _isReadyForSpeech.value = false
        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        readyTimeoutRunnable = null

        runCatching {
            // Sempre cria uma instância limpa: evita binder travado/mudo em serviços de sobreposição no Android 13/14
            destroyRecognizerOnly()
            val sr = if (activeUseOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (sessionActive) {
                        cycleReady = true
                        _isReadyForSpeech.value = true
                        _isListening.value = true
                        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        readyTimeoutRunnable = null
                    }
                }

                override fun onBeginningOfSpeech() {
                    if (sessionActive) {
                        cycleReady = true
                        _isReadyForSpeech.value = true
                        _isListening.value = true
                        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        readyTimeoutRunnable = null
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
                    if (!sessionActive) return
                    val locked = transcriptAccumulator.flushPartialOnPause()
                    if (locked.isNotEmpty()) {
                        _livePartialTranscript.value = locked
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!sessionActive) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        val now = System.currentTimeMillis()
                        lastActivityMs = now
                        _livePartialTranscript.value = transcriptAccumulator.onPartial(partial, now)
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
                    val combined = transcriptAccumulator.onFinalResult(best)
                    if (best.isNotEmpty()) {
                        lastActivityMs = System.currentTimeMillis()
                    }
                    if (combined.isNotEmpty()) {
                        _livePartialTranscript.value = combined
                    }

                    emptyRestartCount = 0
                    busyRetryCount = 0
                    if (holdToTalkActive && !userRequestedStop) {
                        // Mantém gravando continuamente até o usuário soltar o botão ou clicar em Enviar
                        scheduleCycleRestart(150L, silent = true)
                    } else {
                        finishSessionAndDeliver()
                    }
                }

                override fun onError(error: Int) {
                    if (!sessionActive) return
                    _amplitude.value = 0f

                    // SEMPRE salva o trecho parcial antes de qualquer reinício/fallback para nunca apagar a fala em pausas de silêncio
                    val preserved = transcriptAccumulator.flushPartialOnPause()
                    if (preserved.isNotEmpty()) {
                        _livePartialTranscript.value = preserved
                    }

                    if (activeUseOnDevice && activeAllowCloudFallback &&
                        SpeechRecognizer.isRecognitionAvailable(context) &&
                        error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        activeUseOnDevice = false
                        activeAllowCloudFallback = false
                        scheduleCycleRestart(80L, silent = true)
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
                        scheduleCycleRestart(80L, silent = true)
                        return
                    }

                    val isBenignPause = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

                    if (userRequestedStop) {
                        finishSessionAndDeliver()
                        return
                    }

                    if (isBenignPause) {
                        val hasAnySpeech = transcriptAccumulator.hasSpeech()
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                            destroyRecognizerOnly()
                            if (busyRetryCount < 2) {
                                busyRetryCount++
                                scheduleCycleRestart(650L, silent = true)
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
                            val cb = onFallbackCallback
                            cancel()
                            cb?.invoke(describeError(error))
                        }
                        return
                    }

                    // Erro real (ex.: rede/áudio): se já captou fala, entrega; senão faz fallback com mensagem legível
                    if (transcriptAccumulator.combinedText().isNotBlank()) {
                        finishSessionAndDeliver()
                    } else {
                        val cb = onFallbackCallback
                        cancel()
                        cb?.invoke(describeError(error))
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
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5500)
            }

            recognizer = sr
            sr.startListening(intent)

            // Watchdog de inicialização: se o serviço de voz travar sem disparar onReadyForSpeech (comum em overlay), tenta recuperar
            val readyCheck = Runnable {
                if (!sessionActive || userRequestedStop || cycleReady) return@Runnable
                if (!readyRetryDone) {
                    readyRetryDone = true
                    if (!activeUseOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                    ) {
                        activeUseOnDevice = true
                        activeAllowCloudFallback = false
                    } else if (activeUseOnDevice && SpeechRecognizer.isRecognitionAvailable(context)) {
                        activeUseOnDevice = false
                        activeAllowCloudFallback = false
                    }
                    scheduleCycleRestart(120L, silent = true)
                } else if (transcriptAccumulator.combinedText().isNotBlank()) {
                    finishSessionAndDeliver()
                } else {
                    val cb = onFallbackCallback
                    cancel()
                    cb?.invoke("Microfone não respondeu em segundo plano")
                }
            }
            readyTimeoutRunnable = readyCheck
            mainHandler.postDelayed(readyCheck, READY_TIMEOUT_MS)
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
            } else if (transcriptAccumulator.combinedText().isNotBlank()) {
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
        val hasAnyText = transcriptAccumulator.hasSpeech()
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

        val finalText = transcriptAccumulator.combinedText()
        transcriptAccumulator.clear()
        val resultCb = onResultCallback
        val fallbackCb = onFallbackCallback
        onResultCallback = null
        onFallbackCallback = null
        _isListening.value = false
        _isReadyForSpeech.value = false
        _amplitude.value = 0f
        _livePartialTranscript.value = ""

        if (finalText.isNotBlank()) {
            resultCb?.invoke(finalText)
        } else {
            fallbackCb?.invoke("Nenhuma fala captada")
        }
    }

    private fun clearPendingRunnables() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        stopGraceRunnable?.let { mainHandler.removeCallbacks(it) }
        stopFlushRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
        restartRunnable = null
        stopGraceRunnable = null
        stopFlushRunnable = null
        unmuteBeepRunnable = null
        readyTimeoutRunnable = null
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
