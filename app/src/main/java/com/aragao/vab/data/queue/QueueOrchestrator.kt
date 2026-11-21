package com.aragao.vab.data.queue

import com.aragao.vab.core.ai.GbnfGrammarBuilder
import com.aragao.vab.core.ai.InferenceCancelledException
import com.aragao.vab.core.ai.ModelManager
import com.aragao.vab.core.ai.PromptBuilder
import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.BoardRepository
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class InvalidInputNotice(
    val itemId: Long,
    val inputText: String,
    val reason: String,
    val reasoning: String,
    val timestampMs: Long = System.currentTimeMillis()
)

class QueueOrchestrator(
    private val queueDao: QueueDao,
    private val boardRepository: BoardRepository,
    private val settingsRepository: SettingsRepository,
    private val modelManager: ModelManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val cancelledIds = ConcurrentHashMap.newKeySet<Long>()
    @Volatile
    private var currentProcessingItemId: Long? = null
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val _lastCelebrationTimestamp = MutableStateFlow(0L)
    val lastCelebrationTimestamp: StateFlow<Long> = _lastCelebrationTimestamp.asStateFlow()

    private val _latestInvalidNotice = MutableStateFlow<InvalidInputNotice?>(null)
    val latestInvalidNotice: StateFlow<InvalidInputNotice?> = _latestInvalidNotice.asStateFlow()

    private val _latestMemoryNotice = MutableStateFlow<String?>(null)
    val latestMemoryNotice: StateFlow<String?> = _latestMemoryNotice.asStateFlow()

    private val _liveThinking = MutableStateFlow<Pair<Long, String>?>(null)
    val liveThinking: StateFlow<Pair<Long, String>?> = _liveThinking.asStateFlow()

    private val _invalidEvents = MutableSharedFlow<InvalidInputNotice>(extraBufferCapacity = 8)
    val invalidEvents: SharedFlow<InvalidInputNotice> = _invalidEvents.asSharedFlow()

    val allItemsFlow = queueDao.observeAll()
    val activeCountFlow = queueDao.observeActiveCount()

    init {
        // Recupera itens interrompidos em DECIDING/TRANSCRIBING (ex.: processo encerrado pelo Android)
        // e retoma a fila quando o editor Markdown cru estiver desbloqueado.
        scope.launch {
            queueDao.recoverInterruptedItems()
            boardRepository.isRawEditorLocked.collect { locked ->
                if (!locked) {
                    triggerProcessing()
                }
            }
        }
    }

    fun dismissInvalidNotice() {
        _latestInvalidNotice.value = null
    }

    fun dismissMemoryNotice() {
        _latestMemoryNotice.value = null
    }

    fun enqueueAudio(wavFile: File) {
        scope.launch {
            queueDao.insert(
                QueueItemEntity(
                    inputType = QueueInputType.AUDIO,
                    audioFilePath = wavFile.absolutePath,
                    status = QueueStatus.PENDING
                )
            )
            triggerProcessing()
        }
    }

    fun enqueueText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        scope.launch {
            queueDao.insert(
                QueueItemEntity(
                    inputType = QueueInputType.TEXT,
                    contentText = clean,
                    status = QueueStatus.PENDING
                )
            )
            triggerProcessing()
        }
    }

    fun undoItem(itemId: Long) {
        scope.launch {
            val item = queueDao.getById(itemId) ?: return@launch
            val snapshot = item.previousMarkdownSnapshot ?: return@launch
            if (item.status != QueueStatus.APPLIED) return@launch

            boardRepository.saveRawMarkdown(snapshot)
            queueDao.update(
                item.copy(
                    status = QueueStatus.UNDONE,
                    appliedSummary = "${item.appliedSummary} (Desfeito)"
                )
            )
        }
    }

    fun reprocessItem(itemId: Long) {
        cancelledIds.remove(itemId)
        scope.launch {
            val item = queueDao.getById(itemId) ?: return@launch
            queueDao.update(
                item.copy(
                    status = QueueStatus.PENDING,
                    appliedSummary = "",
                    errorMessage = null,
                    validationStatus = "",
                    invalidReason = ""
                )
            )
            triggerProcessing()
        }
    }

    fun cancelItem(itemId: Long) {
        cancelledIds.add(itemId)
        if (currentProcessingItemId == itemId) {
            modelManager.cancelActiveInference()
            _liveThinking.value = null
        }
        scope.launch {
            val item = queueDao.getById(itemId) ?: return@launch
            val cancellable = item.status in listOf(
                QueueStatus.PENDING,
                QueueStatus.TRANSCRIBING,
                QueueStatus.DECIDING,
                QueueStatus.WAITING_EDITOR
            )
            if (cancellable) {
                queueDao.update(
                    item.copy(
                        status = QueueStatus.CANCELLED,
                        appliedSummary = "Cancelado pelo usuário",
                        errorMessage = null
                    )
                )
            }
        }
    }

    fun cancelActiveOrNextJob() {
        val activeId = currentProcessingItemId ?: _liveThinking.value?.first
        if (activeId != null) {
            cancelItem(activeId)
            return
        }
        scope.launch {
            val next = queueDao.getProcessableItems().firstOrNull()
            if (next != null) {
                cancelItem(next.id)
            }
        }
    }

    private suspend fun isItemCancelled(itemId: Long): Boolean {
        if (cancelledIds.contains(itemId)) return true
        return queueDao.getById(itemId)?.status == QueueStatus.CANCELLED
    }

    private suspend fun markItemCancelled(item: QueueItemEntity) {
        cancelledIds.remove(item.id)
        queueDao.update(
            item.copy(
                status = QueueStatus.CANCELLED,
                appliedSummary = "Cancelado pelo usuário",
                errorMessage = null
            )
        )
    }

    fun clearFinishedHistory() {
        scope.launch {
            queueDao.clearFinishedHistory()
        }
    }

    fun triggerProcessing() {
        scope.launch {
            if (workerMutex.isLocked) return@launch
            workerMutex.withLock {
                try {
                    processLoop()
                } finally {
                    if (queueDao.getProcessableItems().isEmpty()) {
                        modelManager.forceReleaseAllRam()
                    }
                }
            }
        }
    }

    fun releaseRamIfQueueIdle() {
        scope.launch {
            if (!workerMutex.isLocked && queueDao.getProcessableItems().isEmpty()) {
                modelManager.forceReleaseAllRam()
            }
        }
    }

    private suspend fun processLoop() {
        while (true) {
            val items = queueDao.getProcessableItems()
            if (items.isEmpty()) break

            val settings = settingsRepository.getSnapshot()

            // Fase 1: Transcreve em lote todos os áudios ainda sem texto antes de abrir o SLM
            val audioNeedingStt = items.filter {
                it.inputType == QueueInputType.AUDIO && it.contentText.isBlank()
            }
            if (audioNeedingStt.isNotEmpty()) {
                for (audioItem in audioNeedingStt) {
                    if (isItemCancelled(audioItem.id)) {
                        markItemCancelled(audioItem)
                        continue
                    }
                    queueDao.update(audioItem.copy(status = QueueStatus.TRANSCRIBING, errorMessage = null))
                    val wavFile = audioItem.audioFilePath?.let(::File)
                    if (wavFile == null || !wavFile.exists()) {
                        queueDao.update(
                            audioItem.copy(
                                status = QueueStatus.FAILED,
                                errorMessage = "Arquivo de áudio não encontrado."
                            )
                        )
                        continue
                    }

                    currentProcessingItemId = audioItem.id
                    val sttResult = try {
                        modelManager.transcribeBatchAndReleaseWhisper(
                            wavFile = wavFile,
                            customWhisperPath = settings.customWhisperModelPath
                        )
                    } finally {
                        if (currentProcessingItemId == audioItem.id) {
                            currentProcessingItemId = null
                        }
                    }
                    if (isItemCancelled(audioItem.id)) {
                        markItemCancelled(audioItem)
                        continue
                    }
                    sttResult.fold(
                        onSuccess = { text ->
                            if (text.isBlank()) {
                                queueDao.update(
                                    audioItem.copy(
                                        status = QueueStatus.FAILED,
                                        errorMessage = "Áudio silencioso ou nenhuma fala detectada."
                                    )
                                )
                            } else {
                                queueDao.update(
                                    audioItem.copy(
                                        contentText = text,
                                        status = QueueStatus.PENDING
                                    )
                                )
                            }
                        },
                        onFailure = { err ->
                            queueDao.update(
                                audioItem.copy(
                                    status = QueueStatus.FAILED,
                                    errorMessage = err.message ?: "Falha na transcrição Whisper"
                                )
                            )
                        }
                    )
                }
                modelManager.unloadWhisperNow()
            }

            // Fase 2: Processa decisões de tickets via Qwen + GBNF
            val readyForDecision = queueDao.getProcessableItems().filter { it.contentText.isNotBlank() }
            if (readyForDecision.isEmpty()) break

            // Se o usuário estiver editando o Markdown cru, aguarda salvar para não atropelar edições
            if (boardRepository.isRawEditorLocked.value) {
                for (waitingItem in readyForDecision) {
                    if (waitingItem.status != QueueStatus.WAITING_EDITOR) {
                        queueDao.update(waitingItem.copy(status = QueueStatus.WAITING_EDITOR))
                    }
                }
                break
            }

            var madeProgress = false
            for (item in readyForDecision) {
                if (isItemCancelled(item.id)) {
                    markItemCancelled(item)
                    madeProgress = true
                    continue
                }
                if (boardRepository.isRawEditorLocked.value) {
                    queueDao.update(item.copy(status = QueueStatus.WAITING_EDITOR))
                    break
                }

                queueDao.update(item.copy(status = QueueStatus.DECIDING, errorMessage = null))

                val latestSettings = settingsRepository.getSnapshot()
                val currentBoard = boardRepository.reloadFromDisk()
                val previousMdSnapshot = boardRepository.rawMarkdown.first()

                val sectionNames = latestSettings.sections.map { it.name }
                val openIds = if (PromptBuilder.isExistingTicketEditOrCompleteIntent(item.contentText)) {
                    currentBoard.openTicketsWithSection().map { it.second.id }
                } else {
                    emptyList()
                }
                val effectiveInputForPrompt = BoardPatchEngine.stripCancelledSelfCorrection(item.contentText)

                val gbnf = GbnfGrammarBuilder.build(
                    sectionNames = sectionNames,
                    openTicketIds = openIds
                )
                val sysPrompt = PromptBuilder.buildSystemPrompt(
                    sections = latestSettings.sections,
                    userPersonalContext = latestSettings.personalContext,
                    buddyMemories = latestSettings.buddyMemories
                )
                val usrPrompt = PromptBuilder.buildUserPrompt(
                    userInputText = effectiveInputForPrompt,
                    board = currentBoard
                )

                _liveThinking.value = item.id to ""
                currentProcessingItemId = item.id
                var hasStreamedPhase1Think = false
                val slmResult = try {
                    modelManager.decideWithSlmAndScheduleUnload(
                        systemPrompt = sysPrompt,
                        userPrompt = usrPrompt,
                        gbnfGrammar = gbnf,
                        customSlmPath = latestSettings.customSlmModelPath,
                        onPartialJson = { partialJson ->
                            if (cancelledIds.contains(item.id)) return@decideWithSlmAndScheduleUnload
                            val trimmedPartial = partialJson.trimStart()
                            val closedThink = trimmedPartial.contains("</think>") || trimmedPartial.startsWith("{")
                            if (!closedThink && trimmedPartial.isNotBlank()) {
                                hasStreamedPhase1Think = true
                            }
                            if (hasStreamedPhase1Think && closedThink) {
                                // Evita reiniciar o streaming do zero ao entrar na Fase 2 (JSON)
                                return@decideWithSlmAndScheduleUnload
                            }
                            val thought = BoardPatchEngine.extractStreamingReasoning(partialJson)
                            if (thought.isNotEmpty()) {
                                _liveThinking.value = item.id to thought
                            }
                        }
                    )
                } finally {
                    if (currentProcessingItemId == item.id) {
                        currentProcessingItemId = null
                    }
                    _liveThinking.value = null
                }

                if (isItemCancelled(item.id) || slmResult.exceptionOrNull() is InferenceCancelledException) {
                    markItemCancelled(item)
                    madeProgress = true
                    continue
                }

                slmResult.fold(
                    onSuccess = { rawModelOut ->
                        val (thinkTrace, rawJson) = BoardPatchEngine.splitThinkingAndJson(rawModelOut)
                        val parsed = runCatching {
                            json.decodeFromString<DecisionPayload>(rawJson)
                        }
                        parsed.fold(
                            onSuccess = { rawPayload ->
                                val payload = BoardPatchEngine.rescueFalseInvalidIfNeeded(
                                    userInput = item.contentText,
                                    decision = rawPayload,
                                    configuredSections = latestSettings.sections
                                )
                                val effectiveReasoning = thinkTrace.ifBlank { payload.reasoning.trim() }
                                if (isItemCancelled(item.id)) {
                                    markItemCancelled(item)
                                    madeProgress = true
                                } else if (boardRepository.isRawEditorLocked.value) {
                                    queueDao.update(item.copy(status = QueueStatus.WAITING_EDITOR))
                                } else if (!payload.isValidDecision) {
                                    val reason = payload.invalid_reason?.trim().orEmpty()
                                        .ifBlank { "Entrada sem tarefa, lembrete ou atualização identificável." }
                                    queueDao.update(
                                        item.copy(
                                            status = QueueStatus.INVALID,
                                            validationStatus = "INVALIDO",
                                            reasoningText = effectiveReasoning,
                                            invalidReason = reason,
                                            rawDecisionJson = rawJson,
                                            appliedSummary = "Entrada ignorada (Inválido)",
                                            errorMessage = null
                                        )
                                    )
                                    val notice = InvalidInputNotice(
                                        itemId = item.id,
                                        inputText = item.contentText,
                                        reason = reason,
                                        reasoning = effectiveReasoning
                                    )
                                    _latestInvalidNotice.value = notice
                                    _invalidEvents.tryEmit(notice)
                                    madeProgress = true
                                } else {
                                    val (addedMemory, updatedMemories) = BoardPatchEngine.mergeDurableMemory(
                                        existingMemories = latestSettings.buddyMemories,
                                        candidateFact = payload.memory_update,
                                        rawUserInput = item.contentText
                                    )
                                    if (addedMemory != null) {
                                        settingsRepository.updateBuddyMemories(updatedMemories)
                                        _latestMemoryNotice.value = addedMemory
                                    }

                                    val outcome = BoardPatchEngine.applyDecision(
                                        board = currentBoard,
                                        decision = payload,
                                        configuredSections = latestSettings.sections,
                                        rawUserInput = item.contentText
                                    )
                                    boardRepository.saveBoard(outcome.updatedBoard)
                                    val summary = outcome.appliedDescriptions.joinToString(" • ")
                                        .ifBlank { "Nenhuma alteração necessária" }

                                    queueDao.update(
                                        item.copy(
                                            status = QueueStatus.APPLIED,
                                            validationStatus = "VALIDO",
                                            reasoningText = effectiveReasoning,
                                            invalidReason = "",
                                            rawDecisionJson = rawJson,
                                            appliedSummary = summary,
                                            previousMarkdownSnapshot = previousMdSnapshot,
                                            errorMessage = null
                                        )
                                    )
                                    _lastCelebrationTimestamp.value = System.currentTimeMillis()
                                    madeProgress = true
                                }
                            },
                            onFailure = { parseErr ->
                                queueDao.update(
                                    item.copy(
                                        status = QueueStatus.FAILED,
                                        rawDecisionJson = rawJson,
                                        errorMessage = "Erro ao interpretar JSON: ${parseErr.message}"
                                    )
                                )
                                madeProgress = true
                            }
                        )
                    },
                    onFailure = { err ->
                        queueDao.update(
                            item.copy(
                                status = QueueStatus.FAILED,
                                errorMessage = err.message ?: "Falha na inferência do SLM"
                            )
                        )
                        madeProgress = true
                    }
                )
            }

            if (!madeProgress) break
        }
    }
}
