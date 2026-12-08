package dev.frostline.core.chart

import kotlin.math.abs
import kotlin.math.hypot

/**
 * One glyph as a PDF draws it, in PDF user space (origin bottom-left, y up).
 * ([x], [y]) is the glyph's baseline origin; ([dirX], [dirY]) the unit direction text advances in.
 */
data class Glyph(
    val text: String,
    val x: Float,
    val y: Float,
    val dirX: Float,
    val dirY: Float,
    val size: Float,
    val advance: Float,
)

/** A chart page's text: every glyph in drawing order. */
data class ChartPage(val width: Float, val height: Float, val glyphs: List<Glyph>)

/**
 * A rectangle that may be rotated: starts at baseline origin ([x], [y]), runs [length] along
 * ([dirX], [dirY]) and covers [descent] below to [ascent] above the baseline.
 */
data class OrientedBox(
    val x: Float, val y: Float, val dirX: Float, val dirY: Float,
    val length: Float, val ascent: Float, val descent: Float,
) {
    /** The four corners, counter-clockwise from bottom-left in the text's own frame. */
    fun corners(): List<Pair<Float, Float>> {
        val nx = -dirY; val ny = dirX // "up" in the text's frame
        fun p(along: Float, up: Float) = (x + dirX * along + nx * up) to (y + dirY * along + ny * up)
        return listOf(p(0f, -descent), p(length, -descent), p(length, ascent), p(0f, ascent))
    }

    fun bounds(): FloatArray {
        val c = corners()
        return floatArrayOf(c.minOf { it.first }, c.minOf { it.second }, c.maxOf { it.first }, c.maxOf { it.second })
    }

    fun intersects(other: OrientedBox): Boolean {
        // Separating axis test on both boxes' axes.
        val a = corners(); val b = other.corners()
        for ((ax, ay) in listOf(dirX to dirY, -dirY to dirX, other.dirX to other.dirY, -other.dirY to other.dirX)) {
            val pa = a.map { it.first * ax + it.second * ay }
            val pb = b.map { it.first * ax + it.second * ay }
            if (pa.max() < pb.min() || pb.max() < pa.min()) return false
        }
        return true
    }
}

/**
 * Glyphs that read as one line of text. [text] may hold spaces that the PDF never drew (a gap
 * between glyphs); [glyphOf] maps each character of [text] to its glyph, or -1 for such a space.
 */
class TextRun(val glyphs: List<Glyph>, val text: String, private val glyphOf: IntArray) {
    val first get() = glyphs.first()
    val dirX get() = first.dirX
    val dirY get() = first.dirY
    val size get() = glyphs.maxOf { it.size }
    // Up to about 3°: text recognition reports a level line slightly tilted.
    val isHorizontal get() = abs(dirY) < 0.05f && dirX > 0

    /** Box covering characters [start, end) of [text]. */
    fun box(start: Int, end: Int): OrientedBox {
        val idx = (start until end).map { glyphOf[it] }.filter { it >= 0 }
        val a = glyphs[idx.first()]; val b = glyphs[idx.last()]
        val length = (b.x - a.x) * a.dirX + (b.y - a.y) * a.dirY + b.advance
        val s = idx.maxOf { glyphs[it].size }
        return OrientedBox(a.x, a.y, a.dirX, a.dirY, length, s * 0.72f, s * 0.05f)
    }

    fun box(): OrientedBox = box(0, text.length)

    /** Baseline offset of [other]'s start from this run's baseline, measured "up" in this run's frame. */
    fun baselineOffset(other: TextRun): Float =
        (other.first.x - first.x) * -dirY + (other.first.y - first.y) * dirX

    /** Distance along the reading direction from this run's start to [other]'s start. */
    fun alongOffset(other: TextRun): Float =
        (other.first.x - first.x) * dirX + (other.first.y - first.y) * dirY

    override fun toString() = text
}

object TextRuns {

    /** Groups glyphs, in drawing order, into runs of text on one baseline. */
    fun build(page: ChartPage): List<TextRun> {
        val runs = mutableListOf<TextRun>()
        var glyphs = mutableListOf<Glyph>()
        val text = StringBuilder()
        val map = mutableListOf<Int>()

        fun flush() {
            if (glyphs.isNotEmpty() && text.isNotBlank()) runs += TextRun(glyphs, text.toString(), map.toIntArray())
            glyphs = mutableListOf(); text.clear(); map.clear()
        }

        for (g in page.glyphs) {
            if (g.text.isEmpty()) continue
            val p = glyphs.lastOrNull()
            if (p != null) {
                val sameDir = p.dirX * g.dirX + p.dirY * g.dirY > 0.995f
                val sameSize = abs(p.size - g.size) <= 0.2f * maxOf(p.size, g.size)
                val ex = g.x - (p.x + p.dirX * p.advance)
                val ey = g.y - (p.y + p.dirY * p.advance)
                val along = ex * p.dirX + ey * p.dirY
                val perp = -ex * p.dirY + ey * p.dirX
                val s = maxOf(p.size, g.size)
                if (!sameDir || !sameSize || abs(perp) > 0.3f * s || along < -0.35f * s || along > 1.0f * s) {
                    flush()
                } else if (along > 0.2f * s && !g.text.isBlank() && !text.endsWith(" ")) {
                    text.append(' '); map += -1
                }
            }
            val index = glyphs.size
            glyphs += g
            for (ch in g.text) { text.append(ch); map += index }
        }
        flush()
        return runs
    }

    fun length(dx: Float, dy: Float) = hypot(dx, dy)
}
