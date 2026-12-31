package org.dirtome.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class PreviewTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun boundedChildNames() {
        val summary=childSummary(listOf("/user/work/example.txt","a@example.org","password.txt")+(0..80).map { "demo_$it" })
        assertTrue("example.txt" in summary)
        for (x in listOf("/user","a@example","password","demo_80")) assertFalse(x in summary)
    }
    @Test fun textIsLimitedAndMasked() {
        val root=temp.newFolder().toPath()
        val path=root.resolve("readme.md")
        Files.writeString(path,"hello\nemail f@example.org\nphone 0912-345-678\nhidden")
        val preview=localPreview(root,path)!!
        assertTrue("hello" in preview)
        for(x in listOf("example.org","678","hidden")) assertFalse(x in preview)
        Files.writeString(path,"a".repeat(30000))
        assertTrue((localPreview(root,path)?.length ?: 0)<=4000)
    }
    @Test fun unsafeDataIsSkipped() {
        val root=temp.newFolder().toPath()
        for(name in listOf("credentials.txt",".env.txt","id_rsa.md","wallet.txt","data.pdf","a.bin","token.md","accounts.txt","password.txt")) {
            val p=Files.writeString(root.resolve(name),"secret")
            assertNull(localPreview(root,p))
        }
        val note=root.resolve("note.txt")
        for(text in listOf("a\u0000b","key\nAPI_KEY=secret","-----BEGIN PRIVATE KEY-----","Authorization: Bearer secret")) {
            Files.writeString(note,text)
            assertNull(localPreview(root,note))
        }
        val outside=Files.writeString(temp.newFolder().toPath().resolve("private.txt"),"private")
        assertNull(localPreview(root,outside))
        assertNull(localPreview(root,Files.createSymbolicLink(root.resolve("link.txt"),outside)))
        val link=Files.createSymbolicLink(root.resolve("folder"),outside.parent)
        assertNull(localPreview(root,link.resolve("private.txt")))
    }
}
