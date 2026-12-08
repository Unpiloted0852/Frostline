package dev.frostline.core

import dev.frostline.core.chart.CenorPlates
import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.chart.Glyph
import dev.frostline.core.engine.Method
import dev.frostline.core.pdf.DesktopPdf
import dev.frostline.core.plan.AltimeterSource
import dev.frostline.core.plan.Annotator
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.Planner
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.Rules
import org.apache.pdfbox.pdmodel.PDDocument
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Opt-in: works a CENOR plate the way the phone does, from the phone's own OCR glyphs.
 * -Dcenor.glyphs=dump.tsv -Dcenor.volume=vol.pdf -Dcenor.page=71 (writes /tmp/cenor_ocr_p71.png)
 */
class CenorOcrPlan {
    @Test fun plan() {
        val glyphs = System.getProperty("cenor.glyphs"); val volume = System.getProperty("cenor.volume"); val p = System.getProperty("cenor.page")?.toInt()
        assumeTrue(glyphs != null && volume != null && p != null)
        val single = File(System.getProperty("java.io.tmpdir"), "cenor_ocr_p$p.pdf")
        PDDocument.load(File(volume!!)).use { doc -> PDDocument().use { out -> out.importPage(doc.getPage(p!! - 1)); out.save(single) } }
        val base = DesktopPdf.read(single)
        val page = ChartPage(base.width, base.height, File(glyphs!!).readLines().map { it.split('\t') }.filter { it.size == 8 && it[0].toInt() == p }
            .map { Glyph(it[1], it[2].toFloat(), it[3].toFloat(), it[4].toFloat(), it[5].toFloat(), it[6].toFloat(), it[7].toFloat()) })
        val raster = DesktopPdf.raster(single)
        val plate = CenorPlates.describeRecognised(page)!!
        val e = plate.elevationFt ?: 0
        val reading = ChartReader.read(page, ChartContext(e, cenor = true, elevations = plate.elevations + e), raster).let { r ->
            r.copy(altitudes = r.altitudes.map { if (it.rule == ChartRaster.Rule.OVER) it.copy(rule = ChartRaster.Rule.NONE) else it })
        }
        reading.altitudes.forEach { println("READ ${it.feet} ${it.kind} size=${"%.1f".format(it.box.ascent / 0.72f)} '${it.context}'") }
        val plan = Planner.plan(reading, emptyList(), emptyList(), Fact(null, ""), PlanInput(-30, Method.FIH_TABLE, AltimeterSource(plate.icao, e, false), rules = Rules.CENOR))
        plan.altitudes.forEach { println("PLAN ${it.found.feet} ${it.role} -> ${it.correctedFt} | ${it.why}") }
        val out = File(System.getProperty("java.io.tmpdir"), "cenor_ocr_p${p}_corr.pdf")
        DesktopPdf.annotate(single, Annotator.layout(plan, reading.runs, page, raster, recognised = true), out)
        DesktopPdf.renderPng(out, File(System.getProperty("java.io.tmpdir"), "cenor_ocr_p$p.png"), 200f)
    }
}
