package org.dirtome.app

import android.os.Environment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class StartupTest {
    @Test fun readInstalledKnowledge() {
        val browser=Browser(RuntimeEnvironment.getApplication())
        val path=Environment.getExternalStorageDirectory().absolutePath
        val actual=browser.describe(Entry("file:$path/DCIM","DCIM",true))
        assertEquals("red",actual.light)
        assertTrue(actual.description.isNotBlank())
    }
    @Test fun launchActivity() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        try { assertFalse(controller.get().isFinishing) }
        finally { controller.pause().stop().destroy() }
    }
}
