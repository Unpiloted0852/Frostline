package dev.frostline.core.cifp

/**
 * Reader for the FAA's Coded Instrument Flight Procedures (CIFP), an ARINC 424-18 file
 * (FAACIFP18) published every 28 days. Only what Frostline needs is read: airports, runways,
 * approach legs and minimum sector altitudes. Columns below are ARINC 424's, counted from 1.
 */
data class Airport(
    val icao: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val elevationFt: Int,
    val runways: List<Runway>,
    val approaches: List<Approach>,
    val msas: List<Msa>,
)

data class Runway(val id: String, val thresholdElevationFt: Int)

/** Altitude constraint descriptor (ARINC 424 col 83) and the charted altitude it implies. */
enum class AltitudeKind { AT_OR_ABOVE, AT_OR_BELOW, AT, BETWEEN }

/** What part of the approach a leg's altitude belongs to. */
enum class Segment(val label: String) {
    INITIAL("Initial approach"),
    PROCEDURE_TURN("Procedure turn"),
    INTERMEDIATE("Intermediate"),
    FINAL_APPROACH_FIX("Final approach fix"),
    FINAL("Inside the FAF"),
    MISSED("Missed approach"),
}

data class Leg(
    val routeType: Char,
    val transition: String,
    val sequence: Int,
    val fix: String,
    val description: String,
    val pathTerminator: String,
    val altitudeDescriptor: Char,
    val altitude1: Int?,
    val altitude2: Int?,
) {
    val isFaf get() = description.getOrNull(3) == 'F'
    val isMissedApproachPoint get() = description.getOrNull(3) == 'M'
    val startsMissedApproach get() = description.getOrNull(2) == 'M'
    val isProcedureTurn get() = pathTerminator == "PI" || pathTerminator == "HF"

    /**
     * The minimum altitude a chart shows for this leg, or null. For "between" constraints (B)
     * altitude 1 is the ceiling and altitude 2 the floor; C puts the floor in altitude 2.
     * Glidepath/vertical-angle descriptors (G H I J V X Y) keep the charted value in altitude 1.
     */
    val chartedMinimum: Int?
        get() = when (altitudeDescriptor) {
            '-', 'Y' -> null
            'B' -> altitude2
            'C' -> altitude2
            else -> altitude1
        }

    /** A charted ceiling ("at or below"), which is never corrected. */
    val chartedMaximum: Int?
        get() = when (altitudeDescriptor) {
            '-', 'Y' -> altitude1
            'B' -> altitude1
            else -> null
        }
}

/** One coded approach, e.g. I03 (ILS RWY 03) with its transitions and missed approach. */
data class Approach(val id: String, val legs: List<Leg>) {
    /** The type letter of the final approach route (I, L, R, H, V, S, D, N, B, X, ...). */
    val finalRouteType: Char get() = legs.firstOrNull { it.routeType != 'A' && it.routeType != 'Z' }?.routeType ?: id[0]

    /** Runway like "03" or "28R", or null for circling-only approaches. */
    val runway: String? get() = parsedId.first
    /** Variant letter: Y/Z for "RNAV (GPS) Y RWY 28R", or A..F for circling "VOR-A". */
    val variant: Char? get() = parsedId.second

    private val parsedId: Pair<String?, Char?> by lazy { parseId(id) }

    /** Every coded altitude with the segment it belongs to. */
    fun altitudes(): List<CodedAltitude> {
        val out = mutableListOf<CodedAltitude>()
        val byRoute = legs.groupBy { it.routeType to it.transition }
        for ((key, routeLegs) in byRoute) {
            val (route, transition) = key
            if (route == 'A') {
                for (leg in routeLegs) leg.toCoded(if (leg.isProcedureTurn) Segment.PROCEDURE_TURN else Segment.INITIAL, transition)?.let(out::add)
                continue
            }
            var phase = Segment.INTERMEDIATE
            for (leg in routeLegs.sortedBy { it.sequence }) {
                if (leg.startsMissedApproach) phase = Segment.MISSED
                val segment = when {
                    phase == Segment.MISSED -> Segment.MISSED
                    leg.isFaf -> Segment.FINAL_APPROACH_FIX
                    leg.isMissedApproachPoint -> null // threshold crossing height, not a charted altitude
                    leg.isProcedureTurn -> Segment.PROCEDURE_TURN
                    else -> phase
                }
                if (leg.isFaf) phase = Segment.FINAL
                if (segment != null) leg.toCoded(segment, transition)?.let(out::add)
            }
        }
        return out
    }

    private fun Leg.toCoded(segment: Segment, transition: String): CodedAltitude? {
        val min = chartedMinimum
        val max = chartedMaximum
        if (min == null && max == null) return null
        return CodedAltitude(min ?: max!!, min == null, segment, fix, transition, id)
    }

    companion object {
        /** "I03" -> (03, null); "R28RY" -> (28R, Y); "VOR-A" -> (null, A); "RNV-F" -> (null, F). */
        fun parseId(id: String): Pair<String?, Char?> {
            val dash = id.indexOf('-')
            if (dash >= 0) return null to id.substring(dash + 1).firstOrNull { it.isLetter() }
            val m = Regex("^.(\\d{2}[LRC]?)([A-Z])?").find(id.trim()) ?: return null to null
            return m.groupValues[1] to m.groupValues[2].firstOrNull()
        }
    }
}

data class CodedAltitude(
    val feet: Int,
    /** True for an "at or below" ceiling: shown to the pilot but not corrected. */
    val isMaximum: Boolean,
    val segment: Segment,
    val fix: String,
    val transition: String,
    val approachId: String,
)

data class Msa(val center: String, val sectors: List<Sector>) {
    data class Sector(val fromBearing: Int, val toBearing: Int, val altitudeFt: Int, val radiusNm: Int)
}

object CifpParser {

    /** Lines of the CIFP file that belong to one airport (section P, all subsections), in file order. */
    fun isAirportLine(line: String) = line.length >= 13 && line[0] == 'S' && line[4] == 'P' && line[5] == ' '

    fun airportIdent(line: String) = line.substring(6, 10).trim()

    fun parseAirport(lines: List<String>): Airport? {
        val header = lines.firstOrNull { it.col(13) == "A" } ?: return null
        val icao = header.col(7, 10).trim()
        val runways = lines.filter { it.col(13) == "G" && it.col(39).let { c -> c == "0" || c == "1" } }.mapNotNull { l ->
            val elev = l.col(67, 71).trim().toIntOrNull() ?: return@mapNotNull null
            Runway(l.col(14, 18).trim(), elev)
        }
        val legs = lines.filter { it.col(13) == "F" && isPrimary(it.col(39)) }.map(::parseLeg)
        val approaches = legs.groupBy { it.first }.map { (id, l) -> Approach(id, l.map { it.second }) }
        val msas = lines.filter { it.col(13) == "S" && isPrimary(it.col(39)) }.mapNotNull(::parseMsa)
        return Airport(
            icao = icao,
            name = header.col(94, 123).trim(),
            lat = parseLat(header.col(33, 41)),
            lon = parseLon(header.col(42, 51)),
            elevationFt = header.col(57, 61).trim().toInt(),
            runways = runways,
            approaches = approaches,
            msas = msas,
        )
    }

    // Continuation number 0 or 1 is the primary record; 2+ are continuations with other data.
    private fun isPrimary(c: String) = c == "0" || c == "1"

    private fun parseLeg(l: String): Pair<String, Leg> = l.col(14, 19).trim() to Leg(
        routeType = l.col(20)[0],
        transition = l.col(21, 25).trim(),
        sequence = l.col(27, 29).trim().toIntOrNull() ?: 0,
        fix = l.col(30, 34).trim(),
        description = l.col(40, 43),
        pathTerminator = l.col(48, 49),
        altitudeDescriptor = l.col(83)[0],
        altitude1 = parseAltitude(l.col(85, 89)),
        altitude2 = parseAltitude(l.col(90, 94)),
    )

    private fun parseMsa(l: String): Msa? {
        val sectors = (0 until 7).mapNotNull { i ->
            val start = 43 + i * 11
            val s = l.col(start, start + 10)
            if (s.isBlank()) return@mapNotNull null
            val from = s.substring(0, 3).toIntOrNull() ?: return@mapNotNull null
            val to = s.substring(3, 6).toIntOrNull() ?: return@mapNotNull null
            val alt = s.substring(6, 9).toIntOrNull() ?: return@mapNotNull null
            Msa.Sector(from, to, alt * 100, s.substring(9, 11).trim().toIntOrNull() ?: 25)
        }
        if (sectors.isEmpty()) return null
        return Msa(l.col(14, 18).trim(), sectors)
    }

    /** "02900" -> 2900, "FL180" -> 18000, blank -> null. */
    fun parseAltitude(s: String): Int? {
        val t = s.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("FL")) return t.substring(2).toIntOrNull()?.times(100)
        return t.toIntOrNull()
    }

    private fun parseLat(s: String): Double {
        val deg = s.substring(1, 3).toInt(); val min = s.substring(3, 5).toInt(); val sec = s.substring(5, 9).toInt() / 100.0
        val v = deg + min / 60.0 + sec / 3600.0
        return if (s[0] == 'S') -v else v
    }

    private fun parseLon(s: String): Double {
        val deg = s.substring(1, 4).toInt(); val min = s.substring(4, 6).toInt(); val sec = s.substring(6, 10).toInt() / 100.0
        val v = deg + min / 60.0 + sec / 3600.0
        return if (s[0] == 'W') -v else v
    }

    /** ARINC column [from]..[to], 1-based and inclusive; blank-padded past the end of the line. */
    private fun String.col(from: Int, to: Int = from): String =
        if (length >= to) substring(from - 1, to) else padEnd(to).substring(from - 1, to)
}
