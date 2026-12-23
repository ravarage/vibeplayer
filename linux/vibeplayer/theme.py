"""The look of the Android app: the palette of its VibeTheme.kt (FallbackColors) and the sizes of its screens, as GTK CSS."""
import re

COLORS = {
    "background": "#121318", "error": "#F2B8B5", "errorContainer": "#8C1D18", "inverseOnSurface": "#1A1B20",
    "inversePrimary": "#475D92", "inverseSurface": "#FAF8FF", "onBackground": "#E2E2E9", "onError": "#601410",
    "onErrorContainer": "#F9DEDC", "onPrimary": "#152E60", "onPrimaryContainer": "#D9E2FF", "onSecondary": "#2A3042",
    "onSecondaryContainer": "#DCE2F9", "onSurface": "#E2E2E9", "onSurfaceVariant": "#C5C6D0", "onTertiary": "#412742",
    "onTertiaryContainer": "#FDD7FA", "outline": "#8F9099", "outlineVariant": "#44464F", "primary": "#B0C6FF",
    "primaryContainer": "#2F4578", "scrim": "#000000", "secondary": "#C0C6DC", "secondaryContainer": "#404659",
    "surface": "#121318", "surfaceBright": "#38393F", "surfaceContainer": "#1E1F25", "surfaceContainerHigh": "#282A2F",
    "surfaceContainerHighest": "#33343A", "surfaceContainerLow": "#1A1B20", "surfaceContainerLowest": "#0C0E13",
    "surfaceDim": "#121318", "surfaceTint": "#B0C6FF", "surfaceVariant": "#44464F", "tertiary": "#E0BBDD",
    "tertiaryContainer": "#593D59",
}

# {name} is a palette colour, {name/40} the same at 40 %.
_CSS = """
@define-color accent_bg_color {primary};
@define-color accent_fg_color {onPrimary};
@define-color accent_color {primary};
@define-color window_bg_color {background};
@define-color window_fg_color {onSurface};
@define-color view_bg_color {background};
@define-color view_fg_color {onSurface};
@define-color popover_bg_color {surfaceContainer};
@define-color dialog_bg_color {surfaceContainerHigh};

window { background: {background}; color: {onSurface}; font-family: Roboto, "Roboto Flex", "Noto Sans", Inter, Cantarell, sans-serif; font-size: 14px; }
scrolledwindow, viewport, gridview, listview, flowbox { background: none; }
gridview > child, listview > row, flowbox > flowboxchild { padding: 0; margin: 0; background: none; border-radius: 0; outline: none; }
scrollbar { opacity: .5; }

.plain { background: none; border: none; box-shadow: none; outline: none; padding: 0; margin: 0; min-width: 0; min-height: 0; font-weight: normal; color: inherit; }
.tap:hover { background-image: linear-gradient({onSurface/5}, {onSurface/5}); }
.tap:active { background-image: linear-gradient({onSurface/12}, {onSurface/12}); }
.plain:focus-visible { outline: 2px solid {primary/70}; outline-offset: -2px; }

.display { font-size: 24px; line-height: 32px; font-weight: 400; }
.title-l { font-size: 22px; line-height: 28px; font-weight: 700; }
.title-m { font-size: 16px; line-height: 24px; font-weight: 700; }
.body-l { font-size: 16px; line-height: 24px; letter-spacing: .4px; }
.body-m { font-size: 14px; line-height: 20px; letter-spacing: .25px; }
.body-s { font-size: 12px; line-height: 16px; letter-spacing: .4px; }
.t15 { font-size: 15px; } .t13 { font-size: 13px; } .t11 { font-size: 11px; }
.semi { font-weight: 600; } .bold { font-weight: 700; } .medium { font-weight: 500; }
.muted { color: {onSurfaceVariant}; }
.accent { color: {primary}; }
.error { color: {error}; }
.numeric { font-feature-settings: "tnum"; }

.bar { min-height: 64px; padding: 0 4px; }
.icon-button { min-width: 48px; min-height: 48px; border-radius: 24px; }
.icon-button.small { min-width: 36px; min-height: 36px; border-radius: 18px; }
.search text, text.search { font-size: 20px; background: none; }

.thumb { background: {surfaceContainerHighest}; border-radius: 12px; }
.thumb.r10 { border-radius: 10px; } .thumb.r14 { border-radius: 14px; }
.badge { background: rgba(0,0,0,.75); color: white; font-size: 10px; font-weight: 600; border-radius: 4px; padding: 1px 5px; }
.badge.new { background: {tertiary}; color: {onTertiary}; }
.watched { background: {primary}; color: {onPrimary}; border-radius: 9px; min-width: 18px; min-height: 18px; }
.play-dot { background: rgba(0,0,0,.6); color: white; border-radius: 20px; min-width: 40px; min-height: 40px; }
.dim { color: {onSurfaceVariant/60}; }
.folder-icon { color: {primary/80}; }
progressbar.watch, progressbar.watch trough, progressbar.watch progress { min-height: 3px; min-width: 0; border-radius: 0; border: none; box-shadow: none; padding: 0; margin: 0; }
progressbar.watch trough { background: rgba(0,0,0,.55); }
progressbar.watch progress { background: {primary}; }

.tile { background: {secondaryContainer}; color: {onSecondaryContainer}; border-radius: 12px; min-width: 42px; min-height: 42px; }
.group { background: {surfaceContainer}; border-radius: 20px; padding: 6px 0; }
.group-title { font-size: 14px; font-weight: 700; color: {primary}; padding: 8px 4px; }
.row { padding: 11px 16px; }
.warning { background: {errorContainer}; color: {onErrorContainer}; border-radius: 20px; padding: 16px; }

switch { background: {surfaceContainerHighest}; border: 2px solid {outline}; border-radius: 16px; min-height: 28px; padding: 0; box-shadow: none; }
switch > slider { background: {outline}; border-radius: 8px; min-width: 16px; min-height: 16px; margin: 6px 4px; box-shadow: none; }
switch:checked { background: {primary}; border-color: {primary}; }
switch:checked > slider { background: {onPrimary}; border-radius: 12px; min-width: 24px; min-height: 24px; margin: 2px 0; }
switch.panel-switch { min-height: 22px; }
switch.panel-switch > slider { min-width: 12px; min-height: 12px; margin: 5px 4px; } switch.panel-switch:checked > slider { min-width: 18px; min-height: 18px; margin: 2px 3px; }
checkbutton radio { border-color: {onSurfaceVariant}; } checkbutton radio:checked { background: {primary}; color: {onPrimary}; border-color: {primary}; }
entry { background: none; border: 1px solid {outline}; border-radius: 4px; box-shadow: none; min-height: 54px; padding: 0 16px; font-size: 16px; outline: none; }
entry:focus-within { border: 2px solid {primary}; padding: 0 15px; outline: none; }
popover.menu contents, popover contents { background: {surfaceContainer}; border-radius: 8px; padding: 8px 0; border: none; }

.pill { background: {primary}; color: {onPrimary}; font-size: 14px; font-weight: 500; border-radius: 20px; min-height: 40px; padding: 0 24px; }
.pill:disabled { opacity: .4; }
.pill.tonal { background: {secondaryContainer}; color: {onSecondaryContainer}; }
.text-button { color: {primary}; font-size: 14px; font-weight: 500; border-radius: 20px; min-height: 40px; padding: 0 12px; }
.text-button:disabled { opacity: .4; }
.text-button.error { color: {error}; }

.scrim { background: rgba(0,0,0,.5); }
.dialog { background: {surfaceContainerHigh}; border-radius: 28px; padding: 24px 24px 18px 24px; }
.sheet { background: {surfaceContainerLow}; border-radius: 28px 28px 0 0; padding: 0 0 12px 0; }
.handle { background: {onSurfaceVariant/40}; border-radius: 2px; min-width: 32px; min-height: 4px; margin: 22px 0; }
toast { background: {inverseSurface}; color: {inverseOnSurface}; border-radius: 24px; }

.video { background: black; color: white; }
.shade { background: rgba(0,0,0,.27); }
.top-shade { background: linear-gradient(to bottom, rgba(0,0,0,.8), transparent); padding: 24px 16px; }
.bottom-shade { background: linear-gradient(to top, rgba(0,0,0,.8), transparent); padding: 20px 16px; }
.bar-chip { background: rgba(255,255,255,.13); color: white; font-size: 13px; font-weight: 700; border-radius: 10px; padding: 7px 10px; }
.bar-chip.on { background: {primary/22}; color: {primary}; }
.center-button { background: rgba(0,0,0,.53); color: white; border-radius: 28px; min-width: 56px; min-height: 56px; }
.center-button.big { border-radius: 36px; min-width: 72px; min-height: 72px; }
.center-button:disabled > image { opacity: .35; }
.step-button { background: rgba(255,255,255,.2); color: white; border-radius: 8px; padding: 6px 14px; }
.time { font-size: 14px; font-weight: 500; color: white; }
.time.end { color: #CCCCCC; padding: 4px 6px; border-radius: 6px; }
.scrub-label { background: rgba(34,34,34,.87); color: white; font-size: 12px; font-weight: 700; border-radius: 6px; padding: 3px 6px; }
.level { background: rgba(0,0,0,.7); color: white; border-radius: 24px; padding: 12px 0; min-width: 48px; }
.level label { font-size: 12px; font-weight: 600; color: {primary}; }
.level.boost label { color: #FFB74D; }
.level levelbar block { min-width: 4px; min-height: 4px; border-radius: 2px; border: none; }
.level levelbar trough { background: rgba(255,255,255,.25); border-radius: 2px; padding: 0; border: none; min-width: 4px; }
.level levelbar block.filled { background: {primary}; } .level.boost levelbar block.filled { background: #FFB74D; }
.level levelbar block.empty { background: none; }
.shade-level { background: black; }
.track-reset { border-radius: 6px; }
.video .muted { color: rgba(255,255,255,.75); } .panel .muted { color: {onSurfaceVariant}; }
.osd { background: rgba(0,0,0,.7); color: white; border-radius: 12px; padding: 8px 16px; font-size: 16px; font-weight: 700; }
.osd.small { font-size: 14px; } .osd.failure { font-weight: 400; } .waiting { color: white; }
.osd.zoom { font-size: 12px; border-radius: 16px; padding: 6px 12px; }
.osd.hold { background: rgba(30,30,30,.8); border-radius: 17px; padding: 6px 14px; font-size: 14px; font-weight: 600; }
.skip-side { background: rgba(0,0,0,.33); color: white; font-size: 15px; font-weight: 700; }
.skip-side.left { border-radius: 0 999px 999px 0; } .skip-side.right { border-radius: 999px 0 0 999px; }
.unlock { background: rgba(30,30,30,.8); color: white; border-radius: 24px; padding: 10px 16px; font-size: 15px; font-weight: 700; }
.card { background: rgba(0,0,0,.8); border: 1px solid rgba(255,255,255,.2); border-radius: 12px; color: white; padding: 12px; box-shadow: none; }
.card.resume { padding: 6px 6px 6px 14px; font-size: 13px; }
.card-button { background: rgba(255,255,255,.15); color: white; font-size: 13px; font-weight: 600; border-radius: 8px; padding: 7px 12px; }
.card-button.on { background: {primary}; color: {onPrimary}; }
.skip-button { background: rgba(0,0,0,.7); color: white; border: 1px solid rgba(255,255,255,.3); border-radius: 8px; padding: 8px 14px; font-size: 13px; font-weight: 700; }
.mini { border-radius: 14px; border: 1px solid {outlineVariant}; }

.panel-scrim { background: rgba(0,0,0,.33); }
.panel { background: {surfaceContainerHigh/96}; color: {onSurface}; border-radius: 16px 16px 0 0; }
.panel.side { border-radius: 16px 0 0 16px; }
.panel-title { font-size: 16px; font-weight: 600; }
.chip { background: {onSurface/10}; color: {onSurface}; font-size: 12px; font-weight: 500; border-radius: 8px; min-height: 24px; padding: 6px 10px; }
.chip.on { background: {primary}; color: {onPrimary}; font-weight: 600; }
.track { border-radius: 8px; padding: 7px 12px; min-height: 30px; color: {onSurface}; }
.track .body-m, .track .t11 { line-height: 24px; }
.track.on { background: {primary/15}; color: {primary}; }
.section { font-size: 11px; font-weight: 500; color: {onSurfaceVariant}; padding: 6px 0 2px 12px; line-height: 20px; }
.round-step { background: {onSurface/10}; border-radius: 16px; min-width: 32px; min-height: 32px; font-size: 18px; font-weight: 700; }
.preview { background: linear-gradient(135deg, #2E5E8C, #8C6A4E, #3C6C5A); border-radius: 14px; min-height: 104px; }
"""


def _color(match):
    name, alpha = match.group(1), match.group(2)
    value = COLORS[name]
    return f"alpha({value}, {int(alpha) / 100:g})" if alpha else value


def css():
    return re.sub(r"\{(\w+)(?:/(\d+))?\}", _color, _CSS)
