package dev.frostline.core.rules

import dev.frostline.core.engine.Calculator

/**
 * Which altitudes on an instrument approach get corrected: AFMAN 11-202V3 Table 4.4
 * (Cold Weather Altitude Corrections) and paragraphs 4.51–4.53.
 */
enum class Scope {
    /** Warmer than 0°C (and above any snowflake temperature): no correction required. */
    NONE,

    /** 0°C to −29°C on a typical approach: altitudes inside the FAF, and any below 1000 ft above the source. */
    INSIDE_FAF_OR_BELOW_1000,

    /** Everything on the approach, including MSA, missed approach, emergency safe altitude and DME arcs (note 2). */
    ALL,
}

/** A fact about the approach, and where it came from, so the screen can say why. */
data class Fact(val value: Boolean?, val source: String)

data class ApproachFacts(
    /** Approach is in a 14 CFR 95 designated mountainous area. */
    val mountainous: Fact,
    /** Procedure turn or intermediate approach altitude is 3000 ft or more above the altimeter source. */
    val highIntermediate: Fact,
    /** Snowflake (cold temperature airport) temperature printed on the chart, °C. */
    val snowflakeTempC: Int?,
)

data class Decision(val scope: Scope, val reasons: List<String>)

/** The rule book an approach is flown under. */
enum class Rules(val label: String) {
    /** AFMAN 11-202V3 Table 4.4, on FAA charts. */
    AFMAN("AFMAN 11-202V3 Table 4.4"),
    /** CENOR FLIP Vol 1, Altitude Correction, on CENOR charts. */
    CENOR("CENOR FLIP Altitude Correction"),
}

object Policy {

    /**
     * CENOR: at an aerodrome temperature of 0°C or colder, every procedure altitude below the
     * transition level, the MSA and the emergency safe altitude are corrected, and ATC is told.
     */
    fun decideCenor(tempC: Int): Decision {
        val t = Calculator.temp(tempC)
        if (tempC > 0) return Decision(Scope.NONE, listOf("$t is warmer than 0°C: CENOR requires no correction."))
        return Decision(Scope.ALL, listOf(
            "$t is 0°C or colder: correct every procedure altitude below the transition level, the MSA and the emergency safe altitude.",
            "Tell ATC the correction is applied, and the amount or the new altitude.",
        ))
    }

    fun decide(tempC: Int, facts: ApproachFacts): Decision {
        val t = Calculator.temp(tempC)
        facts.snowflakeTempC?.let { snow ->
            if (tempC <= snow) {
                return Decision(Scope.ALL, listOf("$t is at or below the chart's snowflake temperature (${Calculator.temp(snow)}): correct all altitudes."))
            }
        }
        if (tempC > 0) {
            return Decision(Scope.NONE, listOf("$t is warmer than 0°C: Table 4.4 requires no correction."))
        }
        if (tempC <= -30) {
            return Decision(Scope.ALL, listOf("$t is at or below −30°C: correct all altitudes."))
        }
        val reasons = mutableListOf<String>()
        if (facts.mountainous.value == true) reasons += "The approach is in a designated mountainous area (${facts.mountainous.source})."
        if (facts.highIntermediate.value == true) reasons += "A procedure turn or intermediate altitude is 3000 ft or more above the altimeter source (${facts.highIntermediate.source})."
        if (reasons.isNotEmpty()) return Decision(Scope.ALL, reasons + "Correct all altitudes.")

        val unknown = listOfNotNull(
            "whether the approach is in a mountainous area".takeIf { facts.mountainous.value == null },
            "the procedure turn and intermediate altitudes".takeIf { facts.highIntermediate.value == null },
        )
        if (unknown.isNotEmpty()) {
            return Decision(Scope.ALL, listOf(
                "Frostline could not confirm ${unknown.joinToString(" or ")}, so it corrects all altitudes, which always meets Table 4.4. " +
                    "Set it yourself to narrow this down."))
        }
        return Decision(Scope.INSIDE_FAF_OR_BELOW_1000, listOf(
            "$t on a typical approach: correct altitudes inside the FAF, and any altitude below 1000 ft above the altimeter source."))
    }
}
