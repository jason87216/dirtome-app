package org.dirtome.core
import org.junit.Test
import org.junit.Assert.*

class GuardTest {
    private val root="/storage/emulated/0"
    private val enabled=Permissions(restricted=true,delete=true,permanent=true)
    private val known=Target("$root/work",Match("green","AUTO_REBUILD"))
    @Test fun mandatoryLocks() {
        for(t in listOf(known.copy(path=root),known.copy(path="/system"),known.copy(path="/storage"),
            known.copy(path="$root/../0"),known.copy(path="$root/s/../a"),
            known.copy(link=true),known.copy(verified=false),known.copy(checkedContents=false),
            known.copy(protectedChild=true),known.copy(match=Match("red","INHERITED_RED_SUBTREE")),
            known.copy(match=Match("red","USER_DATA_LOSS")),known.copy(match=Match("white","CONDITION_UNREADABLE")))) {
            for(op in Mutation.entries) assertFalse(allowMutation(root,t,op,enabled))
        }
    }
    @Test fun gates() {
        assertFalse(allowMutation(root,known,Mutation.TRASH,Permissions()))
        assertFalse(allowMutation(root,known,Mutation.ERASE,Permissions(permanent=true)))
        assertFalse(allowMutation(root,known,Mutation.ERASE,Permissions(delete=true)))
        assertTrue(allowMutation(root,known,Mutation.TRASH,Permissions(delete=true)))
        assertTrue(allowMutation(root,known,Mutation.ERASE,enabled))
        assertFalse(allowMutation(root,known.copy(restricted=true),Mutation.TRASH,Permissions(delete=true)))
        assertFalse(allowMutation(root,known.copy(path="$root-other/x"),Mutation.MOVE,enabled))
    }
}
