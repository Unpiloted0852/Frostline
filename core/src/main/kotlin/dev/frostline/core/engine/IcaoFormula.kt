package dev.frostline.core.engine

import kotlin.math.abs
import kotlin.math.ln

/**
 * The accurate cold temperature relationship from ICAO Doc 8168 (PANS-OPS) Vol I, taken from
 * ESDU 77022 Equation 24:
 *
 *     Δh = (−ΔT_std / L0) · ln[1 + L0 · h_P / (T0 + L0 · h_thr)]
 *
 * where h_P is the aircraft's height above the altimeter setting source as the altimeter shows it
 * (pressure height), Δh is how much higher that indication is than the true height, ΔT_std is the
 * difference from ISA at the source, L0 = −0.0065 K/m and T0 = 288.15 K.
 *
 * A published altitude is a true height that must be kept, so the correction is the Δh at the
 * indicated height that puts the aircraft at that true height: h_P − Δh(h_P) = h. [correction]
 * solves that exactly. Putting the published height straight into the equation in place of h_P
 * gives the error at that indication, which is smaller than the correction actually needed
 * (1148 ft instead of 1500 ft for 5000 ft above a sea-level source at −50°C).
 *
 * At a sea-level source this reproduces the FIH chart (−50°C, 5000 ft: 1500 ft; −20°C, 3000 ft:
 * 420 ft). Above sea level it is smaller than the chart, which assumes a sea-level source.
 */
object IcaoFormula {
    const val LAPSE_RATE = -0.0065 // L0, K per metre
    const val SEA_LEVEL_TEMP_K = 288.15 // T0
    const val SEA_LEVEL_TEMP_C = 15.0
    private const val METRES_PER_FOOT = 0.3048

    data class Result(
        /** ISA temperature at the altimeter setting source, °C. */
        val isaTempC: Double,
        /** Reported temperature minus ISA, °C (negative when colder than ISA). */
        val isaDeviation: Double,
        /** The exact correction in feet, before rounding (0 when not colder than ISA). */
        val exactFeet: Double,
    )

    /** ISA temperature at an elevation in feet. */
    fun isaTempC(elevationFt: Double): Double =
        SEA_LEVEL_TEMP_C + LAPSE_RATE * elevationFt * METRES_PER_FOOT

    fun correction(tempC: Double, sourceElevationFt: Double, heightAboveSourceFt: Double): Result {
        val isa = isaTempC(sourceElevationFt)
        val deviation = tempC - isa
        if (deviation >= 0 || heightAboveSourceFt <= 0) return Result(isa, deviation, 0.0)

        val sourceIsaK = SEA_LEVEL_TEMP_K + LAPSE_RATE * sourceElevationFt * METRES_PER_FOOT
        val h = heightAboveSourceFt * METRES_PER_FOOT
        fun indicationError(pressureHeight: Double) =
            (-deviation / LAPSE_RATE) * ln(1 + LAPSE_RATE * pressureHeight / sourceIsaK)

        // h_P = h + Δh(h_P). Each step shrinks the error by about |ΔT| / T, so this converges fast.
        var pressureHeight = h
        repeat(100) {
            val next = h + indicationError(pressureHeight)
            val done = abs(next - pressureHeight) < 1e-7
            pressureHeight = next
            if (done) return Result(isa, deviation, (pressureHeight - h) / METRES_PER_FOOT)
        }
        return Result(isa, deviation, (pressureHeight - h) / METRES_PER_FOOT)
    }
}
