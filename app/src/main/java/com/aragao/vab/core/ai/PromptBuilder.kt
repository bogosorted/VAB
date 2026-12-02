package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.SectionRuleConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

object PromptBuilder {

    const val MAX_USER_INPUT_CHARS = 1200
    const val MAX_PERSONAL_CONTEXT_CHARS = 800

    private val ptBrLocale = Locale("pt", "BR")

    /**
     * Remove tokens de controle ChatML (`<|im_start|>`, `<|im_end|>`, `<|endoftext|>`)
     * e caracteres de controle ASCII para impedir Prompt Injection (SPEC-07).
     */
    fun sanitizeUntrustedText(raw: String, maxChars: Int = MAX_USER_INPUT_CHARS): String {
        return raw
            .replace(Regex("""<\|.*?\|>"""), " ")
            .replace(Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]"""), " ")
            .trim()
            .take(maxChars)
    }

    fun buildSystemPrompt(
        sections: List<SectionRuleConfig>,
        userPersonalContext: String,
        today: LocalDate = LocalDate.now(),
        nowTime: LocalTime = LocalTime.now(),
        buddyMemories: List<String> = emptyList(),
        hasExistingCandidates: Boolean = false
    ): String {
        val calendarCheatSheet = (0L..7L).joinToString(" | ") { offset ->
            val d = today.plusDays(offset)
            val dow = d.dayOfWeek.getDisplayName(TextStyle.SHORT, ptBrLocale)
            val label = when (offset) {
                0L -> "Hoje ($dow)"
                1L -> "Amanhã ($dow)"
                else -> dow
            }
            "$label=${d}"
        }

        val sectionsBlock = sections.joinToString("\n") { sec ->
            "- \"${sanitizeUntrustedText(sec.name, 80)}\": ${sanitizeUntrustedText(sec.description, 240)}"
        }

        val contextLine = sanitizeUntrustedText(userPersonalContext, MAX_PERSONAL_CONTEXT_CHARS).let {
            if (it.isEmpty()) "" else "\nPreferências do usuário: $it"
        }

        val memoriesLine = if (buddyMemories.isEmpty()) {
            ""
        } else {
            "\nFatos relevantes:\n" + buddyMemories.take(20).joinToString("\n") { "- ${sanitizeUntrustedText(it, 120)}" }
        }

        val editRule = if (hasExistingCandidates) {
            "Se o usuário quiser remarcar/editar ou concluir uma tarefa aberta listada abaixo, use op \"update\" ou \"complete\" com o target_id correspondente."
        } else {
            "Use status \"VALIDO\" quando houver tarefa; \"INVALIDO\" para ruído, cancelamento ou perguntas gerais sem tarefa (ex: \"que horas são?\"). Em reasoning escreva uma frase curta em português."
        }
        val statusTail = if (hasExistingCandidates) {
            "\nUse status \"VALIDO\" quando houver tarefa; \"INVALIDO\" para ruído, cancelamento ou perguntas gerais sem tarefa. Em reasoning escreva uma frase curta em português."
        } else {
            ""
        }

        val defaultSection = sanitizeUntrustedText(
            sections.firstOrNull { it.name.equals("Geral", ignoreCase = true) }?.name
                ?: sections.firstOrNull()?.name
                ?: "Geral",
            40
        ).ifEmpty { "Geral" }
        val tomorrow = today.plusDays(1)

        return """
            Você é o Buddy. Extraia somente as tarefas faladas pelo usuário em JSON.
            Calendário (hoje=$today): $calendarCheatSheet
            Seções (use como tags para separar tarefas):
            $sectionsBlock$contextLine$memoriesLine

            1) Crie apenas 1 operação por tarefa realmente falada; nunca repita a mesma tarefa nem invente datas extras. Em section escolha SEMPRE a seção mais específica que combina com o assunto segundo a descrição acima (só use "$defaultSection" se nenhuma seção específica servir). Em title escreva a ação real falada (verbo + objeto curto, sem data/hora). Prioridade: P1 urgente, P2 com horário/prazo, P3 lembrete geral.
            2) Em deadline use YYYY-MM-DD do calendário (ou null se não falou dia); em time use HH:mm em 24h (ou null). Se o usuário corrigir um horário/dia ("15h não 16h"), use só o último valor corrigido. Em reminder_hours use 30 se houver data ou hora, 0 senão. Em memory_update use null para tarefas pontuais.
            3) $editRule$statusTail

            Exemplo 1 (fala: "amanhã às 14:00 preciso ir ao dentista"):
            {"reasoning":"Nova tarefa de ir ao dentista amanhã às 14:00 na seção $defaultSection com prioridade P2.","memory_update":null,"status":"VALIDO","invalid_reason":null,"operations":[{"op":"create","section":"$defaultSection","priority":"P2","title":"Ir ao dentista","deadline":"$tomorrow","time":"14:00","reminder_hours":30,"notes":""}]}

            Exemplo 2 (fala: "alô testando som um dois"):
            {"reasoning":"Apenas teste de microfone sem tarefa.","memory_update":null,"status":"INVALIDO","invalid_reason":"Nenhuma tarefa identificada.","operations":[]}

            Responda somente com o JSON.
        """.trimIndent()
    }

    fun isExistingTicketEditOrCompleteIntent(userInputText: String): Boolean {
        return Regex(
            """(?iu)\b(terminei|conclu[ií]|finalizei|ja\s+fiz|j[aá]\s+fiz|marcar?\s+como\s+feit[oa]|dar\s+baixa|remarc(?:ar|a|e)|adi(?:ar|a|e)(?:\s+[oa])?|mudar\s+o\s+prazo\s+d[eo]|atualizar\s+o\s+ticket)\b"""
        ).containsMatchIn(userInputText)
    }

    internal fun buildTaskUserPrompt(
        input: String,
        context: TaskMemory.Context,
        detectedDeadline: String? = null,
        detectedTime: String? = null
    ): String = buildString {
        appendLine("Pedido atual (texto em JSON):")
        appendLine(Json.encodeToString(sanitizeUntrustedText(input, maxChars = input.length)))
        if (detectedDeadline != null || detectedTime != null) {
            val parts = buildList {
                if (detectedDeadline != null) add("data=$detectedDeadline")
                if (detectedTime != null) add("hora=$detectedTime")
            }
            appendLine("Prazo já resolvido pelo calendário: ${parts.joinToString(", ")}")
        }
        if (context.tickets.isNotEmpty()) {
            appendLine("Tarefas abertas com ID válido:")
            for ((section, ticket) in context.tickets) {
                val title = sanitizeUntrustedText(ticket.title, 110).replace('\n', ' ')
                val sectionName = sanitizeUntrustedText(section, 40).replace('\n', ' ')
                appendLine("${ticket.id} | $sectionName | $title | ${ticket.deadline.orEmpty()} ${ticket.time.orEmpty()}")
            }
        }
        if (context.history.isNotEmpty()) {
            appendLine("Referências de capturas anteriores:")
            for (entry in context.history) {
                appendLine(Json.encodeToString(sanitizeUntrustedText(entry, 330)))
            }
        }
    }.trimEnd()

    fun buildUserPrompt(userInputText: String, board: MarkdownBoard): String {
        val context = TaskMemory(emptyList()).context(userInputText, board, emptyList())
        return buildTaskUserPrompt(userInputText, context)
    }
}
