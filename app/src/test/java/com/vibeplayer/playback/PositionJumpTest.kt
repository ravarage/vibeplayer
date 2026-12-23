package com.vibeplayer.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionJumpTest {
    @Test
    fun `normal playback publishes nothing, a seek does`() {
        assertFalse(VibePlayerAdapter.isPositionJump(11_040, 10_000, 1_000, 1.0))
        assertFalse(VibePlayerAdapter.isPositionJump(12_000, 10_000, 1_000, 2.0))
        assertTrue(VibePlayerAdapter.isPositionJump(20_000, 10_000, 1_000, 1.0))
        assertTrue(VibePlayerAdapter.isPositionJump(5_000, 10_000, 1_000, 1.0))
        assertFalse(VibePlayerAdapter.isPositionJump(10_000, 10_000, 60_000, 0.0))
    }
}
