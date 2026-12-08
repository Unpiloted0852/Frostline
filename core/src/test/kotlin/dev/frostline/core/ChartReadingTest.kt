package dev.frostline.core

import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.cifp.Segment
import dev.frostline.core.plan.AltimeterSource
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.Planner
import dev.frostline.core.plan.Role
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.Scope
import dev.frostline.core.engine.Method
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real FAA d-TPP charts (cycle 2612) read end to end, checked against what is printed on them. */
class ChartReadingTest {

    private fun sample(file: String) = ChartSamples.all.first { it.file == file }

    @Test fun `KNID TACAN Y RWY 3 - military chart with no coded data`() {
        val r = ChartSamples.run(sample("00914TY3.PDF"), tempC = -20)
        val alts = r.plan.altitudes
        fun feet(kind: AltitudeKind) = alts.filter { it.found.kind == kind }.map { it.found.feet }

        assertFalse(r.plan.hasCodedData)
        assertEquals(Scope.ALL, r.plan.decision.scope) // mountainous (China Lake, 14 CFR 95.15)
        // Terrain contour labels are brown and are not altitudes.
        assertFalse(alts.any { it.found.feet == 6000 || it.found.feet == 4000 })
        // Profile step-down at LOCEV, 973 ft above the 2287 ft field: 1000 ft column, 140 ft.
        assertEquals(3400, alts.first { it.found.feet == 3260 }.correctedFt)
        // 12,500 over the hold is overlined: a maximum, never corrected.
        val ceiling = alts.first { it.found.feet == 12500 }
        assertEquals(ChartRaster.Rule.OVER, ceiling.found.rule)
        assertNull(ceiling.calculation)
        // 9500 under it is underlined: a minimum.
        assertTrue(alts.any { it.found.feet == 9500 && it.found.rule == ChartRaster.Rule.UNDER && it.corrected })
        assertEquals(listOf(16700), feet(AltitudeKind.EMERGENCY_SAFE))
        assertTrue(feet(AltitudeKind.NOTE).containsAll(listOf(3600, 9500, 4100)))
        assertEquals(setOf(2780, 3080, 3700), feet(AltitudeKind.MINIMUM_DESCENT_ALTITUDE).toSet())
        // Not altitudes: runway length, elevations, climb table, chart number.
        assertFalse(alts.any { it.found.feet in setOf(10000, 2284, 2287, 1245, 1494, 26330, 996) })
    }

    @Test fun `KATW ILS OR LOC RWY 3 - coded, typical approach at -20`() {
        val r = ChartSamples.run(sample("05216IL3.PDF"), tempC = -20)
        assertEquals(listOf("I03", "L03"), r.approaches.map { it.id })
        assertEquals(Scope.INSIDE_FAF_OR_BELOW_1000, r.plan.decision.scope)
        val da = r.plan.altitudes.first { it.found.kind == AltitudeKind.DECISION_ALTITUDE }
        assertEquals(1088, da.found.feet)
        assertEquals(1118, da.correctedFt) // 170 ft above 918: 200 ft column, 30 ft
        // The 2900 glideslope intercept / FAF altitude is outside the FAF and 1982 ft up: not corrected.
        assertTrue(r.plan.altitudes.filter { it.found.feet == 2900 }.all { !it.corrected && it.role == Role.FINAL_APPROACH_FIX })
        assertTrue(r.plan.altitudes.filter { it.role == Role.MINIMUM }.all { it.corrected })
    }

    @Test fun `PAPG RNAV-B - runway size in the airport sketch is not an altitude`() {
        val r = ChartSamples.run(sample("05619RB.PDF"), tempC = -20)
        // "6400 X 150" along runway 5-23: the X is drawn, so 6400 and 150 are separate text.
        assertTrue(r.reading.altitudes.none { it.feet == 6400 })
        assertTrue(r.reading.altitudes.any { it.feet == 5600 })
    }

    @Test fun `KATW ILS OR LOC RWY 30 - visibility fraction drawn apart from the minimum`() {
        val r = ChartSamples.run(sample("05216IL30.PDF"), tempC = -20)
        val mins = r.plan.altitudes.filter { it.role == Role.MINIMUM }
        // "1075-½" and "1260-½" end at the dash in the text layer; the ½ is a glyph of its own.
        assertEquals(1075, mins.single { it.found.kind == AltitudeKind.DECISION_ALTITUDE }.found.feet)
        assertEquals(1105, mins.single { it.found.kind == AltitudeKind.DECISION_ALTITUDE }.correctedFt) // 157 ft up: 200 ft column, 30
        assertEquals(2, mins.count { it.found.feet == 1260 && it.found.minimumsLine == "S-LOC 30" })
        assertTrue(mins.all { it.corrected })
    }

    @Test fun `KATW RNAV RWY 3 - remote altimeter note by line of minimums`() {
        val r = ChartSamples.run(sample("05216R3.PDF"), tempC = -20)
        val note = r.reading.remoteAltimeter!!
        assertEquals("GRB", note.ident)
        assertEquals(1219, note.adjust(1138, true, "LPV"))
        assertEquals(1313, note.adjust(1232, true, "LNAV/ VNAV DA"))
        assertEquals(1500, note.adjust(1400, false, "LNAV MDA"))

        // Fly it on the GRB setting (Austin Straubel, 695 ft): raise first, then correct from GRB.
        val grb = AltimeterSource("KGRB", 695, true)
        val plan = Planner.plan(r.reading, r.approaches, r.airport.msas, Fact(false, "test"),
            PlanInput(-20, Method.FIH_TABLE, grb, applyRemoteNote = true))
        val lpv = plan.altitudes.first { it.found.feet == 1138 }
        assertEquals(1219, lpv.baseFt)
        assertEquals(1219 + 90, lpv.correctedFt) // 524 ft above GRB rounds up to the 600 ft column: 90 ft
    }

    @Test fun `KGFK ILS 35L - remote note with absolute DA`() {
        val r = ChartSamples.run(sample("05187IL35L.PDF"), tempC = -20)
        val note = r.reading.remoteAltimeter!!
        assertEquals("CKN", note.ident)
        assertEquals(1107, note.adjust(1045, true, "S-ILS 35L"))
        assertEquals(1280, note.adjust(1200, false, "S-LOC 35L"))
    }

    @Test fun `KASE - snowflake temperature`() {
        val warm = ChartSamples.run(sample("05889RF.PDF"), tempC = -20)
        assertEquals(-21, warm.reading.snowflakeTempC)
        val cold = ChartSamples.run(sample("05889RF.PDF"), tempC = -21)
        assertEquals(Scope.ALL, cold.plan.decision.scope)
        assertTrue(cold.plan.decision.reasons.first().contains("snowflake"))
        // Procedure turn 13,700 is 5862 ft above the 7838 ft field: correct everything anyway.
        assertEquals(true, warm.plan.facts.highIntermediate.value)
    }

    @Test fun `KBIL VOR-DME 28R - coded minimum outranks a box edge above it`() {
        val r = ChartSamples.run(sample("00048VD28R.PDF"), tempC = -20)
        assertTrue(r.plan.altitudes.filter { it.found.feet == 6000 && it.found.kind == AltitudeKind.CHARTED }.all { it.corrected })
        assertTrue(r.approaches.single().altitudes().any { it.segment == Segment.FINAL && it.feet == 4260 })
        assertEquals(Role.INSIDE_FAF, r.plan.altitudes.first { it.found.feet == 4260 }.role)
    }

    @Test fun `outlined chart has no text to read`() {
        val r = ChartSamples.run(sample("00048HIZLZ10L.PDF"), tempC = -20)
        assertTrue(r.reading.altitudes.isEmpty())
    }
}
