package com.aragao.vab.core.ai

import android.content.Context
import android.os.Environment
import com.aragao.vab.llama.LlamaEngine
import com.aragao.vab.whisper.WhisperEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

class InferenceCancelledException : CancellationException("Job cancelado pelo usuário")

enum class AiInferenceStage(
    val stepNumber: Int,
    val shortLabel: String,
    val detailLabel: String
) {
    IDLE(0, "Descansando", "Descansando • memória livre"),
    LOADING_MODEL(1, "1/4 Modelo", "Etapa 1/4 • Carregando modelo Qwen3..."),
    PREFILL(2, "2/4 Lendo", "Etapa 2/4 • Lendo pedido, memórias e calendário..."),
    THINKING(3, "3/4 Pensando", "Etapa 3/4 • Raciocinando em português..."),
    STRUCTURING_JSON(4, "4/4 Montando", "Etapa 4/4 • Estruturando nota final...")
}

data class ModelRuntimeStatus(
    val whisperModelFile: File? = null,
    val slmModelFile: File? = null,
    val whisperLoadedInRam: Boolean = false,
    val slmLoadedInRam: Boolean = false,
    val statusMessage: String = "Descansando • memória livre",
    val inferenceStage: AiInferenceStage = AiInferenceStage.IDLE
)

/**
 * Gerencia os arquivos de modelos (.bin do Whisper e .gguf do Qwen) e implementa
 * o carregamento Lazy na fila com liberação automática de RAM após 2 minutos ocioso.
 */
class ModelManager(private val context: Context) {

    companion object {
        const val DEFAULT_QWEN_FILENAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf"
        const val DEFAULT_QWEN_ASSET = DEFAULT_QWEN_FILENAME
        private const val DEFAULT_QWEN_SIZE = 491_400_032L
        const val DEFAULT_WHISPER_ASSET = "whisper-default.bin"
        const val DEFAULT_WHISPER_FILENAME = "whisper-small-q8_0.bin"
        const val RELEASE_IMMEDIATELY_ON_IDLE = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val whisperEngine = WhisperEngine()
    val llamaEngine = LlamaEngine()

    private var keepAliveJob: Job? = null
    private val inferenceMutex = Mutex()
    private val activeCancelled = AtomicBoolean(false)

    fun cancelActiveInference() {
        activeCancelled.set(true)
        keepAliveJob?.cancel()
        llamaEngine.requestCancel()
    }

    private val _runtimeStatus = MutableStateFlow(ModelRuntimeStatus())
    val runtimeStatus: StateFlow<ModelRuntimeStatus> = _runtimeStatus.asStateFlow()

    private val modelsDir: File by lazy {
        File(context.filesDir, "models").apply { mkdirs() }
    }

    private suspend fun resolveWhisperModel(customPath: String?): File? = withContext(Dispatchers.IO) {
        if (!customPath.isNullOrBlank()) {
            val f = File(customPath)
            if (f.exists() && f.length() > 0L) return@withContext f
        }

        // Remove modelos antigos menores (base 60MB ou small-q5_1 182MB) para garantir upgrade para small-q8_0 (252MB)
        for (oldName in listOf("whisper-default.bin", "whisper-small-q5_1.bin")) {
            val oldFile = File(modelsDir, oldName)
            if (oldFile.exists() && oldFile.length() < 230_000_000L) {
                runCatching { oldFile.delete() }
            }
        }

        // 1) Verifica se o modelo small-q8_0 atualizado já foi extraído em filesDir/models/
        val internalFile = File(modelsDir, DEFAULT_WHISPER_FILENAME)
        if (internalFile.exists() && internalFile.length() > 230_000_000L) {
            return@withContext internalFile
        }

        // 2) Tenta extrair dos assets do APK (flavor demoBundled) apenas se o asset estiver empacotado
        if (hasAsset("models/$DEFAULT_WHISPER_ASSET")) {
            _runtimeStatus.value = _runtimeStatus.value.copy(
                statusMessage = "Preparando voz offline (1ª vez)..."
            )
            if (extractAssetIfPresent("models/$DEFAULT_WHISPER_ASSET", internalFile)) {
                return@withContext internalFile
            }
        }

        // 3) Fallback devSlim: procura em pastas acessíveis do aparelho
        findExternalModelFile(".bin")
    }

    private suspend fun resolveSlmModel(customPath: String?): File? = withContext(Dispatchers.IO) {
        if (!customPath.isNullOrBlank()) {
            val f = File(customPath)
            if (f.exists() && f.length() > 0L) return@withContext f
        }

        val internalFile = File(modelsDir, DEFAULT_QWEN_FILENAME)
        if (internalFile.length() == DEFAULT_QWEN_SIZE) {
            return@withContext internalFile
        }

        if (hasAsset("models/$DEFAULT_QWEN_ASSET")) {
            _runtimeStatus.value = _runtimeStatus.value.copy(
                statusMessage = "Preparando Qwen2.5 0.5B offline (1ª vez)..."
            )
            if (extractAssetIfPresent("models/$DEFAULT_QWEN_ASSET", internalFile)) {
                return@withContext internalFile
            }
        }

        findExternalModelFile(".gguf", DEFAULT_QWEN_FILENAME)
    }

    private fun findExternalModelFile(extension: String, preferredName: String? = null): File? {
        val searchDirs = listOfNotNull(
            context.getExternalFilesDir("models"),
            context.getExternalFilesDir(null),
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "vab-models"),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        )
        if (preferredName != null) {
            searchDirs.asSequence().map { File(it, preferredName) }
                .firstOrNull { it.isFile && it.length() == DEFAULT_QWEN_SIZE }?.let { return it }
        }
        for (dir in searchDirs) {
            val found = runCatching {
                dir.listFiles { file ->
                    file.isFile && file.length() > 1024L && file.name.endsWith(extension, ignoreCase = true)
                }?.firstOrNull()
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    suspend fun refreshDetectedModels(
        customWhisperPath: String?,
        customSlmPath: String?,
        preferNativeSpeech: Boolean = true
    ) = inferenceMutex.withLock {
        val w = resolveWhisperModel(customWhisperPath)
        val s = resolveSlmModel(customSlmPath)
        val ready = if (preferNativeSpeech) s != null else (w != null && s != null)
        val msg = if (ready) {
            "Pronto • memória livre"
        } else {
            "Faltando modelo offline — importe na aba Buddy"
        }
        _runtimeStatus.value = _runtimeStatus.value.copy(
            whisperModelFile = w,
            slmModelFile = s,
            statusMessage = msg
        )
    }

    suspend fun transcribeBatchAndReleaseWhisper(
        wavFile: File,
        customWhisperPath: String?
    ): Result<String> = inferenceMutex.withLock {
        keepAliveJob?.cancel()
        // Garante que SLM e Whisper não disputem pico de RAM simultaneamente em aparelhos menores
        if (llamaEngine.isLoaded) {
            llamaEngine.unload()
        }

        val modelFile = resolveWhisperModel(customWhisperPath)
            ?: return@withLock Result.failure(IllegalStateException("Modelo de voz (.bin) não encontrado. Importe na aba Buddy ou instale o APK completo."))

        _runtimeStatus.value = _runtimeStatus.value.copy(
            whisperModelFile = modelFile,
            whisperLoadedInRam = true,
            slmLoadedInRam = false,
            statusMessage = "Ouvindo seu áudio..."
        )

        if (!whisperEngine.ensureLoaded(modelFile)) {
            _runtimeStatus.value = _runtimeStatus.value.copy(
                whisperLoadedInRam = false,
                statusMessage = "Falha ao carregar modelo Whisper"
            )
            return@withLock Result.failure(IllegalStateException("Falha ao inicializar Whisper em C++"))
        }

        val text = whisperEngine.transcribeWavFile(wavFile, "pt")
        Result.success(text)
    }

    suspend fun unloadWhisperNow() = inferenceMutex.withLock {
        whisperEngine.unload()
        _runtimeStatus.value = _runtimeStatus.value.copy(
            whisperLoadedInRam = false
        )
    }

    suspend fun decideWithSlmAndScheduleUnload(
        systemPrompt: String,
        userPrompt: String,
        gbnfGrammar: String,
        customSlmPath: String?,
        onPartialJson: ((String) -> Unit)? = null
    ): Result<String> = inferenceMutex.withLock {
        activeCancelled.set(false)
        keepAliveJob?.cancel()
        if (whisperEngine.isLoaded) {
            whisperEngine.unload()
        }

        val modelFile = resolveSlmModel(customSlmPath)
            ?: return@withLock Result.failure(IllegalStateException("Modelo de IA (.gguf) não encontrado. Importe na aba Buddy ou instale o APK completo."))

        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }

        _runtimeStatus.value = _runtimeStatus.value.copy(
            slmModelFile = modelFile,
            whisperLoadedInRam = false,
            slmLoadedInRam = true,
            inferenceStage = AiInferenceStage.LOADING_MODEL,
            statusMessage = AiInferenceStage.LOADING_MODEL.detailLabel
        )

        if (!llamaEngine.ensureLoaded(modelFile)) {
            _runtimeStatus.value = _runtimeStatus.value.copy(
                slmLoadedInRam = false,
                inferenceStage = AiInferenceStage.IDLE,
                statusMessage = "Falha ao carregar modelo Qwen (.gguf)"
            )
            return@withLock Result.failure(IllegalStateException("Falha ao inicializar Qwen no llama.cpp"))
        }

        if (activeCancelled.get()) {
            scheduleKeepAliveUnload()
            return@withLock Result.failure(InferenceCancelledException())
        }

        val jsonOut = llamaEngine.generateConstrainedJson(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            gbnfGrammar = gbnfGrammar,
            maxTokens = 768,
            temperature = 0.15f,
            onPartialOutput = { chunk ->
                when (chunk) {
                    "__VAB_STAGE__:PREFILL" -> _runtimeStatus.value = _runtimeStatus.value.copy(
                        inferenceStage = AiInferenceStage.PREFILL,
                        statusMessage = AiInferenceStage.PREFILL.detailLabel
                    )
                    "__VAB_STAGE__:THINK" -> _runtimeStatus.value = _runtimeStatus.value.copy(
                        inferenceStage = AiInferenceStage.THINKING,
                        statusMessage = AiInferenceStage.THINKING.detailLabel
                    )
                    "__VAB_STAGE__:JSON" -> _runtimeStatus.value = _runtimeStatus.value.copy(
                        inferenceStage = AiInferenceStage.STRUCTURING_JSON,
                        statusMessage = AiInferenceStage.STRUCTURING_JSON.detailLabel
                    )
                    else -> onPartialJson?.invoke(chunk)
                }
            }
        )

        scheduleKeepAliveUnload()
        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }
        when {
            jsonOut == "__VAB_ERROR__:PROMPT_TOO_LONG" ->
                Result.failure(IllegalArgumentException("A nota excede o limite do modelo. Divida o texto em anotações menores."))
            jsonOut.isBlank() -> Result.failure(IllegalStateException("Saída JSON vazia retornada pelo SLM"))
            else -> Result.success(jsonOut)
        }
    }

    private fun scheduleKeepAliveUnload() {
        // Libera imediatamente a RAM nativa ao concluir a decisão (sem reter 480MB por 2 minutos)
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            inferenceMutex.withLock { releaseModels() }
        }
    }

    suspend fun forceReleaseAllRam() = inferenceMutex.withLock {
        keepAliveJob?.cancel()
        releaseModels()
    }

    private suspend fun releaseModels() {
        whisperEngine.unload()
        llamaEngine.unload()
        _runtimeStatus.value = _runtimeStatus.value.copy(
            whisperLoadedInRam = false,
            slmLoadedInRam = false,
            inferenceStage = AiInferenceStage.IDLE,
            statusMessage = "Descansando • memória livre"
        )
    }

    private fun hasAsset(assetPath: String): Boolean {
        return try {
            context.assets.open(assetPath).close()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun extractAssetIfPresent(assetPath: String, targetFile: File): Boolean {
        return try {
            context.assets.open(assetPath).use { input ->
                val temp = File(targetFile.parentFile, "${targetFile.name}.tmp")
                temp.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
                temp.renameTo(targetFile)
            }
            targetFile.exists() && targetFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }
}
