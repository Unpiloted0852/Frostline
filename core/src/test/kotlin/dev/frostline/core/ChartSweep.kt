package dev.frostline.core

import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.ChartContext
import dev.frostline.core.chart.ChartReader
import dev.frostline.core.pdf.DesktopPdf
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Reads every chart in a folder of d-TPP PDFs and lists those where no DA/MDA was found, or where a
 * line of the minimums table has numbers the reader passed over. Off unless -Dsweep.dir is set:
 *   ./gradlew :core:test --tests '*ChartSweep*' -Dsweep.dir=/path/to/charts -i
 */
class ChartSweep {
    @Test fun sweep() {
        val dir = System.getProperty("sweep.dir")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val minimumsLike = Regex("""^\s*[•∙·*#]?\s*(\d{3,5})\s*[-–‐−/]""")
        var outlined = 0; var flagged = 0; var total = 0
        for (f in dir!!.listFiles { x -> x.name.endsWith(".PDF") }!!.sorted()) {
            total++
            val page = DesktopPdf.read(f)
            if (page.glyphs.count { it.text.isNotBlank() } < 300) { outlined++; continue }
            val reading = ChartReader.read(page, ChartContext(sourceElevationFt = 0), DesktopPdf.raster(f, 2f))
            val mins = reading.altitudes.filter { it.kind == AltitudeKind.DECISION_ALTITUDE || it.kind == AltitudeKind.MINIMUM_DESCENT_ALTITUDE }
            val candidates = reading.runs.filter { minimumsLike.containsMatchIn(it.text) }.map { it.text.trim() }
            val read = mins.map { it.context }.toSet()
            val missed = candidates.filter { it !in read }
            if (mins.isEmpty() || missed.isNotEmpty()) {
                flagged++
                println("FLAG ${f.name}: read=${mins.size} missed=$missed")
            }
        }
        println("SWEEP total=$total outlined=$outlined flagged=$flagged")
    }
}
