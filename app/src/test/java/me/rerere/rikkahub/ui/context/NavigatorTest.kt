package me.rerere.rikkahub.ui.context

import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class NavigatorTest {

    @Test
    fun `classic mode switches chat in place without replacing ClassicChat root`() {
        val idA = Uuid.random().toString()
        val idB = Uuid.random().toString()
        val classicState = mutableStateOf(Screen.Chat(id = idA))
        val backStack = mutableListOf<NavKey>(Screen.ClassicChat)
        val navigator = Navigator(backStack, classicState)

        assertFalse(navigator.isImMode)
        assertEquals(idA, navigator.currentChat?.id)

        navigator.navigateToChat(Screen.Chat(id = idB))

        // 栈底依旧是同一个 Screen.ClassicChat 单例，不会触发整页销毁与抽屉重建
        assertEquals(listOf<NavKey>(Screen.ClassicChat), backStack)
        assertEquals(idB, navigator.currentChat?.id)
    }

    @Test
    fun `switching between classic mode and im mode preserves active conversation`() {
        val activeId = Uuid.random().toString()
        val classicState = mutableStateOf(Screen.Chat(id = activeId))
        val backStack = mutableListOf<NavKey>(Screen.ClassicChat, Screen.Setting)
        val navigator = Navigator(backStack, classicState)

        navigator.applyImMode(true)
        assertTrue(navigator.isImMode)
        assertEquals(Screen.Home, backStack[0])
        assertEquals(Screen.Chat(id = activeId), backStack[1])
        assertEquals(Screen.Setting, backStack[2])

        navigator.applyImMode(false)
        assertFalse(navigator.isImMode)
        assertEquals(Screen.ClassicChat, backStack[0])
        assertEquals(Screen.Setting, backStack[1])
        assertEquals(activeId, classicState.value.id)
    }
}
