package com.aragao.vab.core.classroom

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@Serializable
data class ClassroomAccount(val id: String, val email: String)

@Serializable
data class ClassroomCourse(val id: String, val name: String)

@Serializable
data class ClassroomMaterial(val title: String, val url: String? = null)

@Serializable
data class ClassroomAssignment(
    val courseId: String,
    val id: String,
    val title: String,
    val instructions: String = "",
    val materials: List<ClassroomMaterial> = emptyList(),
    val choices: List<String> = emptyList(),
    val url: String? = null,
    val dueEpochSeconds: Long? = null,
    val submissionState: String? = null
) {
    val key: String get() = "$courseId:$id"
    val due: Instant? get() = dueEpochSeconds?.let(Instant::ofEpochSecond)
    val submitted: Boolean get() = submissionState == "TURNED_IN" || submissionState == "RETURNED"
}

@Serializable
data class ClassroomFeed(
    val account: ClassroomAccount,
    val courses: List<ClassroomCourse>,
    val assignments: List<ClassroomAssignment>,
    val syncedAtMillis: Long
)

@Serializable
data class ClassroomTodo(val id: String, val text: String, val done: Boolean = false)

@Serializable
data class ClassroomWork(
    val notes: String = "",
    val todos: List<ClassroomTodo> = emptyList(),
    val priority: String? = null,
    val doneLocally: Boolean = false
)

enum class ClassroomDeadlineGroup {
    OVERDUE, TODAY, UPCOMING, NO_DUE_DATE, SUBMITTED
}

internal fun classroomDueInstant(
    year: Int,
    month: Int,
    day: Int,
    hours: Int?,
    minutes: Int?,
    seconds: Int?
): Instant = LocalDate.of(year, month, day)
    .atTime(LocalTime.of(hours ?: 23, minutes ?: 59, seconds ?: 0))
    .toInstant(ZoneOffset.UTC)

fun classroomAgenda(
    assignments: List<ClassroomAssignment>,
    now: Instant,
    zone: ZoneId
): Map<ClassroomDeadlineGroup, List<ClassroomAssignment>> {
    val today = now.atZone(zone).toLocalDate()
    val groups = assignments.groupBy { assignment ->
        val due = assignment.due
        when {
            assignment.submitted -> ClassroomDeadlineGroup.SUBMITTED
            due == null -> ClassroomDeadlineGroup.NO_DUE_DATE
            !due.isAfter(now) -> ClassroomDeadlineGroup.OVERDUE
            due.atZone(zone).toLocalDate() == today -> ClassroomDeadlineGroup.TODAY
            else -> ClassroomDeadlineGroup.UPCOMING
        }
    }
    val byDue = compareBy<ClassroomAssignment> { it.dueEpochSeconds ?: Long.MAX_VALUE }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
    return ClassroomDeadlineGroup.entries.mapNotNull { group ->
        groups[group]?.let { group to it.sortedWith(byDue) }
    }.toMap()
}

/**
 * Ordem da aba Classroom no quadro principal:
 * 1) Sem data prevista primeiro;
 * 2) Hoje e próximas em ordem cronológica crescente;
 * 3) Atrasadas por último (em ordem cronológica crescente).
 * Ignora atividades já entregues/devolvidas.
 */
fun classroomTabOrdered(
    assignments: List<ClassroomAssignment>,
    now: Instant,
    zone: ZoneId,
    doneKeys: Set<String> = emptySet()
): List<Pair<ClassroomDeadlineGroup, ClassroomAssignment>> {
    val grouped = classroomAgenda(assignments, now, zone)
    val order = listOf(
        ClassroomDeadlineGroup.NO_DUE_DATE,
        ClassroomDeadlineGroup.TODAY,
        ClassroomDeadlineGroup.UPCOMING,
        ClassroomDeadlineGroup.OVERDUE
    )
    val all = order.flatMap { group ->
        grouped[group].orEmpty().map { assignment -> group to assignment }
    }
    val (done, open) = all.partition { (_, assignment) -> assignment.key in doneKeys }
    return open + done
}
