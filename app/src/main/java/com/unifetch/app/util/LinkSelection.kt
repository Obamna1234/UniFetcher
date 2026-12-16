package com.unifetch.app.util

/**
 * Pure logic for picking links from a list (saved links, imported links, "edit these separately").
 * No Android code, so it is unit-tested.
 */
object LinkSelection {
    enum class State {
        NONE,
        SOME,
        ALL,
    }

    fun state(all: List<String>, selected: Set<String>): State {
        val count = all.count { it in selected }
        return when {
            count == 0 -> State.NONE
            count == all.size -> State.ALL
            else -> State.SOME
        }
    }

    fun toggle(selected: Set<String>, link: String): Set<String> =
        if (link in selected) selected - link else selected + link

    /** The "select all" box: everything selected -> none; otherwise (none or some) -> all. */
    fun toggleAll(all: List<String>, selected: Set<String>): Set<String> =
        if (state(all, selected) == State.ALL) emptySet() else all.toSet()

    /** Forget selected links that are no longer in the list (after some were removed). */
    fun prune(all: List<String>, selected: Set<String>): Set<String> =
        selected.intersect(all.toSet())

    /** The selected links, in the order of the list. */
    fun inOrder(all: List<String>, selected: Set<String>): List<String> =
        all.filter { it in selected }

    data class Split(val together: List<String>, val separately: List<String>)

    /**
     * Splits [all] into the links that get the shared settings and the links the person wants to
     * edit one by one. Order is kept; names in [separately] that aren't in [all] are ignored.
     */
    fun split(all: List<String>, separately: Set<String>): Split {
        val (sep, rest) = all.distinct().partition { it in separately }
        return Split(together = rest, separately = sep)
    }
}

/** Links waiting to be edited one at a time. Pure, so it is unit-tested. */
class EditQueue {
    private val items = ArrayDeque<String>()

    val size: Int
        get() = items.size

    fun isNotEmpty(): Boolean = items.isNotEmpty()

    fun set(links: List<String>) {
        items.clear()
        items.addAll(links.distinct())
    }

    /** The next link, removed from the queue, or null when there is none. */
    fun next(): String? = items.removeFirstOrNull()

    fun clear() = items.clear()
}
