package dev.frostline.core.chart

/**
 * CENOR's Norwegian, Danish, Belgian and Dutch charts embed Arial as a CID font with no ToUnicode
 * map: each character is stored as its glyph number in the font, so a text extractor sees "%$5'8)266"
 * for BARDUFOSS and control characters for digits. Arial's glyphs follow the standard Macintosh
 * order (TrueType 'post' format 1: glyph 3 is space, 4 is "!", ... 131 is "°"), so a ToUnicode map
 * built from that order gives the text back exactly.
 */
object MacGlyphOrder {

    /** Glyphs 98 onwards, after the printable ASCII run that starts at glyph 3. */
    private const val EXTENDED =
        "ÄÅÇÉÑÖÜáàâäãåçéèêëíìîïñóòôöõúùûü†°¢£§•¶ß®©™´¨≠ÆØ∞±≤≥¥µ∂∑∏π∫ªºΩæø¿¡¬√ƒ≈∆«»… ÀÃÕŒœ–—“”‘’÷◊ÿŸ⁄¤‹›ﬁﬂ‡·‚„‰ÂÊÁËÈÍÎÏÌÓÔÒÚÛÙı" +
            "ˆ˜¯˘˙˚¸˝˛ˇŁłŠšŽž¦ÐðÝýÞþ−×¹²³½¼¾₣ĞğİŞşĆćČčđ"

    /** The character for glyph [gid], or null for glyphs outside the standard order. */
    fun char(gid: Int): Char? = when (gid) {
        in 3..97 -> (gid + 29).toChar()
        in 98 until 98 + EXTENDED.length -> EXTENDED[gid - 98]
        else -> null
    }

    /** A ToUnicode CMap mapping each two-byte code (Identity-H: code = CID = glyph) to its character. */
    fun toUnicodeCMap(): String = buildString {
        append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
        append("/CMapName /Frostline-MacGlyphOrder def\n/CMapType 2 def\n")
        append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        append("1 beginbfrange\n<0003> <0061> <0020>\nendbfrange\n")
        val extended = (98 until 98 + EXTENDED.length).toList()
        for (chunk in extended.chunked(100)) {
            append("${chunk.size} beginbfchar\n")
            for (g in chunk) append("<%04X> <%04X>\n".format(g, char(g)!!.code))
            append("endbfchar\n")
        }
        append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
    }

    /** Fonts that are stored this way: Arial and Tahoma, which share the Macintosh glyph order. */
    fun applies(baseFont: String): Boolean = baseFont.substringAfter('+').let { it.startsWith("Arial") || it.startsWith("Tahoma") }
}
