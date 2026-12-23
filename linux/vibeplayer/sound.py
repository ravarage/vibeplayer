"""The built-in equalizer and night mode, as on Android (AudioFilters.kt)."""
BANDS = (31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
FLAT = [0] * 10
PRESETS = {
    "Flat": FLAT,
    "Bass boost": [6, 5, 4, 2, 0, 0, 0, 0, 0, 0],
    "Voice": [-4, -3, -1, 1, 3, 4, 4, 2, 0, -2],
    "Treble": [0, 0, 0, 0, 0, 1, 2, 4, 5, 6],
    "Loudness": [5, 4, 2, 0, -1, -1, 0, 2, 4, 5],
}
NIGHT_MODE = "@night:lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=10]"


def active(enabled, gains):
    return enabled and any(gains)


def filters(night, enabled, gains):
    """mpv's `af`. The loudest boost is taken off first, so boosted bands do not clip."""
    parts = []
    if active(enabled, gains):
        top = max(0, *gains)
        graph = ([f"volume=-{top}dB"] if top else []) + [f"equalizer=f={hz}:t=o:w=1:g={g}" for hz, g in zip(BANDS, gains) if g]
        parts.append(f"@eq:lavfi=[{','.join(graph)}]")
    if night:
        parts.append(NIGHT_MODE)
    return ",".join(parts)
