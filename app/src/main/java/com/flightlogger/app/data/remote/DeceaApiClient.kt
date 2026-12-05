package com.flightlogger.app.data.remote

import com.flightlogger.app.data.local.DeceaCachedAerodrome
import com.flightlogger.app.data.local.FlightRepository
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class DeceaApiClient(
    private val repository: FlightRepository,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val sunriseRegex = Regex("<sunrise>\\s*([^<]+)\\s*</sunrise>", RegexOption.IGNORE_CASE)
    private val sunsetRegex = Regex("<sunset>\\s*([^<]+)\\s*</sunset>", RegexOption.IGNORE_CASE)
    private val geoRegex = Regex("<geo>\\s*([^<]+)\\s*</geo>", RegexOption.IGNORE_CASE)
    private val latRegex = Regex("<lat>\\s*([^<]+)\\s*</lat>", RegexOption.IGNORE_CASE)
    private val lngRegex = Regex("<lng>\\s*([^<]+)\\s*</lng>", RegexOption.IGNORE_CASE)

    suspend fun fetchAerodromeData(
        icao: String,
        dateIso: String,
        apiKey: String,
        apiPass: String
    ): DeceaCachedAerodrome? = withContext(Dispatchers.IO) {
        val cleanIcao = icao.trim().uppercase(Locale.US)
        if (cleanIcao.length < 3 || apiKey.isBlank() || apiPass.isBlank()) return@withContext null

        val cached = repository.getCachedDecea(cleanIcao, dateIso)
        if (cached != null && cached.sunriseUtc != null && cached.sunsetUtc != null &&
            cached.lat != null && cached.lng != null
        ) {
            return@withContext cached
        }

        var sunrise: String? = cached?.sunriseUtc
        var sunset: String? = cached?.sunsetUtc
        var lat: Double? = cached?.lat
        var lng: Double? = cached?.lng

        // 1. Query area=sol (provides sunrise, sunset, and geo lat,lng)
        runCatching {
            val solUrl = "https://aisweb.decea.mil.br/api/?apiKey=${enc(apiKey)}&apiPass=${enc(apiPass)}" +
                "&area=sol&icaoCode=${enc(cleanIcao)}&dt_i=${enc(dateIso)}&dt_f=${enc(dateIso)}"
            val body = httpGet(solUrl)
            if (!body.isNullOrBlank()) {
                sunriseRegex.find(body)?.groupValues?.get(1)?.let {
                    sunrise = FlightTimeCalculator.normalizeClockHhmm(it)
                }
                sunsetRegex.find(body)?.groupValues?.get(1)?.let {
                    sunset = FlightTimeCalculator.normalizeClockHhmm(it)
                }
                geoRegex.find(body)?.groupValues?.get(1)?.let { geoStr ->
                    val parts = geoStr.split(",")
                    if (parts.size == 2) {
                        lat = parts[0].trim().toDoubleOrNull()
                        lng = parts[1].trim().toDoubleOrNull()
                    }
                }
            }
        }

        // 2. Fallback to area=rotaer for coordinates if geo was absent
        if (lat == null || lng == null) {
            runCatching {
                val rotaerUrl = "https://aisweb.decea.mil.br/api/?apiKey=${enc(apiKey)}&apiPass=${enc(apiPass)}" +
                    "&area=rotaer&icaoCode=${enc(cleanIcao)}"
                val body = httpGet(rotaerUrl)
                if (!body.isNullOrBlank()) {
                    lat = lat ?: latRegex.find(body)?.groupValues?.get(1)?.trim()?.toDoubleOrNull()
                    lng = lng ?: lngRegex.find(body)?.groupValues?.get(1)?.trim()?.toDoubleOrNull()
                }
            }
        }

        if (sunrise == null && sunset == null && lat == null && lng == null) {
            return@withContext cached
        }

        val entry = DeceaCachedAerodrome(
            icao = cleanIcao,
            dateIso = dateIso,
            sunriseUtc = sunrise,
            sunsetUtc = sunset,
            lat = lat,
            lng = lng
        )
        repository.saveDeceaCache(entry)
        entry
    }

    suspend fun computeDistanceNm(
        originIcao: String,
        destinationIcao: String,
        dateIso: String,
        apiKey: String,
        apiPass: String
    ): Double? {
        val orig = originIcao.trim().uppercase(Locale.US)
        val dest = destinationIcao.trim().uppercase(Locale.US)
        if (orig.isEmpty() || dest.isEmpty()) return null
        if (orig == dest) return 0.0

        val origData = fetchAerodromeData(orig, dateIso, apiKey, apiPass) ?: return null
        val destData = fetchAerodromeData(dest, dateIso, apiKey, apiPass) ?: return null
        val lat1 = origData.lat ?: return null
        val lon1 = origData.lng ?: return null
        val lat2 = destData.lat ?: return null
        val lon2 = destData.lng ?: return null
        return FlightTimeCalculator.calculateHaversineNm(lat1, lon1, lat2, lon2)
    }

    private fun httpGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FlightLogger-Android/1.0")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
