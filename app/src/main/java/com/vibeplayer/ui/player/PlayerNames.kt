package com.vibeplayer.ui.player

import com.vibeplayer.player.ShaderPreset

private val ASPECTS = listOf("fit", "crop", "stretch", "16:9", "4:3")

/** The first [length] characters, without half an emoji at the end. */
internal fun String.cut(length: Int): String = take(length).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }

/** The aspect button and the key for it go through [ASPECTS] in turn. */
internal fun nextAspect(current: String?): String =
    ASPECTS[(ASPECTS.indexOf(current).coerceAtLeast(0) + 1) % ASPECTS.size]

/** The shader names of the launch intent and the debug commands; null for anything else. */
internal fun shaderPresetNamed(name: String?): ShaderPreset? = when (name?.lowercase()) {
    "none" -> ShaderPreset.NONE
    "anime4k_a", "a" -> ShaderPreset.ANIME4K_A
    "anime4k_b", "b" -> ShaderPreset.ANIME4K_B
    "anime4k_c", "c" -> ShaderPreset.ANIME4K_C
    "snapdragon_gsr", "gsr" -> ShaderPreset.SNAPDRAGON_GSR
    "fsrcnnx" -> ShaderPreset.FSRCNNX
    "ravu" -> ShaderPreset.RAVU
    else -> null
}
