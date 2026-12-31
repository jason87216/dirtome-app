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
