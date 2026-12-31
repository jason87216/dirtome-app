package org.dirtome.app

import android.os.Environment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReleaseReviewTest {
    @Test
    fun downloadFavoriteCanRoundTrip() {
        val root = Environment.getExternalStorageDirectory().absolutePath
        val favorite =
            Browser(RuntimeEnvironment.getApplication()).downloads().copy(favorite = true)
        val actual = readBackup(backupText(listOf(favorite)), root).single()
        assertEquals(favorite.id, actual.id)
        assertEquals(Environment.DIRECTORY_DOWNLOADS, actual.name)
        assertTrue(actual.favorite)
    }
}

class BatchRotationTest {
    @Test
    fun sessionRetainsOnlyActiveBatch() {
        val nav = UiNav()
        val row = Entry("file:/a", "a", false)
        nav.batch = true
        val session = nav.batchSession(listOf(row))
        session.exported.value = mapOf("abc-1" to row.id)
        session.replyText.value = "abc-1: hello"
        session.step.value = BatchStep.Export
        val again = nav.batchSession(listOf(row))
        assertEquals(BatchStep.Export, again.step.value)
        assertEquals(
            mapOf("abc-1" to "hello"),
            parseReplies(again.replyText.value, again.exported.value.keys.toList()),
        )
        nav.batch = false
        nav.batch = true
        assertTrue(nav.batchSession(listOf(row)).exported.value.isEmpty())
    }
}
