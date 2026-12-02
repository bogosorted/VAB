package com.aragao.vab.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aragao.vab.R
import com.aragao.vab.core.ai.AiInferenceStage
import com.aragao.vab.core.ai.ModelRuntimeStatus
import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.TicketOperation
import com.aragao.vab.data.queue.QueueInputType
import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.data.queue.QueueStatus
import com.aragao.vab.ui.theme.VabFonts
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val decisionDisplayJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

@Composable
fun QueueScreen(
    items: List<QueueItemEntity>,
    modelStatus: ModelRuntimeStatus,
    liveThinking: Pair<Long, String>?,
    onUndo: (Long) -> Unit,
    onReprocess: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onRemove: (Long) -> Unit = {},
    onClearHistory: () -> Unit
) {
    val colors = VabTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // Card compacto único de status (o loading e etapas detalhadas ficam no card do job ativo abaixo)
        val activeStage = modelStatus.inferenceStage
        val isBrainBusy = activeStage != AiInferenceStage.IDLE || modelStatus.slmLoadedInRam || modelStatus.whisperLoadedInRam
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, if (isBrainBusy) colors.clayOrangeBorder else colors.ruleBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(if (isBrainBusy) colors.clayOrange else colors.deepCyanText, CircleShape)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Image(
                    painter = painterResource(id = R.drawable.ic_queue_pipeline),
                    contentDescription = null,
                    colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isBrainBusy) "Cérebro local ativo (${activeStage.shortLabel})" else "Cérebro local em repouso",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = if (isBrainBusy) modelStatus.statusMessage else "RAM liberada automaticamente",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isBrainBusy) colors.clayOrangeText else colors.inkMuted
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Fila offline (${items.size})",
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (items.any {
                    it.status in listOf(
                        QueueStatus.APPLIED,
                        QueueStatus.INVALID,
                        QueueStatus.UNDONE,
                        QueueStatus.FAILED,
                        QueueStatus.CANCELLED
                    )
                }
            ) {
                TextButton(onClick = onClearHistory) {
                    Icon(
                        Icons.Default.CleaningServices,
                        contentDescription = null,
                        tint = colors.clayOrangeText,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "Limpar",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.clayOrangeText
                    )
                }
            }
        }

        if (items.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                Text(
                    text = "Tudo quieto na fila. Mande uma fala ou nota que aparecem aqui a transcrição, o terminal do Qwen e o Undo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    val liveText = if (liveThinking?.first == item.id) liveThinking.second else null
                    QueueItemCard(
                        item = item,
                        liveStreamingReasoning = liveText,
                        inferenceStage = if (item.status == QueueStatus.DECIDING) modelStatus.inferenceStage else AiInferenceStage.IDLE,
                        onUndo = { onUndo(item.id) },
                        onReprocess = { onReprocess(item.id) },
                        onCancel = { onCancel(item.id) },
                        onRemove = { onRemove(item.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun InferenceStageStepsBar(activeStage: AiInferenceStage) {
    val colors = VabTheme.colors
    val steps = listOf(
        AiInferenceStage.LOADING_MODEL to "1.Modelo",
        AiInferenceStage.PREFILL to "2.Lendo",
        AiInferenceStage.THINKING to "3.Pensando",
        AiInferenceStage.STRUCTURING_JSON to "4.JSON"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        steps.forEach { (stage, title) ->
            val isDone = activeStage.stepNumber > stage.stepNumber
            val isCurrent = activeStage == stage
            Surface(
                color = when {
                    isCurrent -> colors.clayOrange
                    isDone -> colors.deepCyan
                    else -> colors.terminalBg
                },
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(
                    1.dp,
                    when {
                        isCurrent -> colors.clayOrange
                        isDone -> colors.deepCyanText
                        else -> colors.ruleBorder
                    }
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (isDone) "✓$title" else title,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCurrent || isDone) Color.White else colors.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun QueueItemCard(
    item: QueueItemEntity,
    liveStreamingReasoning: String?,
    inferenceStage: AiInferenceStage,
    onUndo: () -> Unit,
    onReprocess: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit
) {
    val colors = VabTheme.colors
    var showRawJson by remember { mutableStateOf(false) }
    var cursorBlink by remember { mutableStateOf(true) }
    var termTick by remember { mutableStateOf(0) }
    val timeStr = remember(item.createdAtEpochMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.createdAtEpochMs))
    }

    LaunchedEffect(item.status) {
        if (item.status == QueueStatus.DECIDING) {
            while (isActive) {
                delay(420L)
                cursorBlink = !cursorBlink
                termTick = (termTick + 1) % 8
            }
        }
    }

    val (statusLabel, statusFg, statusBg) = when (item.status) {
        QueueStatus.PENDING -> Triple("NA ESPERA", colors.clayOrangeText, colors.clayOrangeSoft)
        QueueStatus.TRANSCRIBING -> Triple("OUVINDO ÁUDIO", colors.deepCyanText, colors.deepCyanSoft)
        QueueStatus.DECIDING -> Triple("PENSANDO", colors.deepCyanText, colors.deepCyanSoft)
        QueueStatus.WAITING_EDITOR -> Triple("AGUARDANDO .MD", colors.clayOrangeText, colors.clayOrangeSoft)
        QueueStatus.WAITING_TASK_CHOICE -> Triple("AGUARDANDO ESCOLHA", colors.clayOrangeText, colors.clayOrangeSoft)
        QueueStatus.APPLIED -> Triple("ANOTADO", colors.deepCyanText, colors.deepCyanSoft)
        QueueStatus.INVALID -> Triple("PULADO", colors.alertCrimson, colors.alertCrimsonSoft)
        QueueStatus.UNDONE -> Triple("DESFEITO", colors.inkMuted, colors.mutedSurface)
        QueueStatus.FAILED -> Triple("ERRO", colors.alertCrimson, colors.alertCrimsonSoft)
        QueueStatus.CANCELLED -> Triple("CANCELADO", colors.clayOrangeText, colors.clayOrangeSoft)
        else -> Triple(item.status, colors.inkMuted, colors.mutedSurface)
    }
    val isInProgress = item.status == QueueStatus.TRANSCRIBING || item.status == QueueStatus.DECIDING
    val isCancellable = item.status in listOf(
        QueueStatus.PENDING,
        QueueStatus.TRANSCRIBING,
        QueueStatus.DECIDING,
        QueueStatus.WAITING_EDITOR
    )

    val parsedPayload = remember(item.rawDecisionJson) {
        if (item.rawDecisionJson.isBlank()) {
            null
        } else {
            runCatching { decisionDisplayJson.decodeFromString<DecisionPayload>(item.rawDecisionJson) }.getOrNull()
        }
    }

    val effectiveReasoning = when {
        item.status == QueueStatus.DECIDING && !liveStreamingReasoning.isNullOrBlank() -> liveStreamingReasoning
        item.reasoningText.isNotBlank() -> item.reasoningText
        else -> parsedPayload?.reasoning.orEmpty()
    }
    val operations = parsedPayload?.operations.orEmpty()

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (isCancellable) colors.clayOrangeBorder else colors.ruleBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(if (isCancellable) colors.clayOrange else colors.clayOrangeBorder)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(12.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = statusBg,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = statusLabel,
                        color = statusFg,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Image(
                    painter = painterResource(
                        id = if (item.inputType == QueueInputType.AUDIO) R.drawable.ic_mic_pulse else R.drawable.ic_notepad_edit
                    ),
                    contentDescription = null,
                    colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "${if (item.inputType == QueueInputType.AUDIO) "VOZ" else "TEXTO"} • $timeStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
                if (!isInProgress) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clickable { onRemove() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remover item da fila",
                            tint = colors.inkMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            if (item.contentText.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "\"${item.contentText}\"",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkPrimary
                )
            }

            // SEMPRE estilo Terminal Escuro (#0F1D21) para o thinking / raciocínio do VAB!
            if (item.status == QueueStatus.DECIDING || effectiveReasoning.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                val isLiveNow = item.status == QueueStatus.DECIDING
                Surface(
                    color = colors.terminalBg,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.terminalBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        val spinnerChar = when (termTick % 4) {
                            0 -> "|"
                            1 -> "/"
                            2 -> "-"
                            else -> "\\"
                        }
                        val barStr = buildString {
                            append('[')
                            for (slot in 0 until 10) {
                                val dist = (slot - termTick + 10) % 10
                                append(if (dist < 2) '▓' else '░')
                            }
                            append(']')
                        }
                        Text(
                            text = if (isLiveNow) {
                                "[$spinnerChar] THINKING AO VIVO • ${inferenceStage.shortLabel.uppercase()}"
                            } else {
                                "> COMO O VAB PENSOU"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.clayOrange
                        )
                        if (isLiveNow) {
                            Spacer(modifier = Modifier.height(6.dp))
                            InferenceStageStepsBar(activeStage = inferenceStage)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "$barStr ${inferenceStage.detailLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8BE0EC)
                            )
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        val emptyStageText = when (inferenceStage) {
                            AiInferenceStage.LOADING_MODEL -> "> Subindo modelo local na memória..."
                            AiInferenceStage.PREFILL -> "> Lendo pedido, memórias e calendário..."
                            else -> "> Interpretando no contexto local..."
                        }
                        val thinkingText = when {
                            isLiveNow && effectiveReasoning.isBlank() -> emptyStageText
                            isLiveNow && inferenceStage == AiInferenceStage.STRUCTURING_JSON ->
                                "$effectiveReasoning\n> Montando cartão JSON..."
                            else -> effectiveReasoning
                        } + if (isLiveNow && cursorBlink) " _" else ""
                        Text(
                            text = thinkingText,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.terminalText
                        )
                    }
                }
            }

            if (item.status == QueueStatus.INVALID && item.invalidReason.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = colors.alertCrimsonSoft,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Motivo: ${item.invalidReason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.alertCrimson,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }

            if (operations.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Alterações (${operations.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
                Spacer(modifier = Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    operations.forEach { op ->
                        OperationDecisionChip(op = op, rawInput = item.contentText)
                    }
                }
            } else if (item.appliedSummary.isNotBlank() && item.status != QueueStatus.INVALID) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "-> ${item.appliedSummary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.deepCyanText
                )
            }

            if (!item.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.alertCrimson
                )
            }

            if (item.rawDecisionJson.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .clickable { showRawJson = !showRawJson }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Code,
                        contentDescription = null,
                        tint = colors.clayOrangeText,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (showRawJson) "Ocultar JSON" else "Ver JSON",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.clayOrangeText
                    )
                }
                AnimatedVisibility(visible = showRawJson) {
                    Surface(
                        color = colors.terminalBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, colors.ruleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Text(
                            text = item.rawDecisionJson,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = VabFonts.IbmPlexMono,
                                fontSize = 10.5.sp
                            ),
                            color = colors.terminalText,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }

            if (isCancellable ||
                (item.status == QueueStatus.APPLIED && item.previousMarkdownSnapshot != null) ||
                item.status in listOf(QueueStatus.FAILED, QueueStatus.UNDONE, QueueStatus.INVALID, QueueStatus.CANCELLED)
            ) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = colors.ruleBorder,
                    modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (isCancellable) {
                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.clayOrange),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = null,
                                tint = colors.clayOrangeText,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancelar organização", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
                        }
                    }

                    if (item.status == QueueStatus.APPLIED && item.previousMarkdownSnapshot != null) {
                        OutlinedButton(
                            onClick = onUndo,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_undo_snapshot),
                                contentDescription = null,
                                colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Desfazer", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    if (item.status in listOf(QueueStatus.FAILED, QueueStatus.UNDONE, QueueStatus.INVALID, QueueStatus.CANCELLED)) {
                        OutlinedButton(
                            onClick = onReprocess,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.clayOrangeBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = colors.clayOrangeText, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reprocessar", style = MaterialTheme.typography.labelSmall, color = colors.clayOrangeText)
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
private fun OperationDecisionChip(
    op: TicketOperation,
    rawInput: String
) {
    val colors = VabTheme.colors
    val actionLabel = when (op.op.trim().lowercase()) {
        "create" -> "CRIAR"
        "update" -> "ATUALIZAR"
        "complete" -> "CONCLUIR"
        else -> op.op.uppercase()
    }
    val displayTime = op.time?.takeIf { it.isNotBlank() && it != "null" }
        ?: BoardPatchEngine.extractExplicitTimeFromText(rawInput)
    val displayDeadline = op.deadline?.takeIf { it.isNotBlank() && it != "null" }
    val dateAndTime = listOfNotNull(displayDeadline, displayTime).joinToString(" ")

    Surface(
        color = colors.mutedSurface.copy(alpha = 0.7f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, colors.ruleBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.deepCyanText
                )
                op.priority?.takeIf { it.isNotBlank() }?.let { prio ->
                    Text(
                        text = "[$prio]",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = when (prio.uppercase()) {
                            "P1" -> colors.alertCrimson
                            "P3" -> colors.clayOrangeText
                            else -> colors.deepCyanText
                        }
                    )
                }
                op.section?.takeIf { it.isNotBlank() }?.let { sec ->
                    Text(
                        text = "/ $sec",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary
                    )
                }
                if (dateAndTime.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_calendar_due),
                            contentDescription = null,
                            colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = dateAndTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.clayOrangeText
                        )
                    }
                }
                op.target_id?.takeIf { it.isNotBlank() }?.let { tid ->
                    Text(
                        text = "($tid)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
            }
            op.title?.takeIf { it.isNotBlank() }?.let { title ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp),
                    color = colors.inkPrimary
                )
            }
            op.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted
                )
            }
        }
    }
}
