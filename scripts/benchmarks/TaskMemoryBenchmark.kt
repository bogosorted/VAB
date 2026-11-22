package com.aragao.vab.benchmark

import com.aragao.vab.core.ai.TaskInferenceInput
import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.BoardSection
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.SectionRuleConfig
import com.aragao.vab.core.markdown.Ticket
import com.aragao.vab.llama.LlamaEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import kotlin.time.TimeSource

@Serializable
private data class Expected(
    val words: List<String>,
    val section: String,
    val due: String? = null,
    val time: String? = null,
    val action: String = "create",
    val id: String? = null,
    val notesWords: List<String> = emptyList()
)

@Serializable
private data class Case(
    val id: String,
    val category: String,
    val input: String,
    val expected: List<Expected>,
    val board: Map<String, List<Ticket>> = emptyMap(),
    val history: List<String> = emptyList(),
    val memories: List<String> = emptyList(),
    val distractors: Int = 0,
    val invalid: Boolean = false,
    val expectedChoices: List<Set<String>> = emptyList(),
    val captureTime: String = "16:00",
    val forbiddenNotesWords: List<String> = emptyList()
)

@Serializable
private data class Change(val action: String, val section: String, val ticket: Ticket)

@Serializable
private data class Result(
    val id: String,
    val category: String,
    val passed: Boolean,
    val expected: List<Expected>,
    val changes: List<Change>,
    val inferenceMs: Long,
    val inputChars: Int,
    val error: String? = null,
    val modelOutput: String,
    val modelLoadMs: Long? = null,
    val taskMs: Long? = null,
    val taskChoices: List<Set<String>> = emptyList()
)

private val sections = listOf(
    SectionRuleConfig("Geral", "Casa, saúde, compras e compromissos pessoais"),
    SectionRuleConfig("Faculdade", "Disciplinas, provas e trabalhos acadêmicos")
)
private val today = LocalDate.parse("2026-11-21")
private val json = Json { ignoreUnknownKeys = true }

fun main(args: Array<String>) = runBlocking {
    val replay = System.getenv("VAB_BENCH_REPLAY")?.let { path ->
        File(path).readLines().map { json.decodeFromString<Result>(it) }.associateBy { it.id }
    }
    val reloadEachCase = System.getenv("VAB_BENCH_RELOAD_MODEL") == "1"
    val model = if (replay == null) LlamaEngine() else null
    val modelFile = File(args[0])
    if (!reloadEachCase) {
        model?.let { check(it.ensureLoaded(modelFile)) { "Could not load GGUF model" } }
    }
    val filter = System.getenv("VAB_BENCH_CASE_FILTER")?.split(',')?.toSet()
    val cases = json.decodeFromString<List<Case>>(File(args[1]).readText()).filter {
        (filter == null || it.id in filter) && (replay == null || it.id in replay)
    }
    check(cases.isNotEmpty()) { "No benchmark cases selected" }
    val resultFile = File(args[2])
    try {
        resultFile.bufferedWriter().use { writer ->
            for (case in cases) {
                val taskStart = TimeSource.Monotonic.markNow()
                val now = LocalTime.parse(case.captureTime)
                val distractors = (1..case.distractors).map { Ticket("old_$it", "Arquivar recibo doméstico $it") }
                val board = MarkdownBoard(sections = sections.map {
                    val extras = if (it.name == "Geral") distractors else emptyList()
                    BoardSection(it.name, extras + case.board[it.name].orEmpty())
                })
                val prompt = TaskInferenceInput.prepare(
                    case.input, board, sections, "", case.memories, case.history, today, now
                )
                System.err.println("VAB_BENCH_CASE ${case.id}")
                val cached = replay?.get(case.id)
                val promptLength = prompt.system.length + prompt.user.length
                var output = cached?.modelOutput.orEmpty()
                val loadMs = if (reloadEachCase && model != null) {
                    val started = TimeSource.Monotonic.markNow()
                    check(model.ensureLoaded(modelFile)) { "Could not load GGUF model" }
                    started.elapsedNow().inWholeMilliseconds
                } else cached?.modelLoadMs
                val elapsed = if (cached != null) {
                    check(cached.inputChars == promptLength) { "Prompt changed for ${case.id}. Run the model again." }
                    cached.inferenceMs
                } else {
                    val started = TimeSource.Monotonic.markNow()
                    output = checkNotNull(model).generateConstrainedJson(prompt.system, prompt.user, prompt.grammar, 768)
                    started.elapsedNow().inWholeMilliseconds
                }
                val scored = runCatching {
                    val payload = json.decodeFromString<DecisionPayload>(BoardPatchEngine.splitThinkingAndJson(output).second)
                    val plan = TaskInferenceInput.resolveDecision(case.input, board, sections, today, payload, case.history)
                    val after = if (plan.reviews.isEmpty()) {
                        TaskInferenceInput.applyDecision(board, plan, sections, case.input, today, now).updatedBoard
                    } else {
                        board
                    }
                    val edits = changes(board, after)
                    val choices = plan.reviews.map { review -> review.candidates.map { it.ticket.id }.toSet() }
                    val irrelevantNotes = edits.any { change ->
                        val notes = normalized(change.ticket.notes)
                        case.forbiddenNotesWords.any { normalized(it) in notes }
                    }
                    val pass = choices == case.expectedChoices && (plan.payload.isValidDecision != case.invalid) &&
                        matches(edits, case.expected) && !irrelevantNotes
                    Result(case.id, case.category, pass, case.expected, edits, elapsed, promptLength,
                        modelOutput = output, taskChoices = choices)
                }.getOrElse {
                    Result(case.id, case.category, false, case.expected, emptyList(), elapsed,
                        promptLength, error = it.message, modelOutput = output)
                }
                writer.appendLine(json.encodeToString(scored.copy(
                    modelLoadMs = loadMs,
                    taskMs = if (cached == null) taskStart.elapsedNow().inWholeMilliseconds else cached.taskMs
                )))
                writer.flush()
                if (reloadEachCase) model?.unload()
            }
        }
    } finally {
        model?.unload()
    }
}

private fun changes(before: MarkdownBoard, after: MarkdownBoard): List<Change> {
    val old = before.sections.flatMap { sec -> sec.tickets.map { it.id to (sec.name to it) } }.toMap()
    return after.sections.flatMap { section ->
        section.tickets.mapNotNull { ticket ->
            val previous = old[ticket.id]
            val action = when {
                previous == null -> "create"
                !previous.second.completed && ticket.completed -> "complete"
                previous != (section.name to ticket) -> "update"
                else -> null
            }
            action?.let { Change(it, section.name, ticket) }
        }
    }
}

private fun matches(changes: List<Change>, expected: List<Expected>): Boolean {
    if (changes.size != expected.size) return false
    val unmatched = changes.toMutableList()
    for (item in expected) {
        val index = unmatched.indexOfFirst { change ->
            val title = normalized(change.ticket.title)
            change.action == item.action && change.section == item.section &&
                (item.id == null || change.ticket.id == item.id) &&
                item.words.all { normalized(it) in title } &&
                item.notesWords.all { normalized(it) in normalized(change.ticket.notes) } &&
                (item.action == "complete" || (change.ticket.deadline == item.due && change.ticket.time == item.time))
        }
        if (index < 0) return false
        unmatched.removeAt(index)
    }
    return true
}

private fun normalized(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
