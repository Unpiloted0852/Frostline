package dev.frostline.data

import android.content.Context
import dev.frostline.core.engine.Method

/** The inputs a pilot sets once and expects to find again. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("frostline", Context.MODE_PRIVATE)

    var tempC: Int
        get() = p.getInt("temp", -20)
        set(v) = p.edit().putInt("temp", v).apply()

    var method: Method
        get() = runCatching { Method.valueOf(p.getString("method", null) ?: "") }.getOrDefault(Method.FIH_TABLE)
        set(v) = p.edit().putString("method", v.name).apply()

    var calcSourceElevation: String
        get() = p.getString("calc_source", "") ?: ""
        set(v) = p.edit().putString("calc_source", v).apply()

    var calcAltitudes: List<String>
        get() = (p.getString("calc_alts", "") ?: "").split(',').filter { it.isNotBlank() }.ifEmpty { listOf("") }
        set(v) = p.edit().putString("calc_alts", v.joinToString(",")).apply()

    var recentAirports: List<String>
        get() = (p.getString("recent", "") ?: "").split(',').filter { it.isNotBlank() }
        set(v) = p.edit().putString("recent", v.take(8).joinToString(",")).apply()

    fun touchAirport(ident: String) { recentAirports = listOf(ident) + recentAirports.filter { it != ident } }
}
