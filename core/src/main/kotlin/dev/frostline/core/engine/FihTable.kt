package dev.frostline.core.engine

/**
 * The temperature correction chart from the DoD Flight Information Handbook (FIH), section
 * "Temperature Errors": correction in feet by reported temperature (rows) and height above the
 * altimeter setting source (columns).
 *
 * [lookup] reads it the way AFMAN 11-202V3 para 4.52.1 and Figure 4.11 do by hand:
 *  - heights above 5000 ft are taken 5000 ft at a time (16,500 ft ESA at KNID: 710 + 710 + 620);
 *  - up to 3000 ft, the height is rounded up to the next column (479 ft uses the 500 ft column);
 *  - between 3000 and 5000 ft, where columns are 1000 ft apart, the lower column is used and the
 *    remainder is looked up on its own, rounded up to its next column (4259 ft = 4000 + 259:
 *    570 + 50 = 620, the worked example in para 4.52.1).
 *  - a temperature between rows uses the next colder row.
 */
object FihTable {

    /** Column headings: height above the altimeter setting source, feet. */
    val heights = intArrayOf(200, 300, 400, 500, 600, 700, 800, 900, 1000, 1300, 1500, 1800, 2000, 2300, 3000, 4000, 5000)

    /** Row headings: reported temperature, °C. */
    val temperatures = intArrayOf(0, -5, -10, -15, -20, -25, -30, -35, -40, -45, -50)

    // Transcribed from the FIH chart. Each row lines up with [heights].
    private val rows = arrayOf(
        intArrayOf(20, 20, 30, 30, 40, 40, 50, 50, 60, 80, 90, 100, 120, 130, 170, 230, 280),            // 0
        intArrayOf(20, 30, 30, 40, 50, 60, 60, 70, 80, 100, 120, 140, 160, 180, 230, 310, 390),          // -5
        intArrayOf(20, 30, 40, 50, 60, 70, 80, 90, 100, 130, 150, 180, 200, 230, 290, 390, 490),         // -10
        intArrayOf(30, 40, 50, 60, 70, 90, 100, 110, 120, 160, 180, 220, 240, 270, 360, 480, 600),       // -15
        intArrayOf(30, 50, 60, 70, 90, 100, 120, 130, 140, 190, 210, 260, 280, 330, 420, 570, 710),      // -20
        intArrayOf(40, 50, 70, 90, 100, 120, 130, 150, 170, 220, 250, 300, 330, 380, 490, 660, 830),     // -25
        intArrayOf(40, 60, 80, 100, 120, 140, 150, 170, 190, 250, 280, 340, 380, 430, 570, 760, 950),    // -30
        intArrayOf(50, 70, 90, 110, 130, 150, 170, 190, 220, 280, 320, 390, 430, 490, 640, 860, 1080),   // -35
        intArrayOf(50, 80, 100, 120, 150, 170, 190, 220, 240, 310, 360, 430, 480, 550, 720, 970, 1210),  // -40
        intArrayOf(60, 80, 110, 140, 160, 190, 220, 240, 270, 350, 400, 480, 540, 620, 800, 1080, 1350), // -45
        intArrayOf(60, 90, 120, 150, 180, 210, 240, 270, 300, 390, 450, 530, 590, 680, 890, 1190, 1500), // -50
    )

    const val WARMEST = 0
    const val COLDEST = -50

    /** One piece of the lookup: [portion] feet of the height, read from the [column] column. */
    data class Part(val portion: Int, val column: Int, val value: Int)

    data class Lookup(val row: Int, val parts: List<Part>) {
        val correction: Int get() = parts.sumOf { it.value }
    }

    /** The chart value at an exact row and column. */
    fun value(row: Int, column: Int): Int {
        val r = temperatures.indexOf(row)
        val c = heights.indexOf(column)
        require(r >= 0 && c >= 0) { "No chart cell at $row°C / $column ft" }
        return rows[r][c]
    }

    /** The row used for a reported temperature: its own row, or the next colder one. */
    fun rowFor(tempC: Int): Int {
        require(tempC in COLDEST..WARMEST) { "The chart covers 0°C to −50°C" }
        return temperatures.first { it <= tempC }
    }

    /** Correction for a height above the altimeter setting source, with the parts that make it up. */
    fun lookup(tempC: Int, heightAboveSource: Int): Lookup {
        val row = rowFor(tempC)
        val parts = mutableListOf<Part>()
        var remaining = heightAboveSource
        val top = heights.last()
        while (remaining > top) {
            parts += Part(top, top, value(row, top))
            remaining -= top
        }
        if (remaining > 0) {
            if (remaining <= 3000) {
                parts += roundedUp(row, remaining)
            } else {
                val lower = heights.last { it <= remaining }
                parts += Part(lower, lower, value(row, lower))
                val rest = remaining - lower
                if (rest > 0) parts += roundedUp(row, rest)
            }
        }
        return Lookup(row, parts)
    }

    private fun roundedUp(row: Int, portion: Int): Part {
        val column = heights.first { it >= portion }
        return Part(portion, column, value(row, column))
    }
}
