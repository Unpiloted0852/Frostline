package dev.frostline.core

import dev.frostline.core.pdf.DesktopPdf
import dev.frostline.core.plan.Annotator
import org.junit.Test
import java.io.File

/** Writes annotated copies of every sample chart to build/frostline-out for a visual check. */
class ChartExplore {
    @Test fun annotateSamples() {
        val out = File("build/frostline-out").apply { mkdirs() }
        for (s in ChartSamples.all) {
            val r = ChartSamples.run(s, tempC = -20)
            val p = r.plan
            println("=== ${s.icao} ${s.title}  coded=${r.approaches.map { it.id }}  snowflake=${r.reading.snowflakeTempC}  remote=${r.reading.remoteAltimeter}")
            println("    facts=${p.facts}")
            println("    decision=${p.decision}")
            for (a in p.altitudes) {
                println("    %-6d %-24s %-22s -> %-6s %s | %s".format(
                    a.found.feet, a.found.kind.label + (a.found.minimumsLine?.let { " [$it]" } ?: "") + (if (a.found.rule.name != "NONE") " " + a.found.rule else ""), a.role.label,
                    a.correctedFt?.toString() ?: "-", a.why, a.found.context.take(50)))
            }
            val pdf = File(out, s.file.removeSuffix(".PDF") + "-annotated.pdf")
            DesktopPdf.annotate(ChartSamples.file(s), Annotator.layout(p, r.reading.runs, r.page, r.raster), pdf)
            DesktopPdf.renderPng(pdf, File(out, s.file.removeSuffix(".PDF") + ".png"), 130f)
        }
    }
}
