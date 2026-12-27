package com.codegram.android

import com.codegram.android.data.ArtifactRevisionStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtifactRevisionHistoryTest {

    @Test
    fun pushUndoRedoAndBranchTruncationWorkAccurately() {
        val stack = ArtifactRevisionStack(maxRevisions = 10)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)
        assertNull(stack.undo())
        assertNull(stack.redo())

        assertTrue(stack.pushText("<html>v1</html>", timestampMs = 1L))
        assertEquals(1, stack.size)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)

        // Duplicate content is ignored (no redundant snapshot)
        assertFalse(stack.pushText("<html>v1</html>", timestampMs = 2L))
        assertEquals(1, stack.size)

        assertTrue(stack.pushText("<html>v2</html>", timestampMs = 3L))
        assertTrue(stack.pushText("<html>v3</html>", timestampMs = 4L))
        assertEquals(3, stack.size)
        assertTrue(stack.canUndo)
        assertFalse(stack.canRedo)

        // Undo v3 -> v2
        val backToV2 = stack.undo()
        assertEquals("<html>v2</html>", backToV2?.contentText)
        assertTrue(stack.canUndo)
        assertTrue(stack.canRedo)

        // Redo v2 -> v3
        val fwdToV3 = stack.redo()
        assertEquals("<html>v3</html>", fwdToV3?.contentText)
        assertFalse(stack.canRedo)

        // Undo twice to v1, then push v4 -> truncates v2/v3 redo branch
        assertEquals("<html>v2</html>", stack.undo()?.contentText)
        assertEquals("<html>v1</html>", stack.undo()?.contentText)
        assertFalse(stack.canUndo)
        assertNull(stack.undo())

        assertTrue(stack.pushText("<html>v4</html>", timestampMs = 5L))
        assertEquals(2, stack.size)
        assertFalse(stack.canRedo)
        assertTrue(stack.canUndo)
        assertEquals("<html>v1</html>", stack.undo()?.contentText)
        assertEquals("<html>v4</html>", stack.redo()?.contentText)
    }
}
