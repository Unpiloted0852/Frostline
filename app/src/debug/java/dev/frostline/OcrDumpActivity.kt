package dev.frostline

import android.app.Activity
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.CenorPlates
import dev.frostline.pdf.AndroidPdf
import java.io.File
import kotlin.concurrent.thread

/**
 * adb shell am start -n io.github.unpiloted0852.frostline.debug/dev.frostline.OcrDumpActivity --es pdf vol.pdf
 * Reads <external files>/vol.pdf and writes vol.pdf.glyphs.tsv beside it: page, text, x, y, dirX, dirY, size, advance.
 */
class OcrDumpActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        val name = intent.getStringExtra("pdf") ?: return finish()
        val first = intent.getIntExtra("from", 1)
        val last = intent.getIntExtra("to", Int.MAX_VALUE)
        val pdf = File(getExternalFilesDir(null), name)
        val out = File(pdf.path + ".glyphs.tsv")
        thread {
            out.bufferedWriter().use { w ->
                ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { r ->
                        for (i in (first - 1) until minOf(last, r.pageCount)) {
                            val size = r.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
                            val scale = intent.getFloatExtra("scale", 2f)
                            val bmp = AndroidPdf.renderPage(r, i, scale)
                            val page = AndroidPdf.ocr(bmp, ChartPage(size.first, size.second, emptyList()), scale)
                            bmp.recycle()
                            for (g in page.glyphs) w.write("${i + 1}\t${g.text}\t${g.x}\t${g.y}\t${g.dirX}\t${g.dirY}\t${g.size}\t${g.advance}\n")
                            w.flush()
                            Log.i("OcrDump", "page ${i + 1}: ${CenorPlates.describeRecognised(page)}")
                        }
                    }
                }
            }
            Log.i("OcrDump", "done")
        }
    }
}
