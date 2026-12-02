package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.PatchOutcome
import com.aragao.vab.core.markdown.SectionRuleConfig
import com.aragao.vab.core.markdown.Ticket
import com.aragao.vab.core.markdown.TicketOperation
import java.time.LocalDate
import java.time.LocalTime

internal data class TaskInferenceInput(val system: String, val user: String, val grammar: String) {
    companion object {
        private val complete = Regex(
            """(?iu)^(?:j[aá]\s+)?(?:terminei|conclu[ií]|finalizei|j[aá]\s+fiz|marc(?:ar|a|e)\s+como\s+feit[oa]|dar\s+baixa(?:\s+n[oa])?)\b\s+(.+)$"""
        )
        private val reschedule = Regex(
            """(?iu)^(?:(?:quero|preciso|por\s+favor)\s+)?(?:remarc(?:ar|a|e)|adi(?:ar|a|e)|mud(?:ar|a|e)\s+o\s+prazo\s+d[eo])\s+(.+)$"""
        )
        private val casualReschedule = Regex(
            """(?iu)^(?:jog(?:ar|a|ue)|pass(?:ar|a|e)|mud(?:ar|a|e)|empurr(?:ar|a|e)|deix(?:ar|a|e))\s+(?:(.+?)\s+)?(?:para|pr[ao]|pras)\s+(.+)$"""
        )
        private val editTicket = Regex(
            """(?iu)^(?:(?:quero|preciso|por\s+favor)\s+)?(?:atualiz(?:ar|a|e)|edit(?:ar|a|e))\s+(?:[oa]\s+(?:ticket|tarefa)\s+)?(.+)$"""
        )
        private val scheduleStart = Regex(
            """(?iu)(?:^|\s+)(?:(?:para|pr[ao]|at[eé]|na|no|pras)\s+)?(?=(?:segunda|ter[cç]a|quarta|quinta|sexta|s[aá]bado|domingo|hoje|amanh[aã]|depois\s+de\s+amanh[aã]|(?:em|daqui(?:\s+a)?)\s+(?:meia\s+hora|(?:um|uma|dois|duas|tr[eê]s|quatro|cinco|seis|sete|oito|nove|dez|quinze|vinte|trinta|\d{1,3})\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\b)|[aà]s\s+\d|20\d{2}-\d{2}-\d{2}|\d{1,2}(?:[:h/]\d{0,2}|\s*(?:am|pm)\b))\b)"""
        )

        fun resolveDecision(
            input: String,
            board: MarkdownBoard,
            sections: List<SectionRuleConfig>,
            today: LocalDate,
            payload: DecisionPayload,
            history: List<String> = emptyList(),
            now: LocalTime = LocalTime.now()
        ): TaskDecision {
            val cleanedInput = VoiceDraftPolicy.cleanAsrTranscript(input)
            val current = BoardPatchEngine.stripCancelledSelfCorrection(cleanedInput)
            val clauses = BoardPatchEngine.splitCompoundClauses(current)
            val memory = TaskMemory(history)
            val repaired = BoardPatchEngine.rescueFalseInvalidIfNeeded(cleanedInput, payload, sections, today, board)
            if (BoardPatchEngine.isDismissedCapture(cleanedInput)) return TaskDecision(repaired)
            val open = board.openTicketsWithSection().associate { (section, ticket) -> ticket.id to (section to ticket) }
            val proposed = repaired.operations.withIndex().groupBy { (index, operation) ->
                clauses.singleOrNull() ?: BoardPatchEngine.resolveClauseForOperation(
                    operation.title ?: open[operation.target_id]?.second?.title.orEmpty(),
                    index, clauses, current
                )
            }
            val operations = mutableListOf<TicketOperation>()
            val sources = mutableMapOf<Int, String>()
            val reviews = mutableListOf<TaskReview>()
            var missingTarget = false

            fun add(operation: TicketOperation, source: String, matches: List<Pair<String, Ticket>>) {
                val index = operations.size
                sources[index] = source
                if (matches.isNotEmpty() && (operation.op == "create" || matches.size > 1)) {
                    reviews += TaskReview(index, matches.map { (section, ticket) -> TaskReviewCandidate(section, ticket) })
                }
                operations += if (operation.op != "create") operation.copy(target_id = matches.singleOrNull()?.second?.id)
                    else operation
            }

            for (clause in clauses.distinct()) {
                val relative = BoardPatchEngine.extractRelativeScheduleFromText(clause, today, now)
                val date = BoardPatchEngine.extractExplicitDeadlineFromText(clause, today) ?: relative?.first
                val time = BoardPatchEngine.extractExplicitTimeFromText(clause) ?: relative?.second
                val completion = complete.matchEntire(clause)?.groupValues?.get(1)
                val shift = reschedule.matchEntire(clause)?.groupValues?.get(1)
                    ?: casualReschedule.matchEntire(clause)?.takeIf { match ->
                        val schedule = match.groupValues[2]
                        BoardPatchEngine.extractExplicitDeadlineFromText(schedule, today) != null ||
                            BoardPatchEngine.extractExplicitTimeFromText(schedule) != null ||
                            BoardPatchEngine.extractRelativeScheduleFromText(schedule, today, now) != null
                    }?.groupValues?.get(1)
                val exactEdit = when {
                    completion != null -> "complete" to completion
                    shift != null && (date != null || time != null) -> "update" to shift
                    else -> null
                }
                if (exactEdit != null) {
                    val (op, target) = exactEdit
                    val matches = memory.editTargets(withoutSchedule(target), board)
                    if (matches.isEmpty()) missingTarget = true
                    else add(TicketOperation(op = op, deadline = date, time = time), clause, matches)
                    continue
                }
                val modelOperations = proposed[clause].orEmpty().map { it.value }.distinct()
                val hasExplicitEditIntent = PromptBuilder.isExistingTicketEditOrCompleteIntent(clause) ||
                    editTicket.matches(clause) || casualReschedule.matches(clause)
                val clauseOperations = if (
                    (BoardPatchEngine.isNewTaskRequest(clause) || !hasExplicitEditIntent) &&
                    !editTicket.matches(clause) &&
                    modelOperations.any { it.op != "create" }
                ) {
                    modelOperations.filter { it.op == "create" }.ifEmpty {
                        BoardPatchEngine.buildDecisionFromClauses(listOf(clause), sections, today).operations
                    }
                } else {
                    modelOperations
                }
                val createdTasks = mutableSetOf<Triple<Set<String>, String?, String?>>()
                for (operation in clauseOperations) {
                    if (operation.op == "create") {
                        val title = operation.title?.takeIf(String::isNotBlank) ?: continue
                        if (BoardPatchEngine.isMetaCommandOnlyTitle(title)) continue
                        val anchoredTitle = withoutSchedule(BoardPatchEngine.anchorTitleToWhisperInput(title, clause))
                        if (BoardPatchEngine.isMetaCommandOnlyTitle(anchoredTitle)) continue
                        val identity = Triple(TaskMemory.identityTerms(anchoredTitle), date ?: operation.deadline, time ?: operation.time)
                        if (!createdTasks.add(identity)) continue
                        val duplicates = memory.possibleDuplicates(anchoredTitle, board)
                        add(operation, clause, duplicates)
                    } else if (operation.op == "update" || operation.op == "complete") {
                        val target = editTicket.matchEntire(clause)?.groupValues?.get(1) ?: clause
                        val matches = memory.editTargets(withoutSchedule(target), board)
                        if (matches.isEmpty()) missingTarget = true
                        else add(operation, clause, matches)
                    }
                }
            }
            val decision = when {
                missingTarget -> repaired.copy(
                    status = "INVALIDO", invalid_reason = "Informe o nome da tarefa que você quer alterar.",
                    operations = emptyList()
                )
                operations.isNotEmpty() -> repaired.copy(status = "VALIDO", invalid_reason = null, operations = operations)
                else -> repaired.copy(operations = emptyList())
            }
            return if (decision.isValidDecision) TaskDecision(decision, sources, reviews) else TaskDecision(decision)
        }

        private fun withoutSchedule(text: String): String =
            text.substring(0, scheduleStart.find(text)?.range?.first ?: text.length).trim()

        fun applyDecision(
            board: MarkdownBoard, plan: TaskDecision, sections: List<SectionRuleConfig>,
            input: String, today: LocalDate, now: LocalTime
        ): PatchOutcome {
            check(plan.reviews.isEmpty())
            return BoardPatchEngine.applyDecision(board, plan.payload, sections, input, today, now, plan.sources)
        }

        fun manualCreate(operation: TicketOperation, board: MarkdownBoard, history: List<String>): TaskDecision {
            val matches = TaskMemory(history).possibleDuplicates(operation.title.orEmpty(), board)
            val reviews = if (matches.isEmpty()) emptyList() else listOf(
                TaskReview(0, matches.map { (section, ticket) -> TaskReviewCandidate(section, ticket) })
            )
            return TaskDecision(DecisionPayload(operations = listOf(operation)), reviews = reviews)
        }

        fun prepare(
            input: String,
            board: MarkdownBoard,
            sections: List<SectionRuleConfig>,
            personal: String,
            memories: List<String>,
            history: List<String>,
            today: LocalDate,
            now: LocalTime
        ): TaskInferenceInput {
            val cleanedInput = VoiceDraftPolicy.cleanAsrTranscript(input)
            val current = BoardPatchEngine.stripCancelledSelfCorrection(cleanedInput)
            val context = TaskMemory(history).context(current, board, memories)
            val clauses = BoardPatchEngine.splitCompoundClauses(current)
            val hasExtraActionVerb = Regex(
                """(?iu)\b(?:tamb[eé]m|e\s+(?:comprar|pagar|estudar|fazer|ir|ligar|mandar|enviar|levar|entregar|marcar|revisar|lavar|limpar|buscar|pegar|ler|ver|terminar|concluir|remarcar|adiar))\b"""
            ).containsMatchIn(current)
            val maxOps = if (clauses.size == 1 && !hasExtraActionVerb) 1 else (clauses.size + 1).coerceIn(2, 6)
            val relativeSchedule = if (maxOps == 1) {
                BoardPatchEngine.extractRelativeScheduleFromText(current, today, now)
            } else {
                null
            }
            val detectedTime = if (maxOps == 1) {
                BoardPatchEngine.extractExplicitTimeFromText(current) ?: relativeSchedule?.second
            } else {
                null
            }
            val detectedDate = if (maxOps == 1) {
                BoardPatchEngine.extractExplicitDeadlineFromText(current, today)
                    ?: relativeSchedule?.first
                    ?: detectedTime?.let { hhmm ->
                        if (!BoardPatchEngine.hasExplicitDateReference(current)) {
                            val parsed = runCatching { LocalTime.parse(hhmm) }.getOrNull()
                            if (parsed != null && !parsed.isAfter(now)) today.plusDays(1).toString() else today.toString()
                        } else null
                    }
            } else {
                null
            }
            return TaskInferenceInput(
                system = PromptBuilder.buildSystemPrompt(
                    sections = sections,
                    userPersonalContext = personal,
                    today = today,
                    nowTime = now,
                    buddyMemories = context.facts,
                    hasExistingCandidates = context.tickets.isNotEmpty() || context.history.isNotEmpty()
                ),
                user = PromptBuilder.buildTaskUserPrompt(current, context, detectedDate, detectedTime),
                grammar = GbnfGrammarBuilder.build(
                    sectionNames = sections.map { it.name },
                    openTicketIds = context.tickets.map { it.second.id },
                    maxOperations = maxOps
                )
            )
        }
    }
}
