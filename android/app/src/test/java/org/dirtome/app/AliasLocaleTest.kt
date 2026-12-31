package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AliasLocaleTest {
    @Test
    fun aliasLanguageCanBeChosenSeparately() {
        val context = RuntimeEnvironment.getApplication()
        val entry = Entry("file:/Download", "Download", true)
        assertEquals("下载", readAliases(context, true).alias(entry))
        assertEquals("下載", readAliases(context, false).alias(entry))
    }
}
