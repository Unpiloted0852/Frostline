package dev.frostline.core

import dev.frostline.core.chart.CenorPlates
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.Glyph
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in: -Dcenor.words=/path/words.tsv (page, text, x0, y0, x1, y1 in points, y up) from OCR. */
class CenorOcrSweep {
    @Test fun sweep() {
        val path = System.getProperty("cenor.words")
        assumeTrue(path != null)
        val rows = File(path!!).readLines().map { it.split('\t') }
        // Glyphs as the phone's recognition placed them: page, text, x, y, dirX, dirY, size, advance.
        val phone = rows.firstOrNull()?.size == 8
        val pages = rows.filter { if (phone) it.size == 8 else it.size == 6 && it[1].isNotBlank() }.groupBy { it[0].toInt() }
        var found = 0
        for ((p, words) in pages.toSortedMap()) {
            val glyphs = mutableListOf<Glyph>()
            if (phone) words.forEach { glyphs += Glyph(it[1], it[2].toFloat(), it[3].toFloat(), it[4].toFloat(), it[5].toFloat(), it[6].toFloat(), it[7].toFloat()) }
            else for (w in words) {
                val x0 = w[2].toFloat(); val y0 = w[3].toFloat(); val x1 = w[4].toFloat(); val y1 = w[5].toFloat()
                val size = (y1 - y0) / 0.72f
                val unit = (x1 - x0) / w[1].length
                w[1].forEachIndexed { i, ch -> glyphs += Glyph(ch.toString(), x0 + i * unit, y0, 1f, 0f, size, unit) }
                glyphs += Glyph(" ", x1, y0, 1f, 0f, size, 0f)
            }
            val page = ChartPage(369f, 527f, glyphs)
            val plate = CenorPlates.describeRecognised(page)
            if (System.getProperty("cenor.page")?.toInt() == p) dev.frostline.core.chart.TextRuns.build(page)
                .filter { it.first.y > 440 || it.first.y < 60 }.forEach { println("  run y=${it.first.y} '${it.text}'") }
            val approach = if (phone) words.joinToString("") { it[1] }.contains("APPROACH") else words.any { it[1].contains("APPROACH") }
            if (plate != null) found++
            if (plate != null || approach) println("p$p ${plate?.let { "${it.icao} | ${it.airport} | ${it.title} | elev ${it.elevationFt}" } ?: "-- missed"}")
        }
        println("found $found")
    }
}
