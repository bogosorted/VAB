package com.aragao.vab.core.markdown

import com.aragao.vab.core.classroom.ClassroomFeed
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
enum class Priority(val rank: Int, val label: String) {
    PENDING(0, "P?"),
    P1(1, "P1"),
    P2(2, "P2"),
    P3(3, "P3");

    companion object {
        fun fromString(raw: String?): Priority = when (raw?.trim()?.uppercase()) {
            "P?", "PENDING" -> PENDING
            "P1" -> P1
            "P3" -> P3
            else -> P2
        }
    }
}

@Serializable
data class SectionRuleConfig(
    val name: String,
    val description: String
)

@Serializable
data class TicketSubTodo(
    val id: String,
    val text: String,
    val done: Boolean = false
)

@Serializable
data class Ticket(
    val id: String,
    val title: String,
    val priority: Priority = Priority.P2,
    val completed: Boolean = false,
    val deadline: String? = null,
    val time: String? = null,
    val reminderHours: Int = 0,
    val notes: String = "",
    val subTodos: List<TicketSubTodo> = emptyList()
)

data class BoardSection(
    val name: String,
    val tickets: List<Ticket> = emptyList(),
    val freeformLines: List<String> = emptyList()
)

data class MarkdownBoard(
    val preambleLines: List<String> = emptyList(),
    val sections: List<BoardSection> = emptyList()
) {
    fun openTicketsWithSection(): List<Pair<String, Ticket>> {
        return sections.flatMap { sec ->
            sec.tickets.filter { !it.completed }.map { ticket -> sec.name to ticket }
        }
    }

    fun hasUrgentDueOrOverdueP1(todayIso: String): Boolean {
        return sections.any { sec ->
            sec.tickets.any { ticket ->
                !ticket.completed &&
                    ticket.priority == Priority.P1 &&
                    (ticket.deadline == null || ticket.deadline <= todayIso)
            }
        }
    }
}

@Serializable
data class DecisionPayload(
    val reasoning: String = "",
    val memory_update: String? = null,
    val status: String = "VALIDO",
    val invalid_reason: String? = null,
    val operations: List<TicketOperation> = emptyList()
) {
    val isValidDecision: Boolean
        get() = !status.trim().equals("INVALIDO", ignoreCase = true)
}

@Serializable
data class TicketOperation(
    val op: String, // "create", "update", "complete"
    val section: String? = null,
    val priority: String? = null,
    val title: String? = null,
    val deadline: String? = null,
    val time: String? = null,
    val reminder_hours: Int? = null,
    val notes: String? = null,
    val target_id: String? = null
)

data class ReminderTrigger(
    val scheduleKey: String,
    val isExactTime: Boolean,
    val title: String,
    val body: String,
    val notificationIdSalt: Int
)

object ReminderScheduleEvaluator {
    private const val EXACT_WINDOW_MS = 10 * 60_000L
    private val hhmmFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun formatReminderChipLabel(minutesBefore: Int): String = when {
        minutesBefore <= 0 -> "Sem aviso"
        minutesBefore % 1440 == 0 -> "${minutesBefore / 1440}d antes"
        minutesBefore % 60 == 0 -> "${minutesBefore / 60}h antes"
        else -> "${minutesBefore}m antes"
    }

    fun isPastSchedule(ticket: Ticket, now: LocalDateTime): Boolean {
        if (ticket.completed) return false
        if (ticket.deadline == null && ticket.time == null) return false
        val parsedDate = ticket.deadline?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val parsedTime = ticket.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        return when {
            parsedDate != null && parsedTime != null -> LocalDateTime.of(parsedDate, parsedTime).isBefore(now)
            parsedDate != null -> parsedDate.isBefore(now.toLocalDate())
            parsedTime != null -> parsedTime.isBefore(now.toLocalTime())
            else -> false
        }
    }

    fun evaluateDueReminders(
        openTickets: List<Pair<String, Ticket>>,
        nowMs: Long,
        today: LocalDate,
        zone: ZoneId,
        alreadyNotifiedKeys: Set<String>,
        defaultReminderTime: LocalTime = LocalTime.of(9, 0)
    ): List<ReminderTrigger> {
        val due = mutableListOf<ReminderTrigger>()
        for ((secName, ticket) in openTickets) {
            if (ticket.deadline == null && ticket.time == null) continue

            val eventDate = ticket.deadline?.let {
                runCatching { LocalDate.parse(it) }.getOrNull()
            } ?: today
            val eventTime = ticket.time?.let {
                runCatching { LocalTime.parse(it) }.getOrNull()
            } ?: defaultReminderTime

            val eventEpochMs = LocalDateTime.of(eventDate, eventTime)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()

            val baseKey = "${ticket.id}_${ticket.deadline}_${ticket.time}_${ticket.reminderHours}"
            val timeStr = eventTime.format(hhmmFormatter)
            val datePrefix = ticket.deadline?.let { " • $it" }.orEmpty()
            val bodyText = "$secName • [${ticket.priority.label}]$datePrefix • $timeStr"

            // 1) Aviso antecipado (ex: 30m antes)
            if (ticket.reminderHours > 0) {
                val leadMs = ticket.reminderHours * 60_000L
                val preTriggerEpochMs = eventEpochMs - leadMs
                val preKey = "${baseKey}_pre"
                if (nowMs in preTriggerEpochMs until eventEpochMs && preKey !in alreadyNotifiedKeys) {
                    val leadLabel = formatReminderChipLabel(ticket.reminderHours)
                    due.add(
                        ReminderTrigger(
                            scheduleKey = preKey,
                            isExactTime = false,
                            title = "Em $leadLabel: ${ticket.title}",
                            body = bodyText,
                            notificationIdSalt = 0
                        )
                    )
                }
            }

            // 2) Aviso na hora exata X (dispara sempre no horário X, mesmo se já avisou 30m antes)
            val exactKey = "${baseKey}_exact"
            if (nowMs in eventEpochMs..(eventEpochMs + EXACT_WINDOW_MS) && exactKey !in alreadyNotifiedKeys) {
                due.add(
                    ReminderTrigger(
                        scheduleKey = exactKey,
                        isExactTime = true,
                        title = "Agora ($timeStr): ${ticket.title}",
                        body = bodyText,
                        notificationIdSalt = 1
                    )
                )
            }
        }
        return due
    }

    fun evaluatePreferredSlotReminders(
        openTickets: List<Pair<String, Ticket>>,
        nowMs: Long,
        today: LocalDate,
        zone: ZoneId,
        preferredDays: Set<Int>,
        preferredTimes: List<String>,
        alreadyNotifiedKeys: Set<String>
    ): List<ReminderTrigger> {
        if (openTickets.isEmpty() || preferredTimes.isEmpty()) return emptyList()
        val activeDays = if (preferredDays.isEmpty()) (1..7).toSet() else preferredDays
        if (today.dayOfWeek.value !in activeDays) return emptyList()

        val sortedOpen = TicketScheduleHelper.sortTaggedByDate(openTickets, today.toString())
        val topTitles = sortedOpen.take(3).joinToString(" • ") { (_, t) -> "[${t.priority.label}] ${t.title}" }
        val count = sortedOpen.size
        val due = mutableListOf<ReminderTrigger>()

        for (rawTime in preferredTimes) {
            val slotTime = runCatching { LocalTime.parse(rawTime) }.getOrNull() ?: continue
            val slotMs = LocalDateTime.of(today, slotTime).atZone(zone).toInstant().toEpochMilli()
            val slotKey = "preferred_slot_${today}_${rawTime}"
            if (nowMs in slotMs..(slotMs + EXACT_WINDOW_MS) && slotKey !in alreadyNotifiedKeys) {
                due.add(
                    ReminderTrigger(
                        scheduleKey = slotKey,
                        isExactTime = true,
                        title = "Hora livre ($rawTime) • $count ${if (count == 1) "tarefa aberta" else "tarefas abertas"}",
                        body = topTitles,
                        notificationIdSalt = 21
                    )
                )
            }
        }
        return due
    }

    fun evaluateDueClassroomReminders(
        feed: ClassroomFeed?,
        nowMs: Long,
        zone: ZoneId,
        alreadyNotifiedKeys: Set<String>
    ): List<ReminderTrigger> {
        if (feed == null || feed.assignments.isEmpty()) return emptyList()
        val courseNames = feed.courses.associate { it.id to it.name }
        val due = mutableListOf<ReminderTrigger>()
        val oneHourMs = 60 * 60_000L
        val oneDayMs = 24 * 60 * 60_000L

        for (assignment in feed.assignments) {
            if (assignment.submitted) continue
            val dueEpochSec = assignment.dueEpochSeconds ?: continue
            val dueMs = dueEpochSec * 1000L
            val courseName = courseNames[assignment.courseId].orEmpty().ifBlank { "Classroom" }
            val dueLocal = Instant.ofEpochSecond(dueEpochSec).atZone(zone)
            val timeStr = dueLocal.toLocalTime().format(hhmmFormatter)
            val dateStr = dueLocal.toLocalDate().toString()
            val body = "$courseName • Entrega $dateStr às $timeStr"
            val baseKey = "classroom_${assignment.key}_$dueEpochSec"

            // 1) Aviso 24h antes (entre 24h e 1h antes do prazo)
            val dayKey = "${baseKey}_24h"
            if (nowMs in (dueMs - oneDayMs) until (dueMs - oneHourMs) && dayKey !in alreadyNotifiedKeys) {
                due.add(
                    ReminderTrigger(
                        scheduleKey = dayKey,
                        isExactTime = false,
                        title = "Classroom • Falta menos de 1 dia: ${assignment.title}",
                        body = body,
                        notificationIdSalt = 10
                    )
                )
            }

            // 2) Aviso 1h antes
            val hourKey = "${baseKey}_1h"
            if (nowMs in (dueMs - oneHourMs) until dueMs && hourKey !in alreadyNotifiedKeys) {
                due.add(
                    ReminderTrigger(
                        scheduleKey = hourKey,
                        isExactTime = false,
                        title = "Classroom • Entrega em 1h: ${assignment.title}",
                        body = body,
                        notificationIdSalt = 11
                    )
                )
            }

            // 3) Aviso no horário exato da entrega (janela de 10 min)
            val exactKey = "${baseKey}_exact"
            if (nowMs in dueMs..(dueMs + EXACT_WINDOW_MS) && exactKey !in alreadyNotifiedKeys) {
                due.add(
                    ReminderTrigger(
                        scheduleKey = exactKey,
                        isExactTime = true,
                        title = "Classroom • Prazo agora ($timeStr): ${assignment.title}",
                        body = body,
                        notificationIdSalt = 12
                    )
                )
            }
        }
        return due
    }
}

object TicketScheduleHelper {

    fun sortByDate(tickets: List<Ticket>, todayIso: String): List<Ticket> {
        return tickets.withIndex()
            .sortedWith(
                compareBy<IndexedValue<Ticket>>(
                    { it.value.completed },
                    { it.value.priority != Priority.PENDING },
                    { it.value.deadline == null && it.value.time == null },
                    { it.value.deadline ?: if (it.value.time != null) todayIso else "9999-99-99" },
                    { it.value.time ?: "99:99" },
                    { it.value.priority.rank },
                    { it.index }
                )
            )
            .map { it.value }
    }

    fun sortTaggedByDate(entries: List<Pair<String, Ticket>>, todayIso: String): List<Pair<String, Ticket>> {
        return entries.withIndex()
            .sortedWith(
                compareBy<IndexedValue<Pair<String, Ticket>>>(
                    { it.value.second.completed },
                    { it.value.second.priority != Priority.PENDING },
                    { it.value.second.deadline == null && it.value.second.time == null },
                    { it.value.second.deadline ?: if (it.value.second.time != null) todayIso else "9999-99-99" },
                    { it.value.second.time ?: "99:99" },
                    { it.value.second.priority.rank },
                    { it.index }
                )
            )
            .map { it.value }
    }

    fun formatNaturalDate(date: LocalDate, today: LocalDate): String {
        val days = java.time.temporal.ChronoUnit.DAYS.between(today, date)
        val weekday = when (date.dayOfWeek) {
            java.time.DayOfWeek.MONDAY -> "Segunda"
            java.time.DayOfWeek.TUESDAY -> "Terça"
            java.time.DayOfWeek.WEDNESDAY -> "Quarta"
            java.time.DayOfWeek.THURSDAY -> "Quinta"
            java.time.DayOfWeek.FRIDAY -> "Sexta"
            java.time.DayOfWeek.SATURDAY -> "Sábado"
            java.time.DayOfWeek.SUNDAY -> "Domingo"
        }
        val nextPrefix = when (date.dayOfWeek) {
            java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY -> "Próximo"
            else -> "Próxima"
        }
        return when {
            days == -1L -> "Ontem"
            days == 0L -> "Hoje"
            days == 1L -> "Amanhã"
            days in 2L..6L -> weekday
            days in 7L..13L -> "$nextPrefix $weekday"
            date.year == today.year -> "%02d/%02d".format(date.dayOfMonth, date.monthValue)
            else -> "%02d/%02d/%02d".format(date.dayOfMonth, date.monthValue, date.year % 100)
        }
    }

    fun formatCompactSchedule(ticket: Ticket, today: LocalDate): String? {
        val dateLabel = ticket.deadline?.let { raw ->
            val parsed = runCatching { LocalDate.parse(raw) }.getOrNull()
            if (parsed != null) formatNaturalDate(parsed, today) else raw
        }
        val timeLabel = ticket.time?.takeIf { it.isNotBlank() }
        return when {
            dateLabel != null && timeLabel != null -> "$dateLabel $timeLabel"
            dateLabel != null -> dateLabel
            timeLabel != null -> timeLabel
            else -> null
        }
    }

    fun normalizeTypedTime(raw: String?): String? {
        val s = raw?.trim()?.lowercase()?.ifEmpty { return null } ?: return null
        val match = Regex("""^([01]?\d|2[0-3])(?:[:h.]([0-5]?\d))?h?$""").matchEntire(s) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return "%02d:%02d".format(h, m)
    }
}
