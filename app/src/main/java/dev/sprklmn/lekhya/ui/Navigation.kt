package dev.sprklmn.lekhya.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import dev.sprklmn.lekhya.data.GroupEntity

/**
 * A screen of the app. Each has a [route], the string it is saved as across process death; a screen that needs
 * an argument puts it in the route ("group/12") and [Screen.of] reads it back.
 */
sealed interface Screen {
    val route: String

    /** The month at a glance: Spent, cash flow and spending by category. */
    data object Home : Screen {
        override val route = "home"
    }

    /** The month's payments, and every group and refund group. */
    data object Transactions : Screen {
        override val route = "transactions"
    }

    /** One group's page. */
    data class Group(val id: Long) : Screen {
        override val route = "group/$id"
    }

    /** One refund group's page. */
    data class RefundGroup(val id: Long) : Screen {
        override val route = "refund-group/$id"
    }

    data object Categories : Screen {
        override val route = "categories"
    }

    data object Rules : Screen {
        override val route = "rules"
    }

    data object Uncategorized : Screen {
        override val route = "uncategorized"
    }

    /** Every recurring payment, and the payees the user said do not recur. */
    data object Recurring : Screen {
        override val route = "recurring"
    }

    /** Every account and card seen, to name them. */
    data object Accounts : Screen {
        override val route = "accounts"
    }

    data object Settings : Screen {
        override val route = "settings"
    }

    data object Debug : Screen {
        override val route = "debug"
    }

    companion object {
        private val all by lazy { listOf(Home, Transactions, Categories, Rules, Uncategorized, Recurring, Accounts, Settings, Debug).associateBy { it.route } }

        /** Routes saved by versions before Home and Transactions, and the screens that took their place. */
        private val renamed by lazy { mapOf("months" to Home, "groups" to Transactions, "refunds" to Transactions) }

        /** The screens the bottom bar switches between. */
        val tabs: List<Screen> = listOf(Home, Transactions)

        /** The screen a saved [route] names; null for one this version does not know. */
        fun of(route: String): Screen? = all[route] ?: renamed[route]
            ?: route.removePrefix("group/").takeIf { it != route }?.toLongOrNull()?.let(::Group)
            ?: route.removePrefix("refund-group/").takeIf { it != route }?.toLongOrNull()?.let(::RefundGroup)

        /** [group]'s page: a group's, or a refund group's. */
        fun of(group: GroupEntity): Screen = if (group.refund) RefundGroup(group.id) else Group(group.id)
    }
}

/**
 * The screens the user went through, the root first. Back pops the top one; the root stays, and Back there
 * leaves the app. Compose state, so the screen shown follows it.
 */
class BackStack(screens: List<Screen>) {
    private val stack = mutableStateListOf<Screen>().apply { addAll(screens.ifEmpty { listOf(Screen.Home) }) }

    val current: Screen get() = stack.last()

    internal val destination: Destination get() = Destination(current, stack.lastIndex)

    /** Where Back goes: the screen under the top one; null at the root. */
    internal val previous: Destination? get() = stack.getOrNull(stack.lastIndex - 1)?.let { Destination(it, stack.lastIndex - 1) }

    // Bottom tabs retain their state even when removed from the stack. Detail pages do not.
    internal val retainedStateKeys: Set<String>
        get() = stack.mapIndexed { index, screen -> Destination(screen, index).key }.toSet() +
            Screen.tabs.mapIndexed { index, screen -> Destination(screen, index).key }


    val canGoBack: Boolean get() = stack.size > 1

    /** Opens [screen] on top; opening the screen already shown does nothing. */
    fun push(screen: Screen) {
        if (current != screen) stack.add(screen)
    }

    /** Back to the previous screen; false at the root. */
    fun pop(): Boolean {
        if (!canGoBack) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Back to the root. */
    fun popToRoot() {
        while (canGoBack) stack.removeAt(stack.lastIndex)
    }

    /**
     * Switches the bottom bar to [tab]: the root (Home) on its own, or another tab just above the root, so Back
     * from it returns to Home.
     */
    fun selectTab(tab: Screen) {
        popToRoot()
        push(tab)
    }

    companion object {
        val Saver: Saver<BackStack, List<String>> = Saver(
            save = { it.stack.map(Screen::route) },
            // Two old routes can now name one screen ("groups", "refunds"); it is kept once.
            restore = { routes -> BackStack(routes.mapNotNull(Screen::of).fold(emptyList<Screen>()) { acc, s -> if (acc.lastOrNull() == s) acc else acc + s }) },
        )
    }
}

@Composable
fun rememberBackStack(root: Screen = Screen.Home): BackStack = rememberSaveable(saver = BackStack.Saver) { BackStack(listOf(root)) }

/** Depth distinguishes repeated visits to the same group within one navigation path. */
internal data class Destination(val screen: Screen, val depth: Int) {
    val key: String get() = "$depth:${screen.route}"
}
