package dev.frostline.core

import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.chart.ChartReading
import dev.frostline.core.cifp.Airport
import dev.frostline.core.cifp.Approach
import dev.frostline.core.cifp.CifpParser
import dev.frostline.core.cifp.ProcedureMatcher
import dev.frostline.core.engine.Method
import dev.frostline.core.pdf.DesktopPdf
import dev.frostline.core.plan.AltimeterSource
import dev.frostline.core.plan.Plan
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.Planner
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.MountainousAreas
import java.io.File

/** The sample charts in test resources (FAA d-TPP cycle 2612) and the airports they belong to. */
object ChartSamples {
    data class Sample(val file: String, val icao: String, val title: String)

    val all = listOf(
        Sample("05216IL3.PDF", "KATW", "ILS OR LOC RWY 03"),
        Sample("05216R3.PDF", "KATW", "RNAV (GPS) RWY 03"),
        Sample("05216IL30.PDF", "KATW", "ILS OR LOC RWY 30"),
        Sample("05187IL35L.PDF", "KGFK", "ILS OR LOC RWY 35L"),
        Sample("05187V17R.PDF", "KGFK", "VOR RWY 17R"),
        Sample("00048HIZLZ10L.PDF", "KBIL", "HI-ILS Z OR LOC Z RWY 10L"),
        Sample("00048IYLY10L.PDF", "KBIL", "ILS Y OR LOC Y RWY 10L"),
        Sample("00048VD28R.PDF", "KBIL", "VOR/DME RWY 28R"),
        Sample("00914TY3.PDF", "KNID", "TACAN Y RWY 03"),
        Sample("05889LDE.PDF", "KASE", "LOC/DME-E"),
        Sample("05889RF.PDF", "KASE", "RNAV (GPS)-F"),
        Sample("05619RB.PDF", "PAPG", "RNAV (GPS)-B"),
    )

    val airports: Map<String, Airport> by lazy {
        val lines = javaClass.getResource("/cifp/sample.txt")!!.readText().lines().filter { CifpParser.isAirportLine(it) }
        lines.groupBy { CifpParser.airportIdent(it) }.mapNotNull { (_, l) -> CifpParser.parseAirport(l) }.associateBy { it.icao }
    }

    fun file(s: Sample) = File(javaClass.getResource("/charts/${s.file}")!!.toURI())

    data class Result(val sample: Sample, val airport: Airport, val approaches: List<Approach>, val reading: ChartReading, val plan: Plan, val page: dev.frostline.core.chart.ChartPage, val raster: dev.frostline.core.chart.ChartRaster)

    fun run(s: Sample, tempC: Int, method: Method = Method.FIH_TABLE, sourceElevation: Int? = null): Result {
        val airport = airports.getValue(s.icao)
        val approaches = ProcedureMatcher.match(s.title, airport.approaches)
        val page = DesktopPdf.read(file(s))
        val source = AltimeterSource(airport.icao, sourceElevation ?: airport.elevationFt, false)
        val context = ChartContext(
            sourceElevationFt = source.elevationFt,
            elevations = (airport.runways.map { it.thresholdElevationFt } + airport.elevationFt).toSet(),
            codedAltitudes = approaches.flatMap { it.altitudes() }.map { it.feet }.toSet() +
                airport.msas.flatMap { m -> m.sectors.map { it.altitudeFt } },
        )
        val raster = DesktopPdf.raster(file(s))
        val reading = ChartReader.read(page, context, raster)
        val area = MountainousAreas.areaAt(airport.lat, airport.lon)
        val plan = Planner.plan(
            reading, approaches, airport.msas,
            Fact(area != null, area ?: "outside the 14 CFR 95 mountainous areas"),
            PlanInput(tempC, method, source),
        )
        return Result(s, airport, approaches, reading, plan, page, raster)
    }
}
