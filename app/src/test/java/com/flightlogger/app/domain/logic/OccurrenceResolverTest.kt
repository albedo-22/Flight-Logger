package com.flightlogger.app.domain.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OccurrenceResolverTest {

    @Test
    fun attachesLine05CorrectionOnlyToLine05AndDateNoteOnlyToMatchingDate() {
        val rawPageText = """
            Linha 05 campo POUSO: valor correto 21:07
            02/12/2026: Realizado teste VOR em solo utilizando o sinal BHZ na frequência 117.7. Erro encontrado de -1° na radial 130. Equipamento aprovado para operação IFR.
        """.trimIndent()

        // Line 1 (30/11/2026) -> no occurrence
        assertNull(
            OccurrenceResolver.resolveForLine(
                lineNumber = 1,
                flightDateIso = "2026-11-30",
                rawPageOccurrencesText = rawPageText
            )
        )

        // Line 2 (30/11/2026) -> no occurrence
        assertNull(
            OccurrenceResolver.resolveForLine(
                lineNumber = 2,
                flightDateIso = "2026-11-30",
                rawPageOccurrencesText = rawPageText
            )
        )

        // Line 3 (02/12/2026) -> only VOR test, NOT Line 05 erasure
        val line3 = OccurrenceResolver.resolveForLine(
            lineNumber = 3,
            flightDateIso = "2026-12-02",
            rawPageOccurrencesText = rawPageText
        )!!
        assertTrue(line3.contains("teste VOR"))
        assertTrue(!line3.contains("Linha 05"))

        // Line 4 (03/12/2026) -> no occurrence
        assertNull(
            OccurrenceResolver.resolveForLine(
                lineNumber = 4,
                flightDateIso = "2026-12-03",
                rawPageOccurrencesText = rawPageText
            )
        )

        // Line 5 (03/12/2026) -> ONLY Line 05 correction
        val line5 = OccurrenceResolver.resolveForLine(
            lineNumber = 5,
            flightDateIso = "2026-12-03",
            rawPageOccurrencesText = rawPageText
        )!!
        assertEquals("Linha 05 campo POUSO: valor correto 21:07", line5)
    }

    @Test
    fun structuredOccurrencesAndDirectLineOccurrenceDeduplicateAndIsolateByLine() {
        val structured = listOf(
            OccurrenceResolver.ParsedOccurrence(
                lineNumber = 5,
                dateIso = null,
                text = "Linha 05 campo POUSO: valor correto 21:07"
            ),
            OccurrenceResolver.ParsedOccurrence(
                lineNumber = null,
                dateIso = "2026-12-02",
                text = "02/12/2026: Teste VOR aprovado."
            )
        )

        // Direct occurrence mentioning Linha 05 must NOT leak into line 2 even if Gemini echoed it
        assertNull(
            OccurrenceResolver.resolveForLine(
                lineNumber = 2,
                flightDateIso = "2026-11-30",
                directLineOccurrence = "Linha 05 campo POUSO: valor correto 21:07",
                structuredOccurrences = structured
            )
        )

        // Line 5 gets it once (deduplicated)
        val l5 = OccurrenceResolver.resolveForLine(
            lineNumber = 5,
            flightDateIso = "2026-12-03",
            directLineOccurrence = "Linha 05 campo POUSO: valor correto 21:07",
            structuredOccurrences = structured
        )
        assertEquals("Linha 05 campo POUSO: valor correto 21:07", l5)
    }
}
