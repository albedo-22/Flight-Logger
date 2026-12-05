package com.flightlogger.app.domain.logic

object RoleMapper {
    private val codeToCivName: Map<String, String> = mapOf(
        "P1" to "Piloto em Comando",
        "I1" to "Piloto em Instrução",
        "I2" to "Piloto em Instrução para Comando",
        "O1" to "Co-Piloto Single Pilot",
        "O2" to "Co-Piloto Single Pilot com co-piloto, por questão regulamentar",
        "O3" to "Co-Piloto",
        "V1" to "Instrutor de Voo",
        "V2" to "Instrutor de Voo em Solo",
        "V3" to "Instrutor de Voo - Observador",
        "C" to "Comissário",
        "M" to "Mecânico de Voo",
        "X" to "Tripulante Extra",
        "D" to "Outro"
    )

    val allCivRoleNames: List<String> = codeToCivName.values.toList()

    val codeOptions: List<Pair<String, String>> = codeToCivName.entries.map { it.key to it.value }

    fun toCivRoleName(codeOrName: String?): String {
        val raw = codeOrName?.trim().orEmpty()
        if (raw.isEmpty()) return "Piloto em Comando"
        val upper = raw.uppercase()
        codeToCivName[upper]?.let { return it }

        // Handle slight variations or accents if Gemini returns text or code+text
        codeToCivName.entries.firstOrNull { (code, _) ->
            upper.startsWith("$code ") || upper.startsWith("$code-") || upper.startsWith("$code:")
        }?.let { return it.value }

        codeToCivName.values.firstOrNull { it.equals(raw, ignoreCase = true) }?.let { return it }
        return raw
    }

    fun toLogbookCode(roleName: String?): String {
        val raw = roleName?.trim().orEmpty()
        if (raw.isEmpty()) return "P1"
        val upper = raw.uppercase()
        if (codeToCivName.containsKey(upper)) return upper
        return codeToCivName.entries.firstOrNull { it.value.equals(raw, ignoreCase = true) }?.key ?: raw
    }
}
