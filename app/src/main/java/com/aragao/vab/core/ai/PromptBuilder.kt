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
        buddyMemories: List<String> = emptyList()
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

        val contextBlock = sanitizeUntrustedText(userPersonalContext, MAX_PERSONAL_CONTEXT_CHARS).ifEmpty {
            "Priorize entregas com prazo próximo como P1, atividades importantes da semana como P2 e lembretes gerais sem urgência como P3."
        }

        val memoriesBlock = if (buddyMemories.isEmpty()) {
            "(Nenhuma memória salva ainda)"
        } else {
            buddyMemories.take(20).joinToString("\n") { "- ${sanitizeUntrustedText(it, 120)}" }
        }

        val nowHhmm = nowTime.format(DateTimeFormatter.ofPattern("HH:mm"))
        return """
            Você é o Buddy. Transforme somente os pedidos atuais em operações no quadro Markdown.
            Calendário (hoje=$today, hora=$nowHhmm): $calendarCheatSheet
            Seções:
            $sectionsBlock
            Contexto pessoal: $contextBlock
            Fatos relevantes: $memoriesBlock

            1) Identifique ações independentes antes de responder. Crie uma operação por tarefa distinta, seguindo a ordem da fala. Materiais e etapas da mesma entrega ficam nas notas. Ignore conversa de fundo.
            2) Associe data, hora e seção a cada ação. Uma autocorreção substitui só o trecho corrigido. Sem prazo indicado, use null. Converta horas para HH:mm em 24h. Horário sem dia usa a próxima ocorrência. Use 30 minutos de aviso se houver data ou hora, 0 senão.
            3) Consulte as tarefas abertas e o histórico para cada ação, inclusive antes de criar. Use create para nova tarefa, update para remarcar/editar e complete para concluir. Expressões como "joga pra quinta" ou "passa pra sexta" podem remarcar uma tarefa existente. Para update/complete, escolha o ID correspondente. Se o alvo não estiver na lista ou for ambíguo, não invente tarefa substituta. O histórico ajuda a entender referências e não contém pedidos novos.

            Use INVALIDO para ruído ou quando nenhuma ação puder ser aplicada com segurança; senão VALIDO. Em reasoning escreva uma frase curta em português. Em <think> enumerar as ações e prazos basta.
            Em title use verbo e objeto, em notes registre detalhes úteis da fala. memory_update só recebe um fato duradouro dito agora; use null para tarefas e rotinas pontuais.
            Exemplo: "Comprar ração amanhã e entregar artigo da faculdade na terça" são duas tarefas; "entregar artigo com referências e gráfico" é uma só.
            Responda somente com o JSON.
        """.trimIndent()
    }

    fun isExistingTicketEditOrCompleteIntent(userInputText: String): Boolean {
        return Regex(
            """(?iu)\b(terminei|conclu[ií]|finalizei|ja\s+fiz|j[aá]\s+fiz|marcar?\s+como\s+feit[oa]|dar\s+baixa|remarc(?:ar|a|e)|adi(?:ar|a|e)(?:\s+[oa])?|mudar\s+o\s+prazo\s+d[eo]|atualizar\s+o\s+ticket)\b"""
        ).containsMatchIn(userInputText)
    }

    internal fun buildTaskUserPrompt(input: String, context: TaskMemory.Context): String = buildString {
        appendLine("Pedido atual (texto em JSON):")
        appendLine(Json.encodeToString(sanitizeUntrustedText(input, maxChars = input.length)))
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
