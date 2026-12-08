package dev.frostline.core.cifp

/**
 * Finds the coded approaches behind a chart title from the FAA d-TPP, e.g.
 * "ILS OR LOC RWY 03" -> I03 and L03; "RNAV (GPS) Y RWY 28R" -> R28RY; "VOR-A" -> the circling VOR A.
 */
object ProcedureMatcher {

    /** ARINC final approach route types each title keyword can be coded as. */
    private val keywordTypes = listOf(
        Regex("""\bLOC\s+BC\b""") to setOf('B'),
        Regex("""\bILS\b""") to setOf('I'),
        Regex("""\bLDA\b""") to setOf('X'),
        Regex("""\bSDF\b""") to setOf('U'),
        Regex("""\bGLS\b""") to setOf('J'),
        Regex("""\bLOC(?!\s+BC)\b""") to setOf('L'),
        Regex("""RNAV\s*\(RNP\)""") to setOf('H'),
        Regex("""RNAV\s*\(GPS\)|\bRNAV\b""") to setOf('R'),
        Regex("""^GPS\b|\bOR\s+GPS\b""") to setOf('P', 'R'),
        Regex("""\bVOR/DME\b""") to setOf('D', 'S', 'V'),
        Regex("""\bVOR(?!/)\b""") to setOf('V', 'S', 'D'),
        Regex("""\bTACAN\b""") to setOf('T'),
        Regex("""\bNDB/DME\b""") to setOf('Q'),
        Regex("""\bNDB(?!/)\b""") to setOf('N', 'Q'),
    )

    fun match(chartTitle: String, approaches: List<Approach>): List<Approach> {
        val title = chartTitle.uppercase().replace(Regex("\\s+"), " ").trim()
        if (title.startsWith("HI-") || Regex("""\bCOPTER\b""").containsMatchIn(title)) return emptyList()
        val types = keywordTypes.filter { it.first.containsMatchIn(title) }.flatMap { it.second }.toSet()
        if (types.isEmpty()) return emptyList()

        val runway = Regex("""\bRWY\s+(\d{1,2}[LRC]?)\b""").find(title)?.groupValues?.get(1)?.let { normalizeRunway(it) }
        val variant = Regex("""\s([W-Z])\s+(?:OR\s|RWY)""").find(title)?.groupValues?.get(1)?.firstOrNull()
        val circling = if (runway == null) Regex("""-([A-Z])$""").find(title)?.groupValues?.get(1)?.firstOrNull() else null

        return approaches.filter { a ->
            a.finalRouteType in types && when {
                runway != null -> a.runway == runway && a.variant == variant
                circling != null -> a.runway == null && a.variant == circling
                else -> false
            }
        }
    }

    /** "3" -> "03", "28R" -> "28R". */
    fun normalizeRunway(r: String): String {
        val digits = r.takeWhile { it.isDigit() }
        return digits.padStart(2, '0') + r.drop(digits.length)
    }
}
