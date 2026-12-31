package org.dirtome.core

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ReviewTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun truncateOnlyIncompleteTail() {
        val root=temp.newFolder().toPath()
        val f=root.resolve("notes.txt")
        for (c in listOf("中","🙂")) for (n in 0..3) {
            Files.writeString(f,"x".repeat(n)+c.repeat(20000))
            assertTrue(localPreview(root,f)!!.startsWith("x".repeat(n)+c))
        }
        Files.write(f, byteArrayOf(65,0xe4.toByte()))
        assertNull(localPreview(root,f))
        Files.write(f,byteArrayOf(65,0xe4.toByte(),66))
        assertNull(localPreview(root,f))
    }
    @Test fun guardIsStricterThanDisplay() {
        val data="""{"schema":1,"revision":1,"platform":"android","locale":"zh-TW","rules":[
        {"id":"test.conditional","applies_to":"subtree","match":{"paths":["{InternalStorage}/folder"],"self_contains":["flag"]},
        "facts":{"required_by":"system","user_data":"unknown","recovery":"unknown"}}]}"""
        val bytes=ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(data.toByteArray()) }
        val engine=Rules.load(bytes.toByteArray().inputStream(),"/disk")
        val path="/disk/folder/movie.mp4"
        assertEquals("NO_RULE",engine.evaluate(path).reason)
        assertNull(engine.forMutation(path))
        assertEquals("NO_RULE",engine.forMutation(path){ emptySet() }?.reason)
        assertEquals("INHERITED_RED_SUBTREE",engine.forMutation(path){ setOf("flag") }?.reason)
    }
}
