package com.flightlogger.app.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.flightlogger.app.BuildConfig
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class ExtractedCrewPresentation(
    val linha: Int? = null,
    val tripulante: String? = null,
    val canac: String? = null,
    val funcaoCodigo: String? = null
)

data class ExtractedLogbookLine(
    val linhaNumero: Int? = null,
    val data: String? = null, // dd/MM/yy or dd/MM/yyyy or yyyy-MM-dd
    val origemIcao: String? = null,
    val destinoIcao: String? = null,
    val partidaUtc: String? = null,
    val decolagemUtc: String? = null,
    val pousoUtc: String? = null,
    val corteUtc: String? = null,
    val diurno: String? = null,
    val noturno: String? = null,
    val vfr: String? = null,
    val ifrReal: String? = null,
    val ifrSobCapota: String? = null,
    val total: String? = null,
    val combustivelTotal: String? = null,
    val pob: Int? = null,
    val carga: String? = null,
    val pousos: Int? = null,
    val ciclos: Int? = null,
    val natureza: String? = null,
    val picCanac: String? = null,
    val sicCanac: String? = null,
    val funcaoCodigo: String? = null,
    val observacao: String? = null,
    val ocorrencia: String? = null,
    val alertaLeitura: String? = null,
    val camposAlerta: List<String>? = null
)

data class ExtractedOccurrenceItem(
    val linhaNumero: Int? = null,
    val data: String? = null,
    val texto: String? = null
)

data class ExtractedVorCheck(
    val encontrado: Boolean = false,
    val data: String? = null,
    val aprovadoIfr: Boolean? = null,
    val detalhes: String? = null
)

data class ExtractedLogbookPage(
    val marcas: String? = null,
    val fabricante: String? = null,
    val modelo: String? = null,
    val numeroSerie: String? = null,
    val categoriaRegistro: String? = null,
    val diarioNumero: String? = null,
    val paginaNumero: String? = null,
    val horasCelulaAnterior: Double? = null,
    val tipoProximaManutencao: String? = null,
    val horasProximaManutencao: Double? = null,
    val ocorrenciasTexto: String? = null,
    val ocorrenciasAplicadas: String? = null,
    val ocorrenciasItens: List<ExtractedOccurrenceItem> = emptyList(),
    val checkVor: ExtractedVorCheck? = null,
    val tripulacaoApresentacao: List<ExtractedCrewPresentation> = emptyList(),
    val voos: List<ExtractedLogbookLine> = emptyList()
)

class GeminiVisionClient(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    private val gson = Gson()

    suspend fun extractLogbookPage(
        imageUri: Uri,
        apiKey: String,
        model: String
    ): ExtractedLogbookPage = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            throw IllegalStateException("Chave da API Gemini não configurada.")
        }
        val base64Jpeg = encodeResizedJpegBase64(imageUri)
        val cleanModel = model.trim().ifEmpty { BuildConfig.DEFAULT_GEMINI_MODEL }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$apiKey"

        val requestPayload = mapOf(
            "contents" to listOf(
                mapOf(
                    "role" to "user",
                    "parts" to listOf(
                        mapOf("text" to buildExtractionPrompt()),
                        mapOf(
                            "inline_data" to mapOf(
                                "mime_type" to "image/jpeg",
                                "data" to base64Jpeg
                            )
                        )
                    )
                )
            ),
            "generationConfig" to mapOf(
                "temperature" to 0.1,
                "responseMimeType" to "application/json"
            )
        )

        val bodyJson = gson.toJson(requestPayload)
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val responseBody = httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Erro Gemini (${resp.code}): ${raw.take(350)}")
            }
            raw
        }

        val root = JsonParser.parseString(responseBody).asJsonObject
        val text = root
            .getAsJsonArray("candidates")
            ?.firstOrNull()
            ?.asJsonObject
            ?.getAsJsonObject("content")
            ?.getAsJsonArray("parts")
            ?.firstOrNull { it.asJsonObject.has("text") }
            ?.asJsonObject
            ?.get("text")
            ?.asString
            ?: throw IllegalStateException("Resposta do Gemini sem texto JSON.")

        val cleanedJson = stripMarkdownFences(text)
        gson.fromJson(cleanedJson, ExtractedLogbookPage::class.java)
            ?: throw IllegalStateException("Não foi possível interpretar o JSON retornado pelo Gemini.")
    }

    private fun stripMarkdownFences(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("```")) {
            val firstNewline = trimmed.indexOf('\n')
            val lastFence = trimmed.lastIndexOf("```")
            if (firstNewline > 0 && lastFence > firstNewline) {
                return trimmed.substring(firstNewline + 1, lastFence).trim()
            }
        }
        return trimmed
    }

    private fun encodeResizedJpegBase64(uri: Uri): String {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Não foi possível ler a imagem selecionada.")

        val orientation = runCatching {
            rawBytes.inputStream().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)

        val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > 2200) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        var bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: throw IllegalStateException("Falha ao decodificar imagem do diário.")

        try {
            bitmap = applyExifOrientation(bitmap, orientation)

            val largest = max(bitmap.width, bitmap.height)
            if (largest > 2048) {
                val scale = 2048f / largest.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled != bitmap) {
                    bitmap.recycle()
                    bitmap = scaled
                }
            }

            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun applyExifOrientation(bmp: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bmp
        }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        if (rotated != bmp) bmp.recycle()
        return rotated
    }

    private fun buildExtractionPrompt(): String = """
Você é um especialista em leitura de Diário de Bordo de aviação civil brasileira (ANAC).
Analise esta foto de uma página de Diário de Bordo e extraia os dados estritamente no formato JSON abaixo.

Regras críticas:
1. Leia todas as linhas preenchidas da tabela de voos (mesmo que pertençam a CANACs diferentes, pois precisamos do total da página para cálculo de horas de célula/manutenção). Para cada voo, preencha "linhaNumero" fielmente com o número impresso na margem esquerda da tabela (1 a 8).
2. Leia o bloco superior "HORA DE APRESENTAÇÃO DA TRIPULAÇÃO" para obter o CANAC e o código de função a bordo (P1, I1, I2, O1, O2, O3, V1, V2, V3, C, M, X, D) associados às linhas.
3. No bloco "PIC (CANAC / B. CONTRATUAL)" e "SIC (CANAC / B. CONTRATUAL)", extraia o número do CANAC (apenas dígitos, ex: "314238" de "314238/SITA").
4. Leia o campo "Ocorrência(s)" abaixo da tabela de voos!
   - Se houver uma correção manuscrita apontando para uma linha e campo específicos (por exemplo: "Linha 05 campo POUSO: valor correto 21:07"), APLIQUE o valor corrigido diretamente no campo correspondente daquela linha e descreva a correção em "ocorrenciasAplicadas".
   - Separe cada item do quadro "Ocorrência(s)" dentro de "ocorrenciasItens":
     * Quando a ocorrência citar uma linha específica (ex.: "Linha 05..."), preencha "linhaNumero" com o número da linha (ex.: 5) e preencha também "voos[i].ocorrencia" APENAS naquela linha (deixando null nas demais linhas!).
     * Quando citar apenas uma data sem linha (ex.: "02/12/2026: Realizado teste VOR..."), deixe "linhaNumero": null e preencha "data": "02/12/2026".
5. Para horários de relógio (partidaUtc, decolagemUtc, pousoUtc, corteUtc), use sempre o formato "HH:mm" (24h UTC).
6. Para tempos de voo (diurno, noturno, vfr, ifrReal, ifrSobCapota, total):
   - Se o campo estiver preenchido na foto, transcreva exatamente como escrito (ex: "0.6" ou "01:07").
   - Se o campo estiver em branco ou com traço ("-"), retorne null! Nunca invente ou calcule tempos que não estão escritos.
7. Em "pousos/ciclos" (ex: "1/1"), separe pousos e ciclos como inteiros.
8. Leia "Horas de Célula Anterior", "Tipo da próxima intervenção de manutenção" e "Horas de célula para a próxima intervenção de manutenção" (na Parte II - Situação Técnica).
9. Procure por qualquer lançamento de Check VOR / Teste VOR na página (no quadro "Ocorrência(s)", "Registros da Tripulação", "Aprovação de Retorno ao Serviço" ou observações). Se houver:
   - Preencha "checkVor.encontrado": true
   - "checkVor.data": data de realização do teste VOR (ex: "02/12/2026")
   - "checkVor.aprovadoIfr": true se aprovado/apto/liberado para operação IFR, false se reprovado/inoperante/não aprovado
   - "checkVor.detalhes": resumo técnico (sinal/estação, frequência, radial, erro encontrado).
   Se não houver teste VOR na página, retorne "checkVor": {"encontrado": false}.
10. DUPLA CONFERÊNCIA DE LEITURA (anti-erro de dígitos):
   - Reconfira com atenção extrema os horários de relógio ("partidaUtc", "decolagemUtc", "pousoUtc", "corteUtc") e os totalizadores ("diurno", "noturno", "vfr", "ifrReal", "ifrSobCapota", "total"), verificando confusões comuns de caligrafia entre 1/7, 3/8, 5/6, 0/6/9.
   - NUNCA invente, arredonde ou corrija valores por conta própria se eles estiverem escritos no papel: transcreva fielmente o que está escrito na foto.
   - Caso perceba algum dígito borrado/ambíguo ou que os totalizadores manuscritos conflitam visivelmente com os horários de Acionamento/Decolagem/Pouso/Corte da linha, preencha "voos[i].alertaLeitura" com uma explicação objetiva (ex.: "Dígito da decolagem ambíguo 16:57 vs 16:51" ou "Total escrito 0.8 parece não bater com 16:47-17:25") E preencha "voos[i].camposAlerta" com um array JSON contendo APENAS a(s) chave(s) exata(s) do(s) campo(s) com conflito/ambiguidade (ex.: ["corteUtc"], ["decolagemUtc"], ["total"]). Se estiver tudo nítido e coerente, retorne "alertaLeitura": null e "camposAlerta": [].

Retorne APENAS um JSON válido com esta estrutura exata:
{
  "marcas": "PR-AIM",
  "fabricante": "Cirrus",
  "modelo": "SR22",
  "numeroSerie": "2201",
  "categoriaRegistro": "TPP",
  "diarioNumero": "09/PR-AIM/2024",
  "paginaNumero": "35",
  "horasCelulaAnterior": 3187.0,
  "tipoProximaManutencao": "100H",
  "horasProximaManutencao": 3198.7,
  "ocorrenciasTexto": "texto completo de ocorrências ou null",
  "ocorrenciasAplicadas": "resumo das correções aplicadas ou null",
  "ocorrenciasItens": [
    {"linhaNumero": 5, "data": null, "texto": "Linha 05 campo POUSO: valor correto 21:07"}
  ],
  "checkVor": {
    "encontrado": false,
    "data": null,
    "aprovadoIfr": null,
    "detalhes": null
  },
  "tripulacaoApresentacao": [
    {"linha": 1, "tripulante": "Serafim", "canac": "314238", "funcaoCodigo": "P1"}
  ],
  "voos": [
    {
      "linhaNumero": 1,
      "data": "30/11/26",
      "origemIcao": "SITA",
      "destinoIcao": "SI9J",
      "partidaUtc": "16:47",
      "decolagemUtc": "16:57",
      "pousoUtc": "17:23",
      "corteUtc": "17:25",
      "diurno": "0.6",
      "noturno": null,
      "vfr": "0.6",
      "ifrReal": null,
      "ifrSobCapota": null,
      "total": "0.6",
      "combustivelTotal": "306L",
      "pob": 1,
      "carga": null,
      "pousos": 1,
      "ciclos": 1,
      "natureza": "PV",
      "picCanac": "314238",
      "sicCanac": null,
      "funcaoCodigo": "P1",
      "observacao": null,
      "ocorrencia": null,
      "alertaLeitura": null,
      "camposAlerta": []
    }
  ]
}
""".trimIndent()
}
