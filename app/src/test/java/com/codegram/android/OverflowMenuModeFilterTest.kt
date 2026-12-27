package com.codegram.android

import com.codegram.android.data.OverflowMenuActionId
import com.codegram.android.data.OverflowMenuPolicy
import com.codegram.android.data.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Test

class OverflowMenuModeFilterTest {

    @Test
    fun chatShows4ItemsAndTaskShowsAll8DevItems() {
        val chatItems = OverflowMenuPolicy.actionsFor(SessionMode.CHAT)
        assertEquals(
            listOf(
                OverflowMenuActionId.RENAME,
                OverflowMenuActionId.PIN,
                OverflowMenuActionId.ARCHIVE,
                OverflowMenuActionId.DELETE
            ),
            chatItems
        )

        val taskItems = OverflowMenuPolicy.actionsFor(SessionMode.TASK)
        assertEquals(8, taskItems.size)
        assertEquals(
            listOf(
                OverflowMenuActionId.REVIEW_CHANGES,
                OverflowMenuActionId.FILES,
                OverflowMenuActionId.SUBAGENTS,
                OverflowMenuActionId.RECONNECT_STREAM,
                OverflowMenuActionId.RENAME,
                OverflowMenuActionId.PIN,
                OverflowMenuActionId.ARCHIVE,
                OverflowMenuActionId.DELETE
            ),
            taskItems
        )
    }
}
