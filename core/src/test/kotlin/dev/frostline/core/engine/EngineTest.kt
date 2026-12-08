package dev.frostline.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FihTableTest {

    @Test fun `chart grows with height and with cold`() {
        for (t in FihTable.temperatures) {
            val row = FihTable.heights.map { FihTable.value(t, it) }
            assertEquals("row $t", row.sorted(), row)
        }
        for (h in FihTable.heights) {
            val column = FihTable.temperatures.map { FihTable.value(it, h) }
            assertEquals("column $h", column.sorted(), column)
        }
    }

    @Test fun `colder row between rows`() {
        assertEquals(-20, FihTable.rowFor(-20))
        assertEquals(-25, FihTable.rowFor(-21))
        assertEquals(-25, FihTable.rowFor(-24))
        assertEquals(-5, FihTable.rowFor(-1))
    }

    // AFMAN 11-202V3 para 4.52.1 and Figure 4.11: KNID TACAN RWY 32, -20°C, altimeter source 2241 ft.
    // These are the figure values a single consistent reading reproduces (see README for the four that no rule does).
    @Test fun `AFMAN KNID worked example`() {
        val source = 2241
        fun corrected(published: Int) = published + FihTable.lookup(-20, published - source).correction
        assertEquals("RANDS IAF (para 4.52.1 text: 570 + 50)", 7120, corrected(6500))
        assertEquals(listOf(4000, 259), FihTable.lookup(-20, 4259).parts.map { it.portion })
        assertEquals("RINGE 3700", 3910, corrected(3700))
        assertEquals("DA 2720 (Cat C)", 2790, corrected(2720))
        assertEquals("MSA 10,200", 11330, corrected(10200))
        assertEquals("MSA 8000", 8830, corrected(8000))
        assertEquals("Emergency safe altitude 16,500", 18540, corrected(16500))
    }

    // FIH D-16 example: TACAN RWY 35 Grand Forks AFB, -25°C.
    @Test fun `FIH Grand Forks example`() {
        assertEquals(70, FihTable.lookup(-25, 389).correction)
        assertEquals(100, FihTable.lookup(-25, 569).correction)
    }

    @Test fun `edges of the chart`() {
        assertEquals(30, FihTable.lookup(-20, 1).correction) // anything up to 200 ft uses the 200 ft column
        assertEquals(710, FihTable.lookup(-20, 5000).correction)
        assertEquals(710 + 30, FihTable.lookup(-20, 5001).correction)
        assertEquals(420, FihTable.lookup(-20, 3000).correction)
        assertEquals(420 + 30, FihTable.lookup(-20, 3001).correction)
        assertEquals(0, FihTable.lookup(-20, 0).correction)
    }
}

class IcaoFormulaTest {

    private fun exact(t: Double, elev: Double, h: Double) = IcaoFormula.correction(t, elev, h).exactFeet

    @Test fun `matches the FIH chart at a sea level source`() {
        // The FIH/ICAO chart is this relationship at sea level.
        assertEquals(1500.0, exact(-50.0, 0.0, 5000.0), 1.0)
        assertEquals(420.0, exact(-20.0, 0.0, 3000.0), 1.0)
        for (t in FihTable.temperatures) for (h in FihTable.heights) {
            val chart = FihTable.value(t, h)
            val formula = exact(t.toDouble(), 0.0, h.toDouble())
            // The chart is the formula rounded to its 10 ft steps: never more than 3 ft under it or
            // 10 ft over it. A mistyped cell would stand out here.
            assertTrue("$t°C $h ft: chart $chart, formula $formula", chart - formula in -3.0..10.5)
        }
    }

    // EUROCONTROL Guidelines for Cold Temperature Corrections by ATS, Annex A table 2 ("Accurate"),
    // aerodrome elevation 1000 ft. That table uses a slightly simplified form of the same equation,
    // so the exact solution may be up to 5 ft above it and never below.
    @Test fun `matches EUROCONTROL accurate table`() {
        fun check(t: Double, h: Double, published: Double) {
            val ours = exact(t, 1000.0, h)
            assertTrue("$t°C $h ft: ours $ours, EUROCONTROL $published", ours - published in -0.5..5.0)
        }
        check(0.0, 500.0, 24.0)
        check(0.0, 3000.0, 144.0)
        check(0.0, 7000.0, 341.0)
        check(-12.0, 7000.0, 687.0)
        check(-6.0, 4000.0, 288.0)
    }

    @Test fun `no correction when not colder than ISA`() {
        assertEquals(0.0, exact(15.0, 0.0, 3000.0), 0.0)
        // ISA at 8000 ft is about -0.8°C, so 0°C there is warmer than ISA.
        assertEquals(0.0, exact(0.0, 8000.0, 3000.0), 0.0)
    }

    @Test fun `smaller than the chart at a high source`() {
        val chart = FihTable.lookup(-20, 4259).correction
        val formula = exact(-20.0, 2241.0, 4259.0)
        assertTrue(formula < chart)
        assertEquals(524.0, formula, 1.0)
    }
}

class CalculatorTest {

    @Test fun `table shows its work`() {
        val c = Calculator.calculate(CalcInput(-20, 2241, 6500, Method.FIH_TABLE))
        assertEquals(4259, c.heightAboveSourceFt)
        assertEquals(620, c.correctionFt)
        assertEquals(7120, c.correctedFt)
        assertTrue(c.steps.joinToString("\n"), c.steps.any { "4,000 + 259" in it && "570" in it && "50" in it })
    }

    @Test fun `formula rounds up to 10`() {
        val c = Calculator.calculate(CalcInput(-20, 2241, 6500, Method.ICAO_FORMULA))
        assertEquals(530, c.correctionFt)
        assertEquals(7030, c.correctedFt)
    }

    @Test fun `out of chart range`() {
        val c = Calculator.calculate(CalcInput(-51, 0, 3000, Method.FIH_TABLE))
        assertNotNull(c.problem)
        assertEquals(0, Calculator.calculate(CalcInput(5, 0, 3000, Method.FIH_TABLE)).correctionFt)
        assertTrue(Calculator.calculate(CalcInput(-51, 0, 3000, Method.ICAO_FORMULA)).correctionFt > 0)
    }

    @Test fun `below the source`() {
        assertEquals(0, Calculator.calculate(CalcInput(-30, 5000, 4800, Method.FIH_TABLE)).correctionFt)
    }

    @Test fun `round up`() {
        assertEquals(530, Calculator.roundUpTo10(523.97))
        assertEquals(520, Calculator.roundUpTo10(520.0))
        assertEquals(10, Calculator.roundUpTo10(0.2))
    }
}

class CycleTest {
    @Test fun `cycle idents and urls`() {
        val c = dev.frostline.core.cifp.Cycle.on(java.time.LocalDate.of(2026, 12, 7))
        assertEquals("2612", c.ident)
        assertEquals("261126", c.cifpDate)
        assertEquals("https://aeronav.faa.gov/Upload_313-d/cifp/CIFP_261126.zip", c.cifpUrl)
        assertEquals("2613", c.next().ident)
        assertEquals("2701", c.next().next().ident)
        assertEquals("2601", dev.frostline.core.cifp.Cycle.on(java.time.LocalDate.of(2026, 1, 22)).ident)
        assertEquals("2513", dev.frostline.core.cifp.Cycle.on(java.time.LocalDate.of(2026, 1, 21)).ident)
    }
}
