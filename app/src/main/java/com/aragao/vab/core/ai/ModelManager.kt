package com.aragao.vab.core.ai

import android.app.ActivityManager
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
    LOADING_MODEL(1, "1/4 Modelo", "Etapa 1/4 • Carregando Qwen3 1.7B (modo leve)..."),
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
        const val DEFAULT_QWEN_FILENAME = "Qwen3-1.7B-Q4_K_M.gguf"
        const val DEFAULT_QWEN_DISPLAY_NAME = "Qwen3 1.7B (Q4 • Offline)"
        const val DEFAULT_QWEN_DOWNLOAD_URL =
            "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf"
        const val DEFAULT_QWEN_EXPECTED_BYTES = 1_107_409_472L
        const val LEGACY_QWEN_3B_FILENAME = "qwen2.5-3b-instruct-q3_k_m.gguf"
        const val LEGACY_QWEN_15B_FILENAME = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
        const val LEGACY_QWEN_ASSET = "qwen-default.gguf"
        const val DEFAULT_QWEN_ASSET = DEFAULT_QWEN_FILENAME
        private const val MIN_VALID_QWEN_SIZE = 100_000_000L
        private const val MIN_SAFE_AVAILABLE_RAM_BYTES = 350L * 1024L * 1024L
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

    fun recommendedModelFile(): File = File(modelsDir, DEFAULT_QWEN_FILENAME)

    fun isRecommendedModelInstalled(): Boolean {
        val f = recommendedModelFile()
        if (f.isFile && f.length() >= MIN_VALID_QWEN_SIZE) return true
        val legacy = File(modelsDir, LEGACY_QWEN_ASSET)
        return legacy.isFile && legacy.length() == DEFAULT_QWEN_EXPECTED_BYTES
    }

    fun hasWhisperModel(): Boolean = _runtimeStatus.value.whisperModelFile?.exists() == true

    private suspend fun ensureSafeRamHeadroom(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        if (!info.lowMemory && info.availMem >= MIN_SAFE_AVAILABLE_RAM_BYTES) return true
        // Dá uma folga leve ao GC e reavalia uma vez antes de desistir
        System.gc()
        delay(600L)
        am.getMemoryInfo(info)
        return !info.lowMemory && info.availMem >= MIN_SAFE_AVAILABLE_RAM_BYTES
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

        for (candidateName in listOf(DEFAULT_QWEN_FILENAME, LEGACY_QWEN_ASSET, LEGACY_QWEN_15B_FILENAME, LEGACY_QWEN_3B_FILENAME)) {
            val internalFile = File(modelsDir, candidateName)
            if (internalFile.isFile && internalFile.length() >= MIN_VALID_QWEN_SIZE) {
                return@withContext internalFile
            }
        }

        // Aceita qualquer .gguf válido já presente no diretório interno
        modelsDir.listFiles { file ->
            file.isFile && file.length() >= MIN_VALID_QWEN_SIZE && file.name.endsWith(".gguf", ignoreCase = true)
        }?.maxByOrNull { it.length() }?.let { return@withContext it }

        val bundledAssetName = listOf(DEFAULT_QWEN_ASSET, LEGACY_QWEN_15B_FILENAME, LEGACY_QWEN_ASSET)
            .firstOrNull { hasAsset("models/$it") }
        if (bundledAssetName != null) {
            val targetFile = File(modelsDir, bundledAssetName)
            _runtimeStatus.value = _runtimeStatus.value.copy(
                statusMessage = "Preparando Qwen offline (1ª vez)..."
            )
            if (extractAssetIfPresent("models/$bundledAssetName", targetFile)) {
                return@withContext targetFile
            }
        }

        findExternalModelFile(".gguf", DEFAULT_QWEN_FILENAME)
            ?: findExternalModelFile(".gguf", LEGACY_QWEN_15B_FILENAME)
            ?: findExternalModelFile(".gguf", LEGACY_QWEN_ASSET)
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
                .firstOrNull { it.isFile && it.length() >= MIN_VALID_QWEN_SIZE }?.let { return it }
        }
        for (dir in searchDirs) {
            val found = runCatching {
                dir.listFiles { file ->
                    file.isFile && file.length() > 10_000_000L && file.name.endsWith(extension, ignoreCase = true)
                }?.maxByOrNull { it.length() }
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
        onPartialJson: ((String) -> Unit)? = null,
        releaseImmediately: Boolean = true
    ): Result<String> = inferenceMutex.withLock {
        activeCancelled.set(false)
        keepAliveJob?.cancel()
        if (whisperEngine.isLoaded) {
            whisperEngine.unload()
        }

        val modelFile = resolveSlmModel(customSlmPath)
            ?: return@withLock Result.failure(IllegalStateException("Modelo offline Qwen3 1.7B ainda não baixado. Baixe em Configurações ou aguarde o download."))

        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }

        if (!llamaEngine.isLoaded && !ensureSafeRamHeadroom()) {
            _runtimeStatus.value = _runtimeStatus.value.copy(
                slmLoadedInRam = false,
                inferenceStage = AiInferenceStage.IDLE,
                statusMessage = "Aguardando memória RAM livre"
            )
            return@withLock Result.failure(
                IllegalStateException("RAM livre baixa no momento. Sua nota P? está salva e pode ser reprocessada em instantes.")
            )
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

        if (releaseImmediately) {
            scheduleKeepAliveUnload()
        }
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

    /**
     * Job leve de segundo plano: gera uma descrição com a personalidade do Buddy reaproveitando
     * o modelo já quente na RAM (e cancela instantaneamente se o usuário enviar uma nova captura).
     */
    suspend fun generateBuddyNote(
        systemPrompt: String,
        userPrompt: String,
        gbnfGrammar: String,
        customSlmPath: String?
    ): Result<String> = inferenceMutex.withLock {
        activeCancelled.set(false)
        keepAliveJob?.cancel()
        if (whisperEngine.isLoaded) {
            whisperEngine.unload()
        }
        val modelFile = resolveSlmModel(customSlmPath)
            ?: return@withLock Result.failure(IllegalStateException("Modelo de IA (.gguf) não encontrado."))
        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }
        if (!llamaEngine.ensureLoaded(modelFile)) {
            return@withLock Result.failure(IllegalStateException("Falha ao inicializar Qwen no llama.cpp"))
        }
        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }
        val jsonOut = llamaEngine.generateConstrainedJson(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            gbnfGrammar = gbnfGrammar,
            maxTokens = 160,
            temperature = 0.35f,
            onPartialOutput = null
        )
        if (activeCancelled.get()) {
            return@withLock Result.failure(InferenceCancelledException())
        }
        if (jsonOut.isBlank() || jsonOut.startsWith("__VAB_ERROR__:")) {
            Result.failure(IllegalStateException("Nota criativa vazia"))
        } else {
            Result.success(jsonOut)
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
