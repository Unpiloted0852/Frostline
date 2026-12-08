package dev.frostline.core

import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.CenorPlates
import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.chart.Glyph
import dev.frostline.core.pdf.DesktopPdf
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.hypot

/** Opt-in: ./gradlew :core:test --tests '*CenorSweep*' -Dcenor.volume=/path/vol.pdf */
class CenorSweep {
    @Test fun sweep() {
        val path = System.getProperty("cenor.volume")
        assumeTrue(path != null)
        PDDocument.load(File(path!!)).use { doc ->
            var plates = 0
            for (i in 0 until doc.numberOfPages) {
                val page = doc.getPage(i)
                DesktopPdf.repairFonts(doc, page.resources?.cosObject)
                val glyphs = mutableListOf<Glyph>()
                val stripper = object : PDFTextStripper() {
                    override fun processTextPosition(text: TextPosition) {
                        val m = text.textMatrix
                        val len = hypot(m.scaleX, m.shearY)
                        if (len == 0f) return
                        glyphs += Glyph(text.unicode ?: "", m.translateX, m.translateY, m.scaleX / len, m.shearY / len, len, text.widthDirAdj)
                    }
                }
                stripper.startPage = i + 1; stripper.endPage = i + 1
                stripper.getText(doc)
                val cp = ChartPage(page.mediaBox.width, page.mediaBox.height, glyphs)
                if (System.getProperty("cenor.page")?.toInt() == i + 1) dev.frostline.core.chart.TextRuns.build(cp).filter { it.first.y < 70 }.forEach { println("RUN y=${"%.1f".format(it.first.y)} x=${"%.1f".format(it.first.x)} s=${"%.1f".format(it.size)} end=${"%.1f".format(it.glyphs.last().x + it.glyphs.last().advance)} [${it.text}]") }
                val plate = CenorPlates.describe(cp)
                val text = glyphs.joinToString("") { it.text }
                if (plate == null) {
                    if (text.contains("APPROACH CHART")) println("MISSED page ${i + 1}")
                    continue
                }
                plates++
                if (System.getProperty("cenor.page")?.toInt() == i + 1) {
                    val d = File(System.getProperty("java.io.tmpdir"))
                    val single = File(d, "cenor_p${i + 1}.pdf")
                    PDDocument().use { out -> out.importPage(doc.getPage(i)); out.save(single) }
                    val pg = DesktopPdf.read(single)
                    val raster = DesktopPdf.raster(single)
                    val e = plate.elevationFt ?: 0
                    val rd = ChartReader.read(pg, ChartContext(e, cenor = true, elevations = plate.elevations + e), raster)
                    val plan = dev.frostline.core.plan.Planner.plan(rd, emptyList(), emptyList(), dev.frostline.core.rules.Fact(null, ""),
                        dev.frostline.core.plan.PlanInput(-30, dev.frostline.core.engine.Method.FIH_TABLE, dev.frostline.core.plan.AltimeterSource(plate.icao, e, false), rules = dev.frostline.core.rules.Rules.CENOR))
                    plan.altitudes.forEach { println("PLAN ${it.found.feet} ${it.role} -> ${it.correctedFt} | ${it.why}") }
                    val out = File(d, "cenor_p${i + 1}_corr.pdf")
                    DesktopPdf.annotate(single, dev.frostline.core.plan.Annotator.layout(plan, rd.runs, pg, raster), out)
                    DesktopPdf.renderPng(out, File(d, "cenor_p${i + 1}.png"), 200f)
                }
                val elev = plate.elevationFt ?: 0
                val r = ChartReader.read(cp, ChartContext(elev, cenor = true, elevations = plate.elevations + elev))
                val mins = r.altitudes.count { it.kind == AltitudeKind.DECISION_ALTITUDE || it.kind == AltitudeKind.MINIMUM_DESCENT_ALTITUDE }
                if (System.getProperty("cenor.mins") != null) println("MINS p${i + 1} " + r.altitudes.filter { it.kind != AltitudeKind.CHARTED }.joinToString { "${it.feet}/${it.kind.name.take(3)}/${it.minimumsLine}" })
                println("PLATE p${i + 1} ${plate.icao} | ${plate.airport} | ${plate.title} | elev=${plate.elevationFt} | alts=${r.altitudes.size} mins=$mins | ${r.altitudes.filter { it.kind == AltitudeKind.CHARTED }.map { it.feet }.distinct().sorted()}")
            }
            println("TOTAL $plates")
        }
    }
}
