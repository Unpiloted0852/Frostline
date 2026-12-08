package dev.frostline.core.chart

/**
 * The chart page rendered to pixels, for what the text layer can't say:
 *  - ink colour (terrain contour labels like "6000" are brown, altitudes are black);
 *  - the bar over or under a number (FAA/DoD charts underline minimum altitudes, overline
 *    maximums, and do both for mandatory altitudes);
 *  - empty space to put a correction in.
 *
 * [argb] is row-major, [widthPx] × [heightPx], rendered at [scale] pixels per PDF point, with the
 * page's top edge at row 0.
 */
class ChartRaster(
    val widthPx: Int,
    val heightPx: Int,
    val scale: Float,
    private val pageHeight: Float,
    private val argb: IntArray,
) {
    enum class Rule { NONE, UNDER, OVER, BOTH }

    /** Colour at a point in PDF user space; white off the page. */
    fun pixel(x: Float, y: Float): Int {
        val px = (x * scale).toInt()
        val py = ((pageHeight - y) * scale).toInt()
        if (px !in 0 until widthPx || py !in 0 until heightPx) return WHITE
        return argb[py * widthPx + px]
    }

    private fun at(b: OrientedBox, along: Float, up: Float) = pixel(b.x + b.dirX * along - b.dirY * up, b.y + b.dirY * along + b.dirX * up)

    /** Share of the box that is ink, sampled every [step] points. */
    fun inkFraction(b: OrientedBox, step: Float = 0.35f): Float {
        var ink = 0; var n = 0
        var a = 0f
        while (a <= b.length) {
            var u = -b.descent
            while (u <= b.ascent) {
                if (isInk(at(b, a, u))) ink++
                n++
                u += step
            }
            a += step
        }
        return if (n == 0) 0f else ink.toFloat() / n
    }

    /** True when the ink inside the box is black or grey (not brown terrain or another colour). */
    fun isBlackInk(b: OrientedBox): Boolean {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val step = 1f / scale
        var a = 0f
        while (a <= b.length) {
            var u = 0f
            while (u <= b.ascent) {
                val c = at(b, a, u)
                if (isInk(c)) { r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl += c and 0xFF; n++ }
                u += step
            }
            a += step
        }
        if (n == 0) return true // nothing drawn here that we can see; don't reject on that
        val rr = r / n; val gg = g / n; val bb = bl / n
        return maxOf(rr, gg, bb) - minOf(rr, gg, bb) < 45
    }

    /** Is there a bar under and/or over the number in [b] that spans it and stops near its ends? */
    fun rule(b: OrientedBox): Rule {
        val size = b.ascent / 0.72f
        val under = barIn(b, -0.42f * size, -0.04f * size, size, -1f)
        val over = barIn(b, b.ascent + 0.05f * size, b.ascent + 0.45f * size, size, 1f)
        return when {
            under && over -> Rule.BOTH
            under -> Rule.UNDER
            over -> Rule.OVER
            else -> Rule.NONE
        }
    }

    /**
     * A bar is a straight line parallel to the number at one height inside the band, covering
     * 85% of the number's length and stopping near its ends. A course line crossing the band at an
     * angle, or a table rule that runs on past the number, is not one.
     */
    private fun barIn(b: OrientedBox, upFrom: Float, upTo: Float, size: Float, away: Float): Boolean {
        val step = 1f / scale
        val reach = 0.45f * size
        var u = upFrom
        while (u <= upTo) {
            var dark = 0; var n = 0
            var a = 0.08f * b.length
            while (a <= 0.92f * b.length) {
                if (isDark(at(b, a, u)) || isDark(at(b, a, u + step))) dark++
                n++; a += step
            }
            if (n > 0 && dark >= 0.85f * n) {
                val runsOn = (isDark(at(b, -reach, u)) || isDark(at(b, -reach, u + step))) &&
                    (isDark(at(b, b.length + reach, u)) || isDark(at(b, b.length + reach, u + step)))
                // A solid block (an inverse box) is still dark further out, away from the digits.
                val solid = isDark(at(b, b.length / 2, u + away * 0.3f * size))
                if (!runsOn && !solid) return true
            }
            u += step
        }
        return false
    }

    /**
     * Where a number's ink really runs along its line: the cluster of inked columns (digits sit
     * closer together than a word space) that the box [b] overlaps, from start to end along it.
     * Text recognition's boxes can sit a point or so off the printed digits; a patch drawn from the
     * box would leave a sliver of the original showing. Null if the ink doesn't look like one number.
     */
    fun inkSpan(b: OrientedBox, size: Float): Pair<Float, Float>? {
        val step = 1f / scale
        val from = -0.8f * size
        val cols = ((b.length + 1.6f * size) / step).toInt()
        val inked = BooleanArray(cols) { i ->
            val a = from + i * step
            var u = 0.08f * size; var hit = false
            while (u <= 0.68f * size) { if (isInk(at(b, a, u))) { hit = true; break }; u += step }
            hit
        }
        val gap = (0.17f * size / step).toInt().coerceAtLeast(1)
        val clusters = mutableListOf<Pair<Float, Float>>()
        var i = 0
        while (i < cols) {
            if (!inked[i]) { i++; continue }
            val s0 = i; var last = i; var j = i
            while (j < cols && j - last <= gap) { if (inked[j]) last = j; j++ }
            clusters += (from + s0 * step) to (from + (last + 1) * step)
            i = last + 1
        }
        // Clusters the box reaches into by more than a sliver belong to the number.
        val mine = clusters.indices.filter { minOf(clusters[it].second, b.length) - maxOf(clusters[it].first, 0f) > 0.15f * size }
        if (mine.isEmpty()) return null
        var first = mine.first()
        // A "1" leading the number can stand a little apart ("1 240"); the "-" after it must not be taken.
        while (first > 0 && clusters[first].first - clusters[first - 1].second < 0.35f * size &&
            clusters[first - 1].second - clusters[first - 1].first < 0.4f * size) first--
        val lo = clusters[first].first; val hi = clusters[mine.last()].second
        val width = hi - lo
        // A little beyond the inked columns: the glyphs' anti-aliased edges are lighter than "ink".
        // Never far past the box's end: a "-2" or "/24" set close after the number must stay visible.
        return if (width in 0.6f * b.length..2.2f * b.length) (lo - 0.08f * size) to minOf(hi + 0.04f * size, b.length + 0.35f * size) else null
    }

    /**
     * The visible word nearest to where the text layer says it is. FAA charts carry an invisible text
     * layer over outlined lettering, and its spacing drifts from the lettering along a long line, so
     * a number in a note is found by its ink: clusters of inked columns separated by word gaps.
     * [run] is the whole line, [start]/[end] where the text layer puts the word along it.
     * Returns the word's start and end along the line, or null if nothing sensible is there.
     */
    fun snapWord(run: OrientedBox, start: Float, end: Float, size: Float, wordIndex: Int, wordCount: Int): Pair<Float, Float>? {
        val step = 1f / scale
        val limit = run.length * 1.3f + 2 * size
        val cols = ((limit + size) / step).toInt()
        val inked = BooleanArray(cols) { i ->
            val a = -size + i * step
            var u = 0.05f * size; var hit = false
            while (u <= 0.7f * size) { if (isInk(at(run, a, u))) { hit = true; break }; u += step }
            hit
        }
        // Clusters separated by gaps wider than a letter space.
        val gap = (0.2f * size / step).toInt().coerceAtLeast(2)
        val clusters = mutableListOf<Pair<Float, Float>>()
        var i = 0
        while (i < cols) {
            if (!inked[i]) { i++; continue }
            val s0 = i; var last = i; var j = i
            while (j < cols && j - last <= gap) { if (inked[j]) last = j; j++ }
            clusters += (-size + s0 * step) to (-size + (last + 1) * step)
            i = last + 1
        }
        if (clusters.isEmpty()) return null
        val width = end - start
        fun plausible(c: Pair<Float, Float>) = (c.second - c.first) in 0.6f * width..1.6f * width
        // Best: the line's words and the ink's word clusters line up one for one.
        val onLine = clusters.filter { it.first < run.length * 1.15f }
        if (onLine.size == wordCount && plausible(onLine[wordIndex])) return onLine[wordIndex]
        // Otherwise scale by where the line's ink really ends, and take the nearest cluster.
        val lineEnd = onLine.minByOrNull { kotlin.math.abs(it.second - run.length) }?.second ?: run.length
        val ratio = if (run.length > 0) (lineEnd / run.length).coerceIn(0.85f, 1.15f) else 1f
        val expected = (start + end) / 2 * ratio
        val pick = clusters.indices.minBy { kotlin.math.abs((clusters[it].first + clusters[it].second) / 2 - expected) }
        // A narrow "1" can stand apart from the rest of the number; take in neighbours that bring
        // the width closer to the number's.
        var lo = pick; var hi = pick
        fun span() = clusters[lo].first to clusters[hi].second
        fun miss(p: Pair<Float, Float>) = kotlin.math.abs((p.second - p.first) - width * ratio)
        while (true) {
            val left = if (lo > 0 && clusters[lo].first - clusters[lo - 1].second < 0.4f * size) (clusters[lo - 1].first to clusters[hi].second) else null
            val right = if (hi < clusters.size - 1 && clusters[hi + 1].first - clusters[hi].second < 0.4f * size) (clusters[lo].first to clusters[hi + 1].second) else null
            val cur = miss(span())
            when {
                left != null && miss(left) < cur && (right == null || miss(left) <= miss(right)) -> lo--
                right != null && miss(right) < cur -> hi++
                else -> break
            }
        }
        val best = span()
        return if (plausible(best) && kotlin.math.abs((best.first + best.second) / 2 - expected) < width) best else null
    }

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()

        private fun lum(c: Int) = (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
        fun isInk(c: Int) = lum(c) < 0.6f
        fun isDark(c: Int) = lum(c) < 0.45f
    }
}
