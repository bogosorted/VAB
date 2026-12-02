package com.aragao.vab.core.markdown

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.aragao.vab.core.classroom.ClassroomAssignment
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.core.classroom.ClassroomWork
import com.aragao.vab.data.settings.SettingsRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class BoardRepository(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    companion object {
        const val BOARD_FILENAME = "vab_board.md"
        const val ALL_TASKS_SECTION_KEY = "__vab_all_tasks_tab__"
        const val UNCLASSIFIED_SECTION_NAME = "Sem definição"
        const val CLASSROOM_SECTION_NAME = "Classroom"
        private val HHMM_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun classroomTicketId(assignmentKey: String): String {
            val hash = assignmentKey.hashCode().toUInt().toString(16).padStart(8, '0')
            return "cr_$hash"
        }

        fun buildClassroomTicket(
            assignment: ClassroomAssignment,
            courseName: String,
            work: ClassroomWork? = null,
            now: Instant = Instant.now(),
            zone: ZoneId = ZoneId.systemDefault()
        ): Ticket {
            val id = classroomTicketId(assignment.key)
            val due = assignment.due
            val today = now.atZone(zone).toLocalDate()
            val dueLocal = due?.atZone(zone)
            val priority = when {
                !work?.priority.isNullOrBlank() -> Priority.fromString(work?.priority)
                due == null -> Priority.P3
                !due.isAfter(now) || dueLocal!!.toLocalDate() == today -> Priority.P1
                else -> Priority.P2
            }
            val cleanCourse = courseName.trim()
            val cleanInstructions = assignment.instructions.replace(Regex("\\s+"), " ").trim().take(160)
            val cleanWorkNotes = work?.notes.orEmpty().replace(Regex("\\s+"), " ").trim().take(160)
            val noteParts = listOf(cleanCourse, cleanWorkNotes.ifEmpty { cleanInstructions })
                .filter { it.isNotBlank() }
                .distinct()
            val subTodos = work?.todos.orEmpty().mapIndexed { idx, todo ->
                TicketSubTodo(
                    id = "${id}_st_$idx",
                    text = MarkdownParser.sanitizeSubTodoText(todo.text),
                    done = todo.done
                )
            }.filter { it.text.isNotEmpty() }

            return Ticket(
                id = id,
                title = MarkdownParser.sanitizeTicketTitle(assignment.title).ifBlank { "Atividade do Classroom" },
                priority = priority,
                completed = work?.doneLocally == true,
                deadline = dueLocal?.toLocalDate()?.toString(),
                time = dueLocal?.toLocalTime()?.format(HHMM_FORMATTER),
                reminderHours = if (dueLocal != null) 60 else 0,
                notes = noteParts.joinToString(" • "),
                subTodos = subTodos
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileMutex = Mutex()
    private val internalBoardFile = File(context.filesDir, BOARD_FILENAME)

    private val _rawMarkdown = MutableStateFlow("")
    val rawMarkdown: StateFlow<String> = _rawMarkdown.asStateFlow()

    private val _board = MutableStateFlow(MarkdownBoard())
    val board: StateFlow<MarkdownBoard> = _board.asStateFlow()

    /**
     * Indica que o usuário está com o editor Markdown cru aberto com edições em andamento.
     * Enquanto true, a fila não sobrescreve o arquivo até o usuário salvar ou sair.
     */
    private val _isRawEditorLocked = MutableStateFlow(false)
    val isRawEditorLocked: StateFlow<Boolean> = _isRawEditorLocked.asStateFlow()

    init {
        scope.launch {
            reloadFromDisk()
        }
    }

    fun setRawEditorLocked(locked: Boolean) {
        _isRawEditorLocked.value = locked
    }

    suspend fun reloadFromDisk(): MarkdownBoard = fileMutex.withLock {
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.getSnapshot()
            val sectionNames = settings.sections.map { it.name }

            // Se houver pasta externa SAF (ex: Obsidian), tenta ler de lá caso mais recente
            val externalContent = settings.externalSafTreeUri?.let { readExternalSafFile(it) }
            val text = when {
                !externalContent.isNullOrBlank() -> {
                    internalBoardFile.writeText(externalContent)
                    externalContent
                }
                internalBoardFile.exists() -> internalBoardFile.readText()
                else -> {
                    val initialBoard = MarkdownBoard(
                        sections = sectionNames.map { BoardSection(name = it) }
                    )
                    val initialMd = MarkdownParser.serialize(initialBoard)
                    internalBoardFile.writeText(initialMd)
                    initialMd
                }
            }

            val parsed = MarkdownParser.parse(text, sectionNames)
            val normalizedBoard = alignBoardWithConfiguredSections(parsed, sectionNames)
            val finalMd = if (normalizedBoard != parsed) {
                val updated = MarkdownParser.serialize(normalizedBoard)
                internalBoardFile.writeText(updated)
                settings.externalSafTreeUri?.let { writeExternalSafFile(it, updated) }
                updated
            } else {
                text
            }
            _rawMarkdown.value = finalMd
            _board.value = normalizedBoard
            normalizedBoard
        }
    }

    suspend fun saveRawMarkdown(newMarkdown: String) = fileMutex.withLock {
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.getSnapshot()
            val parsed = MarkdownParser.parse(newMarkdown, settings.sections.map { it.name })
            val normalizedText = if (newMarkdown.endsWith("\n")) newMarkdown else "$newMarkdown\n"

            internalBoardFile.writeText(normalizedText)
            settings.externalSafTreeUri?.let { writeExternalSafFile(it, normalizedText) }

            _rawMarkdown.value = normalizedText
            _board.value = parsed
        }
    }

    suspend fun saveBoard(updatedBoard: MarkdownBoard, sortTickets: Boolean = true): String = fileMutex.withLock {
        writeBoard(updatedBoard, sortTickets)
    }

    suspend fun saveBoardIfCurrent(
        expectedBoard: MarkdownBoard, expectedMarkdown: String, updatedBoard: MarkdownBoard
    ): Boolean = fileMutex.withLock {
        if (_isRawEditorLocked.value || _rawMarkdown.value != expectedMarkdown || _board.value != expectedBoard) {
            return@withLock false
        }
        if (updatedBoard != expectedBoard) {
            val external = settingsRepository.getSnapshot().externalSafTreeUri?.let { readExternalSafFile(it) }
            if (!external.isNullOrBlank() && external != expectedMarkdown) return@withLock false
            writeBoard(updatedBoard, sortTickets = true)
        }
        true
    }

    private suspend fun writeBoard(updatedBoard: MarkdownBoard, sortTickets: Boolean): String = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getSnapshot()
        val cleanedBoard = updatedBoard.copy(
            sections = updatedBoard.sections.filterNot { sec ->
                sec.name.equals(UNCLASSIFIED_SECTION_NAME, ignoreCase = true) &&
                    sec.tickets.isEmpty() &&
                    sec.freeformLines.isEmpty()
            }
        )
        val serialized = MarkdownParser.serialize(cleanedBoard, sortTickets = sortTickets)
        internalBoardFile.writeText(serialized)
        settings.externalSafTreeUri?.let { writeExternalSafFile(it, serialized) }

        _rawMarkdown.value = serialized
        _board.value = MarkdownParser.parse(serialized, settings.sections.map { it.name })
        serialized
    }

    suspend fun toggleTicketCompleted(ticketId: String) {
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) t.copy(completed = !t.completed) else t
            }
            sec.copy(tickets = MarkdownParser.sortSectionTickets(updatedTickets))
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun deleteTicket(ticketId: String) {
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            sec.copy(tickets = sec.tickets.filterNot { it.id == ticketId })
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun clearCompletedInSection(sectionName: String) {
        val current = _board.value
        val clearAll = sectionName == ALL_TASKS_SECTION_KEY
        val updatedSections = current.sections.map { sec ->
            if (clearAll || sec.name.equals(sectionName, ignoreCase = true)) {
                sec.copy(tickets = sec.tickets.filterNot { it.completed })
            } else {
                sec
            }
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun addInstantTicket(
        sectionName: String,
        title: String,
        notes: String = "",
        priority: Priority = Priority.PENDING
    ): Ticket? = fileMutex.withLock {
        val cleanTitle = MarkdownParser.sanitizeTicketTitle(title).ifBlank { return@withLock null }
        val cleanNotes = notes.replace(Regex("[\r\n]+"), " ").trim()
        val targetName = sectionName.trim().ifBlank { UNCLASSIFIED_SECTION_NAME }
        val current = _board.value
        val existingSection = current.sections.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
        val existingIds = current.sections.asSequence().flatMap { it.tickets.asSequence() }.map { it.id }.toSet()
        var nextId: String
        do {
            nextId = "t_" + java.util.UUID.randomUUID().toString().replace("-", "").take(4)
        } while (nextId in existingIds)
        val newTicket = Ticket(
            id = nextId,
            title = cleanTitle,
            priority = priority,
            notes = cleanNotes
        )
        val updatedSections = if (existingSection != null) {
            current.sections.map { sec ->
                if (sec.name.equals(existingSection.name, ignoreCase = true)) {
                    sec.copy(tickets = listOf(newTicket) + sec.tickets)
                } else {
                    sec
                }
            }
        } else {
            current.sections + BoardSection(name = targetName, tickets = listOf(newTicket))
        }
        writeBoard(current.copy(sections = updatedSections), sortTickets = true)
        newTicket
    }

    suspend fun updateTicketInline(
        ticketId: String,
        newTitle: String,
        newNotes: String,
        newPriority: Priority? = null
    ) {
        val cleanTitle = MarkdownParser.sanitizeTicketTitle(newTitle).ifBlank { return }
        val cleanNotes = newNotes.replace(Regex("[\r\n]+"), " ").trim()
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) {
                    t.copy(
                        title = cleanTitle,
                        notes = cleanNotes,
                        priority = newPriority ?: t.priority
                    )
                } else {
                    t
                }
            }
            sec.copy(tickets = MarkdownParser.sortSectionTickets(updatedTickets))
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun updateTicketSchedule(ticketId: String, deadline: String?, time: String? = null, reminderHours: Int) {
        val cleanDeadline = deadline?.trim()?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
        val cleanTime = TicketScheduleHelper.normalizeTypedTime(time)
        val cleanReminder = if (cleanDeadline == null && cleanTime == null) {
            0
        } else if (reminderHours in listOf(0, 15, 30, 60, 120, 1440)) {
            reminderHours
        } else {
            30
        }
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) {
                    t.copy(
                        deadline = cleanDeadline,
                        time = cleanTime,
                        reminderHours = cleanReminder
                    )
                } else {
                    t
                }
            }
            sec.copy(tickets = MarkdownParser.sortSectionTickets(updatedTickets))
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun addTicketSubTodo(ticketId: String, text: String) {
        val clean = MarkdownParser.sanitizeSubTodoText(text).ifBlank { return }
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) {
                    val nextId = "${t.id}_st_${t.subTodos.size}_${System.currentTimeMillis()}"
                    t.copy(subTodos = t.subTodos + TicketSubTodo(id = nextId, text = clean, done = false))
                } else {
                    t
                }
            }
            sec.copy(tickets = updatedTickets)
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun toggleTicketSubTodo(ticketId: String, subTodoId: String, done: Boolean) {
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) {
                    t.copy(subTodos = t.subTodos.map { if (it.id == subTodoId) it.copy(done = done) else it })
                } else {
                    t
                }
            }
            sec.copy(tickets = updatedTickets)
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun removeTicketSubTodo(ticketId: String, subTodoId: String) {
        val current = _board.value
        val updatedSections = current.sections.map { sec ->
            val updatedTickets = sec.tickets.map { t ->
                if (t.id == ticketId) {
                    t.copy(subTodos = t.subTodos.filterNot { it.id == subTodoId })
                } else {
                    t
                }
            }
            sec.copy(tickets = updatedTickets)
        }
        saveBoard(current.copy(sections = updatedSections))
    }

    suspend fun importClassroomFeed(
        feed: ClassroomFeed,
        workMap: Map<String, ClassroomWork> = emptyMap()
    ): Int = fileMutex.withLock {
        val current = _board.value
        val existingIds = current.sections
            .asSequence()
            .flatMap { it.tickets.asSequence() }
            .map { it.id }
            .toSet()

        val courseNames = feed.courses.associate { it.id to it.name }
        val now = Instant.now()
        val zone = ZoneId.systemDefault()

        val toAdd = feed.assignments
            .filterNot { it.submitted }
            .mapNotNull { assignment ->
                val ticket = buildClassroomTicket(
                    assignment = assignment,
                    courseName = courseNames[assignment.courseId].orEmpty(),
                    work = workMap[assignment.key],
                    now = now,
                    zone = zone
                )
                if (ticket.id in existingIds) null else ticket
            }

        if (toAdd.isEmpty()) return@withLock 0

        val currentSettings = settingsRepository.getSnapshot()
        if (currentSettings.sections.none { it.name.equals(CLASSROOM_SECTION_NAME, ignoreCase = true) }) {
            settingsRepository.updateSections(
                currentSettings.sections + SectionRuleConfig(
                    name = CLASSROOM_SECTION_NAME,
                    description = "Atividades, trabalhos e prazos importados do Google Classroom."
                )
            )
        }

        val hasClassroomSection = current.sections.any { it.name.equals(CLASSROOM_SECTION_NAME, ignoreCase = true) }
        val updatedSections = if (hasClassroomSection) {
            current.sections.map { sec ->
                if (sec.name.equals(CLASSROOM_SECTION_NAME, ignoreCase = true)) {
                    sec.copy(tickets = sec.tickets + toAdd)
                } else {
                    sec
                }
            }
        } else {
            current.sections + BoardSection(name = CLASSROOM_SECTION_NAME, tickets = toAdd)
        }

        writeBoard(current.copy(sections = updatedSections), sortTickets = true)
        toAdd.size
    }

    suspend fun syncConfiguredSectionsToBoard(sections: List<SectionRuleConfig>) {
        val current = _board.value
        val merged = alignBoardWithConfiguredSections(current, sections.map { it.name })
        saveBoard(merged)
    }

    private fun alignBoardWithConfiguredSections(
        current: MarkdownBoard,
        configuredNames: List<String>
    ): MarkdownBoard {
        val safeNames = configuredNames.ifEmpty { listOf("Geral") }
        val existingByLower = current.sections.associateBy { it.name.lowercase() }
        val merged = mutableListOf<BoardSection>()

        for (name in safeNames) {
            val found = existingByLower[name.lowercase()]
            if (found != null) {
                merged.add(found.copy(name = name))
            } else {
                merged.add(BoardSection(name = name))
            }
        }
        // Mantém seções extras somente se tiverem tickets ou linhas livres (remove abas antigas vazias)
        for (sec in current.sections) {
            val alreadyIncluded = merged.any { it.name.equals(sec.name, ignoreCase = true) }
            if (!alreadyIncluded && (sec.tickets.isNotEmpty() || sec.freeformLines.isNotEmpty())) {
                merged.add(sec)
            }
        }
        return current.copy(sections = merged)
    }

    private fun readExternalSafFile(treeUriString: String): String? {
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return null
            val doc = dir.findFile(BOARD_FILENAME) ?: return null
            context.contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
    }

    private fun writeExternalSafFile(treeUriString: String, content: String) {
        runCatching {
            val treeUri = Uri.parse(treeUriString)
            val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return
            val doc = dir.findFile(BOARD_FILENAME)
                ?: dir.createFile("text/markdown", BOARD_FILENAME)
                ?: return
            context.contentResolver.openOutputStream(doc.uri, "wt")?.bufferedWriter()?.use {
                it.write(content)
            }
        }
    }
}
