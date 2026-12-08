package dev.frostline.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix as AMatrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.frostline.core.chart.MacGlyphOrder
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.chart.Glyph
import dev.frostline.core.plan.Label
import java.io.File
import kotlin.math.hypot

/**
 * The chart PDF on the phone: its text, its pixels, and the annotated copy.
 * Mirrors the desktop code the chart reader is tested with (same PDFBox API, Android port).
 */
object AndroidPdf {

    /** Pixels per PDF point for the raster the chart reader looks at; the same as in the tests. */
    const val RASTER_SCALE = 4f

    /** The text layer of the first page. Empty for charts whose lettering is drawn as outlines. */
    fun read(file: File): ChartPage = PDDocument.load(file).use { doc -> readPage(doc, 0) }

    /** The text layer of page [index] (0-based) of an open document, its fonts repaired first. */
    fun readPage(doc: PDDocument, index: Int): ChartPage {
        val page = doc.getPage(index)
        repairFonts(doc, page.resources?.cosObject)
        val glyphs = mutableListOf<Glyph>()
        val stripper = object : PDFTextStripper() {
            override fun processTextPosition(text: TextPosition) {
                val m = text.textMatrix
                val a = m.scaleX; val b = m.shearY
                val len = hypot(a, b)
                if (len == 0f) return
                glyphs += Glyph(text.unicode ?: "", m.translateX, m.translateY, a / len, b / len, len, text.widthDirAdj)
            }
        }
        stripper.startPage = index + 1; stripper.endPage = index + 1
        stripper.getText(doc)
        return ChartPage(page.mediaBox.width, page.mediaBox.height, glyphs)
    }

    /**
     * Gives CENOR's Arial CID fonts the ToUnicode map they lack (see [MacGlyphOrder]). Must run
     * before PDFBox builds the page's fonts. The same code as the desktop reader the tests use.
     */
    fun repairFonts(doc: PDDocument, resources: COSDictionary?, seen: MutableSet<COSDictionary> = mutableSetOf()) {
        if (resources == null || !seen.add(resources)) return
        (resources.getDictionaryObject(COSName.FONT) as? COSDictionary)?.let { fonts ->
            for (key in fonts.keySet()) {
                val f = fonts.getDictionaryObject(key) as? COSDictionary ?: continue
                if (f.getCOSName(COSName.SUBTYPE) != COSName.TYPE0 || f.containsKey(COSName.TO_UNICODE)) continue
                if (!MacGlyphOrder.applies(f.getNameAsString(COSName.BASE_FONT) ?: "")) continue
                val descendant = (f.getDictionaryObject(COSName.DESCENDANT_FONTS) as? COSArray)?.getObject(0) as? COSDictionary ?: continue
                if (descendant.containsKey(COSName.CID_TO_GID_MAP) && descendant.getDictionaryObject(COSName.CID_TO_GID_MAP) != COSName.IDENTITY) continue
                val cmap = doc.document.createCOSStream()
                cmap.createOutputStream().use { it.write(MacGlyphOrder.toUnicodeCMap().toByteArray(Charsets.US_ASCII)) }
                f.setItem(COSName.TO_UNICODE, cmap)
            }
        }
        (resources.getDictionaryObject(COSName.XOBJECT) as? COSDictionary)?.let { xs ->
            for (key in xs.keySet()) (xs.getDictionaryObject(key) as? COSStream)?.let { x ->
                repairFonts(doc, x.getDictionaryObject(COSName.RESOURCES) as? COSDictionary, seen)
            }
        }
    }

    /** Renders page [index] of a multi-page PDF at [scale] pixels per point, on white. */
    fun renderPage(renderer: PdfRenderer, index: Int, scale: Float): Bitmap =
        renderer.openPage(index).use { page ->
            val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, AMatrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }

    /** Renders page 1 to a bitmap at [scale] pixels per point, on white. */
    fun render(file: File, scale: Float): Bitmap {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                renderer.openPage(0).use { page ->
                    val w = (page.width * scale).toInt().coerceAtLeast(1)
                    val h = (page.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, AMatrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    fun raster(bitmap: Bitmap, pageHeight: Float, scale: Float = RASTER_SCALE): ChartRaster {
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ChartRaster(bitmap.width, bitmap.height, scale, pageHeight, argb)
    }

    /**
     * Reads the lettering off the pixels when the PDF has no text layer (some military charts).
     * Each recognised word becomes glyphs spread evenly along its baseline, in PDF space, so the
     * chart reader treats it like any other text. Must be called off the main thread.
     */
    fun ocr(bitmap: Bitmap, page: ChartPage, scale: Float = RASTER_SCALE): ChartPage {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
            val glyphs = mutableListOf<Glyph>()
            for (block in text.textBlocks) for (line in block.lines) for ((w, word) in line.elements.withIndex()) {
                val c = word.cornerPoints ?: continue
                if (dev.frostline.BuildConfig.DEBUG) android.util.Log.d("FrostlineOcr", "${word.text} @ ${c.joinToString { "${it.x},${it.y}" }} line=${line.text}")
                if (c.size < 4 || word.text.isEmpty()) continue
                // Corners are top-left, top-right, bottom-right, bottom-left in pixels, y down.
                fun px(i: Int) = c[i].x / scale
                fun py(i: Int) = page.height - c[i].y / scale
                val bx = px(3); val by = py(3)
                val ex = px(2) - bx; val ey = py(2) - by
                val length = hypot(ex, ey)
                val height = hypot(px(0) - bx, py(0) - by)
                if (length <= 0f || height <= 0f) continue
                val dx = ex / length; val dy = ey / length
                // The box hugs the letters: for capitals and digits that is the cap height, 0.72 em.
                val size = height / 0.72f
                // Box and leader lines touching a number come back as "|", "[" or "]": they become
                // spaces, and narrow ones, so the digits keep their place along the word.
                var chars = word.text.map { if (it in BOX_EDGES) ' ' else it }
                // "8300|o": the edge splits the word; a scrap of a letter or two beside a number is
                // the box's corner, not text.
                val pieces = Regex("""\S+""").findAll(chars.joinToString("")).toList()
                if (pieces.size > 1 && pieces.any { NUMBER.matches(it.value) }) {
                    val scraps = pieces.filter { it.value.length <= 2 && it.value.none(Char::isDigit) }.flatMap { it.range }
                    chars = chars.mapIndexed { i, ch -> if (i in scraps) ' ' else ch }
                }
                val weights = chars.map { ch -> if (ch == ' ' || ch in NARROW) 0.4f else 1f }
                val unit = length / weights.sum()
                // OCR puts things on one line that the chart keeps apart: "5300" beside the "I-BIL 5"
                // box on the same course line, a stray mark after a boxed MSA value. A number keeps
                // company only with real words ("Climb to 5700 on"); anything else is split off, as a
                // real text layer would have it.
                val isNumber = NUMBER.matches(chars.joinToString("").trim())
                fun loose(i: Int) = line.elements.getOrNull(i)?.text?.let { !WORD.matches(it) } ?: false
                fun separate() { glyphs += Glyph(" ", bx, by, -dy, dx, size, 0f) }
                if (isNumber && loose(w - 1)) separate()
                var along = 0f
                chars.forEachIndexed { i, ch ->
                    val adv = weights[i] * unit
                    glyphs += Glyph(ch.toString(), bx + dx * along, by + dy * along, dx, dy, size, adv)
                    along += adv
                }
                glyphs += Glyph(" ", bx + dx * length, by + dy * length, dx, dy, size, 0f)
                if (isNumber && loose(w + 1)) separate()
            }
            return page.copy(glyphs = glyphs)
        } finally {
            recognizer.close()
        }
    }

    /** Writes [source] with the corrections drawn on it: red Helvetica-Bold on a white patch. */
    fun annotate(source: File, labels: List<Label>, out: File) {
        PDDocument.load(source).use { doc ->
            val page = doc.getPage(0)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                for (l in labels) l.leader?.let { ln ->
                    cs.setStrokingColor(RED[0], RED[1], RED[2])
                    cs.setLineWidth(0.5f)
                    cs.moveTo(ln[0], ln[1]); cs.lineTo(ln[2], ln[3]); cs.stroke()
                }
                for (l in labels) {
                    val b = l.box
                    cs.saveGraphicsState()
                    cs.transform(Matrix(b.dirX, b.dirY, -b.dirY, b.dirX, b.x, b.y))
                    cs.setNonStrokingColor(1f, 1f, 1f)
                    val pad = if (l.replaces) 0.25f else 0.6f
                    // Over an original, nothing past its last digit: a "/24" or "-2" may start right there.
                    cs.addRect(-pad, -b.descent - pad, b.length + if (l.replaces) pad else 2 * pad, b.ascent + b.descent + 2 * pad)
                    cs.fill()
                    cs.setNonStrokingColor(RED[0], RED[1], RED[2])
                    cs.beginText()
                    cs.setHorizontalScaling(l.horizontalScale * 100f)
                    cs.setFont(PDType1Font.HELVETICA_BOLD, l.fontSize)
                    cs.newLineAtOffset(0f, 0f)
                    cs.showText(l.text)
                    cs.endText()
                    cs.restoreGraphicsState()
                }
            }
            val tmp = File(out.path + ".part")
            doc.save(tmp)
            tmp.renameTo(out)
        }
    }

    private const val BOX_EDGES = "|[]{}"
    private val NUMBER = Regex("""\d{1,2},\d{3}|\d{3,5}""")
    /** A word of letters (and the odd slash or colon) that can sit in a sentence with a number. */
    private val WORD = Regex("""[A-Za-z][A-Za-z/:.]+""")
    private const val NARROW = "().,:;'!1Il"
    private val RED = floatArrayOf(0.84f, 0.05f, 0.05f)
}
