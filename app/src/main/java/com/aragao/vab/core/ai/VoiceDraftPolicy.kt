package com.aragao.vab.core.ai

data class PendingVoiceDraft(
    val id: Long,
    val text: String,
    val autoSendSeconds: Int = VoiceDraftPolicy.DEFAULT_AUTO_SEND_SECONDS
)

object VoiceDraftPolicy {
    const val DEFAULT_AUTO_SEND_SECONDS = 3

    /**
     * Limpa ruídos clássicos do reconhecimento de voz nativo do Android antes da prévia/IA.
     */
    fun cleanAsrTranscript(raw: String): String {
        var s = raw.trim().replace(Regex("""\s{2,}"""), " ")
        if (s.isEmpty()) return ""
        // Colapsa repetição de horário gerada pelo Android Speech ("às 15 horas às 15:00" -> "às 15:00")
        s = s.replace(
            Regex("""(?iu)\b(?:[aà]s\s+)?(\d{1,2})\s*(?:horas?|h)\s+(?:[aà]s\s+)?0?\1:00\b""")
        ) { m ->
            val h = m.groupValues[1].padStart(2, '0')
            "às $h:00"
        }
        // Corrige confusão fonética frequente ("12:00 e para o médico" -> "12:00 ir para o médico")
        s = s.replace(
            Regex("""(?iu)(\b\d{1,2}(?::[0-5]\d|\s*(?:horas?|h))\b)\s+e\s+(para|pr[ao])\s+""")
        ) { m ->
            "${m.groupValues[1]} ir ${m.groupValues[2]} "
        }
        return s.trim()
    }

    fun createDraft(rawTranscript: String, id: Long = System.currentTimeMillis()): PendingVoiceDraft? {
        val cleaned = cleanAsrTranscript(rawTranscript)
        if (cleaned.isBlank()) return null
        return PendingVoiceDraft(
            id = id,
            text = cleaned,
            autoSendSeconds = DEFAULT_AUTO_SEND_SECONDS
        )
    }
}
