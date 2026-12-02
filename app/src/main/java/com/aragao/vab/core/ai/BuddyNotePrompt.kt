package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.Ticket
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Job secundário de personalidade do Buddy:
 * 1) Primeiro o Buddy forma um pensamento próprio ("thought") sobre a tarefa, com opinião e humor próprios;
 * 2) Depois transforma esse pensamento em uma descrição curta e única ("note") com kaomoji.
 * Só roda em tarefas sem descrição (nunca sobrescreve notas reais ditadas pelo usuário).
 */
object BuddyNotePrompt {

    private val json = Json { ignoreUnknownKeys = true }

    const val SYSTEM = """
Você é o Buddy, um assistente de bolso amigável que escreve comentários curtos, simples e diretos para as tarefas do usuário.
Regras:
- Responda somente o JSON {"mood":"...","thought":"...","note":"..."}.
- "mood": escolha o clima certo: "animado" (lazer, jogo, evento), "focado" (estudo, trabalho), "atento" (conta, prazo, saúde), "carinhoso" (família, pet, cuidado) ou "tranquilo" (rotina simples).
- "thought": 1 frase curta com sua leitura prática e própria sobre a tarefa do usuário.
- "note": 1 comentário simples, natural e direto em português do Brasil falando com o usuário ("você"), com no máximo 12 palavras. Sem piadas, sem emojis, sem carinhas e sem inventar horários ou fatos novos.

Exemplos:
Tarefa: "Pagar boleto da internet"
{"mood":"atento","thought":"Melhor quitar antes do vencimento pra evitar dor de cabeça.","note":"Resolve isso antes do prazo pra ficar tranquilo."}

Tarefa: "Arrumar a mochila pra viagem"
{"mood":"animado","thought":"Deixar tudo separado antes evita correria na hora de sair.","note":"Deixa tudo pronto com calma pra sair sem pressa!"}
"""

    val grammar = """
root ::= "{" ws "\"mood\"" ws ":" ws mood-val ws "," ws "\"thought\"" ws ":" ws thought-str ws "," ws "\"note\"" ws ":" ws note-str ws "}"
mood-val ::= "\"animado\"" | "\"focado\"" | "\"atento\"" | "\"carinhoso\"" | "\"tranquilo\""
thought-str ::= "\"" safe-char{16,110} "\""
note-str ::= "\"" safe-char{16,88} "\""
safe-char ::= [^"\\\x7F\x00-\x1F]
ws ::= [ \t\n\r]*
""".trimIndent()

    private val fallbackNoteSignatures = listOf(
        "no esquema por aqui — fica de olho pra fazer sem correria viu?",
        "Deixa uma água por perto pra tomar no horário certinho sem esquecer!",
        "Fico pensando qual exame você vai fazer... dorme cedo e vai tranquilo viu?",
        "Cuida bem do bichinho pra ele ficar 100% e sem reclamar!",
        "Boa sessão de leitura! Separa um cantinho calmo pra render bastante",
        "Não deixa acumular dessa vez hein?! Separa uma água e bora focar nisso",
        "Dá uma checada nos pontos principais antes da hora pra entrar tranquilo",
        "Anota o essencial antes de sair pra não voltar esquecendo metade",
        "Resolve isso cedinho pra ficar com a mente leve o resto do dia",
        "Bora mexer o corpo — depois você agradece por não ter furado hoje"
    )

    private val kaomojiParensRegex = Regex("""\([^()]{1,22}\)""")
    private val plainPtBrTextRegex = Regex("""^[A-Za-zÀ-ÿ0-9\s.,:;!?'"\-/]+$""")
    private val asciiEmoticonRegex = Regex("""(?:^|\s)(?:[:;=8][-^]?[)D(P/]|[\^>T°•¬][_.oO-][\^<T°•¬]|\\o/)(?:\s|$)""")
    private val clockRegex = Regex("""\b\d{2}:\d{2}\b""")
    private val bannedNotePhrases = listOf(
        "aqui vai uma piada", "piada:", "kaomoji", "aqui vai sua nova tarefa", "salitre"
    )

    fun containsKaomoji(text: String): Boolean {
        val hasParenFace = kaomojiParensRegex.findAll(text).any { match ->
            val inner = match.value.substring(1, match.value.length - 1).trim()
            inner.isNotEmpty() && !plainPtBrTextRegex.matches(inner)
        }
        return hasParenFace || asciiEmoticonRegex.containsMatchIn(text)
    }

    private fun stripKaomojis(text: String): String {
        val withoutParens = kaomojiParensRegex.replace(text) { match ->
            val inner = match.value.substring(1, match.value.length - 1).trim()
            if (inner.isNotEmpty() && !plainPtBrTextRegex.matches(inner)) "" else match.value
        }
        return asciiEmoticonRegex.replace(withoutParens, " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private fun kaomojiForMood(mood: String, seed: String): String {
        val pool = when (mood.lowercase().trim()) {
            "animado" -> listOf("(ᵔᴥᵔ)", "(ﾉ◕ヮ◕)ﾉ")
            "focado" -> listOf("(ง'̀-'́)ง", "( •̀_•́ )")
            "atento" -> listOf("(¬‿¬ )", "( •̀_•́ )")
            "carinhoso" -> listOf("(｡•́‿•̀｡)", "(ᵔᴥᵔ)")
            else -> listOf("( •̀_•́ )", "(ᵔᴥᵔ)", "(¬‿¬ )")
        }
        return pool[kotlin.math.abs(seed.hashCode()) % pool.size]
    }

    fun isGenericFallbackNote(note: String): Boolean {
        val trimmed = note.trim()
        if (trimmed.isEmpty()) return true
        return fallbackNoteSignatures.any { sig -> trimmed.contains(sig, ignoreCase = true) }
    }

    fun userPrompt(section: String, ticket: Ticket, buddyMemories: List<String> = emptyList()): String = buildString {
        val safeTitle = PromptBuilder.sanitizeUntrustedText(ticket.title, 100)
        val safeSection = PromptBuilder.sanitizeUntrustedText(section, 40)
        val schedule = listOfNotNull(ticket.deadline, ticket.time).joinToString(" ")
        append("Tarefa: ${Json.encodeToString(safeTitle)}")
        if (schedule.isNotBlank()) append(" (prazo: $schedule)")
        if (safeSection.isNotBlank() && !safeSection.equals("Geral", ignoreCase = true)) {
            append(" | Seção: $safeSection")
        }
        if (buddyMemories.isNotEmpty()) {
            val facts = buddyMemories.take(2).joinToString("; ") { PromptBuilder.sanitizeUntrustedText(it, 70) }
            append("\nSobre o usuário: $facts")
        }
    }

    fun parseWithThought(rawOutput: String, ticket: Ticket): Pair<String, String>? {
        val trimmed = rawOutput.trim()
        val payload = if (trimmed.startsWith("<think>")) trimmed.substringAfter("</think>").trim() else trimmed
        val decoded = runCatching { json.decodeFromString<NoteResponse>(payload) }.getOrNull() ?: return null
        val thought = decoded.thought.trim()
        val rawNote = decoded.note.trim()
        if (rawNote.length < 14) return null

        // Remove emojis coloridos e eventuais carinhas geradas pelo modelo (para garantir sempre 1 carinha limpa)
        val withoutEmoji = buildString {
            rawNote.codePoints().forEach { cp ->
                val isEmoji = cp in 0x1F300..0x1FAFF || cp in 0x2600..0x27BF || cp == 0xFE0F
                if (!isEmoji) appendCodePoint(cp)
            }
        }
        val cleanText = stripKaomojis(withoutEmoji)
            .trimEnd('~', '-', ' ')
            .take(125)
            .trim()

        if (cleanText.length < 14) return null
        if (bannedNotePhrases.any { cleanText.contains(it, ignoreCase = true) }) return null

        // Bloqueia horário inventado que não existe na tarefa
        val allowedTime = ticket.time
        val hasInventedClock = clockRegex.findAll(cleanText).any { it.value != allowedTime }
        if (hasInventedClock) return null

        val face = kaomojiForMood(decoded.mood, ticket.id + cleanText)
        return thought to "$cleanText $face"
    }

    fun parse(rawOutput: String, ticket: Ticket): String? = parseWithThought(rawOutput, ticket)?.second

    @Serializable
    private data class NoteResponse(val mood: String = "tranquilo", val thought: String = "", val note: String)
}
