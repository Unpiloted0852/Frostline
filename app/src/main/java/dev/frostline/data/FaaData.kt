package dev.frostline.data

import android.content.Context
import android.util.Xml
import dev.frostline.core.cifp.Airport
import dev.frostline.core.cifp.CifpParser
import dev.frostline.core.cifp.Cycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** An airport with instrument approach charts in the d-TPP. */
data class AirportEntry(
    val faaId: String,
    val icao: String,
    val name: String,
    val city: String,
    val state: String,
    val military: Boolean,
    val charts: List<ChartEntry>,
) {
    val ident get() = icao.ifBlank { faaId }
}

data class ChartEntry(val name: String, val pdf: String)

/** What an FAA cycle takes on the phone, in bytes. */
data class FaaStorage(val dataBytes: Long, val charts: Int, val chartBytes: Long)

/**
 * The FAA data Frostline works from, one 28-day cycle at a time, kept in app storage:
 *  - the CIFP (coded procedures), filtered to airports, runways, approaches and MSAs, with an index
 *    so one airport can be read without loading the file;
 *  - the d-TPP index of approach charts (from the cycle's metafile);
 *  - chart PDFs, fetched when first opened.
 */
class FaaData(context: Context) {

    private val root = File(context.filesDir, "faa").apply { mkdirs() }
    private val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()

    fun currentCycle(today: LocalDate = LocalDate.now()) = Cycle.on(today)

    private fun dir(c: Cycle) = File(root, c.ident)
    private fun cifpFile(c: Cycle) = File(dir(c), "cifp.txt")
    private fun cifpIndexFile(c: Cycle) = File(dir(c), "cifp.idx")
    private fun tppFile(c: Cycle) = File(dir(c), "tpp.tsv")

    /** The newest cycle that is fully downloaded, if any. */
    fun installedCycle(): Cycle? {
        val now = currentCycle()
        return listOf(now.next(), now, Cycle(now.effective.minusDays(28)))
            .firstOrNull { tppFile(it).exists() && cifpIndexFile(it).exists() }
    }

    fun isInstalled(c: Cycle) = tppFile(c).exists() && cifpIndexFile(c).exists()

    /** Space used by the cycle's procedure data, and by the charts saved as they were opened. */
    fun storage(c: Cycle): FaaStorage {
        val charts = File(dir(c), "charts").listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".PDF", true) }
        val data = dir(c).walkTopDown().filter { it.isFile }.sumOf { it.length() } - charts.sumOf { it.length() }
        return FaaStorage(data, charts.size, charts.sumOf { it.length() })
    }

    /** Deletes the saved chart PDFs; they are fetched again when next opened. */
    fun deleteCharts() {
        root.listFiles()?.forEach { File(it, "charts").deleteRecursively() }
    }

    /** Deletes every cycle: procedures, chart list and saved charts. */
    fun deleteAll() {
        root.listFiles()?.forEach { it.deleteRecursively() }
        airportsCache = null
    }

    /**
     * Downloads and indexes a cycle. [progress] gets a phase name and 0..1.
     * Older cycles are removed afterwards.
     */
    suspend fun install(c: Cycle, progress: (String, Float) -> Unit) = withContext(Dispatchers.IO) {
        val d = dir(c).apply { mkdirs() }
        progress("Coded procedures (CIFP)", 0f)
        download(c.cifpUrl) { input, length -> indexCifp(ZipInputStream(input), c, length) { progress("Coded procedures (CIFP)", it) } }
        progress("Chart index (d-TPP)", 0f)
        download(c.metafileUrl) { input, length -> indexTpp(CountingStream(input) { progress("Chart index (d-TPP)", if (length > 0) it.toFloat() / length else 0f) }, c) }
        root.listFiles()?.filter { it.isDirectory && it.name != c.ident && it.name != c.next().ident && it.name < c.ident }?.forEach { it.deleteRecursively() }
        airportsCache = null
        check(isInstalled(c)) { "Download incomplete" }
        d
    }

    private fun <T> download(url: String, body: (InputStream, Long) -> T): T {
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (!it.isSuccessful) error("FAA server: HTTP ${it.code} for $url")
            val b = it.body ?: error("Empty response from $url")
            return body(b.byteStream(), b.contentLength())
        }
    }

    // --- CIFP ---------------------------------------------------------------------------------------

    private fun indexCifp(zip: ZipInputStream, c: Cycle, zipLength: Long, progress: (Float) -> Unit) {
        val out = cifpFile(c)
        val tmp = File(out.path + ".part")
        val index = StringBuilder()
        var entry = zip.nextEntry
        while (entry != null && !entry.name.startsWith("FAACIFP")) entry = zip.nextEntry
        checkNotNull(entry) { "No FAACIFP file in the CIFP download" }
        val total = entry.size.takeIf { it > 0 } ?: 53_000_000L
        tmp.outputStream().buffered(1 shl 16).use { w ->
            var offset = 0L
            var current: String? = null
            var start = 0L
            var read = 0L
            val reader = zip.bufferedReader(Charsets.ISO_8859_1)
            for (line in reader.lineSequence()) {
                read += line.length + 1
                if (read % 2_000_000 < 140) progress((read.toFloat() / total).coerceAtMost(1f))
                if (!CifpParser.isAirportLine(line)) continue
                if (line.length < 13 || line[12] !in "AGFS") continue
                val icao = CifpParser.airportIdent(line)
                if (icao != current) {
                    if (current != null) index.append(current).append('\t').append(start).append('\t').append(offset - start).append('\n')
                    current = icao; start = offset
                }
                val bytes = (line + "\n").toByteArray(Charsets.ISO_8859_1)
                w.write(bytes)
                offset += bytes.size
            }
            if (current != null) index.append(current).append('\t').append(start).append('\t').append(offset - start).append('\n')
        }
        tmp.renameTo(out)
        cifpIndexFile(c).writeText(index.toString())
        cifpIndexCache = null
    }

    private var cifpIndexCache: Pair<String, Map<String, List<LongArray>>>? = null

    private fun cifpIndex(c: Cycle): Map<String, List<LongArray>> {
        cifpIndexCache?.let { if (it.first == c.ident) return it.second }
        val map = HashMap<String, MutableList<LongArray>>()
        cifpIndexFile(c).forEachLine { l ->
            val p = l.split('\t')
            if (p.size == 3) map.getOrPut(p[0]) { mutableListOf() } += longArrayOf(p[1].toLong(), p[2].toLong())
        }
        cifpIndexCache = c.ident to map
        return map
    }

    /** The coded data for one airport (by ICAO ident), or null if the CIFP has none. */
    suspend fun cifpAirport(c: Cycle, icao: String): Airport? = withContext(Dispatchers.IO) {
        val ranges = cifpIndex(c)[icao.uppercase()] ?: return@withContext null
        val lines = mutableListOf<String>()
        RandomAccessFile(cifpFile(c), "r").use { f ->
            for (r in ranges) {
                val buf = ByteArray(r[1].toInt())
                f.seek(r[0]); f.readFully(buf)
                lines += String(buf, Charsets.ISO_8859_1).split('\n').filter { it.isNotEmpty() }
            }
        }
        CifpParser.parseAirport(lines)
    }

    // --- d-TPP --------------------------------------------------------------------------------------

    private fun indexTpp(input: InputStream, c: Cycle) {
        val parser = Xml.newPullParser()
        parser.setInput(input, null)
        val out = StringBuilder()
        var state = ""; var city = ""
        var airport: Array<String>? = null
        val charts = mutableListOf<String>()
        var field: String? = null
        var code = ""; var name = ""; var pdf = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "state_code" -> state = parser.getAttributeValue(null, "ID") ?: ""
                    "city_name" -> city = parser.getAttributeValue(null, "ID") ?: ""
                    "airport_name" -> {
                        airport = arrayOf(
                            parser.getAttributeValue(null, "apt_ident") ?: "",
                            parser.getAttributeValue(null, "icao_ident") ?: "",
                            parser.getAttributeValue(null, "ID") ?: "",
                            city, state,
                            if (parser.getAttributeValue(null, "military") == "M") "M" else "",
                        )
                        charts.clear()
                    }
                    "record" -> { code = ""; name = ""; pdf = "" }
                    "chart_code", "chart_name", "pdf_name" -> field = parser.name
                }
                XmlPullParser.TEXT -> when (field) {
                    "chart_code" -> code += parser.text
                    "chart_name" -> name += parser.text
                    "pdf_name" -> pdf += parser.text
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "chart_code", "chart_name", "pdf_name" -> field = null
                    "record" -> if (code.trim() == "IAP" && pdf.isNotBlank()) charts += "C\t${name.trim()}\t${pdf.trim()}"
                    "airport_name" -> {
                        val a = airport
                        if (a != null && charts.isNotEmpty()) {
                            out.append("A\t").append(a.joinToString("\t")).append('\n')
                            charts.forEach { out.append(it).append('\n') }
                        }
                        airport = null
                    }
                }
            }
        }
        val f = tppFile(c)
        File(f.path + ".part").apply { writeText(out.toString()) }.renameTo(f)
    }

    private var airportsCache: Pair<String, List<AirportEntry>>? = null

    fun airports(c: Cycle): List<AirportEntry> {
        airportsCache?.let { if (it.first == c.ident) return it.second }
        val list = mutableListOf<AirportEntry>()
        var cur: Array<String>? = null
        val charts = mutableListOf<ChartEntry>()
        fun flush() { cur?.let { a -> list += AirportEntry(a[0], a[1], a[2], a[3], a[4], a[5] == "M", charts.toList()) }; charts.clear() }
        tppFile(c).forEachLine { l ->
            val p = l.split('\t')
            when (p[0]) {
                "A" -> { flush(); cur = p.drop(1).toTypedArray() }
                "C" -> charts += ChartEntry(p[1], p[2])
            }
        }
        flush()
        airportsCache = c.ident to list
        return list
    }

    /** The chart PDF, from storage or the FAA. */
    suspend fun chart(c: Cycle, entry: ChartEntry): File = withContext(Dispatchers.IO) {
        val f = File(dir(c), "charts/${entry.pdf}")
        if (f.exists() && f.length() > 0) return@withContext f
        f.parentFile?.mkdirs()
        download(c.chartUrl(entry.pdf)) { input, _ ->
            val tmp = File(f.path + ".part")
            tmp.outputStream().use { input.copyTo(it) }
            tmp.renameTo(f)
        }
        f
    }

    private class CountingStream(private val inner: InputStream, private val onRead: (Long) -> Unit) : InputStream() {
        private var count = 0L
        private var lastReport = 0L
        private fun tick(n: Long) {
            count += n
            if (count - lastReport > 256_000) { lastReport = count; onRead(count) }
        }
        override fun read(): Int = inner.read().also { if (it >= 0) tick(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) tick(it.toLong()) }
        override fun close() = inner.close()
    }
}
