package dev.frostline.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** An airfield's latest METAR temperature: whole degrees as reported, and when it was observed. */
data class MetarTemp(val station: String, val tempC: Int, val time: String, val ageMinutes: Long)

/** The latest METAR, from the Aviation Weather Center (worldwide, no key needed). */
object Metar {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    suspend fun temperature(icao: String): MetarTemp = withContext(Dispatchers.IO) {
        val url = "https://aviationweather.gov/api/data/metar?ids=$icao&format=json"
        val body = http.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) error("Weather server: HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
        val obs = runCatching { JSONArray(body) }.getOrNull()?.optJSONObject(0) ?: error("No METAR for $icao")
        val raw = obs.optString("rawOb")
        // The temperature group as reported ("14/07", "M05/M08"): what ATIS gives, in whole degrees.
        val group = Regex("""\s(M?\d{2})/(M?\d{2})?(\s|$)""").find(raw)?.groupValues?.get(1)
        val temp = group?.let { (if (it.startsWith("M")) -1 else 1) * it.removePrefix("M").toInt() }
            ?: obs.optDouble("temp").takeIf { !it.isNaN() }?.roundToInt()
            ?: error("The $icao METAR has no temperature")
        val time = Regex("""\b\d{2}(\d{4})Z\b""").find(raw)?.groupValues?.get(1)?.let { "${it}Z" } ?: ""
        val age = obs.optLong("obsTime", 0L).takeIf { it > 0 }?.let { (System.currentTimeMillis() / 1000 - it) / 60 } ?: -1
        MetarTemp(icao, temp, time, age)
    }
}
