package com.vibeplayer.ui.player

import android.view.KeyEvent

/** What a keyboard, gamepad or remote does in the player. The Linux app has the same keys (playerview.py). */
enum class PlayerKey {
    PLAY_PAUSE, BACK_STEP, FORWARD_STEP, NEXT, PREVIOUS, CHAPTER_BACK, CHAPTER_FORWARD, FRAME_BACK, FRAME_FORWARD,
    VOLUME_UP, VOLUME_DOWN, SLOWER, FASTER, NEXT_SUBTITLE, NEXT_AUDIO, ASPECT, SAVE_FRAME, CONTROLS;

    /** Holding the key repeats these; the others act once. */
    val repeats: Boolean get() = this in REPEATING

    companion object {
        /** For Android's list of shortcuts (Meta + /); the Linux app lists the same (panels.py). */
        val SHORTCUTS = listOf(
            "Play or pause" to KeyEvent.KEYCODE_SPACE,
            "Back" to KeyEvent.KEYCODE_DPAD_LEFT, "Forward" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "Louder" to KeyEvent.KEYCODE_DPAD_UP, "Quieter" to KeyEvent.KEYCODE_DPAD_DOWN,
            "Previous video" to KeyEvent.KEYCODE_P, "Next video" to KeyEvent.KEYCODE_N,
            "Previous chapter" to KeyEvent.KEYCODE_PAGE_UP, "Next chapter" to KeyEvent.KEYCODE_PAGE_DOWN,
            "One frame back" to KeyEvent.KEYCODE_COMMA, "One frame forward" to KeyEvent.KEYCODE_PERIOD,
            "Slower" to KeyEvent.KEYCODE_LEFT_BRACKET, "Faster" to KeyEvent.KEYCODE_RIGHT_BRACKET,
            "Next subtitle, or off" to KeyEvent.KEYCODE_V, "Next audio track" to KeyEvent.KEYCODE_B,
            "Aspect ratio" to KeyEvent.KEYCODE_A, "Save this frame" to KeyEvent.KEYCODE_C,
            "Show or hide the controls" to KeyEvent.KEYCODE_ENTER
        )

        private val REPEATING = setOf(BACK_STEP, FORWARD_STEP, FRAME_BACK, FRAME_FORWARD, VOLUME_UP, VOLUME_DOWN)

        /**
         * @param letters the event comes from a keyboard with letters. A remote or gamepad moves between the buttons
         * while the controls are shown, so its arrows are only taken while they are hidden.
         */
        fun of(keyCode: Int, letters: Boolean, controlsVisible: Boolean): PlayerKey? = when (keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_BUTTON_START -> PLAY_PAUSE
            KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_BUTTON_L1 -> BACK_STEP
            KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_BUTTON_R1 -> FORWARD_STEP
            KeyEvent.KEYCODE_N -> NEXT
            KeyEvent.KEYCODE_P -> PREVIOUS
            KeyEvent.KEYCODE_PAGE_UP -> CHAPTER_BACK
            KeyEvent.KEYCODE_PAGE_DOWN -> CHAPTER_FORWARD
            KeyEvent.KEYCODE_COMMA -> FRAME_BACK
            KeyEvent.KEYCODE_PERIOD -> FRAME_FORWARD
            KeyEvent.KEYCODE_LEFT_BRACKET -> SLOWER
            KeyEvent.KEYCODE_RIGHT_BRACKET -> FASTER
            KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_CAPTIONS -> NEXT_SUBTITLE
            KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> NEXT_AUDIO
            KeyEvent.KEYCODE_A -> ASPECT
            KeyEvent.KEYCODE_C -> SAVE_FRAME
            else -> if (!letters && controlsVisible) null else when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> BACK_STEP
                KeyEvent.KEYCODE_DPAD_RIGHT -> FORWARD_STEP
                KeyEvent.KEYCODE_DPAD_UP -> VOLUME_UP
                KeyEvent.KEYCODE_DPAD_DOWN -> VOLUME_DOWN
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> CONTROLS
                else -> null
            }
        }
    }
}
