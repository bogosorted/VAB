package com.aragao.vab.ui.screens

import android.media.MediaPlayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aragao.vab.R
import com.aragao.vab.core.buddy.BuddyVisualState
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.Priority
import com.aragao.vab.core.markdown.ReminderScheduleEvaluator
import com.aragao.vab.core.markdown.Ticket
import com.aragao.vab.data.queue.InvalidInputNotice
import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.data.queue.QueueStatus
import com.aragao.vab.ui.components.MonoBuddyView
import com.aragao.vab.ui.theme.VabFonts
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun BoardScreen(
    buddyVisualState: BuddyVisualState,
    facePattern: FacePattern,
    audioAmplitude: Float,
    isRecordingVoice: Boolean,
    liveSpeechPreview: String,
    isTypingInApp: Boolean,
    activeQueueCount: Int,
    liveThinking: Pair<Long, String>?,
    activeStageLabel: String? = null,
    board: MarkdownBoard,
    rawMarkdown: String,
    queueItems: List<QueueItemEntity>,
    latestInvalidNotice: InvalidInputNotice?,
    latestMemoryNotice: String?,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onDismissInvalidNotice: () -> Unit,
    onDismissMemoryNotice: () -> Unit,
    onOpenTopDrawer: (openQueueTabFirst: Boolean) -> Unit,
    onOpenClassroom: () -> Unit,
    onToggleTicket: (String) -> Unit,
    onDeleteTicket: (String) -> Unit,
    onUpdateTicketInline: (String, String, String, Priority?) -> Unit,
    onUpdateTicketSchedule: (String, String?, String?, Int) -> Unit,
    onCreateManualNote: (String, String, String) -> Unit,
    onAddSectionTab: (String, String) -> Unit,
    onRemoveSectionTab: (String) -> Unit,
    onSetRawEditorLocked: (Boolean) -> Unit,
    onSaveRawMarkdown: (String) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onEnqueueQuickText: (String) -> Unit,
    onStartVoiceRecord: () -> Boolean,
    onSetVoiceHoldMode: (Boolean) -> Unit = {},
    onFinishVoiceRecord: () -> Unit,
    onCancelVoiceRecord: () -> Unit
) {
    val colors = VabTheme.colors
    var isRawMode by remember { mutableStateOf(false) }
    var draftMarkdown by remember { mutableStateOf(rawMarkdown) }
    var quickInput by rememberSaveable { mutableStateOf("") }
    var showDecisionBanner by remember { mutableStateOf(false) }
    var selectedSectionName by rememberSaveable { mutableStateOf("Geral") }
    var showAddTabDialog by remember { mutableStateOf(false) }
    var newTabName by remember { mutableStateOf("") }
    var newTabHint by remember { mutableStateOf("") }
    var editingScheduleTicket by remember { mutableStateOf<Ticket?>(null) }

    var isHandsFreeRecording by remember { mutableStateOf(false) }
    var cancelledFeedbackNotice by remember { mutableStateOf(false) }

    val haptic = LocalHapticFeedback.current
    val todayIso = remember { LocalDate.now().toString() }

    val sections = board.sections
    LaunchedEffect(sections) {
        if (sections.isNotEmpty() && sections.none { it.name.equals(selectedSectionName, ignoreCase = true) }) {
            selectedSectionName = sections.first().name
        }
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

    val latestDecidedItem = remember(queueItems) {
        queueItems.firstOrNull {
            it.status in listOf(QueueStatus.APPLIED, QueueStatus.INVALID) &&
                (it.reasoningText.isNotBlank() || it.appliedSummary.isNotBlank())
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
        var deadlineDraft by remember(target.id) { mutableStateOf(target.deadline.orEmpty()) }
        var timeDraft by remember(target.id) { mutableStateOf(target.time.orEmpty()) }
        var reminderDraft by remember(target.id) { mutableStateOf(target.reminderHours) }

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
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                deadlineDraft = todayIso
                                if (reminderDraft == 0) reminderDraft = 30
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("Hoje", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                        OutlinedButton(
                            onClick = {
                                deadlineDraft = LocalDate.now().plusDays(1).toString()
                                if (reminderDraft == 0) reminderDraft = 30
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("Amanhã", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                        OutlinedButton(
                            onClick = {
                                deadlineDraft = ""
                                timeDraft = ""
                                reminderDraft = 0
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("Limpar", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary) }
                    }

                    OutlinedTextField(
                        value = timeDraft,
                        onValueChange = {
                            timeDraft = it
                            if (it.isNotBlank() && reminderDraft == 0) reminderDraft = 30
                        },
                        label = { Text("Horário (HH:mm ou vazio)") },
                        placeholder = { Text("Ex: 15:30") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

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
                    onClick = {
                        val cleanDate = deadlineDraft.trim().takeIf { it.isNotEmpty() }
                        val cleanTime = timeDraft.trim().takeIf { it.isNotEmpty() }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .imePadding()
    ) {
        // HEADER VAB-BRAND-UX: Botão Gaveta Superior (VAB + Notas) | Abas | Ver .md
        Surface(
            color = colors.cardSurface,
            tonalElevation = 0.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = colors.terminalBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.clayOrangeBorder),
                        modifier = Modifier.clickable { onOpenTopDrawer(activeQueueCount > 0) }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.size(40.dp)) {
                                MonoBuddyView(
                                    mode = MonoBuddyEngine.visualStateToMode(buddyVisualState),
                                    facePattern = facePattern,
                                    audioAmplitude = audioAmplitude,
                                    drawDarkStageBg = true,
                                    cornerRadiusDp = 6f,
                                    isCompact = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .background(colors.clayOrange, CircleShape)
                                    )
                                    Text(
                                        text = "Notas",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.terminalText
                                    )
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_settings_drawer),
                                        contentDescription = "Gaveta",
                                        colorFilter = ColorFilter.tint(colors.terminalText),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    if (activeQueueCount > 0) {
                                        Surface(
                                            color = colors.clayOrange,
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                text = "$activeQueueCount na fila",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                val sub = when {
                                    isRecordingVoice -> "Ouvindo fala..."
                                    liveThinking != null -> "Pensando ao vivo..."
                                    activeQueueCount > 0 -> "Processando na fila..."
                                    else -> "Fila & ajustes"
                                }
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isRecordingVoice || liveThinking != null) colors.deepCyanText else colors.inkMuted
                                )
                            }
                        }
                    }

                    // Toggle .md bidirecional
                    Surface(
                        color = if (isRawMode) colors.deepCyan else colors.warmSand,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (isRawMode) colors.clayOrange else colors.clayOrangeBorder),
                        modifier = Modifier.clickable {
                            if (isRawMode) {
                                onSaveRawMarkdown(draftMarkdown)
                                isRawMode = false
                            } else {
                                draftMarkdown = rawMarkdown
                                isRawMode = true
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_markdown_code),
                                contentDescription = null,
                                colorFilter = if (isRawMode) ColorFilter.tint(Color.White) else colors.iconTint?.let { ColorFilter.tint(it) },
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isRawMode) "Notas" else ".md",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isRawMode) Color.White else colors.inkPrimary
                            )
                        }
                    }
                }

                // Abas Quadradas em Largura Total
                if (!isRawMode) {
                    Button(
                        onClick = onOpenClassroom,
                        enabled = !isRecordingVoice,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.deepCyan, contentColor = Color.White)
                    ) {
                        Icon(Icons.Filled.School, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Google Classroom", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (sections.size > 4) Modifier.horizontalScroll(rememberScrollState())
                                else Modifier
                            )
                            .padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        sections.forEach { sec ->
                            val isSelected = activeSection?.name.equals(sec.name, ignoreCase = true)
                            val openCount = sec.tickets.count { !it.completed }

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
                                modifier = Modifier
                                    .then(if (sections.size <= 4) Modifier.weight(1f) else Modifier)
                                    .clickable { selectedSectionName = sec.name }
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(2.dp)
                                            .background(if (isSelected) colors.clayOrange else Color.Transparent)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = sec.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isSelected) Color.White else colors.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = openCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isSelected) colors.clayOrangeText else colors.inkMuted
                                        )
                                        if (isSelected && sections.size > 1 && sec.tickets.isEmpty()) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Fechar aba vazia",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { onRemoveSectionTab(sec.name) }
                                            )
                                        }
                                    }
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
                                .size(width = 38.dp, height = 34.dp)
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
                                    modifier = Modifier.size(15.dp)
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
                                        color = colors.deepCyanText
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
                    } else if (latestDecidedItem != null) {
                        Surface(
                            color = colors.terminalBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showDecisionBanner = !showDecisionBanner }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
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
                                        text = if (latestDecidedItem.status == QueueStatus.INVALID) {
                                            "Pulado: ${latestDecidedItem.invalidReason}"
                                        } else {
                                            latestDecidedItem.appliedSummary
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.terminalText,
                                        maxLines = if (showDecisionBanner) 4 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (showDecisionBanner) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                val latestOpenBuddyNote = remember(board.sections, latestDecidedItem.id) {
                                    board.sections.flatMap { it.tickets }
                                        .lastOrNull { !it.completed && it.notes.isNotBlank() }
                                        ?.notes
                                }
                                if (!latestOpenBuddyNote.isNullOrBlank()) {
                                    Text(
                                        text = "> $latestOpenBuddyNote",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.clayOrangeText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                                AnimatedVisibility(visible = showDecisionBanner) {
                                    Column(modifier = Modifier.padding(top = 6.dp)) {
                                        if (latestDecidedItem.reasoningText.isNotBlank()) {
                                            Text(
                                                text = "> ${latestDecidedItem.reasoningText}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.terminalText.copy(alpha = 0.85f)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = { onOpenTopDrawer(true) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    "Ver nos Bastidores",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.deepCyanText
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
                if (activeSection != null) {
                    items(activeSection.freeformLines) { freeLine ->
                        Text(
                            text = freeLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    if (activeSection.tickets.isEmpty() && activeSection.freeformLines.isEmpty()) {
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
                                        text = "Aba \"${activeSection.name}\" vazia",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.inkPrimary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Use Falar com o VAB ou + abaixo para anotar aqui.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkMuted
                                    )
                                }
                            }
                        }
                    } else {
                        items(activeSection.tickets, key = { it.id }) { ticket ->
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
                                onToggle = { onToggleTicket(ticket.id) },
                                onDelete = { onDeleteTicket(ticket.id) },
                                onUpdateInline = { title, notes, nextPrio ->
                                    onUpdateTicketInline(ticket.id, title, notes, nextPrio)
                                },
                                onEditSchedule = { editingScheduleTicket = ticket }
                            )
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
                                        color = colors.clayOrangeText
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
                                onEnqueueQuickText(txt)
                                quickInput = ""
                            }
                        },
                        onSaveDirectNote = {
                            val txt = quickInput.trim()
                            if (txt.isNotEmpty()) {
                                val targetSec = activeSection?.name ?: "Geral"
                                onCreateManualNote(targetSec, txt, "")
                                quickInput = ""
                            }
                        },
                        isRecordingVoice = isRecordingVoice,
                        isHandsFreeLocked = isHandsFreeRecording,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = onRequestMicPermission,
                        onStartHoldOrTap = {
                            onStartVoiceRecord()
                        },
                        onLockHandsFree = {
                            onSetVoiceHoldMode(false)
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
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isCancelling) colors.alertCrimson else colors.clayOrange),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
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
                    OutlinedTextField(
                        value = quickInput,
                        onValueChange = onQuickInputChange,
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                text = "Escreva uma tarefa ou nota...",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 3,
                        shape = RoundedCornerShape(8.dp)
                    )
                }

                Surface(
                    color = if (holdActive || isRecordingVoice) colors.clayOrange else colors.deepCyan,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.2.dp, colors.clayOrange),
                    modifier = Modifier
                        .size(48.dp)
                        .pointerInput(hasMicPermission) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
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
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(6.dp)
                                .background(
                                    if (holdActive || isRecordingVoice) Color.White else colors.clayOrange,
                                    CircleShape
                                )
                        )
                        Image(
                            painter = painterResource(id = R.drawable.ic_mic_pulse),
                            contentDescription = "Falar com o Buddy",
                            colorFilter = ColorFilter.tint(Color.White),
                            modifier = Modifier.size(20.dp)
                        )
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
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onUpdateInline: (String, String, Priority?) -> Unit,
    onEditSchedule: () -> Unit
) {
    val colors = VabTheme.colors
    val isOverdueOrToday = !ticket.completed && ticket.deadline != null && ticket.deadline <= todayIso
    var isExpanded by remember { mutableStateOf(false) }
    var showOriginBox by remember { mutableStateOf(false) }
    var draftTitle by remember(ticket.id, ticket.title) { mutableStateOf(ticket.title) }
    var draftNotes by remember(ticket.id, ticket.notes) { mutableStateOf(ticket.notes) }
    val hasPendingDraftEdits = draftTitle.trim() != ticket.title || draftNotes.trim() != ticket.notes

    var isPlayingAudio by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(ticket.id) {
        onDispose {
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
        }
    }

    val (priorityDrawable, prioTint) = when (ticket.priority) {
        Priority.P1 -> R.drawable.ic_priority_p1 to colors.prio1Tint
        Priority.P2 -> R.drawable.ic_priority_p2 to colors.prio2Tint
        Priority.P3 -> R.drawable.ic_priority_p3 to colors.prio3Tint
    }

    val nextPriority = when (ticket.priority) {
        Priority.P1 -> Priority.P2
        Priority.P2 -> Priority.P3
        Priority.P3 -> Priority.P1
    }

    Surface(
        color = if (ticket.completed) colors.mutedSurface.copy(alpha = 0.55f) else colors.cardSurface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (ticket.completed) colors.ruleBorder else colors.ruleBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(if (ticket.completed) colors.ruleBorder else colors.clayOrange)
            )
            Checkbox(
                checked = ticket.completed,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = colors.deepCyan,
                    uncheckedColor = colors.inkMuted
                )
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { isExpanded = !isExpanded }
                    .padding(top = 6.dp)
            ) {
                // Cartão fechado minimalista: apenas Prioridade + Título
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(id = priorityDrawable),
                        contentDescription = ticket.priority.name,
                        colorFilter = prioTint?.let { ColorFilter.tint(it) },
                        modifier = Modifier
                            .size(width = 44.dp, height = 20.dp)
                            .clickable { onUpdateInline(ticket.title, ticket.notes, nextPriority) }
                    )
                    Text(
                        text = ticket.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (ticket.completed) colors.inkMuted else colors.inkPrimary,
                        textDecoration = if (ticket.completed) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Ao tocar na notinha: expande mini resumo editável da IA + prazo/horário/30m antes/origem
                AnimatedVisibility(visible = isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = when {
                                    ticket.deadline == null && ticket.time == null -> colors.mutedSurface
                                    isOverdueOrToday -> colors.alertCrimsonSoft
                                    else -> colors.clayOrangeSoft
                                },
                                shape = RoundedCornerShape(4.dp),
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        ticket.deadline == null && ticket.time == null -> colors.ruleBorder
                                        isOverdueOrToday -> colors.alertCrimson.copy(alpha = 0.45f)
                                        else -> colors.clayOrangeBorder
                                    }
                                ),
                                modifier = Modifier.clickable { onEditSchedule() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_calendar_due),
                                        contentDescription = null,
                                        colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                                        modifier = Modifier.size(12.dp)
                                    )
                                    val dateTimeText = listOfNotNull(ticket.deadline, ticket.time)
                                        .joinToString(" ")
                                        .ifEmpty { "Definir prazo/hora" }
                                    Text(
                                        text = dateTimeText,
                                        color = when {
                                            ticket.deadline == null && ticket.time == null -> colors.inkMuted
                                            isOverdueOrToday -> colors.alertCrimson
                                            else -> colors.clayOrangeText
                                        },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }

                            if (ticket.deadline != null || ticket.time != null || ticket.reminderHours > 0) {
                                Surface(
                                    color = colors.deepCyanSoft,
                                    shape = RoundedCornerShape(4.dp),
                                    border = BorderStroke(1.dp, colors.deepCyan),
                                    modifier = Modifier.clickable { onEditSchedule() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_bell_reminder),
                                            contentDescription = null,
                                            colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = ReminderScheduleEvaluator.formatReminderChipLabel(ticket.reminderHours),
                                            color = colors.deepCyanText,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }

                            if (originItem != null) {
                                Surface(
                                    color = if (showOriginBox) colors.terminalBg else colors.mutedSurface,
                                    shape = RoundedCornerShape(4.dp),
                                    border = BorderStroke(1.dp, if (showOriginBox) colors.clayOrange else colors.ruleBorder),
                                    modifier = Modifier.clickable { showOriginBox = !showOriginBox }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_queue_pipeline),
                                            contentDescription = null,
                                            colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = "Origem",
                                            color = if (showOriginBox) colors.clayOrangeText else colors.inkMuted,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        // Mini resumo editável (gerado pela IA e ajustável direto pelo usuário)
                        Surface(
                            color = colors.mutedSurface,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (hasPendingDraftEdits) colors.clayOrange else colors.ruleBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                BasicTextField(
                                    value = draftTitle,
                                    onValueChange = { draftTitle = it },
                                    textStyle = MaterialTheme.typography.labelMedium.copy(color = colors.inkPrimary),
                                    cursorBrush = SolidColor(colors.clayOrange),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(
                                        onDone = { onUpdateInline(draftTitle, draftNotes, null) }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                HorizontalDivider(thickness = 1.dp, color = colors.ruleBorder)
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    if (draftNotes.isEmpty()) {
                                        Text(
                                            text = "Toque para adicionar um resumo do que se trata esta tarefa...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.inkMuted.copy(alpha = 0.7f)
                                        )
                                    }
                                    BasicTextField(
                                        value = draftNotes,
                                        onValueChange = { draftNotes = it },
                                        textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.inkPrimary),
                                        cursorBrush = SolidColor(colors.clayOrange),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (hasPendingDraftEdits) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(
                                            onClick = {
                                                draftTitle = ticket.title
                                                draftNotes = ticket.notes
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text("Descartar", style = MaterialTheme.typography.labelSmall, color = colors.inkMuted)
                                        }
                                        TextButton(
                                            onClick = { onUpdateInline(draftTitle, draftNotes, null) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text("Salvar resumo", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
                                        }
                                    }
                                }
                            }
                        }

                        // Terminal Escuro na Origem / Reasoning
                        AnimatedVisibility(visible = showOriginBox && originItem != null) {
                    if (originItem != null) {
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

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Excluir nota",
                    tint = colors.inkMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
