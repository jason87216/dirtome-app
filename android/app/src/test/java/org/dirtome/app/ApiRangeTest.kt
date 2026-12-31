package org.dirtome.app

import android.os.Environment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment

@org.robolectric.annotation.Implements(Environment::class)
class AccessShadow : ShadowEnvironment() {
    companion object {
        var allowed=false
        @JvmStatic @org.robolectric.annotation.Implementation
        fun isExternalStorageManager()=allowed
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30,36],shadows=[AccessShadow::class])
class ApiRangeTest {
    @Test fun bootAndLocalStorage() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertFalse(controller.get().isFinishing)
            val app=RuntimeEnvironment.getApplication()
            val browser=Browser(app)
            val root=browser.internal()
            AccessShadow.allowed=false
            assertThrows(SecurityException::class.java) { browser.list(root) }
            val path=Environment.getExternalStorageDirectory().resolve("DCIM")
            path.mkdirs()
            path.resolve("example.jpg").writeText("mock")
            AccessShadow.allowed=true
            val camera=browser.list(root).single { it.name=="DCIM" }
            assertTrue(camera.directory)
            assertEquals("red",camera.light)
            val children=browser.list(camera)
            assertTrue(children.any { it.name=="example.jpg" && !it.directory })
            assertEquals("mock",path.resolve("example.jpg").readText())
            assertEquals(setOf("example.jpg"),path.list()!!.toSet())
        } finally { controller.pause().stop().destroy() }
    }
}
