package org.dirtome.app

import android.net.Uri
import android.provider.DocumentsContract
import android.os.Environment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BrowserTest {
    private val browser=Browser(RuntimeEnvironment.getApplication())
    private fun tree(id:String)=DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents",id)

    @Test fun sameLocationAcrossGrants() {
        val folder=browser.tree(tree("primary:DCIM"))
        val root=browser.internal()
        assertEquals(root.id+"/DCIM",folder.id)
        assertNotEquals(folder.id,browser.tree(tree("1234-5678:DCIM")).id)
        assertEquals("red",browser.describe(folder).light)
    }
    @Test fun rejectTraversal() {
        for (id in listOf("primary:DCIM/../Download","primary:/dir","primary:a//b","primary:./x")) {
            assertThrows(IllegalArgumentException::class.java) { browser.tree(tree(id)) }
        }
    }
    @Test fun rejectRemote() {
        assertThrows(SecurityException::class.java) { browser.tree(Uri.parse("content://cloud.example/tree/primary%3ADCIM")) }
    }
}
