package com.aragao.vab.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aragao.vab.core.classroom.ClassroomAssignment
import com.aragao.vab.core.classroom.ClassroomCourse
import com.aragao.vab.core.classroom.ClassroomDeadlineGroup
import com.aragao.vab.core.classroom.classroomAgenda
import com.aragao.vab.ui.ClassroomViewModel
import com.aragao.vab.ui.theme.VabFonts
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val classroomLocale: Locale = Locale.forLanguageTag("pt-BR")
internal val classroomDateTime: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm", classroomLocale)
private val syncDateTime = DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm", classroomLocale)

@Composable
internal fun ClassroomScreen(
    vm: ClassroomViewModel,
    initialAssignmentKey: String? = null,
    onBack: () -> Unit
) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val feed = state.storage.feed
    val colors = VabTheme.colors
    val listState = rememberLazyListState()
    var selection by rememberSaveable(initialAssignmentKey) { mutableStateOf(initialAssignmentKey) }
    var selectionAccount by rememberSaveable(initialAssignmentKey, feed?.account?.id) {
        mutableStateOf(if (initialAssignmentKey != null) feed?.account?.id else null)
    }
    var courseFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var showSubmitted by rememberSaveable { mutableStateOf(false) }
    var showDisconnect by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    val zone = ZoneId.systemDefault()

    LaunchedEffect(Unit) {
        while (true) {
            now = Instant.now()
            delay(30_000)
        }
    }

    val selected = feed?.takeIf { it.account.id == selectionAccount || initialAssignmentKey != null }
        ?.assignments?.firstOrNull { it.key == selection }
    if (selected != null) {
        key(feed.account.id, selected.key) {
            AssignmentDetails(
                assignment = selected,
                courseName = feed.courses.firstOrNull { it.id == selected.courseId }?.name.orEmpty(),
                work = state.storage.workFor(selected.key),
                state = state,
                now = now,
                zone = zone,
                vm = vm,
                onBack = {
                    if (initialAssignmentKey != null && selection == initialAssignmentKey) {
                        onBack()
                    } else {
                        selection = null
                    }
                }
            )
        }
        return
    }

    BackHandler(onBack = onBack)

    if (showDisconnect) {
        AlertDialog(
            onDismissRequest = { showDisconnect = false },
            title = { Text("Desconectar do Classroom?") },
            text = { Text("As atividades salvas, notas e listas desta conta serão apagadas deste dispositivo.") },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnect = false
                    vm.disconnect()
                }) { Text("Desconectar", color = colors.alertCrimson) }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnect = false }) { Text("Cancelar") }
            }
        )
    }

    Column(Modifier.fillMaxSize().background(colors.canvasBg)) {
        ClassroomTopBar("Classroom", "Voltar para Notas", onBack) {
            if (feed != null) {
                IconButton(onClick = { vm.authorize(chooseAccount = false) }, enabled = !state.syncing) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Atualizar atividades")
                }
                Box {
                    IconButton(onClick = { showAccountMenu = true }, enabled = !state.syncing) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Conta do Classroom")
                    }
                    DropdownMenu(expanded = showAccountMenu, onDismissRequest = { showAccountMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Trocar conta") },
                            enabled = state.suggestingFor == null,
                            onClick = {
                                showAccountMenu = false
                                vm.authorize(chooseAccount = true)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Desconectar") },
                            enabled = state.suggestingFor == null,
                            onClick = {
                                showAccountMenu = false
                                showDisconnect = true
                            }
                        )
                    }
                }
            }
        }
        if (state.syncing || !state.ready && state.error == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (feed == null) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(color = colors.deepCyanSoft, shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Filled.School, null, Modifier.padding(15.dp).size(28.dp), tint = colors.deepCyanText)
                }
                ClassroomTitle("Agenda de atividades")
                Text("Veja prazos, instruções e materiais das suas turmas em um só lugar.", color = colors.inkMuted)
                state.error?.let { ClassroomMessage(it) }
                Button(enabled = state.ready && !state.syncing, onClick = { vm.authorize(chooseAccount = true) }) {
                    Text("Conectar conta Google")
                }
            }
            return
        }

        val activeCourse = feed.courses.firstOrNull { it.id == courseFilter }
        val scoped = if (activeCourse == null) feed.assignments else feed.assignments.filter { it.courseId == activeCourse.id }
        val groups = remember(scoped, now, zone) { classroomAgenda(scoped, now, zone) }
        val visible = groups.filterKeys { (it == ClassroomDeadlineGroup.SUBMITTED) == showSubmitted }
        val courseNames = remember(feed.courses) { feed.courses.associateBy(ClassroomCourse::id) }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            item("agenda") {
                Surface(color = colors.deepCyanSoft, shape = RoundedCornerShape(14.dp)) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 15.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ClassroomTitle("Agenda de atividades")
                        Text(feed.account.email, color = colors.deepCyanText, style = MaterialTheme.typography.labelMedium)
                        val synced = Instant.ofEpochMilli(feed.syncedAtMillis).atZone(zone).format(syncDateTime)
                        Text("Atualizado em $synced", color = colors.inkMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            state.error?.let { message -> item("sync-error") { ClassroomMessage(message) } }
            if (feed.courses.isNotEmpty()) {
                item("filters") {
                    Column(Modifier.padding(top = 3.dp)) {
                        CourseFilter(feed.courses, activeCourse) { courseFilter = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !showSubmitted,
                                onClick = { showSubmitted = false },
                                label = { Text("A fazer") }
                            )
                            FilterChip(
                                selected = showSubmitted,
                                onClick = { showSubmitted = true },
                                label = { Text("Entregues") }
                            )
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                item("empty") {
                    val message = when {
                        feed.courses.isEmpty() -> "Esta conta não está matriculada como aluna em nenhuma turma ativa."
                        showSubmitted -> "Nenhuma atividade entregue neste filtro."
                        else -> "Nenhuma atividade pendente neste filtro."
                    }
                    Text(message, color = colors.inkMuted, modifier = Modifier.padding(vertical = 16.dp))
                }
            }

            visible.forEach { (group, assignments) ->
                item(group.name) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 1.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(group.label, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        Text(assignments.size.toString(), style = MaterialTheme.typography.labelMedium, color = colors.inkMuted)
                    }
                }
                items(assignments, key = { it.key }) { assignment ->
                    val work = state.storage.workFor(assignment.key)
                    AssignmentCard(
                        assignment = assignment,
                        courseName = courseNames[assignment.courseId]?.name.orEmpty(),
                        group = group,
                        zone = zone,
                        todoProgress = work.todos.takeIf { it.isNotEmpty() }?.let { "${it.count { todo -> todo.done }}/${it.size} passos" },
                        onClick = {
                            selectionAccount = feed.account.id
                            selection = assignment.key
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CourseFilter(courses: List<ClassroomCourse>, selected: ClassroomCourse?, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { expanded = true },
            label = { Text(selected?.name ?: "Todas as turmas", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Todas as turmas") }, onClick = {
                expanded = false
                onSelect(null)
            })
            courses.sortedBy { it.name.lowercase(classroomLocale) }.forEach { course ->
                DropdownMenuItem(text = { Text(course.name) }, onClick = {
                    expanded = false
                    onSelect(course.id)
                })
            }
        }
    }
}

@Composable
private fun AssignmentCard(
    assignment: ClassroomAssignment,
    courseName: String,
    group: ClassroomDeadlineGroup,
    zone: ZoneId,
    todoProgress: String?,
    onClick: () -> Unit
) {
    val colors = VabTheme.colors
    val accent = when (group) {
        ClassroomDeadlineGroup.OVERDUE -> colors.alertCrimson
        ClassroomDeadlineGroup.TODAY -> colors.clayOrangeText
        else -> colors.deepCyanText
    }

    Surface(
        onClick = onClick,
        color = colors.cardSurface,
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, colors.ruleBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 13.dp, end = 10.dp, top = 12.dp, bottom = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(width = 3.dp, height = 35.dp).background(accent, RoundedCornerShape(2.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(courseName, color = colors.inkMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(assignment.title, color = colors.inkPrimary, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = assignment.due?.atZone(zone)?.format(classroomDateTime) ?: "Sem prazo",
                    color = accent,
                    style = MaterialTheme.typography.labelMedium
                )
                if (assignment.instructions.isNotBlank()) {
                    Text(assignment.instructions, color = colors.inkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (todoProgress != null) {
                    Text(todoProgress, color = colors.inkMuted, style = MaterialTheme.typography.labelSmall)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.inkMuted)
        }
    }
}

@Composable
internal fun ClassroomTopBar(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {}
) {
    val colors = VabTheme.colors
    Surface(color = colors.cardSurface, contentColor = colors.inkPrimary) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(end = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel) }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                actions()
            }
            HorizontalDivider(color = colors.ruleBorder)
        }
    }
}

@Composable
internal fun ClassroomTitle(text: String) {
    Text(text, color = VabTheme.colors.inkPrimary, fontFamily = VabFonts.InstrumentSerif, fontSize = 34.sp, lineHeight = 37.sp)
}

@Composable
internal fun ClassroomMessage(text: String) {
    val colors = VabTheme.colors
    Surface(color = colors.clayOrangeSoft, shape = RoundedCornerShape(8.dp)) {
        Text(text, Modifier.fillMaxWidth().padding(11.dp), color = colors.clayOrangeText, style = MaterialTheme.typography.bodySmall)
    }
}

private val ClassroomDeadlineGroup.label: String
    get() = when (this) {
        ClassroomDeadlineGroup.OVERDUE -> "Em atraso"
        ClassroomDeadlineGroup.TODAY -> "Para hoje"
        ClassroomDeadlineGroup.UPCOMING -> "Próximos prazos"
        ClassroomDeadlineGroup.NO_DUE_DATE -> "Sem prazo"
        ClassroomDeadlineGroup.SUBMITTED -> "Entregues"
    }
