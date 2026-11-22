package com.aragao.vab.data.queue

import com.aragao.vab.core.ai.InferenceCancelledException
import com.aragao.vab.core.ai.ModelManager
import com.aragao.vab.core.ai.TaskDecision
import com.aragao.vab.core.ai.TaskInferenceInput
import com.aragao.vab.core.ai.TaskMemory
import com.aragao.vab.core.classroom.ClassroomTodoPrompt
import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.BoardRepository
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.MarkdownParser
import com.aragao.vab.core.markdown.TicketOperation
import com.aragao.vab.data.settings.VabSettings
import com.aragao.vab.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

data class InvalidInputNotice(
    val itemId: Long,
    val inputText: String,
    val reason: String,
    val reasoning: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val needsTaskChoice: Boolean = false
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

    fun enqueueManualNote(sectionName: String, title: String, notes: String) {
        val cleanTitle = MarkdownParser.sanitizeTicketTitle(title).ifBlank { return }
        val operation = TicketOperation(
            op = "create", section = sectionName, title = cleanTitle,
            notes = notes.replace(Regex("[\\r\\n]+"), " ").trim()
        )
        scope.launch {
            queueDao.insert(QueueItemEntity(
                inputType = QueueInputType.MANUAL, contentText = cleanTitle,
                manualOperationJson = json.encodeToString(operation)
            ))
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
                QueueStatus.WAITING_EDITOR,
                QueueStatus.WAITING_TASK_CHOICE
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

    fun chooseTask(itemId: Long, expectedReview: String, targetId: String?) {
        scope.launch {
            workerMutex.withLock {
                val item = queueDao.getById(itemId) ?: return@withLock
                if (item.status != QueueStatus.WAITING_TASK_CHOICE ||
                    item.rawDecisionJson != expectedReview || isItemCancelled(itemId)
                ) return@withLock
                val selected = json.decodeFromString<TaskDecision>(expectedReview).select(targetId) ?: return@withLock
                val plan = if (item.inputType == QueueInputType.MANUAL && targetId != null) {
                    selected.copy(payload = selected.payload.copy(operations = emptyList()))
                } else {
                    selected
                }
                val board = boardRepository.reloadFromDisk()
                val markdown = boardRepository.rawMarkdown.value
                if (markdown != item.previousMarkdownSnapshot || boardRepository.isRawEditorLocked.value) {
                    retryTaskLookup(item)
                } else if (plan.reviews.isNotEmpty()) {
                    queueDao.update(item.copy(rawDecisionJson = json.encodeToString(plan)))
                } else {
                    saveTaskDecision(
                        item, plan, board, markdown, settingsRepository.getSnapshot(), captureTime(item),
                        item.reasoningText, json.encodeToString(plan.payload)
                    )
                }
            }
            triggerProcessing()
        }
    }

    private fun captureTime(item: QueueItemEntity): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(item.createdAtEpochMs), ZoneId.systemDefault())

    private suspend fun retryTaskLookup(item: QueueItemEntity) {
        queueDao.update(item.copy(
            status = if (boardRepository.isRawEditorLocked.value) QueueStatus.WAITING_EDITOR else QueueStatus.PENDING,
            appliedSummary = "",
            rawDecisionJson = "",
            previousMarkdownSnapshot = null
        ))
    }

    private suspend fun saveTaskDecision(
        item: QueueItemEntity,
        plan: TaskDecision,
        board: MarkdownBoard,
        markdown: String,
        settings: VabSettings,
        now: LocalDateTime,
        reasoning: String,
        rawJson: String
    ) {
        if (isItemCancelled(item.id)) {
            markItemCancelled(item)
            return
        }
        val rawInput = if (item.inputType == QueueInputType.MANUAL) "" else item.contentText
        val outcome = TaskInferenceInput.applyDecision(
            board, plan, settings.sections, rawInput, now.toLocalDate(), now.toLocalTime()
        )
        if (!boardRepository.saveBoardIfCurrent(board, markdown, outcome.updatedBoard)) {
            retryTaskLookup(item)
            return
        }
        val (addedMemory, updatedMemories) = BoardPatchEngine.mergeDurableMemory(
            settings.buddyMemories, plan.payload.memory_update, item.contentText
        )
        if (addedMemory != null) {
            settingsRepository.updateBuddyMemories(updatedMemories)
            _latestMemoryNotice.value = addedMemory
        }
        queueDao.update(item.copy(
            status = QueueStatus.APPLIED,
            validationStatus = "VALIDO",
            reasoningText = reasoning,
            invalidReason = "",
            rawDecisionJson = rawJson,
            appliedSummary = outcome.appliedDescriptions.joinToString(" • ").ifBlank { "Nenhuma alteração necessária" },
            previousMarkdownSnapshot = markdown.takeIf { outcome.updatedBoard != board },
            errorMessage = null
        ))
        _lastCelebrationTimestamp.value = System.currentTimeMillis()
    }

    private suspend fun requestTaskChoice(item: QueueItemEntity, plan: TaskDecision, markdown: String, reasoning: String) {
        val message = "Abra o VAB para escolher qual tarefa usar."
        queueDao.update(item.copy(
            status = QueueStatus.WAITING_TASK_CHOICE,
            rawDecisionJson = json.encodeToString(plan),
            previousMarkdownSnapshot = markdown,
            appliedSummary = message,
            reasoningText = reasoning,
            errorMessage = null
        ))
        _invalidEvents.tryEmit(InvalidInputNotice(
            item.id, item.contentText, message, reasoning, needsTaskChoice = true
        ))
    }

    fun triggerProcessing() {
        scope.launch {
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

    internal suspend fun suggestClassroomTodos(notes: String): List<String> = workerMutex.withLock {
        try {
            val result = modelManager.decideWithSlmAndScheduleUnload(
                systemPrompt = ClassroomTodoPrompt.SYSTEM,
                userPrompt = ClassroomTodoPrompt.userPrompt(notes),
                gbnfGrammar = ClassroomTodoPrompt.grammar,
                customSlmPath = settingsRepository.getSnapshot().customSlmModelPath
            )
            ClassroomTodoPrompt.parse(result.getOrThrow())
        } finally {
            withContext(NonCancellable) { modelManager.forceReleaseAllRam() }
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

                val now = captureTime(item)
                val history = queueDao.recentTaskMemory(TaskMemory.HISTORY_LIMIT).asReversed()
                if (item.inputType == QueueInputType.MANUAL) {
                    val rawOperation = checkNotNull(item.manualOperationJson)
                    val operation = json.decodeFromString<TicketOperation>(rawOperation)
                    val plan = TaskInferenceInput.manualCreate(operation, currentBoard, history)
                    if (isItemCancelled(item.id)) {
                        markItemCancelled(item)
                    } else if (plan.reviews.isNotEmpty()) {
                        requestTaskChoice(item, plan, previousMdSnapshot, "")
                    } else {
                        saveTaskDecision(item, plan, currentBoard, previousMdSnapshot, latestSettings, now, "", rawOperation)
                    }
                    madeProgress = true
                    continue
                }
                val inference = TaskInferenceInput.prepare(
                    input = item.contentText,
                    board = currentBoard,
                    sections = latestSettings.sections,
                    personal = latestSettings.personalContext,
                    memories = latestSettings.buddyMemories,
                    history = history,
                    today = now.toLocalDate(),
                    now = now.toLocalTime()
                )

                _liveThinking.value = item.id to ""
                currentProcessingItemId = item.id
                var hasStreamedPhase1Think = false
                val slmResult = try {
                    modelManager.decideWithSlmAndScheduleUnload(
                        systemPrompt = inference.system,
                        userPrompt = inference.user,
                        gbnfGrammar = inference.grammar,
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
                                val plan = TaskInferenceInput.resolveDecision(
                                    item.contentText, currentBoard, latestSettings.sections, now.toLocalDate(),
                                    rawPayload, history
                                )
                                val payload = plan.payload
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
                                } else if (plan.reviews.isNotEmpty()) {
                                    requestTaskChoice(item, plan, previousMdSnapshot, effectiveReasoning)
                                    madeProgress = true
                                } else {
                                    saveTaskDecision(
                                        item, plan, currentBoard, previousMdSnapshot, latestSettings, now,
                                        effectiveReasoning, rawJson
                                    )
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
