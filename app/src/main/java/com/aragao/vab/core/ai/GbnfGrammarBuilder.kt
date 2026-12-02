package com.aragao.vab.core.ai

object GbnfGrammarBuilder {

    /**
     * Compila em tempo real uma gramática GBNF estrita com:
     * 1. Campo "reasoning" gerado PRIMEIRO (Chain-of-Thought) antes de qualquer decisão.
     * 2. Classificação "status" em "VALIDO" ou "INVALIDO":
     *    - Só libera "operations" quando status == "VALIDO".
     *    - Quando "INVALIDO", trava "operations": [] e exige "invalid_reason".
     * 3. Enum estrito das Seções configuradas, prioridades P1..P3, datas ISO e IDs reais abertos.
     */
    fun build(
        sectionNames: List<String>,
        openTicketIds: List<String>,
        maxOperations: Int = 6
    ): String {
        val safeSections = sectionNames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("Geral") }

        val sectionAlts = safeSections.joinToString(" | ") { sec ->
            "\"\\\"${escapeGbnfLiteral(sec)}\\\"\""
        }

        val cleanIds = openTicketIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val hasExistingTickets = cleanIds.isNotEmpty()
        val operationRule = if (hasExistingTickets) {
            "create-op | update-op | complete-op"
        } else {
            "create-op"
        }

        val targetIdRule = if (hasExistingTickets) {
            val idAlts = cleanIds.joinToString(" | ") { id ->
                "\"\\\"${escapeGbnfLiteral(id)}\\\"\""
            }
            "target-id ::= $idAlts\n"
        } else {
            ""
        }

        val existingOpsRules = if (hasExistingTickets) {
            """
            update-op ::= "{" ws "\"op\"" ws ":" ws "\"update\"" ws "," ws "\"target_id\"" ws ":" ws target-id ws "," ws "\"section\"" ws ":" ws section-enum ws "," ws "\"priority\"" ws ":" ws priority-enum ws "," ws "\"deadline\"" ws ":" ws deadline-val ws "," ws "\"time\"" ws ":" ws time-val ws "," ws "\"reminder_hours\"" ws ":" ws reminder-val ws "," ws "\"notes\"" ws ":" ws note-str ws "}"
            complete-op ::= "{" ws "\"op\"" ws ":" ws "\"complete\"" ws "," ws "\"target_id\"" ws ":" ws target-id ws "}"
            """.trimIndent()
        } else {
            ""
        }

        return buildString {
            appendLine("""root ::= "{" ws "\"reasoning\"" ws ":" ws reasoning-str ws "," ws "\"memory_update\"" ws ":" ws memory-val ws "," ws decision-body ws "}" ws""")
            appendLine("""decision-body ::= valid-body | invalid-body""")
            appendLine("""valid-body ::= "\"status\"" ws ":" ws "\"VALIDO\"" ws "," ws "\"invalid_reason\"" ws ":" ws "null" ws "," ws "\"operations\"" ws ":" ws "[" ws op-list ws "]" """)
            appendLine("""invalid-body ::= "\"status\"" ws ":" ws "\"INVALIDO\"" ws "," ws "\"invalid_reason\"" ws ":" ws reason-str ws "," ws "\"operations\"" ws ":" ws "[]" """)
            val extraOps = (maxOperations.coerceIn(1, 6) - 1)
            val opListRule = if (extraOps <= 0) {
                "operation"
            } else {
                "operation (ws \",\" ws operation){0,$extraOps}"
            }
            appendLine("""op-list ::= $opListRule""")
            appendLine("""operation ::= $operationRule""")
            appendLine(
                """create-op ::= "{" ws "\"op\"" ws ":" ws "\"create\"" ws "," ws "\"section\"" ws ":" ws section-enum ws "," ws "\"priority\"" ws ":" ws priority-enum ws "," ws "\"title\"" ws ":" ws title-str ws "," ws "\"deadline\"" ws ":" ws deadline-val ws "," ws "\"time\"" ws ":" ws time-val ws "," ws "\"reminder_hours\"" ws ":" ws reminder-val ws "," ws "\"notes\"" ws ":" ws note-str ws "}""""
            )
            if (existingOpsRules.isNotEmpty()) {
                appendLine(existingOpsRules)
            }
            appendLine("""section-enum ::= $sectionAlts""")
            appendLine("""priority-enum ::= "\"P1\"" | "\"P2\"" | "\"P3\""""")
            if (targetIdRule.isNotEmpty()) {
                append(targetIdRule)
            }
            appendLine("""deadline-val ::= "null" | ("\"20" [2-9] [0-9] "-" ("0" [1-9] | "1" [0-2]) "-" ("0" [1-9] | [1-2] [0-9] | "3" [0-1]) "\"")""")
            appendLine("""time-val ::= "null" | ("\"" ([0-1] [0-9] | "2" [0-3]) ":" [0-5] [0-9] "\"")""")
            appendLine("""reminder-val ::= "0" | "15" | "30" | "60" | "1440"""")
            appendLine("""memory-val ::= "null" | ("\"" safe-char{8,140} "\"")""")
            appendLine("""reasoning-str ::= "\"" safe-char{20,680} "\"" """)
            appendLine("""reason-str ::= "\"" safe-char{8,160} "\"" """)
            appendLine("""title-str ::= "\"" safe-char{2,80} "\"" """)
            appendLine("""note-str ::= "\"" safe-char{0,240} "\"" """)
            appendLine("""safe-char ::= [^"\\\x7F\x00-\x1F] | "\\" (["\\] | "u" [0-9a-fA-F]{4})""")
            appendLine("""ws ::= | " """")
        }
    }

    internal fun escapeGbnfLiteral(text: String): String {
        val sb = StringBuilder()
        for (ch in text) {
            when {
                ch == '\\' -> sb.append("\\\\\\\\")
                ch == '"' -> sb.append("\\\\\\\"")
                ch == '\n' || ch == '\r' || ch == '\t' -> sb.append(' ')
                ch.code in 0x00..0x1F || ch.code == 0x7F -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }
}
