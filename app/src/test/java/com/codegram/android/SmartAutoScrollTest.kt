package com.codegram.android

import com.codegram.android.data.SmartScrollLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SmartAutoScrollTest {

    @Test
    fun computesBottomSpacerIndexAndNearBottomStateAccurately() {
        assertEquals(0, SmartScrollLogic.bottomItemIndex(0))
        assertEquals(2, SmartScrollLogic.bottomItemIndex(1))
        assertEquals(51, SmartScrollLogic.bottomItemIndex(50))

        // At bottom (cannot scroll forward) is always near bottom
        assertTrue(SmartScrollLogic.isNearBottom(lastVisibleIndex = 0, totalLayoutItems = 1, canScrollForward = false))
        assertTrue(SmartScrollLogic.isNearBottom(lastVisibleIndex = 48, totalLayoutItems = 52, canScrollForward = false))

        // Near bottom while still slightly scrollable forward
        assertTrue(SmartScrollLogic.isNearBottom(lastVisibleIndex = 50, totalLayoutItems = 52, canScrollForward = true))
        // Scrolled up away from bottom
        assertFalse(SmartScrollLogic.isNearBottom(lastVisibleIndex = 30, totalLayoutItems = 52, canScrollForward = true))
    }

    @Test
    fun showsJumpToBottomOnlyWhenScrolledUpAndScrollableForward() {
        assertFalse(SmartScrollLogic.shouldShowJumpToBottom(userScrolledUp = false, canScrollForward = true, messageCount = 10))
        assertFalse(SmartScrollLogic.shouldShowJumpToBottom(userScrolledUp = true, canScrollForward = false, messageCount = 10))
        assertFalse(SmartScrollLogic.shouldShowJumpToBottom(userScrolledUp = true, canScrollForward = true, messageCount = 0))
        assertTrue(SmartScrollLogic.shouldShowJumpToBottom(userScrolledUp = true, canScrollForward = true, messageCount = 2))
    }

    @Test
    fun chatScreenKeysInstantBottomScrollAndHandlesImeAndManualScroll() {
        val chatSrc = listOf(
            File("src/main/java/com/codegram/android/ui/chat/ChatScreen.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/ChatScreen.kt")
        ).first { it.exists() }.readText()

        assertTrue(chatSrc.contains("remember(scrollSessionKey)"))
        assertTrue(chatSrc.contains("LazyListState(firstVisibleItemIndex = initialBottom)"))
        assertTrue(chatSrc.contains("listState.scrollToItem(index = SmartScrollLogic.bottomItemIndex(uniqueMessages.size))"))
        assertTrue(chatSrc.contains("WindowInsets.ime.getBottom(LocalDensity.current)"))
        assertTrue(chatSrc.contains("R.drawable.ic_arrow_down"))
    }
}
