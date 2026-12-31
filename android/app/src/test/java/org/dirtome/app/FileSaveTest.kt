package org.dirtome.app

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class FileSaveTest {
    @Test fun saveThroughWriteOnlyModeAndVerifyAllBytes() {
        val file = File.createTempFile("dt-file", ".txt")
        try {
            stageExport(file, List(223) { "第$it 批" })
            val dest = ByteArrayOutputStream()
            copyVerified(file, { mode -> require(mode == "w"); dest }, { dest.toByteArray().inputStream() })
            assertTrue(dest.toString("UTF-8").endsWith("第222 批"))
            for (bad in listOf(byteArrayOf(), byteArrayOf(12), ByteArray(dest.size()))) {
                assertThrows(java.io.IOException::class.java) {
                    copyVerified(file, { ByteArrayOutputStream() }, { bad.inputStream() })
                }
            }
        } finally { file.delete() }
    }
    @Test fun retryWhenProviderSilentlyDropsWrite() {
        val file = File.createTempFile("dt-file", ".txt")
        try {
            stageExport(file, listOf("payload"))
            val dest = ByteArrayOutputStream()
            copyVerified(file, { if (it == "wt") ByteArrayOutputStream() else dest },
                { dest.toByteArray().inputStream() })
            assertEquals("payload", dest.toString("UTF-8"))
        } finally { file.delete() }
    }
    @Test fun neverLaunchWithBlankContent() {
        val file = File.createTempFile("dt-file", ".txt")
        try {
            assertThrows(IllegalArgumentException::class.java) { stageExport(file, listOf(" ")) }
        } finally { file.delete() }
    }
}
