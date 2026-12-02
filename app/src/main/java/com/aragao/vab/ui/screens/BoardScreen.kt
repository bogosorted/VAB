package com.aragao.vab.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aragao.vab.R
import com.aragao.vab.core.ai.ModelDownloadState
import com.aragao.vab.core.ai.ModelDownloadStatus
import com.aragao.vab.core.ai.PendingVoiceDraft
import com.aragao.vab.core.buddy.BuddyVisualState
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.classroom.ClassroomAssignment
import com.aragao.vab.core.classroom.ClassroomDeadlineGroup
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.core.classroom.ClassroomWork
import com.aragao.vab.core.classroom.classroomTabOrdered
import com.aragao.vab.core.markdown.BoardRepository
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.Priority
import com.aragao.vab.core.markdown.ReminderScheduleEvaluator
import com.aragao.vab.core.markdown.Ticket
import com.aragao.vab.core.markdown.TicketScheduleHelper
import com.aragao.vab.data.queue.InvalidInputNotice
import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.data.queue.QueueStatus
import com.aragao.vab.ui.components.MonoBuddyView
import com.aragao.vab.ui.theme.VabFonts
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private const val CLASSROOM_TAB_KEY = "__vab_classroom_tab__"
private const val BOARD_UI_PREFS_NAME = "vab_board_ui_prefs"
private const val KEY_DISMISSED_DECISION_ID = "last_dismissed_decision_id"
private const val KEY_HIDDEN_TABS = "hidden_tab_names"
private const val DECISION_BANNER_MAX_AGE_MS = 3 * 60_000L

@Composable
fun BoardScreen(
    buddyVisualState: BuddyVisualState,
    facePattern: FacePattern,
    audioAmplitude: Float,
    isRecordingVoice: Boolean,
    liveSpeechPreview: String,
    pendingVoiceDraft: PendingVoiceDraft? = null,
    onConfirmVoiceDraftNow: () -> Unit = {},
    onCancelVoiceDraft: () -> Unit = {},
    onEditVoiceDraft: () -> String? = { null },
    isTypingInApp: Boolean,
    activeQueueCount: Int,
    liveThinking: Pair<Long, String>?,
    activeStageLabel: String? = null,
    board: MarkdownBoard,
    rawMarkdown: String,
    queueItems: List<QueueItemEntity>,
    latestInvalidNotice: InvalidInputNotice?,
    latestMemoryNotice: String?,
    latestPastScheduleTicket: Ticket? = null,
    requestedEditScheduleTicketId: String? = null,
    onConsumeRequestedEditSchedule: () -> Unit = {},
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onDismissInvalidNotice: () -> Unit,
    onDismissMemoryNotice: () -> Unit,
    onDismissPastScheduleNotice: () -> Unit = {},
    onOpenTopDrawer: (openQueueTabFirst: Boolean) -> Unit,
    classroomFeed: ClassroomFeed? = null,
    classroomWorkMap: Map<String, ClassroomWork> = emptyMap(),
    isClassroomSyncing: Boolean = false,
    onOpenClassroom: () -> Unit,
    onOpenClassroomAssignment: (String) -> Unit = {},
    onRefreshClassroom: () -> Unit = {},
    onAddClassroomTodo: (String, String) -> Unit = { _, _ -> },
    onToggleClassroomTodo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onRemoveClassroomTodo: (String, String) -> Unit = { _, _ -> },
    onSetClassroomPriority: (String, String) -> Unit = { _, _ -> },
    onToggleClassroomDone: (String) -> Unit = {},
    onToggleTicket: (String) -> Unit,
    onDeleteTicket: (String) -> Unit,
    onClearCompletedInSection: (String) -> Unit = {},
    onUpdateTicketInline: (String, String, String, Priority?) -> Unit,
    onUpdateTicketSchedule: (String, String?, String?, Int) -> Unit,
    onAddTicketSubTodo: (String, String) -> Unit = { _, _ -> },
    onToggleTicketSubTodo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onRemoveTicketSubTodo: (String, String) -> Unit = { _, _ -> },
    onCreateManualNote: (String, String, String) -> Unit,
    onAddSectionTab: (String, String) -> Unit,
    onRemoveSectionTab: (String) -> Unit,
    onSetRawEditorLocked: (Boolean) -> Unit,
    onSaveRawMarkdown: (String) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onEnqueueQuickText: (String, String) -> Unit,
    onStartVoiceRecord: () -> Boolean,
    onSetVoiceHoldMode: (Boolean) -> Unit = {},
    onFinishVoiceRecord: () -> Unit,
    onCancelVoiceRecord: () -> Unit,
    downloadState: ModelDownloadState = ModelDownloadState(),
    hasLocalModel: Boolean = true,
    hasCloudApiKey: Boolean = false,
    onStartModelDownload: () -> Unit = {},
    onCancelModelDownload: () -> Unit = {}
) {
    val colors = VabTheme.colors
    val boardContext = LocalContext.current
    val boardUiPrefs = remember(boardContext) {
        boardContext.getSharedPreferences(BOARD_UI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var isRawMode by remember { mutableStateOf(false) }
    var draftMarkdown by remember { mutableStateOf(rawMarkdown) }
    var quickInput by rememberSaveable { mutableStateOf("") }
    var showDecisionBanner by remember { mutableStateOf(false) }
    var lastDismissedDecisionId by remember {
        mutableLongStateOf(boardUiPrefs.getLong(KEY_DISMISSED_DECISION_ID, -1L))
    }
    val dismissDecisionBanner: (Long) -> Unit = remember(boardUiPrefs) {
        { id ->
            val next = maxOf(lastDismissedDecisionId, id)
            lastDismissedDecisionId = next
            boardUiPrefs.edit().putLong(KEY_DISMISSED_DECISION_ID, next).apply()
            showDecisionBanner = false
        }
    }
    var selectedSectionName by rememberSaveable { mutableStateOf(BoardRepository.ALL_TASKS_SECTION_KEY) }
    var hiddenTabNames by remember(boardUiPrefs) {
        mutableStateOf(
            boardUiPrefs.getStringSet(KEY_HIDDEN_TABS, emptySet()).orEmpty()
                .map { it.lowercase() }
                .toSet()
        )
    }
    var showTabFilterMenu by remember { mutableStateOf(false) }
    var expandedCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAddTabDialog by remember { mutableStateOf(false) }
    var newTabName by remember { mutableStateOf("") }
    var newTabHint by remember { mutableStateOf("") }
    var editingScheduleTicket by remember { mutableStateOf<Ticket?>(null) }
    var addingSubTodoTicket by remember { mutableStateOf<Ticket?>(null) }

    val persistHiddenTabs: (Set<String>) -> Unit = remember(boardUiPrefs) {
        { next ->
            hiddenTabNames = next
            boardUiPrefs.edit().putStringSet(KEY_HIDDEN_TABS, next).apply()
        }
    }

    var isHandsFreeRecording by remember { mutableStateOf(false) }
    var cancelledFeedbackNotice by remember { mutableStateOf(false) }

    val haptic = LocalHapticFeedback.current
    val todayIso = remember { LocalDate.now().toString() }

    val sections = board.sections
    val visibleSections = remember(sections, hiddenTabNames) {
        sections.filterNot { it.name.lowercase() in hiddenTabNames }
    }
    val hasActiveTabFilter = remember(sections, hiddenTabNames) {
        sections.any { it.name.lowercase() in hiddenTabNames }
    }
    LaunchedEffect(visibleSections) {
        val validVirtual = selectedSectionName == BoardRepository.ALL_TASKS_SECTION_KEY
        if (!validVirtual && visibleSections.none { it.name.equals(selectedSectionName, ignoreCase = true) }) {
            selectedSectionName = BoardRepository.ALL_TASKS_SECTION_KEY
        }
    }

    val isAllTabSelected = selectedSectionName == BoardRepository.ALL_TASKS_SECTION_KEY
    val allOpenCount = remember(sections) {
        sections.sumOf { sec -> sec.tickets.count { !it.completed } }
    }
    LaunchedEffect(selectedSectionName) {
        expandedCardId = null
    }

    LaunchedEffect(requestedEditScheduleTicketId, board) {
        val targetId = requestedEditScheduleTicketId ?: return@LaunchedEffect
        val match = board.sections.firstNotNullOfOrNull { sec ->
            sec.tickets.firstOrNull { it.id == targetId }?.let { sec.name to it }
        }
        if (match != null) {
            isRawMode = false
            selectedSectionName = match.first
            editingScheduleTicket = match.second
            onDismissPastScheduleNotice()
        }
        onConsumeRequestedEditSchedule()
    }

    LaunchedEffect(isRecordingVoice) {
        if (!isRecordingVoice) {
            isHandsFreeRecording = false
        }
    }

    LaunchedEffect(cancelledFeedbackNotice) {
        if (cancelledFeedbackNotice) {
            delay(1800L)
            cancelledFeedbackNotice = false
        }
    }

    val activeSection = sections.firstOrNull { it.name.equals(selectedSectionName, ignoreCase = true) }
        ?: sections.firstOrNull()
    val defaultCaptureSection = if (isAllTabSelected) {
        BoardRepository.UNCLASSIFIED_SECTION_NAME
    } else {
        activeSection?.name ?: BoardRepository.UNCLASSIFIED_SECTION_NAME
    }

    val latestDecidedItem = remember(queueItems) {
        queueItems.firstOrNull {
            it.status in listOf(QueueStatus.APPLIED, QueueStatus.INVALID) &&
                (it.reasoningText.isNotBlank() || it.appliedSummary.isNotBlank())
        }
    }
    val visibleDecidedItem = remember(latestDecidedItem, lastDismissedDecisionId) {
        latestDecidedItem?.takeIf { item ->
            item.id > lastDismissedDecisionId &&
                (System.currentTimeMillis() - item.createdAtEpochMs) <= DECISION_BANNER_MAX_AGE_MS
        }
    }
    LaunchedEffect(visibleDecidedItem?.id) {
        showDecisionBanner = false
    }
    LaunchedEffect(visibleDecidedItem?.id, showDecisionBanner) {
        val currentId = visibleDecidedItem?.id ?: return@LaunchedEffect
        if (!showDecisionBanner) {
            delay(6_000L)
            dismissDecisionBanner(currentId)
        }
    }

    LaunchedEffect(rawMarkdown, isRawMode) {
        if (!isRawMode) {
            draftMarkdown = rawMarkdown
        }
    }

    LaunchedEffect(quickInput, isRawMode, showAddTabDialog) {
        onTypingChanged(isRawMode || showAddTabDialog || quickInput.isNotBlank())
    }

    DisposableEffect(isRawMode) {
        onSetRawEditorLocked(isRawMode)
        onDispose {
            onTypingChanged(false)
            if (isRawMode) {
                onSetRawEditorLocked(false)
            }
        }
    }

    if (editingScheduleTicket != null) {
        val target = editingScheduleTicket!!
        val dialogContext = LocalContext.current
        var deadlineDraft by remember(target.id, target.deadline) { mutableStateOf(target.deadline.orEmpty()) }
        var timeDraft by remember(target.id, target.time) { mutableStateOf(target.time.orEmpty()) }
        var reminderDraft by remember(target.id, target.reminderHours) { mutableStateOf(target.reminderHours) }
        val normalizedTimePreview = TicketScheduleHelper.normalizeTypedTime(timeDraft)
        val hasInvalidTime = timeDraft.isNotBlank() && normalizedTimePreview == null

        AlertDialog(
            onDismissRequest = { editingScheduleTicket = null },
            containerColor = colors.cardSurface,
            title = {
                Text(
                    text = "Prazo e Lembrete",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = target.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp),
                        color = colors.inkPrimary
                    )
                    OutlinedTextField(
                        value = deadlineDraft,
                        onValueChange = { deadlineDraft = it },
                        label = { Text("Data (YYYY-MM-DD ou vazio)") },
                        placeholder = { Text("Ex: $todayIso") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                val base = runCatching { LocalDate.parse(deadlineDraft.trim()) }.getOrElse { LocalDate.now() }
                                DatePickerDialog(
                                    dialogContext,
                                    { _, y, m, d ->
                                        deadlineDraft = LocalDate.of(y, m + 1, d).toString()
                                        if (reminderDraft == 0) reminderDraft = 30
                                    },
                                    base.year,
                                    base.monthValue - 1,
                                    base.dayOfMonth
                                ).show()
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.deepCyan),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("Calendário", style = MaterialTheme.typography.labelSmall, color = colors.deepCyanText) }
                        OutlinedButton(
                            onClick = {
                                deadlineDraft = todayIso
                                if (reminderDraft == 0) reminderDraft = 30
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("Hoje", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                        OutlinedButton(
                            onClick = {
                                deadlineDraft = LocalDate.now().plusDays(1).toString()
                                if (reminderDraft == 0) reminderDraft = 30
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("Amanhã", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                        OutlinedButton(
                            onClick = {
                                deadlineDraft = ""
                                timeDraft = ""
                                reminderDraft = 0
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("Limpar", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = timeDraft,
                            onValueChange = {
                                timeDraft = it
                                if (it.isNotBlank() && reminderDraft == 0) reminderDraft = 30
                            },
                            label = { Text("Horário (ex: 15:30)") },
                            placeholder = { Text("08:00") },
                            isError = hasInvalidTime,
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val parsed = TicketScheduleHelper.normalizeTypedTime(timeDraft)
                                    ?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }
                                    ?: java.time.LocalTime.now()
                                TimePickerDialog(
                                    dialogContext,
                                    { _, hour, minute ->
                                        timeDraft = "%02d:%02d".format(hour, minute)
                                        if (reminderDraft == 0) reminderDraft = 30
                                    },
                                    parsed.hour,
                                    parsed.minute,
                                    true
                                ).show()
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.clayOrangeBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp)
                        ) {
                            Text("Relógio", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
                        }
                    }

                    Text(
                        text = "Notificação antecipada:",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary
                    )
                    val options = listOf(
                        0 to "Só no horário X",
                        15 to "15m antes + na hora",
                        30 to "30m antes + na hora",
                        60 to "1h antes + na hora",
                        1440 to "1d antes + na hora"
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { (minutesBefore, label) ->
                                    val selected = reminderDraft == minutesBefore
                                    Surface(
                                        color = if (selected) colors.deepCyanSoft else colors.mutedSurface,
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.deepCyan else colors.ruleBorder
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { reminderDraft = minutesBefore }
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) colors.deepCyanText else colors.inkPrimary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !hasInvalidTime,
                    onClick = {
                        val cleanDate = deadlineDraft.trim().takeIf { it.isNotEmpty() }
                        val cleanTime = TicketScheduleHelper.normalizeTypedTime(timeDraft)
                        val finalReminder = if (cleanDate == null && cleanTime == null && reminderDraft == 0) 0 else reminderDraft
                        onUpdateTicketSchedule(target.id, cleanDate, cleanTime, finalReminder)
                        editingScheduleTicket = null
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Salvar")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingScheduleTicket = null }) {
                    Text("Cancelar", color = colors.inkMuted)
                }
            }
        )
    }

    if (showAddTabDialog) {
        AlertDialog(
            onDismissRequest = { showAddTabDialog = false },
            containerColor = colors.cardSurface,
            title = {
                Text(
                    text = "Nova aba do fichário",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newTabName,
                        onValueChange = { newTabName = it },
                        label = { Text("Nome da aba (ex: Faculdade, Trabalho)") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newTabHint,
                        onValueChange = { newTabHint = it },
                        label = { Text("Dica pro VAB (o que vai aqui?)") },
                        placeholder = { Text("Ex: Provas, aulas e trabalhos") },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = newTabName.trim()
                        if (clean.isNotEmpty()) {
                            onAddSectionTab(clean, newTabHint.trim())
                            selectedSectionName = clean
                            newTabName = ""
                            newTabHint = ""
                            showAddTabDialog = false
                        }
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Criar aba")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTabDialog = false }) {
                    Text("Cancelar", color = colors.inkMuted)
                }
            }
        )
    }

    addingSubTodoTicket?.let { parentTicket ->
        var subDraft by remember(parentTicket.id) { mutableStateOf("") }
        val subFocusRequester = remember(parentTicket.id) { FocusRequester() }
        val subKeyboard = LocalSoftwareKeyboardController.current

        LaunchedEffect(parentTicket.id) {
            delay(80L)
            runCatching { subFocusRequester.requestFocus() }
            subKeyboard?.show()
        }

        fun submitSubTodo(keepOpen: Boolean) {
            val clean = subDraft.replace("\n", " ").trim()
            if (clean.isEmpty()) return
            onAddTicketSubTodo(parentTicket.id, clean)
            subDraft = ""
            if (!keepOpen) {
                addingSubTodoTicket = null
            }
        }

        AlertDialog(
            onDismissRequest = { addingSubTodoTicket = null },
            containerColor = colors.cardSurface,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Nova sub-tarefa",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = parentTicket.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            text = {
                OutlinedTextField(
                    value = subDraft,
                    onValueChange = { next ->
                        if (next.contains('\n')) {
                            subDraft = next.replace("\n", "")
                            submitSubTodo(keepOpen = false)
                        } else {
                            subDraft = next.take(160)
                        }
                    },
                    label = { Text("O que precisa fazer?") },
                    placeholder = { Text("Ex: Revisar capítulo 2") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitSubTodo(keepOpen = false) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(subFocusRequester)
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { submitSubTodo(keepOpen = true) },
                        enabled = subDraft.isNotBlank(),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.clayOrangeBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("+ Outra", style = MaterialTheme.typography.labelMedium, color = colors.clayOrangeText)
                    }
                    Button(
                        onClick = { submitSubTodo(keepOpen = false) },
                        enabled = subDraft.isNotBlank(),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Adicionar")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { addingSubTodoTicket = null }) {
                    Text("Fechar", color = colors.inkMuted)
                }
            }
        )
    }

    val rootFocusManager = LocalFocusManager.current
    val rootKeyboard = LocalSoftwareKeyboardController.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .imePadding()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        rootFocusManager.clearFocus()
                        rootKeyboard?.hide()
                    }
                )
            }
    ) {
        // HEADER VAB-BRAND-UX: Botão Gaveta Superior (VAB + Notas) | Abas | Ver .md
        Surface(
            color = colors.cardSurface,
            tonalElevation = 0.dp
        ) {
            Column {
                // Header minimalista: Título "Notas" separado à esquerda | Classroom e Ajustes à direita
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Notas",
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (activeQueueCount > 0) {
                                Surface(
                                    color = colors.clayOrangeSoft,
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, colors.clayOrangeBorder),
                                    modifier = Modifier.clickable { onOpenTopDrawer(true) }
                                ) {
                                    Text(
                                        text = "$activeQueueCount na fila",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = colors.clayOrangeText,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (isRecordingVoice || liveThinking != null || activeQueueCount > 0) {
                            val sub = when {
                                isRecordingVoice -> "Ouvindo fala..."
                                liveThinking != null -> "Pensando ao vivo..."
                                else -> "Processando na fila..."
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.deepCyanText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Botão do Google Classroom (independente da aba ativa)
                        Surface(
                            color = colors.mutedSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .clickable(enabled = !isRecordingVoice) {
                                    onOpenClassroom()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_classroom_board),
                                    contentDescription = "Google Classroom",
                                    modifier = Modifier.size(22.dp)
                                )
                                if (classroomFeed != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(6.dp)
                                            .background(Color(0xFF34A853), CircleShape)
                                    )
                                }
                            }
                        }

                        // Botão separado de Configurações & Bastidores
                        Surface(
                            color = colors.mutedSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .clickable { onOpenTopDrawer(activeQueueCount > 0) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_settings_drawer),
                                    contentDescription = "Ajustes e Fila",
                                    colorFilter = ColorFilter.tint(colors.inkPrimary),
                                    modifier = Modifier.size(19.dp)
                                )
                                if (activeQueueCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(6.dp)
                                            .background(colors.clayOrange, CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }

                // Abas sempre confortáveis com scroll horizontal suave, filtro de abas visíveis e "+" fixos
                if (!isRawMode) {
                    val tabScrollState = rememberScrollState()
                    var tabsViewportWidthPx by remember { mutableIntStateOf(0) }
                    val hasTabOverflow = tabScrollState.maxValue > 0

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 10.dp,
                                    end = 10.dp,
                                    bottom = if (hasTabOverflow) 4.dp else 8.dp
                                ),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .onSizeChanged { tabsViewportWidthPx = it.width }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(tabScrollState),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    // Aba 0: TODOS (sempre visível)
                                    BoardTabChip(
                                        label = "TODOS",
                                        count = allOpenCount,
                                        isSelected = isAllTabSelected,
                                        scrollable = true,
                                        fontSize = 11.sp,
                                        letterSpacing = 0.4.sp,
                                        horizontalPad = 10.dp,
                                        showCloseEmpty = false,
                                        onSelect = {
                                            rootFocusManager.clearFocus()
                                            rootKeyboard?.hide()
                                            selectedSectionName = BoardRepository.ALL_TASKS_SECTION_KEY
                                        },
                                        onCloseEmpty = {}
                                    )

                                    visibleSections.forEach { sec ->
                                        val isSelected = !isAllTabSelected &&
                                            activeSection?.name.equals(sec.name, ignoreCase = true)
                                        val openCount = sec.tickets.count { !it.completed }
                                        BoardTabChip(
                                            label = sec.name.uppercase(),
                                            count = openCount,
                                            isSelected = isSelected,
                                            scrollable = true,
                                            fontSize = 11.sp,
                                            letterSpacing = 0.4.sp,
                                            horizontalPad = 10.dp,
                                            showCloseEmpty = isSelected && sections.size > 1 && sec.tickets.isEmpty(),
                                            onSelect = {
                                                rootFocusManager.clearFocus()
                                                rootKeyboard?.hide()
                                                selectedSectionName = sec.name
                                            },
                                            onCloseEmpty = { onRemoveSectionTab(sec.name) }
                                        )
                                    }
                                }

                                // Fade lateral discreto indicando mais abas à esquerda/direita
                                if (hasTabOverflow && tabScrollState.canScrollBackward) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .width(18.dp)
                                            .height(34.dp)
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(colors.cardSurface, Color.Transparent)
                                                )
                                            )
                                    )
                                }
                                if (hasTabOverflow && tabScrollState.canScrollForward) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .width(18.dp)
                                            .height(34.dp)
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(Color.Transparent, colors.cardSurface)
                                                )
                                            )
                                    )
                                }
                            }

                            // Botão de Filtro de Abas Visíveis
                            Box {
                                Surface(
                                    color = if (hasActiveTabFilter) colors.clayOrangeSoft else colors.mutedSurface,
                                    shape = RoundedCornerShape(
                                        topStart = 4.dp,
                                        topEnd = 4.dp,
                                        bottomStart = 0.dp,
                                        bottomEnd = 0.dp
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (hasActiveTabFilter) colors.clayOrange else colors.ruleBorder
                                    ),
                                    modifier = Modifier
                                        .size(width = 34.dp, height = 34.dp)
                                        .clickable { showTabFilterMenu = true }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.FilterList,
                                            contentDescription = "Filtrar abas visíveis",
                                            tint = if (hasActiveTabFilter) colors.clayOrangeText else colors.inkMuted,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        if (hasActiveTabFilter) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .size(5.dp)
                                                    .background(colors.clayOrange, CircleShape)
                                            )
                                        }
                                    }
                                }

                                DropdownMenu(
                                    expanded = showTabFilterMenu,
                                    onDismissRequest = { showTabFilterMenu = false },
                                    modifier = Modifier.background(colors.cardSurface)
                                ) {
                                    Text(
                                        text = "Abas visíveis",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkMuted,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                    sections.forEach { sec ->
                                        val key = sec.name.lowercase()
                                        val isVisible = key !in hiddenTabNames
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = sec.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = if (isVisible) colors.inkPrimary else colors.inkMuted
                                                )
                                            },
                                            trailingIcon = {
                                                if (isVisible) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Visível",
                                                        tint = colors.clayOrangeText,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            },
                                            onClick = {
                                                val next = if (isVisible) hiddenTabNames + key else hiddenTabNames - key
                                                persistHiddenTabs(next)
                                            }
                                        )
                                    }
                                    if (hasActiveTabFilter) {
                                        HorizontalDivider(thickness = 1.dp, color = colors.ruleBorder)
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "Mostrar todas as abas",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.clayOrangeText
                                                )
                                            },
                                            onClick = {
                                                persistHiddenTabs(emptySet())
                                                showTabFilterMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = colors.mutedSurface,
                                shape = RoundedCornerShape(
                                    topStart = 4.dp,
                                    topEnd = 4.dp,
                                    bottomStart = 0.dp,
                                    bottomEnd = 0.dp
                                ),
                                border = BorderStroke(1.dp, colors.clayOrangeBorder),
                                modifier = Modifier
                                    .size(width = 34.dp, height = 34.dp)
                                    .clickable { showAddTabDialog = true }
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_note_quick_add),
                                        contentDescription = "Nova aba",
                                        colorFilter = ColorFilter.tint(colors.clayOrange),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        // Barra indicadora proporcional do quanto há para rolar nas abas
                        if (hasTabOverflow) {
                            val maxScroll = tabScrollState.maxValue.toFloat().coerceAtLeast(1f)
                            val viewport = tabsViewportWidthPx.toFloat().coerceAtLeast(1f)
                            val thumbFraction = (viewport / (viewport + maxScroll)).coerceIn(0.18f, 0.90f)
                            val progressFraction = (tabScrollState.value.toFloat() / maxScroll).coerceIn(0f, 1f)
                            val trackColor = colors.ruleBorder.copy(alpha = 0.50f)
                            val thumbColor = colors.clayOrange.copy(alpha = 0.85f)

                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 86.dp, bottom = 6.dp)
                                    .height(3.dp)
                            ) {
                                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                                drawRoundRect(
                                    color = trackColor,
                                    size = size,
                                    cornerRadius = radius
                                )
                                val thumbWidth = size.width * thumbFraction
                                val thumbLeft = (size.width - thumbWidth) * progressFraction
                                drawRoundRect(
                                    color = thumbColor,
                                    topLeft = Offset(thumbLeft, 0f),
                                    size = Size(thumbWidth, size.height),
                                    cornerRadius = radius
                                )
                            }
                        }
                    }
                }

                // Terminal Escuro para Live Thinking ou última decisão recolhível
                if (!isRawMode) {
                    if (liveThinking != null) {
                        Surface(
                            color = colors.terminalBg,
                            border = BorderStroke(1.dp, colors.terminalBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenTopDrawer(true) }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                                var boardTermTick by remember { mutableStateOf(0) }
                                LaunchedEffect(liveThinking) {
                                    while (isActive) {
                                        delay(420L)
                                        boardTermTick = (boardTermTick + 1) % 8
                                    }
                                }
                                val asciiBar = buildString {
                                    append('[')
                                    for (s in 0 until 8) {
                                        val d = (s - boardTermTick + 8) % 8
                                        append(if (d < 2) '▓' else '░')
                                    }
                                    append(']')
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (!activeStageLabel.isNullOrBlank()) {
                                            "$asciiBar ${activeStageLabel.uppercase()}"
                                        } else {
                                            "$asciiBar THINKING AO VIVO"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.clayOrange
                                    )
                                    Text(
                                        text = "Abrir fila ->",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF8BE0EC)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = liveThinking.second.ifBlank { "Interpretando pedido..." } + " _",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.terminalText,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else if (visibleDecidedItem != null) {
                        val cleanSummary = remember(visibleDecidedItem.id, visibleDecidedItem.appliedSummary, visibleDecidedItem.invalidReason) {
                            if (visibleDecidedItem.status == QueueStatus.INVALID) {
                                "Pulado: ${visibleDecidedItem.invalidReason}"
                            } else {
                                visibleDecidedItem.appliedSummary
                                    .replace(Regex("""\s*\(t_[a-zA-Z0-9_-]+\)"""), "")
                                    .trim()
                            }
                        }
                        Surface(
                            color = colors.terminalBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showDecisionBanner = !showDecisionBanner }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_queue_pipeline),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(colors.clayOrange),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = cleanSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.terminalText,
                                        maxLines = if (showDecisionBanner) 4 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (showDecisionBanner) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = colors.terminalText.copy(alpha = 0.78f),
                                        modifier = Modifier.size(17.dp)
                                    )
                                    IconButton(
                                        onClick = {
                                            dismissDecisionBanner(visibleDecidedItem.id)
                                        },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Fechar aviso",
                                            tint = colors.terminalText.copy(alpha = 0.78f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                if (showDecisionBanner) {
                                    Column(modifier = Modifier.padding(top = 6.dp)) {
                                        if (visibleDecidedItem.reasoningText.isNotBlank()) {
                                            Text(
                                                text = "> ${visibleDecidedItem.reasoningText}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.terminalText.copy(alpha = 0.85f)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    dismissDecisionBanner(visibleDecidedItem.id)
                                                    onOpenTopDrawer(true)
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    "Ver nos Bastidores",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF8BE0EC)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.ruleBorder)
            }
        }

        if (latestPastScheduleTicket != null && !isRawMode) {
            val pastTicket = latestPastScheduleTicket
            val whenText = listOfNotNull(pastTicket.deadline, pastTicket.time).joinToString(" às ")
            Surface(
                color = colors.clayOrangeSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrange),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = colors.clayOrange,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Horário já passou — é isso mesmo?",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.clayOrangeText,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "\"${pastTicket.title}\" ficou para $whenText.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkPrimary,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onDismissPastScheduleNotice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text("Sim, manter", style = MaterialTheme.typography.labelSmall, color = colors.inkMuted)
                        }
                        TextButton(
                            onClick = {
                                val currentTicket = board.sections.flatMap { it.tickets }
                                    .firstOrNull { it.id == pastTicket.id } ?: pastTicket
                                editingScheduleTicket = currentTicket
                                onDismissPastScheduleNotice()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text("Editar horário", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
                        }
                    }
                }
            }
        }

        if (!isRawMode && downloadState.isDownloading) {
            Surface(
                color = colors.deepCyanSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.deepCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Baixando IA offline (Qwen3 1.7B) • ${downloadState.progressPercent}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.deepCyanText
                            )
                            val speedPart = downloadState.formattedSpeed().takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            Text(
                                text = "${downloadState.formattedProgress()}$speedPart • pode usar normalmente",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                        }
                        TextButton(
                            onClick = onCancelModelDownload,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("Pausar", style = MaterialTheme.typography.labelSmall, color = colors.alertCrimson)
                        }
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp),
                        color = colors.clayOrange,
                        trackColor = colors.ruleBorder.copy(alpha = 0.45f)
                    )
                }
            }
        } else if (!isRawMode && !hasLocalModel && !hasCloudApiKey) {
            Surface(
                color = colors.cardSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrangeBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (downloadState.status == ModelDownloadStatus.ERROR) {
                                "Download da IA pausado"
                            } else {
                                "IA offline pendente (Qwen3 1.7B)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = downloadState.errorMessage
                                ?: "Suas notas P? já ficam salvas; baixe em segundo plano para a IA organizar.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onStartModelDownload,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (downloadState.status == ModelDownloadStatus.ERROR || downloadState.status == ModelDownloadStatus.CANCELLED) "Continuar" else "Baixar",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        if (latestMemoryNotice != null && !isRawMode) {
            Surface(
                color = colors.deepCyanSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.deepCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Memória salva: \"$latestMemoryNotice\"",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.deepCyanText,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissMemoryNotice, modifier = Modifier.size(22.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar",
                            tint = colors.deepCyanText,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        if (latestInvalidNotice != null && !isRawMode) {
            Surface(
                color = colors.alertCrimsonSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.alertCrimson.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = colors.alertCrimson,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Nenhuma tarefa detectada",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.alertCrimson
                        )
                        Text(
                            text = "\"${latestInvalidNotice.inputText}\" — ${latestInvalidNotice.reason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismissInvalidNotice, modifier = Modifier.size(24.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar aviso",
                            tint = colors.alertCrimson,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (isRawMode) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                if (activeQueueCount > 0) {
                    Surface(
                        color = colors.clayOrangeSoft,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.clayOrangeBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = "Fila aguardando você salvar ou sair do editor .md ($activeQueueCount item(ns)).",
                            color = colors.clayOrangeText,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = draftMarkdown,
                    onValueChange = { draftMarkdown = it },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    textStyle = TextStyle(
                        fontFamily = VabFonts.IbmPlexMono,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = colors.inkPrimary
                    ),
                    shape = RoundedCornerShape(8.dp),
                    label = { Text("vab_board.md") }
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = {
                            draftMarkdown = rawMarkdown
                            onSetRawEditorLocked(false)
                            isRawMode = false
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.ruleBorder)
                    ) {
                        Text("Cancelar", color = colors.inkPrimary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onSaveRawMarkdown(draftMarkdown)
                            isRawMode = false
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Salvar .md")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isAllTabSelected || activeSection != null) {
                    val taggedTickets: List<Pair<String, Ticket>> = if (isAllTabSelected) {
                        sections.flatMap { sec -> sec.tickets.map { t -> sec.name to t } }
                    } else {
                        activeSection!!.tickets.map { t -> activeSection.name to t }
                    }
                    val freeformToShow = if (isAllTabSelected) emptyList() else activeSection!!.freeformLines

                    items(freeformToShow) { freeLine ->
                        Text(
                            text = freeLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    if (taggedTickets.isEmpty() && freeformToShow.isEmpty()) {
                        item {
                            Surface(
                                color = colors.cardSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.ruleBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = if (isAllTabSelected) {
                                            "Nenhuma tarefa ainda"
                                        } else {
                                            "Aba \"${activeSection!!.name}\" vazia"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.inkPrimary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = if (isAllTabSelected) {
                                            "Fale ou digite abaixo — a IA separa automaticamente nas suas abas."
                                        } else {
                                            "Use Falar com o VAB ou + abaixo para anotar aqui."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkMuted
                                    )
                                }
                            }
                        }
                    } else {
                        val sortedEntries = TicketScheduleHelper.sortTaggedByDate(taggedTickets, todayIso)
                        val openEntries = sortedEntries.filterNot { it.second.completed }
                        val completedEntries = sortedEntries.filter { it.second.completed }
                        items(openEntries, key = { "${it.first}_${it.second.id}" }) { (secName, ticket) ->
                            val originItem = remember(queueItems, ticket.id, ticket.title) {
                                queueItems.firstOrNull { item ->
                                    item.status == QueueStatus.APPLIED && (
                                        item.appliedSummary.contains("(${ticket.id})") ||
                                            item.appliedSummary.contains("\"${ticket.title}\"", ignoreCase = true) ||
                                            (ticket.title.length >= 4 && item.rawDecisionJson.contains(ticket.title, ignoreCase = true))
                                        )
                                }
                            }
                            TicketItemCard(
                                ticket = ticket,
                                todayIso = todayIso,
                                originItem = originItem,
                                sectionTag = if (isAllTabSelected) secName else null,
                                isExpanded = expandedCardId == ticket.id,
                                onToggleExpand = { expandedCardId = if (expandedCardId == ticket.id) null else ticket.id },
                                onToggle = { onToggleTicket(ticket.id) },
                                onDelete = { onDeleteTicket(ticket.id) },
                                onUpdateInline = { title, notes, nextPrio ->
                                    onUpdateTicketInline(ticket.id, title, notes, nextPrio)
                                },
                                onEditSchedule = { editingScheduleTicket = ticket },
                                onRequestAddSubTodo = { addingSubTodoTicket = ticket },
                                onAddSubTodo = { text -> onAddTicketSubTodo(ticket.id, text) },
                                onToggleSubTodo = { subId, done -> onToggleTicketSubTodo(ticket.id, subId, done) },
                                onRemoveSubTodo = { subId -> onRemoveTicketSubTodo(ticket.id, subId) }
                            )
                        }
                        if (completedEntries.isNotEmpty()) {
                            val clearTargetKey = if (isAllTabSelected) BoardRepository.ALL_TASKS_SECTION_KEY else activeSection!!.name
                            item(key = "completed_header_$clearTargetKey") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (openEntries.isNotEmpty()) 8.dp else 0.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Concluídas (${completedEntries.size})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkMuted
                                    )
                                    Surface(
                                        color = colors.mutedSurface,
                                        shape = RoundedCornerShape(4.dp),
                                        border = BorderStroke(1.dp, colors.ruleBorder),
                                        modifier = Modifier.clickable {
                                            onClearCompletedInSection(clearTargetKey)
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = null,
                                                tint = colors.alertCrimson,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Limpar concluídas",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.alertCrimson
                                            )
                                        }
                                    }
                                }
                            }
                            items(completedEntries, key = { "done_${it.first}_${it.second.id}" }) { (secName, ticket) ->
                                val originItem = remember(queueItems, ticket.id, ticket.title) {
                                    queueItems.firstOrNull { item ->
                                        item.status == QueueStatus.APPLIED && (
                                            item.appliedSummary.contains("(${ticket.id})") ||
                                                item.appliedSummary.contains("\"${ticket.title}\"", ignoreCase = true) ||
                                                (ticket.title.length >= 4 && item.rawDecisionJson.contains(ticket.title, ignoreCase = true))
                                            )
                                    }
                                }
                                TicketItemCard(
                                    ticket = ticket,
                                    todayIso = todayIso,
                                    originItem = originItem,
                                    sectionTag = if (isAllTabSelected) secName else null,
                                    isExpanded = expandedCardId == ticket.id,
                                    onToggleExpand = { expandedCardId = if (expandedCardId == ticket.id) null else ticket.id },
                                    onToggle = { onToggleTicket(ticket.id) },
                                    onDelete = { onDeleteTicket(ticket.id) },
                                    onUpdateInline = { title, notes, nextPrio ->
                                        onUpdateTicketInline(ticket.id, title, notes, nextPrio)
                                    },
                                    onEditSchedule = { editingScheduleTicket = ticket },
                                    onRequestAddSubTodo = { addingSubTodoTicket = ticket },
                                    onAddSubTodo = { text -> onAddTicketSubTodo(ticket.id, text) },
                                    onToggleSubTodo = { subId, done -> onToggleTicketSubTodo(ticket.id, subId, done) },
                                    onRemoveSubTodo = { subId -> onRemoveTicketSubTodo(ticket.id, subId) }
                                )
                            }
                        }
                    }
                }
            }

            // Dock Minimalista + Cancelamento estilo WhatsApp
            Surface(
                color = colors.cardSurface,
                tonalElevation = 0.dp
            ) {
                Column {
                    if (isRecordingVoice) {
                        Surface(
                            color = colors.terminalBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.2.dp, colors.clayOrangeBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(36.dp)
                                        .background(colors.clayOrange, RoundedCornerShape(2.dp))
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "BLOCO DE NOTAS AO VIVO",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFF6B084)
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = if (liveSpeechPreview.isBlank()) {
                                            "Ouvindo... pode falar que eu vou anotando aqui _"
                                        } else {
                                            "$liveSpeechPreview _"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.terminalText
                                    )
                                }
                            }
                        }
                    }

                    if (pendingVoiceDraft != null && !isRecordingVoice) {
                        Surface(
                            color = colors.terminalBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.2.dp, colors.deepCyan)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "PRÉVIA DA FALA • ENVIA EM ${pendingVoiceDraft.autoSendSeconds}s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF8BE0EC)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            onClick = {
                                                val editable = onEditVoiceDraft()
                                                if (!editable.isNullOrBlank()) {
                                                    quickInput = editable
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("Editar", style = MaterialTheme.typography.labelSmall, color = Color(0xFFF6B084))
                                        }
                                        TextButton(
                                            onClick = onConfirmVoiceDraftNow,
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("Enviar", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8BE0EC))
                                        }
                                        TextButton(
                                            onClick = onCancelVoiceDraft,
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("Cancelar", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFCA5A5))
                                        }
                                    }
                                }
                                Text(
                                    text = pendingVoiceDraft.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.terminalText
                                )
                            }
                        }
                    }

                    if (cancelledFeedbackNotice) {
                        Surface(
                            color = colors.alertCrimsonSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Áudio cancelado",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.alertCrimson,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    HorizontalDivider(thickness = 1.dp, color = colors.ruleBorder)

                    CalmVoiceAndAddDock(
                        quickInput = quickInput,
                        onQuickInputChange = { quickInput = it },
                        onSendQuickText = {
                            val txt = quickInput.trim()
                            if (txt.isNotEmpty()) {
                                onEnqueueQuickText(txt, defaultCaptureSection)
                                quickInput = ""
                            }
                        },
                        onSaveDirectNote = {
                            val txt = quickInput.trim()
                            if (txt.isNotEmpty()) {
                                onCreateManualNote(defaultCaptureSection, txt, "")
                                quickInput = ""
                            }
                        },
                        isRecordingVoice = isRecordingVoice,
                        audioAmplitude = audioAmplitude,
                        isHandsFreeLocked = isHandsFreeRecording,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = onRequestMicPermission,
                        onStartHoldOrTap = {
                            onStartVoiceRecord()
                        },
                        onLockHandsFree = {
                            // Mantém modo contínuo ativo enquanto estiver travado no hands-free até tocar em Enviar
                            onSetVoiceHoldMode(true)
                            isHandsFreeRecording = true
                        },
                        onFinishSend = {
                            onSetVoiceHoldMode(false)
                            isHandsFreeRecording = false
                            onFinishVoiceRecord()
                        },
                        onCancelVoice = {
                            onSetVoiceHoldMode(false)
                            isHandsFreeRecording = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCancelVoiceRecord()
                            cancelledFeedbackNotice = true
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CalmVoiceAndAddDock(
    quickInput: String,
    onQuickInputChange: (String) -> Unit,
    onSendQuickText: () -> Unit,
    onSaveDirectNote: () -> Unit,
    isRecordingVoice: Boolean,
    audioAmplitude: Float,
    isHandsFreeLocked: Boolean,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onStartHoldOrTap: () -> Boolean,
    onLockHandsFree: () -> Unit,
    onFinishSend: () -> Unit,
    onCancelVoice: () -> Unit
) {
    val colors = VabTheme.colors
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val cancelThresholdPx = with(density) { 88.dp.toPx() }

    var holdActive by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var handsFreeDragX by remember { mutableFloatStateOf(0f) }
    var recordingStartMs by remember { mutableLongStateOf(0L) }
    var elapsedSec by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isRecordingVoice) {
        if (isRecordingVoice) {
            if (recordingStartMs == 0L) recordingStartMs = System.currentTimeMillis()
            while (isActive && isRecordingVoice) {
                elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
                delay(250L)
            }
        } else {
            recordingStartMs = 0L
            elapsedSec = 0L
            dragX = 0f
            handsFreeDragX = 0f
            holdActive = false
        }
    }

    val mm = elapsedSec / 60
    val ss = elapsedSec % 60
    val timerText = String.format("%d:%02d", mm, ss)

    if (isRecordingVoice && isHandsFreeLocked && !holdActive) {
        Surface(
            color = if (abs(handsFreeDragX) > cancelThresholdPx * 0.55f) {
                colors.alertCrimsonSoft
            } else {
                colors.terminalBg
            },
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(
                1.dp,
                if (abs(handsFreeDragX) > cancelThresholdPx * 0.55f) colors.alertCrimson else colors.deepCyan
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .offset { IntOffset(handsFreeDragX.roundToInt(), 0) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (handsFreeDragX <= -cancelThresholdPx * 0.7f) {
                                        onCancelVoice()
                                    }
                                    handsFreeDragX = 0f
                                },
                                onDragCancel = { handsFreeDragX = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    handsFreeDragX = (handsFreeDragX + dragAmount).coerceIn(-cancelThresholdPx * 1.25f, 0f)
                                    if (handsFreeDragX <= -cancelThresholdPx) {
                                        handsFreeDragX = 0f
                                        onCancelVoice()
                                    }
                                }
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(colors.alertCrimson, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = timerText,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.terminalText
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "< Deslize",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                OutlinedButton(
                    onClick = onCancelVoice,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.alertCrimson),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Cancelar",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.alertCrimson
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = onFinishSend,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Enviar", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (!isRecordingVoice && quickInput.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onSaveDirectNote,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, colors.clayOrangeBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Salvar nota direta",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.clayOrangeText
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onSendQuickText,
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Organizar", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            val slideRatio = (abs(dragX) / cancelThresholdPx).coerceIn(0f, 1f)
            val isCancelling = holdActive && isRecordingVoice && slideRatio >= 0.68f

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (holdActive || isRecordingVoice) {
                    Surface(
                        color = if (isCancelling) colors.alertCrimson else colors.terminalBg,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, if (isCancelling) colors.alertCrimson else colors.clayOrange),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(
                                        if (isCancelling) Color.White else colors.clayOrange,
                                        CircleShape
                                    )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = timerText,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = if (isCancelling) "Solte p/ cancelar" else "< Deslize p/ cancelar",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.offset { IntOffset((dragX * 0.3f).roundToInt(), 0) }
                            )
                        }
                    }
                } else {
                    val quickFocusManager = LocalFocusManager.current
                    val quickKeyboard = LocalSoftwareKeyboardController.current
                    Surface(
                        color = colors.canvasBg,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, colors.ruleBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 46.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (quickInput.isEmpty()) {
                                    Text(
                                        text = "Nova tarefa ou nota rápida...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.inkMuted.copy(alpha = 0.78f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = quickInput,
                                    onValueChange = { next ->
                                        if (next.contains('\n')) {
                                            val clean = next.replace("\n", " ").trim()
                                            if (clean.isNotEmpty()) {
                                                onQuickInputChange(clean)
                                                onSendQuickText()
                                            }
                                            quickFocusManager.clearFocus()
                                            quickKeyboard?.hide()
                                        } else {
                                            onQuickInputChange(next)
                                        }
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                                    cursorBrush = SolidColor(colors.clayOrange),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            if (quickInput.isNotBlank()) {
                                                onSendQuickText()
                                                quickFocusManager.clearFocus()
                                                quickKeyboard?.hide()
                                            }
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.key == Key.Enter || ev.key == Key.NumPadEnter) {
                                                if (ev.type == KeyEventType.KeyDown && quickInput.isNotBlank()) {
                                                    onSendQuickText()
                                                    quickFocusManager.clearFocus()
                                                    quickKeyboard?.hide()
                                                }
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                )
                            }
                            if (quickInput.isNotEmpty()) {
                                IconButton(
                                    onClick = { onQuickInputChange("") },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Limpar texto",
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (quickInput.isNotBlank() && !holdActive && !isRecordingVoice) {
                    val sendFocusManager = LocalFocusManager.current
                    val sendKeyboard = LocalSoftwareKeyboardController.current
                    Surface(
                        color = colors.clayOrange,
                        shape = CircleShape,
                        modifier = Modifier
                            .size(46.dp)
                            .clickable {
                                onSendQuickText()
                                sendFocusManager.clearFocus()
                                sendKeyboard?.hide()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Enviar nota",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                } else {
                    val micActive = holdActive || isRecordingVoice
                    val voiceLevel = if (micActive) audioAmplitude.coerceIn(0f, 1f) else 0f
                    val micScale by animateFloatAsState(
                        targetValue = when {
                            holdActive -> 1.12f + (voiceLevel * 0.30f)
                            isRecordingVoice -> 1.04f + (voiceLevel * 0.26f)
                            else -> 1.0f
                        },
                        animationSpec = spring(
                            dampingRatio = 0.52f,
                            stiffness = Spring.StiffnessHigh
                        ),
                        label = "mic_scale"
                    )
                    val haloScale by animateFloatAsState(
                        targetValue = if (micActive) 1.18f + (voiceLevel * 0.60f) else 0.85f,
                        animationSpec = spring(
                            dampingRatio = 0.58f,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "mic_halo_scale"
                    )
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (micActive) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .graphicsLayer {
                                        scaleX = haloScale
                                        scaleY = haloScale
                                    }
                                    .background(
                                        colors.clayOrange.copy(alpha = (0.16f + voiceLevel * 0.34f).coerceIn(0.16f, 0.50f)),
                                        CircleShape
                                    )
                            )
                        }
                        Surface(
                            color = if (micActive) colors.clayOrange else colors.deepCyan,
                            shape = CircleShape,
                            shadowElevation = if (micActive) 6.dp else 1.dp,
                            modifier = Modifier
                                .size(46.dp)
                                .graphicsLayer {
                                    scaleX = micScale
                                    scaleY = micScale
                                }
                                .pointerInput(hasMicPermission) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (!hasMicPermission) {
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                if (ev.changes.none { it.pressed }) {
                                                    onRequestMicPermission()
                                                    break
                                                }
                                            }
                                            return@awaitEachGesture
                                        }

                                        val downTimeMs = System.currentTimeMillis()
                                        recordingStartMs = downTimeMs
                                        dragX = 0f
                                        holdActive = true
                                        val started = onStartHoldOrTap()
                                        if (!started) {
                                            holdActive = false
                                            return@awaitEachGesture
                                        }

                                        var cancelledInGesture = false
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val primary = event.changes.firstOrNull { it.id == down.id }
                                                ?: event.changes.firstOrNull()
                                            if (primary == null || !primary.pressed) {
                                                break
                                            }
                                            val dx = primary.position.x - down.position.x
                                            dragX = dx.coerceIn(-cancelThresholdPx * 1.35f, 0f)
                                            if (dragX <= -cancelThresholdPx && !cancelledInGesture) {
                                                cancelledInGesture = true
                                                holdActive = false
                                                dragX = 0f
                                                onCancelVoice()
                                                break
                                            }
                                        }

                                        if (!cancelledInGesture) {
                                            val elapsedHold = System.currentTimeMillis() - downTimeMs
                                            val passedHalf = dragX <= -cancelThresholdPx * 0.65f
                                            holdActive = false
                                            dragX = 0f
                                            when {
                                                passedHalf -> onCancelVoice()
                                                elapsedHold < 420L -> onLockHandsFree()
                                                else -> onFinishSend()
                                            }
                                        }
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_overlay_mic),
                                    contentDescription = "Falar com o Buddy",
                                    colorFilter = ColorFilter.tint(Color.White),
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TicketItemCard(
    ticket: Ticket,
    todayIso: String,
    originItem: QueueItemEntity?,
    sectionTag: String? = null,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onUpdateInline: (String, String, Priority?) -> Unit,
    onEditSchedule: () -> Unit,
    onRequestAddSubTodo: () -> Unit = {},
    onAddSubTodo: (String) -> Unit = {},
    onToggleSubTodo: (String, Boolean) -> Unit = { _, _ -> },
    onRemoveSubTodo: (String) -> Unit = {}
) {
    val colors = VabTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isOverdueOrToday = !ticket.completed && ticket.deadline != null && ticket.deadline <= todayIso
    var showOriginBox by remember { mutableStateOf(false) }
    var draftTitle by remember(ticket.id, ticket.title) { mutableStateOf(ticket.title) }
    var titleHasFocus by remember(ticket.id) { mutableStateOf(false) }
    var committingTitle by remember(ticket.id) { mutableStateOf(false) }
    val hasPendingTitleEdit = draftTitle.trim() != ticket.title

    fun cancelTitleEdit() {
        committingTitle = false
        draftTitle = ticket.title
        titleHasFocus = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun commitTitleEdit(titleText: String = draftTitle) {
        committingTitle = true
        val cleanTitle = titleText.replace("\n", " ").trim()
        draftTitle = if (cleanTitle.isNotEmpty()) cleanTitle else ticket.title
        if (cleanTitle.isNotEmpty() && cleanTitle != ticket.title) {
            onUpdateInline(cleanTitle, ticket.notes, null)
        }
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    LaunchedEffect(isExpanded) {
        if (!isExpanded) {
            draftTitle = ticket.title
            titleHasFocus = false
            committingTitle = false
        }
    }

    BackHandler(enabled = titleHasFocus || hasPendingTitleEdit) {
        cancelTitleEdit()
    }

    var isPlayingAudio by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isAddingSubTodo by remember(ticket.id) { mutableStateOf(false) }

    DisposableEffect(ticket.id) {
        onDispose {
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
        }
    }

    val compactSchedule = remember(ticket.deadline, ticket.time, todayIso) {
        val todayDate = runCatching { LocalDate.parse(todayIso) }.getOrElse { LocalDate.now() }
        TicketScheduleHelper.formatCompactSchedule(ticket, todayDate)
    }

    Surface(
        color = if (ticket.completed) colors.mutedSurface.copy(alpha = 0.45f) else colors.cardSurface,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, colors.ruleBorder.copy(alpha = 0.52f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (titleHasFocus || hasPendingTitleEdit) {
                        cancelTitleEdit()
                    } else {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onToggleExpand()
                    }
                }
                .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 8.dp)
        ) {
            // Linha principal 100% centralizada verticalmente: [ ] + Prioridade + Título + [+] + [Lixeira]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VabTaskCheckButton(
                    checked = ticket.completed,
                    onToggle = onToggle
                )
                PriorityBadgeSelector(
                    priority = ticket.priority,
                    onSelect = { option ->
                        if (option != ticket.priority) {
                            onUpdateInline(ticket.title, ticket.notes, option)
                        }
                    }
                )
                if (isExpanded) {
                    BasicTextField(
                        value = draftTitle,
                        onValueChange = { next ->
                            if (next.contains('\n')) {
                                commitTitleEdit(titleText = next.replace("\n", ""))
                            } else {
                                draftTitle = next
                            }
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = if (ticket.completed) colors.inkMuted else colors.inkPrimary,
                            textDecoration = if (ticket.completed) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        cursorBrush = SolidColor(colors.clayOrange),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = { commitTitleEdit() }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { state ->
                                if (titleHasFocus && !state.isFocused && !committingTitle) {
                                    draftTitle = ticket.title
                                }
                                titleHasFocus = state.isFocused
                                if (!state.isFocused) {
                                    committingTitle = false
                                }
                            }
                            .onPreviewKeyEvent { ev ->
                                when (ev.key) {
                                    Key.Enter, Key.NumPadEnter -> {
                                        if (ev.type == KeyEventType.KeyDown) {
                                            commitTitleEdit()
                                        }
                                        true
                                    }
                                    Key.Escape -> {
                                        if (ev.type == KeyEventType.KeyDown) {
                                            cancelTitleEdit()
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            }
                    )
                } else {
                    Text(
                        text = ticket.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (ticket.completed) colors.inkMuted else colors.inkPrimary,
                        textDecoration = if (ticket.completed) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f)
                    )
                }
                Surface(
                    color = Color.Transparent,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onRequestAddSubTodo() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Adicionar sub-tarefa",
                            tint = colors.inkMuted.copy(alpha = 0.52f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDelete
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Excluir nota",
                        tint = colors.inkMuted.copy(alpha = 0.40f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp, end = 4.dp)
            ) {

                if (isExpanded && hasPendingTitleEdit) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                draftTitle = ticket.title
                                focusManager.clearFocus()
                                keyboardController?.hide()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Descartar", style = MaterialTheme.typography.labelSmall, color = colors.inkMuted)
                        }
                        TextButton(
                            onClick = { commitTitleEdit() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Salvar título", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
                        }
                    }
                }

                // 1) Tag da aba (na aba Todos) + horário e lembrete discretos
                val hasScheduleMeta = ticket.deadline != null || ticket.time != null || ticket.reminderHours > 0
                if (hasScheduleMeta || isExpanded || !sectionTag.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(5.dp))
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!sectionTag.isNullOrBlank()) {
                            val isUnclassified = sectionTag.equals(BoardRepository.UNCLASSIFIED_SECTION_NAME, ignoreCase = true)
                            Surface(
                                color = if (isUnclassified) colors.mutedSurface else colors.deepCyanSoft.copy(alpha = 0.72f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = if (isUnclassified) "Sem definição" else "#$sectionTag",
                                    color = if (isUnclassified) colors.inkMuted else colors.deepCyanText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (ticket.deadline != null || ticket.time != null || isExpanded) {
                            Surface(
                                color = when {
                                    ticket.deadline == null && ticket.time == null -> Color.Transparent
                                    isOverdueOrToday -> colors.alertCrimsonSoft.copy(alpha = 0.55f)
                                    else -> colors.mutedSurface.copy(alpha = 0.55f)
                                },
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onEditSchedule() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val scheduleTint = when {
                                        ticket.deadline == null && ticket.time == null -> colors.inkMuted.copy(alpha = 0.58f)
                                        isOverdueOrToday -> colors.alertCrimson.copy(alpha = 0.78f)
                                        else -> colors.inkMuted.copy(alpha = 0.72f)
                                    }
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_calendar_due),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(scheduleTint),
                                        modifier = Modifier.size(11.dp)
                                    )
                                    val dateTimeText = compactSchedule ?: "Definir prazo/hora"
                                    Text(
                                        text = dateTimeText,
                                        color = scheduleTint,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        if (hasScheduleMeta) {
                            Surface(
                                color = colors.mutedSurface.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onEditSchedule() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val bellTint = colors.inkMuted.copy(alpha = 0.64f)
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_bell_reminder),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(bellTint),
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Text(
                                        text = ReminderScheduleEvaluator.formatReminderChipLabel(ticket.reminderHours),
                                        color = bellTint,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        if (isExpanded && originItem != null) {
                            Surface(
                                color = if (showOriginBox) colors.terminalBg else colors.mutedSurface.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showOriginBox = !showOriginBox }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val originTint = if (showOriginBox) Color(0xFFF6B084) else colors.inkMuted.copy(alpha = 0.64f)
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_queue_pipeline),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(originTint),
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Text(
                                        text = "Origem",
                                        color = originTint,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // 2) Sub-tarefas (- [ ]) logo após o horário — sempre visíveis!
                if (ticket.subTodos.isNotEmpty() || isAddingSubTodo) {
                    Spacer(modifier = Modifier.height(6.dp))
                    SubTodoChecklistSection(
                        items = ticket.subTodos.map { Triple(it.id, it.text, it.done) },
                        isAdding = isAddingSubTodo,
                        onSetAdding = { isAddingSubTodo = it },
                        onToggle = onToggleSubTodo,
                        onRemove = onRemoveSubTodo,
                        onAdd = onAddSubTodo
                    )
                }

                // 3) Só a descrição (e origem) fica para depois ao abrir o card
                if (isExpanded) {
                    if (ticket.notes.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = colors.mutedSurface.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = ticket.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted.copy(alpha = 0.80f),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    // Terminal Escuro na Origem / Reasoning
                    if (showOriginBox && originItem != null) {
                        val audioFile = originItem.audioFilePath?.let(::File)?.takeIf { it.exists() }
                        Surface(
                            color = colors.terminalBg,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.terminalBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 2.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "> ORIGEM & COMO O VAB PENSOU",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.clayOrange
                                )

                                if (audioFile != null) {
                                    OutlinedButton(
                                        onClick = {
                                            if (isPlayingAudio) {
                                                runCatching {
                                                    mediaPlayer?.stop()
                                                    mediaPlayer?.release()
                                                }
                                                mediaPlayer = null
                                                isPlayingAudio = false
                                            } else {
                                                runCatching {
                                                    mediaPlayer?.release()
                                                    val mp = MediaPlayer().apply {
                                                        setDataSource(audioFile.absolutePath)
                                                        prepare()
                                                        setOnCompletionListener {
                                                            isPlayingAudio = false
                                                            it.release()
                                                            mediaPlayer = null
                                                        }
                                                        start()
                                                    }
                                                    mediaPlayer = mp
                                                    isPlayingAudio = true
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, colors.terminalBorder),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = if (isPlayingAudio) "Parar áudio" else "Ouvir áudio",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.terminalText
                                        )
                                    }
                                }

                                Text(
                                    text = "Fala: \"${originItem.contentText}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.terminalText
                                )

                                if (originItem.reasoningText.isNotBlank()) {
                                    Text(
                                        text = "Reasoning: ${originItem.reasoningText}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.terminalText.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassroomTabExpandableCard(
    assignment: ClassroomAssignment,
    group: ClassroomDeadlineGroup,
    courseName: String,
    work: ClassroomWork,
    todayDate: LocalDate,
    zone: ZoneId,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleDone: () -> Unit,
    onOpenFullDetails: () -> Unit,
    onSetPriority: (Priority) -> Unit,
    onAddTodo: (String) -> Unit,
    onToggleTodo: (String, Boolean) -> Unit,
    onRemoveTodo: (String) -> Unit
) {
    val colors = VabTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var isAddingTodo by remember(assignment.key) { mutableStateOf(false) }

    val priority = remember(work.priority, group) {
        if (!work.priority.isNullOrBlank()) {
            Priority.fromString(work.priority)
        } else {
            when (group) {
                ClassroomDeadlineGroup.OVERDUE, ClassroomDeadlineGroup.TODAY -> Priority.P1
                ClassroomDeadlineGroup.UPCOMING -> Priority.P2
                else -> Priority.P3
            }
        }
    }

    val isDone = work.doneLocally
    val compactDue = remember(assignment.dueEpochSeconds, todayDate) {
        assignment.due?.atZone(zone)?.let { zdt ->
            val d = zdt.toLocalDate()
            val t = zdt.toLocalTime()
            val hhmm = String.format("%02d:%02d", t.hour, t.minute)
            val dateStr = TicketScheduleHelper.formatNaturalDate(d, todayDate)
            if (hhmm == "23:59") dateStr else "$dateStr $hhmm"
        }
    }
    val fullDueChip = remember(assignment.dueEpochSeconds, todayDate) {
        assignment.due?.atZone(zone)?.let { zdt ->
            val d = zdt.toLocalDate()
            val t = zdt.toLocalTime()
            val hhmm = String.format("%02d:%02d", t.hour, t.minute)
            "${TicketScheduleHelper.formatNaturalDate(d, todayDate)} • $hhmm"
        } ?: "Sem data"
    }

    Surface(
        color = if (isDone) colors.mutedSurface.copy(alpha = 0.45f) else colors.cardSurface,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, colors.ruleBorder.copy(alpha = 0.52f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onToggleExpand()
                }
                .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 8.dp)
        ) {
            // Linha principal 100% centralizada verticalmente: [ ] + Prioridade + Título + [+]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VabTaskCheckButton(
                    checked = isDone,
                    onToggle = onToggleDone
                )
                PriorityBadgeSelector(
                    priority = priority,
                    onSelect = { option ->
                        if (option != priority) {
                            onSetPriority(option)
                        }
                    }
                )
                Text(
                    text = assignment.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isDone) colors.inkMuted else colors.inkPrimary,
                    textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = if (isAddingTodo) colors.clayOrangeSoft else Color.Transparent,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { isAddingTodo = !isAddingTodo }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Adicionar sub-tarefa",
                            tint = if (isAddingTodo) colors.clayOrangeText else colors.inkMuted.copy(alpha = 0.48f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp, end = 2.dp)
            ) {

                // 1) Prazo (ou "Sem data") e matéria discretos (foco no título e - [ ])
                Spacer(modifier = Modifier.height(5.dp))
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val dueTint = when (group) {
                        ClassroomDeadlineGroup.OVERDUE -> colors.alertCrimson.copy(alpha = 0.78f)
                        ClassroomDeadlineGroup.TODAY -> colors.clayOrangeText.copy(alpha = 0.80f)
                        else -> colors.inkMuted.copy(alpha = 0.64f)
                    }
                    Surface(
                        color = when (group) {
                            ClassroomDeadlineGroup.OVERDUE -> colors.alertCrimsonSoft.copy(alpha = 0.55f)
                            ClassroomDeadlineGroup.TODAY -> colors.clayOrangeSoft.copy(alpha = 0.55f)
                            else -> colors.mutedSurface.copy(alpha = 0.45f)
                        },
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_calendar_due),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(dueTint),
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = if (group == ClassroomDeadlineGroup.OVERDUE && compactDue != null) {
                                    "Atrasada • $compactDue"
                                } else {
                                    fullDueChip
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = dueTint
                            )
                        }
                    }

                    if (courseName.isNotBlank()) {
                        Surface(
                            color = colors.mutedSurface.copy(alpha = 0.42f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = courseName,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted.copy(alpha = 0.66f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (isExpanded) {
                        Surface(
                            color = colors.mutedSurface.copy(alpha = 0.48f),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onOpenFullDetails() }
                        ) {
                            Text(
                                text = "Ver detalhes",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted.copy(alpha = 0.78f),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // 2) Sub-tarefas (- [ ]) logo após o horário — sempre visíveis!
                if (work.todos.isNotEmpty() || isAddingTodo) {
                    Spacer(modifier = Modifier.height(6.dp))
                    SubTodoChecklistSection(
                        items = work.todos.map { Triple(it.id, it.text, it.done) },
                        isAdding = isAddingTodo,
                        onSetAdding = { isAddingTodo = it },
                        onToggle = onToggleTodo,
                        onRemove = onRemoveTodo,
                        onAdd = onAddTodo
                    )
                }

                // 3) Só a descrição do Classroom fica para depois ao abrir o card
                if (isExpanded) {
                    val descText = buildString {
                        if (assignment.instructions.isNotBlank()) append(assignment.instructions.trim())
                        if (work.notes.isNotBlank()) {
                            if (isNotEmpty()) append("\n\n")
                            append("Minhas notas: ")
                            append(work.notes.trim())
                        }
                    }
                    if (descText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = colors.mutedSurface.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = descText,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted.copy(alpha = 0.80f),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VabTaskCheckButton(
    checked: Boolean,
    onToggle: () -> Unit
) {
    val colors = VabTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = if (checked) colors.clayOrange else Color.Transparent,
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(
                1.6.dp,
                if (checked) colors.clayOrange else colors.inkPrimary.copy(alpha = 0.62f)
            ),
            modifier = Modifier.size(20.dp)
        ) {
            if (checked) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Concluída",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PriorityPill(priority: Priority) {
    val colors = VabTheme.colors
    val (bg, dot) = when (priority) {
        Priority.PENDING -> Pair(
            if (colors.isDark) Color(0xFF38BDF8).copy(alpha = 0.16f) else colors.deepCyanSoft,
            if (colors.isDark) Color(0xFF38BDF8) else colors.deepCyanText
        )
        Priority.P1 -> Pair(
            colors.alertCrimsonSoft.copy(alpha = 0.55f),
            (colors.prio1Tint ?: colors.alertCrimson).copy(alpha = 0.78f)
        )
        Priority.P2 -> Pair(
            colors.clayOrangeSoft.copy(alpha = 0.50f),
            (colors.prio2Tint ?: colors.clayOrange).copy(alpha = 0.70f)
        )
        Priority.P3 -> Pair(
            colors.mutedSurface.copy(alpha = 0.48f),
            (colors.prio3Tint ?: colors.inkMuted).copy(alpha = 0.55f)
        )
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(4.5.dp)
                    .background(dot, CircleShape)
            )
            Text(
                text = priority.label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = dot,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun PriorityBadgeSelector(
    priority: Priority,
    onSelect: (Priority) -> Unit
) {
    val colors = VabTheme.colors
    var expanded by remember { mutableStateOf(false) }

    Box {
        Box(modifier = Modifier.clickable { expanded = true }) {
            PriorityPill(priority = priority)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(colors.cardSurface)
        ) {
            val options = listOf(
                Priority.P1 to "Urgente",
                Priority.P2 to "Importante",
                Priority.P3 to "Normal"
            )
            options.forEach { (option, label) ->
                val selected = option == priority
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PriorityPill(priority = option)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) colors.clayOrangeText else colors.inkPrimary
                            )
                        }
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selecionada",
                                tint = colors.clayOrangeText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun SubTodoChecklistSection(
    items: List<Triple<String, String, Boolean>>,
    isAdding: Boolean,
    onSetAdding: (Boolean) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: (String) -> Unit
) {
    val colors = VabTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var draftStep by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(isAdding) {
        if (isAdding) {
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    BackHandler(enabled = isAdding) {
        draftStep = ""
        onSetAdding(false)
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun submitStep(raw: String = draftStep) {
        val clean = raw.replace("\n", " ").trim()
        if (clean.isNotBlank()) {
            onAdd(clean)
            draftStep = ""
        }
        onSetAdding(false)
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(
                    color = colors.ruleBorder.copy(alpha = 0.45f),
                    topLeft = androidx.compose.ui.geometry.Offset(3.dp.toPx(), 2.dp.toPx()),
                    size = Size(1.5.dp.toPx(), (size.height - 4.dp.toPx()).coerceAtLeast(0f))
                )
            }
            .padding(start = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.forEach { (id, text, done) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggle(id, !done) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = if (done) colors.clayOrange else Color.Transparent,
                    shape = RoundedCornerShape(4.dp),
                    border = BorderStroke(
                        1.4.dp,
                        if (done) colors.clayOrange else colors.inkPrimary.copy(alpha = 0.58f)
                    ),
                    modifier = Modifier.size(16.dp)
                ) {
                    if (done) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (done) colors.inkMuted.copy(alpha = 0.65f) else colors.inkPrimary,
                    textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { onRemove(id) },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remover sub-tarefa",
                        tint = colors.inkMuted.copy(alpha = 0.36f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        if (isAdding) {
            Surface(
                color = colors.mutedSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrangeBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (draftStep.isEmpty()) {
                            Text(
                                text = "Nova sub-tarefa...",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted.copy(alpha = 0.7f)
                            )
                        }
                        BasicTextField(
                            value = draftStep,
                            onValueChange = { next ->
                                if (next.contains('\n')) {
                                    submitStep(next.replace("\n", ""))
                                } else {
                                    draftStep = next.take(160)
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.clayOrange),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = { submitStep() }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onPreviewKeyEvent { ev ->
                                    if (ev.key == Key.Enter || ev.key == Key.NumPadEnter) {
                                        if (ev.type == KeyEventType.KeyDown) {
                                            submitStep()
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                        )
                    }
                    Surface(
                        color = if (draftStep.isNotBlank()) colors.clayOrange else colors.warmSand,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .size(28.dp)
                            .clickable(enabled = draftStep.isNotBlank()) { submitStep() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Confirmar sub-tarefa",
                                tint = if (draftStep.isNotBlank()) Color.White else colors.inkMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            draftStep = ""
                            onSetAdding(false)
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancelar",
                            tint = colors.inkMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoardTabChip(
    label: String,
    count: Int,
    isSelected: Boolean,
    scrollable: Boolean,
    fontSize: TextUnit,
    letterSpacing: TextUnit,
    horizontalPad: Dp,
    showCloseEmpty: Boolean,
    onSelect: () -> Unit,
    onCloseEmpty: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = VabTheme.colors
    Surface(
        color = if (isSelected) colors.deepCyan else colors.mutedSurface,
        shape = RoundedCornerShape(
            topStart = 4.dp,
            topEnd = 4.dp,
            bottomStart = 0.dp,
            bottomEnd = 0.dp
        ),
        border = BorderStroke(
            if (isSelected) 1.3.dp else 1.dp,
            if (isSelected) colors.clayOrange else colors.ruleBorder
        ),
        modifier = modifier
            .then(if (scrollable) Modifier.width(IntrinsicSize.Max) else Modifier)
            .clickable { onSelect() }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(if (isSelected) colors.clayOrange else Color.Transparent)
            )
            Row(
                modifier = Modifier
                    .then(if (!scrollable) Modifier.fillMaxWidth() else Modifier)
                    .padding(horizontal = horizontalPad, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = label,
                    fontFamily = VabFonts.Syne,
                    fontWeight = FontWeight.Bold,
                    fontSize = fontSize,
                    letterSpacing = letterSpacing,
                    color = if (isSelected) Color.White else colors.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (!scrollable) Modifier.weight(1f, fill = false) else Modifier
                )
                Spacer(modifier = Modifier.width(if (scrollable) 4.dp else 3.dp))
                Surface(
                    color = if (isSelected) Color.White.copy(alpha = 0.20f) else Color.Transparent,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (fontSize.value < 10f) 9.sp else 10.sp
                        ),
                        color = if (isSelected) Color.White else colors.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                        modifier = if (isSelected) Modifier.padding(horizontal = 3.dp, vertical = 1.dp) else Modifier
                    )
                }
                if (showCloseEmpty) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Fechar aba vazia",
                        tint = Color.White,
                        modifier = Modifier
                            .size(13.dp)
                            .clickable { onCloseEmpty() }
                    )
                }
            }
        }
    }
}
