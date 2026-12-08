package dev.frostline.core.rules

/**
 * Designated mountainous areas, 14 CFR Part 95 Subpart B (§§95.13–95.21), as used by
 * AFMAN 11-202V3 para 4.50.2 / Figure 4.9 and Table 4.4.
 *
 * Boundaries are the CFR's coordinates. Where the CFR follows a national border or shoreline,
 * the polygon instead runs out over Canada, Mexico or the sea, which holds no US airports, so
 * the answer for any US airport is the same.
 */
object MountainousAreas {

    private class Area(val name: String, val outline: List<Pt>, val exceptions: List<List<Pt>> = emptyList())

    /** Latitude/longitude in degrees, west and south negative. */
    private data class Pt(val lat: Double, val lon: Double)

    /** Degrees and minutes north, degrees and minutes west. */
    private fun nw(latD: Int, latM: Int, lonD: Int, lonM: Int) = Pt(latD + latM / 60.0, -(lonD + lonM / 60.0))

    private val eastern = Area(
        "Eastern United States (14 CFR 95.13)",
        listOf(
            nw(47, 10, 67, 55),
            nw(49, 0, 67, 55), nw(49, 0, 74, 15), // Canadian border, run out over Canada
            nw(45, 0, 74, 15), nw(44, 20, 75, 30), nw(43, 5, 75, 30), nw(42, 57, 77, 30),
            nw(42, 52, 78, 42), nw(42, 26, 79, 13), nw(42, 5, 80, 0), nw(40, 50, 80, 0),
            nw(40, 26, 79, 54), nw(38, 25, 81, 46), nw(36, 0, 86, 0), nw(33, 37, 86, 45),
            nw(32, 30, 86, 25), nw(33, 22, 85, 0), nw(36, 35, 79, 20), nw(40, 11, 76, 24),
            nw(41, 24, 74, 30), nw(41, 43, 72, 40), nw(42, 13, 72, 44), nw(43, 12, 71, 30),
            nw(43, 45, 70, 30), nw(45, 0, 69, 30),
        ),
        listOf(
            listOf(
                nw(45, 0, 73, 26), nw(44, 32, 73, 4), nw(42, 51, 73, 41), nw(41, 38, 73, 46),
                nw(41, 16, 73, 50), nw(41, 17, 74, 0), nw(41, 25, 73, 58), nw(41, 26, 74, 1),
                nw(41, 37, 73, 58), nw(42, 41, 73, 55), nw(43, 2, 76, 15), nw(43, 17, 75, 21),
                nw(42, 59, 74, 43), nw(42, 52, 73, 53), nw(44, 30, 73, 18), nw(45, 0, 73, 39),
            ),
        ),
    )

    private val western = Area(
        "Western United States (14 CFR 95.15)",
        listOf(
            nw(49, 0, 108, 0), nw(46, 45, 104, 0), nw(44, 6, 103, 15), nw(43, 0, 103, 15),
            nw(41, 52, 103, 39), nw(35, 11, 103, 39), nw(33, 17, 104, 27), nw(32, 17, 104, 14),
            nw(29, 48, 102, 0),
            // Mexican border, Pacific coast and Canadian border, run out over Mexico, the sea and Canada.
            nw(25, 0, 102, 0), nw(25, 0, 130, 0), nw(50, 0, 130, 0), nw(50, 0, 108, 0),
        ),
        listOf(
            // (b)(1) California Central Valley
            listOf(
                nw(35, 25, 119, 9), nw(35, 29, 118, 58), nw(36, 49, 119, 37), nw(38, 30, 121, 24),
                nw(39, 30, 121, 32), nw(40, 8, 122, 8), nw(40, 6, 122, 20), nw(39, 5, 122, 12),
                nw(38, 1, 121, 51), nw(37, 37, 121, 12), nw(37, 0, 120, 58), nw(36, 14, 120, 11),
            ),
            // (b)(2) Puget Sound
            listOf(
                nw(49, 0, 122, 21), nw(48, 34, 122, 21), nw(48, 8, 122, 0), nw(47, 12, 122, 0),
                nw(46, 59, 122, 13), nw(46, 52, 122, 16), nw(46, 50, 122, 40), nw(46, 35, 122, 48),
                nw(46, 35, 123, 17), nw(47, 15, 123, 17), nw(47, 41, 122, 54), nw(48, 3, 122, 48),
                nw(48, 17, 123, 15), nw(49, 0, 123, 15), // border with Canada, run out over Canada
            ),
        ),
    )

    // §95.17: the State of Alaska, except these areas.
    private val alaskaExceptions = listOf(
        // (1) Fairbanks–Nenana
        listOf(
            nw(64, 54, 147, 0), nw(64, 50, 151, 22), nw(63, 50, 152, 50), nw(63, 30, 152, 30),
            nw(63, 30, 151, 30), nw(64, 5, 150, 30), nw(64, 20, 149, 0), nw(64, 7, 146, 30),
            nw(63, 53, 146, 0), nw(63, 53, 145, 0), nw(64, 9, 145, 16), nw(64, 12, 146, 0),
            nw(64, 25, 146, 37),
        ),
        // (2) Anchorage–Homer
        listOf(
            nw(61, 50, 151, 12), nw(61, 24, 150, 28), nw(61, 8, 151, 47), nw(59, 49, 152, 40),
            nw(59, 25, 153, 10), nw(59, 0, 153, 10), nw(59, 33, 151, 28), nw(60, 31, 150, 43),
            nw(61, 13, 149, 39), nw(61, 37, 149, 15), nw(61, 44, 149, 48), nw(62, 23, 149, 54),
            nw(62, 23, 150, 14),
        ),
        // (3) King Salmon–Port Heiden; the shoreline leg closes over Bristol Bay.
        listOf(
            nw(58, 49, 159, 30), nw(59, 40, 157, 0), nw(59, 40, 155, 30), nw(59, 50, 154, 50),
            nw(59, 35, 154, 40), nw(58, 57, 156, 5), nw(58, 0, 156, 20), nw(57, 0, 158, 20),
            nw(56, 43, 158, 39), nw(56, 27, 160, 0),
        ),
        // (4) Bethel–Aniak with Nunivak Island; the shoreline leg runs out over the Bering Sea.
        listOf(
            nw(63, 28, 161, 30), nw(62, 40, 163, 3), nw(62, 5, 162, 38), nw(61, 51, 160, 43),
            nw(62, 55, 160, 30), nw(63, 0, 158, 0), nw(61, 45, 159, 30), nw(61, 34, 159, 15),
            nw(61, 7, 160, 20), nw(60, 25, 160, 40), nw(59, 36, 161, 49),
            nw(59, 36, 167, 30), nw(63, 28, 167, 30),
        ),
        // (5) North Slope, run out over the Arctic Ocean.
        listOf(
            nw(69, 30, 170, 0), nw(69, 30, 156, 0), nw(69, 10, 153, 0), nw(69, 10, 149, 0),
            nw(69, 50, 146, 0), nw(69, 50, 145, 0), nw(69, 35, 141, 0), nw(73, 0, 141, 0), nw(73, 0, 170, 0),
        ),
        // (6) Fort Yukon
        listOf(
            nw(67, 20, 144, 0), nw(66, 0, 143, 0), nw(66, 5, 149, 0), nw(66, 45, 148, 0), nw(67, 0, 147, 0),
        ),
        // (7) Pribilof Islands
        listOf(nw(56, 30, 170, 50), nw(56, 30, 169, 15), nw(57, 20, 169, 15), nw(57, 20, 170, 50)),
    )

    // §95.21 Puerto Rico
    private val puertoRico = listOf(
        nw(18, 22, 66, 58), nw(18, 19, 66, 6), nw(18, 20, 65, 50), nw(18, 20, 65, 42),
        nw(18, 3, 65, 52), nw(18, 2, 65, 51), nw(17, 59, 65, 55), nw(18, 5, 66, 57), nw(18, 11, 67, 7),
    )

    /** Which designated mountainous area contains this point, or null if none. */
    fun areaAt(lat: Double, lon: Double): String? {
        if (isAlaska(lat, lon)) {
            val excepted = alaskaExceptions.any { contains(it, lat, lon) }
            return if (excepted) null else "Alaska (14 CFR 95.17)"
        }
        // §95.19: Kauai, Oahu, Molokai, Lanai, Kahoolawe, Maui and Hawaii (all but Niihau, west of 160.0°W).
        if (lat in 18.5..22.5 && lon in -160.0..-154.5) return "Hawaii (14 CFR 95.19)"
        if (contains(puertoRico, lat, lon)) return "Puerto Rico (14 CFR 95.21)"
        for (a in listOf(eastern, western)) {
            if (contains(a.outline, lat, lon) && a.exceptions.none { contains(it, lat, lon) }) return a.name
        }
        return null
    }

    private fun isAlaska(lat: Double, lon: Double) = lat > 51.0 && (lon < -129.5 || lon > 170.0)

    /** Even-odd ray casting; fine at these scales, where edges are short in latitude/longitude. */
    private fun contains(poly: List<Pt>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.lat > lat) != (b.lat > lat)) {
                val x = a.lon + (lat - a.lat) / (b.lat - a.lat) * (b.lon - a.lon)
                if (lon < x) inside = !inside
            }
            j = i
        }
        return inside
    }
}
