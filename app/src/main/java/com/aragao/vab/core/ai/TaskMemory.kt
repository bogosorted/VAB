package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.Ticket
import java.text.Normalizer
import java.util.Locale

/** The queue remains the source of the original captures. This view indexes a bounded slice of it. */
internal class TaskMemory(history: List<String>) {
    private val root = buildTree(history.takeLast(HISTORY_LIMIT), 0)

    data class Context(
        val tickets: List<Pair<String, Ticket>>,
        val facts: List<String>,
        val history: List<String>
    )

    fun context(input: String, board: MarkdownBoard, facts: List<String>): Context {
        val query = terms(input)
        val relevantFacts = facts.asReversed()
            .map { it to score(terms(it), query) }
            .filter { (_, relevance) -> relevance > 0 }
            .sortedByDescending { it.second }
            .take(3)
            .map { it.first }
        val open = board.openTicketsWithSection().distinctBy { it.second.id }
        val isEditOrComplete = PromptBuilder.isExistingTicketEditOrCompleteIntent(input) ||
            casualEditCue.containsMatchIn(input)
        if (!isEditOrComplete) {
            val duplicates = possibleDuplicates(BoardPatchEngine.cleanSpokenTitle(input), board)
            return Context(tickets = duplicates.take(4), facts = relevantFacts, history = emptyList())
        }
        val openIds = open.mapTo(mutableSetOf()) { it.second.id }
        val relatedHistory = mutableListOf<Hit>()
        root?.recall(query, openIds, relatedHistory)
        val hits = relatedHistory.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.position })
            .take(3)
        val historyScores = mutableMapOf<String, Int>()
        for (hit in hits) {
            for (id in hit.ids) {
                historyScores[id] = maxOf(historyScores[id] ?: 0, hit.score)
            }
        }

        val candidates = open.map { entry ->
            val (_, ticket) = entry
            val relevance = score(terms(ticket.title), query) * 2 + (historyScores[ticket.id] ?: 0)
            entry to relevance
        }.sortedByDescending { it.second }
        val tickets = candidates.filter { it.second > 0 }.take(8).map { it.first }
        val candidateIds = tickets.mapTo(mutableSetOf()) { it.second.id }
        return Context(
            tickets = tickets,
            facts = relevantFacts,
            history = hits.filter { hit -> hit.ids.any { it in candidateIds } }.map(Hit::excerpt)
        )
    }

    fun editTargets(target: String, board: MarkdownBoard): List<Pair<String, Ticket>> {
        val query = identityTerms(target)
        if (query.isEmpty()) return emptyList()
        val open = board.openTicketsWithSection().distinctBy { it.second.id }
        val explicitId = open.filter { Regex("""(?<![\w-])${Regex.escape(it.second.id)}(?![\w-])""").containsMatchIn(target) }
        if (explicitId.isNotEmpty()) return explicitId

        val detailsById = taskDetails(target, open)
        return open.filter { (section, ticket) ->
            val title = identityTerms(ticket.title)
            (title + identityTerms(section)).containsAll(query) ||
                detailsById[ticket.id].orEmpty().any { (title + it).containsAll(query) }
        }
    }

    fun possibleDuplicates(title: String, board: MarkdownBoard): List<Pair<String, Ticket>> {
        val identity = identityTerms(title)
        if (identity.isEmpty()) return emptyList()
        val open = board.openTicketsWithSection().distinctBy { it.second.id }
        val detailsById = taskDetails(title, open)
        return open.filter { (_, ticket) ->
            val existing = identityTerms(ticket.title)
            val aliasTerms = identity - existing
            existing == identity || (aliasTerms.isNotEmpty() &&
                detailsById[ticket.id].orEmpty().any { it.containsAll(aliasTerms) })
        }
    }

    private fun taskDetails(text: String, open: List<Pair<String, Ticket>>): Map<String, List<Set<String>>> {
        val hits = mutableListOf<Hit>()
        root?.recall(terms(text), open.mapTo(mutableSetOf()) { it.second.id }, hits)
        // A multi-task capture cannot establish which task an alias names.
        return hits.filter { it.ids.size == 1 }.groupBy({ it.ids.single() }, { identityTerms(it.detail) })
    }

    private data class Hit(
        val position: Int, val score: Int, val ids: Set<String>, val excerpt: String, val detail: String
    )

    private sealed class Node(val vocabulary: Set<String>) {
        abstract fun recall(query: Set<String>, openIds: Set<String>, hits: MutableList<Hit>)

        class Branch(private val older: Node, private val newer: Node) : Node(older.vocabulary + newer.vocabulary) {
            override fun recall(query: Set<String>, openIds: Set<String>, hits: MutableList<Hit>) {
                if (query.none { it in vocabulary }) return
                newer.recall(query, openIds, hits)
                older.recall(query, openIds, hits)
            }
        }

        class Leaf(private val position: Int, private val entry: String) : Node(terms(entry)) {
            override fun recall(query: Set<String>, openIds: Set<String>, hits: MutableList<Hit>) {
                val relevance = score(vocabulary, query)
                if (relevance == 0) return
                val summary = entry.substringBefore('\n')
                val ids = ticketId.findAll(summary).map { it.groupValues[1] }.toSet()
                if (ids.none { it in openIds }) return

                val capture = entry.substringAfter('\n', "")
                val detail = capture.split(sentenceBoundary).maxByOrNull { score(terms(it), query) }.orEmpty()
                val excerpt = listOf(summary.take(180), detail.take(160)).filter(String::isNotBlank).joinToString(" | ")
                hits += Hit(position, relevance, ids, excerpt, detail)
            }
        }
    }

    companion object {
        const val HISTORY_LIMIT = 64

        private val ticketId = Regex("""\(([A-Za-z0-9_-]+)\)""")
        private val casualEditCue = Regex(
            """(?iu)\b(?:jog(?:ar|a|ue)|pass(?:ar|a|e)|mud(?:ar|a|e)|troc(?:ar|a|ue)|empurr(?:ar|a|e)|atualiz(?:ar|a|e)|edit(?:ar|a|e))\b"""
        )
        private val sentenceBoundary = Regex("""(?<=[.!?;])\s+|\n+""")
        private val word = Regex("""[a-z]{3,}""")
        private val identityWord = Regex("""[a-z0-9]+""")
        private val identityStopWords = setOf(
            "a", "o", "as", "os", "um", "uma", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
            "e", "com", "para", "pra", "pro", "por", "ao", "aos", "meu", "minha", "esse", "essa", "aquele",
            "aquela", "vai", "vou", "preciso", "quero", "tenho", "que", "tambem", "lembrar"
        )
        private val generic = setOf(
            "para", "como", "daqui", "essa", "esse", "isso", "aquela", "aquele", "aquilo", "quero",
            "preciso", "tenho", "terminei", "conclui", "finalizei", "remarcar", "remarca", "adiar", "adia",
            "mudar", "hoje", "amanha", "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo",
            "horas", "feira", "criado", "criada", "atualizado", "faculdade", "geral", "tambem",
            "comer", "beber", "fazer", "comprar", "pagar", "estudar", "tomar", "mandar", "enviar",
            "pegar", "levar", "falar", "ligar", "anotar", "anote", "anota", "criar", "abrir", "fechar",
            "olhar", "jogar", "passar", "deixar", "entregar", "marcar", "lembrar", "noite", "tarde", "manha"
        )

        private fun normalize(text: String): String =
            Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(Regex("""\p{M}+"""), "")

        private fun terms(text: String): Set<String> =
            word.findAll(normalize(text)).map { it.value }.filter { it !in generic }
                .map { if (it.length > 4) it.removeSuffix("s") else it }
                .toSet()

        internal fun identityTerms(text: String): Set<String> =
            identityWord.findAll(normalize(text)).map { it.value }.filter { it !in identityStopWords }
                .map {
                    when (it) {
                        "revisar", "revisao", "rever" -> "revisao"
                        else -> if (it.length > 4) it.removeSuffix("s") else it
                    }
                }.toSet()

        private fun score(source: Set<String>, query: Set<String>): Int =
            query.fold(0) { total, term -> total + if (term !in source) 0 else if (term.length >= 6) 2 else 1 }

        private fun buildTree(history: List<String>, offset: Int): Node? {
            if (history.isEmpty()) return null
            if (history.size == 1) return Node.Leaf(offset, history.single())
            val middle = history.size / 2
            return Node.Branch(
                checkNotNull(buildTree(history.subList(0, middle), offset)),
                checkNotNull(buildTree(history.subList(middle, history.size), offset + middle))
            )
        }
    }
}
