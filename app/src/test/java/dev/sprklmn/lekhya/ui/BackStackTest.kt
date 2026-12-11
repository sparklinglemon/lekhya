package dev.sprklmn.lekhya.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackStackTest {
    private val anyValue = object : SaverScope {
        override fun canBeSaved(value: Any) = true
    }

    @Test
    fun backReturnsThroughTheScreensAndStopsAtTheRoot() {
        val stack = BackStack(listOf(Screen.Home))
        assertFalse(stack.canGoBack)

        stack.push(Screen.Categories)
        stack.push(Screen.Categories)
        stack.push(Screen.Rules)

        assertEquals(Screen.Rules, stack.current)
        assertTrue(stack.pop())
        assertEquals(Screen.Categories, stack.current)
        assertTrue(stack.pop())
        assertEquals(Screen.Home, stack.current)
        assertFalse(stack.pop())
        assertEquals(Screen.Home, stack.current)
    }

    @Test
    fun popToRootLeavesOnlyTheRoot() {
        val stack = BackStack(listOf(Screen.Home, Screen.Uncategorized, Screen.Debug))
        stack.popToRoot()
        assertEquals(Screen.Home, stack.current)
        assertFalse(stack.canGoBack)
    }

    @Test
    fun theStackIsSavedAsRoutesAndRestored() {
        val stack = BackStack(listOf(Screen.Home, Screen.Categories, Screen.Debug))
        val saved = with(BackStack.Saver) { anyValue.save(stack) }!!
        assertEquals(listOf("home", "categories", "debug"), saved)

        // A route this version does not know is dropped.
        val restored = BackStack.Saver.restore(saved + "somewhere")!!
        assertEquals(Screen.Debug, restored.current)
        restored.pop()
        assertEquals(Screen.Categories, restored.current)
        assertEquals(Screen.Home, BackStack.Saver.restore(emptyList())!!.current)
    }

    @Test
    fun theBottomBarSwitchesTabsAboveHome() {
        val stack = BackStack(listOf(Screen.Home, Screen.Categories))
        stack.selectTab(Screen.Transactions)
        stack.push(Screen.Group(12))
        assertEquals(Screen.Group(12), stack.current)
        assertTrue(stack.pop())
        assertEquals(Screen.Transactions, stack.current)
        // Back from the Transactions tab returns to Home.
        assertTrue(stack.pop())
        assertEquals(Screen.Home, stack.current)
        stack.selectTab(Screen.Transactions)
        stack.selectTab(Screen.Home)
        assertEquals(Screen.Home, stack.current)
        assertFalse(stack.canGoBack)
    }

    @Test
    fun aGroupsPageIsSavedWithItsId() {
        val stack = BackStack(listOf(Screen.Home, Screen.Transactions, Screen.Group(12)))
        val saved = with(BackStack.Saver) { anyValue.save(stack) }!!
        assertEquals(listOf("home", "transactions", "group/12"), saved)
        assertEquals(Screen.Group(12), BackStack.Saver.restore(saved)!!.current)
        assertEquals(null, Screen.of("group/abc"))
        assertEquals(null, Screen.of("group/"))
    }

    @Test
    fun aRefundGroupsPageIsSavedToo() {
        val stack = BackStack(listOf(Screen.Home))
        stack.selectTab(Screen.Transactions)
        stack.push(Screen.RefundGroup(7))
        val saved = with(BackStack.Saver) { anyValue.save(stack) }!!
        assertEquals(listOf("home", "transactions", "refund-group/7"), saved)
        assertEquals(Screen.RefundGroup(7), BackStack.Saver.restore(saved)!!.current)
        assertEquals(listOf(Screen.Home, Screen.Transactions), Screen.tabs)
    }

    @Test
    fun routesSavedByEarlierVersionsOpenTheirNewScreens() {
        val restored = BackStack.Saver.restore(listOf("months", "groups", "refunds", "group/3"))!!
        assertEquals(Screen.Group(3), restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.Transactions, restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.Home, restored.current)
        assertFalse(restored.canGoBack)
    }

    @Test
    fun returningFromDetailRestoresTheSameStateIdentity() {
        val stack = BackStack(listOf(Screen.Home, Screen.Transactions))
        val transactions = stack.destination
        stack.push(Screen.Group(12))
        assertTrue(transactions.key in stack.retainedStateKeys)
        val detail = stack.destination
        stack.pop()
        assertEquals(transactions, stack.destination)
        assertFalse(detail.key in stack.retainedStateKeys)
    }

    @Test
    fun bottomTabStateSurvivesBackAndTabSwitching() {
        val stack = BackStack(listOf(Screen.Home))
        val home = stack.destination
        stack.selectTab(Screen.Transactions)
        val transactions = stack.destination
        stack.pop()
        assertTrue(transactions.key in stack.retainedStateKeys)
        stack.selectTab(Screen.Transactions)
        assertEquals(transactions, stack.destination)
        assertTrue(home.key in stack.retainedStateKeys)
        stack.selectTab(Screen.Home)
        assertEquals(home, stack.destination)
    }

    @Test
    fun repeatedGroupVisitsHaveSeparateStateAndRestoreStableKeys() {
        val stack = BackStack(listOf(Screen.Home, Screen.Transactions, Screen.Group(12)))
        val first = stack.destination
        stack.push(Screen.RefundGroup(7))
        stack.push(Screen.Group(12))
        assertFalse(first.key == stack.destination.key)
        assertTrue(first.key in stack.retainedStateKeys)
        val saved = with(BackStack.Saver) { anyValue.save(stack) }!!
        val restored = BackStack.Saver.restore(saved)!!
        assertEquals(stack.destination, restored.destination)
        assertEquals(stack.retainedStateKeys, restored.retainedStateKeys)
        restored.popToRoot()
        assertFalse(first.key in restored.retainedStateKeys)
    }

}
