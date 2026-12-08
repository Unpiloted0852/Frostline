package dev.frostline.core.pdf

import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.chart.Glyph
import dev.frostline.core.plan.Label
import dev.frostline.core.chart.MacGlyphOrder
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.apache.pdfbox.util.Matrix
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.hypot

/**
 * Desktop twin of the app's PdfBox-Android code (same library API, different package), so the chart
 * reader is tested on real charts here exactly as the phone runs it.
 */
object DesktopPdf {

    fun read(file: File): ChartPage = PDDocument.load(file).use { doc ->
        val page = doc.getPage(0)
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
        stripper.startPage = 1; stripper.endPage = 1
        stripper.getText(doc)
        ChartPage(page.mediaBox.width, page.mediaBox.height, glyphs)
    }

    /** Gives CENOR's Arial CID fonts the ToUnicode map they lack (see [MacGlyphOrder]). */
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

    fun annotate(source: File, labels: List<Label>, out: File) {
        PDDocument.load(source).use { doc ->
            val page = doc.getPage(0)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                for (l in labels) l.leader?.let { ln ->
                    cs.setStrokingColor(0.84f, 0.05f, 0.05f)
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
                    cs.setNonStrokingColor(0.84f, 0.05f, 0.05f)
                    cs.beginText()
                    cs.setHorizontalScaling(l.horizontalScale * 100f)
                    cs.setFont(PDType1Font.HELVETICA_BOLD, l.fontSize)
                    cs.newLineAtOffset(0f, 0f)
                    cs.showText(l.text)
                    cs.endText()
                    cs.restoreGraphicsState()
                }
            }
            doc.save(out)
        }
    }

    /** The page rendered for [ChartRaster], at [scale] pixels per point. */
    fun raster(file: File, scale: Float = 4f): ChartRaster = PDDocument.load(file).use { doc ->
        val img = PDFRenderer(doc).renderImage(0, scale)
        val argb = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, argb, 0, img.width)
        ChartRaster(img.width, img.height, scale, doc.getPage(0).mediaBox.height, argb)
    }

    fun renderPng(pdf: File, png: File, dpi: Float = 150f) {
        PDDocument.load(pdf).use { ImageIO.write(PDFRenderer(it).renderImageWithDPI(0, dpi), "png", png) }
    }
}
