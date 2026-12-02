package com.aragao.vab.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aragao.vab.core.ai.TaskDecision
import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.serialization.json.Json

@Composable
internal fun TaskChoiceDialog(
    item: QueueItemEntity,
    onChoose: (String?) -> Unit,
    onCancel: () -> Unit
) {
    val plan = remember(item.rawDecisionJson) {
        runCatching { Json.decodeFromString<TaskDecision>(item.rawDecisionJson) }.getOrNull()
    }
    val review = plan?.reviews?.firstOrNull()
    val reviewOp = review?.let { plan.payload.operations.getOrNull(it.operationIndex)?.op }
    val canCreate = reviewOp == "create"
    val dialogTitle = when (reviewOp) {
        "create" -> "Já existe uma tarefa parecida"
        "complete" -> "Qual tarefa concluir?"
        "update" -> "Qual tarefa atualizar?"
        else -> "Qual tarefa você quis dizer?"
    }
    val colors = VabTheme.colors
    AlertDialog(
        onDismissRequest = {},
        containerColor = colors.cardSurface,
        titleContentColor = colors.inkPrimary,
        textContentColor = colors.inkMuted,
        title = { Text(dialogTitle) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (review == null) {
                    Text("Não foi possível abrir esta escolha.")
                } else {
                    val source = plan.sources[review.operationIndex] ?: item.contentText
                    Text(source, style = MaterialTheme.typography.bodyMedium)
                    for ((section, ticket) in review.candidates) {
                        val detail = listOfNotNull(section, ticket.deadline, ticket.time).joinToString(" · ")
                        TextButton(onClick = { onChoose(ticket.id) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(ticket.title, color = colors.inkPrimary)
                                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
                                if (ticket.notes.isNotBlank()) {
                                    Text(ticket.notes.take(120), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (canCreate) TextButton(onClick = { onChoose(null) }) { Text("Criar outra") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancelar captura") }
        }
    )
}
