package com.vibeplayer.ui.player

import com.vibeplayer.ui.player.Taps.Kind.DOUBLE
import com.vibeplayer.ui.player.Taps.Kind.FIRST
import com.vibeplayer.ui.player.Taps.Kind.STREAK
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TapsTest {
    /** In a scope that has ended the streak stays until something hides it. */
    private val taps = Taps(CoroutineScope(Job().apply { cancel() }))
    private fun tap(at: Long, left: Boolean = false) = taps.tap(at, left, 10)

    @Test
    fun `the first tap after the phone started is a single one`() = assertEquals(FIRST, tap(100, left = true))

    @Test
    fun `two quick taps on one side skip, more go on`() {
        assertEquals(listOf(FIRST, DOUBLE, STREAK, STREAK), listOf(tap(1000), tap(1200), tap(1800), tap(2400)))
        assertEquals(30, taps.seconds)
    }

    @Test
    fun `slow taps and taps on both sides are single ones`() {
        assertEquals(listOf(FIRST, FIRST, FIRST), listOf(tap(1000), tap(1250), tap(1300, left = true)))
    }

    @Test
    fun `the other side ends a streak`() {
        tap(1000)
        tap(1100)
        assertEquals(FIRST, tap(1300, left = true))
        assertFalse(taps.streak.shown)
        assertEquals(DOUBLE, tap(1400, left = true))
        assertEquals(10, taps.seconds)
    }

    @Test
    fun `a swipe in between makes the next tap a first one`() {
        tap(1000)
        taps.forget()
        assertEquals(FIRST, tap(1100))
    }
}
