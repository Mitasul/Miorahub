package me.rerere.rikkahub.ui.context

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.Screen
import kotlin.uuid.Uuid

class Navigator(
    private val backStack: MutableList<NavKey>,
    private val classicChatState: MutableState<Screen.Chat>? = null,
) {
    fun navigate(screen: Screen, builder: NavigateOptionsBuilder.() -> Unit = {}) {
        val options = NavigateOptionsBuilder().apply(builder)

        options.popUpToScreen?.let { target ->
            val targetIndex = backStack.indexOfLast { it == target }
            if (targetIndex != -1) {
                val removeFromIndex = if (options.popUpToInclusive) targetIndex else targetIndex + 1
                repeat(backStack.size - removeFromIndex) {
                    backStack.removeLastOrNull()
                }
            }
        }

        if (options.launchSingleTop && backStack.lastOrNull() == screen) {
            return
        }

        backStack.add(screen)
    }

    fun clearAndNavigate(screen: Screen) {
        backStack.clear()
        backStack.add(screen)
    }

    /** IM 模式下 [Screen.Home] 固定在栈底，聊天页压在它上面；经典模式下聊天页本身就是栈底 */
    val isImMode: Boolean get() = backStack.firstOrNull() == Screen.Home

    /** 栈顶的聊天页；IM 模式宽屏时首页用它高亮右侧正在显示的会话 */
    val currentChat: Screen.Chat?
        get() = when (val top = backStack.lastOrNull()) {
            is Screen.Chat -> top
            Screen.ClassicChat -> classicChatState?.value
            else -> null
        }

    /** 打开聊天页：经典模式原地更新常驻宿主（不销毁侧边抽屉），IM 模式只保留栈底的 Home */
    fun navigateToChat(screen: Screen.Chat) {
        if (!isImMode) {
            if (classicChatState != null) {
                classicChatState.value = screen
                if (backStack.firstOrNull() == Screen.ClassicChat) {
                    while (backStack.size > 1) backStack.removeLastOrNull()
                } else {
                    clearAndNavigate(Screen.ClassicChat)
                }
            } else {
                clearAndNavigate(screen)
            }
            return
        }
        // 不 clear 再加回 Home，避免 Home 的 entry 被当成出栈而丢掉状态
        while (backStack.size > 1) backStack.removeLastOrNull()
        backStack.add(screen)
    }

    /** 设置里切换 IM 模式时直接改栈底，不用重启 */
    fun applyImMode(enabled: Boolean) {
        if (enabled == isImMode) return
        if (enabled) {
            val activeChat = classicChatState?.value ?: (backStack.firstOrNull() as? Screen.Chat)
            if (backStack.firstOrNull() == Screen.ClassicChat || backStack.firstOrNull() is Screen.Chat) {
                backStack.removeAt(0)
            }
            backStack.add(0, Screen.Home)
            if (activeChat != null) {
                backStack.add(1, activeChat)
            }
        } else {
            backStack.removeAt(0)
            val activeChat = (backStack.firstOrNull() as? Screen.Chat)?.also {
                backStack.removeAt(0)
            } ?: Screen.Chat(id = Uuid.random().toString())
            if (classicChatState != null) {
                classicChatState.value = activeChat
                if (backStack.firstOrNull() != Screen.ClassicChat) {
                    backStack.add(0, Screen.ClassicChat)
                }
            } else if (backStack.firstOrNull() !is Screen.Chat) {
                backStack.add(0, activeChat)
            }
        }
    }

    fun popBackStack() {
        if (backStack.size > 1) backStack.removeLastOrNull()
    }
}

class NavigateOptionsBuilder {
    internal var popUpToScreen: Screen? = null
    internal var popUpToInclusive: Boolean = false
    var launchSingleTop: Boolean = false

    fun popUpTo(screen: Screen, builder: PopUpToBuilder.() -> Unit = {}) {
        val options = PopUpToBuilder().apply(builder)
        popUpToScreen = screen
        popUpToInclusive = options.inclusive
    }
}

class PopUpToBuilder {
    var inclusive: Boolean = false
}

val LocalNavController = compositionLocalOf<Navigator> {
    error("No Navigator provided")
}
