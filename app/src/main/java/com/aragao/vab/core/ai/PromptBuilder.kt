package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.SectionRuleConfig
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

        val defaultSection = sections.firstOrNull()?.name ?: "Geral"
        val nowHhmm = nowTime.format(DateTimeFormatter.ofPattern("HH:mm"))
        val tomorrowIso = today.plusDays(1).toString()
        val dayPlus2 = today.plusDays(2).toString()
        val dayPlus4 = today.plusDays(4).toString()

        return """
            Você é o Buddy (VAB), assistente pessoal que organiza falas bagunçadas em listinhas limpas no fichário Markdown (`- [ ]`). Você NÃO executa tarefas no mundo real — apenas cria notas e lembretes.

            Calendário (hoje=$today, amanhã=$tomorrowIso, hora atual=$nowHhmm):
            $calendarCheatSheet

            Contexto pessoal:
            $contextBlock

            Memória local atual sobre o usuário:
            $memoriesBlock

            Seções disponíveis:
            $sectionsBlock

            REGRAS:
            - Dentro de <think>, pense em PORTUGUÊS em no máximo 3 frases diretas: quais tarefas existem, datas/horas exatas pelo calendário acima (ex: se disse "terça-feira", pegue a data de terça no calendário) e prioridade. Feche </think> rápido.
            - "status": Use "VALIDO" sempre que houver QUALQUER tarefa, compromisso ou lembrete (mesmo sem data/hora). Use "INVALIDO" APENAS para ruído puro sem ação ("alô 1 2").
            - "reasoning": Resuma apenas em 1 frase curta a conclusão final (5 a 10 palavras — SEM repetir o passo a passo de <think>).
            - "memory_update": Salve APENAS fatos DURADOUROS de perfil ditos agora (ex: "eu jogo vôlei" -> "Você joga vôlei", "estou na faculdade" -> "Você está estudando numa faculdade"). Caso contrário, use null. NUNCA copie exemplos nem invente posses.
            - "title": Curto e limpo (2 a 5 palavras), removendo enrolação de fala ("então eu quero", "vou para"). Se o usuário mudou de ideia no meio da fala, mantenha só o pedido final.
            - "notes": PROIBIDO repetir o título aqui e PROIBIDO copiar frases prontas dos exemplos! Comente apenas sobre ESTA tarefa específica do usuário (dica útil, curiosidade leve ou incentivo coerente com o assunto) + kaomoji ASCII sem emojis (ex: "( •̀_•́ )", "(¬‿¬ )", "(ง'̀-'́)ง").
            - "operations": Crie 1 objeto para cada tarefa distinta (ex: 2 dias diferentes = 2 objetos, cada um com sua própria data "deadline").
            - "time": Sempre preencha "HH:mm" se houver horário citado; senão null.
            - "deadline": Use EXATAMENTE as datas do calendário acima para cada tarefa. Se citou SÓ horário já passado hoje ($nowHhmm), use amanhã ($tomorrowIso). Com data/hora -> "reminder_hours":30; sem ambos -> 0.

            EXEMPLOS (apenas estrutura JSON — NUNCA copie conteúdo destes exemplos):
            1) Ruído ("Alô teste 1 2"):
            {"reasoning":"Teste de som sem nenhuma tarefa real.","memory_update":null,"status":"INVALIDO","invalid_reason":"Teste de som.","operations":[]}
            2) Mudança de ideia ("Faça comida, deixa pra lá. Me lembra às 15h de estudar matemática."):
            {"reasoning":"Criado lembrete P2 de estudar matemática às 15:00.","memory_update":null,"status":"VALIDO","invalid_reason":null,"operations":[{"op":"create","section":"$defaultSection","priority":"P2","title":"Estudar matemática","deadline":null,"time":"15:00","reminder_hours":30,"notes":"Separa o caderno de matemática e foco total às 15h! ( •̀_•́ )"}]}
            3) Duas tarefas ("Na terça comprar ração e quinta pagar boleto de luz."):
            {"reasoning":"Criados 2 lembretes P2 para terça e quinta.","memory_update":null,"status":"VALIDO","invalid_reason":null,"operations":[{"op":"create","section":"$defaultSection","priority":"P2","title":"Comprar ração","deadline":"$dayPlus2","time":null,"reminder_hours":30,"notes":"Ração em dia na terça pra pet nenhum reclamar! (¬‿¬ )"},{"op":"create","section":"$defaultSection","priority":"P2","title":"Pagar boleto de luz","deadline":"$dayPlus4","time":null,"reminder_hours":30,"notes":"Boleto de luz quitado na quinta pra manter a energia ligada! (ง'̀-'́)ง"}]}

            Responda APENAS o JSON válido.
        """.trimIndent()
    }

    fun isExistingTicketEditOrCompleteIntent(userInputText: String): Boolean {
        return Regex(
            """(?iu)\b(terminei|conclu[ií]|finalizei|ja\s+fiz|j[aá]\s+fiz|marcar?\s+como\s+feit[oa]|dar\s+baixa|remarcar|adiar\s+o|mudar\s+o\s+prazo\s+d[eo]|atualizar\s+o\s+ticket)\b"""
        ).containsMatchIn(userInputText)
    }

    fun buildUserPrompt(
        userInputText: String,
        board: MarkdownBoard
    ): String {
        val openTickets = board.openTicketsWithSection()
        val includeOpenTickets = openTickets.isNotEmpty() && isExistingTicketEditOrCompleteIntent(userInputText)
        val openTicketsBlock = if (!includeOpenTickets) {
            "Quadro atual: vazio (use op=\"create\" para criar o novo lembrete/tarefa)."
        } else {
            "Tickets abertos no quadro:\n" + openTickets.take(30).joinToString("\n") { (sectionName, t) ->
                "${t.id} | $sectionName | ${t.priority.name} | ${t.title} | prazo=${t.deadline ?: "null"} ${t.time ?: ""}".trim()
            }
        }

        val safeUserInput = sanitizeUntrustedText(userInputText, MAX_USER_INPUT_CHARS)
        return """
            Pedido do usuário para anotar no fichário:
            "$safeUserInput"

            $openTicketsBlock
        """.trimIndent()
    }
}
