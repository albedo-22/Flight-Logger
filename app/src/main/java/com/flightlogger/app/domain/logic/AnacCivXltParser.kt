package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.FlightSource
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale

data class XltImportResult(
    val records: List<FlightRecord>,
    val totalRowsRead: Int,
    val ignoredByStatusCount: Int,
    val excludedRecords: List<FlightRecord> = emptyList()
)

object AnacCivXltParser {

    private val trRegex = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tdRegex = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tagRegex = Regex("<[^>]+>")
    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALPHANUM_LOWER_REGEX = Regex("[^a-z0-9]")
    private val BR_DATE_REGEX = Regex("^(\\d{2})/(\\d{2})/(\\d{4})$")

    fun parse(rawBytes: ByteArray): XltImportResult {
        val text = decodeMixedAnacBytes(rawBytes)
        return parseHtmlText(text)
    }

    fun parseHtmlText(htmlText: String): XltImportResult {
        val rows = trRegex.findAll(htmlText).map { match ->
            tdRegex.findAll(match.groupValues[1]).map { cellMatch ->
                unescapeHtml(tagRegex.replace(cellMatch.groupValues[1], "")).trim()
            }.toList()
        }.filter { it.isNotEmpty() }.toList()

        if (rows.isEmpty()) {
            return XltImportResult(emptyList(), 0, 0)
        }

        val headerRow = rows.first()
        val colIndex = resolveColumnIndices(headerRow)

        val records = mutableListOf<FlightRecord>()
        val excludedRecords = mutableListOf<FlightRecord>()
        var totalRowsRead = 0
        var ignoredByStatus = 0

        for (row in rows.drop(1)) {
            if (row.size < 10) continue
            totalRowsRead++

            val status = cellAt(row, colIndex, "status", 19)
            when {
                status.equals("CADASTRADO", ignoreCase = true) -> {
                    parseRowToFlightRecord(row, colIndex)?.let { records.add(it) }
                }
                isExclusionStatus(status) -> {
                    parseRowToFlightRecord(row, colIndex)?.let { excludedRecords.add(it) }
                    ignoredByStatus++
                }
                else -> {
                    ignoredByStatus++
                }
            }
        }

        return XltImportResult(
            records = records,
            totalRowsRead = totalRowsRead,
            ignoredByStatusCount = ignoredByStatus,
            excludedRecords = excludedRecords
        )
    }

    private fun cellAt(
        row: List<String>,
        colIndex: Map<String, Int>,
        key: String,
        fallbackIdx: Int
    ): String {
        val idx = colIndex[key] ?: fallbackIdx
        return if (idx in row.indices) row[idx].trim() else ""
    }

    private fun isExclusionStatus(status: String): Boolean {
        val decomposed = Normalizer.normalize(status.trim(), Normalizer.Form.NFD)
        val asciiUpper = decomposed
            .replace(DIACRITICS_REGEX, "")
            .uppercase(Locale.US)
        return asciiUpper.contains("EXCLU")
    }

    private fun parseRowToFlightRecord(
        row: List<String>,
        colIndex: Map<String, Int>
    ): FlightRecord? {
        fun cell(key: String, fallbackIdx: Int): String = cellAt(row, colIndex, key, fallbackIdx)

        val rawDate = cell("data", 0)
        val isoDate = parseBrDateToIso(rawDate) ?: return null

        val registration = cell("matricula", 1)
        val regNorm = DuplicateDetector.normalizeRegistration(registration)
        val habilitacao = cell("habilitacao", 2).ifEmpty { null }
        val modelo = cell("modelo", 3)
        val participatingPilot = cell("pilotoparticipante", 4).let { if (it == "-" || it.isEmpty()) null else it }
        val landings = cell("pousos", 5).toIntOrNull() ?: 0
        val origin = cell("origem", 6).uppercase(Locale.US)
        val dest = cell("destino", 7).uppercase(Locale.US)
        val observations = cell("observacao", 8).ifEmpty { null }
        val roleName = cell("funcao", 9).ifEmpty { "Piloto em Comando" }

        val dayMins = FlightTimeCalculator.parseHhmmToMinutes(cell("diurno", 10)) ?: 0
        val nightMins = FlightTimeCalculator.parseHhmmToMinutes(cell("noturno", 11)) ?: 0
        val navMins = FlightTimeCalculator.parseHhmmToMinutes(cell("naveg", 12)) ?: 0
        val ifrRealMins = FlightTimeCalculator.parseHhmmToMinutes(cell("inst", 13)) ?: 0
        val ifrHoodMins = FlightTimeCalculator.parseHhmmToMinutes(cell("capota", 14)) ?: 0
        val simMins = FlightTimeCalculator.parseHhmmToMinutes(cell("simulador", 15)) ?: 0

        val totalMins = dayMins + nightMins
        val vfrMins = ((dayMins + nightMins) - (ifrRealMins + ifrHoodMins)).coerceAtLeast(0)

        val navMiles = cell("milhasdenavegacao", 16)
            .replace(".", "")
            .replace(",", ".")
            .toDoubleOrNull()

        val tpx = cell("tpx", 17).ifEmpty { null }
        val experimental = cell("experimental", 18).ifEmpty { null }
        val registeredAt = cell("cadastrado", 20).ifEmpty { null }

        return FlightRecord(
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            civRegisteredAt = registeredAt,
            date = isoDate,
            aircraftRegistration = registration,
            aircraftRegistrationNormalized = regNorm,
            aircraftModel = modelo,
            habilitacao = habilitacao,
            tpx = tpx,
            experimental = experimental,
            originIcao = origin,
            destinationIcao = dest,
            dayDuration = DurationValue(dayMins, null, DurationOriginFormat.HHMM),
            nightDuration = DurationValue(nightMins, null, DurationOriginFormat.HHMM),
            vfrDuration = DurationValue(vfrMins, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(ifrRealMins, null, DurationOriginFormat.HHMM),
            ifrHoodDuration = DurationValue(ifrHoodMins, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(totalMins, null, DurationOriginFormat.HHMM),
            navigationDuration = DurationValue(navMins, null, DurationOriginFormat.HHMM),
            simulatorDuration = DurationValue(simMins, null, DurationOriginFormat.HHMM),
            roleName = roleName,
            participatingPilot = participatingPilot,
            landings = landings,
            navigationMiles = navMiles,
            observations = observations,
            initialRule = if (ifrRealMins + ifrHoodMins > 0 && vfrMins == 0) FlightRule.IFR else FlightRule.VFR
        )
    }

    /**
     * ANAC .xlt exports contain mixed UTF-8 sequences (e.g. header "Matrícula") and raw ISO-8859-1 bytes
     * (e.g. body "Instrução", "EXCLUSÃO"). We decode valid UTF-8 multi-byte sequences and fall back byte-by-byte
     * to ISO-8859-1 for isolated non-UTF-8 bytes, then repair double-encoded mojibake if needed.
     */
    internal fun decodeMixedAnacBytes(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            when {
                b0 < 0x80 -> {
                    sb.append(b0.toChar())
                    i++
                }
                b0 in 0xC2..0xDF && i + 1 < bytes.size && (bytes[i + 1].toInt() and 0xC0) == 0x80 -> {
                    val decoded = String(bytes, i, 2, StandardCharsets.UTF_8)
                    sb.append(decoded)
                    i += 2
                }
                b0 in 0xE0..0xEF && i + 2 < bytes.size &&
                    (bytes[i + 1].toInt() and 0xC0) == 0x80 &&
                    (bytes[i + 2].toInt() and 0xC0) == 0x80 -> {
                    val decoded = String(bytes, i, 3, StandardCharsets.UTF_8)
                    sb.append(decoded)
                    i += 3
                }
                else -> {
                    sb.append(b0.toChar()) // ISO-8859-1 1:1 mapping
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun resolveColumnIndices(headers: List<String>): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        headers.forEachIndexed { index, header ->
            val key = normalizeHeader(header)
            when {
                key == "data" -> map["data"] = index
                key.startsWith("matricula") -> map["matricula"] = index
                key.startsWith("habilita") -> map["habilitacao"] = index
                key == "modelo" -> map["modelo"] = index
                key.startsWith("pilotoparticipante") -> map["pilotoparticipante"] = index
                key == "pousos" -> map["pousos"] = index
                key == "origem" -> map["origem"] = index
                key == "destino" -> map["destino"] = index
                key.startsWith("observa") -> map["observacao"] = index
                key.startsWith("funcao") -> map["funcao"] = index
                key == "diurno" -> map["diurno"] = index
                key == "noturno" -> map["noturno"] = index
                key.startsWith("naveg") -> map["naveg"] = index
                key.startsWith("inst") -> map["inst"] = index
                key == "capota" -> map["capota"] = index
                key == "simulador" -> map["simulador"] = index
                key.startsWith("milhasdenavega") -> map["milhasdenavegacao"] = index
                key == "tpx" -> map["tpx"] = index
                key == "experimental" -> map["experimental"] = index
                key == "status" -> map["status"] = index
                key == "cadastrado" -> map["cadastrado"] = index
            }
        }
        return map
    }

    private fun normalizeHeader(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS_REGEX, "")
            .lowercase(Locale.US)
            .replace(NON_ALPHANUM_LOWER_REGEX, "")
    }

    private fun parseBrDateToIso(brDate: String): String? {
        val clean = brDate.trim()
        val match = BR_DATE_REGEX.matchEntire(clean) ?: return null
        val (dd, mm, yyyy) = match.destructured
        return "$yyyy-$mm-$dd"
    }

    private fun unescapeHtml(input: String): String {
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }
}
