"""Device checks for P14 (new library, settings pages, player panels). Written without the phone: the first run
may need tuning. The clips are the P12 ones (tools/shower_check.sh pushes them; version 2 has two subtitles)."""
from . import uix
from .checks import check, MANUAL, _scroll_find
from .checks_p11 import _tap_desc, _open_panel, _close_panel
from .checks_p12 import EP1, PORTRAIT, _find_desc, _find_desc_scroll, _need, _play
from .ctx import need


def _tap_need(ctx, desc, what):
    need(_tap_desc(ctx, desc), f"no '{desc}' ({what})")
    ctx.sleep(1.2)


@check("p14_library", "Home switches between grid and list; settings search finds a row (P14)")
def p14_library(ctx):
    ctx.launch_main()
    ctx.sleep(4)
    ctx.shot("home")
    first = "view_list" if _find_desc(ctx, "view_list", tries=1) else "view_grid"
    other = "view_grid" if first == "view_list" else "view_list"
    _tap_need(ctx, first, "the grid / list button")
    ctx.shot("home_other_view")
    _tap_need(ctx, other, "the button did not change after a tap")
    _tap_need(ctx, "settings", "the settings gear")
    ctx.shot("settings")
    _tap_need(ctx, "settings_subtitles", "the Subtitles page")
    ctx.shot("settings_subtitles")
    _tap_need(ctx, "search", "settings search")
    _tap_need(ctx, "search_field", "the search field")
    ctx.phone.text("hidden")
    ctx.sleep(1.5)
    ctx.shot("settings_search")
    need(uix.find(ctx.nodes(), text="Hidden folders"), "searching 'hidden' does not show Hidden folders")
    return "view button works both ways, settings pages and search open"


def _subtitle_on(ctx):
    """Opens the subtitle panel with a subtitle on (the language settings may start the clip without one)."""
    _open_panel(ctx, "sub", "Subtitles", "subtitle_panel")
    if not _find_desc(ctx, "sub_line_next", tries=1):
        tracks = uix.find_all(ctx.nodes(), regex=r"^sub_track_\d+$")
        need(tracks, "no subtitle track in the panel")
        ctx.phone.tap(*uix.center(tracks[0]))
        ctx.sleep(1.2)
        _open_panel(ctx, "sub", "Subtitles", "subtitle_panel_on")


@check("p14_second_sub", "Subtitles > Second subtitle shows another track at the top; Off removes it (P14)")
def p14_second_sub(ctx):
    _play(ctx, EP1, pause=True)
    _subtitle_on(ctx)
    w, h = ctx.size()
    x = int(w * 0.85) if w > h else w // 2
    ctx.phone.swipe(x, int(h * 0.8), x, int(h * 0.3), 300)
    ctx.sleep(1.0)
    chips = uix.find_all(ctx.nodes(), regex=r"^second_sub_\d+$")
    need(chips, "no second subtitle chip (does the clip have two subtitles? rerun tools/shower_check.sh)")
    m = ctx.log.mark()
    ctx.phone.tap(*uix.center(chips[0]))
    hit = ctx.log.wait(r"Second subtitle: secondary-sid=(\S+)", 5, since=m)
    need(hit and hit[1].group(1).isdigit(), "mpv did not take the second subtitle")
    ctx.sleep(1.0)
    ctx.shot("second_subtitle")
    m = ctx.log.mark()
    _tap_need(ctx, "second_sub_off", "Off chip")
    hit = ctx.log.wait(r"Second subtitle: secondary-sid=(\S+)", 5, since=m)
    need(hit and hit[1].group(1) == "no", "Off did not remove the second subtitle")
    _close_panel(ctx)
    return "second subtitle on and off (screenshot second_subtitle: lines at the top and the bottom)"


@check("p14_sub_style", "Subtitles > Style changes the look on the video at once (P14)")
def p14_sub_style(ctx):
    _play(ctx, EP1, pause=True)
    _subtitle_on(ctx)
    _tap_need(ctx, "subtitle_style", "Style chip")
    ctx.shot("style_before")
    _tap_need(ctx, "sub_box", "Dark box chip")
    ctx.shot("style_box_toggled")
    _tap_need(ctx, "sub_box", "Dark box chip, back")
    _close_panel(ctx)
    return "style panel opened, dark box toggled and put back (compare the two screenshots)"


@check("p14_time_left", "Tapping the length at the seek bar shows the time left (P14)")
def p14_time_left(ctx):
    _play(ctx, EP1, pause=True)

    def label():
        n = uix.find(ctx.controls_nodes(), desc="duration")
        need(n, "no 'duration' label at the seek bar")
        texts = uix.texts_in(ctx.nodes(), n.bounds)
        return n, (n.text or (texts[0] if texts else ""))

    n, before = label()
    ctx.phone.tap(*uix.center(n))
    ctx.sleep(1.0)
    n, after = label()
    ctx.shot("time_left")
    ctx.phone.tap(*uix.center(n))
    need(before.startswith("-") != after.startswith("-"), f"label did not switch: '{before}' -> '{after}'")
    return f"'{before}' -> '{after}' and back"


@check("p14_queue", "A video queued from the library plays before the next file of the folder (P14)")
def p14_queue(ctx):
    _need(ctx, PORTRAIT)
    ctx.launch_main()
    ctx.sleep(4)
    folder, _ = _scroll_find(ctx, desc="folder_vibeplayer-p12")
    need(folder, "folder vibeplayer-p12 not listed")
    ctx.phone.tap(*uix.center(folder))
    ctx.sleep(2.0)
    row, _ = _scroll_find(ctx, desc=f"video_{PORTRAIT}")
    need(row, f"{PORTRAIT} not listed")
    x, y = uix.center(row)
    ctx.phone.long_press(x, y)
    ctx.sleep(1.2)
    ctx.shot("video_menu")
    _tap_need(ctx, "queue_add", "Add to queue in the long-press menu")
    row, _ = _scroll_find(ctx, desc=f"video_{EP1}")
    need(row, f"{EP1} not listed")
    m = ctx.log.mark()
    ctx.phone.tap(*uix.center(row))
    need(ctx.wait_restart(m, 25), f"{EP1} did not start")
    ctx.sleep(1.5)
    m = ctx.log.mark()
    ctx.tap_center_button("next")
    hit = ctx.log.wait(r"Queue: skipping to (.*)$", 8, since=m)
    need(hit and hit[1].group(1).endswith(PORTRAIT), "Next did not take the queued video")
    need(ctx.wait_restart(m, 20), "the queued video did not start")
    return f"{PORTRAIT} queued from the library, Next played it instead of p12_ep02"


@check("p15_decoder", "More > Video decoder switches the playing file to software and back (P15)")
def p15_decoder(ctx):
    _play(ctx, EP1)
    start = ctx.log.wait(r"hwdec=(\S+)", 8, since=ctx.log.mark(), tag="VP-Check")
    need(start and start[1].group(1).startswith("mediacodec"), "the clip did not start on the hardware decoder")
    for choice, wanted in (("software", "no"), ("auto", "mediacodec")):
        _open_panel(ctx, "more", "More", "more_panel")
        row = _find_desc_scroll(ctx, f"decoder_{choice}")
        need(row, f"no decoder choice '{choice}' in More")
        m = ctx.log.mark()
        ctx.phone.tap(*uix.center(row))
        need(ctx.log.wait(rf"hwdec={wanted}\S* vo=", 15, since=m, tag="VP-Check"), f"decoder did not change to {wanted}")
        ctx.sleep(2)
        ctx.shot(f"decoder_{wanted}")
        _close_panel(ctx)
    return "hardware -> software -> hardware on the same file"


@check("p19_deinterlace", "More > Deinterlace switches on and off while the picture keeps moving (P19)")
def p19_deinterlace(ctx):
    _play(ctx, EP1)
    for wanted in ("true", "false"):
        _open_panel(ctx, "more", "More", "more_panel")
        row = _find_desc_scroll(ctx, "deinterlace")
        need(row, "no 'Deinterlace' row in More")
        m = ctx.log.mark()
        ctx.phone.tap(*uix.center(row))
        need(ctx.log.wait(rf"Deinterlace: {wanted} ", 8, since=m, tag="VP"), f"deinterlacing did not change to {wanted}")
        _close_panel(ctx)
        ctx.sleep(2)
        need(ctx.log.wait(r"state=playing", 10, since=ctx.log.mark(), tag="VP-Check"), "the video does not play on")
    return "on and off, plays on"


@check("p19_save_frame", "More > Save this frame puts a picture into Pictures/Vibe Player (P19; leaves one small picture there)")
def p19_save_frame(ctx):
    _play(ctx, EP1)
    _open_panel(ctx, "more", "More", "more_panel")
    row = _find_desc_scroll(ctx, "save_frame")
    need(row, "no 'Save this frame' row in More")
    m = ctx.log.mark()
    ctx.phone.tap(*uix.center(row))
    hit = ctx.log.wait(r"Save frame: saved=(\w+) (\d+)x(\d+)", 10, since=m, tag="VP")
    _close_panel(ctx)
    need(hit and hit[1].group(1) == "true", "the frame was not saved")
    kind = ctx.log.wait(r"Frame: (AVIF|PNG), (\d+) bytes", 2, since=m, tag="VP")
    return f"saved, {hit[1].group(2)}x{hit[1].group(3)}" + (f", {kind[1].group(1)} of {int(kind[1].group(2)) // 1024} KB" if kind else "")


@check("p20_no_video", "The player opened without a video goes to the library instead of a test file (P20)")
def p20_no_video(ctx):
    ctx.stop_app()
    m = ctx.log.mark()
    ctx.phone.start_activity(".ui.player.PlayerActivity")
    need(ctx.log.wait(r"PlayerActivity without a video: opening the library", 10, since=m, tag="VP"), "the player stayed open")
    return "library"


MANUAL.extend([
    ("p19_keys", "Keyboard or gamepad (P19)",
     "Connect a Bluetooth keyboard while a video plays: it plays on without a restart. Space pauses, arrows seek and change the volume, "
     "page up and page down change the chapter, [ and ] change the speed, c saves the frame. With a gamepad the arrows walk through the buttons while they show."),
    ("p23_jellyfin", "Jellyfin (P23)",
     "Network > Add > Jellyfin with a server on this Wi-Fi: libraries and posters show. Play a film for a minute, leave: the position shows on the "
     "server's own page. Move it there, open the library here again: it goes on from there. Long-press > Mark as watched shows on both."),
    ("p24_pictures", "Pictures in a network folder (P24)",
     "Network > an SMB or SFTP folder with videos, tap the picture button at the top: the rows get pictures. On mobile data it only says why not."),
    ("p22_save", "Save a network video (P22)",
     "Network > a saved SMB or SFTP source, long-press a large video > Save to this phone. Close the app, switch Wi-Fi off for 20 seconds and on "
     "again: the notification goes on to 100 %. The video is in the library under Vibe Player and plays. Cancel another one half way."),
    ("p19_interlaced", "A real interlaced video (P19)",
     "Play a TV recording or a 1080i channel with comb lines, More > Deinterlace: the lines go away and motion gets smoother."),
    ("p15_devices", "Decoder choice on another phone (P15)",
     "Install on a phone with another chip. Settings > Playback > Video decoders names the chip and lists its decoders. Play an "
     "AV1, HEVC and H.264 file for a minute each: logcat VP 'Device:' and the debug overlay show the choice, few dropped frames."),
    ("p14_resume_shortcut", "Resume last video from the launcher and Quick Settings (P14)",
     "Long-press the app icon > Resume last: the last half-watched video opens where it stopped. Edit Quick Settings, add "
     "'Resume video', tap it: the same. With nothing half-watched it says 'Nothing to resume' and opens the library."),
    ("p14_blocked", "Blocked network notice (P14)",
     "App info > Mobile data and Wi-Fi > network access off, then open Network: 'Android is blocking this app's network' "
     "shows; turn it back on and the notice goes away by itself."),
    ("p14_rescan", "Scan this folder again (P14)",
     "Copy a video into a folder with a file manager, open the folder, sort menu > Scan this folder again: it appears, marked NEW."),
    ("p14_net_continue", "Network video in Continue Watching (P14)",
     "Watch a minute of a video from a saved server, go home: it is in Continue Watching with a cloud icon and opens where it stopped."),
])
