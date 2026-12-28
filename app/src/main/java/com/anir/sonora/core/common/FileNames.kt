package com.anir.sonora.core.common

/** File name (without extension) that is legal on shared storage; capped by UTF-8 bytes for Arabic titles. */
fun safeFileName(artist: String, title: String): String {
    val raw = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" - ")
    val cleaned = raw.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().trim('.')
    val out = StringBuilder()
    var bytes = 0
    var i = 0
    while (i < cleaned.length) {
        val point = cleaned.codePointAt(i)
        val chunk = String(Character.toChars(point))
        bytes += chunk.toByteArray().size
        if (bytes > 180) break
        out.append(chunk)
        i += Character.charCount(point)
    }
    return out.toString().trim().ifEmpty { "audio" }
}
