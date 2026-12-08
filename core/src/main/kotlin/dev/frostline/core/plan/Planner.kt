package dev.frostline.core.plan

import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.chart.ChartAltitude
import dev.frostline.core.chart.ChartReading
import dev.frostline.core.cifp.Approach
import dev.frostline.core.cifp.CodedAltitude
import dev.frostline.core.cifp.Msa
import dev.frostline.core.cifp.Segment
import dev.frostline.core.engine.CalcInput
import dev.frostline.core.engine.Calculation
import dev.frostline.core.engine.Calculator
import dev.frostline.core.engine.Method
import dev.frostline.core.rules.ApproachFacts
import dev.frostline.core.rules.Decision
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.Policy
import dev.frostline.core.rules.Rules
import dev.frostline.core.rules.Scope

/** Where an altitude on the chart belongs, as far as Frostline can tell. */
enum class Role(val label: String) {
    MINIMUM("Minimums"),
    INSIDE_FAF("Inside the FAF"),
    FINAL_APPROACH_FIX("Final approach fix"),
    INTERMEDIATE("Intermediate"),
    PROCEDURE_TURN("Procedure turn"),
    INITIAL("Initial approach"),
    MISSED("Missed approach"),
    MSA("Minimum safe altitude"),
    EMERGENCY_SAFE("Emergency safe altitude"),
    NOTE("Note"),
    /** On a chart without coded data (CENOR): an altitude read off the chart. */
    CHARTED("Chart altitude"),
    UNKNOWN("Not in coded data"),
}

/** The altimeter setting in use and the elevation of where it comes from. */
data class AltimeterSource(val name: String, val elevationFt: Int, val isRemote: Boolean)

data class PlanInput(
    val tempC: Int,
    val method: Method,
    val source: AltimeterSource,
    /** Apply the chart's remote altimeter note (raise DA/MDA) before correcting. */
    val applyRemoteNote: Boolean = false,
    /** User overrides for the Table 4.4 facts; null keeps Frostline's own finding. */
    val mountainousOverride: Boolean? = null,
    val highIntermediateOverride: Boolean? = null,
    /** The rule book: AFMAN for FAA charts, CENOR for CENOR charts (which always use the CENOR formula). */
    val rules: Rules = Rules.AFMAN,
)

data class PlannedAltitude(
    val found: ChartAltitude,
    val role: Role,
    /** The altitude that gets corrected: the charted one, or the DA/MDA raised by a remote altimeter note. */
    val baseFt: Int,
    /** Present when the altitude is corrected. */
    val calculation: Calculation?,
    /** Why it is or isn't corrected, in a sentence. */
    val why: String,
    /** AFMAN 11-202V3 para 4.51.5: tell ATC about corrections outside the final segment. */
    val adviseAtc: Boolean,
) {
    val corrected: Boolean get() = calculation != null && calculation.correctionFt > 0
    val correctedFt: Int? get() = calculation?.correctedFt
}

data class Plan(
    val input: PlanInput,
    val facts: ApproachFacts,
    val decision: Decision,
    val altitudes: List<PlannedAltitude>,
    val hasCodedData: Boolean,
    val warnings: List<String>,
)

/**
 * Puts it together for one approach chart: what the chart says, what the CIFP codes, what Table 4.4
 * requires, and the corrected value for each altitude that needs one.
 */
object Planner {

    fun plan(
        reading: ChartReading,
        approaches: List<Approach>,
        msas: List<Msa>,
        mountainous: Fact,
        input: PlanInput,
    ): Plan {
        val coded = approaches.flatMap { it.altitudes() }
        val hasCoded = approaches.isNotEmpty()
        val sourceElev = input.source.elevationFt

        val highIntermediate = when {
            !hasCoded -> Fact(null, "no coded data for this chart")
            else -> {
                val high = coded.filter { (it.segment == Segment.INTERMEDIATE || it.segment == Segment.PROCEDURE_TURN) && !it.isMaximum }
                    .maxByOrNull { it.feet }
                if (high == null) Fact(false, "CIFP: no procedure turn or intermediate altitude")
                else Fact(high.feet - sourceElev >= 3000,
                    "CIFP: ${high.segment.label.lowercase()} ${Calculator.ft(high.feet)} at ${high.fix} is ${Calculator.ft(high.feet - sourceElev)} ft above the source")
            }
        }
        val facts = ApproachFacts(
            mountainous = input.mountainousOverride?.let { Fact(it, "set by you") } ?: mountainous,
            highIntermediate = input.highIntermediateOverride?.let { Fact(it, "set by you") } ?: highIntermediate,
            snowflakeTempC = reading.snowflakeTempC,
        )
        val cenor = input.rules == Rules.CENOR
        val decision = if (cenor) Policy.decideCenor(input.tempC) else Policy.decide(input.tempC, facts)

        val msaValues = matchingMsas(reading, msas).flatMap { m -> m.sectors.map { it.altitudeFt } }.toSet() + reading.msaFt
        val warnings = mutableListOf<String>()
        if (!hasCoded && !cenor) warnings += "This chart has no FAA coded data (CIFP), so every altitude was read from the chart itself. Check the list against the chart."

        val note = reading.remoteAltimeter
        val planned = reading.altitudes.distinctBy { Triple(it.feet, it.box.x.toInt(), it.box.y.toInt()) }.map { a ->
            val role = roleOf(a, coded, msaValues).let { if (cenor && it == Role.UNKNOWN) Role.CHARTED else it }
            var base = a.feet
            if (input.applyRemoteNote && note != null) {
                when (a.kind) {
                    AltitudeKind.DECISION_ALTITUDE -> base = note.adjust(a.feet, true, a.minimumsLine) ?: a.feet
                    AltitudeKind.MINIMUM_DESCENT_ALTITUDE -> base = note.adjust(a.feet, false, a.minimumsLine) ?: a.feet
                    else -> {}
                }
            }
            val ta = reading.transitionAltitudeFt
            if (cenor && ta != null && base > ta && role != Role.MSA && role != Role.EMERGENCY_SAFE && role != Role.MINIMUM) {
                PlannedAltitude(a, role, base, null,
                    "Above the transition altitude (TA ${Calculator.ft(ta)}): CENOR corrects altitudes below the transition level.", false)
            } else plannedAltitude(a, role, base, coded, decision.scope, input)
        }
        return Plan(input, facts, decision, planned, hasCoded, warnings)
    }

    private fun plannedAltitude(a: ChartAltitude, role: Role, base: Int, coded: List<CodedAltitude>, scope: Scope, input: PlanInput): PlannedAltitude {
        val codedHere = coded.filter { it.feet == a.feet }
        // Coded data, when there is any for this value, outranks the bar read off the page.
        val isMaximum = role != Role.MINIMUM && (if (codedHere.isNotEmpty()) codedHere.all { it.isMaximum } else a.isCeiling)
        val height = base - input.source.elevationFt
        fun skip(why: String) = PlannedAltitude(a, role, base, null, why, false)

        if (isMaximum) return skip("An \"at or below\" ceiling: not corrected. Coordinate with ATC if you must fly it.")
        when (scope) {
            Scope.NONE -> return skip("No correction required at this temperature.")
            Scope.INSIDE_FAF_OR_BELOW_1000 -> {
                val inside = role == Role.MINIMUM || role == Role.INSIDE_FAF
                val low = height < 1000
                if (!inside && !low && role != Role.UNKNOWN && role != Role.NOTE) {
                    return skip("${role.label}, ${Calculator.ft(height)} ft above the source: not required at this temperature.")
                }
            }
            Scope.ALL -> {}
        }
        val cenor = input.rules == Rules.CENOR
        val method = if (cenor) Method.CENOR else input.method
        val calc = Calculator.calculate(CalcInput(input.tempC, input.source.elevationFt, base, method, isMinimum = role == Role.MINIMUM))
        val why = when {
            cenor -> "CENOR: all altitudes are corrected."
            scope == Scope.ALL -> "All altitudes are corrected."
            role == Role.MINIMUM || role == Role.INSIDE_FAF -> "Inside the FAF."
            height < 1000 -> "Less than 1000 ft above the altimeter source."
            else -> "Segment not known from coded data, so corrected to be safe."
        }
        // AFMAN 4.51.5: outside the final segment. CENOR: whenever a correction is applied.
        val advise = calc.correctionFt > 0 && role != Role.MINIMUM && (cenor || role != Role.INSIDE_FAF)
        return PlannedAltitude(a, role, base, calc, why, advise)
    }

    private fun roleOf(a: ChartAltitude, coded: List<CodedAltitude>, msaValues: Set<Int>): Role {
        when (a.kind) {
            AltitudeKind.DECISION_ALTITUDE, AltitudeKind.MINIMUM_DESCENT_ALTITUDE -> return Role.MINIMUM
            AltitudeKind.EMERGENCY_SAFE -> return Role.EMERGENCY_SAFE
            else -> {}
        }
        val matches = coded.filter { it.feet == a.feet }.map { it.segment }.toSet()
        // When one value is coded in several segments, take the most demanding one.
        val bySegment = listOf(
            Segment.FINAL to Role.INSIDE_FAF,
            Segment.FINAL_APPROACH_FIX to Role.FINAL_APPROACH_FIX,
            Segment.INTERMEDIATE to Role.INTERMEDIATE,
            Segment.PROCEDURE_TURN to Role.PROCEDURE_TURN,
            Segment.INITIAL to Role.INITIAL,
            Segment.MISSED to Role.MISSED,
        )
        if (a.kind == AltitudeKind.NOTE) {
            return if (Segment.MISSED in matches) Role.MISSED else Role.NOTE
        }
        bySegment.firstOrNull { it.first in matches }?.let { return it.second }
        if (a.feet in msaValues) return Role.MSA
        return Role.UNKNOWN
    }

    /** The CIFP MSAs this chart shows: those whose sector altitudes all appear on it. */
    private fun matchingMsas(reading: ChartReading, msas: List<Msa>): List<Msa> {
        val values = reading.altitudes.filter { it.kind == AltitudeKind.CHARTED }.map { it.feet }.toSet()
        return msas.filter { m -> m.sectors.all { it.altitudeFt in values } }
    }
}
