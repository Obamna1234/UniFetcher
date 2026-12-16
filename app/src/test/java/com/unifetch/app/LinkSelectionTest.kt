package com.unifetch.app

import com.unifetch.app.util.EditQueue
import com.unifetch.app.util.LinkSelection
import com.unifetch.app.util.LinkSelection.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkSelectionTest {
    private val all = listOf("a", "b", "c", "d")

    @Test
    fun stateIsNoneSomeOrAll() {
        assertEquals(State.NONE, LinkSelection.state(all, emptySet()))
        assertEquals(State.SOME, LinkSelection.state(all, setOf("a")))
        assertEquals(State.ALL, LinkSelection.state(all, all.toSet()))
        // An empty list is "none", never "all".
        assertEquals(State.NONE, LinkSelection.state(emptyList(), emptySet()))
        // Links that are no longer in the list don't count.
        assertEquals(State.NONE, LinkSelection.state(all, setOf("gone")))
    }

    @Test
    fun tappingOneLinkTogglesIt() {
        val one = LinkSelection.toggle(emptySet(), "b")
        assertEquals(setOf("b"), one)
        assertEquals(emptySet<String>(), LinkSelection.toggle(one, "b"))
    }

    @Test
    fun selectAllBoxSelectsEverythingThenClears() {
        assertEquals(all.toSet(), LinkSelection.toggleAll(all, emptySet()))
        assertEquals(all.toSet(), LinkSelection.toggleAll(all, setOf("a")))
        assertEquals(emptySet<String>(), LinkSelection.toggleAll(all, all.toSet()))
    }

    @Test
    fun removedLinksLeaveTheSelection() {
        assertEquals(setOf("a", "c"), LinkSelection.prune(listOf("a", "c"), setOf("a", "b", "c")))
        assertEquals(emptySet<String>(), LinkSelection.prune(emptyList(), setOf("a")))
    }

    @Test
    fun selectedLinksKeepTheListOrder() {
        assertEquals(listOf("a", "c", "d"), LinkSelection.inOrder(all, setOf("d", "a", "c")))
        assertEquals(emptyList<String>(), LinkSelection.inOrder(all, setOf("x")))
    }

    @Test
    fun splitSeparatesTheLinksToEdit() {
        val s = LinkSelection.split(all, setOf("c", "a"))
        assertEquals(listOf("b", "d"), s.together)
        assertEquals(listOf("a", "c"), s.separately)
    }

    @Test
    fun splitIgnoresUnknownNamesAndNothingIsLostOrDoubled() {
        val s = LinkSelection.split(all + "a", setOf("zzz", "b"))
        assertEquals(listOf("a", "c", "d"), s.together)
        assertEquals(listOf("b"), s.separately)
        assertEquals(all.toSet(), (s.together + s.separately).toSet())
        assertEquals(all.size, s.together.size + s.separately.size)
    }

    @Test
    fun splitWithNoneOrAllChosen() {
        assertEquals(LinkSelection.Split(all, emptyList()), LinkSelection.split(all, emptySet()))
        assertEquals(LinkSelection.Split(emptyList(), all), LinkSelection.split(all, all.toSet()))
    }

    @Test
    fun editQueueGivesLinksOneByOneInOrder() {
        val q = EditQueue()
        assertFalse(q.isNotEmpty())
        assertNull(q.next())
        q.set(listOf("a", "b", "a", "c"))
        assertEquals(3, q.size)
        assertEquals("a", q.next())
        assertEquals("b", q.next())
        assertTrue(q.isNotEmpty())
        assertEquals("c", q.next())
        assertFalse(q.isNotEmpty())
        assertNull(q.next())
    }

    @Test
    fun settingOrClearingTheQueueDropsOldLinks() {
        val q = EditQueue()
        q.set(listOf("a", "b"))
        q.set(listOf("x"))
        assertEquals("x", q.next())
        assertNull(q.next())
        q.set(listOf("a"))
        q.clear()
        assertNull(q.next())
    }
}
