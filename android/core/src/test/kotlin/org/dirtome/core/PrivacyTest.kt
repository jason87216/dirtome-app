package org.dirtome.core
import org.junit.Assert.*
import org.junit.Test

class PrivacyTest {
    @Test fun minimal() {
        assertTrue(promptFor("DCIM").contains("DCIM"))
        for (x in listOf("/storage/private/DCIM","a@b.com","sk-12345678901234567890","1234567890123","my\nsecret")) {
            assertFalse(promptFor(x).contains(x))
        }
    }
    @Test fun endpoints() {
        assertTrue(safeEndpoint("https://example.org/v1"))
        for (x in listOf("http://example.org","https://user:pass@example.org","file:///tmp","https://example.org?key=x","https://example.org#x","https://")) assertFalse(safeEndpoint(x))
    }
}
