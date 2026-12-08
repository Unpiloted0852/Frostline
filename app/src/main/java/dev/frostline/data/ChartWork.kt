package dev.frostline.data

import android.graphics.Bitmap
import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.chart.ChartReading
import dev.frostline.core.chart.TextRuns
import dev.frostline.core.cifp.Airport
import dev.frostline.core.cifp.Approach
import dev.frostline.core.cifp.Cycle
import dev.frostline.core.cifp.ProcedureMatcher
import dev.frostline.core.plan.Annotator
import dev.frostline.core.plan.Label
import dev.frostline.core.plan.Plan
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.Planner
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.MountainousAreas
import dev.frostline.core.rules.Rules
import dev.frostline.core.chart.CenorPlates
import dev.frostline.pdf.AndroidPdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** One approach chart opened for correction: everything that doesn't change with the inputs. */
class OpenChart(
    /** The FAA cycle; null for a CENOR chart. */
    val cycle: Cycle?,
    val entry: AirportEntry,
    val chart: ChartEntry,
    val pdf: File,
    /** CIFP data for the airport, if the CIFP has it. */
    val airport: Airport?,
    /** The CIFP approaches this chart shows (empty when it isn't coded). */
    val approaches: List<Approach>,
    val page: ChartPage,
    val raster: ChartRaster,
    /** The original chart rendered for the screen. */
    val original: Bitmap,
    /** True when the lettering had no text layer and was read by OCR. */
    val ocr: Boolean,
    val fieldElevationFt: Int?,
    val fieldElevationSource: String,
    val mountainous: Fact,
    private val workDir: File,
    /** The rule book: AFMAN for FAA charts, CENOR for CENOR charts. */
    val rules: Rules = Rules.AFMAN,
    /** Threshold and touchdown zone elevations printed on the chart (CENOR has no coded data). */
    val printedElevations: Set<Int> = emptySet(),
) {
    val runways get() = airport?.runways.orEmpty()

    fun outFile(input: PlanInput) = File(workDir, "${if (rules == Rules.CENOR) "cenor_" else ""}${chart.pdf.removeSuffix(".PDF").removeSuffix(".pdf")}_${input.tempC}_${input.method.name}_${input.source.elevationFt}${if (input.applyRemoteNote) "R" else ""}.pdf")
}

/** The chart worked for one set of inputs. */
class ChartResult(
    val input: PlanInput,
    val reading: ChartReading,
    val plan: Plan,
    val labels: List<Label>,
    val annotatedPdf: File,
    val annotated: Bitmap,
)

object ChartWork {

    /** Pixels per point for the chart on screen: the reader's raster doubles as the original view. */
    private const val DISPLAY_SCALE = AndroidPdf.RASTER_SCALE

    suspend fun open(data: FaaData, cycle: Cycle, entry: AirportEntry, chart: ChartEntry, cacheDir: File): OpenChart = withContext(Dispatchers.Default) {
        val pdf = data.chart(cycle, chart)
        val airport = entry.icao.takeIf { it.isNotBlank() }?.let { data.cifpAirport(cycle, it) }
            ?: data.cifpAirport(cycle, entry.faaId)
        val approaches = airport?.let { ProcedureMatcher.match(chart.name, it.approaches) }.orEmpty()

        var page = AndroidPdf.read(pdf)
        val rasterBitmap = AndroidPdf.render(pdf, AndroidPdf.RASTER_SCALE)
        val raster = AndroidPdf.raster(rasterBitmap, page.height)
        // Outlined charts still carry the FAA's cycle date stamp as text (about 60 glyphs); a real text
        // layer has thousands.
        val ocr = page.glyphs.count { it.text.isNotBlank() } < 300
        if (ocr) page = AndroidPdf.ocr(rasterBitmap, page)
        val original = rasterBitmap

        val printed = printedElevation(page)
        val (elev, elevSource) = when {
            airport != null -> airport.elevationFt to "CIFP airport elevation"
            printed != null -> printed to "\"ELEV $printed\" on the chart"
            else -> null to "not found"
        }
        val mountainous = if (airport != null) {
            val area = MountainousAreas.areaAt(airport.lat, airport.lon)
            if (area != null) Fact(true, area) else Fact(false, "outside the 14 CFR 95 mountainous areas")
        } else Fact(null, "airport position not in the CIFP")

        val work = File(cacheDir, "charts").apply { mkdirs() }
        OpenChart(cycle, entry, chart, pdf, airport, approaches, page, raster, original, ocr, elev, elevSource, mountainous, work)
    }

    /** A CENOR approach chart: no coded data; elevations and title come from the plate itself. */
    suspend fun openCenor(data: CenorData, edition: String, entry: AirportEntry, chart: ChartEntry, cacheDir: File): OpenChart = withContext(Dispatchers.Default) {
        val pdf = data.plateFile(edition, chart)
        var page = AndroidPdf.read(pdf)
        val rasterBitmap = AndroidPdf.render(pdf, AndroidPdf.RASTER_SCALE)
        val raster = AndroidPdf.raster(rasterBitmap, page.height)
        val ocr = page.glyphs.count { it.text.isNotBlank() } < 300
        if (ocr) page = AndroidPdf.ocr(rasterBitmap, page)
        val plate = CenorPlates.describe(page)
        val (indexElev, indexOthers) = data.plateInfo(edition, chart)
        val elev = plate?.elevationFt ?: indexElev
        val work = File(cacheDir, "charts").apply { mkdirs() }
        OpenChart(
            null, entry, chart, pdf, null, emptyList(), page, raster, rasterBitmap, ocr,
            elev, if (elev != null) "\"AD ELEV $elev\" on the chart" else "not found",
            Fact(null, "not used by CENOR"), work, Rules.CENOR, (plate?.elevations ?: indexOthers),
        )
    }

    suspend fun evaluate(open: OpenChart, input: PlanInput): ChartResult = withContext(Dispatchers.Default) {
        val a = open.airport
        val context = ChartContext(
            sourceElevationFt = input.source.elevationFt,
            cenor = open.rules == Rules.CENOR,
            elevations = buildSet {
                addAll(open.printedElevations)
                a?.runways?.forEach { add(it.thresholdElevationFt) }
                open.fieldElevationFt?.let { add(it) }
                add(input.source.elevationFt)
            },
            codedAltitudes = open.approaches.flatMap { it.altitudes() }.map { it.feet }.toSet() +
                a?.msas.orEmpty().flatMap { m -> m.sectors.map { it.altitudeFt } },
        )
        val reading = ChartReader.read(open.page, context, open.raster).let { r ->
            // Read by OCR, a number's box is only approximately where the ink is, so a box edge can
            // pass for the bar over a maximum altitude. Treat every altitude as a minimum: correcting
            // a maximum costs a call to ATC; missing a minimum costs terrain clearance.
            if (!open.ocr) r else r.copy(altitudes = r.altitudes.map {
                if (it.rule == ChartRaster.Rule.OVER) it.copy(rule = ChartRaster.Rule.NONE) else it
            })
        }
        val plan = Planner.plan(reading, open.approaches, a?.msas.orEmpty(), open.mountainous, input).let { p ->
            val extra = buildList {
                val minimums = reading.altitudes.count { it.kind == AltitudeKind.DECISION_ALTITUDE || it.kind == AltitudeKind.MINIMUM_DESCENT_ALTITUDE }
                when {
                    reading.altitudes.isEmpty() -> add(
                        "Frostline could not read any altitudes on this chart. Nothing has been corrected: " +
                            "work it by hand or with the calculator.")
                    minimums == 0 -> add(
                        "Frostline could not find the DA/MDA in this chart's minimums. Correct them by hand or with the calculator.")
                }
                if (open.rules == Rules.CENOR) add(
                    "CENOR charts have no coded data to check against: every altitude was read from the chart itself. Check the list against the chart.")
                if (open.ocr) add("This chart's lettering is drawn as outlines, so Frostline read it with text recognition and treats every altitude as a minimum (no \"at or below\" ceilings). Check every value against the chart.")
            }
            p.copy(warnings = extra + p.warnings)
        }
        if (dev.frostline.BuildConfig.DEBUG) {
            reading.altitudes.forEach { android.util.Log.d("FrostlineRead", "${it.feet} ${it.kind} ${it.rule} '${it.context}'") }
        }
        val labels = Annotator.layout(plan, reading.runs, open.page, open.raster, recognised = open.ocr)
        val out = open.outFile(input)
        AndroidPdf.annotate(open.pdf, labels, out)
        val bmp = AndroidPdf.render(out, DISPLAY_SCALE)
        ChartResult(input, reading, plan, labels, out, bmp)
    }

    /** "ELEV 2287" from the airport sketch, for charts of airports the CIFP doesn't have. */
    private fun printedElevation(page: ChartPage): Int? {
        val re = Regex("""\bELEV\s+(\d{1,5})\b""")
        return TextRuns.build(page).firstNotNullOfOrNull { re.find(it.text)?.groupValues?.get(1)?.toIntOrNull() }
    }

    /** Elevation of a remote altimeter source named in a chart note ("GRB"), from the CIFP. */
    suspend fun sourceElevation(data: FaaData, cycle: Cycle, ident: String): Pair<String, Int>? {
        val tpp = data.airports(cycle).firstOrNull { it.faaId == ident || it.icao == ident }
        val candidates = listOfNotNull(tpp?.icao?.takeIf { it.isNotBlank() }, ident, "K$ident", "P$ident")
        for (c in candidates.distinct()) data.cifpAirport(cycle, c)?.let { return it.icao to it.elevationFt }
        return null
    }
}
