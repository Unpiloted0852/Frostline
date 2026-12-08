package dev.frostline.data

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.frostline.core.chart.CenorPlates
import dev.frostline.core.chart.TextRuns
import dev.frostline.pdf.AndroidPdf
import dev.frostline.core.cifp.Cycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** One CENOR FLIP volume of instrument procedures. */
data class CenorVolume(val id: String, val countries: String, val approxMb: Int)

/** What is on the phone: the edition, which volumes, and the dates printed on their covers. */
data class CenorInstalled(val edition: String, val volumes: Set<String>, val validity: String?)

/**
 * CENOR FLIP instrument procedures, as the German Military AIS publishes them: three volumes, a new
 * edition every eight weeks. Each volume is downloaded once, its approach charts found and saved as
 * one small PDF each, and the volume itself deleted.
 *
 * Volume 1's lettering is text (in fonts the reader repairs); volumes 2 and 3 draw it as outlines,
 * so their title blocks are read with text recognition.
 */
class CenorData(context: Context) {

    companion object {
        val VOLUMES = listOf(
            CenorVolume("I", "Belgium, Denmark, Netherlands, Norway", 62),
            CenorVolume("II", "Germany", 35),
            CenorVolume("III", "Czech Republic, Poland", 14),
        )
        private const val LISTING = "https://aip.dfs.de/MilAIP/scripts/getAmdtData.php?amdt=0"
        private fun volumeUrl(volume: String, edition: String) =
            "https://aip.dfs.de/MilAIP/scripts/getItem.php?amdt=0&content=ET_CENOR_VOL_${volume}_${edition}_en.pdf"

        private val COUNTRIES = mapOf(
            "EB" to "Belgium", "EH" to "Netherlands", "EK" to "Denmark", "EN" to "Norway",
            "ED" to "Germany", "ET" to "Germany", "EP" to "Poland", "LK" to "Czech Republic",
        )
        fun country(icao: String) = COUNTRIES[icao.take(2)] ?: ""

        /** An edition is named for the AIRAC cycle it takes effect on: "2612" is 26 Nov 2026. */
        fun effective(edition: String): LocalDate? = Cycle.of(edition)?.effective

        private val COVER_DATE = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM yyyy").toFormatter(Locale.US)

        /**
         * The last day [i] is in force: the end of the validity printed on its cover
         * ("26 NOV 2026 - 20 JAN 2027"), or else the day before the next edition (every eight weeks).
         */
        fun lastDay(i: CenorInstalled): LocalDate? =
            i.validity?.substringAfterLast('-')?.trim()?.let { runCatching { LocalDate.parse(it.replace(Regex("""\s+"""), " "), COVER_DATE) }.getOrNull() }
                ?: effective(i.edition)?.plusDays(55)

        fun isExpired(i: CenorInstalled, today: LocalDate = LocalDate.now()) = lastDay(i)?.isBefore(today) ?: false

        /** One download at a time, whether the person started it or the background update did. */
        private val lock = Mutex()
    }

    private val root = File(context.filesDir, "cenor").apply { mkdirs() }
    private val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()

    private fun dir(edition: String) = File(root, edition)
    private fun indexFile(edition: String) = File(dir(edition), "plates.tsv")
    private fun metaFile(edition: String) = File(dir(edition), "edition.txt")
    fun plateFile(edition: String, chart: ChartEntry) = File(dir(edition), "plates/${chart.pdf}")

    /** The edition the DFS lists as current ("2612"), from its publication page. */
    suspend fun currentEdition(): String = withContext(Dispatchers.IO) {
        val html = http.newCall(Request.Builder().url(LISTING).build()).execute().use {
            if (!it.isSuccessful) error("DFS server: HTTP ${it.code}")
            it.body?.string() ?: ""
        }
        Regex("""ET_CENOR_VOL_I_(\d{4})_en\.pdf""").find(html)?.groupValues?.get(1)
            ?: error("The DFS page doesn't list a CENOR edition right now")
    }

    private fun meta(edition: String): CenorInstalled? {
        if (!indexFile(edition).exists() || !metaFile(edition).exists()) return null
        val meta = metaFile(edition).readLines()
        return CenorInstalled(edition, meta.firstOrNull()?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty(), meta.getOrNull(1)?.ifBlank { null })
    }

    /** Every edition on the phone, oldest first. */
    fun editions(): List<CenorInstalled> =
        root.listFiles()?.filter { it.isDirectory }?.mapNotNull { meta(it.name) }?.sortedBy { it.edition }.orEmpty()

    /**
     * The edition in force: the newest one on the phone that has taken effect. One downloaded ahead
     * of its date waits (see [upcoming]); if that's all there is, it's used rather than nothing.
     */
    fun installed(today: LocalDate = LocalDate.now()): CenorInstalled? {
        val all = editions().ifEmpty { return null }
        return all.lastOrNull { e -> effective(e.edition)?.let { !it.isAfter(today) } ?: true } ?: all.first()
    }

    /** An edition downloaded ahead of the one in force, waiting for its effective date. */
    fun upcoming(today: LocalDate = LocalDate.now()): CenorInstalled? {
        val now = installed(today) ?: return null
        return editions().lastOrNull { it.edition > now.edition && it.volumes.isNotEmpty() }
    }

    /**
     * Downloads [volumes] of [edition] and indexes their approach charts. Volumes already on the
     * phone for this edition are kept; other editions are removed once this one is in.
     */
    suspend fun install(edition: String, volumes: Set<String>, progress: (String, Float) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock { installLocked(edition, volumes, progress) }
    }

    private suspend fun installLocked(edition: String, volumes: Set<String>, progress: (String, Float) -> Unit) {
        val d = dir(edition).apply { mkdirs() }
        val have = meta(edition)
        val lines = if (have != null) indexFile(edition).readLines().toMutableList() else mutableListOf()
        val done = have?.volumes.orEmpty().toMutableSet()
        var validity = have?.validity
        for (v in volumes.sorted()) {
            if (v in done) continue
            val name = "Volume ${roman(v)}"
            val file = File(d, "vol_$v.pdf")
            download(volumeUrl(v, edition), file) { progress("$name: downloading", it) }
            lines.removeAll { it.split('\t').getOrNull(5) == v }
            val (plates, cover) = index(file, v, File(d, "plates")) { progress("$name: finding approach charts", it) }
            lines += plates
            if (cover != null) validity = cover
            file.delete()
            done += v
            write(edition, lines, done, validity)
        }
        write(edition, lines, done, validity)
        // Older editions go once a newer one is in force; the one in force stays while a new one waits.
        val inForce = installed()?.edition ?: edition
        root.listFiles()?.filter { it.isDirectory && it.name < inForce }?.forEach { it.deleteRecursively() }
        airportsCache = null
    }

    /**
     * For the background update: downloads the DFS's current edition with the volumes in use, if it
     * isn't on the phone yet. Returns the edition fetched, or null if there was nothing to do.
     */
    suspend fun updateIfNew(): String? {
        val now = installed() ?: return null
        val volumes = now.volumes.ifEmpty { return null }
        val current = currentEdition()
        if (current <= now.edition) return null
        if (meta(current)?.volumes?.containsAll(volumes) == true) return null
        install(current, volumes) { _, _ -> }
        return current
    }

    /** Each installed volume's approach charts: how many, and the space they take in bytes. */
    fun volumeStorage(): Map<String, Pair<Int, Long>> {
        val have = installed() ?: return emptyMap()
        val lines = indexFile(have.edition).readLines().map { it.split('\t') }.filter { it.size >= 6 && it[0] == "P" }
        return have.volumes.associateWith { v ->
            val files = lines.filter { it[5] == v }.map { File(dir(have.edition), "plates/${it[4]}") }
            files.size to files.sumOf { it.length() }
        }
    }

    /** Deletes every CENOR edition and volume. */
    fun removeAll() {
        root.listFiles()?.forEach { it.deleteRecursively() }
        airportsCache = null
    }

    /** Removes one volume's charts. */
    fun remove(volume: String) {
        // From every edition, so a new one waiting for its date doesn't bring the volume back.
        for (have in editions()) {
            val lines = indexFile(have.edition).readLines()
            lines.filter { it.split('\t').getOrNull(5) == volume }.forEach { l ->
                File(dir(have.edition), "plates/${l.split('\t')[4]}").delete()
            }
            write(have.edition, lines.filter { it.split('\t').getOrNull(5) != volume }, have.volumes - volume, have.validity)
        }
        airportsCache = null
    }

    private fun write(edition: String, lines: List<String>, volumes: Set<String>, validity: String?) {
        val idx = indexFile(edition)
        File(idx.path + ".part").apply { writeText(lines.joinToString("\n", postfix = "\n")) }.renameTo(idx)
        metaFile(edition).writeText(volumes.sorted().joinToString(",") + "\n" + (validity ?: "") + "\n")
    }

    private fun roman(v: String) = when (v) { "I" -> "1"; "II" -> "2"; "III" -> "3"; else -> v }

    private suspend fun download(url: String, out: File, progress: (Float) -> Unit) {
        val tmp = File(out.path + ".part")
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error("DFS server: HTTP ${r.code}")
            val body = r.body ?: error("Empty response from the DFS")
            val length = body.contentLength()
            val head = ByteArray(5)
            body.byteStream().use { input ->
                tmp.outputStream().buffered(1 shl 16).use { o ->
                    val buf = ByteArray(1 shl 16)
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (total < 5) System.arraycopy(buf, 0, head, total.toInt(), minOf(n, 5 - total.toInt()))
                        o.write(buf, 0, n)
                        total += n
                        if (length > 0) progress(total.toFloat() / length)
                    }
                }
            }
            if (String(head) != "%PDF-") { tmp.delete(); error("The DFS didn't send a PDF; this edition may have been replaced. Try again.") }
        }
        tmp.renameTo(out)
    }

    /**
     * Finds the instrument approach charts in a volume, saves each as its own PDF in [platesDir] and
     * returns their index lines, plus the validity printed on the cover.
     */
    private suspend fun index(volume: File, v: String, platesDir: File, progress: (Float) -> Unit): Pair<List<String>, String?> {
        platesDir.mkdirs()
        val lines = mutableListOf<String>()
        var validity: String? = null
        PDDocument.load(volume, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            ParcelFileDescriptor.open(volume, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val n = doc.numberOfPages
                    for (i in 0 until n) {
                        coroutineContext.ensureActive()
                        progress(i.toFloat() / n)
                        var page = AndroidPdf.readPage(doc, i)
                        if (i < 3 && validity == null) {
                            val text = TextRuns.build(page).joinToString(" ") { it.text }
                            validity = Regex("""(?i)EFFECTIVE\s+(\d{1,2}\s+[A-Z]{3}\s+\d{4}\s*[-–]\s*\d{1,2}\s+[A-Z]{3}\s+\d{4})""").find(text)?.groupValues?.get(1)
                        }
                        val ocr = page.glyphs.count { it.text.isNotBlank() } < 300
                        if (ocr) {
                            // Lettering drawn as outlines: read it off the pixels.
                            val bmp = AndroidPdf.renderPage(renderer, i, 2f)
                            page = AndroidPdf.ocr(bmp, page.copy(glyphs = emptyList()), 2f)
                            bmp.recycle()
                        }
                        val plate = (if (ocr) CenorPlates.describeRecognised(page) else CenorPlates.describe(page)) ?: continue
                        val name = "V${v}_${"%03d".format(i + 1)}.pdf"
                        PDDocument().use { out ->
                            out.importPage(doc.getPage(i))
                            out.save(File(platesDir, name))
                        }
                        lines += listOf("P", plate.icao, plate.airport, plate.title, name, v,
                            plate.elevationFt?.toString() ?: "", plate.elevations.joinToString(",")).joinToString("\t")
                    }
                }
            }
        }
        return lines to validity
    }

    /** A plate's printed field elevation and other elevations, from the index. */
    fun plateInfo(edition: String, chart: ChartEntry): Pair<Int?, Set<Int>> {
        val all = indexFile(edition).readLines().map { it.split('\t') }
        val l = all.firstOrNull { it.getOrNull(4) == chart.pdf } ?: return null to emptySet()
        // Where recognition missed this plate's "AD ELEV", the airport's other plates print it.
        val elevation = l.getOrNull(6)?.toIntOrNull()
            ?: all.filter { it.getOrNull(1) == l[1] }.mapNotNull { it.getOrNull(6)?.toIntOrNull() }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        return elevation to (l.getOrNull(7) ?: "").split(',').mapNotNull { it.toIntOrNull() }.toSet()
    }

    private var airportsCache: Pair<String, List<AirportEntry>>? = null

    /** Airports with approach charts in the installed volumes, by ICAO ident. */
    fun airports(edition: String): List<AirportEntry> {
        airportsCache?.let { if (it.first == edition) return it.second }
        val f = indexFile(edition)
        if (!f.exists()) return emptyList()
        val list = f.readLines().map { it.split('\t') }.filter { it.size >= 6 && it[0] == "P" }
            .groupBy { it[1] }
            .map { (icao, ps) ->
                AirportEntry(
                    faaId = "", icao = icao, name = ps.groupingBy { it[2] }.eachCount().maxBy { it.value }.key, city = "", state = country(icao), military = false,
                    charts = ps.map { ChartEntry(it[3], it[4]) }.sortedBy { it.name },
                )
            }
            .sortedBy { it.icao }
        airportsCache = edition to list
        return list
    }
}
