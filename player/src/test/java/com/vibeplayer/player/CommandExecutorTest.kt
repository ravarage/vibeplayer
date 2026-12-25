package com.vibeplayer.player

import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class CommandExecutorTest {
    @Test
    fun noOwnerOutsideACommandThread() {
        assertNull(CommandExecutor.ofCurrentThread())
    }

    /**
     * The B-08 known risk: a healthy but slow task on the abandoned executor returns after the new
     * executor took over. It must see that it is stale (PlayerEngine.isStaleCommandThread).
     */
    @Test(timeout = 5_000L)
    fun aSlowTaskOnAnAbandonedExecutorSeesItIsNoLongerCurrent() {
        val old = CommandExecutor("VP-Command-old") { 0L }
        val fresh = CommandExecutor("VP-Command-new") { 0L }
        val current = AtomicReference(old)
        val slowTaskRunning = CountDownLatch(1)
        val release = CountDownLatch(1)
        val staleSeen = AtomicReference<Boolean?>(null)
        val freshOwner = AtomicReference<CommandExecutor?>(null)
        try {
            old.execute {
                slowTaskRunning.countDown()
                release.await()
                staleSeen.set(CommandExecutor.ofCurrentThread() !== current.get())
            }
            assertTrue(slowTaskRunning.await(2, TimeUnit.SECONDS))
            // Abandon: the new executor is published while the old task is still running.
            current.set(fresh)
            val freshRan = CountDownLatch(1)
            fresh.execute {
                freshOwner.set(CommandExecutor.ofCurrentThread())
                freshRan.countDown()
            }
            assertTrue(freshRan.await(2, TimeUnit.SECONDS))
            release.countDown()
            old.shutdown()
            assertTrue(old.awaitTermination(2, TimeUnit.SECONDS))
            assertSame(true, staleSeen.get())
            assertSame(fresh, freshOwner.get())
        } finally {
            release.countDown()
            old.shutdownNow()
            fresh.shutdownNow()
        }
    }

    @Test(timeout = 5_000L)
    fun aSlowTaskOnAnAbandonedExecutorCannotReachTheNewHandle() {
        val old = CommandExecutor("VP-Command-old") { 0L }
        val fresh = CommandExecutor("VP-Command-new") { 0L }
        var current = old
        var handle by CurrentHandle { current }
        try {
            handle = 1L
            assertEquals(1L, old.submit<Long> { handle }.get())
            current = fresh
            handle = 2L
            assertEquals(0L, old.submit<Long> { handle }.get())
            assertEquals(2L, fresh.submit<Long> { handle }.get())
            assertEquals("outside the command threads", 2L, handle)
        } finally {
            old.shutdownNow()
            fresh.shutdownNow()
        }
    }

    @Test(timeout = 5_000L)
    fun abandoningClosesTheDescriptorOfADroppedReopenTask() {
        val executor = CommandExecutor("VP-Command-stuck") { 0L }
        val blocker = CountDownLatch(1)
        val started = CountDownLatch(1)
        val closed = mutableListOf<String>()
        try {
            executor.execute { started.countDown(); blocker.await() } // the stalled task
            assertTrue(started.await(2, TimeUnit.SECONDS))
            executor.execute { } // a plain queued command: dropped, nothing to close
            executor.execute(FdOwningTask("fdclose://42") { error("must not run") })
            val dropped = executor.shutdownNowClosingFds { closed.add(it) }
            assertEquals(2, dropped.size)
            assertEquals(listOf("fdclose://42"), closed)
        } finally {
            blocker.countDown()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 5_000L)
    fun anAbandonedThreadCleansUpAfterItsStuckTaskReturned() {
        val executor = CommandExecutor("VP-Command-stuck") { 0L }
        val stuck = CountDownLatch(1)
        val started = CountDownLatch(1)
        val order = Collections.synchronizedList(mutableListOf<String>())
        executor.execute {
            started.countDown()
            while (stuck.count > 0) try { stuck.await() } catch (_: InterruptedException) { } // mpv ignores interrupts
            order.add("returned on ${Thread.currentThread().name}")
        }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        executor.onTerminated = { order.add("destroyed on ${Thread.currentThread().name}") }
        executor.shutdownNowClosingFds { }
        assertEquals(emptyList<String>(), order.toList())
        stuck.countDown()
        assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        assertEquals(listOf("returned on VP-Command-stuck", "destroyed on VP-Command-stuck"), order.toList())
    }
}
