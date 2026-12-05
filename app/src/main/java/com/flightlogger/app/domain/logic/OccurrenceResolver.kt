package com.flightlogger.app.domain.logic

object OccurrenceResolver {

    data class ParsedOccurrence(
        val lineNumber: Int? = null,
        val dateIso: String? = null,
        val text: String
    )

    private val lineMentionRegex = Regex("(?i)\\b(?:linha|lin\\.?)\\s*0*(\\d{1,2})\\b")
    private val dateMentionRegex = Regex("\\b(\\d{2})/(\\d{2})/(\\d{2,4})\\b")
    private val lineStartDateRegex = Regex("^\\d{2}/\\d{2}/\\d{2,4}\\b")
    private val isoDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun resolveForLine(
        lineNumber: Int?,
        flightDateIso: String,
        directLineOccurrence: String? = null,
        structuredOccurrences: List<ParsedOccurrence> = emptyList(),
        rawPageOccurrencesText: String? = null
    ): String? {
        val pageEntries = buildEntries(structuredOccurrences, rawPageOccurrencesText)

        val matched = mutableListOf<String>()

        fun addUnique(text: String?) {
            val clean = text?.trim()?.takeIf { it.isNotBlank() } ?: return
            val alreadyIncluded = matched.any { existing ->
                existing.equals(clean, ignoreCase = true) || existing.contains(clean, ignoreCase = true)
            }
            if (!alreadyIncluded) {
                matched.removeAll { existing -> clean.contains(existing, ignoreCase = true) }
                matched.add(clean)
            }
        }

        // Direct per-line occurrence extracted by Gemini (only add if it doesn't explicitly belong to ANOTHER line)
        directLineOccurrence?.trim()?.takeIf { it.isNotBlank() }?.let { direct ->
            val explicitLine = extractLineNumber(direct)
            if (explicitLine == null || lineNumber == null || explicitLine == lineNumber) {
                addUnique(direct)
            }
        }

        for (entry in pageEntries) {
            if (entry.lineNumber != null) {
                // Strict rule: line-specific occurrences attach ONLY to that exact line
                if (lineNumber != null && entry.lineNumber == lineNumber) {
                    addUnique(entry.text)
                }
            } else if (entry.dateIso != null) {
                if (entry.dateIso == flightDateIso) {
                    addUnique(entry.text)
                }
            } else {
                // Generic page-level occurrence (no line and no date mentioned)
                addUnique(entry.text)
            }
        }

        return matched.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    internal fun buildEntries(
        structuredOccurrences: List<ParsedOccurrence>,
        rawPageOccurrencesText: String?
    ): List<ParsedOccurrence> {
        if (structuredOccurrences.isNotEmpty()) {
            return structuredOccurrences.mapNotNull { item ->
                val cleanText = item.text.trim()
                if (cleanText.isEmpty()) return@mapNotNull null
                val resolvedLine = item.lineNumber ?: extractLineNumber(cleanText)
                val resolvedDate = normalizeDate(item.dateIso) ?: extractDateIso(cleanText)
                ParsedOccurrence(resolvedLine, resolvedDate, cleanText)
            }
        }

        val raw = rawPageOccurrencesText?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        val grouped = mutableListOf<String>()
        for (line in lines) {
            val startsNewEntry = lineMentionRegex.containsMatchIn(line) ||
                lineStartDateRegex.containsMatchIn(line)
            if (grouped.isEmpty() || startsNewEntry) {
                grouped.add(line)
            } else {
                grouped[grouped.lastIndex] = "${grouped.last()} $line"
            }
        }

        return grouped.map { text ->
            ParsedOccurrence(
                lineNumber = extractLineNumber(text),
                dateIso = extractDateIso(text),
                text = text
            )
        }
    }

    internal fun extractLineNumber(text: String): Int? =
        lineMentionRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()

    internal fun extractDateIso(text: String): String? {
        val m = dateMentionRegex.find(text) ?: return null
        val (dd, mm, yearRaw) = m.destructured
        val yyyy = if (yearRaw.length == 2) "20$yearRaw" else yearRaw
        return "$yyyy-$mm-$dd"
    }

    private fun normalizeDate(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        isoDateRegex.matchEntire(clean)?.let { return clean }
        return extractDateIso(clean)
    }
}
