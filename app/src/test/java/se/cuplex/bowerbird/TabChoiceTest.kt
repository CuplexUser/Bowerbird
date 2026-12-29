package se.cuplex.bowerbird

import org.junit.Assert.assertEquals
import org.junit.Test

class TabChoiceTest {
    @Test
    fun `a hidden tab is left out`() = assertEquals(
        listOf(Tab.HOME, Tab.NEST, Tab.SUBSCRIPTIONS, Tab.SEARCH),
        TabChoice().showing(Tab.LIBRARY, false).shown,
    )

    @Test
    fun `the tab that the app opens on can't be hidden`() {
        assertEquals(Tab.entries, TabChoice().showing(Tab.HOME, false).shown)
        assertEquals(Tab.entries, TabChoice(Tab.HOME, setOf(Tab.HOME)).shown)
    }

    @Test
    fun `opening on a hidden tab brings it back`() {
        val choice = TabChoice().showing(Tab.NEST, false).startingOn(Tab.NEST)
        assertEquals(Tab.entries, choice.shown)
        assertEquals(TabChoice(Tab.NEST), choice)
    }

    @Test
    fun `search always comes with a tab that leads to the settings`() {
        val choice = Tab.entries.fold(TabChoice().startingOn(Tab.SEARCH)) { it, tab ->
            if (tab == Tab.SEARCH) it else it.showing(tab, false)
        }
        assertEquals(listOf(Tab.HOME, Tab.SEARCH), choice.shown)
    }
}
