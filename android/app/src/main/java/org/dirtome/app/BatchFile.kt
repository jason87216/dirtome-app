package org.dirtome.app

import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

internal fun writeQuestions(output: OutputStream, pages: List<String>) {
    output.bufferedWriter(Charsets.UTF_8).use { writer ->
        pages.forEachIndexed { index, text ->
            if (index > 0) writer.write("\n\n")
            writer.write(text)
        }
    }
}

internal fun readReplies(input: InputStream, ids: List<String>, count: (Int) -> Unit = {}): Map<String,String> {
    val decoder = StandardCharsets.UTF_8.newDecoder()
    var lines = 0
    var remaining = 16 * 1024 * 1024
    val bounded = object : java.io.FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, minOf(len, remaining + 1))
            if (n > 0) {
                remaining -= n
                require(remaining >= 0)
            }
            return n
        }
    }
    return java.io.InputStreamReader(bounded, decoder).buffered().use { reader ->
        val rows = reader.lineSequence().mapIndexed { index, line ->
            require(line.length <= 64000)
            if (line.isNotBlank()) lines++
            if (index == 0) line.removePrefix("\uFEFF") else line
        }
        parseReplyLines(rows, ids).also { count(lines) }
    }
}

internal fun stageExport(file: java.io.File, pages: List<String>) {
    require(pages.any { it.isNotBlank() })
    writeQuestions(file.outputStream(), pages)
    check(file.length() > 0)
}

// Some document providers only implement "w". Never trust a successful close alone.
internal fun copyVerified(
    file: java.io.File,
    open: (String) -> OutputStream?,
    read: () -> InputStream?,
) {
    if (file.length() <= 0) throw java.io.IOException("Missing export")
    try {
        transferVerified(file, open, read, "wt")
    } catch (e: Exception) {
        if (e !is java.io.IOException && e !is IllegalArgumentException &&
            e !is UnsupportedOperationException) throw e
        transferVerified(file, open, read, "w")
    }
}

private fun transferVerified(
    file: java.io.File,
    open: (String) -> OutputStream?,
    read: () -> InputStream?,
    mode: String,
) {
    val expected = java.security.MessageDigest.getInstance("SHA-256")
    val actual = java.security.MessageDigest.getInstance("SHA-256")
    val out = open(mode) ?: throw java.io.IOException("Cannot open document")
    out.use { target ->
        java.security.DigestInputStream(file.inputStream(), expected).use { it.copyTo(target) }
        target.flush()
    }
    val input = read() ?: throw java.io.IOException("Cannot verify document")
    input.use {
        val buffer = ByteArray(32768)
        var total = 0L
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            total += n
            if (total > file.length()) throw java.io.IOException("Unexpected size")
            actual.update(buffer, 0, n)
        }
        if (total != file.length() || !expected.digest().contentEquals(actual.digest()))
            throw java.io.IOException("Incomplete document")
    }
}
