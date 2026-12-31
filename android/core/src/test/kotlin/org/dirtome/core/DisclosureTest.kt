package org.dirtome.core
import org.junit.Assert.*
import org.junit.Test

class DisclosureTest {
    @Test fun phones() {
        for (name in listOf("0912-345-678.vcf","02-2345-6789","(02) 2345 6789")) {
            assertFalse(promptFor(name).contains("678"))
        }
    }
    @Test fun regularNames() {
        for (name in listOf("task-list","disk-cache")) assertTrue(promptFor(name).contains(name))
    }
}
