package org.dirtome.app

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class SharedAnswerTest {
    private fun send(text:String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text)
    @Test fun acceptsSingleText() {
        assertEquals("example",sharedAnswer(send("  example\n")))
    }
    @Test fun ignoresOtherIntentsAndAttachments() {
        assertNull(sharedAnswer(Intent()))
        assertNull(sharedAnswer(send("hello").setType("image/jpeg")))
        assertNull(sharedAnswer(send("hello").putExtra(Intent.EXTRA_STREAM,"content://ignored")))
        assertNull(sharedAnswer(send("hello").setAction(Intent.ACTION_SEND_MULTIPLE)))
        assertNull(sharedAnswer(send(" ")))
        assertNull(sharedAnswer(send("x".repeat(20001))))
    }
}
