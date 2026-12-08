package dev.frostline.core.engine

import java.util.Locale
import kotlin.math.ceil

enum class Method(val label: String) {
    FIH_TABLE("FIH table"),
    ICAO_FORMULA("ICAO formula"),
}

/** One published altitude to correct. Temperature is the one reported at the altimeter setting source. */
data class CalcInput(
    val tempC: Int,
    val sourceElevationFt: Int,
    val publishedFt: Int,
    val method: Method,
)

/**
 * The answer for one altitude, with the working a pilot would write down.
 * [correctionFt] is 0 when no correction applies; [problem] says why the method could not be used.
 */
data class Calculation(
    val input: CalcInput,
    val heightAboveSourceFt: Int,
    val correctionFt: Int,
    val steps: List<String>,
    val problem: String? = null,
) {
    val correctedFt: Int get() = input.publishedFt + correctionFt
}

object Calculator {

    fun calculate(input: CalcInput): Calculation {
        val height = input.publishedFt - input.sourceElevationFt
        val heightStep = "Height above the altimeter source: ${ft(input.publishedFt)} − ${ft(input.sourceElevationFt)} = ${ft(height)} ft"
        if (height <= 0) {
            return Calculation(input, height, 0, listOf(heightStep, "At or below the altimeter source: nothing to correct."))
        }
        return when (input.method) {
            Method.FIH_TABLE -> table(input, height, heightStep)
            Method.ICAO_FORMULA -> formula(input, height, heightStep)
        }
    }

    private fun table(input: CalcInput, height: Int, heightStep: String): Calculation {
        val t = input.tempC
        if (t > FihTable.WARMEST) {
            return Calculation(input, height, 0, listOf(heightStep, "The FIH chart starts at 0°C; warmer than that needs no correction."))
        }
        if (t < FihTable.COLDEST) {
            return Calculation(input, height, 0, listOf(heightStep),
                problem = "The FIH chart stops at −50°C. Use the ICAO formula for ${temp(t)}.")
        }
        val lookup = FihTable.lookup(t, height)
        val steps = mutableListOf(heightStep)
        steps += if (lookup.row == t) "Row ${temp(t)}" else "${temp(t)} is between rows: use the colder row, ${temp(lookup.row)}"
        steps += describe(lookup)
        steps += "${ft(input.publishedFt)} + ${ft(lookup.correction)} = ${ft(input.publishedFt + lookup.correction)} ft"
        return Calculation(input, height, lookup.correction, steps)
    }

    private fun describe(lookup: FihTable.Lookup): String {
        val parts = lookup.parts
        fun part(p: FihTable.Part) = if (p.portion == p.column) "${ft(p.value)} (${ft(p.column)} ft column)"
        else "${ft(p.value)} (${ft(p.portion)} ft rounds up to the ${ft(p.column)} ft column)"
        if (parts.size == 1) return "Correction: ${part(parts[0])}"
        val split = parts.joinToString(" + ") { ft(it.portion) }
        return "${ft(parts.sumOf { it.portion })} ft = $split → " + parts.joinToString(" + ") { part(it) } +
            " = ${ft(lookup.correction)} ft"
    }

    private fun formula(input: CalcInput, height: Int, heightStep: String): Calculation {
        val r = IcaoFormula.correction(input.tempC.toDouble(), input.sourceElevationFt.toDouble(), height.toDouble())
        val steps = mutableListOf(heightStep)
        steps += "ISA at ${ft(input.sourceElevationFt)} ft is ${tempD(r.isaTempC)}; ${temp(input.tempC)} is " +
            if (r.isaDeviation < 0) "${f1(-r.isaDeviation)}°C colder" else "not colder than ISA"
        if (r.exactFeet <= 0) {
            steps += "Not colder than ISA: no correction."
            return Calculation(input, height, 0, steps)
        }
        val rounded = roundUpTo10(r.exactFeet)
        steps += "Exact correction ${f1(r.exactFeet)} ft, rounded up to the next 10 ft: ${ft(rounded)} ft"
        steps += "${ft(input.publishedFt)} + ${ft(rounded)} = ${ft(input.publishedFt + rounded)} ft"
        return Calculation(input, height, rounded, steps)
    }

    /** AFMAN 11-202V3 para 4.52.1: corrections are rounded up to the nearest 10 ft. */
    fun roundUpTo10(feet: Double): Int = (ceil(feet / 10.0 - 1e-9) * 10).toInt()

    fun ft(value: Int): String = if (value < 0) "−" + String.format(Locale.US, "%,d", -value) else String.format(Locale.US, "%,d", value)
    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
    fun temp(c: Int): String = if (c < 0) "−${-c}°C" else "$c°C"
    private fun tempD(c: Double): String = if (c < 0) "−${f1(-c)}°C" else "${f1(c)}°C"
}
