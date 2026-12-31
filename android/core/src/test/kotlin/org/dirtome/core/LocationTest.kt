package org.dirtome.core

import org.junit.Assert.*
import org.junit.Test

class LocationTest {
    @Test fun segmentBoundary() {
        assertEquals("/base/file",childPath("/base","file"))
        for (s in listOf("","..",".","../file","/x","a/b","a\\b","x\u0000")) assertNull(childPath("/base",s))
    }
    @Test fun documentBoundary() {
        assertEquals("/base",documentPath("primary:","/base"))
        assertEquals("/base/Download/x",documentPath("primary:Download/x","/base"))
        for (s in listOf("primary:/data","private:x","primary:../x","primary:abc//foo","primary:a/./b"))
            assertNull(documentPath(s,"/base"))
        assertTrue(directChild("primary:","primary:DCIM"))
        assertTrue(directChild("primary:DCIM","primary:DCIM/x"))
        for (s in listOf("primary:DCIMx/a","primary:DCIM/../x","primary:DCIM/x/y","external:DCIM/y"))
            assertFalse(directChild("primary:DCIM",s))
    }
}
