package com.aragao.vab.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.aragao.vab.core.classroom.ClassroomAssignment
import com.aragao.vab.core.classroom.ClassroomTodoPrompt
import com.aragao.vab.core.classroom.ClassroomWork
import com.aragao.vab.ui.ClassroomUiState
import com.aragao.vab.ui.ClassroomViewModel
import com.aragao.vab.ui.theme.VabTheme
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssignmentDetails(
    assignment: ClassroomAssignment,
    courseName: String,
    work: ClassroomWork,
    state: ClassroomUiState,
    now: Instant,
    zone: ZoneId,
    vm: ClassroomViewModel,
    onBack: () -> Unit
) {
    val colors = VabTheme.colors
    val uriHandler = LocalUriHandler.current
    var noteDraft by rememberSaveable { mutableStateOf(work.notes) }
    var todoDraft by rememberSaveable { mutableStateOf("") }
    var linkError by rememberSaveable { mutableStateOf(false) }
    val isSuggesting = state.suggestingFor == assignment.key
    val dirty = noteDraft.trim() != work.notes
    val leave = {
        if (dirty) vm.saveNotes(assignment.key, noteDraft)
        onBack()
    }
    val openLink: (String) -> Unit = { url ->
        linkError = try {
            uriHandler.openUri(url)
            false
        } catch (_: IllegalArgumentException) {
            true
        }
    }
    BackHandler(onBack = leave)

    val review = state.review?.takeIf { it.assignmentKey == assignment.key }
    if (review != null) {
        var selected by rememberSaveable(review.suggestions) { mutableStateOf(BooleanArray(review.suggestions.size) { true }) }
        AlertDialog(
            onDismissRequest = vm::dismissSuggestions,
            title = { Text("Revisar passos do Buddy") },
            text = {
                Column(Modifier.heightIn(max = 310.dp).verticalScroll(rememberScrollState())) {
                    review.suggestions.forEachIndexed { index, suggestion ->
                        ChecklistRow(
                            text = suggestion,
                            checked = selected[index],
                            onChecked = { checked -> selected = selected.copyOf().also { it[index] = checked } }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selected.any { it },
                    onClick = { vm.applySuggestions(assignment.key, review.suggestions.filterIndexed { index, _ -> selected[index] }) }
                ) { Text("Adicionar selecionados") }
            },
            dismissButton = { TextButton(onClick = vm::dismissSuggestions) { Text("Cancelar") } }
        )
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ClassroomTopBar("Atividade", "Voltar para a agenda", leave)
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            item("assignment") {
                Surface(
                    color = colors.deepCyanSoft,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(courseName, color = colors.deepCyanText, style = MaterialTheme.typography.labelMedium)
                        ClassroomTitle(assignment.title)
                        val overdue = !assignment.submitted && assignment.due?.isAfter(now) == false
                        val dueLabel = assignment.due?.atZone(zone)?.format(classroomDateTime)
                        Text(
                            when {
                                dueLabel == null -> "Sem prazo"
                                overdue -> "Em atraso · $dueLabel"
                                else -> "Prazo · $dueLabel"
                            },
                            color = if (overdue) colors.alertCrimson else colors.deepCyanText,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            when (assignment.submissionState) {
                                "TURNED_IN" -> "Entregue"
                                "RETURNED" -> "Devolvida pelo professor"
                                "RECLAIMED_BY_STUDENT" -> "Entrega cancelada"
                                null -> "Entrega sem status no Classroom"
                                else -> "A fazer"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted
                        )
                        safeWebUrl(assignment.url)?.let { url ->
                            LinkButton("Abrir no Classroom") { openLink(url) }
                        }
                    }
                }
            }
            if (linkError) item("link-error") { ClassroomMessage("Nenhum aplicativo conseguiu abrir o link.") }

            item("instructions") {
                DetailSection("O que precisa ser feito") {
                    Text(
                        assignment.instructions.ifBlank { "O professor não incluiu instruções por escrito." },
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    assignment.choices.forEachIndexed { index, choice ->
                        Text("${index + 1}. $choice", color = colors.inkMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (assignment.materials.isNotEmpty()) {
                item("materials") {
                    DetailSection("Materiais") {
                        assignment.materials.forEach { material ->
                            val url = safeWebUrl(material.url)
                            if (url == null) {
                                Text(material.title, color = colors.inkMuted)
                            } else {
                                LinkButton(material.title) { openLink(url) }
                            }
                        }
                    }
                }
            }

            item("notes") {
                DetailSection("Minhas notas") {
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it.take(ClassroomTodoPrompt.MAX_NOTES_LENGTH) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Anote o que já fez e o que ainda falta") },
                        minLines = 3,
                        maxLines = 7
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = dirty, onClick = { vm.saveNotes(assignment.key, noteDraft) }) {
                            Text("Salvar notas")
                        }
                        Button(
                            enabled = noteDraft.isNotBlank() && state.suggestingFor == null,
                            onClick = { vm.suggestTodos(assignment.key, noteDraft) }
                        ) {
                            Text("Sugerir passos com o Buddy")
                        }
                    }
                    if (isSuggesting) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                            Text("Buddy está lendo suas notas no dispositivo.", color = colors.inkMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    state.suggestionMessage?.takeIf { it.first == assignment.key }?.let { ClassroomMessage(it.second) }
                }
            }

            item("checklist") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = colors.ruleBorder)
                    Text("Meus próximos passos", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    if (work.todos.isEmpty()) {
                        Text("Adicione um passo ou gere sugestões a partir das suas notas.", color = colors.inkMuted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("${work.todos.count { it.done }} de ${work.todos.size} concluídos", color = colors.deepCyanText, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            items(work.todos, key = { it.id }) { todo ->
                Surface(color = colors.cardSurface, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, colors.ruleBorder)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ChecklistRow(todo.text, todo.done, { vm.toggleTodo(assignment.key, todo.id, it) }, Modifier.weight(1f))
                        IconButton(onClick = { vm.removeTodo(assignment.key, todo.id) }) {
                            Icon(Icons.Filled.Close, "Remover ${todo.text}", tint = colors.inkMuted)
                        }
                    }
                }
            }
            item("new-step") {
                OutlinedTextField(
                    value = todoDraft,
                    onValueChange = { todoDraft = it.take(ClassroomTodoPrompt.MAX_TODO_LENGTH) },
                    label = { Text("Novo passo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        IconButton(
                            enabled = todoDraft.isNotBlank(),
                            onClick = {
                                vm.addTodo(assignment.key, todoDraft)
                                todoDraft = ""
                            }
                        ) { Icon(Icons.Filled.Add, "Adicionar passo") }
                    }
                )
            }
            state.error?.let { message -> item("save-error") { ClassroomMessage(message) } }
        }
    }
}

@Composable
private fun DetailSection(title: String, body: @Composable () -> Unit) {
    val colors = VabTheme.colors
    Surface(
        color = colors.cardSurface,
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, colors.ruleBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            body()
        }
    }
}

@Composable
private fun ChecklistRow(text: String, checked: Boolean, onChecked: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = VabTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChecked)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            text,
            color = if (checked) colors.inkMuted else colors.inkPrimary,
            textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun LinkButton(text: String, onClick: () -> Unit) {
    val colors = VabTheme.colors
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.padding(end = 7.dp).size(22.dp), tint = colors.deepCyanText)
        Text(text, color = colors.deepCyanText)
    }
}

private fun safeWebUrl(value: String?): String? {
    val url = value?.let(Uri::parse) ?: return null
    return value.takeIf { url.scheme in listOf("https", "http") && !url.host.isNullOrBlank() && url.userInfo == null }
}
