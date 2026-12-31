package org.dirtome.app

import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ExportDeliveryTest {
    @Test fun attachmentCanBeReadFromContentUri() {
        val context = RuntimeEnvironment.getApplication()
        val pages = List(223) { "第 $it 批" }
        val file = stagedAttachment(context, pages)
        val intent = shareAttachment(context, file)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        val uri = requireNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals("content", uri.scheme)
        assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
        assertEquals(pages.joinToString("\n\n"),context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class DownloadProviderTest {
    @Test fun publishesOnlyAfterWritingAndCheckingTheFile() {
        val app = RuntimeEnvironment.getApplication()
        val dest = java.io.File(app.cacheDir, "destination.txt")
        val source = stagedAttachment(app, List(223) { "資料夾 $it" })
        var published = false
        val provider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun insert(uri: Uri, values: android.content.ContentValues?): Uri {
                assertEquals(1, values!!.getAsInteger("is_pending"))
                return Uri.withAppendedPath(uri, "123")
            }
            override fun openFile(uri: Uri, mode: String) =
                android.os.ParcelFileDescriptor.open(dest, android.os.ParcelFileDescriptor.parseMode(mode))
            override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, args: Array<out String>?): Int {
                assertEquals(0, values!!.getAsInteger("is_pending"))
                assertArrayEquals(source.readBytes(), dest.readBytes())
                published = true
                return 1
            }
            override fun getType(uri: Uri) = "text/plain"
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
        }
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "media" })
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", provider)
        publishDownload(app,source)
        assertTrue(published)
        assertTrue(dest.length() > 0)
    }
}
