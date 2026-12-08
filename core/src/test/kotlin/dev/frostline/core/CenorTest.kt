package dev.frostline.core

import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.CenorPlates
import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.chart.MacGlyphOrder
import dev.frostline.core.engine.CalcInput
import dev.frostline.core.engine.Calculator
import dev.frostline.core.engine.CenorTable
import dev.frostline.core.engine.Method
import dev.frostline.core.pdf.DesktopPdf
import dev.frostline.core.plan.AltimeterSource
import dev.frostline.core.plan.Annotator
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.Planner
import dev.frostline.core.plan.Role
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.Rules
import dev.frostline.core.rules.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CenorTest {

    private val temps = listOf(0, -10, -20, -30, -40, -50)

    // CENOR FLIP Vol 1, Altitude Correction Chart (aerodrome at sea level, rounded up to 10 ft).
    private val heights1 = listOf(200, 300, 400, 500, 600, 700, 800, 900, 1000, 1500, 2000, 2500)
    private val table1 = listOf(
        listOf(20, 20, 30, 30, 40, 40, 50, 50, 60, 90, 120, 140),
        listOf(20, 30, 40, 50, 60, 70, 80, 90, 100, 150, 200, 240),
        listOf(30, 50, 60, 70, 90, 100, 120, 130, 140, 210, 280, 350),
        listOf(40, 60, 80, 100, 120, 130, 150, 170, 190, 280, 380, 470),
        listOf(50, 80, 100, 120, 150, 170, 190, 220, 240, 360, 480, 600),
        listOf(60, 90, 120, 150, 180, 210, 240, 270, 300, 450, 590, 740),
    )
    private val heights2 = listOf(3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500, 7000, 7500, 8000)
    private val table2 = listOf(
        listOf(170, 200, 230, 260, 280, 310, 340, 370, 400, 430, 460),
        listOf(290, 340, 390, 440, 490, 540, 590, 640, 690, 740, 790),
        listOf(420, 500, 570, 640, 710, 780, 850, 930, 1000, 1070, 1150),
        listOf(570, 660, 760, 850, 950, 1050, 1140, 1240, 1340, 1440, 1540),
        listOf(720, 840, 970, 1090, 1210, 1330, 1460, 1580, 1710, 1830, 1960),
        listOf(890, 1040, 1190, 1340, 1500, 1650, 1800, 1960, 2110, 2270, 2420),
    )

    @Test fun `formula reproduces every cell of the CENOR correction table`() {
        val misses = mutableListOf<String>()
        for ((heights, table) in listOf(heights1 to table1, heights2 to table2)) {
            temps.forEachIndexed { r, t ->
                heights.forEachIndexed { c, h ->
                    // The chart rounds up, but not 130.0006 or 850.008: allow a hundredth of a foot.
                    val got = Calculator.roundUpTo(CenorTable.exact(t.toDouble(), 0.0, h.toDouble()) - 0.01, 10)
                    if (got != table[r][c]) misses += "${t}°C ${h} ft: table ${table[r][c]}, formula $got"
                }
            }
        }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun `table lookup returns the chart's own cells`() {
        CenorTable.temps.forEachIndexed { r, t ->
            CenorTable.heights.forEachIndexed { c, h ->
                assertEquals("$t $h", CenorTable.cell(r, c).toDouble(), CenorTable.lookup(t, 0, h).correction, 1e-9)
            }
        }
        // Between rows and columns: linear both ways.
        // −30°C row: 850 → 950, so 900 at 4750 ft; −40°C row: 1090 → 1210, so 1150; halfway: 1025.
        assertEquals(1025.0, CenorTable.lookup(-35, 0, 4750).correction, 1e-9)
        assertTrue(CenorTable.lookup(-51, 0, 1000).offChart)
        assertTrue(CenorTable.lookup(-20, 0, 8100).offChart)
    }

    @Test fun `CENOR worked example - HI-TACAN RWY 10 Bardufoss, 252 ft, -30C`() {
        // Published, correction (rounded up to 20 ft), altitude to fly (rounded up to 100 ft).
        // 15 DME 4900 (HAA 4648): the example prints 900; interpolating gives 879.6, so 880. The
        // altitude to fly is 5800 either way.
        val rows = listOf(
            Triple(6000, 1100, 7100), Triple(4900, 880, 5800), Triple(4000, 720, 4800),
            Triple(3100, 540, 3700), Triple(1900, 320, 2300),
        )
        for ((published, correction, flown) in rows) {
            val c = Calculator.calculate(CalcInput(-30, 252, published, Method.CENOR))
            assertEquals("$published", correction, c.correctionFt)
            assertEquals("$published", flown, c.correctedFt)
        }
        // MDA 1420 (HAA 1168): 190 + 168/500 × 90 = 220.2, up to 240; a minimum isn't rounded to 100.
        val mda = Calculator.calculate(CalcInput(-30, 252, 1420, Method.CENOR, isMinimum = true))
        assertEquals(240, mda.correctionFt)
        assertEquals(1660, mda.correctedFt)
    }

    @Test fun `CENOR needs no correction warmer than 0C`() {
        assertEquals(0, Calculator.calculate(CalcInput(1, 252, 4000, Method.CENOR)).correctionFt)
        assertTrue(Calculator.calculate(CalcInput(0, 252, 4000, Method.CENOR)).correctionFt > 0)
    }

    @Test fun `glyph order table covers the standard Macintosh order`() {
        assertEquals(' ', MacGlyphOrder.char(3))
        assertEquals('1', MacGlyphOrder.char(0x14))
        assertEquals('A', MacGlyphOrder.char(0x24))
        assertEquals('°', MacGlyphOrder.char(131))
        assertEquals('Ø', MacGlyphOrder.char(145))
        assertEquals('ø', MacGlyphOrder.char(161))
        assertEquals('ı', MacGlyphOrder.char(215))
        assertEquals('½', MacGlyphOrder.char(244))
        assertEquals('đ', MacGlyphOrder.char(257))
        assertNull(MacGlyphOrder.char(258))
    }

    /**
     * CENOR charts are copyrighted, so they are not in the repository: put single pages from CENOR
     * FLIP Vol 1 (edition 2612) in src/test/resources/cenor to run these tests.
     */
    private fun cenorChart(name: String): File {
        val url = javaClass.getResource("/cenor/$name")
        assumeTrue("CENOR chart $name not present", url != null)
        return File(url!!.toURI())
    }

    private fun endu() = cenorChart("CENOR_ENDU_TACAN10.pdf")

    @Test fun `Bardufoss TACAN RWY 10 - plate, reading and plan`() {
        val page = DesktopPdf.read(endu())
        val plate = CenorPlates.describe(page)!!
        assertEquals("TACAN RWY 10", plate.title)
        assertEquals("BARDUFOSS", plate.airport)
        assertEquals("ENDU", plate.icao)
        assertEquals(254, plate.elevationFt)
        assertTrue(253 in plate.elevations)

        val raster = DesktopPdf.raster(endu())
        val reading = ChartReader.read(page, ChartContext(254, cenor = true, elevations = plate.elevations + 254), raster)
        val feet = reading.altitudes.map { it.feet }
        for (v in listOf(7000, 6000, 4900, 4000, 3100, 1900, 6700, 8900, 2730, 2350, 1970, 1590)) assertTrue("$v", v in feet)
        // Obstacles and spot heights (small type) are not altitudes.
        for (v in listOf(4100, 3950, 3540, 4250, 4846, 5516)) assertFalse("$v", v in feet)
        val minimums = reading.altitudes.filter { it.kind == AltitudeKind.MINIMUM_DESCENT_ALTITUDE }.map { it.feet }.toSet()
        assertEquals(setOf(1820, 1470, 2540, 2850, 2950), minimums)

        val plan = Planner.plan(reading, emptyList(), emptyList(), Fact(null, "n/a"),
            PlanInput(-30, Method.FIH_TABLE, AltimeterSource("ENDU", 254, false), rules = Rules.CENOR))
        assertEquals(Scope.ALL, plan.decision.scope)
        assertTrue(plan.warnings.isEmpty())
        val by = plan.altitudes.groupBy { it.found.feet }
        // The worked example's numbers, from this edition's 254 ft elevation.
        assertEquals(7100, by.getValue(6000).first().correctedFt)
        assertEquals(4800, by.getValue(4000).first().correctedFt)
        // MDA 1820 (S-TAC 10, 2.5%): 1566 ft up, 291 → 300; not rounded to 100.
        val mda = by.getValue(1820).single()
        assertEquals(Role.MINIMUM, mda.role)
        assertEquals(2120, mda.correctedFt)
        assertTrue(plan.altitudes.filter { it.corrected && it.role != Role.MINIMUM }.all { it.adviseAtc && it.correctedFt!! % 100 == 0 })
        // The MSA circle, the transition altitude and the safe altitude.
        assertEquals(setOf(6700), reading.msaFt)
        assertEquals(7000, reading.transitionAltitudeFt)
        assertEquals(Role.MSA, by.getValue(6700).first().role)
        assertEquals(10600, by.getValue(8900).single().correctedFt) // 8646 ft up: off the chart, Doc 8168 formula
        assertTrue(by.getValue(7000).all { it.corrected })

        val labels = Annotator.layout(plan, reading.runs, page, raster)
        val out = File(System.getProperty("java.io.tmpdir"), "frostline-endu.pdf")
        DesktopPdf.annotate(endu(), labels, out)
        DesktopPdf.renderPng(out, File(out.path.removeSuffix(".pdf") + ".png"), 200f)
    }

    @Test fun `Aalborg ILS or LOC RWY 08L - airspace limits, low table values, raised minimums`() {
        val f = cenorChart("CENOR_EKYT_ILS08L.pdf")
        val page = DesktopPdf.read(f)
        val plate = CenorPlates.describe(page)!!
        assertEquals("EKYT", plate.icao)
        assertEquals(8, plate.elevationFt)
        val reading = ChartReader.read(page, ChartContext(8, cenor = true, elevations = plate.elevations + 8), DesktopPdf.raster(f))
        val feet = reading.altitudes.map { it.feet }
        // EK R47 3500/GND, EK R70 30000/GND, EK R48 12000/GND are airspace, not procedure altitudes.
        for (v in listOf(3500, 30000, 12000)) assertFalse("$v", v in feet)
        // The ALT row reaches 330 ft; the underlined 750 step-down isn't a multiple of 100.
        val table = reading.altitudes.filter { it.inTable }.map { it.feet }.toSet()
        assertEquals(setOf(1930, 1610, 1290, 970, 650, 330), table)
        assertTrue(750 in feet)
        // Category E minimums print the visibility raised above the number's baseline.
        val minimums = reading.altitudes.filter { it.kind == AltitudeKind.DECISION_ALTITUDE || it.kind == AltitudeKind.MINIMUM_DESCENT_ALTITUDE }.map { it.feet }.toSet()
        assertTrue(minimums.containsAll(listOf(206, 300, 281, 310, 510, 690, 750, 840)))
        // "Climb on track 079° to / 2000 ft to AAL VORTAC", across two lines.
        assertTrue(reading.altitudes.any { it.kind == AltitudeKind.NOTE && it.feet == 2000 })
        assertEquals(3000, reading.transitionAltitudeFt)
        assertEquals(setOf(1800, 2300), reading.msaFt)
    }
}
