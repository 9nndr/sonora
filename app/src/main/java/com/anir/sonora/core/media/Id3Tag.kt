package com.anir.sonora.core.media

import java.io.ByteArrayOutputStream

/** ID3v2.3 header with title, artist and front cover, written ahead of the MP3 frames. */
object Id3Tag {
    fun build(title: String, artist: String, coverJpeg: ByteArray?): ByteArray {
        val frames = ByteArrayOutputStream()
        if (title.isNotBlank()) frames.frame("TIT2", text(title))
        if (artist.isNotBlank()) frames.frame("TPE1", text(artist))
        if (coverJpeg != null && coverJpeg.isNotEmpty()) {
            val body = ByteArrayOutputStream()
            body.write(0)
            body.write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
            body.write(0)
            body.write(3) // front cover
            body.write(0) // empty description
            body.write(coverJpeg)
            frames.frame("APIC", body.toByteArray())
        }
        val size = frames.size()
        val tag = ByteArrayOutputStream()
        tag.write("ID3".toByteArray(Charsets.ISO_8859_1))
        tag.write(byteArrayOf(3, 0, 0))
        // Tag size is syncsafe: 7 bits per byte.
        for (shift in intArrayOf(21, 14, 7, 0)) tag.write((size shr shift) and 0x7F)
        frames.writeTo(tag)
        return tag.toByteArray()
    }

    // Encoding 1 = UTF-16 with BOM, needed for Arabic and other non-Latin names.
    private fun text(value: String): ByteArray =
        byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + value.toByteArray(Charsets.UTF_16LE)

    private fun ByteArrayOutputStream.frame(id: String, body: ByteArray) {
        write(id.toByteArray(Charsets.ISO_8859_1))
        for (shift in intArrayOf(24, 16, 8, 0)) write((body.size shr shift) and 0xFF)
        write(0)
        write(0)
        write(body)
    }
}
