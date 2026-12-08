package dev.frostline.core.chart

import kotlin.math.abs

/** How an altitude appears on the chart. */
enum class AltitudeKind(val label: String) {
    /** Decision altitude in the minimums table (precision or vertically guided line). */
    DECISION_ALTITUDE("DA"),
    /** Minimum descent altitude in the minimums table (straight-in non-precision or circling). */
    MINIMUM_DESCENT_ALTITUDE("MDA"),
    /** A number standing alone in the plan or profile view, MSA circle or missed approach icons. */
    CHARTED("Charted altitude"),
    /** An altitude in the missed approach instructions or another note ("Climb to 3600"). */
    NOTE("Note"),
    /** Emergency safe altitude (military charts). */
    EMERGENCY_SAFE("Emergency safe altitude"),
}

/** An altitude found on the chart: its value, where it is drawn and what it is. */
data class ChartAltitude(
    val feet: Int,
    val kind: AltitudeKind,
    val box: OrientedBox,
    /** Text it was read from, for the review list ("Climb to 3600 then", "1088/24"). */
    val context: String,
    /** For minimums: the line it is on ("S-ILS 3", "CIRCLING"). */
    val minimumsLine: String? = null,
    /** Bar under (minimum), over (maximum) or both (mandatory), when the page was rendered to check. */
    val rule: ChartRaster.Rule = ChartRaster.Rule.NONE,
    /** In a table row (CENOR's DME/altitude table): corrected in place, cell borders aren't bars. */
    val inTable: Boolean = false,
) {
    /** An "at or below" altitude: overlined only. Never corrected. */
    val isCeiling: Boolean get() = rule == ChartRaster.Rule.OVER
}

/**
 * A chart note for flying with a remote altimeter setting, e.g. "When local altimeter setting not
 * received, use CKN altimeter setting and increase DA to 1107 feet and all MDA 80 feet" or
 * "... increase LPV DA to 1219 feet ...; increase LNAV/VNAV DA to 1313 feet ...; increase all MDAs 100 feet".
 */
data class RemoteAltimeterNote(
    val ident: String,
    val sentence: String,
    val adjustments: List<Adjustment>,
) {
    /**
     * [line] limits it to one line of minimums ("LPV", "VNAV", "ILS"); null means every DA or MDA.
     * Either [toFt] (new value) or [byFt] (increase) is set.
     */
    data class Adjustment(val decision: Boolean, val line: String?, val toFt: Int?, val byFt: Int?)

    /** The adjusted minimum, or null if the note says nothing about it. */
    fun adjust(value: Int, isDecision: Boolean, minimumsLine: String?): Int? {
        val key = lineKey(minimumsLine)
        val a = adjustments.firstOrNull { it.decision == isDecision && it.line != null && it.line == key }
            ?: adjustments.firstOrNull { it.decision == isDecision && it.line == null }
            ?: return null
        return a.toFt ?: (value + (a.byFt ?: 0))
    }

    companion object {
        /** Reduces a minimums line label to one key: "LNAV/ VNAV DA" -> VNAV, "S-ILS 3" -> ILS. */
        fun lineKey(label: String?): String? {
            val t = label?.uppercase() ?: return null
            return listOf("VNAV", "LPV", "GLS", "RNP", "ILS", "LNAV", "LOC", "CIRCLING").firstOrNull { it in t }
        }
    }
}

data class ChartReading(
    val altitudes: List<ChartAltitude>,
    val snowflakeTempC: Int?,
    val remoteAltimeter: RemoteAltimeterNote?,
    /** All the page's text, every run on its own line, for search and debugging. */
    val runs: List<TextRun>,
    /** Values read inside the chart's MSA circle (CENOR charts, which have no coded MSA). */
    val msaFt: Set<Int> = emptySet(),
    /** "TA 7000": the transition altitude printed on the chart (CENOR). */
    val transitionAltitudeFt: Int? = null,
)

/** What the reader is told about the airport, to tell altitudes from elevations. */
data class ChartContext(
    val sourceElevationFt: Int,
    /**
     * A CENOR chart: obstacle and spot heights are set in small type, minimums print the DA/MDA apart
     * from the visibility, recommended altitudes sit in an "ALT" row, and notes say "to 1300 ft".
     */
    val cenor: Boolean = false,
    /** Airport, touchdown zone and threshold elevations, which are printed but never corrected. */
    val elevations: Set<Int> = emptySet(),
    /** Altitudes the CIFP codes for this approach, if any: these are accepted wherever they stand. */
    val codedAltitudes: Set<Int> = emptySet(),
)

/**
 * Reads an FAA/DoD terminal procedure chart's text and finds the altitudes on it.
 *
 * It looks in three places, each with its own test so frequencies, courses, distances, obstacle
 * elevations and runway lengths are left alone:
 *  - the minimums table: a number followed by "-" (visibility) or "/" (RVR), like 1380-1 or 1088/24;
 *  - numbers standing alone in the plan and profile views: multiples of 100 (all route, MSA and
 *    missed approach altitudes), large-type multiples of 20 (profile step-downs such as 3260), or a
 *    value the CIFP codes for the approach;
 *  - notes: a number after "to", "at" or "maintain" ("Climb to 3600"), and the emergency safe altitude.
 */
object ChartReader {

    private val numberRegex = Regex("""(?<![\w.,/-])(\d{1,2},\d{3}|\d{3,5})(?![\w]|[.,]\d)""")
    // "1075-½": the visibility after the dash may be a fraction drawn as its own glyph, apart from the
    // run, so a run that ends at the dash is a minimum too.
    private val minimumRegex = Regex("""^\s*[•∙·*#]?\s*(\d{3,5})\s*[-–‐−/]\s*(?:\d|[½¼¾⅛⅜⅝⅞]|NA|$)""")
    // "to 3000ft.": CENOR sometimes sets the unit hard against the number.
    private val noteRegex = Regex("""(?i)\b(?:to|at|maintain)\s+(\d{1,2},\d{3}|\d{3,5})(?:\b|(?=ft\b))(?![.,]\d)""")
    private val safeAltRegex = Regex("""(?i)SAFE\s+ALT(?:ITUDE)?\s+\d+\s*NM\s+(\d{1,2},?\d{3})""")
    private val notAnAltitudeBefore = Regex("""(?i)(?:\bDA|\bMDA|\bDH|\bRVR|visibility|max(?:imum)?(?:\s+holding)?\s+alt(?:itude)?|\bcrs|\bheading|\bradial)\s*(?:to|at)?\s*$""")
    private val notAnAltitudeAfter = Regex("""(?i)^\s*(?:feet|ft\b|°|nm\b|dme\b|knots|kts|fpm|%|sm\b|mile)""")
    private val snowflakeRegex = Regex("""^\s*[-−–](\d{1,2})\s*°\s*C\s*$""")
    private val tableLabelRegex = Regex("""(?i)knots|fpm|ft/nm|v/v|min:sec|gnd\s*speed|kts|climb\s+rate""")
    private val minimumsLabelRegex = Regex("""(?i)^\s*(S-|CIRCLING|LPV|LNAV|VNAV|RNP|GLS|PAR|ASR|C\s|ILS|LOC|VOR|NDB|TACAN|RNAV|SRA)""")
    /** The visibility after a DA/MDA printed as its own piece of text: "- 5.0  1567 (1600-5.0)", "- 550 230". */
    // The dash may stand alone: some charts write the visibility's characters out of order.
    private val minimumTailRegex = Regex("""^\s*[-–‐−]\s*(?:\d|$)""")
    private val altitudeRowLabel = Regex("""(?i)^\s*ALT(?:ITUDE)?\b(?!\s*SETTING)""")
    private val numbersRegex = Regex("""\d{1,2},\d{3}|\d{3,5}""")
    /** CENOR obstacle and spot heights are 4.4 pt; altitudes are 6 pt and up. */
    private const val CENOR_MIN_ALTITUDE_SIZE = 5.2f

    /** What the obstacle symbol comes out as. */
    private val OBSTACLE_MARKS = setOf("A", "Ä", "Â", "À", "Á", "Å", "Λ", "ʌ", "Ʌ", "∧", "^", "K", "⋀", "▲")

    /** A visibility at the end of a piece of text: "1.2", "- 0.8/550", "2,3". */
    private val visibilityEnd = Regex("""(?:^|[\s-])\d[.,]\d{1,2}(?:/\d{2,4})?\s*$""")
    private val decisionAltitudeLine = Regex("""(?i)ILS|LPV|VNAV|GLS|RNP|PAR|\bDA\b""")

    fun read(page: ChartPage, context: ChartContext, raster: ChartRaster? = null): ChartReading {
        val runs = TextRuns.build(page)
        val headerCut = headerCutoff(page, runs)
        val tableRows = runs.filter { tableLabelRegex.containsMatchIn(it.text) }
        val found = mutableListOf<ChartAltitude>()
        // For note tokens: the line they sit on and their character range, to find their ink later.
        val noteSpans = HashMap<ChartAltitude, Pair<TextRun, IntRange>>()
        // CENOR numbers that count only with a bar under or over them.
        val needsBar = HashSet<ChartAltitude>()

        for ((i, run) in runs.withIndex()) {
            val text = run.text
            val trimmed = text.trim()
            val inHeader = run.first.y > headerCut

            // 1. Minimums table.
            minimumRegex.find(text)?.let { m ->
                val g = m.groups[1]!!
                val v = g.value.toInt()
                if (v > context.sourceElevationFt && !inHeader) {
                    val line = minimumsLineFor(run, runs)
                    val kind = if (line != null && decisionAltitudeLine.containsMatchIn(line)) AltitudeKind.DECISION_ALTITUDE
                    else AltitudeKind.MINIMUM_DESCENT_ALTITUDE
                    found += ChartAltitude(v, kind, run.box(g.range.first, g.range.last + 1), trimmed, line)
                }
                return@let
            }
            if (minimumRegex.containsMatchIn(text)) continue

            // 1b. A row of recommended altitudes beside an "ALT" label (CENOR's DME/altitude table).
            if (!inHeader && altitudeRow(run, runs)) {
                for (m in numbersRegex.findAll(text)) {
                    val v = m.value.replace(",", "").toInt()
                    // Labelled as altitudes, so even low ones count (330 ft at a sea-level field).
                    if (v <= context.sourceElevationFt) continue
                    found += ChartAltitude(v, AltitudeKind.CHARTED, run.box(m.range.first, m.range.last + 1), trimmed, inTable = true)
                }
                continue
            }

            // 2. A number on its own.
            val whole = Regex("""^\s*[*]?(\d{1,2},\d{3}|\d{3,5})\s*$""").find(text)
            if (whole != null) {
                val g = whole.groups[1]!!
                val v = g.value.replace(",", "").toInt()
                // A DA/MDA whose visibility is printed as a separate piece of text just after it.
                if (!inHeader && v > context.sourceElevationFt && minimumTailAfter(run, runs)) {
                    val line = minimumsLineFor(run, runs)
                    val kind = if (line != null && decisionAltitudeLine.containsMatchIn(line)) AltitudeKind.DECISION_ALTITUDE
                    else AltitudeKind.MINIMUM_DESCENT_ALTITUDE
                    found += ChartAltitude(v, kind, run.box(g.range.first, g.range.last + 1), trimmed, line)
                    continue
                }
                if (context.cenor && (run.size < CENOR_MIN_ALTITUDE_SIZE || airspaceLimit(run, runs) ||
                        obstacleMarked(run, runs) || followsVisibility(run, runs))) continue
                // CENOR has no coded data to vouch for 750 or 1930; a bar under or over it does (checked below).
                val barred = context.cenor && !inHeader && v % 10 == 0 && v > maxOf(360, context.sourceElevationFt) &&
                    v !in context.elevations && !acceptStandalone(v, run, context)
                if (barred && tableRows.none { onSameRow(it, run) } && !isRunwaySize(run, runs)) {
                    val alt = ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.range.first, g.range.last + 1), trimmed)
                    found += alt; needsBar += alt
                    continue
                }
                if (!inHeader && acceptStandalone(v, run, context) && tableRows.none { onSameRow(it, run) } && !isRunwaySize(run, runs)) {
                    found += ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.range.first, g.range.last + 1), trimmed)
                }
                continue
            }

            // 2b. A route altitude with a word after it: "6000 to MUSTY", "2900 NoPT".
            Regex("""^\s*(\d{1,2},\d{3}|\d{3,5})\s+(?:NoPT\b|to\s)""").find(text)?.let { m ->
                val g = m.groups[1]!!
                val v = g.value.replace(",", "").toInt()
                if (!inHeader && acceptStandalone(v, run, context)) {
                    found += ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.range.first, g.range.last + 1), trimmed)
                }
            }

            // 3. Notes.
            safeAltRegex.find(text)?.let { m ->
                val g = m.groups[1]!!
                val alt = ChartAltitude(g.value.replace(",", "").toInt(), AltitudeKind.EMERGENCY_SAFE, run.box(g.range.first, g.range.last + 1), trimmed)
                found += alt; noteSpans[alt] = run to g.range
            }
            val before = previousLineText(runs, i)
            for (m in noteRegex.findAll(text)) {
                val g = m.groups[1]!!
                val v = g.value.replace(",", "").toInt()
                if (v <= maxOf(360, context.sourceElevationFt) || v in context.elevations) continue
                val prefix = text.substring(0, m.range.first)
                if (notAnAltitudeBefore.containsMatchIn(prefix)) continue
                val after = text.substring(g.range.last + 1)
                // CENOR spells out the unit: "Climb straight ahead to 1300 ft", "climbing to 2800 ft".
                // The "climb" may be on the line above: "At 1 DME climb on Track 092°" / "outbound to 3000ft.".
                val climbFeet = context.cenor && Regex("""(?i)^\s*ft\b""").containsMatchIn(after) &&
                    (climbToFeet.containsMatchIn(text.substring(0, g.range.first)) || climbToFeet.containsMatchIn("${before.orEmpty()} ${text.substring(0, g.range.first)}"))
                if (!climbFeet && notAnAltitudeAfter.containsMatchIn(after)) continue
                val alt = ChartAltitude(v, AltitudeKind.NOTE, run.box(g.range.first, g.range.last + 1), trimmed)
                found += alt; noteSpans[alt] = run to g.range
            }
            // CENOR missed approaches turn at an altitude: "Passing 1000 ft, intercept BAR R-292".
            if (context.cenor) for (m in passingRegex.findAll(text)) {
                val g = m.groups[1]!!
                val v = g.value.replace(",", "").toInt()
                if (v <= maxOf(360, context.sourceElevationFt) || v in context.elevations) continue
                val alt = ChartAltitude(v, AltitudeKind.NOTE, run.box(g.range.first, g.range.last + 1), trimmed)
                found += alt; noteSpans[alt] = run to g.range
            }
            // A note whose "to" ended the line above: "... Climb to" / "3600 then ..."
            Regex("""^\s*(\d{1,2},\d{3}|\d{3,5})\b(?![.,]\d)""").find(text)?.let { m ->
                val g = m.groups[1]!!
                val v = g.value.replace(",", "").toInt()
                val after = text.substring(g.range.last + 1)
                // "... Passing" / "1000 ft, intercept ...": a CENOR turn altitude across a line break.
                if (context.cenor && before != null && Regex("""(?i)\bpassing\s*$""").containsMatchIn(before) &&
                    Regex("""(?i)^\s*ft\b""").containsMatchIn(after) && v > maxOf(360, context.sourceElevationFt)
                ) {
                    val alt = ChartAltitude(v, AltitudeKind.NOTE, run.box(g.range.first, g.range.last + 1), "$before $trimmed")
                    found += alt; noteSpans[alt] = run to g.range
                    return@let
                }
                if (before != null && Regex("""(?i)\b(?:to|at|maintain)\s*$""").containsMatchIn(before) &&
                    !notAnAltitudeBefore.containsMatchIn(before) && v > maxOf(360, context.sourceElevationFt) &&
                    (!notAnAltitudeAfter.containsMatchIn(text.substring(g.range.last + 1)) ||
                        (context.cenor && climbToFeet.containsMatchIn(before) && Regex("""(?i)^\s*ft\b""").containsMatchIn(text.substring(g.range.last + 1))))
                ) {
                    val alt = ChartAltitude(v, AltitudeKind.NOTE, run.box(g.range.first, g.range.last + 1), "$before $trimmed")
                    found += alt; noteSpans[alt] = run to g.range
                }
            }
        }

        val checked = if (raster == null) found.filter { it !in needsBar } else found.mapNotNull { a ->
            when (a.kind) {
                AltitudeKind.DECISION_ALTITUDE, AltitudeKind.MINIMUM_DESCENT_ALTITUDE -> a
                // Terrain contour labels are brown; every altitude is printed in black.
                else -> if (!raster.isBlackInk(a.box)) null
                else if (a.inTable) a
                else if (a.kind == AltitudeKind.CHARTED) raster.rule(a.box).let { r ->
                    if (a in needsBar && r == ChartRaster.Rule.NONE) null else a.copy(rule = r)
                }
                else noteSpans[a]?.let { (run, range) -> snapped(a, run, range, raster) } ?: a
            }
        }
        val snowflake = runs.firstNotNullOfOrNull { snowflakeRegex.find(it.text)?.groupValues?.get(1)?.toInt()?.let { -it } }
        if (!context.cenor) return ChartReading(checked, snowflake, remoteAltimeter(runs), runs)
        // The MSA circle sits under its "MSA BAR 25 NM" label; its sector altitudes are inside it.
        val msaLabels = runs.filter { it.isHorizontal && Regex("""(?i)\bMSA\b.*\d+\s*NM""").containsMatchIn(it.text) }
        val msa = checked.filter { a ->
            a.kind == AltitudeKind.CHARTED && msaLabels.any { l ->
                val dy = l.first.y - a.box.y
                val cx = l.first.x + l.box().length / 2
                dy in 0f..(12f * l.size) && abs(a.box.x + a.box.length / 2 - cx) < 10f * l.size
            }
        }.map { it.feet }.toSet()
        val ta = runs.firstNotNullOfOrNull { Regex("""\bTA\s*(\d{4,5})\b""").find(it.text)?.groupValues?.get(1)?.toIntOrNull() }
        return ChartReading(checked, snowflake, remoteAltimeter(runs), runs, msa, ta)
    }

    private fun snapped(a: ChartAltitude, run: TextRun, range: IntRange, raster: ChartRaster): ChartAltitude {
        val line = run.box()
        val start = (a.box.x - line.x) * line.dirX + (a.box.y - line.y) * line.dirY
        val words = Regex("""\S+""").findAll(run.text).toList()
        val index = words.indexOfFirst { range.first in it.range }
        if (index < 0) return a
        val (s0, s1) = raster.snapWord(line, start, start + a.box.length, run.size, index, words.size) ?: return a
        return a.copy(box = a.box.copy(x = line.x + line.dirX * s0, y = line.y + line.dirY * s0, length = s1 - s0))
    }

    private fun acceptStandalone(v: Int, run: TextRun, c: ChartContext): Boolean {
        if (v <= maxOf(360, c.sourceElevationFt)) return false
        if (v in c.elevations) return false
        if (v in c.codedAltitudes) return true
        if (v % 100 == 0) return true
        // Profile-view step-downs (KNID TACAN Y RWY 3: 3260) are in the large profile type.
        return v % 20 == 0 && run.size >= 6.8f
    }

    /**
     * "6400 X 150" beside a runway in the airport sketch: the length, an "X" (often drawn, not
     * text) and the width follow on the same slanted line. A number with a runway width or an "X"
     * just after it along its own line is a runway size, not an altitude.
     */
    private fun isRunwaySize(run: TextRun, runs: List<TextRun>): Boolean {
        val last = run.glyphs.last()
        val endX = last.x + last.dirX * last.advance
        val endY = last.y + last.dirY * last.advance
        return runs.any { o ->
            if (o === run) return@any false
            val t = o.text.trim()
            if (!Regex("""^(?:[xX×]\s*)?\d{2,3}$|^[xX×]$""").matches(t)) return@any false
            if (abs(o.dirX - run.dirX) > 0.05f || abs(o.dirY - run.dirY) > 0.05f) return@any false
            val dx = o.first.x - endX; val dy = o.first.y - endY
            val along = dx * run.dirX + dy * run.dirY
            val across = -dx * run.dirY + dy * run.dirX
            along in 0f..4f * run.size && abs(across) < 0.5f * run.size
        }
    }

    /**
     * The top of the briefing strip. Numbers above it (runway length, TDZE, elevation, chart number)
     * are not altitudes; notes up there (missed approach) still are, and are read as notes.
     */
    private fun headerCutoff(page: ChartPage, runs: List<TextRun>): Float {
        val missed = runs.filter { it.isHorizontal && Regex("(?i)MISSED\\s+APPROACH|MISSED\\s+APCH:").containsMatchIn(it.text) }
            .maxByOrNull { it.first.y }
        val top = missed?.let { it.first.y + it.size } ?: (page.height * 0.88f)
        return maxOf(top, page.height * 0.80f)
    }

    private val passingRegex = Regex("""(?i)\bpassing\s+(\d{1,2},\d{3}|\d{3,5})\s*ft\b""")
    private val climbToFeet = Regex("""(?i)\bclimb(?:ing)?\b[^.]{0,40}\bto\s*$""")

    private val airspaceName = Regex("""^\s*[A-Z]{2}[ -]?[RDPTA][ -]?\d{1,4}[A-Z]?\s*$""")
    private val lowerLimit = Regex("""(?i)^\s*(?:GND|SFC|MSL|FL\s*\d{2,3})\s*$""")

    /** "EK R47 / 3500 / GND": the upper limit of an airspace, stacked between its name and lower limit. */
    private fun airspaceLimit(run: TextRun, runs: List<TextRun>): Boolean {
        if (!run.isHorizontal) return false
        val cx = run.first.x + run.box().length / 2
        return runs.any { o ->
            if (o === run || !o.isHorizontal) return@any false
            val dx = abs(o.first.x + o.box().length / 2 - cx)
            val dy = o.first.y - run.first.y
            dx < 2.5f * run.size && (
                (dy in (-2.2f * run.size)..(-0.6f * run.size) && lowerLimit.matches(o.text)) ||
                    (dy in (0.6f * run.size)..(2.2f * run.size) && airspaceName.matches(o.text)))
        }
    }

    /**
     * An obstacle or spot height: the obstacle symbol stands just left of the number. Text
     * recognition reads the symbol as a lone letter ("Ä 1700", "A 889", "K 388"); in a text layer it
     * is a single symbol glyph.
     */
    private fun obstacleMarked(run: TextRun, runs: List<TextRun>): Boolean {
        if (!run.isHorizontal) return false
        return runs.any { o ->
            if (o === run || !o.isHorizontal || o.text.trim().length != 1 || o.text.trim() !in OBSTACLE_MARKS) return@any false
            val end = o.glyphs.last().x + o.glyphs.last().advance
            abs(o.first.y - run.first.y) < 0.4f * run.size && run.first.x - end in (-0.3f * run.size)..(1.0f * run.size)
        }
    }

    /**
     * The height above touchdown in a CENOR minimums box: "710 - 1.2 420 (500-1.2/1.5)". It follows
     * the visibility on the same line; it's a height, not an altitude, and isn't corrected.
     */
    private fun followsVisibility(run: TextRun, runs: List<TextRun>): Boolean {
        if (!run.isHorizontal) return false
        return runs.any { o ->
            if (o === run || !o.isHorizontal || !visibilityEnd.containsMatchIn(o.text)) return@any false
            val end = o.glyphs.last().x + o.glyphs.last().advance
            abs(o.first.y - run.first.y) < 0.4f * run.size && run.first.x - end in (-0.3f * run.size)..(1.2f * run.size)
        }
    }

    /** A "- 5.0 …" visibility starting just after [run] on its baseline. */
    private fun minimumTailAfter(run: TextRun, runs: List<TextRun>): Boolean {
        if (!run.isHorizontal) return false
        val last = run.glyphs.last()
        val end = last.x + last.advance
        return runs.any { o ->
            // Level with the number, or set a little higher, as in a two-line "-1000 302 / (400-1.0/1.4)".
            o !== run && o.isHorizontal && (o.first.y - run.first.y) in (-0.4f * run.size)..(0.75f * run.size) &&
                o.first.x - end in (-0.5f * run.size)..(2.5f * run.size) && minimumTailRegex.containsMatchIn(o.text)
        }
    }

    /** Numbers in a row labelled "ALT" or "Altitude" at its left, as in a DME/altitude table. */
    private fun altitudeRow(run: TextRun, runs: List<TextRun>): Boolean {
        if (!run.isHorizontal || !numbersRegex.containsMatchIn(run.text)) return false
        // Text recognition may join the first value to its label ("ALTITUDE 660").
        if (Regex("""(?i)^\s*ALT(?:ITUDE)?[\s|:]+[\s\d,]+$""").matches(run.text)) return true
        // ...or read a box edge after a value as a letter ("980o").
        if (!Regex("""^[\s\d,]+[oOlI|]?\s*$""").matches(run.text)) return false
        return runs.any { l ->
            l !== run && l.isHorizontal && altitudeRowLabel.containsMatchIn(l.text) && l.first.x < run.first.x &&
                run.first.x - l.first.x < 40f * run.size && abs(l.first.y - run.first.y) < 0.6f * run.size
        }
    }

    private fun onSameRow(label: TextRun, run: TextRun): Boolean =
        label.isHorizontal && run.isHorizontal && abs(label.first.y - run.first.y) < 0.6f * run.size

    /** The minimums line label to the left of a minimum, like "S-ILS 3" or "CIRCLING". */
    private fun minimumsLineFor(run: TextRun, runs: List<TextRun>): String? =
        runs.filter {
            it.isHorizontal && it !== run && it.first.x < run.first.x && abs(it.first.y - run.first.y) < 1.5f * run.size &&
                minimumsLabelRegex.containsMatchIn(it.text)
        }.minByOrNull { abs(it.first.y - run.first.y) * 10 + (run.first.x - it.first.x) }?.text?.trim()

    /** Text of the line just above in the same paragraph, if run [i] continues one. */
    private fun previousLineText(runs: List<TextRun>, i: Int): String? {
        val run = runs[i]
        if (!run.isHorizontal) return null
        val prev = runs.subList(maxOf(0, i - 4), i).lastOrNull {
            it.isHorizontal && it.first.y - run.first.y in 0.5f * run.size..2.0f * run.size && abs(it.first.x - run.first.x) < 3 * run.size
        } ?: return null
        return prev.text.trim()
    }

    private fun remoteAltimeter(runs: List<TextRun>): RemoteAltimeterNote? {
        val use = paragraphs(runs).firstNotNullOfOrNull { para ->
            Regex("""(?i)\buse\s+([A-Z0-9]{3,4})\s+altimeter setting(?!\s+not)(.*?)(?:\.\s|\.$|$)""").findAll(para)
                .firstOrNull { Regex("(?i)increase").containsMatchIn(it.groupValues[2]) }
        } ?: paragraphs(runs).firstNotNullOfOrNull { Regex("""(?i)\buse\s+([A-Z0-9]{3,4})\s+altimeter setting(?!\s+not)""").find(it) }
            ?: return null
        val sentence = use.value.trim().removeSuffix(".").trim()
        val adjustments = mutableListOf<RemoteAltimeterNote.Adjustment>()
        val da = Regex("""(?i)increase\s+(all\s+)?((?:LPV|LNAV/\s?VNAV|S-ILS|ILS|GLS|RNP)\s+)?DAs?\s+(to\s+)?(\d+)\s*(?:feet|ft)""")
        for (m in da.findAll(sentence)) {
            val v = m.groupValues[4].toInt()
            val line = RemoteAltimeterNote.lineKey(m.groupValues[2].ifBlank { null })
            adjustments += RemoteAltimeterNote.Adjustment(true, line, v.takeIf { m.groupValues[3].isNotBlank() }, v.takeIf { m.groupValues[3].isBlank() })
        }
        val mda = Regex("""(?i)(?:increase|and)\s+(all\s+)?((?:LNAV|S-LOC|LOC|CIRCLING|Circling)\s+)?MDAs?\s+(to\s+)?(\d+)\s*(?:feet|ft)""")
        for (m in mda.findAll(sentence)) {
            val v = m.groupValues[4].toInt()
            val line = RemoteAltimeterNote.lineKey(m.groupValues[2].ifBlank { null })
            adjustments += RemoteAltimeterNote.Adjustment(false, line, v.takeIf { m.groupValues[3].isNotBlank() }, v.takeIf { m.groupValues[3].isBlank() })
        }
        return RemoteAltimeterNote(use.groupValues[1].uppercase(), sentence, adjustments)
    }

    /** Joins wrapped lines of horizontal text into paragraphs, column by column. */
    private fun paragraphs(runs: List<TextRun>): List<String> {
        val lines = runs.filter { it.isHorizontal }.sortedByDescending { it.first.y }
        val used = BooleanArray(lines.size)
        val out = mutableListOf<String>()
        for (i in lines.indices) {
            if (used[i]) continue
            used[i] = true
            val para = StringBuilder(lines[i].text.trim())
            var last = lines[i]
            val startX = last.first.x
            while (true) {
                val next = lines.indices.filter { !used[it] }.map { it to lines[it] }.filter { (_, r) ->
                    val dy = last.first.y - r.first.y
                    r.text.trim().length > 2 && dy in 0.4f * last.size..1.9f * last.size && kotlin.math.abs(r.first.x - startX) < 4f * last.size
                }.minByOrNull { (_, r) -> (last.first.y - r.first.y) + kotlin.math.abs(r.first.x - startX) * 0.2f } ?: break
                used[next.first] = true
                para.append(' ').append(next.second.text.trim())
                last = next.second
            }
            out += para.toString().replace(Regex("\\s+"), " ")
        }
        return out
    }
}
