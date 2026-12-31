package org.dirtome.core

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val original = Entry("1", "old", true, note="private",tags="tag",favorite=true,ai="first")
    private val calls = mutableListOf<String>()
    private val store = object : Library {
        override fun entries()=listOf(original)
        override fun note(item:Entry) { calls.add("note") }
        override fun answer(item:Entry) { calls.add("ai") }
        override fun favorite(item:Entry) { calls.add("favorite") }
    }
    @Test fun answerOnly() {
        saveChanges(store, original, original.copy(ai="second"))
        assertEquals(listOf("ai"),calls)
    }
    @Test fun userEditsOnly() {
        saveChanges(store,original,original.copy(note="",tags=""))
        saveChanges(store,original,original.copy(favorite=false))
        assertEquals(listOf("note","favorite"),calls)
    }
    @Test fun forbidRebind() {
        assertThrows(IllegalArgumentException::class.java) {
            saveChanges(store, original, original.copy(id="2",note="oops"))
        }
        assertTrue(calls.isEmpty())
    }
}
