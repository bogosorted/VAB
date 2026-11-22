package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.Ticket
import kotlinx.serialization.Serializable

@Serializable
internal data class TaskDecision(
    val payload: DecisionPayload,
    val sources: Map<Int, String> = emptyMap(),
    val reviews: List<TaskReview> = emptyList()
) {
    fun select(targetId: String?): TaskDecision? {
        val review = reviews.firstOrNull() ?: return null
        val operation = payload.operations[review.operationIndex]
        val selected = if (targetId == null) {
            operation.takeIf { it.op == "create" } ?: return null
        } else {
            if (review.candidates.none { it.ticket.id == targetId }) return null
            operation.copy(
                op = if (operation.op == "create") "update" else operation.op,
                target_id = targetId,
                title = null,
                section = if (operation.op == "create") null else operation.section,
                priority = if (operation.op == "create") null else operation.priority,
                reminder_hours = if (operation.op == "create") null else operation.reminder_hours,
                notes = if (operation.op == "create") null else operation.notes
            )
        }
        return copy(
            payload = payload.copy(operations = payload.operations.toMutableList().apply {
                this[review.operationIndex] = selected
            }),
            reviews = reviews.drop(1)
        )
    }
}

@Serializable
internal data class TaskReview(val operationIndex: Int, val candidates: List<TaskReviewCandidate>)

@Serializable
internal data class TaskReviewCandidate(val section: String, val ticket: Ticket)
