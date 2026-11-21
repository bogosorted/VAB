package com.aragao.vab.core.ai

import java.text.Normalizer
import kotlin.math.max

data class WordAccuracyScore(
    val referenceWords: List<String>,
    val hypothesisWords: List<String>,
    val wordEditDistance: Int,
    val accuracyPercent: Double,
    val meetsTarget999: Boolean
)

/**
 * Avaliador de precisão de transcrição por palavras (SPEC-10):
 * Ignora pontuação, vírgulas, pontos e diferenças de caixa (maiúsculas/minúsculas),
 * exigindo fidelidade estrita nas palavras utilizadas (meta >= 99.9%).
 */
object WordAccuracyEvaluator {

    private val numberWordMap = mapOf(
        "zero" to "0", "um" to "1", "uma" to "1", "dois" to "2", "duas" to "2",
        "tres" to "3", "três" to "3", "quatro" to "4", "cinco" to "5",
        "seis" to "6", "sete" to "7", "oito" to "8", "nove" to "9",
        "dez" to "10", "onze" to "11", "doze" to "12", "treze" to "13",
        "quatorze" to "14", "catorze" to "14", "quinze" to "15",
        "dezesseis" to "16", "dezessete" to "17", "dezoito" to "18",
        "dezenove" to "19", "vinte" to "20", "trinta" to "30"
    )

    fun tokenizeWordsIgnoringPunctuation(text: String): List<String> {
        val cleaned = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC)
            .replace(Regex("""[^\p{L}\p{N}\s]+"""), " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .map { numberWordMap[it] ?: it }
    }

    fun evaluate(referenceTranscript: String, hypothesisTranscript: String): WordAccuracyScore {
        val ref = tokenizeWordsIgnoringPunctuation(referenceTranscript)
        val hyp = tokenizeWordsIgnoringPunctuation(hypothesisTranscript)

        if (ref.isEmpty() && hyp.isEmpty()) {
            return WordAccuracyScore(ref, hyp, 0, 100.0, true)
        }
        if (ref.isEmpty()) {
            return WordAccuracyScore(ref, hyp, hyp.size, 0.0, false)
        }

        val dist = wordLevenshtein(ref, hyp)
        val denom = max(ref.size, 1)
        val acc = ((1.0 - (dist.toDouble() / denom.toDouble())) * 100.0).coerceIn(0.0, 100.0)
        return WordAccuracyScore(
            referenceWords = ref,
            hypothesisWords = hyp,
            wordEditDistance = dist,
            accuracyPercent = acc,
            meetsTarget999 = acc >= 99.9
        )
    }

    private fun wordLevenshtein(a: List<String>, b: List<String>): Int {
        val m = a.size
        val n = b.size
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)

        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}
