package org.dirtome.core

import org.junit.Assert.*
import org.junit.Test

class MediaTest {
    private val root="/storage/emulated/0"
    private val previous=MediaSnapshot("$root/Pictures/new.jpg",41,7,"test",123,50)
    private val all=Permissions(delete=true,permanent=true)
    private fun permitted(now:MediaSnapshot=previous, before:MediaSnapshot=previous,
        match:Match=Match("white","NO_RULE"),op:Mutation=Mutation.TRASH,
        permissions:Permissions=all, count:Int=1)=canRequestMedia(root,now,before,match,op,permissions,count)
    @Test fun refuseChangesAndUnknownIds() {
        for (item in listOf(previous.copy(path="$root/Pictures/latest.jpg"),previous.copy(row=42),
            previous.copy(generation=8),previous.copy(fileKey="other"),previous.copy(bytes=45),
            previous.copy(modified=52))) assertFalse(permitted(item))
        for (item in listOf(previous.copy(row=0),previous.copy(fileKey=""),previous.copy(generation=-1),
            previous.copy(path="$root/Android/data/a/test.jpg"),previous.copy(path="$root/android/Obb/test.jpg"),
            previous.copy(path="$root/../other/x.jpg"))) assertFalse(permitted(item,item))
    }
    @Test fun branchesCannotDowngrade() {
        assertFalse(permitted(match=Match("red","INHERITED_RED_SUBTREE")))
        assertFalse(permitted(match=Match("white","FAIL_CLOSED_RULE")))
        assertFalse(permitted(match=Match("white","CONDITION_UNREADABLE")))
        assertFalse(permitted(op=Mutation.OVERWRITE))
        assertFalse(permitted(op=Mutation.ERASE,count=1))
        assertFalse(permitted(op=Mutation.ERASE,permissions=Permissions(delete=true),count=2))
        assertFalse(permitted(op=Mutation.ERASE,permissions=Permissions(permanent=true),count=2))
        assertFalse(permitted(count=0))
        assertTrue(permitted(permissions=Permissions(delete=true)))
        assertTrue(permitted(op=Mutation.ERASE,count=2))
    }
}
