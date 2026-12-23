package com.vibeplayer.player

/** Which graphics APIs the loaded libmpv was built with; Vulkan is only tried when it is among them. */
object RendererResolver {

    /**
     * Parses gpu-api choices from libmpv option-info format
     * (e.g. `["auto", "opengl", "vulkan"]` or `auto,opengl,vulkan`).
     */
    fun parseGpuApiChoices(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.trim()
            .removeSurrounding("[", "]")
            .split(",")
            .map { it.trim().removeSurrounding("\"").removeSurrounding("'").lowercase() }
            .filter { it.isNotEmpty() }
    }
}
