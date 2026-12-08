package dev.frostline.core.plan

import dev.frostline.core.chart.ChartPage
import dev.frostline.core.chart.ChartRaster
import dev.frostline.core.chart.OrientedBox
import dev.frostline.core.chart.TextRun
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A corrected value to draw on the chart: red text on a white patch, set right next to the altitude
 * it corrects and in the same direction (altitudes printed along a course line get their label along
 * it too). When there's no room beside it, the label goes in the nearest clear space with a thin
 * red leader line back to the altitude.
 */
data class Label(
    val text: String,
    /** Where the text sits: [OrientedBox.x]/[OrientedBox.y] is the baseline origin. */
    val box: OrientedBox,
    val fontSize: Float,
    val altitude: PlannedAltitude,
    /** Leader line from the label to the altitude, when the label had to move away. */
    val leader: FloatArray? = null,
    /**
     * Drawn over the original number instead of beside it (minimums and notes, where there is no room):
     * the original is covered and the text squeezed by this horizontal scale to fit its width.
     */
    val replaces: Boolean = false,
    val horizontalScale: Float = 1f,
)

object Annotator {

    /** Helvetica-Bold digit advance, in ems. Both platforms draw labels in Helvetica-Bold. */
    const val DIGIT_EM = 0.556f
    private const val MIN_FONT = 6.5f
    private const val CLEAR = 0.02f
    private const val NEAR_INK = 0.12f

    /**
     * [recognised]: the chart's text came from text recognition, whose boxes can sit a little off the
     * printed numbers. A real text layer's boxes are exact and are used as they are: an FAA minimum's
     * "-2" or "/24" is set hard against it and must stay visible.
     */
    fun layout(plan: Plan, runs: List<TextRun>, page: ChartPage, raster: ChartRaster?, recognised: Boolean = false): List<Label> {
        val runBoxes = runs.map { it.box() }
        val labels = mutableListOf<Label>()

        val corrected = plan.altitudes.filter { it.corrected }
        // Minimums and notes: written in place of the original, which the review list keeps.
        for (a in corrected.filter { inPlace(it) }) {
            val text = a.correctedFt!!.toString()
            val found = a.found.box
            val size = found.ascent / 0.72f
            // Cover the digits as printed, not as the text layer or recognition placed them.
            val orig = raster?.takeIf { recognised }?.inkSpan(found, size)?.let { (s0, s1) ->
                found.copy(x = found.x + found.dirX * s0, y = found.y + found.dirY * s0, length = s1 - s0)
            }
            // A text layer's box runs to the last digit's advance, past its ink: in "1075/24" the
            // slash already starts there.
                ?: found.copy(length = found.length - 0.06f * size)
            val natural = text.length * DIGIT_EM * size
            // Never wider than the original: the "-" or "/" after a minimum must stay visible.
            val scale = minOf(1f, orig.length / natural)
            labels += Label(text, orig, size, a, replaces = true, horizontalScale = scale)
        }
        for (a in corrected.filterNot { inPlace(it) }) {
            val text = a.correctedFt!!.toString()
            val orig = a.found.box
            val size = maxOf(orig.ascent / 0.72f, MIN_FONT)
            // Every text run is an obstacle except the altitude itself; the rest of its own run
            // ("-3" after "10960", "on heading 300°" after "14000") still is.
            val textBoxes = runBoxes.flatMap { if (contains(it, orig)) around(it, orig) else listOf(it) }
            val length = text.length * DIGIT_EM * size
            fun box(x: Float, y: Float, ux: Float, uy: Float) = OrientedBox(x, y, ux, uy, length, 0.74f * size, 0.06f * size)

            // Text under a label is lost, so text and other labels are hard obstacles; a little line
            // work under the white patch is acceptable beside the altitude, none at all further away.
            fun hits(b: OrientedBox): Int {
                val bounds = b.bounds()
                if (bounds[0] < 1 || bounds[1] < 1 || bounds[2] > page.width - 1 || bounds[3] > page.height - 1) return 100
                val p = padded(b)
                return labels.count { p.intersects(it.box) || it.leader?.let { l -> crosses(p, l) } == true } +
                    (if (p.intersects(orig)) 1 else 0) +
                    textBoxes.count { p.intersects(it) }
            }
            fun ink(b: OrientedBox) = raster?.inkFraction(padded(b)) ?: 0f

            // 1. Beside the altitude, in its own direction.
            val ux = orig.dirX; val uy = orig.dirY
            val nx = -uy; val ny = ux
            val gapBelow = 0.45f * size // clears an underline
            val gapAbove = if (a.found.rule == ChartRaster.Rule.OVER || a.found.rule == ChartRaster.Rule.BOTH) 0.45f * size else 0.25f * size
            val gapSide = 0.4f * size
            fun beside(along: Float, up: Float) = box(orig.x + ux * along + nx * up, orig.y + uy * along + ny * up, ux, uy)
            val below = -(orig.descent + gapBelow + 0.74f * size)
            val above = orig.ascent + gapAbove + 0.06f * size
            val near = listOf(
                beside(0f, below), beside(0f, above),
                beside(orig.length + gapSide, 0f), beside(-(length + gapSide), 0f),
                beside(orig.length - length, below), beside(orig.length - length, above),
            )
            val bestNear = near.minBy { hits(it) * 10f + ink(it) }
            if (hits(bestNear) == 0 && ink(bestNear) <= NEAR_INK) { labels += Label(text, bestNear, size, a); continue }

            // 2. The nearest clear space, upright, with a leader line.
            val cx = orig.x + ux * orig.length / 2 + nx * orig.ascent / 2
            val cy = orig.y + uy * orig.length / 2 + ny * orig.ascent / 2
            var chosen: OrientedBox? = null
            search@ for (ring in 1..12) {
                val d = size * (1.0f + ring * 0.8f)
                for (k in 0 until 24) {
                    val t = (k * 15.0) * Math.PI / 180.0
                    val b = box(cx + d * cos(t).toFloat() - length / 2, cy + d * sin(t).toFloat() - 0.37f * size, 1f, 0f)
                    if (hits(b) == 0 && ink(b) <= CLEAR) {
                        val l = leader(b, orig)
                        if (textBoxes.none { crosses(it, l) }) { chosen = b; break@search }
                    }
                }
            }
            labels += if (chosen != null) Label(text, chosen, size, a, leader(chosen, orig)) else Label(text, bestNear, size, a)
        }
        return labels
    }

    private fun inPlace(a: PlannedAltitude) = a.role == Role.MINIMUM || a.found.inTable ||
        a.found.kind == dev.frostline.core.chart.AltitudeKind.NOTE || a.found.kind == dev.frostline.core.chart.AltitudeKind.EMERGENCY_SAFE

    /** From the label's nearest edge midpoint to the altitude's nearest edge midpoint. */
    private fun leader(label: OrientedBox, target: OrientedBox): FloatArray {
        fun mids(b: OrientedBox): List<Pair<Float, Float>> {
            val c = b.corners()
            return (0 until 4).map { i -> val p = c[i]; val q = c[(i + 1) % 4]; ((p.first + q.first) / 2) to ((p.second + q.second) / 2) }
        }
        var bestD = Float.MAX_VALUE
        var out = FloatArray(4)
        for (p in mids(label)) for (q in mids(target)) {
            val d = hypot(p.first - q.first, p.second - q.second)
            if (d < bestD) { bestD = d; out = floatArrayOf(p.first, p.second, q.first, q.second) }
        }
        return out
    }

    private fun crosses(b: OrientedBox, l: FloatArray): Boolean {
        // Sample along the leader (ends excluded: they touch the label and the altitude).
        for (i in 1..19) {
            val x = l[0] + (l[2] - l[0]) * i / 20f
            val y = l[1] + (l[3] - l[1]) * i / 20f
            val bb = b.bounds()
            if (x in bb[0]..bb[2] && y in bb[1]..bb[3]) return true
        }
        return false
    }

    private fun padded(b: OrientedBox) = b.copy(
        x = b.x - b.dirX * 0.6f, y = b.y - b.dirY * 0.6f, length = b.length + 1.2f, ascent = b.ascent + 0.6f, descent = b.descent + 0.6f,
    )

    /** The parts of [run] before and after [token], along the run's direction. */
    private fun around(run: OrientedBox, token: OrientedBox): List<OrientedBox> {
        val start = (token.x - run.x) * run.dirX + (token.y - run.y) * run.dirY
        val end = start + token.length
        val out = mutableListOf<OrientedBox>()
        if (start > 0.5f) out += run.copy(length = start - 0.3f)
        if (run.length - end > 0.5f) out += run.copy(x = run.x + run.dirX * (end + 0.3f), y = run.y + run.dirY * (end + 0.3f), length = run.length - end - 0.3f)
        return out
    }

    private fun contains(run: OrientedBox, token: OrientedBox): Boolean {
        val t = token.corners()[0]
        val r = run.bounds()
        return t.first >= r[0] - 0.5f && t.first <= r[2] + 0.5f && t.second >= r[1] - 0.5f && t.second <= r[3] + 0.5f
    }
}
