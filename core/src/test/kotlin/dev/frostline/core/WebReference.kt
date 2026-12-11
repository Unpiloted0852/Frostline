package dev.frostline.core

import dev.frostline.core.chart.TextRuns
import dev.frostline.core.plan.Annotator
import org.junit.Test
import java.io.File

/**
 * Writes what the chart reader, planner and label layout make of every sample chart, for the web
 * version's parity check (web/test/parity.mjs). Runs only with -Dweb.reference=<file>.
 */
class WebReference {

    private fun q(s: String?) = if (s == null) "null" else "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    private fun f(v: Float) = "%.2f".format(java.util.Locale.US, v)

    @Test fun reference() {
        val out = System.getProperty("web.reference") ?: return
        val lines = mutableListOf<String>()
        for (s in ChartSamples.all) for (t in listOf(-5, -20, -35)) {
            val r = ChartSamples.run(s, tempC = t)
            val runs = TextRuns.build(r.page)
            val labels = Annotator.layout(r.plan, r.reading.runs, r.page, r.raster)
            val alts = r.plan.altitudes.joinToString(",") { a ->
                val b = a.found.box
                "{\"feet\":${a.found.feet},\"kind\":${q(a.found.kind.name)},\"rule\":${q(a.found.rule.name)},\"x\":${f(b.x)},\"y\":${f(b.y)},\"len\":${f(b.length)}," +
                    "\"line\":${q(a.found.minimumsLine)},\"role\":${q(a.role.name)},\"base\":${a.baseFt},\"corrected\":${a.correctedFt ?: "null"},\"atc\":${a.adviseAtc}}"
            }
            val labs = labels.joinToString(",") { l ->
                "{\"text\":${q(l.text)},\"x\":${f(l.box.x)},\"y\":${f(l.box.y)},\"replaces\":${l.replaces},\"leader\":${l.leader != null}}"
            }
            val note = r.reading.remoteAltimeter?.ident
            lines += "{\"file\":${q(s.file)},\"tempC\":$t,\"glyphs\":${r.page.glyphs.size},\"runs\":${runs.size},\"snowflake\":${r.reading.snowflakeTempC ?: "null"}," +
                "\"remote\":${q(note)},\"scope\":${q(r.plan.decision.scope.name)},\"altitudes\":[$alts],\"labels\":[$labs]}"
        }
        File(out).writeText(lines.joinToString("\n") + "\n")
        System.getProperty("web.glyphs")?.let { dir ->
            File(dir).mkdirs()
            for (s in ChartSamples.all) {
                val page = dev.frostline.core.pdf.DesktopPdf.read(ChartSamples.file(s))
                File(dir, s.file + ".tsv").writeText(page.glyphs.joinToString("\n") { g ->
                    listOf(g.text.replace("\t", " ").replace("\n", " "), f(g.x), f(g.y), "%.3f".format(java.util.Locale.US, g.dirX), "%.3f".format(java.util.Locale.US, g.dirY), f(g.size), f(g.advance)).joinToString("\t")
                } + "\n")
            }
        }
    }
}
