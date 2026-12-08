package dev.frostline.core.chart

import kotlin.math.abs

/** What a CENOR page is, read off its title block: "TACAN RWY 10" at "BARDUFOSS (ENDU)", AD ELEV 254. */
data class CenorPlate(
    val title: String,
    val airport: String,
    val icao: String,
    val elevationFt: Int?,
    /** Threshold and touchdown zone elevations printed on the plate. */
    val elevations: Set<Int>,
)

object CenorPlates {

    private val airportRegex = Regex("""^\s*(.*?\S)\s*\(([A-Z]{4})\)\s*$""")
    private val approachRegex = Regex("""(?i)INSTRUMENT\s+APPROACH\s+CHART""")
    private val elevRegex = Regex("""(?i)\bAD\s+ELEV\s+(-?\d{1,5})\b""")
    private val otherElevRegex = Regex("""(?i)\b(?:THR\s+ELEV|TDZE|TDZ\s+ELEV)\s+(-?\d{1,5})\b""")

    /** The plate described by [page]'s text, or null if it isn't an instrument approach chart. */
    fun describe(page: ChartPage): CenorPlate? = describe(TextRuns.build(page), page.height)

    /**
     * The same, for lettering read by text recognition. The header's small type comes back garbled
     * ("GEILENKIR", "RCHEM"), so the plate is named from its footer, which repeats the procedure and
     * the airport in large type: "TACAN RWY 27        GEILENKIRCHEN (ETNG)". Only if the footer
     * can't be read is the header searched, and then only for a name that looks like a procedure.
     */
    fun describeRecognised(page: ChartPage): CenorPlate? {
        val words = words(page)
        val header = words.filter { it.y > page.height * 0.82f }.joinToString(" ") { it.text }.uppercase()
        // Approach charts only: not the aerodrome chart, departures, arrivals or the waypoint lists.
        if (!Regex("""APP?ROA?C|APPR\b|APP\s*COURSE""").containsMatchIn(header)) return null
        if (Regex("""WAYPOINT|DEPARTURE|ARRIVAL|AERODROME\s+CHART""").containsMatchIn(header)) return null
        val text = words.joinToString(" ") { it.text }
        val footer = describeFooter(words, page.height)
        val plate = footer
            ?: listOfNotNull(describe(page), describeLoosely(TextRuns.build(page), page.height))
                .map { it.copy(title = it.title.uppercase()) }
                .firstOrNull { procedureTitle.matches(it.title) && "FROM" !in it.title }
            ?: return null
        return plate.copy(
            elevationFt = plate.elevationFt ?: Regex("""(?i)\bAD\s+ELEV\s*[|:]?\s*(\d{1,5})\b""").find(text)?.groupValues?.get(1)?.toIntOrNull(),
            elevations = plate.elevations + otherElevRegex.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() },
        )
    }

    /** One recognised word: its text, where it starts, how far it runs, and its type size. */
    private class Word(val text: String, val x: Float, val y: Float, val end: Float, val size: Float)

    /** The page's horizontal words, as recognition separated them (by spaces). */
    private fun words(page: ChartPage): List<Word> {
        val out = mutableListOf<Word>()
        var cur = mutableListOf<Glyph>()
        fun flush() {
            if (cur.isNotEmpty() && cur.first().let { abs(it.dirY) < 0.2f && it.dirX > 0 }) {
                out += Word(cur.joinToString("") { it.text }, cur.first().x, cur.first().y, cur.last().x + cur.last().advance, cur.maxOf { it.size })
            }
            cur = mutableListOf()
        }
        for (g in page.glyphs) if (g.text.isBlank()) flush() else cur += g
        flush()
        return out
    }

    /** "ILS Y OR LOC RWY 27", "COPTER RNP RWY 07", "PAR 08", "TACAN Z RWY 11"… */
    private val procedureTitle = Regex("""^(COPTER\s+)?(ILS|LOC|TACAN|VOR|VORTAC|NDB|RNAV|RNP|GNSS|GPS|SRA|PAR|LPV|DME|ARA|IAA|GHTP)\b[A-Z0-9 ()/,.\-]{0,40}$""")

    private fun describeFooter(words: List<Word>, pageHeight: Float): CenorPlate? {
        val band = words.filter { it.y < pageHeight * 0.07f }
        // The bracketed ident at the bottom right, in the footer's large type.
        fun icaoIn(w: Word) = looseIdent.find(w.text)?.let { m ->
            // "(ETNwW)": one letter read twice.
            val raw = m.groupValues[1].uppercase()
            icaoOf(if (raw.length == 5) raw.zipWithNext().indexOfFirst { (a, b) -> a == b }.let { if (it < 0) raw else raw.removeRange(it, it + 1) } else raw)
        }
        // ("(GNSS)" in the procedure's name has the same shape, but isn't an ICAO ident.)
        val ident = band.filter { icaoIn(it) != null }.maxByOrNull { it.x } ?: return null
        val icao = icaoIn(ident)!!
        // Its line only: minimums like "(800-3.6)" sit just above it, coordinates in tiny type beside it.
        val names = band.filter { abs(it.y - ident.y) < ident.size * 0.3f && it.size >= ident.size * 0.6f && it.x < ident.x && !coordinate.containsMatchIn(it.text) }
            .sortedBy { it.x } + ident
        val identAt = names.size - 1
        if (identAt < 2) return null
        val before = names.subList(0, identAt)
        val split = (1 until before.size).maxByOrNull { before[it].x - before[it - 1].end } ?: return null
        // The name ends where a wide gap begins: what lies beyond is the coordinates' scraps ("016 07E").
        val left = before.subList(0, split)
        val end = (1 until left.size).firstOrNull { left[it].x - left[it - 1].end > 2.5f * left[it].size } ?: left.size
        val title = fixLetters(left.subList(0, end).joinToString(" ") { it.text }.uppercase())
            .replace(Regex("""\bR\w?WY\b"""), "RWY").replace(Regex("""\b([A-Z])\1\b"""), "$1")
            .replace(Regex("""\s+\d{3,}$"""), "").replace(Regex("""([()])\1+"""), "$1")
        // "o13CASLAV": a scrap of the coordinates run into the name.
        val airport = before.subList(split, before.size).map { it.text.replace(Regex("""^[a-z0-9°.,']*\d[a-z0-9°.,']*(?=[A-Z]{3})"""), "") }
            .filter { w -> w.none { it.isDigit() } }
            .joinToString(" ").uppercase().trim()
        if (!procedureTitle.matches(title) || airport.length < 3) return null
        return CenorPlate(title = title, airport = airport, icao = icao, elevationFt = null, elevations = emptySet())
    }

    private val coordinate = Regex("""°|\d{2,}[.,'’]\d{2}.*[NSEW]'?$""")
    private val looseIdent = Regex("""^[(\[{|]?([A-Z0-9]{4,5})[)\]}|lI1]?[.,]?$""", RegexOption.IGNORE_CASE)

    /** "L0C" is LOC: a zero inside a word of letters is the letter O. */
    private fun fixLetters(s: String) = s.split(' ').joinToString(" ") { w ->
        if (w.any { it.isLetter() } && w.count { it.isDigit() } == 1 && '0' in w && w.length >= 3) w.replace('0', 'O') else w
    }

    private val looseAirport = Regex("""([A-Z][A-Z .'/-]*[A-Z])\s*[(\[{|]\s*([A-Z0-9]{4})\s*[)\]}|lI1]?""")
    private val procedureWords = Regex("""\b(RWY|ILS|LOC|TACAN|VOR|VORTAC|NDB|RNAV|RNP|GNSS|GPS|SRA|PAR|LPV|COPTER|DME)[A-Z]?\b""")
    private val notTitle = Regex("""(?i)ELEV|RADAR|TOWER|TWR|ATIS|APP\s*COURSE|FAF|CHART|LENGTH|\d{3}\.\d""")

    private fun icaoOf(raw: String): String? {
        val fixed = raw.map { when (it) { '0' -> 'O'; '1' -> 'I'; '5' -> 'S'; '8' -> 'B'; '2' -> 'Z'; else -> it } }.joinToString("")
        return fixed.takeIf { Regex("""[EL][A-Z]{3}""").matches(it) }
    }

    private fun describeLoosely(runs: List<TextRun>, pageHeight: Float): CenorPlate? {
        val all = runs.filter { it.isHorizontal }
        val top = all.filter { it.first.y > pageHeight * 0.82f }
        val bottom = all.filter { it.first.y < pageHeight * 0.12f }
        val topText = top.joinToString(" ") { it.text }
        if (!Regex("""(?i)APPR\w*\s*CHART|INSTRUMENT\s+(APPR\w*|(APPR\w*\s+)?CHART)""").containsMatchIn(topText)) return null
        if (Regex("""(?i)WAYPOINT\s+LIST""").containsMatchIn(topText)) return null
        fun airportsIn(rs: List<TextRun>): List<Pair<String, String>> = rs.flatMap { r ->
            looseAirport.findAll(r.text.uppercase()).mapNotNull { m ->
                val icao = icaoOf(m.groupValues[2]) ?: return@mapNotNull null
                // Whatever the line ran into the name: the chart type, a box's label, a stray letter.
                val name = m.groupValues[1]
                    .replace(Regex("""^.*?(?:ELEV\s*\d+|PANS-OPS|CHART|MIL\s+ONLY)\s*"""), "")
                    .replace(Regex("""^(?:[A-Z]{1,2}\s+)+"""), "")
                    .trim()
                (name to icao).takeIf { name.length >= 3 && !procedureWords.containsMatchIn(name) }
            }.toList()
        }
        // Recognition may leave the name and the bracketed ident as two pieces of one line.
        fun lines(rs: List<TextRun>): List<TextRun> {
            val out = mutableListOf<List<TextRun>>()
            for (r in rs.sortedBy { it.first.x }) {
                val line = out.firstOrNull { l -> abs(l.last().first.y - r.first.y) < 0.4f * r.size }
                if (line != null) out[out.indexOf(line)] = line + r else out += listOf(r)
            }
            return out.filter { it.size > 1 }.map { l -> TextRun(l.flatMap { it.glyphs }, l.joinToString(" ") { it.text.trim() }, IntArray(0)) }
        }
        val found = listOf(top, bottom, lines(top), lines(bottom)).flatMap { airportsIn(it) }
        // The header and the footer both name the airport: the ident they agree on, the plainest name.
        val icao = found.groupingBy { it.second }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val airport = found.filter { it.second == icao }.map { it.first }.minBy { it.length }
        fun titleIn(rs: List<TextRun>): String? = rs.sortedByDescending { it.first.y }.map { r ->
            r.text.uppercase()
                .replace(Regex("""PANS-OPS|MIPS"""), " ")
                // What follows the name in the header: the chart type, the field elevation, the airport.
                .replace(Regex("""\s*(INSTRUMENT\b|\W?AD\s+ELEV\b).*$"""), "")
                .replace(looseAirport) { m -> if (icaoOf(m.groupValues[2]) == icao) " " else m.value }
                .replace(Regex("""\s+"""), " ").trim()
                .trimStart { !it.isLetterOrDigit() && it != '(' }.trimEnd(',', '.', ';', ' ')
        }.firstOrNull { procedureWords.containsMatchIn(it) && !notTitle.containsMatchIn(it) && it.length in 5..40 }
        // The footer's title is in large bold type, usually read cleanly; the header's competes with the boxes.
        val title = listOfNotNull(titleIn(bottom), titleIn(lines(bottom)), titleIn(top), titleIn(lines(top))).maxByOrNull { procedureWords.findAll(it).count() } ?: return null
        val text = runs.joinToString("\n") { it.text }
        return CenorPlate(
            title = title,
            airport = airport,
            icao = icao,
            elevationFt = Regex("""(?i)\bAD\s+ELEV\s*[|:]?\s*(\d{1,5})\b""").find(text)?.groupValues?.get(1)?.toIntOrNull(),
            elevations = otherElevRegex.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet(),
        )
    }

    fun describe(runs: List<TextRun>, pageHeight: Float): CenorPlate? {
        val top = runs.filter { it.isHorizontal && it.first.y > pageHeight * 0.85f }
        if (top.none { approachRegex.containsMatchIn(it.text) }) return null
        // The title block's airport line, top right; the procedure's name is the line just above it.
        val airportRun = top.filter { airportRegex.matches(it.text) }.maxByOrNull { it.first.y } ?: return null
        val m = airportRegex.find(airportRun.text)!!
        val right = airportRun.first.x + airportRun.box().length
        val titleRun = top.filter {
            it !== airportRun && it.first.y > airportRun.first.y && it.first.y - airportRun.first.y < 3f * airportRun.size &&
                kotlin.math.abs(it.first.x + it.box().length - right) < 3f * airportRun.size
        }.minByOrNull { it.first.y } ?: return null
        val title = titleRun.text.trim().replace(Regex("""\s+"""), " ")
        // The RNP charts' companion pages list waypoints: no altitudes to correct.
        if (Regex("""(?i)WAYPOINT\s+LIST""").containsMatchIn(title)) return null
        val text = runs.joinToString("\n") { it.text }
        return CenorPlate(
            title = title,
            airport = m.groupValues[1].replace(Regex("""\s+"""), " "),
            icao = m.groupValues[2],
            elevationFt = elevRegex.find(text)?.groupValues?.get(1)?.toIntOrNull(),
            elevations = otherElevRegex.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet(),
        )
    }
}
