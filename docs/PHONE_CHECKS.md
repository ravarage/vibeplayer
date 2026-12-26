# Checks on the phone before 0.10.0

Run `tools/shower_check.sh` first; it needs no hands (P41-01). Then go down this list; it need not be in one go. The number is the task in TASKS.md with the
exact acceptance. Write what fails as "P73-01: what happened"; what is not mentioned counts as fine.

## 1. Opening videos
- [ ] A wide film turns the screen to landscape once, a clip filmed upright stays upright; also after Home and back (P42-01, P74-01).
- [ ] Open a video while another one plays in the background (P44-01).
- [ ] Next, next, back quickly, then Home: every video goes on where it was, with its own tracks and chapters (P69-01, P70-02).
- [ ] From a file manager or a chat app: the real name shows and it plays; add a subtitle file with the picker (P70-01).
- [ ] A video with an emoji in its name (P49-02), a video without sound, locked and unlocked (P49-03).
- [ ] A live TV channel has sound soon after its picture (P86-01).
- [ ] New install: the videos permission and the notification question each come once, and playing starts after "Allow" (P87-01), also after ten seconds of waiting (P88-01).
- [ ] `adb logcat -s VP-Perf` shows one `Format detection for` line for each opened video (P71-01).

- [ ] A file without chapters shows no chapter button and no ticks (P4-15).

## 2. Gestures and controls
- [ ] All gestures once (P62-01), the rotate and aspect buttons, loading a subtitle file (P80-01), the statistics overlay, turning the phone, or coming back from background audio, and pausing at once (P81-01), a half-watched video with its own speed and tracks opened again (P82-01), every button of the player once (P83-01), the pictures in the library and in a folder (P84-01), the sliders of Picture, Equalizer and Subtitle style and the three searches (P85-01), hold for double speed, frame step, A-B repeat, deinterlacing, a bookmark and the speed of a folder (P89-01), double taps (P67-01), pinch near an edge (P46-01), swipe to seek (P46-03).
- [ ] Pause, Home, back to the player, three times: the picture is there each time (P90-01).
- [ ] A file with two sound tracks: choose the second. Only that row has the check mark, also after opening the file again (P91-01).
- [ ] Tap, double tap (and more taps on the same side), swipe sideways, brightness, volume, pinch and hold work as before (P92-01).
- [ ] In a dark room: the first brightness swipe starts at the brightness the screen has (P72-01).
- [ ] A half-watched video with its own speed, tracks, delays and aspect ratio: switch between Efficient and Quality, all of it stays (P79-01).
- [ ] The speed slider (P72-02); lock, wait, touch, unlock (P48-03).
- [ ] Hold the seek bar at the end of an episode until the next one starts, then let go: it does not jump (P71-02).
- [ ] Zoom in, go to the next video: no zoom (P44-05). Let the last video end and press Play (P44-03).
- [ ] Another audio track and subtitle, then the next episode has them too (P63-01).
- [ ] A shader preset (P67-01); a second subtitle while switching to Quality mode.
- [ ] Hold the right half for the fast speed with the volume up (P3-09). The volume swipe past 100 % with the boost on (P11-02).
- [ ] Listen: night mode (P11-03), the equalizer (P11-12). ViPER4Android lists the app (P11-09).
- [ ] Picture settings (P11-10), subtitle style (P11-11), automatic skipping of openings (P11-01), the statistics overlay on two formats (P12-09).
- [ ] Shaders are visible and go away again; Snapdragon GSR on a 720p clip looks sharper (P8-01, P8-03).
- [ ] TalkBack for a minute (P53-01).

## 3. Background, mini player, other apps
Swipe the app away first, so that the first video starts it (P44-08).
- [ ] A phone call: pauses, and goes on after it. Unplug headphones: pauses (P5-03, P31-01).
- [ ] The buttons of the notification, of the lock screen and of a headset (P5-02). Swipe the app away while it plays: the notification goes (P5-05).
- [ ] Landscape and reversed landscape (P5-01). The resume shortcut and tile (P14-06).
- [ ] Music in another app after the call, then Play (P44-09); the same with a paused video while switching Efficient/Quality (P47-04).
- [ ] Background audio on, leave with Back: the next episode follows (P43-01).
- [ ] Pause for more than five minutes: the screen goes off (P43-02).
- [ ] Mini player with the screen off and on (P44-02). Pause, turn the phone both ways, once into the mini player: the whole picture, and its three buttons work (P45-01, P79-01).
- [ ] Rename the video that is in the mini player (P54-01). Tap the app icon while a video from a file manager is in the mini player (P55-02).
- [ ] Notifications and Back swipes during a video (P48-02). The resume tile while turning the phone (P68-01).

## 4. Library and files
Use copies of videos.
- [ ] Rename a half-watched video, allow it and press Back at once: position and bookmarks are there (P73-01). Rename one to "Dr. Who" (P45-05).
- [ ] Search, the played mark, rename and delete with Android's question, hiding a folder (P11-07, P11-13, P12-05, P12-06).
- [ ] Copy a video to the phone, "Scan again": it is there (P14-02). A queued video follows "Up next" (P14-04).
- [ ] Rename a queued video (P47-02); delete the video that plays (P59-01).
- [ ] The library while many files are scanned (P49-01); thumbnails after a restart (P64-01).
- [ ] Back up while a video plays, restore once (P45-02, P57-01). The settings pages (P58-01).
- [ ] Last, on a fresh install or after clearing the permission: refuse access to the videos twice (P65-01).

## 5. Network
- [ ] One source of each type you use: open, play, seek (P13-02). "Open with" from a browser (P13-01). A 4K file plays in hardware (P15-04).
- [ ] Jellyfin: posters, position, watched, next up (P23-01). Pictures in an SMB or SFTP folder (P24-01). Save a video from there (P22-01).
- [ ] An interlaced channel: deinterlacing is remembered (P22-02).
- [ ] The sources in use list the same as before (P50-01). A network folder again after a film (P45-03).
- [ ] Tap a network video and press Home at once (P44-04); Back at once while it opens (P48-01).
- [ ] Next on a slow source, then a local video at once (P44-07). Wi-Fi off and on during an SFTP video, then seek (P45-04).
- [ ] A link with a password, twice (P46-02). A server typed as `sftp://user:password@server` (P61-01).
- [ ] Change the font size while the network source form is open (P44-06).
- [ ] Subtitle files next to a video on a server: change the decoder, open it again (P47-03), listed once (P55-01), the chosen one stays (P56-01).
- [ ] Save such a video: its subtitles are there offline (P51-01), also after a rename (P52-01).
- [ ] A web folder on Apache with "It's A.mkv" and "Tom & Jerry.mkv" lists and plays both (P45-07).
- [ ] A live channel: seek bar (P47-01), swipe (P46-03), pause from the lock screen, Home while it plays (P44-10).
- [ ] Jellyfin over a slow connection, close the player: the server has the last position (P77-01).

## 6. With other devices
- [ ] A TV or Kodi: play with subtitles, the next episode (P36-01, P38-01, P38-02); another video meanwhile, a rename, a delete (P60-01).
      The next episode on the TV never starts on the phone (P40-03).
- [ ] A keyboard or gamepad: the keys (P19-03, P39-02, P40-01). Subtitles named `E1.srt`, `E2.srt` (P40-02).
- [ ] Any older or slower phone, or one with another chip: it starts, plays in hardware, a slow one is smooth (P15-01, P15-02, P15-05, P17-01, P19-04,
      P29-03, P30-01, P34-01, P35-02).
- [ ] A Linux phone: `vibeplayer --decoders` (P16-01, P17-02, P29-02); closing a video far down in a long folder keeps the place (P75-01);
      "next" on the lock screen keeps the mini player small (P76-01). Minimize during "Up next": the next video waits, with its picture (P45-06). Play from a NAS, leave the
      Wi-Fi, open the app: the home screen shows at once (P66-01).

## 7. Measurements, whenever there is time
- [ ] "Straight to the screen": battery use against Hardware (P37-01, P39-01). 4K with the renderer Vulkan (P35-01).
- [ ] Battery A/B: `mpv_opts 'vd-lavc-o=operating_rate=60,frame_rate=24,priority=0'`.
- [ ] Idle use, memory, tuned against generic libraries (P7-06, P7-07, P9-02).

## Covered by `tools/shower_check.sh`
These need no hands; when it passes, read the rows of these tasks in PROGRESS.md for what else they ask: P7-04, P14-01, P14-03, P14-05, P15-03,
P18-01, P19-01, P19-02, P20-01, P20-02, P25-01, P26-01, P27-01, P29-01, P31-02, P32-01, P33-01, P34-02.
