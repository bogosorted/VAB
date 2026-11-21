package com.aragao.vab.core.markdown

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
enum class Priority(val rank: Int) {
    P1(1),
    P2(2),
    P3(3);

    companion object {
        fun fromString(raw: String?): Priority = when (raw?.trim()?.uppercase()) {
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
data class Ticket(
    val id: String,
    val title: String,
    val priority: Priority = Priority.P2,
    val completed: Boolean = false,
    val deadline: String? = null,
    val time: String? = null,
    val reminderHours: Int = 0,
    val notes: String = ""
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

    fun evaluateDueReminders(
        openTickets: List<Pair<String, Ticket>>,
        nowMs: Long,
        today: LocalDate,
        zone: ZoneId,
        alreadyNotifiedKeys: Set<String>
    ): List<ReminderTrigger> {
        val due = mutableListOf<ReminderTrigger>()
        for ((secName, ticket) in openTickets) {
            if (ticket.deadline == null && ticket.time == null) continue

            val eventDate = ticket.deadline?.let {
                runCatching { LocalDate.parse(it) }.getOrNull()
            } ?: today
            val eventTime = ticket.time?.let {
                runCatching { LocalTime.parse(it) }.getOrNull()
            } ?: LocalTime.of(9, 0)

            val eventEpochMs = LocalDateTime.of(eventDate, eventTime)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()

            val baseKey = "${ticket.id}_${ticket.deadline}_${ticket.time}_${ticket.reminderHours}"
            val timeStr = eventTime.format(hhmmFormatter)
            val datePrefix = ticket.deadline?.let { " • $it" }.orEmpty()
            val bodyText = "$secName • [${ticket.priority.name}]$datePrefix • $timeStr"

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
}
