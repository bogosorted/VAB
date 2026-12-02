package com.aragao.vab.core.markdown

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

data class PatchOutcome(
    val updatedBoard: MarkdownBoard,
    val appliedDescriptions: List<String>,
    val appliedOperations: List<TicketOperation> = emptyList()
)

object BoardPatchEngine {

    fun applyDecision(
        board: MarkdownBoard,
        decision: DecisionPayload,
        configuredSections: List<SectionRuleConfig>,
        rawUserInput: String = "",
        today: LocalDate = LocalDate.now(),
        nowTime: LocalTime = LocalTime.now(),
        operationSources: Map<Int, String> = emptyMap()
    ): PatchOutcome {
        if (!decision.isValidDecision || decision.operations.isEmpty()) {
            return PatchOutcome(board, emptyList())
        }

        val hasRawInput = rawUserInput.isNotBlank()
        val activeUserInput = if (hasRawInput) stripCancelledSelfCorrection(rawUserInput) else ""
        val cancelledPrefix = if (hasRawInput && activeUserInput != rawUserInput && rawUserInput.endsWith(activeUserInput)) {
            rawUserInput.removeSuffix(activeUserInput).trim()
        } else {
            ""
        }
        val spokenRelative = if (hasRawInput) extractRelativeScheduleFromText(activeUserInput, today, nowTime) else null
        val spokenTime = if (hasRawInput) extractExplicitTimeFromText(activeUserInput) ?: spokenRelative?.second else null
        val spokenDeadline = if (hasRawInput) extractExplicitDeadlineFromText(activeUserInput, today) ?: spokenRelative?.first else null
        val userMentionedAnyDate = if (hasRawInput) hasExplicitDateReference(activeUserInput) else true
        val spokenSectionMatch = if (hasRawInput) findMentionedSection(activeUserInput, configuredSections) else null
        val compoundClauses = if (hasRawInput) splitCompoundClauses(activeUserInput) else emptyList()

        val validSectionNames = configuredSections.map { it.name }.ifEmpty {
            board.sections.map { it.name }.ifEmpty { listOf(BoardRepository.UNCLASSIFIED_SECTION_NAME) }
        }
        val defaultSection = validSectionNames.firstOrNull { stripAccents(it).equals("geral", ignoreCase = true) }
            ?: BoardRepository.UNCLASSIFIED_SECTION_NAME

        // Mapa mutável preservando a ordem das seções existentes + configuradas
        val sectionOrder = linkedSetOf<String>()
        board.sections.forEach { sectionOrder.add(it.name) }
        validSectionNames.forEach { sectionOrder.add(it) }

        val sectionTickets = mutableMapOf<String, MutableList<Ticket>>()
        val sectionFreeform = mutableMapOf<String, List<String>>()

        for (secName in sectionOrder) {
            val existing = board.sections.find { it.name.equals(secName, ignoreCase = true) }
            sectionTickets[secName] = existing?.tickets?.toMutableList() ?: mutableListOf()
            sectionFreeform[secName] = existing?.freeformLines ?: emptyList()
        }

        fun resolveSectionName(requested: String?): String {
            if (requested.isNullOrBlank()) return defaultSection
            return sectionOrder.firstOrNull { it.equals(requested.trim(), ignoreCase = true) }
                ?: defaultSection
        }

        fun findTicketById(targetId: String): Pair<String, Int>? {
            for ((secName, list) in sectionTickets) {
                val idx = list.indexOfFirst { it.id.equals(targetId.trim(), ignoreCase = true) }
                if (idx >= 0) return secName to idx
            }
            return null
        }

        val existingIds = sectionTickets.values.flatten().map { it.id }.toMutableSet()
        fun nextUniqueTicketId(): String {
            while (true) {
                val candidate = "t_" + UUID.randomUUID().toString().replace("-", "").take(4)
                if (existingIds.add(candidate)) return candidate
            }
        }

        val logs = mutableListOf<String>()
        val appliedOps = mutableListOf<TicketOperation>()

        val indexedOperations = decision.operations.withIndex().toList()
        val filteredOperations = if (cancelledPrefix.isNotBlank() && decision.operations.size > 1) {
            val activeWords = stripAccents(activeUserInput).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 3 }.toSet()
            val cancelledOnlyWords = stripAccents(cancelledPrefix).split(Regex("""[^a-z0-9]+"""))
                .filter { it.length >= 3 && it !in activeWords }
                .toSet()
            indexedOperations.filter { (_, op) ->
                val titleWords = stripAccents(op.title.orEmpty()).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 3 }
                val hasCancelledOnlyWord = titleWords.any { it in cancelledOnlyWords }
                !hasCancelledOnlyWord
            }.ifEmpty { indexedOperations.takeLast(1) }
        } else {
            indexedOperations
        }

        for ((position, indexed) in filteredOperations.withIndex()) {
            val (opIndex, op) = indexed
            when (op.op.trim().lowercase()) {
                "create" -> {
                    val rawTitle = op.title?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val opClauseInput = if (hasRawInput) {
                        operationSources[opIndex] ?: resolveClauseForOperation(
                            opTitle = rawTitle,
                            opIndex = position,
                            clauses = compoundClauses,
                            fallbackInput = activeUserInput
                        )
                    } else {
                        ""
                    }
                    val cleanTitle = if (hasRawInput) {
                        val candidateTitle = anchorTitleToWhisperInput(rawTitle, opClauseInput)
                        if (cancelledPrefix.isNotBlank()) {
                            val activeWords = stripAccents(opClauseInput).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }.toSet()
                            val cancelledOnlyWords = stripAccents(cancelledPrefix).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 && it !in activeWords }.toSet()
                            val titleWords = stripAccents(candidateTitle).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }
                            if (titleWords.any { it in cancelledOnlyWords }) {
                                cleanSpokenTitle(opClauseInput)
                            } else {
                                candidateTitle
                            }
                        } else {
                            candidateTitle
                        }
                    } else {
                        rawTitle
                    }
                    val clauseSectionMatch = if (hasRawInput) {
                        findMentionedSection("$cleanTitle $opClauseInput", configuredSections, activeUserInput)
                    } else {
                        null
                    }
                    val isLegacyTwoSectionFaculdadeGeral = configuredSections.size == 2 &&
                        configuredSections.any { stripAccents(it.name).equals("faculdade", ignoreCase = true) } &&
                        configuredSections.any { stripAccents(it.name).equals("geral", ignoreCase = true) }
                    val modelChosenSec = op.section?.trim()?.takeIf { it.isNotEmpty() }?.let { requested ->
                        sectionOrder.firstOrNull { it.equals(requested, ignoreCase = true) }
                    }
                    val targetSec = when {
                        clauseSectionMatch != null -> clauseSectionMatch
                        isLegacyTwoSectionFaculdadeGeral && hasRawInput -> defaultSection
                        modelChosenSec != null -> modelChosenSec
                        filteredOperations.size == 1 && spokenSectionMatch != null -> spokenSectionMatch
                        else -> resolveSectionName(op.section)
                    }
                    val opCleanDeadline = sanitizeDeadline(op.deadline)
                    val opCleanTime = sanitizeTime(op.time)
                    val clauseRelative = if (hasRawInput) extractRelativeScheduleFromText(opClauseInput, today, nowTime) else null
                    val clauseTime = if (hasRawInput) extractExplicitTimeFromText(opClauseInput) ?: clauseRelative?.second else null
                    val clauseDeadline = if (hasRawInput) extractExplicitDeadlineFromText(opClauseInput, today) ?: clauseRelative?.first else null
                    val clauseMentionedDate = if (hasRawInput) hasExplicitDateReference(opClauseInput) else true
                    val time = when {
                        !hasRawInput -> opCleanTime
                        clauseTime != null -> clauseTime
                        compoundClauses.size > 1 -> null
                        else -> spokenTime
                    }
                    // Se o usuário falou horário sem falar data (ex: "às 7h" às 23:29), agenda para a próxima ocorrência (amanhã se já passou hoje)
                    val deadline = when {
                        !hasRawInput -> opCleanDeadline
                        clauseDeadline != null -> clauseDeadline
                        compoundClauses.size > 1 && clauseMentionedDate -> opCleanDeadline
                        compoundClauses.size <= 1 && spokenDeadline != null -> spokenDeadline
                        compoundClauses.size <= 1 && userMentionedAnyDate -> opCleanDeadline
                        time != null -> {
                            val parsedTime = runCatching { LocalTime.parse(time) }.getOrNull()
                            if (parsedTime != null && !parsedTime.isAfter(nowTime)) {
                                today.plusDays(1).toString()
                            } else {
                                today.toString()
                            }
                        }
                        else -> null
                    }
                    val prio = resolveGroundedPriority(
                        rawPriority = op.priority,
                        clauseInput = opClauseInput,
                        deadline = deadline,
                        time = time,
                        today = today,
                        hasRawInput = hasRawInput
                    )
                    val reminderMinutes = sanitizeNotifyBeforeMinutes(
                        rawVal = op.reminder_hours,
                        deadline = deadline,
                        time = time,
                        clauseInput = opClauseInput,
                        today = today,
                        nowTime = nowTime
                    )
                    val notesText = sanitizeAndAnchorNotes(
                        rawNotes = op.notes,
                        cleanTitle = cleanTitle,
                        rawUserInput = if (hasRawInput) opClauseInput else rawUserInput,
                        time = time,
                        deadline = deadline,
                        cancelledPrefix = cancelledPrefix
                    )
                    val newId = nextUniqueTicketId()
                    val newTicket = Ticket(
                        id = newId,
                        title = cleanTitle,
                        priority = prio,
                        completed = false,
                        deadline = deadline,
                        time = time,
                        reminderHours = reminderMinutes,
                        notes = notesText
                    )
                    sectionOrder.add(targetSec)
                    sectionTickets.getOrPut(targetSec) { mutableListOf() }.add(newTicket)
                    logs.add("Criado [${prio.name}] \"$cleanTitle\" em $targetSec ($newId)")
                    appliedOps.add(
                        TicketOperation(
                            op = "create",
                            section = targetSec,
                            priority = prio.name,
                            title = cleanTitle,
                            deadline = deadline,
                            time = time,
                            reminder_hours = reminderMinutes,
                            notes = notesText
                        )
                    )
                }

                "complete" -> {
                    val tid = op.target_id?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val loc = findTicketById(tid) ?: continue
                    val current = sectionTickets[loc.first]!![loc.second]
                    sectionTickets[loc.first]!![loc.second] = current.copy(completed = true, reminderHours = 0)
                    logs.add("Concluído \"${current.title}\" ($tid)")
                    appliedOps.add(TicketOperation(op = "complete", target_id = tid))
                }

                "update" -> {
                    val tid = op.target_id?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val loc = findTicketById(tid) ?: continue
                    val current = sectionTickets[loc.first]!![loc.second]
                    val clause = if (hasRawInput) {
                        operationSources[opIndex] ?: resolveClauseForOperation(
                            current.title, position, compoundClauses, activeUserInput
                        )
                    } else ""
                    val updateRelative = if (hasRawInput) extractRelativeScheduleFromText(clause, today, nowTime) else null
                    val updateDate = if (hasRawInput) extractExplicitDeadlineFromText(clause, today) ?: updateRelative?.first else null
                    val updateTime = if (hasRawInput) extractExplicitTimeFromText(clause) ?: updateRelative?.second else null
                    val nextPrio = if (op.priority != null) Priority.fromString(op.priority) else current.priority
                    val nextDeadline = when {
                        !hasRawInput -> if (op.deadline != null) (sanitizeDeadline(op.deadline) ?: current.deadline) else current.deadline
                        updateDate != null -> updateDate
                        hasExplicitDateReference(clause) && op.deadline != null -> sanitizeDeadline(op.deadline) ?: current.deadline
                        else -> current.deadline
                    }
                    val nextTime = when {
                        !hasRawInput -> if (op.time != null) sanitizeTime(op.time) else current.time
                        updateTime != null -> updateTime
                        else -> current.time
                    }
                    val nextReminder = if (op.reminder_hours != null) {
                        sanitizeNotifyBeforeMinutes(op.reminder_hours, nextDeadline, nextTime)
                    } else if (nextDeadline == null && nextTime == null) {
                        0
                    } else if (nextDeadline == current.deadline && nextTime == current.time) {
                        current.reminderHours
                    } else {
                        current.reminderHours.takeIf { it > 0 } ?: 30
                    }

                    val updatedTicket = current.copy(
                        title = op.title?.trim()?.takeIf { it.isNotEmpty() } ?: current.title,
                        priority = nextPrio,
                        deadline = nextDeadline,
                        time = nextTime,
                        reminderHours = nextReminder,
                        notes = op.notes?.trim()?.takeIf { it.isNotEmpty() } ?: current.notes
                    )

                    val movesSection = Regex("""(?iu)\b(mova|mover|move|transfira|transferir|trocar\s+de\s+se[cç][aã]o)\b""")
                        .containsMatchIn(clause)
                    val newSec = when {
                        movesSection -> findMentionedSection(clause, configuredSections) ?: resolveSectionName(op.section)
                        !hasRawInput && !op.section.isNullOrBlank() -> resolveSectionName(op.section)
                        else -> loc.first
                    }
                    if (newSec != loc.first) {
                        sectionTickets[loc.first]!!.removeAt(loc.second)
                        sectionOrder.add(newSec)
                        sectionTickets.getOrPut(newSec) { mutableListOf() }.add(updatedTicket)
                        logs.add("Movido/atualizado \"${updatedTicket.title}\" para $newSec [${updatedTicket.priority.label}] ($tid)")
                    } else {
                        sectionTickets[loc.first]!![loc.second] = updatedTicket
                        logs.add("Atualizado \"${updatedTicket.title}\" [${updatedTicket.priority.label}] ($tid)")
                    }
                    appliedOps.add(
                        TicketOperation(
                            op = "update",
                            target_id = tid,
                            section = newSec,
                            priority = updatedTicket.priority.label,
                            title = updatedTicket.title,
                            deadline = updatedTicket.deadline,
                            time = updatedTicket.time,
                            reminder_hours = updatedTicket.reminderHours,
                            notes = updatedTicket.notes
                        )
                    )
                }
            }
        }

        val rebuiltSections = sectionOrder.mapNotNull { secName ->
            val tickets = MarkdownParser.sortSectionTickets(sectionTickets[secName].orEmpty())
            val freeform = sectionFreeform[secName].orEmpty()
            if (secName.equals(BoardRepository.UNCLASSIFIED_SECTION_NAME, ignoreCase = true) &&
                tickets.isEmpty() && freeform.isEmpty()
            ) {
                null
            } else {
                BoardSection(
                    name = secName,
                    tickets = tickets,
                    freeformLines = freeform
                )
            }
        }

        return PatchOutcome(
            updatedBoard = board.copy(sections = rebuiltSections),
            appliedDescriptions = logs,
            appliedOperations = appliedOps
        )
    }

    private data class ExplicitEdit(val operation: String, val targetTerms: Set<String>)

    private fun groundExplicitEdits(
        board: MarkdownBoard,
        clauses: List<String>,
        operations: List<TicketOperation>,
        sections: List<SectionRuleConfig>,
        today: LocalDate
    ): List<TicketOperation> {
        val requests = clauses.mapNotNull { clause ->
            val completion = completeDirective.find(clause)?.groupValues?.get(1)
            val reschedule = rescheduleDirective.find(clause)?.groupValues?.get(1)
            when {
                completion != null -> ExplicitEdit("complete", titleTerms(completion))
                reschedule != null && (extractExplicitTimeFromText(clause) != null ||
                    extractExplicitDeadlineFromText(clause, today) != null) -> ExplicitEdit("update", titleTerms(reschedule))
                else -> null
            }
        }
        if (requests.isEmpty()) return operations

        val open = board.openTicketsWithSection().map { it.second.id to titleTerms(it.second.title) }
        val resolved = requests.mapNotNull { request ->
            val matches = open.map { (id, terms) -> id to request.targetTerms.intersect(terms).size }
            val best = matches.maxOfOrNull { it.second } ?: return@mapNotNull null
            val match = matches.singleOrNull { it.second == best && best >= 2 } ?: return@mapNotNull null
            TicketOperation(op = request.operation, target_id = match.first)
        }.distinct()
        if (resolved.isEmpty()) return operations

        val newClauses = clauses.filterNot(existingTaskDirective::containsMatchIn)
        val newTerms = newClauses.map(::titleTerms)
        val exactIdsByOperation = resolved.groupBy(TicketOperation::op)
        val remaining = operations.filter { operation ->
            if (operation.op == "create") {
                val title = titleTerms(operation.title.orEmpty())
                requests.none { title.intersect(it.targetTerms).size >= 2 } ||
                    newTerms.any { title.intersect(it).size >= 2 }
            } else {
                val exact = exactIdsByOperation[operation.op].orEmpty()
                exact.isEmpty() || requests.count { it.operation == operation.op } > exact.size ||
                    exact.any { it.target_id == operation.target_id }
            }
        }

        val repairs = resolved.filterNot { edit ->
            remaining.any { it.op == edit.op && it.target_id == edit.target_id }
        }
        val independentCreates = newClauses.filter(newTaskDirective::containsMatchIn)
        val additions = if (remaining.none { it.op == "create" } && independentCreates.isNotEmpty()) {
            buildDecisionFromClauses(independentCreates, sections, today).operations
        } else {
            emptyList()
        }
        return remaining + repairs + additions
    }

    private fun sanitizeDeadline(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true) || trimmed.equals("none", ignoreCase = true)) {
            return null
        }
        return if (trimmed.matches(Regex("""\d{4}-\d{2}-\d{2}"""))) trimmed else null
    }

    private fun sanitizeTime(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true) || trimmed.equals("none", ignoreCase = true)) {
            return null
        }
        return if (trimmed.matches(Regex("""([01]\d|2[0-3]):[0-5]\d"""))) trimmed else null
    }

    private fun resolveGroundedPriority(
        rawPriority: String?,
        clauseInput: String,
        deadline: String?,
        time: String?,
        today: LocalDate,
        hasRawInput: Boolean
    ): Priority {
        if (!hasRawInput) return Priority.fromString(rawPriority)
        val norm = stripAccents(clauseInput)
        return when {
            Regex("""\b(urgente|urgentissimo|prioridade\s+maxima|sem\s+falta|inadiavel|critico|vencendo)\b""").containsMatchIn(norm) ->
                Priority.P1
            Regex("""\b(sem\s+pressa|quando\s+der|quando\s+puder|quando\s+sobrar\s+tempo|algum\s+dia|baixa\s+prioridade)\b""").containsMatchIn(norm) ->
                Priority.P3
            deadline == today.toString() ->
                Priority.P1
            deadline == null && time == null ->
                Priority.P3
            else ->
                Priority.P2
        }
    }

    /**
     * Converte `reminder_hours` / minutos de antecedência:
     * - Se não houver nem data nem horário, SEMPRE retorna 0 (sem notificação).
     * - Se houver data/horário, padrão é 30 minutos antes (30) ou o aviso explícito pedido na fala.
     */
    private fun sanitizeNotifyBeforeMinutes(
        rawVal: Int?,
        deadline: String?,
        time: String?,
        clauseInput: String = "",
        today: LocalDate? = null,
        nowTime: LocalTime? = null
    ): Int {
        if (deadline == null && time == null) return 0
        if (clauseInput.isNotBlank()) {
            val norm = stripAccents(clauseInput)
            when {
                Regex("""\b(sem\s+aviso|sem\s+notificac\w*|nao\s+precisa\s+avisar)\b""").containsMatchIn(norm) -> return 0
                Regex("""\b(15|quinze)\s*min(?:utos?)?\s+antes\b""").containsMatchIn(norm) -> return 15
                Regex("""\b((?:1|uma)\s*h(?:ora)?|60\s*min(?:utos?)?)\s+antes\b""").containsMatchIn(norm) -> return 60
                Regex("""\b((?:2|duas)\s*h(?:oras)?|120\s*min(?:utos?)?)\s+antes\b""").containsMatchIn(norm) -> return 120
                Regex("""\b((?:1|um)\s*dia|24\s*h(?:oras)?)\s+antes\b""").containsMatchIn(norm) -> return 1440
                Regex("""\b((?:30|trinta)\s*min(?:utos?)?|meia\s+hora)\s+antes\b""").containsMatchIn(norm) -> return 30
            }
            // Se o compromisso é para daqui a menos de 30 minutos (ex.: "em 10 minutos"), evita disparar "30m antes" na hora da criação e avisa no horário exato
            if (today != null && nowTime != null && time != null) {
                val parsedDate = deadline?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
                val parsedTime = runCatching { LocalTime.parse(time) }.getOrNull()
                if (parsedTime != null) {
                    val minsUntil = Duration.between(LocalDateTime.of(today, nowTime), LocalDateTime.of(parsedDate, parsedTime)).toMinutes()
                    if (minsUntil in 0..30) return 0
                }
            }
            return 30
        }
        return when (rawVal) {
            15, 30, 60, 120, 1440 -> rawVal
            2 -> 30 // compatibilidade: converte antigo '2' para 30min antes
            6 -> 60
            24 -> 1440
            0 -> 0
            null -> 30
            else -> 30
        }
    }

    private val temporalOrEventMemoryRegex = Regex(
        """(?iu)\b(hoje|amanh[aã]|depois\s+de\s+amanh[aã]|s[aá]bado|domingo|segunda|ter[cç]a|quarta|quinta|sexta|semana\s+que\s+vem|pr[oó]xim[ao]|vai\s+(?:ir|para|ao|[aà]|fazer|comprar|entregar)|precisa\s+|tem\s+que\s+|lembrar\s+|programar[aá]|fazer\s+exames|ir\s+ao\s+m[eé]dico|[aà]s\s+\d{1,2}|\d{1,2}[:h]\d{2}|20\d{2}-\d{2}-\d{2})\b"""
    )

    private val transientRoutineOrChoreRegex = Regex(
        """(?iu)\b(caf[eé]\s+da\s+manh[aã]|almo[cç]o|almo[cç]ar|jantar|lanche|tomar\s+caf[eé]|tomar\s+banho|escovar\s+os\s+dentes|acordar\s+cedo|dormir|supermercado|mercado|lista\s+de\s+compras|fazer\s+compras|comprar\s+|dentista|consulta\s+m[eé]dica|m[eé]dico|exame|limpar|lavar|arrumar|pagar\s+(?:conta|boleto)|entregar|trabalho\s+de|quiz\s+de|prova\s+de|fazer\s+tarefa|atalhos?|editor\s+de\s+c[oó]digo)\b"""
    )

    private val durableProfileSignalRegex = Regex(
        """(?iu)\b(faculdade|universidade|curso|gradua[cç][aã]o|p[oó]s|mestrado|doutorado|escola|col[eé]gio|estuda\w*|cursa\w*|form\w*|tranc\w*|saiu|deixou|v[oô]lei|futebol|basquete|t[eê]nis|nata[cç][aã]o|academia|corrida|skate|joga\w*|treina\w*|pratica\w*|viol[aã]o|piano|guitarra|bateria|m[uú]sica|toca\w*|desenha\w*|trabalh\w*|emprego|est[aá]gio|empresa|projeto|program\w*|desenvolvedor|freelancer|mora\w*|vive|cidade|bairro|namor\w*|noiv\w*|casad\w*|casou|solteir\w*|terminou|filh[oa]s?|cachorro|gato|pet|alerg\w*|intoler[aâ]n\w*|vegetarian\w*|vegan\w*|gosta\s+de|prefere|ti)\b"""
    )

    private val stateChangeOrNegationRegex = Regex(
        """(?iu)\b(saiu|trancou|parou|deixou|formou|terminou|mudou|estudou|morou|trabalhou|namorou|n[aã]o|ex)\b"""
    )

    /**
     * Filtra rigorosamente a Memória Local do Buddy:
     * Aceita APENAS fatos duradouros de perfil/projetos/estudos/esportes/relacionamentos,
     * bloqueando notas temporárias, datas, refeições diárias e tarefas corriqueiras.
     */
    fun isDurableProfileMemory(fact: String?): Boolean {
        val clean = fact?.trim()?.trimEnd('.') ?: return false
        if (clean.length !in 8..100) return false
        if (temporalOrEventMemoryRegex.containsMatchIn(clean)) return false
        val isAllergyOrDiet = Regex("""(?iu)\b(alerg\w*|intoler[aâ]n\w*|vegetarian\w*|vegan\w*)\b""").containsMatchIn(clean)
        if (!isAllergyOrDiet && transientRoutineOrChoreRegex.containsMatchIn(clean)) return false
        return durableProfileSignalRegex.containsMatchIn(clean)
    }

    private fun memoryTopicBucket(norm: String): String? {
        return when {
            Regex("""\b(faculdade|universidade|curso|graduacao|pos|mestrado|doutorado|escola|colegio|estud\w*|curs\w*|form\w*|tranc\w*|ti)\b""").containsMatchIn(norm) -> "EDUCATION"
            Regex("""\b(trabalh\w*|emprego|estagi\w*|empresa|carreira|contratad\w*|demitid\w*)\b""").containsMatchIn(norm) -> "CAREER"
            Regex("""\b(mor\w*|vive\w*|cidade|bairro|mudou)\b""").containsMatchIn(norm) -> "LOCATION"
            Regex("""\b(namor\w*|noiv\w*|casad\w*|casou|solteir\w*|terminou)\b""").containsMatchIn(norm) -> "RELATIONSHIP"
            else -> null
        }
    }

    fun mergeDurableMemory(
        existingMemories: List<String>,
        candidateFact: String?,
        rawUserInput: String? = null
    ): Pair<String?, List<String>> {
        val normalizedCandidate = candidateFact
            ?.trim()
            ?.trimEnd('.')
            ?.replace(Regex("""(?iu)\s+\b(?:ontem|hoje|amanh[aã]|toda\s+semana|todo\s+dia|todos\s+os\s+dias|recentemente|agora)\b"""), "")
            ?.trim()
        val clean = normalizedCandidate?.takeIf { isDurableProfileMemory(it) }
            ?: rawUserInput?.let { extractExplicitProfileFactFromSpeech(it) }?.takeIf { isDurableProfileMemory(it) }
            ?: return null to existingMemories

        val stopWords = setOf(
            "voce", "usuario", "esta", "para", "como", "sobre", "fazer",
            "numa", "pela", "pelo", "muito", "mais", "sempre", "agora",
            "toda", "todo", "gosta", "prefere", "anos", "vida"
        )
        val genericAnchorSkip = stopWords + setOf(
            "saiu", "trancou", "parou", "deixou", "formou", "terminou",
            "mudou", "estudou", "estuda", "estudando", "cursa", "cursando",
            "trabalha", "mora", "joga", "treina", "pratica", "toca", "namora"
        )
        val normNew = stripAccents(clean)
        val newWords = normNew.split(Regex("""[^a-z0-9]+"""))
            .filter { (it.length >= 4 || it == "ti") && it !in stopWords }
            .toSet()

        if (!rawUserInput.isNullOrBlank()) {
            val normRaw = stripAccents(rawUserInput)
            val anchorTokens = newWords.filter { it !in genericAnchorSkip }
            val grounded = anchorTokens.any { token ->
                val stem = if (token.length >= 5) token.take(5) else token
                normRaw.contains(stem)
            } || (anchorTokens.isEmpty() && newWords.any { normRaw.contains(it.take(4)) })
            if (!grounded) {
                return null to existingMemories
            }
        }

        val newTopic = memoryTopicBucket(normNew)
        val newHasStateChange = stateChangeOrNegationRegex.containsMatchIn(clean)
        val mutable = existingMemories.toMutableList()
        val conflictIndices = mutableListOf<Int>()

        for (i in mutable.indices) {
            val existing = mutable[i]
            val normEx = stripAccents(existing)
            if (normNew == normEx) return null to existingMemories
            if (normNew in normEx && !newHasStateChange) {
                return null to existingMemories
            }
            val exWords = normEx.split(Regex("""[^a-z0-9]+"""))
                .filter { (it.length >= 4 || it == "ti") && it !in stopWords }
                .toSet()
            val overlap = newWords.intersect(exWords)
            val exTopic = memoryTopicBucket(normEx)
            val sameTopic = newTopic != null && newTopic == exTopic
            val similarOrConflicting = sameTopic ||
                normEx in normNew ||
                overlap.size >= 2 ||
                (overlap.isNotEmpty() && (exWords.size <= 2 || newWords.size <= 2))
            if (similarOrConflicting) {
                conflictIndices.add(i)
            }
        }

        if (conflictIndices.isNotEmpty()) {
            val firstIdx = conflictIndices.first()
            conflictIndices.asReversed().forEach { mutable.removeAt(it) }
            mutable.add(firstIdx.coerceAtMost(mutable.size), clean)
            return "Atualizado: $clean" to mutable
        }

        mutable.add(clean)
        return clean to mutable
    }

    private fun stripAccents(input: String): String {
        return Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
    }

    /**
     * Separa o bloco `<think>...</think>` (Qwen3 Thinking Mode) do JSON estruturado em Fase 2.
     */
    fun splitThinkingAndJson(rawModelOutput: String): Pair<String, String> {
        val trimmed = rawModelOutput.trim()
        val openIdx = trimmed.indexOf("<think>")
        val closeIdx = trimmed.indexOf("</think>")
        val thinkTrace = when {
            openIdx >= 0 && closeIdx > openIdx ->
                trimmed.substring(openIdx + 7, closeIdx).trim()
            closeIdx >= 0 ->
                trimmed.substring(0, closeIdx).trim()
            else -> ""
        }
        val afterThink = if (closeIdx >= 0) {
            trimmed.substring(closeIdx + 8).trim()
        } else {
            trimmed
        }
        val firstBrace = afterThink.indexOf('{')
        val cleanJson = if (firstBrace >= 0) afterThink.substring(firstBrace).trim() else afterThink
        return thinkTrace to cleanJson
    }

    /**
     * Extrai em tempo real o pensamento durante `<think>` (Qwen3) ou o campo `"reasoning"` do JSON parcial.
     */
    fun extractStreamingReasoning(partialOutput: String): String {
        val trimmed = partialOutput.trimStart()
        val jsonReasoning = Regex(""""reasoning"\s*:\s*"((?:[^"\\]|\\.)*)(?:"|$)""").find(trimmed)
            ?.groupValues
            ?.getOrNull(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\n", " ")
            ?.replace("\\\\", "\\")
            ?.trim()
        if (!jsonReasoning.isNullOrBlank()) {
            return jsonReasoning
        }
        if (trimmed.contains("<think>")) {
            val afterFirst = trimmed.substringAfter("<think>")
            val beforeClose = if (afterFirst.contains("</think>")) {
                afterFirst.substringBefore("</think>")
            } else {
                afterFirst
            }
            return beforeClose
                .replace(Regex("""</?think>"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
        if (!trimmed.startsWith("{") && trimmed.isNotBlank()) {
            return trimmed
                .replace(Regex("""</?think>"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
        return ""
    }

    /**
     * Normaliza expressões coloquiais de horário do português falado e vícios do Whisper:
     * - "7,6" / "7.6" / "7 e 6" / "7 e meia" / "sete e meia" -> "07:30"
     * - "meio-dia e meia" -> "12:30", "meio-dia" -> "12:00", "meia-noite" -> "00:00"
     * - "de 7h30" / "de 8 da manhã" -> "às 07:30" / "às 8 da manhã"
     */
    fun normalizeColloquialPtTranscript(raw: String): String {
        val numberWords = mapOf(
            "uma" to "1", "um" to "1", "duas" to "2", "dois" to "2",
            "tres" to "3", "três" to "3", "quatro" to "4", "cinco" to "5",
            "seis" to "6", "sete" to "7", "oito" to "8", "nove" to "9",
            "dez" to "10", "onze" to "11", "doze" to "12"
        )
        val slashDayMap = mapOf(
            "2" to "segunda-feira",
            "3" to "terça-feira",
            "4" to "quarta-feira",
            "5" to "quinta-feira",
            "6" to "sexta-feira"
        )
        val with24HourTime = amPmTime.replace(raw) { match ->
            val hour = match.groupValues[1].toInt() % 12 + if (match.groupValues[3].equals("p", true)) 12 else 0
            val minutes = match.groupValues[2].toIntOrNull() ?: 0
            val suffix = if (hour in 1..5) " da manhã" else ""
            String.format("%02d:%02d", hour, minutes) + suffix
        }
        var s = with24HourTime.replace(Regex("""\b([2-6])\s*/\s*(?=\d{1,2}(?:[:h,.]\d{1,2}|\s*h|\s+e\s+))""")) { m ->
            val dayName = slashDayMap[m.groupValues[1]] ?: m.value
            "$dayName às "
        }
        for ((word, digit) in numberWords) {
            s = s.replace(
                Regex("""(?iu)(?<!quarenta\s{1,4}e\s)\b$word\s+(?:e\s+(?:meia|quinze|trinta|quarenta\s+e\s+cinco)|horas?\b|da\s+(?:manh[aã]|tarde|noite))""")
            ) { m ->
                m.value.replaceFirst(Regex("""(?iu)^$word"""), digit)
            }
        }
        // Horas por extenso acima de 12 e minutos por extenso ("quinze e trinta", "dezesseis e quinze")
        val bigHours = mapOf(
            "treze" to "13", "catorze" to "14", "quatorze" to "14", "quinze" to "15", "dezesseis" to "16",
            "dezessete" to "17", "dezoito" to "18", "dezenove" to "19", "vinte" to "20",
            "vinte e uma" to "21", "vinte e um" to "21", "vinte e duas" to "22", "vinte e tres" to "23", "vinte e três" to "23"
        )
        for ((word, digit) in bigHours) {
            s = s.replace(Regex("""(?iu)\b(?:[aà]s|de|das|pras)\s+$word\b(?=\s+(?:e\s+|horas?\b|h\b|$|[.,;]))""")) { m ->
                m.value.replaceFirst(Regex("""(?iu)$word"""), digit)
            }
        }
        s = s
            // "15 horas e 30 minutos" / "15 horas e meia" / "15h e meia" / "15 horas 30"
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])\s*(?:horas?|h)\s*(?:e\s*)?(meia|trinta|quinze|quarenta\s+e\s+cinco|[0-5]\d)(?:\s*min(?:utos?)?)?\b""")) { m ->
                val mm = when (m.groupValues[2].lowercase().replace(Regex("""\s+"""), " ")) {
                    "meia", "trinta" -> 30
                    "quinze" -> 15
                    "quarenta e cinco" -> 45
                    else -> m.groupValues[2].toInt()
                }
                String.format("%02d:%02d", m.groupValues[1].toInt(), mm)
            }
            // "às 15 30" / "às 15 e 30" / "às 15 e quinze"
            .replace(Regex("""(?iu)\b((?:[aà]s|de|das|pras)\s+)([01]?\d|2[0-3])\s+(?:e\s+)?(30|15|45|trinta|quinze|quarenta\s+e\s+cinco)\b""")) { m ->
                val mm = when (m.groupValues[3].lowercase().replace(Regex("""\s+"""), " ")) {
                    "30", "trinta" -> 30
                    "15", "quinze" -> 15
                    else -> 45
                }
                m.groupValues[1] + String.format("%02d:%02d", m.groupValues[2].toInt(), mm)
            }
        s = s
            .replace(Regex("""(?iu)\bmeio[- ]?dia\s+e\s+(?:meia|6)\b"""), "12:30")
            .replace(Regex("""(?iu)\bmeio[- ]?dia\b"""), "12:00")
            .replace(Regex("""(?iu)\bmeia[- ]?noite\s+e\s+(?:meia|6)\b"""), "00:30")
            .replace(Regex("""(?iu)\bmeia[- ]?noite\b"""), "00:00")
            .replace(Regex("""\b([01]?\d|2[0-3])[,.](15|20|30|40|45|50)\b""")) { m ->
                String.format("%02d:%02d", m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }
            .replace(Regex("""\b([01]?\d|2[0-3])[,.][56]\b""")) { m ->
                val h = m.groupValues[1].toInt()
                String.format("%02d:30", h)
            }
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])\s*h\s*([0-5]\d)\b""")) { m ->
                String.format("%02d:%02d", m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:meia|6|trinta|30)\b""")) { m ->
                String.format("%02d:30", m.groupValues[1].toInt())
            }
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:quinze|15)\b""")) { m ->
                String.format("%02d:15", m.groupValues[1].toInt())
            }
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:quarenta\s+e\s+cinco|45)\b""")) { m ->
                String.format("%02d:45", m.groupValues[1].toInt())
            }
            // Converte "8 horas da noite" / "8 da noite" / "3 da tarde" / "8 horas da manhã" para 24h HH:mm
            .replace(Regex("""(?iu)\b([01]?\d|2[0-3])(?::([0-5]\d)|\s*(?:horas?|h))?\s+(?:da|de|[aà]|pela)\s+(manh[aã]|tarde|noite|madrugada)\b""")) { m ->
                var h = m.groupValues[1].toInt()
                val mm = m.groupValues[2].toIntOrNull() ?: 0
                val period = stripAccents(m.groupValues[3])
                if ((period == "tarde" || period == "noite") && h in 1..11) h += 12
                if ((period == "manha" || period == "madrugada") && h == 12) h = 0
                if (h in 0..23) String.format("%02d:%02d", h, mm) else m.value
            }
            // Autocorreção direta de horário sem vírgula ("às 15 horas às 15:00 não 16", "15h não 16", "às 15:00 não às 16:30")
            .replace(
                Regex("""(?iu)(?:(?:[aà]s|at[eé]\s+[aà]s|at[eé]|pras?)\s+\d{1,2}(?::[0-5]\d|\s*(?:horas?|h))?|\b\d{1,2}(?::[0-5]\d|\s*(?:horas?|h)))(?:\s+(?:[aà]s\s+)?\d{1,2}(?::[0-5]\d|\s*(?:horas?|h)))?\s*[,;]?\s*n[aã]o(?:\s*[,;]?\s*(?:n[aã]o|pera|espera))?\s*[,;]?\s*(?:(?:[aà]s|at[eé]\s+[aà]s|at[eé]|pras?)\s+)?([01]?\d|2[0-3])(?::([0-5]\d)|\s*(?:horas?|h))?(?=\s|$|[.,;!?])""")
            ) { m ->
                val h = m.groupValues[1].toInt()
                val mm = m.groupValues[2].toIntOrNull() ?: 0
                val prefix = if (Regex("""(?iu)^at[eé]\b""").containsMatchIn(m.value)) "até às " else "às "
                prefix + String.format("%02d:%02d", h, mm)
            }
            // Autocorreção por repetição imediata de horário com "às ... às ..." (ex: "às 07:00 às 8 horas na realidade")
            .replace(
                Regex("""(?iu)\b(?:[aà]s|pras?)\s+\d{1,2}(?::[0-5]\d|\s*(?:horas?|h))\s*[,;]?\s*(?:[aà]s|pras?)\s+([01]?\d|2[0-3])(?::([0-5]\d)|\s*(?:horas?|h))?(?:\s+(?:na\s+realidade|na\s+verdade|na\s+real|quer\s+dizer))?(?=\s|$|[.,;!?])""")
            ) { m ->
                val h = m.groupValues[1].toInt()
                val mm = m.groupValues[2].toIntOrNull() ?: 0
                "às " + String.format("%02d:%02d", h, mm)
            }
        return s
    }

    internal fun hasExplicitDateReference(userInput: String): Boolean {
        val norm = stripAccents(userInput)
        return Regex(
            """\b(hoje|amanha|depois\s+de\s+amanha|segunda|terca|quarta|quinta|sexta|sabado|domingo|semana\s+que\s+vem|dia\s+\d{1,2}|20\d{2}-\d{2}-\d{2}|\d{1,2}/\d{1,2}|(?:em|daqui(?:\s+a)?)\s+(?:meia\s+hora|(?:um|uma|dois|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|quinze|vinte|trinta|\d{1,3})\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)))\b"""
        ).containsMatchIn(norm)
    }

    internal fun extractRelativeScheduleFromText(
        userInput: String,
        today: LocalDate,
        nowTime: LocalTime
    ): Pair<String, String?>? {
        val withoutReminderOffset = userInput
            .replace(Regex("""(?iu),?\s*me\s+avisa\s+(?:\d+|uma|um|duas|meia)\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\s+antes\b"""), " ")
            .replace(Regex("""(?iu)\b(?:\d+|uma|um|duas|meia)\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\s+antes\b"""), " ")
        var norm = stripAccents(withoutReminderOffset)
        val wordToNum = listOf(
            "quarenta e cinco" to "45",
            "trinta" to "30",
            "vinte e cinco" to "25",
            "vinte" to "20",
            "quinze" to "15",
            "doze" to "12",
            "onze" to "11",
            "dez" to "10",
            "nove" to "9",
            "oito" to "8",
            "sete" to "7",
            "seis" to "6",
            "cinco" to "5",
            "quatro" to "4",
            "tres" to "3",
            "duas" to "2",
            "dois" to "2",
            "uma" to "1",
            "um" to "1"
        )
        for ((word, digit) in wordToNum) {
            norm = norm.replace(
                Regex("""\b(em|daqui(?:\s+a)?)\s+$word(?=\s+(?:min(?:utos?)?|h(?:oras?)?|dias?)\b)""")
            ) { m -> "${m.groupValues[1]} $digit" }
        }

        val nowDt = LocalDateTime.of(today, nowTime)

        if (Regex("""\b(?:em|daqui(?:\s+a)?)\s+meia\s+hora\b""").containsMatchIn(norm)) {
            val target = nowDt.plusMinutes(30)
            return target.toLocalDate().toString() to String.format("%02d:%02d", target.hour, target.minute)
        }

        val hoursMatch = Regex(
            """\b(?:em|daqui(?:\s+a)?)\s+(\d{1,3})\s*(?:horas?|h)\b(?:\s*e\s*(meia|\d{1,2})\s*(?:min(?:utos?)?)?)?"""
        ).findAll(norm).lastOrNull()
        if (hoursMatch != null) {
            val h = hoursMatch.groupValues[1].toLongOrNull() ?: return null
            val extraRaw = hoursMatch.groupValues[2]
            val extraMin = when {
                extraRaw == "meia" -> 30L
                extraRaw.isNotEmpty() -> extraRaw.toLongOrNull() ?: 0L
                else -> 0L
            }
            if (h in 1..72) {
                val target = nowDt.plusHours(h).plusMinutes(extraMin)
                return target.toLocalDate().toString() to String.format("%02d:%02d", target.hour, target.minute)
            }
        }

        val minutesMatch = Regex("""\b(?:em|daqui(?:\s+a)?)\s+(\d{1,3})\s*(?:min(?:utos?)?|m)\b""")
            .findAll(norm).lastOrNull()
        if (minutesMatch != null) {
            val mins = minutesMatch.groupValues[1].toLongOrNull() ?: return null
            if (mins in 1..720) {
                val target = nowDt.plusMinutes(mins)
                return target.toLocalDate().toString() to String.format("%02d:%02d", target.hour, target.minute)
            }
        }

        val daysMatch = Regex("""\b(?:em|daqui(?:\s+a)?)\s+(\d{1,3})\s*dias?\b""")
            .findAll(norm).lastOrNull()
        if (daysMatch != null) {
            val days = daysMatch.groupValues[1].toLongOrNull() ?: return null
            if (days in 1..365) {
                return today.plusDays(days).toString() to null
            }
        }

        return null
    }

    internal fun extractExplicitDeadlineFromText(userInput: String, today: LocalDate): String? {
        val norm = stripAccents(userInput)
        when {
            Regex("""\bdepois\s+de\s+amanha\b""").containsMatchIn(norm) -> return today.plusDays(2).toString()
            Regex("""\bamanha\b""").containsMatchIn(norm) -> return today.plusDays(1).toString()
            Regex("""\bhoje\b""").containsMatchIn(norm) -> return today.toString()
        }
        val iso = Regex("""\b(20\d{2}-\d{2}-\d{2})\b""").find(norm)?.groupValues?.get(1)
        if (iso != null) return iso

        val weekdayMap = listOf(
            "segunda" to DayOfWeek.MONDAY,
            "terca" to DayOfWeek.TUESDAY,
            "quarta" to DayOfWeek.WEDNESDAY,
            "quinta" to DayOfWeek.THURSDAY,
            "sexta" to DayOfWeek.FRIDAY,
            "sabado" to DayOfWeek.SATURDAY,
            "domingo" to DayOfWeek.SUNDAY
        )
        for ((word, targetDow) in weekdayMap) {
            if (Regex("""\b$word(?:-feira)?\b""").containsMatchIn(norm)) {
                var candidate = today
                var daysAhead = 0
                while (candidate.dayOfWeek != targetDow || daysAhead == 0) {
                    candidate = candidate.plusDays(1)
                    daysAhead++
                    if (candidate.dayOfWeek == targetDow) break
                }
                return candidate.toString()
            }
        }
        return null
    }

    internal fun extractExplicitTimeFromText(userInput: String): String? {
        val withoutReminderOffset = userInput
            .replace(Regex("""(?iu),?\s*me\s+avisa\s+(?:\d+|uma|um|duas|meia)\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\s+antes\b"""), " ")
            .replace(Regex("""(?iu)\b(?:\d+|uma|um|duas|meia)\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\s+antes\b"""), " ")
        val normalizedInput = normalizeColloquialPtTranscript(withoutReminderOffset)
        val norm = stripAccents(normalizedInput)

        val hhmm = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)(?:\s+da\s+(manha|tarde|noite|madrugada))?\b""")
            .findAll(norm).lastOrNull()
        val spoken = Regex(
            """\b(?:(?:at[eé]\s+(?:as\s+)?|as|de|das|pras)\s+(\d{1,2})(?:\s*e\s*(\d{1,2}))?(?:\s*h(?:oras?)?)?(?:\s+(?:da|de|a|pela)\s+(manha|tarde|noite))?|(\d{1,2})\s*(?:h(?:oras?)?(?:\s*e\s*(\d{1,2}))?|\s+(?:da|de|a|pela)\s+(manha|tarde|noite)))\b"""
        ).findAll(norm).lastOrNull()

        // Se ambos existirem (ex: "07:00 ... às 8 horas"), respeita o horário falado por último na frase
        val useSpoken = spoken != null && (hhmm == null || spoken.range.last > hhmm.range.last)
        if (!useSpoken && hhmm != null) {
            var h = hhmm.groupValues[1].toInt()
            val m = hhmm.groupValues[2].toInt()
            val period = hhmm.groupValues[3]
            if ((period == "tarde" || period == "noite") && h in 1..11) h += 12
            if ((period == "manha" || period == "madrugada") && h == 12) h = 0
            // Em compromissos do dia a dia, horários 1h..5h sem "da manhã/madrugada" são à tarde (13h..17h)
            if (period.isEmpty() && h in 1..5 && !norm.contains("madrugada") && !norm.contains("manha")) {
                h += 12
            }
            return String.format("%02d:%02d", h.coerceIn(0, 23), m.coerceIn(0, 59))
        }

        val match = spoken ?: return null
        val hRaw = match.groupValues[1].ifEmpty { match.groupValues[4] }.toIntOrNull() ?: return null
        val mRaw = match.groupValues[2].ifEmpty { match.groupValues[5] }.toIntOrNull() ?: 0
        val period = match.groupValues[3].ifEmpty { match.groupValues[6] }
        var h = hRaw
        if ((period == "tarde" || period == "noite") && h in 1..11) h += 12
        if (period == "manha" && h == 12) h = 0
        if (h !in 0..23 || mRaw !in 0..59) return null
        return String.format("%02d:%02d", h, mRaw)
    }

    private val amPmTime = Regex("""(?iu)\b(1[0-2]|[1-9])(?::([0-5]\d))?\s*([ap])\.?m\b""")
    private val sentenceBreak = Regex("""(?<=[.!?;])\s+|[\r\n]+""")
    private val selfCorrectionCueRegex = Regex(
        """(?iu)\b(?:opa\s+|ah\s+|pera\s+|espera\s+)?(?:na\s+real\s+n[aã]o|na\s+realidade(?=\s*(?:[,.;:!?]|$)|\s+(?:eu|quero|preciso|vou|tenho|amanh[aã]|hoje|[aà]s|at[eé]|\d{1,2})\b)|na\s+real|na\s+verdade\s+n[aã]o|na\s+verdade|deixa\s+pra\s+l[aá]|esquece\s+o\s+que\s+eu\s+disse|esquece\s+isso|esquece|cancela\s+isso|cancela|acho\s+melhor\s+n[aã]o|melhor\s+n[aã]o|quer\s+dizer|quero\s+dizer|mudei\s+de\s+ideia|pensando\s+bem|ali[aá]s|errei|corrigindo|corrige\s+a[ií]|(?:opa|pera|espera)[\s,]+n[aã]o|n[aã]o[\s,]+(?:pera(?:\s+a[ií])?|espera|calma))\b|(?iu)(?<=[,;])\s*(?:n[aã]o(?:[,\s]+n[aã]o)*|nono|no[,\s]+no)\s*,(?=\s*(?:at[eé]|[aà]s|pras|by|\d))"""
    )
    private val correctionRefersToPreviousTask = Regex(
        """(?iu)(?:fazer\s+)?(?:isso(?:\s+mesmo)?|a\s+mesma\s+coisa)"""
    )
    private val statedCorrectionDate = Regex(
        """(?iu)\b(depois\s+de\s+amanh[aã]|amanh[aã]|hoje|segunda(?:-feira)?|ter[cç]a(?:-feira)?|quarta(?:-feira)?|quinta(?:-feira)?|sexta(?:-feira)?|s[aá]bado|domingo|20\d{2}-\d{2}-\d{2})\b"""
    )

    private val trailingMetaCommandRegex = Regex(
        """(?iu)(?:[\s,.;!?]+(?:t[aá]\s+certo|t[aá]\s+bom|beleza|valeu|ok|viu|por\s+favor|anot[ae]\s+(?:isso(?:\s+a[ií])?|a[ií])(?:\s+ao\s+inv[eé]s(?:\s+disso)?)?|ao\s+inv[eé]s(?:\s+disso)?))+$"""
    )

    internal fun isMetaCommandOnlyTitle(title: String): Boolean {
        val cleaned = title.trim(' ', ',', '.', ';', ':', '!', '?')
        if (cleaned.isBlank()) return true
        return Regex(
            """(?iu)^(?:t[aá]\s+certo|t[aá]\s+bom|beleza|valeu|ok|viu|por\s+favor|anot[ae](?:\s+(?:isso|a[ií]|este|esse))?|fa(?:z|zer)\s+isso|ao\s+inv[eé]s(?:\s+disso)?|esquece(?:\s+isso)?|cancela(?:\s+isso)?)(?:[\s,.;!?]+(?:t[aá]\s+certo|t[aá]\s+bom|beleza|valeu|ok|viu|por\s+favor|anot[ae](?:\s+(?:isso|a[ií]|este|esse))?|fa(?:z|zer)\s+isso|ao\s+inv[eé]s(?:\s+disso)?|a[ií]|isso))*$"""
        ).matches(cleaned)
    }

    internal fun stripCancelledSelfCorrection(userInput: String): String {
        val trimmed = userInput.trim()
        val base = if (!selfCorrectionCueRegex.containsMatchIn(trimmed)) {
            normalizeColloquialPtTranscript(trimmed)
        } else {
            val sentences = mutableListOf<String>()
            for (sentence in normalizeColloquialPtTranscript(trimmed).split(sentenceBreak)) {
                val cue = selfCorrectionCueRegex.find(sentence)
                if (sentences.isNotEmpty() && cue?.range?.first == 0 && sentence.substring(cue.range.last + 1).isNotBlank()) {
                    sentences[sentences.lastIndex] = sentences.last().trimEnd('.', '!', '?', ';') + " " + sentence
                } else {
                    sentences += sentence
                }
            }
            sentences.mapIndexed { index, clause ->
                val pieces = clause.split(selfCorrectionCueRegex)
                val corrected = pieces.drop(1).fold(pieces.first().trim(' ', ',', ';', ':')) { previous, correction ->
                    val next = correction.trim(' ', ',', '.', ';', ':')
                    val nextTitle = stripTimeAndDateTokensForTitle(next)
                    val nextTime = extractExplicitTimeFromText(next)
                    val referenceOnly = nextTime != null && correctionRefersToPreviousTask.matches(nextTitle)
                    when {
                        next.isBlank() -> previous
                        nextTitle.length >= 4 && !referenceOnly -> {
                            val oldTitle = stripTimeAndDateTokensForTitle(previous)
                            val oldDate = statedCorrectionDate.find(previous)?.value?.takeUnless { hasExplicitDateReference(next) }
                            if (oldDate != null && oldTitle.length < 4) "$oldDate $next" else next
                        }
                        else -> {
                            val oldTitle = stripTimeAndDateTokensForTitle(previous)
                            val oldTime = if (nextTime == null) extractExplicitTimeFromText(previous) else null
                            val oldDate = statedCorrectionDate.find(previous)?.value?.takeUnless { hasExplicitDateReference(next) }
                            val schedule = if (referenceOnly) {
                                val afterReference = next.replace(
                                    Regex("""(?iu)^.*?\b(?:isso(?:\s+mesmo)?|a\s+mesma\s+coisa)\b"""), ""
                                ).trim()
                                val statedDate = statedCorrectionDate.find(next)?.value
                                    ?.takeUnless { hasExplicitDateReference(afterReference) }
                                val statedTime = nextTime?.takeUnless { extractExplicitTimeFromText(afterReference) != null }
                                listOfNotNull(statedDate, statedTime?.let { "às $it" }, afterReference).joinToString(" ")
                            } else next
                            listOfNotNull(oldDate, oldTitle, oldTime?.let { "às $it" }, schedule).joinToString(" ")
                        }
                    }
                }
                val ending = clause.lastOrNull()?.takeIf { it in ".!?;" && index < sentences.lastIndex }
                if (ending != null && !corrected.endsWith(ending)) corrected + ending else corrected
            }.joinToString(" ").trim()
        }
        return base.replace(trailingMetaCommandRegex, "").trim()
    }

    private fun stripTimeAndDateTokensForTitle(clause: String): String {
        val normalized = normalizeColloquialPtTranscript(clause)
        var s = normalized.trim()
            .replace(Regex("""^(?iu)(?:classroom\s*:\s*|(?:al[oô]|oi|opa|falou|teste|testando|gravando|ei\s+buddy)\b[\s,.:;-]+)"""), "")
            .replace(Regex("""(?iu),?\s*me\s+avisa\s+(?:\d+|uma|um|duas|meia)\s*(?:min(?:utos?)?|h(?:oras?)?|dias?)\s+antes"""), " ")
            .replace(Regex("""(?iu),?\s*sem\s+(?:aviso|notifica[cç][aã]o)"""), " ")
            .replace(Regex("""(?iu)(?:^|\s)(?:em|daqui(?:\s+a)?)\s+(?:meia\s+hora|(?:um|uma|dois|duas|tr[eê]s|quatro|cinco|seis|sete|oito|nove|dez|onze|doze|quinze|vinte(?:\s+e\s+cinco)?|trinta|quarenta\s+e\s+cinco|\d{1,3})\s*(?:min(?:utos?)?|h(?:oras?)?(?:\s*e\s*(?:meia|\d{1,2})\s*(?:min(?:utos?)?)?)?|dias?|m))(?=\s|$|[.,;:])"""), " ")
            .replace(Regex("""(?iu)(?:^|\s)(?:no\s+|na\s+)?(?:depois\s+de\s+amanh[aã]|amanh[aã]|hoje|segunda(?:-feira)?|ter[cç]a(?:-feira)?|quarta(?:-feira)?|quinta(?:-feira)?|sexta(?:-feira)?|s[aá]bado|domingo)(?=\s|$|[.,;:])"""), " ")
            .replace(Regex("""(?iu)(?:^|\s)(?:(?:at[eé]\s+(?:[aà]s\s+)?|[aà]s\s+|das\s+|pras\s+)\d{1,2}(?::\d{2})?\s*(?:h(?:oras?)?)?|(?:de\s+)?\d{1,2}(?::\d{2}|\s*h(?:oras?)?|\s+(?:da|de|[aà]|pela)\s+(?:manh[aã]|tarde|noite|madrugada)))(?:\s+(?:da|de|[aà]|pela)\s+(?:manh[aã]|tarde|noite|madrugada))?(?=\s|$|[.,;:])"""), " ")
            .replace(Regex("""(?iu)(?<!caf[eé])(?:^|\s)(?:da|de|[aà]|pela)\s+(?:manh[aã]|tarde|noite|madrugada)(?=\s|$|[.,;:])"""), " ")

        val prefixFillerRegex = Regex(
            """^(?iu)\s*(?:ent[aã]o|a[ií]|tipo|olha|bom|eh|é|pois\s+[eé]|me\s+lembra\s+(?:de|para|pra)?|lembrar\s+(?:de|para|pra)?|que\s+eu\s+me\s+avise|me\s+avisa\s+(?:de|para|pra)?|anote\s+a[ií]\s*(?:que)?|anota\s+a[ií]\s*(?:que)?|eu\s+quero\s+anotar\s*(?:que)?|quero\s+anotar\s*(?:que)?|anotar\s*(?:que)?|[eé]\s+para\s+eu|[eé]\s+pra\s+eu|para\s+eu|pra\s+eu|eu\s+quero\s+que|eu\s+quero|quero\s+que|quero|eu\s+vou|vou|eu\s+iria|iria|eu\s+ia|ia|eu\s+preciso(?:\s+de)?|preciso(?:\s+de)?|eu\s+tenho\s+que|tenho\s+que|que\s+eu|para|pra|de|da|do)\s+"""
        )
        var prev: String
        do {
            prev = s
            s = s.replace(prefixFillerRegex, "")
        } while (s != prev && s.isNotBlank())

        return s
            .replace(Regex("""(?iu)\s+(?:anote\s+a[ií]|anota\s+a[ií]|por\s+favor|beleza|t[aá]\s+bom|valeu|ok|viu)$"""), "")
            .replace(Regex("""(?iu)\s+(?:quando\s+der|quando\s+puder|quando\s+sobrar\s+tempo|sem\s+pressa|algum\s+dia|depois|urgente|sem\s+falta)$"""), "")
            .replace(Regex("""^(?iu)urgente[\s,.:;-]+"""), "")
            .replace(Regex("""(?iu)\s+entrega$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim(' ', ',', '.', '-', ';', ':')
    }

    private fun stripLeadingProfileDeclaration(userInput: String): String {
        val trimmed = stripCancelledSelfCorrection(userInput)
        val afterReminderCue = Regex(
            """(?iu)^.+?(?:,\s*|\s+e\s+)(?=(?:me\s+lembra|lembrar|me\s+avisa|(?:eu\s+)?tenho\s+que|(?:eu\s+)?preciso)\b)"""
        ).find(trimmed)
        if (afterReminderCue != null) {
            val prefix = afterReminderCue.value
            val prefixNorm = stripAccents(prefix)
            if (Regex("""\b(entrei|acabei\s+de\s+entrar|sai|tranquei|larguei|jogo|treino|pratico|faco\s+natacao|tenho\s+alergia|sou\s+intolerante|sou\s+vegetarian\w*|sou\s+vegan\w*|tenho\s+um\s+cachorro|tenho\s+um\s+gato|comecei\s+a\s+trabalhar|trabalho\s+como|moro\s+em|mudei\s+para|estudo|curso)\b""").containsMatchIn(prefixNorm)) {
                return trimmed.substring(afterReminderCue.range.last + 1).trim()
            }
        }
        return trimmed
    }

    private fun extractExplicitProfileFactFromSpeech(rawUserInput: String): String? {
        val trimmed = rawUserInput.trim()
        Regex("""(?iu)\b(?:sa[ií]|tranquei|larguei)\s+(?:da|a)\s+(?:faculdade|universidade)\b""").find(trimmed)?.let {
            return "Você saiu da faculdade"
        }
        Regex("""(?iu)\b(?:entrei|acabei\s+de\s+entrar|estou|estudo|curso|cursando)\s+(?:na|no|em)\s+(?:uma\s+)?(?:faculdade|universidade|curso)(?:\s+de\s+([a-záéíóúâêôãõç]+(?:\s+de\s+[a-záéíóúâêôãõç]+|\s+[a-záéíóúâêôãõç]+){0,2}))?\b""").find(trimmed)?.let { m ->
            val rawCourse = m.groupValues[1].trim()
                .replace(Regex("""(?iu)\s+\b(?:e|tenho|preciso|quero|onde|para|pra)\b.*$"""), "")
                .trim()
            return if (rawCourse.length >= 2) {
                "Você estuda na faculdade de $rawCourse"
            } else {
                "Você está estudando numa faculdade"
            }
        }
        Regex("""(?iu)\b(?:eu\s+)?(?:jogo|pratico|treino|fa[cç]o)\s+(v[oô]lei|futebol|basquete|t[eê]nis|handebol|nata[cç][aã]o|corrida)\b""").find(trimmed)?.let { m ->
            val sport = m.groupValues[1].lowercase()
            return if (sport == "natação" || sport == "natacao" || sport == "corrida") {
                "Você pratica $sport"
            } else {
                "Você joga $sport"
            }
        }
        Regex("""(?iu)\b(?:comecei\s+a\s+trabalhar|trabalho)\s+como\s+(desenvolvedor(?:\s+[a-z0-9]+)?|programador(?:\s+[a-z0-9]+)?|engenheiro\s+de\s+software|designer|analista(?:\s+de\s+[a-z0-9]+)?)\b""").find(trimmed)?.let { m ->
            return "Você trabalha como ${m.groupValues[1].trim()}"
        }
        Regex("""(?iu)\btenho\s+alergia\s+a\s+([a-záéíóúâêôãõç]+)\b""").find(trimmed)?.let { m ->
            return "Você tem alergia a ${m.groupValues[1].lowercase()}"
        }
        Regex("""(?iu)\bsou\s+(vegetarian[oa]|vegan[oa]|intolerante\s+a\s+lactose)\b""").find(trimmed)?.let { m ->
            return "Você é ${m.groupValues[1].lowercase()}"
        }
        Regex("""(?iu)\b(?:moro\s+em|mudei\s+para)\s+([A-ZÁÉÍÓÚÂÊÔÃÕÇ][a-záéíóúâêôãõç]+(?:\s+[A-ZÁÉÍÓÚÂÊÔÃÕÇ][a-záéíóúâêôãõç]+)?)\b""").find(trimmed)?.let { m ->
            return "Você mora em ${m.groupValues[1].trim()}"
        }
        Regex("""(?iu)\btenho\s+um\s+(cachorro|gato)\b""").find(trimmed)?.let { m ->
            return "Você tem um ${m.groupValues[1].lowercase()}"
        }
        return null
    }

    internal fun resolveClauseForOperation(
        opTitle: String,
        opIndex: Int,
        clauses: List<String>,
        fallbackInput: String
    ): String {
        val taskInput = stripLeadingProfileDeclaration(fallbackInput)
        if (clauses.size <= 1) return taskInput
        val titleWords = stripAccents(opTitle)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 }
            .toSet()
        val positionalClause = clauses.getOrElse(opIndex) { clauses.last() }
        if (titleWords.isNotEmpty()) {
            fun scoreClause(clause: String): Int {
                val clauseWords = stripAccents(clause).split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }.toSet()
                return titleWords.count { w -> clauseWords.any { cw -> cw.take(4) == w.take(4) } }
            }
            val posScore = scoreClause(positionalClause)
            val bestClause = clauses.maxByOrNull { scoreClause(it) }
            if (bestClause != null) {
                val bestScore = scoreClause(bestClause)
                if (bestScore > posScore) return bestClause
                if (posScore > 0) return positionalClause
            }
        }
        return positionalClause
    }

    private fun findMentionedSection(
        userInput: String,
        configuredSections: List<SectionRuleConfig>,
        fullActiveInput: String = userInput
    ): String? {
        val activeClause = stripLeadingProfileDeclaration(userInput)
        val normInput = stripAccents(activeClause)
        configuredSections.firstOrNull { sec ->
            val normSec = stripAccents(sec.name.trim())
            normSec.length >= 3 && !normSec.equals("geral", ignoreCase = true) &&
                Regex("""\b${Regex.escape(normSec)}s?\b""").containsMatchIn(normInput)
        }?.name?.let { return it }

        val estudoSec = configuredSections.firstOrNull {
            val n = stripAccents(it.name.trim()).lowercase()
            n == "estudo" || n == "estudos"
        }?.name
        val faculdadeSec = configuredSections.firstOrNull {
            stripAccents(it.name.trim()).equals("faculdade", ignoreCase = true)
        }?.name
        val trabalhoSec = configuredSections.firstOrNull {
            stripAccents(it.name.trim()).equals("trabalho", ignoreCase = true)
        }?.name
        val exercicioSec = configuredSections.firstOrNull {
            val n = stripAccents(it.name.trim()).lowercase()
            n == "exercicio" || n == "exercicios" || n == "treino"
        }?.name

        val normFull = stripAccents(fullActiveInput)
        val positiveCollegeProfile = Regex("""\b(entrei|acabei\s+de\s+entrar|estou|estudo|curso|cursando)\s+(?:na|no|em)\s+(?:uma\s+)?(?:faculdade|universidade)""").containsMatchIn(normFull)

        // 1) Faculdade explícita (sempre tem prioridade quando menciona termos acadêmicos específicos)
        if (faculdadeSec != null &&
            (Regex("""\b(classroom|tcc|orientador|coordenador|seminario\s+de|secretaria\s+da\s+faculdade|biblioteca\s+da\s+faculdade|universidade|portal\s+da\s+faculdade|professor\s+da\s+faculdade|trabalho\s+da\s+faculdade|prova\s+da\s+faculdade)\b""").containsMatchIn(normInput) ||
                (estudoSec == null && Regex("""\b(provas?\s+de|trabalhos?\s+de|calculo|algebra|fisica|quimica|estrutura\s+de\s+dados|banco\s+de\s+dados|quiz\s+de|listas?\s+de|laboratorio\s+de)\b""").containsMatchIn(normInput)) ||
                (estudoSec == null && positiveCollegeProfile && Regex("""\b(jaleco|aula|disciplina|professor|prova|seminario)\b""").containsMatchIn(normInput)))
        ) {
            return faculdadeSec
        }

        // 2) Estudo / Estudos (certificados, cursos, estudar, revisar, provas/matérias quando Estudo está configurado)
        if (estudoSec != null &&
            Regex("""\b(estudar|estudando|estude|certificad[oa]s?|certificac(?:ao|oes)|cursos?|bootcamp|revisar|revisao|simulados?|apostilas?|aprender|praticar|provas?\s+de|estudar\s+pra|estudar\s+para|logica|algoritmos?|programacao|ingles|idiomas?|leitura|flashcards?|resumo\s+de)\b""").containsMatchIn(normInput)
        ) {
            return estudoSec
        }

        // 3) Trabalho
        if (trabalhoSec != null &&
            Regex("""\b(trabalhar|reuniao|reunioes|clientes?|chefe|gestor|empresa|escritorio|expediente|sprint|deploy|relatorios?|planilhas?|demandas?|pull\s+request|entrevista\s+de\s+emprego|curriculo|freela|freelance)\b""").containsMatchIn(normInput)
        ) {
            return trabalhoSec
        }

        // 4) Exercício
        if (exercicioSec != null &&
            Regex("""\b(academia|treinos?|treinar|musculacao|correr|corrida|caminhada|natacao|futebol|basquete|tenis|esportes?|pedalar|alongamento|cardio|crossfit|pilates|yoga|esteira)\b""").containsMatchIn(normInput)
        ) {
            return exercicioSec
        }

        return null
    }

    /**
     * Usa a transcrição do Whisper (`small`) como âncora para o título:
     * Se o Qwen 0.5B alucinar um título que não tem relação com o que o Whisper ouviu,
     * usa o título limpo direto da fala do Whisper.
     */
    internal fun anchorTitleToWhisperInput(slmTitle: String, rawUserInput: String): String {
        val whisperTitle = cleanSpokenTitle(rawUserInput)
        val cleanedSlmTitle = cleanSpokenTitle(slmTitle).ifBlank { slmTitle.trim() }
        if (whisperTitle.length < 3) return cleanedSlmTitle
        val bareActionVerbs = setOf(
            "comer", "fazer", "comprar", "ir", "estudar", "pagar", "ver", "ler",
            "levar", "pegar", "mandar", "enviar", "marcar", "entregar", "revisar", "ligar"
        )
        val slmTokenCount = stripAccents(cleanedSlmTitle).split(Regex("""[^a-z0-9]+""")).count { it.isNotEmpty() }
        val whisperTokenCount = stripAccents(whisperTitle).split(Regex("""[^a-z0-9]+""")).count { it.isNotEmpty() }
        if (slmTokenCount == 1 && stripAccents(cleanedSlmTitle) in bareActionVerbs && whisperTokenCount >= 2) {
            return whisperTitle
        }
        val stopWords = setOf("para", "com", "sobre", "fazer", "falar", "lembrar", "quero", "hoje", "amanha")
        val slmWords = stripAccents(cleanedSlmTitle)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 && it !in stopWords }
        val inputWords = stripAccents(rawUserInput)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 }
            .toSet()
        // Bloqueia alucinações como "Falar com Chico" se as palavras-chave do título não existem na fala
        val hasRealOverlap = slmWords.isNotEmpty() && slmWords.any { it in inputWords }
        return if (hasRealOverlap && cleanedSlmTitle.length in 3..80) cleanedSlmTitle else whisperTitle
    }

    private val requirementSentence = Regex(
        """(?iu)\b(?:faz(?:em)?\s+parte\s+d[oa]\s+(?:mesm[oa]\s+)?(?:trabalho|relat[oó]rio|entrega|atividade)|precis(?:a|am)\s+constar|(?:[eé]|s[aã]o)\s+obrigat[oó]ri[oa]s?)\b"""
    )
    private val deliverableWithMaterials = Regex(
        """(?iu)\b(?:entregar|enviar|apresentar)\b.*?\b(?:trabalho|relat[oó]rio|atividade|projeto)\b.*?\bcom\s+(.+)"""
    )

    internal fun sanitizeAndAnchorNotes(
        rawNotes: String?,
        cleanTitle: String,
        rawUserInput: String,
        time: String?,
        deadline: String?,
        cancelledPrefix: String = ""
    ): String {
        var candidate = rawNotes?.trim().orEmpty()
        if (rawUserInput.isBlank()) return candidate

        val sentences = rawUserInput.split(sentenceBreak)
        val inlineMaterials = deliverableWithMaterials.find(sentences.first())?.groupValues?.get(1)
        val instructions = (listOfNotNull(inlineMaterials) + sentences.filter(requirementSentence::containsMatchIn))
            .map { it.trim(' ', '.', ';').replaceFirstChar(Char::uppercaseChar) }
            .filter(String::isNotBlank)
            .distinct()
        // Remove repetição do título no começo da descrição (já exibido acima no card)
        val escapedTitle = Regex.escape(cleanTitle)
        val strippedTitlePrefix = candidate.replace(
            Regex("""^(?iu)$escapedTitle(?:\s*\([^)]*\))?(?:\s+(?:hoje|amanh[aã]|às\s+\d{1,2}[:h]\d{0,2}))?\s*[!.,:—\-]+\s*"""),
            ""
        ).trim()
        if (strippedTitlePrefix.isNotEmpty()) {
            candidate = strippedTitlePrefix.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase() else it.toString()
            }
        }

        val normInput = stripAccents("$cleanTitle $rawUserInput")
        val normNotes = stripAccents(candidate)

        val leakedCancelledTopic = if (cancelledPrefix.isNotBlank()) {
            val activeWords = normInput.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }.toSet()
            val cancelledOnlyWords = stripAccents(cancelledPrefix).split(Regex("""[^a-z0-9]+"""))
                .filter { it.length >= 4 && it !in activeWords }
                .toSet()
            normNotes.split(Regex("""[^a-z0-9]+""")).any { it in cancelledOnlyWords }
        } else {
            false
        }

        // Bloqueia vazamento de exemplos do prompt (ex: comida/escuro/faculdade quando o usuário falou outra tarefa)
        val leakedPromptClock = Regex("""\b\d{2}:\d{2}\b""").findAll(normNotes).any { match ->
            match.value != time && !normInput.contains(match.value)
        }
        val suspiciousPromptAnchors = listOf(
            "faculdade", "matematica", "caderno", "racao", "comida", "boleto",
            "escuro", "energia", "luz", "pet", "redes", "violao", "carro"
        )
        val leakedTopic = leakedCancelledTopic || suspiciousPromptAnchors.any { anchor ->
            normNotes.contains(anchor) && !normInput.contains(anchor)
        }

        val genericNoteStopWords = setOf(
            "para", "como", "sobre", "fazer", "falar", "lembrar", "lembra", "quero",
            "preciso", "tenho", "hoje", "amanha", "segunda", "terca", "quarta",
            "quinta", "sexta", "sabado", "domingo", "feira", "horas", "hora",
            "comprar", "estudar", "levar", "buscar", "pagar", "marcar", "ligar", "passar"
        )
        val inputWords = normInput.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 && it !in genericNoteStopWords }
            .toSet()
        val noteWords = normNotes.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 && it !in genericNoteStopWords }
        val hasTopicOverlap = inputWords.isEmpty() || noteWords.any { w ->
            inputWords.any { it.take(4) == w.take(4) }
        }

        val normTitleOnly = stripAccents(cleanTitle)
        val echoesTitleOnly = normNotes == normTitleOnly ||
            normTitleOnly.startsWith(normNotes) ||
            (normNotes.startsWith(normTitleOnly) && candidate.length < normTitleOnly.length + 18)
        val hasBuddyPersonality = candidate.length >= 26 && !echoesTitleOnly
        val candidateTerms = titleTerms(candidate)
        val keptRequirements = instructions.all { candidateTerms.containsAll(titleTerms(it)) }

        if (candidate.isNotBlank() && !leakedPromptClock && !leakedTopic && hasTopicOverlap &&
            hasBuddyPersonality && keptRequirements
        ) {
            val hasKaomoji = com.aragao.vab.core.ai.BuddyNotePrompt.containsKaomoji(candidate)
            return if (hasKaomoji) candidate else "$candidate ( •̀_•́ )"
        }
        if (instructions.isNotEmpty()) return instructions.joinToString(". ", postfix = ". ( •̀_•́ )")

        // Deixa a descrição vazia por padrão quando o usuário não ditou detalhes extras:
        // o job próprio de personalidade do Buddy preenche no tempo livre.
        return ""
    }

    internal fun cleanSpokenTitle(userInput: String): String {
        val activeClause = stripLeadingProfileDeclaration(userInput)
        var cleanTitle = stripTimeAndDateTokensForTitle(activeClause)

        if (cleanTitle.length < 3) {
            val normalized = normalizeColloquialPtTranscript(activeClause)
            cleanTitle = normalized.trim()
                .replace(Regex("""^(?iu)(?:al[oô]|teste|testando)[\s,.:;-]+"""), "")
                .trim()
        }
        return cleanTitle.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    /**
     * Divide frases compostas em múltiplos lembretes quando o usuário pede 2 ou mais tarefas
     * na mesma fala (ex: "lembrar sábado para ir ao médico fazer exames e também domingo criar um aquário").
     */
    internal fun splitCompoundClauses(userInput: String): List<String> {
        val active = stripLeadingProfileDeclaration(userInput)
        val normalized = normalizeColloquialPtTranscript(active).trim()
        val splitRegex = Regex(
            """(?iu)\s+(?:e\s+tamb[eé]m\s+|e\s+depois\s+(?!de\s+amanh[aã])|al[eé]m\s+disso\s+|e\s+(?=(?:no\s+|na\s+)?(?:s[aá]bado|domingo|segunda|ter[cç]a|quarta|quinta|sexta|depois\s+de\s+amanh[aã]|amanh[aã]|hoje)\b)|e\s+(?=(?:[aà]s|de)\s+\d{1,2}))"""
        )
        // Keep descriptive sentences with their task. Start a new clause at a new request or schedule.
        val newSentence = Regex(
            """(?iu)(?<=[.!?;])\s+(?=(?:(?:na|no)\s+)?(?:hoje|amanh[aã]|(?:depois\s+de\s+)?amanh[aã]|segunda|ter[cç]a|quarta|quinta|sexta|s[aá]bado|domingo|[aà]s\s+\d|(?:(?:e|tamb[eé]m)\s+)*(?:preciso|tenho\s+que|vou|quero|me\s+lembr[ae]|j[aá]\s+terminei|remarc\w*|adi[ae]\b|joga\b|passa\b|muda\b|empurra\b)))"""
        )
        val initialParts = normalized.split(newSentence).flatMap { it.split(splitRegex) }
            .map { it.trim(' ', ',', '.', ';') }
            .filter { it.length >= 4 }

        val timeThenAndRegex = Regex(
            """(?iu)^(.{10,}?(?:\b\d{1,2}:\d{2}|\b\d{1,2}\s*h(?:oras?)?)(?:\s+(?:da|de|[aà])\s+(?:manh[aã]|tarde|noite))?)\s+e\s+(?!(?:para|pr[ao]s?|n[ao]s?|ao|aos|com)\b)(.{6,})$"""
        )
        val expanded = mutableListOf<String>()
        for (part in initialParts) {
            val match = timeThenAndRegex.find(part)
            if (match != null) {
                expanded.add(match.groupValues[1].trim(' ', ',', '.', ';'))
                expanded.add(match.groupValues[2].trim(' ', ',', '.', ';'))
            } else {
                expanded.add(part)
            }
        }
        if (expanded.size < 2) return listOf(normalized)
        return expanded.filterNot { generalPlanningOpener.matches(stripAccents(it)) }.ifEmpty { expanded }
    }

    private val generalPlanningOpener = Regex(
        """^(?:(?:eu\s+)?(?:quero|preciso|vou|tenho\s+que)\s+)?(?:organizar|planejar)\s+(?:a|minha)\s+semana$"""
    )

    private val completeDirective = Regex(
        """(?iu)^(?:j[aá]\s+)?(?:terminei|conclu[ií]|finalizei)\s+(.+)$"""
    )

    private val rescheduleDirective = Regex(
        """(?iu)^(?:(?:quero|preciso|por\s+favor)\s+)?(?:remarc(?:ar|a|e)|adi(?:ar|a|e))\s+(.+)$"""
    )

    private val newTaskDirective = Regex(
        """(?iu)^(?:tamb[eé]m\s+)?(?:(?:eu\s+)?(?:preciso|quero|tenho\s+que|vou)|me\s+lembr[ae])\b"""
    )

    internal fun isNewTaskRequest(clause: String): Boolean = newTaskDirective.containsMatchIn(clause)

    private val existingTaskDirective = Regex(
        """(?iu)^(?:(?:quero|preciso|por\s+favor)\s+)?(?:(?:j[aá]\s+)?(?:terminei|conclu[ií]|finalizei)|remarc(?:ar|a|e)|adi(?:ar|a|e)|atualiz(?:ar|a|e)\s+(?:o|a)\s+ticket)\b"""
    )

    private val fillerStopWords = setOf(
        "teste", "testando", "alo", "oi", "ola", "opa", "ei", "buddy", "hm", "hum", "hmmm",
        "um", "dois", "tres", "1", "2", "3", "som", "microfone", "gravando", "ok",
        "ta", "bom", "obrigado", "valeu", "nada", "nao", "so", "isso", "ah", "eh",
        "esbarrei", "botao", "engano", "desculpa", "apertei", "querer", "ignora", "esqueci"
    )

    private val dismissedCapture = Regex(
        """(?iu)\b(nada\s+n[aã]o|esbarrei(?:\s+no\s+bot[aã]o)?|apertei\s+sem\s+querer|esqueci\s+o\s+que\s+(?:eu\s+)?ia\s+falar|n[aã]o\s+precisa\s+anotar|n[aã]o\s+anot[ae]\s+nada|cancela\s+tudo|esquece\s+tudo|apaga\s+tudo|ignora\s+isso|s[oó]\s+testando|teste\s+de\s+(?:som|microfone|[aá]udio|voz)|testando\s+(?:o\s+)?(?:microfone|[aá]udio|som|1|um)|gravando\s+teste|tudo\s+bem\s+buddy|oi\s+buddy\s+tudo\s+bem|bom\s+dia\s+buddy|boa\s+tarde\s+buddy|boa\s+noite\s+buddy)\b"""
    )

    private val pureGeneralQuestion = Regex(
        """(?iu)^(?:(?:ei|oi|ol[aá]|opa)\s+(?:buddy\s+)?)?(?:(?:voc[eê]\s+)?sabe\s+)?(?:que\s+horas\s+s[aã]o|qual\s+[eé]\s+(?:a|o)\s+|quem\s+(?:[eé]|foi|descobriu)|como\s+(?:faz(?:er)?|funciona|se\s+faz)|o\s+que\s+[eé]\s+|quanto\s+(?:[eé]|custa|d[aá])|onde\s+fica)\b"""
    )

    internal fun isPureGeneralQuestion(input: String): Boolean {
        val trimmed = input.trim()
        if (!pureGeneralQuestion.containsMatchIn(trimmed)) return false
        val hasTaskIntent = Regex("""(?iu)\b(me\s+lembr[ae]|lembrar\s+de|anot[ae]|preciso|tenho\s+que|marcar|agendar|pesquisar)\b""")
            .containsMatchIn(trimmed)
        return !hasTaskIntent
    }

    internal fun isDismissedCapture(input: String): Boolean =
        dismissedCapture.containsMatchIn(input) || isPureGeneralQuestion(input)

    /**
     * Garante que:
     * 1) Frases compostas ("sábado ir ao médico e também domingo criar um aquário") gerem 2 tickets separados;
     * 2) Falsos INVALIDO do modelo 0.5B sejam resgatados;
     * 3) O campo `reasoning` explique claramente o que o usuário requisitou.
     */
    fun rescueFalseInvalidIfNeeded(
        userInput: String,
        decision: DecisionPayload,
        configuredSections: List<SectionRuleConfig>,
        today: LocalDate = LocalDate.now(),
        board: MarkdownBoard? = null
    ): DecisionPayload {
        if (isDismissedCapture(userInput)) {
            return DecisionPayload(
                reasoning = decision.reasoning.ifBlank { "Entrada sem tarefa ou lembrete real." },
                status = "INVALIDO",
                invalid_reason = decision.invalid_reason ?: "Ruído ou acionamento acidental sem tarefa.",
                operations = emptyList()
            )
        }
        val normalized = stripAccents(userInput)
        val tokens = normalized.split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }
        val meaningfulTokens = tokens.filter {
            it !in fillerStopWords && !it.matches(Regex("""^h+u*m+$""")) && it.length >= 2
        }

        if (meaningfulTokens.size < 2) {
            return DecisionPayload(
                reasoning = decision.reasoning.ifBlank { "Entrada sem tarefa ou lembrete real." },
                status = "INVALIDO",
                invalid_reason = decision.invalid_reason ?: "Ruído ou acionamento acidental sem tarefa.",
                operations = emptyList()
            )
        }

        val clauses = splitCompoundClauses(userInput)
        val grounded = board?.let {
            groundExplicitEdits(it, clauses, decision.operations, configuredSections, today)
        } ?: decision.operations
        val effective = if (grounded != decision.operations && grounded.isNotEmpty()) {
            decision.copy(status = "VALIDO", invalid_reason = null, operations = grounded)
        } else {
            decision
        }

        if (clauses.all(existingTaskDirective::containsMatchIn) &&
            effective.operations.none { it.op == "update" || it.op == "complete" }
        ) {
            return DecisionPayload(
                reasoning = "Nenhuma tarefa existente pôde ser identificada.",
                status = "INVALIDO",
                invalid_reason = "Informe o nome da tarefa existente."
            )
        }

        if (clauses.size >= 2 && effective.operations.size <= clauses.size &&
            clauses.none(existingTaskDirective::containsMatchIn) && effective.operations.all { it.op == "create" }
        ) {
            return reconcileTaskClauses(clauses, effective, configuredSections, today)
        }
        if (effective.isValidDecision && effective.operations.isNotEmpty()) return effective
        return buildDecisionFromClauses(clauses, configuredSections, today, effective.memory_update)
    }

    private fun reconcileTaskClauses(
        clauses: List<String>,
        decision: DecisionPayload,
        sections: List<SectionRuleConfig>,
        today: LocalDate
    ): DecisionPayload {
        val primary = clauses.map { sentenceBreak.split(it, limit = 2).first().trimEnd('.', ';') }
        val fallback = buildDecisionFromClauses(primary, sections, today, decision.memory_update)
        if (decision.operations.size <= 1) return fallback

        val indices = primary.indices.toMutableSet()
        val matched = mutableMapOf<Int, TicketOperation>()
        for (operation in decision.operations) {
            val title = titleTerms(operation.title.orEmpty())
            val best = indices.map { it to title.intersect(titleTerms(primary[it])).size }
                .maxByOrNull { it.second }
            if (best != null && best.second > 0) {
                matched[best.first] = operation
                indices.remove(best.first)
            }
        }
        if (indices.isEmpty()) return decision

        return fallback.copy(operations = primary.indices.map { matched[it] ?: fallback.operations[it] })
    }

    private fun titleTerms(text: String): Set<String> =
        stripAccents(text).split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 }
            .map { it.take(4) }
            .toSet()

    internal fun buildDecisionFromClauses(
        clauses: List<String>,
        configuredSections: List<SectionRuleConfig>,
        today: LocalDate,
        memoryUpdate: String? = null,
        nowTime: LocalTime = LocalTime.now()
    ): DecisionPayload {
        val defaultSection = configuredSections.firstOrNull()?.name ?: "Geral"
        val ops = mutableListOf<TicketOperation>()
        val reasoningParts = mutableListOf<String>()

        clauses.forEachIndexed { idx, clause ->
            val rel = extractRelativeScheduleFromText(clause, today, nowTime)
            val deadline = extractExplicitDeadlineFromText(clause, today) ?: rel?.first
            val time = extractExplicitTimeFromText(clause) ?: rel?.second
            val title = cleanSpokenTitle(clause)
            val section = findMentionedSection(clause, configuredSections) ?: defaultSection
            val hasSchedule = deadline != null || time != null
            val notifyMin = sanitizeNotifyBeforeMinutes(null, deadline, time, clause, today, nowTime)
            val priority = if (deadline == today.toString()) "P1" else if (hasSchedule) "P2" else "P3"

            ops.add(
                TicketOperation(
                    op = "create",
                    section = section,
                    priority = priority,
                    title = title,
                    deadline = deadline,
                    time = time,
                    reminder_hours = notifyMin,
                    notes = ""
                )
            )

            val whenDesc = listOfNotNull(
                deadline?.let { "data $it" },
                time?.let { "às $it" }
            ).joinToString(" ")
            reasoningParts.add(
                if (whenDesc.isNotEmpty()) {
                    "(${idx + 1}) \"$title\" ($whenDesc, notificar 30min antes)"
                } else {
                    "(${idx + 1}) \"$title\" (sem data/hora específica)"
                }
            )
        }

        val reasoningText = if (ops.size > 1) {
            "O usuário requisitou ${ops.size} tarefas distintas na mesma frase: ${reasoningParts.joinToString("; ")}."
        } else {
            "O usuário requisitou o lembrete ${reasoningParts.first()}."
        }

        return DecisionPayload(
            reasoning = reasoningText,
            memory_update = memoryUpdate,
            status = "VALIDO",
            invalid_reason = null,
            operations = ops
        )
    }
}
