package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test

class BatchFileTest {
    @Test fun all223PartsAndEditsRoundTrip() {
        val pages = (1..223).map { page ->
            val ids = (1..120).associate { "p$page-$it" to "file:/private/$page/$it" }
            ExportPart(ids, ids.keys.joinToString("\n") { "[$it] 目錄/檔案" })
        }
        pages[1].text = pages[1].text.replace("目錄","修改")
        val output = java.io.ByteArrayOutputStream()
        writeQuestions(output, pages.map { it.text })
        val text = output.toString("UTF-8")
        assertEquals(26760, text.lineSequence().count { it.startsWith("[") })
        assertTrue(text.contains("[p2-1] 修改"))
        assertTrue(text.contains("[p223-120]"))
        assertFalse(text.contains("private"))
        val replies = "p1-1: first\np2-1: dup\np2-1: dup\np223-120: 最後\nother-1: wrong"
        assertEquals(mapOf("p1-1" to "first","p223-120" to "最後"),
            readReplies(replies.byteInputStream(), pages.flatMap { it.codes.keys }))
    }
}
