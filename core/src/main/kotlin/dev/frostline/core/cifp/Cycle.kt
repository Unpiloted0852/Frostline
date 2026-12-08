package dev.frostline.core.cifp

import java.time.LocalDate

/**
 * The FAA's 28-day chart cycle (AIRAC). Cycle 2601 took effect on 22 January 2026; every cycle
 * after is 28 days later, numbered YYNN within the year its effective date falls in.
 */
data class Cycle(val effective: LocalDate) {
    val expires: LocalDate get() = effective.plusDays(28)

    /** "2612": the d-TPP folder name. */
    val ident: String
        get() {
            var first = effective
            while (first.minusDays(28).year == effective.year) first = first.minusDays(28)
            val n = ((effective.toEpochDay() - first.toEpochDay()) / 28 + 1).toInt()
            return "%02d%02d".format(effective.year % 100, n)
        }

    /** "261126": the date in the CIFP file name. */
    val cifpDate: String get() = "%02d%02d%02d".format(effective.year % 100, effective.monthValue, effective.dayOfMonth)

    val tppBase: String get() = "https://aeronav.faa.gov/d-tpp/$ident/"
    val metafileUrl: String get() = "${tppBase}xml_data/d-tpp_Metafile.xml"
    val cifpUrl: String get() = "https://aeronav.faa.gov/Upload_313-d/cifp/CIFP_$cifpDate.zip"
    fun chartUrl(pdfName: String) = tppBase + pdfName

    fun next() = Cycle(effective.plusDays(28))

    companion object {
        private val EPOCH = LocalDate.of(2026, 1, 22)

        /** The cycle named [ident] ("2612"), or null if it isn't one. */
        fun of(ident: String): Cycle? {
            if (!Regex("""\d{4}""").matches(ident)) return null
            val year = 2000 + ident.take(2).toInt()
            val n = ident.drop(2).toInt()
            var first = on(LocalDate.of(year, 1, 1))
            if (first.effective.year < year) first = first.next()
            val c = Cycle(first.effective.plusDays(28L * (n - 1)))
            return c.takeIf { it.ident == ident }
        }

        /** The cycle in effect on [date] (charts change at 0901Z on the effective date; a day's precision is enough here). */
        fun on(date: LocalDate): Cycle {
            val days = date.toEpochDay() - EPOCH.toEpochDay()
            val n = Math.floorDiv(days, 28L)
            return Cycle(EPOCH.plusDays(28 * n))
        }
    }
}
