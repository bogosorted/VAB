package com.aragao.vab.core.ai

import java.text.Normalizer
import java.util.Locale

/**
 * Acumulador determinístico de transcrições parciais/finais do SpeechRecognizer.
 * Evita que pausas de silêncio ou reinícios internos do Google Speech apaguem o que o usuário já falou.
 */
class SpeechTranscriptAccumulator {
    private val committedChunks = mutableListOf<String>()
    private var currentPartial: String = ""
    private var lastPartialMs: Long = 0L

    fun clear() {
        committedChunks.clear()
        currentPartial = ""
        lastPartialMs = 0L
    }

    fun hasSpeech(): Boolean = committedChunks.isNotEmpty() || currentPartial.isNotBlank()

    fun onPartial(rawPartial: String, nowMs: Long = System.currentTimeMillis()): String {
        val incoming = normalizeSpaces(rawPartial)
        if (incoming.isEmpty()) return combinedText()

        val gapMs = if (lastPartialMs > 0L) (nowMs - lastPartialMs).coerceAtLeast(0L) else 0L

        if (currentPartial.isNotEmpty()) {
            val prevNorm = normalizeForCompare(currentPartial)
            val inNorm = normalizeForCompare(incoming)
            val isDirectExtension = inNorm.startsWith(prevNorm)

            if (!isDirectExtension) {
                val prevWords = significantWords(currentPartial)
                val nextWords = significantWords(incoming)
                val overlap = prevWords.count { it in nextWords }
                val sharesRealPrefix = inNorm.length >= 6 && prevNorm.length >= 6 &&
                    inNorm.startsWith(prevNorm.take(6))

                // Protege contra reset silencioso do Google Speech após pausa:
                // 1) Texto encolheu bruscamente (ex.: "estudar redes" -> "e" ou "ir para escola" -> "ir")
                // 2) Houve pausa >= 1.4s e o novo texto não continua a frase anterior
                // 3) Nova frase sem sobreposição real com a anterior
                val sharpShrink = prevNorm.length >= 6 && inNorm.length < (prevNorm.length * 0.65).toInt()
                val pausedNewUtterance = gapMs >= 1400L && prevNorm.length >= 4
                val disjointUtterance = prevWords.size >= 2 && overlap == 0 && !sharesRealPrefix

                if (sharpShrink || pausedNewUtterance || disjointUtterance) {
                    commitUnique(currentPartial)
                }
            }
        }

        currentPartial = incoming
        lastPartialMs = nowMs
        return combinedText()
    }

    fun onFinalResult(rawFinal: String): String {
        val best = normalizeSpaces(rawFinal)
        if (best.isNotEmpty()) {
            if (currentPartial.isNotEmpty()) {
                val prevNorm = normalizeForCompare(currentPartial)
                val bestNorm = normalizeForCompare(best)
                val prevWords = significantWords(currentPartial)
                val bestWords = significantWords(best)
                val overlap = prevWords.count { it in bestWords }
                val truncatedSubset = prevNorm.startsWith(bestNorm) && bestNorm.length < (prevNorm.length * 0.70).toInt()
                if (truncatedSubset) {
                    commitUnique(currentPartial)
                    currentPartial = ""
                    lastPartialMs = 0L
                    return combinedText()
                }
                // Se o resultado final veio truncado após silêncio e perdeu a fala anterior, mantém o trecho anterior também.
                if (prevWords.size >= 2 &&
                    bestNorm.length < (prevNorm.length * 0.60).toInt() &&
                    !bestNorm.contains(prevNorm) &&
                    (overlap == 0 || !bestNorm.startsWith(prevNorm.take(minOf(6, prevNorm.length))))
                ) {
                    commitUnique(currentPartial)
                    if (prevNorm.endsWith(bestNorm)) {
                        currentPartial = ""
                        lastPartialMs = 0L
                        return combinedText()
                    }
                }
            }
            commitUnique(best)
            currentPartial = ""
            lastPartialMs = 0L
        } else if (currentPartial.isNotEmpty()) {
            commitUnique(currentPartial)
            currentPartial = ""
            lastPartialMs = 0L
        }
        return combinedText()
    }

    fun flushPartialOnPause(): String {
        if (currentPartial.isNotEmpty()) {
            commitUnique(currentPartial)
            currentPartial = ""
            lastPartialMs = 0L
        }
        return combinedText()
    }

    fun combinedText(): String {
        val parts = committedChunks.toMutableList()
        val p = currentPartial.trim()
        if (p.isNotEmpty() && !parts.lastOrNull().equals(p, ignoreCase = true)) {
            parts.add(p)
        }
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun commitUnique(chunk: String) {
        val clean = normalizeSpaces(chunk)
        if (clean.isEmpty()) return
        val last = committedChunks.lastOrNull()
        if (last != null) {
            val lastNorm = normalizeForCompare(last)
            val cleanNorm = normalizeForCompare(clean)
            if (lastNorm == cleanNorm) return
            if (cleanNorm.startsWith(lastNorm)) {
                committedChunks[committedChunks.lastIndex] = clean
                return
            }
            if (lastNorm.startsWith(cleanNorm)) return
        }
        committedChunks.add(clean)
    }

    private fun normalizeSpaces(text: String): String =
        text.trim().replace(Regex("\\s+"), " ")

    private fun normalizeForCompare(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun significantWords(text: String): Set<String> =
        normalizeForCompare(text).split(' ').filter { it.length >= 2 }.toSet()
}
