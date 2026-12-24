package com.vibeplayer.data.media

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingsTest {
    private val scanning = flow { while (true) { emit(Unit); delay(20) } }

    @Test
    fun `the list fills while changes keep coming, without a reading for each`() = runBlocking {
        var files = 0
        val seen = ArrayList<Int>()
        withTimeout(10_000) { scanning.readings { ++files }.first { seen += it; it == 3 } }
        assertEquals(listOf(1, 2, 3), seen)
    }

    @Test
    fun `the last change is read, and an equal list is not passed on`() = runBlocking {
        val found = ArrayDeque(listOf("a", "a", "b"))
        val changes = flow { repeat(3) { emit(Unit); delay(700) } }
        assertEquals(listOf("a", "b"), changes.readings { found.removeFirst() }.toList())
        assertTrue(found.isEmpty())
        assertEquals(listOf(1), flowOf(Unit).readings { 1 }.toList())
    }
}
