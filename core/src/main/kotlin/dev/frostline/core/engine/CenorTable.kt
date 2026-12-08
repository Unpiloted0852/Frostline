package dev.frostline.core.engine

import java.util.Locale

/**
 * CENOR FLIP Vol 1, "Altitude Correction": the Altitude Correction Chart, read the way CENOR's own
 * worked example (HI-TACAN RWY 10 Bardufoss, −30°C) reads it.
 *
 * The chart is the ICAO Doc 8168 approximation
 *
 *     ΔH = H · (15 − t0) / (273 + t0 − ½ · L0 · (H + Hss))
 *
 * worked for a sea-level aerodrome (Hss = 0) and rounded up to 10 ft ([exact] reproduces all 138
 * cells, two of which land within a hundredth of a foot of a 10 ft step: 130.0006 and 850.008). The example takes the height above the aerodrome, interpolates linearly between the
 * columns either side of it, and rounds the correction up to the next 20 ft: 1168 ft at −30°C is
 * 190 + 168/500 × 90 = 220.2, so 240. Between temperature rows Frostline interpolates the same way.
 * Off the chart (colder than −50°C or higher than 8000 ft) it uses the formula itself, with the
 * aerodrome's elevation, as Doc 8168 does.
 */
object CenorTable {
    /** CENOR: corrections apply when the aerodrome temperature is 0°C or colder. */
    const val WARMEST = 0
    const val COLDEST = -50
    const val LAPSE_RATE_PER_FT = 0.0019812

    val temps = intArrayOf(0, -10, -20, -30, -40, -50)
    val heights = intArrayOf(200, 300, 400, 500, 600, 700, 800, 900, 1000, 1500, 2000, 2500,
        3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500, 7000, 7500, 8000)
    private val values = arrayOf(
        intArrayOf(20, 20, 30, 30, 40, 40, 50, 50, 60, 90, 120, 140, 170, 200, 230, 260, 280, 310, 340, 370, 400, 430, 460),
        intArrayOf(20, 30, 40, 50, 60, 70, 80, 90, 100, 150, 200, 240, 290, 340, 390, 440, 490, 540, 590, 640, 690, 740, 790),
        intArrayOf(30, 50, 60, 70, 90, 100, 120, 130, 140, 210, 280, 350, 420, 500, 570, 640, 710, 780, 850, 930, 1000, 1070, 1150),
        intArrayOf(40, 60, 80, 100, 120, 130, 150, 170, 190, 280, 380, 470, 570, 660, 760, 850, 950, 1050, 1140, 1240, 1340, 1440, 1540),
        intArrayOf(50, 80, 100, 120, 150, 170, 190, 220, 240, 360, 480, 600, 720, 840, 970, 1090, 1210, 1330, 1460, 1580, 1710, 1830, 1960),
        intArrayOf(60, 90, 120, 150, 180, 210, 240, 270, 300, 450, 590, 740, 890, 1040, 1190, 1340, 1500, 1650, 1800, 1960, 2110, 2270, 2420),
    )

    fun cell(row: Int, col: Int) = values[row][col]

    /** The Doc 8168 approximation the chart is built from. */
    fun exact(tempC: Double, aerodromeElevationFt: Double, heightFt: Double): Double {
        if (heightFt <= 0) return 0.0
        return heightFt * (15 - tempC) / (273 + tempC - 0.5 * LAPSE_RATE_PER_FT * (heightFt + aerodromeElevationFt))
    }

    data class Lookup(val correction: Double, val steps: List<String>, val offChart: Boolean)

    fun lookup(tempC: Int, aerodromeElevationFt: Int, heightFt: Int): Lookup {
        if (tempC < COLDEST || heightFt > heights.last()) {
            val e = exact(tempC.toDouble(), aerodromeElevationFt.toDouble(), heightFt.toDouble())
            val why = if (tempC < COLDEST) "${Calculator.temp(tempC)} is colder than the chart" else "${Calculator.ft(heightFt)} ft is higher than the chart"
            return Lookup(e, listOf(
                "$why: Doc 8168 formula, H × (15 − t) ÷ (273 + t − 0.5 × 0.0019812 × (H + AD elev))",
                "${Calculator.ft(heightFt)} × ${15 - tempC} ÷ (${273 + tempC} − ${f2(0.5 * LAPSE_RATE_PER_FT * (heightFt + aerodromeElevationFt))}) = ${f1(e)} ft",
            ), true)
        }
        val (c0, c1, fc) = bracket(heights, heightFt)
        fun rowValue(r: Int): Double {
            val a = if (c0 < 0) 0 else values[r][c0]
            val b = values[r][c1]
            return a + (b - a) * fc
        }
        fun colText(): String {
            val lo = if (c0 < 0) 0 else heights[c0]
            return if (fc == 0.0) "the ${Calculator.ft(heights[c1])} ft column"
            else "between the ${Calculator.ft(lo)} and ${Calculator.ft(heights[c1])} ft columns"
        }
        fun rowText(r: Int): String {
            val a = if (c0 < 0) 0 else values[r][c0]
            val b = values[r][c1]
            return if (fc == 0.0) Calculator.ft(b)
            else "${Calculator.ft(a)} + ${Calculator.ft(heightFt - (if (c0 < 0) 0 else heights[c0]))}/${Calculator.ft(heights[c1] - (if (c0 < 0) 0 else heights[c0]))} × ${Calculator.ft(b - a)} = ${f1(a + (b - a) * fc)}"
        }
        val (r0, r1, fr) = bracketDescending(temps, tempC)
        val steps = mutableListOf<String>()
        steps += "${Calculator.ft(heightFt)} ft is ${colText()}"
        if (fr == 0.0) {
            val v = rowValue(r1)
            steps += "${Calculator.temp(temps[r1])} row: ${rowText(r1)} ft"
            return Lookup(v, steps, false)
        }
        val a = rowValue(r0); val b = rowValue(r1)
        steps += "${Calculator.temp(temps[r0])} row: ${rowText(r0)} ft"
        steps += "${Calculator.temp(temps[r1])} row: ${rowText(r1)} ft"
        val v = a + (b - a) * fr
        steps += "${Calculator.temp(tempC)} is between the rows: ${f1(a)} + ${f1(fr * 10)}/10 × ${f1(b - a)} = ${f1(v)} ft"
        return Lookup(v, steps, false)
    }

    /** Index below (−1 for zero height), index at or above, and the fraction between them. */
    private fun bracket(xs: IntArray, x: Int): Triple<Int, Int, Double> {
        val i = xs.indexOfFirst { it >= x }
        if (xs[i] == x) return Triple(i, i, 0.0)
        val lo = if (i == 0) 0 else xs[i - 1]
        return Triple(i - 1, i, (x - lo).toDouble() / (xs[i] - lo))
    }

    /** Rows run 0, −10 … −50: the warmer row, the colder row, and how far toward the colder. */
    private fun bracketDescending(ts: IntArray, t: Int): Triple<Int, Int, Double> {
        val i = ts.indexOfFirst { it <= t }
        if (ts[i] == t) return Triple(i, i, 0.0)
        return Triple(i - 1, i, (ts[i - 1] - t).toDouble() / (ts[i - 1] - ts[i]))
    }

    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun f2(v: Double) = String.format(Locale.US, "%.2f", v)
}
