# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.10.0] - unreleased (versionCode 8)

Built in a cloud session without the phone; `tools/shower_check.sh` runs the device checks.

### Added
- **Play on a TV (P36)**: More > Play on a TV finds the DLNA TVs and boxes in the Wi-Fi and plays the video there from the same place, with
  pause, seeking and a notification. Continue here goes on from where the TV was. Works for files on the phone and for network sources;
  the phone passes the file on, so no password reaches the TV. The TV must know the format. A subtitle file (SRT)
  chosen in the player goes along, where the TV supports it (old encodings are converted). At the end the next episode follows on the TV, by the same rules as on the
  phone (Auto-play next, the queue, the sleep timer). Also in the Linux app.
- **Best settings for each phone (P15)**: the app reads the phone's video decoders and graphics chip, starts with what
  suits them, counts dropped frames and changes the setup for the next video when it stutters.
- **AV1 in hardware** on phones that have a decoder for it.
- **Choice of decoder**: Hardware, Hardware copied (for phones that show a green, broken or black picture) or Software; per format in
  Settings > Playback > Video decoders, and for the current video in More > Video decoder.
- **Straight to the screen (P37)**, a fourth decoder choice: the decoder draws on the screen without the graphics chip. Meant to save
  battery, and the phone shows HDR its own way. Subtitles are plain text then. Videos that need more (picture subtitles, a turned
  video, deinterlacing, shaders, picture settings) go back to the graphics chip by themselves. On the 778G: no dropped frames at 4K 60 fps, 36% processor use instead of 46%. Off by default.
- **VP8, MPEG-2 and MPEG-4 in hardware** as a choice in Settings > Playback > Video decoders, on phones that have the decoder. Software
  stays the default for these old formats.
- **Vulkan without copying** (new; on the 778G the picture is right, but 4K 60 fps in Quality mode still drops most frames, so OpenGL stays the default there): with the renderer set to Vulkan, videos above 1440p go from the hardware
  decoder straight to the graphics chip. Copying them dropped most frames. Other phones than the 778G also try it by themselves when
  OpenGL stutters.
- **Dolby Vision**: files with a normal picture underneath play like any HEVC video. Profile 5 files, green and purple before, are
  decoded in software to get the right colors (Android only; the Linux app says that it cannot show them).
- **One APK for every 64-bit phone**: it carries fast and generic libraries and picks the right ones at start.
- **Android 8 and newer**: the app no longer needs Android 17. What needs a newer Android is used and shown only there.
- **Linux phones** (experimental): a separate GTK 4 app for postmarketOS, Mobian and Ubuntu Touch in `linux/` with the same screens,
  gestures and settings. Tested on a PC only.
- **Deinterlacing (P19)**: TV recordings and channels without comb lines. Automatic when decoded in software, More > Deinterlace for
  the rest.
- **Jellyfin** as a saved source: libraries with posters, Continue watching and Next up, and the watched state both ways (what you watch
  here shows on the server, and a video started elsewhere goes on where it stopped). Long-press to mark watched or not watched.
- **Pictures in network folders**: the picture button at the top loads a frame of each video, on Wi-Fi only.
- **Save network videos to the phone**: long-press a video in a network folder > Save to this phone. Its subtitle files come along (P51; on Android they are all called .srt). It goes on with the app closed,
  continues after a dropped connection, and lands in Movies/Vibe Player. Progress and cancel are in the notification and on the
  Network screen.
- **Headset buttons skip** (Settings > Controls): next and previous on earbuds jump in the video instead of changing it. The skip
  buttons of the notification and the mini player now jump as far as a double tap does, no longer always 10 seconds.
- **Save this frame**: More > Save this frame puts the picture, subtitles included, into Pictures/Vibe Player, as a
  small AVIF file (PNG before Android 14, or by choice in Settings > Picture).
- **Subtitle files without a language in their name** ("Episode 2.srt"): chosen once, they stay on for the next episodes, and they
  come up by themselves when the audio is in a foreign language or full subtitles are the default.
- **Keyboard, gamepad and remote** in the player: space, arrows, j k l, n, p, page up and down
  (chapters), comma, period, [ ], a, c, v (next subtitle) and b (next audio track); also the subtitle and audio buttons of a remote.
  Meta + / lists them (? in the Linux app). Connecting one no longer
  restarts the video.
- **Lighter software decoding** as the last resort on phones that drop frames with every other setup.
- **Play queue (P14-04)**: long-press a video > Play next or Add to queue; queued videos play before the next file
  of the folder. More > Queue in the player shows, reorders and clears it. It lasts until the app is closed.
- **Second subtitle (P14-05)**: Subtitles > Second subtitle shows another track at the top along with the first;
  its language is used for the next videos too.
- **Subtitle style in the player (P14-05)**: Subtitles > Style changes size, height, color, outline, bold and box
  while the video shows the result.
- **Resume last video (P14-06)**: an app shortcut and a Quick Settings tile.
- **Mark as watched / not watched** in a video's long-press menu; new videos carry a NEW mark for a week.
- **Time left**: tap the length at the seek bar.
- **Network videos in Continue Watching**, and a notice in Network when Android blocks the app's network.

### Changed
- **Hardware decoding on phones other than the 778G**: the decoder is told the video's frame rate and that it plays in real time, so the
  phone can choose its clocks. The 778G keeps its measured setup until a battery test.
- **New library (P14-02)**: folders as covers or a list, videos as a list or a grid, larger Continue Watching cards.
- **Settings in pages (P14-03)**: Playback, Gestures and controls, Audio, Subtitles (with a preview), Picture,
  Library and backup, and a search over all of them.
- Drawn icons everywhere instead of emoji.
- Searching and sorting a folder run off the main thread.
- **Opening a video**: its format is read once instead of twice (P71).
- **Seek bar**: a video that ended while the finger was still on the bar made the next one start from 0:00 instead of its saved position (phone and Linux app).
- **Brightness swipe**: starts from the brightness the screen has. It started from 50 %, so the first swipe in a dark room lit the screen up.
- **Speed slider**: a late answer of the player could move it back while the finger was on it, and the older speed was saved for the video.
- **Linux app, panels**: a bookmark is where the video is when Here is tapped, not where it was when the panel opened; "Reset" for the picture shows as soon as something is changed.
- **Jellyfin on a slow server**: old positions no longer wait in line before the newest one, which could be lost when the app closed.
- **Linux app, previews**: a file that hangs the preview maker no longer stops all other previews.
- **Linux app, mini player**: "next" on the lock screen or a headset keeps it small instead of opening the whole player.
- **Linux app, Network**: a half-typed link stays when the search for media servers ends.
- **Linux app, long folders**: closing a video keeps the place in the list instead of going back to the top, and search results show what was watched or renamed.
- **Turning the screen**: on a slow phone the player could turn upright and back when a video started, and take mpv's empty window for the video's shape.
- **Rename and delete**: leaving the screen right after Android's question could stop the app before the saved position and bookmarks had moved to the new name; they were lost.
- **Continue Watching from a slow server**: when another video was opened meanwhile, the late answer no longer takes its place.
- **More time to tap**: the controls, the unlock button and the skip button stay as long as set in Android's Accessibility, "Time to take action".
- **SFTP library** JSch 2.28.9 to 2.28.10 (P70).

### Fixed
- AV1 at 60 fps or 4K dropped many frames on the 778G: it is drawn with OpenGL there now (1080p 60 fps: about 290 dropped frames in 15 s, now 10-17).
  Quality mode keeps Vulkan for normal episodes, so Anime4K still works on them.
- H.264 10-bit on Vulkan used seven times the processor time it needs.
- "Skip opening" and "Resumed at" lay on top of an open panel and covered its rows.
- While the phone was busy for a moment, a tap or a swipe on the right half could count as holding, and play at double speed for an instant.
- The audio panel could show the check mark on two tracks.
- A saved subtitle whose video name has no ending got a wrong second name ("Film (1).Film").
- The speed panel's round buttons and the close button of the statistics have spoken names; a sideways swipe over an hour reads "1:15:00".
- A video paused before the player was left could stay black after coming back, until Play.
- A web folder that leads on to another server no longer gives that server the user name and password; channel lists and DLNA servers can name
  only network addresses.
- A video that hung while the player was left stayed black when it was opened again; it now goes on where it was.
- A video paused right after opening, before its first picture, stayed black.
- Linux app: the library was empty on phones without configured special folders; it shows `~/Videos` now.
- **After a stuck decoder or graphics driver (P70)**: when the player had moved the next video to a new engine, the old one could still wake up and load it there a second
  time. A video from another app or an SFTP, SMB or FTP server could then fail to open.
- **Linux**: a source changed to another server or user left the old password in the keyring (P70).
- `tools/shower_check.sh` left the results of the newer checks (p15, p19, p20, `p13_m3u_channels`) out of its last lines (P70).
- **The moment after another video was asked for (P69)**: mpv still tells about the old one then. Its position could be saved for the new video, and its tracks could be
  taken for the new one's when subtitle files are added.
- **Scrolling over a slider (P68, Linux app)**: a scroll of the settings or of a panel that began on a slider changed its value, for instance the subtitle size.
- **Resume video while the phone turns (P68)**: the shortcut and the tile could say "Nothing to resume" and open the library on top of the video.
- **A swipe while the next video opens (P67)**: lifting the finger moved the new video to the place meant for the one before. The swipe ends with its video now, as in
  the Linux app.
- **A NAS out of reach (P66, Linux app)**: when a mounted server did not answer (the phone left the house), the home screen and the player could stand still while the
  app looked for its files. It does not ask a server on the way any more. A folder with many videos is no longer read again at every pause or chapter.
- **Access to the videos (P65)**: after the question had been refused twice, Android does not show it again and "Grant Permission" did nothing. Now the button
  leads to the app's page in the settings, and what is allowed there counts as soon as you come back; the Network screen notices it too.
- **Thumbnails (P64)**: the pictures of videos that were deleted, moved or changed stayed in the app's cache until Android cleared it; now the 6000 newest files
  are kept. On Android 8 to 10 they are saved as WebP too, not as PNG many times the size.
- **Next pressed twice quickly (P64, Linux app)**: for some milliseconds after a video opened, the player still told the place and the chapters of the one before; they
  could be saved for the new video, or skip a part of it.
- **A-B repeat and sleep timer (P63, Linux app)**: after setting only point A the video already repeated from there to its end; B set before A cleared both. The
  sleep timer "End of video" never came when the video was repeated. Now as on Android.
- **A track chosen just before the next video opens (P63)** could be remembered with the name of a track of the next video (Android).
- **Gestures that are cut off (P62)**: the seek, brightness or volume display stayed on the screen when the lock or something else ended the swipe. Linux
  app: a video that began while a finger held for fast playback got the speed of the one before.
- **Lock screen after a jump (P62, Linux app)**: it showed the place from before the jump, and heard nothing of jumps by key, chapter or bookmark.
- **A sign-in typed into the server name (P61)**: "me:secret@nas" or "sftp://me:secret@nas:2222/films" as the server of an SFTP, SMB or FTP source did
  not connect and left the password readable in the app's own files. It is taken apart into server, port, folder and user now; Android keeps the password
  encrypted, the Linux app asks for it. Sources saved like that before are put right at the next start.
- **Play on a TV with another video or a changed file (P60)**: opening another video on the phone lost the place the TV had reached (Android); a second
  video sent to the TV could be stopped by the end of the first one (Linux) or start with the first one's position (Android); a file renamed
  meanwhile could not be read by the TV any more, and a deleted one played on. A video renamed while it plays can be sent to a TV now.
- **Deleting the playing video (P59)**: it played on in the mini player, and its history came back with the next save. The player closes now, in both apps.
- **Rename (P58)**: when Android kept a video's old name, its place, tracks and bookmarks were lost; they stay, and the app says that it could not rename.
- **Backup while a video plays (P57)**: the history could be copied in the middle of a write, which makes a broken backup. It is copied in one piece now.
- **The chosen subtitle (P56)**: a new subtitle file next to a video could take the number of the one chosen before, and was shown in its place.
- **Loaded subtitle files (P56)**: the Linux app forgot a subtitle file loaded by hand; it comes back with its video now, as on Android.
- **Linux, locked screen (P56)**: a video that started out of sight after one without sound decoded its picture for nobody.
- **Library inside the mini player (P55)**: with a video opened from a file manager in the mini player, the app's icon opened the library inside that
  small window and stopped the video. It opens in full now, and the video plays on.
- **Subtitles listed twice (P55)**: files next to a video that mpv finds by itself were added again when their folder is also a subtitle folder.
- **Search (P54)**: Kurdish and Persian letters find file names written with the Arabic ones that look the same (ک and ك, ی and ي), and the
  other way round; so do Arabic digits and full-width Japanese letters.
- **Renaming (P54)**: a video renamed while it plays in the mini player keeps its position, and a name can change only its capitals ("ep01" to
  "Ep01"), which phone storage and memory cards refused as "already there".
- **Saving to the phone again (P53)**: a video whose old file was deleted as root or from a PC failed with "UNIQUE constraint failed", and its
  subtitles were left out. Saved subtitles in an old encoding are converted with the "Subtitle encoding" setting.
- **Screen readers (P53)**: TalkBack reads "Play or pause", "Previous video", "Close" and the names of the videos instead of technical names such as
  "play_pause"; sliders say what they set, the seek bar says the time (in the Linux app too), and a panel is no longer one big button.
- **Rename and delete (P52)**: the subtitle files of a video get its new name too, and saved ones are deleted with the video. On Android 11 and newer
  only those that the app saved itself: it may not see others.
- **Linux app (P51)**: subtitle files show up and load on SFTP, SMB, FTP and WebDAV folders too.
- **Back while a server is still opening a video (P48)**: the connection stayed open until the app was closed.
- **Swipes from the edge of the screen (P48)**, for the notifications or Back, no longer change the brightness, the volume or the place in the video (both apps).
- **Videos without sound (P49)**: locking the screen or leaving the app counted as the end of such a video, so the next one was offered or it
  started over. Now it pauses and goes on from the same place, and one that opens before its screen is ready plays. Also in the Linux app.
- **Network lists with mistakes in them (P50)**, both apps: a bare "&" or a control character in one title no longer empties a DLNA or WebDAV folder, one
  strange item no longer hides a Jellyfin library, "100% done.mp4" shows up in web folders, and a missing name is not shown as "null". A
  list nobody can read says so instead of "Nothing to play here". A very long line no longer keeps the app busy for minutes.
- **SFTP and FTP (P50)**: folders and files with `*`, `?` or `\` in their name open, linked folders show up on FTP, and an FTP folder that cannot be
  opened says so.
- **Faster start (P49)**: mpv no longer starts its own menu and console scripts, six threads fewer for the player and for every thumbnail.
- **Linux app (P49)**: a phone that dies while the app saves no longer loses the settings and the history: a copy of the day before takes over.
- **Library (P49)**: the list is there a quarter of a second earlier, and it fills while Android is still scanning a full card.
- **Linux app (P49)**: videos copied to the phone or deleted meanwhile show up when the app comes to the front again.
- **Log (P49)**: a password in a very long address could be cut in half and written to the system log.
- **Locked screen (P48)**: the Unlock button hides after 3 seconds; a touch or Back shows it again (the Linux app did this already).
- **Linux app, small player (P48)**: "Up next" and "Reset zoom" are there again when it is made large.
- **Play on a TV (P48)**: when a TV leaves many connections open, the oldest is closed, not any of them.
- **Live channels (P47)**: touching the seek bar or "previous" in the notification no longer asks a channel for its beginning.
- **Folders (P47)** are sorted like their videos, "Season 2" before "Season 10", and auto-play next also finds `.vob` and `.rmvb` files.
- **Paused stays paused (P47)**: a video that had to be opened again because its decoder got stuck started to play by itself.
  And changing the renderer of a paused video no longer stops the music of another app.
- **WebDAV (P47)**: folders whose name the server sends unencoded (`[Group] Show`) open, and a server that never answers gives a message instead of an endless wait.
- **Queue (P47)**: a video that is renamed stays in the queue; before, it was dropped without a word.
- **Subtitle files next to a network video (P47)**: they stay when the decoder or renderer changes, with the chosen one on (this
  went wrong for every subtitle file), the one chosen last time is chosen again, and a TV gets it.
  When several subtitle files come before the video has loaded, all are added; before, only the last one. A video that takes long to
  open gets them too: after 15 seconds they were left out without a word, also for files in the subtitle folder.
- **Linux app, subtitle files on a web server (P47)** are offered with the video beside them, and "next" no longer opens one as a video.
- **Linux app (P47)**: a renamed video keeps its place in Continue Watching, and a damaged state file or backup cannot stop the app from starting.
- **Passwords in links (P46)**: a link like `http://me:secret@server/film.mkv` was written to the history, the recent links and the backup as it is.
  Now they hold only the user; the password is kept encrypted (Linux: in the keyring) and put back when you open it again. Removing a recent link forgets its password, unless another one needs it. The log does not show it either. What older versions
  wrote is cleaned at the first start. Backups made before may still hold such links.
- **Web folders and playlists with a sign-in in the address (P46)** can be listed; before, the server refused them.
- **Swipe to seek (P46)**: the video lands exactly at the time shown; before, it landed later by as long as the swipe took, and a quick flick could
  go to a wrong place. On a live channel a sideways swipe does nothing; before, it jumped back to the start.
- **Linux app, pictures of videos (P46)**: a video that is dark at the beginning gets a picture from further on, as on Android. Pictures made
  before stay until the cache (`~/.cache/vibeplayer/thumbs`) is emptied.
- **Linux app, "Mark as not watched" (P46)** keeps the video's bookmarks and chosen tracks; before, they were deleted.
- **Pinch zoom (P46)**: the picture grows around your fingers and moves as far as they do, and its edges stay at the edges of the screen; before,
  it grew around the middle and moved twice as far at 2x.
- **A paused video fits after turning the phone (P45)**: the still picture could stay enlarged and cut off until you pressed Play, also when
  the paused video went into the mini player.
- **Linux app, window hidden (P45)**: with Background audio off the next episode started aloud when the countdown ran out; now it waits, as on
  Android. And a video closed while the window was hidden could leave the next one without a picture.
- **Linux app, "Up next" (P45)**: going back with a key, a double tap or the lock screen stops the countdown, as on Android.
- **Linux app, Jellyfin (P45)**: a video of a slow server, opened from the history, no longer replaces one you opened after it.
- **Preferred subtitle languages (P45)**: with several, the first one you wrote wins when the video has it; before, the video's own order decided.
- **Network lists (P45)**: on Apache servers videos with an apostrophe or "&" in the name were missing or did not open; a channel "News, World" was
  called "World"; DLNA servers that do not tell the total showed only 200 items; one bad address no longer hides a whole list (Linux app).
- **Rename (P45)**: a new name with a dot in it, like "Dr. Who", keeps its .mkv; before, the video was lost from the library.
- **SFTP and FTP videos go on when the Wi-Fi is back (P45)**: after a longer break a seek did nothing until the video was opened again.
- **Network folders after a film (P45)**: SFTP, SMB and FTP servers close a connection that is idle for some minutes; the next folder showed an
  error until you pressed Retry. The app connects again by itself.
- **Restore from a backup (P45)**: with a full disk the history was gone and the app closed. Now everything stays as it was, and the app says why.
  On Linux a full disk no longer leaves a file behind for every change.
- **The right video opens (P44)**: opening a video while another one played in the background could open that other one again.
- **The player goes on with the episode you are at (P44)** when Android makes its screen anew, instead of opening the first one again;
  and changing the text size, the display size or the language, or unfolding a phone, no longer interrupts the video.
- **Mini player (P44)**: after the screen was off it keeps its simple look, and the video no longer jumps into it when the player itself asks
  for a permission or lets you choose a subtitle file.
- **Play at the end starts the video over (P44)**: on Android the button did nothing once the last video had ended.
- A video paused while it was still opening (slow network, a call) showed as playing (P44).
- **The network browser keeps its folder (P44)** when Android makes the screen anew, for instance after a long film.
- **Leaving while a video opens (P44)**: it no longer starts playing in the background with Background audio off. And a video opened from
  another app while the player was open could be paused right after its start.
- **Saving a video with a very long name (P44)**, for example a Japanese title, no longer fails; also in the Linux app.
- **Live streams on the lock screen (P44)**: Android was told that nothing plays, so there was no pause button there or in the notification. The Linux app no longer offers a seek bar for them there. Leaving the player with a live stream now starts the mini player, as for any other video.
- **Play after a call and another app's music (P44)**: the video played over the music, and the next call did not pause it.
- **Calls and unplugged headphones pause the first video too (P44)**: the first one after the app started could play without asking Android for the speaker.
- **A slow server no longer takes over (P44)**: a network video asked for with Next started after all when another one had been opened meanwhile.
- **The form for a network source keeps what you typed (P44)** when Android makes the screen anew, for example after picking a playlist file. Not the password.
- **Zoom ends with the video (P44)**: the next one stayed enlarged, without the button that resets it.
- **The name on top changes with the video (P44)** for the next one of a network folder or channel list. Names with a slash ("News 24/7") are shown whole.
- **Background audio**: the next episode now follows also after leaving the player. The countdown used to end with the player closing itself.
- A video that cannot be opened in the background no longer leaves its notification behind and blocks the sound of other apps.
- The screen may go off when a video has been paused for five minutes; it used to stay on as long as the player was open. Also in the Linux app.
- A clip filmed upright no longer turns the player to landscape for a moment while it opens.
- **Android 8**: the video library needed two functions that only Android 9 has, so the player would not have started. The build now checks
  this for every library.
- A ring shows while a video from the network opens or buffers, and a video that cannot be opened says so until the next one, instead of
  a black screen. A user name and password in an address stay out of the log.
- An https video that needs a sign-in is played only from a server with a valid certificate.
- The list of subtitle fonts is kept instead of being built again on every start.
- **Black picture with sound** when Vulkan does not start on a phone: the player now switches to OpenGL as intended.
- **Linux: a hardware decoder that crashes the app** is remembered. Some FFmpeg versions do that on phones; the format then plays in
  software, and the app says so.
- **Second subtitle**: one picked by hand stays when the player changes its setup (Quality mode, heat).
- **Sleep timer**: when it runs out during the "Up next" countdown or a phone call, nothing starts by itself any more.
- **Clearer reasons** when a video cannot be played: the file is gone, the server does not answer, it is not a video or is damaged.
- **Weak hardware decoders**: when every hardware setup drops frames, software is tried for videos up to 1440p too. Not on the 778G.
- **Phones with several hardware decoders for a format**: 10-bit videos use hardware when any of them can do it, not only the largest one.
- **All chip makers**: a new graphics driver is noticed on Mali, Xclipse and PowerVR phones too, not only on Snapdragon. On Linux, chips with
  "stateless" decoders (Rockchip, Allwinner, NXP, MediaTek) use hardware also through the newer FFmpeg addition, and the app says when the
  system's FFmpeg lacks it.
- **After a restart of the engine** (stuck video, failed Vulkan, heat) the player judges the file by its own format, not by that of the
  video before, when both had played with the same setup.
- **A file that could not be read at the first look** (slow start, busy phone) now plays with the setup found a moment later, instead of
  the general one. A hot phone no longer switches a Dolby Vision 5 film to the output that shows it green and purple.
- **Phones whose OpenGL driver refuses the newer renderer** (`gpu-next`) use the older one instead of playing sound only.
- **After a stuck video is restarted by the player**, the picture comes back by itself (it could stay black until a touch, or for the
  whole video) and the old sound no longer plays along.
- Network videos were always decoded in software; they now use the hardware decoder.
- Less work while playing: the media session is not rebuilt for every frame while the controls show, and a paused
  player no longer wakes up twice a second.
- Two settings changed quickly after each other could undo the first one; so could a position save and a track,
  speed, aspect or delay choice at the same moment.
- Refresh in a folder scanned a fixed test folder instead of the open one.
- Folders with a % in their name did not open correctly.
- Name order in a folder did not match auto-play ("Ep 10" before "Ep 2").
- Finished videos stayed in Continue Watching.
- An IPTV list with the same channel twice could crash the list.
- The back arrow in a remote folder kept the search text.
- Two track choices right after each other could lose one of them for the rest of the folder.
- "No video folders" flashed at start before the library had loaded.
- Linux app: no video opened with mpv 0.38 or newer and an older python-mpv, and a video change at the wrong moment could
  crash the controls.

### Developer
- New engine (P26): mpv 0.42, FFmpeg 9.1, libplacebo 7.387, dav1d 1.5.5 and newer font and text libraries (details in ARCHITECTURE.md). Kotlin 2.5, the newest
  Compose and compileSdk 37.2. `tools/release.sh` builds both library sets again when `native/` changed.
- Review (P25): Gradle 9.9.4, Android Gradle Plugin 9.5.3 and the libraries at the newest versions. What was measured on a phone is not part of Android's backup.
- Cleanup (P18): code nothing used is gone, docs match the app again, the licences of the network libraries are listed.

## [0.9.0] - 2026-10-23 (versionCode 7)

Device pass on the POCO X5 Pro 5G (2026-10-23): full devcheck, network checks, 30 min stability and shader runs.

### Changed
- **4K plays smoothly**: videos larger than 1440p play with zero-copy decoding on OpenGL ES (renderer Auto or
  OpenGL ES, both modes). Copy-back could not keep up at 4K: 4K 60 fps HEVC dropped 25-48 of 60 frames a second,
  even 4K 24 fps dropped 10 %; now 0, at about a quarter of the CPU. Renderer set to Vulkan keeps the old path
  (needed for HDR output, which then drops frames at 4K).
- **Subtitles stay Unicode**: UTF-16 files without a BOM and UTF-32 files are read correctly, and a UTF-8 file
  with a few broken bytes is no longer decoded in the legacy code page (Kurdish, Japanese and other scripts keep
  their letters). The Subtitle encoding setting only applies to files that are clearly not Unicode.
- Process exit diagnostics and "Collect system profiles" in Settings are debug builds only; release builds never
  register the profiling triggers.

### Fixed
- Pausing just as the controls faded out left the player paused with no controls; pausing now shows them.
- Subtitle files next to a video were not loaded automatically when the video was opened by a /sdcard/... path.

### Developer
- Benchmarks: the runner works on Android 17 (background activity start), samples no longer drift past the wait,
  drop counts add up across loops, `run_matrix.py --seconds` for short runs; debug action `sleep_timer:<s>|eof|off`.
- devcheck: fixes for the resume chip fading during the still-picture check and the Anime4K chain read.

## [0.8.0] - 2026-10-21 (versionCode 6)

Built in a cloud session without the phone; `tools/shower_check.sh` runs the device checks.

### Added
- **Resume chip (P12-01)**: a video opened at its saved position shows "Resumed at 12:30" with Start over for 8 s.
- **Up next countdown (P12-02)**: when a video ends and Auto-play next is on, a card counts down to the next file
  (Settings: Off, 5, 10 or 15 s) with Play now and Cancel.
- **Bookmarks (P12-03)**: More > Bookmarks saves spots in a video (named after the chapter), jumps back, deletes.
- **Per-show settings (P12-04)**: More > Whole folder uses the current speed for every file of the folder, and
  turns auto-skip of openings and endings on or off for that folder only.
- **Rename and delete (P12-05)**: long-press a video in the browser; Android asks for permission first. Position,
  tracks and bookmarks follow a renamed file.
- **Hidden folders (P12-06)**: long-press a folder to hide it; Settings > Library > Hidden folders shows it again.
- **Previous / next subtitle line**: two buttons in the Subtitles panel to hear a line again or skip ahead.
- **Shaders in the player (P12-08)**: More > Shaders switches between Off, Anime4K A/B/C and GSR while watching (kept
  as the setting), with Compare to see the original picture; it says when Quality mode or Vulkan is needed.
- **Fuller stats overlay (P12-09)**: resolution and codec, pixel format (hardware and software), colour primaries
  and transfer, active shaders and passes, A/V sync and the demuxer cache.
- **Backup and restore (P12-10)**: Settings > Library saves positions, tracks, bookmarks, folder settings and all
  settings to one zip and restores them (the app restarts), for example after a reinstall.
- **Network playback (P13)**: the 🌐 button in the library opens Network:
  - open a link (http, https, HLS .m3u8, DASH, FTP, RTSP, RTMP, UDP, SRT), also via Open with from other apps;
  - saved sources: SFTP, SMB / Windows shares, FTP, WebDAV (Nextcloud, NAS), web folder listings, DLNA / UPnP
    media servers found on the Wi-Fi, and M3U / IPTV playlists with groups, user agent and referrer;
  - next / previous, Up next and matching subtitles work inside a network folder or channel list;
  - passwords are encrypted with an Android Keystore key and kept out of URLs and logs; Android 17's local
    network permission is asked on the Network screen.
- **More upscalers and deband (opt-in)**: FSRCNNX x2 (a small neural upscaler, good on live action) and RAVU
  Lite (a fast learned prescaler) as shader presets, Vulkan renderer only like Anime4K; a Deband switch for
  Quality mode. All off by default, so playback is unchanged unless they are picked.
- **Device scripts**: `tools/network_check.sh` (P13 checks with a test server on the PC through adb reverse),
  `tools/shower_check.sh` (the P12 checks, about 10 minutes) and `tools/overnight.sh` (30-minute
  stability runs, the shader benchmark and the full regression).

### Fixed
- Videos filmed upright on a phone (stored landscape with a 90 degree rotation flag) opened in landscape and got a
  landscape mini player; the player now uses the size after rotation.

### Changed
- Gradle 9.8.2; CI runs on release tags and by hand only.

## [0.7.0] - 2026-10-20 (versionCode 5)

Every automatic device check passes on the phone (2026-10-20). The by-ear and by-eye checks listed in
PROGRESS.md (volume boost, subtitle folders and encoding, search, sleep timer, ViPER4Android) are still open.

### Added
- **Chapters (P4-15)**: ticks on the seek bar, chapter name while scrubbing, a chapter list, the current chapter
  in the top bar.
- **Skip opening / ending (P11-01)**: a skip button on chapters named Opening, OP, Ending, ED, Credits; optional
  auto-skip.
- **Volume boost (P11-02)**: up to 150 % or 200 % past the media maximum with the swipe and volume keys.
- **Night mode (P11-03)**: evens out loud music and quiet dialogue (dynaudnorm).
- **Subtitle folders (P11-04)**: subtitle files next to a video in a granted folder load automatically.
- **Subtitle encoding (P11-04)**: external subtitles in UTF-16 or a legacy code page (Arabic, Cyrillic, CJK and
  others) are converted to UTF-8.
- **More sheet (P11-05)**: sleep timer, A-B repeat, loop this video, rotate.
- **Frame step (P11-06)** while paused.
- **Search (P11-07)** across all videos and within a folder.
- **Compact panels (P11-08)**: audio, subtitles, speed, sync, chapters and More open as a side panel in
  landscape, so the video stays visible; smaller popups; the portrait top bar fits.
- **ViPER4Android and equalizer apps (P11-09)** can attach to the player's audio.
- **Picture adjustments (P11-10)**: brightness, contrast, saturation and gamma in the More panel.
- **Subtitle text style (P11-11)**: colour, outline, background box and bold for SRT and other plain subtitles.
- **Equalizer (P11-12)**: 10 bands with presets (Flat, Bass boost, Voice, Treble, Loudness).
- **Browser (P11-13)**: folder name in search results, a ✓ on watched videos, best matches first.
- **Screenshot tests**: the player panels and browser rows render on the JVM (Robolectric, Roborazzi).

### Changed
- **DerpFest 17 colours**: the app and player panels use the system Material You theme, so they follow the ROM.
- **Anime4K is Vulkan-only (P8-02)**: on the phone the Adreno OpenGL ES compiler rejects every Anime4K pass that
  reads the video (libplacebo's texture-offset macro through its alias), so on OpenGL ES the presets now load
  nothing and show "Anime4K needs the Vulkan renderer" instead of running a broken half chain. Snapdragon GSR
  still works on both renderers.

## [0.6.0] - 2026-10-16 (versionCode 4)

Entry added afterwards from the GitHub release notes.

### Added
- **HDR output (experimental, off by default)** on Vulkan `gpu-next`: HDR10 and HLG clips play as HDR; SDR again in
  PiP, on exit and for SDR files.
- **Baseline profile** generated on the device: the browser and player start from precompiled code.

### Changed
- Quality mode toggle mid-file keeps position and tracks.
- Background audio checked on Android 17 with audio hardening on; screen-off no longer stops PiP playback when
  background audio is on.

### Fixed
- Native (JNI) null and exception checks, callbacks dropped after release, settings recover from a corrupt file,
  MediaStore permission and missing-column errors handled.
- Thumbnails of clips whose keyframes are all black now show a real frame.

## [0.5.0] - 2026-10-15

Features marked **(beta)** are merged but their device acceptance check is not finished
(status per task in `PROGRESS.md`, reviewed up to commit c32a50b).

### Added

#### Video rendering and formats
- **Best configuration per format, chosen before opening (Auto renderer, the default)**: the format is detected
  before the file opens and the decoder and renderer come from a data table measured on the reference phone and
  keyed by the Vulkan driver build (`player/src/main/assets/format_table.json`): H.264 8-bit -> MediaCodec
  copy-back on Vulkan `gpu-next`; HEVC and VP9 -> MediaCodec zero-copy on OpenGL ES `gpu`; AV1 -> dav1d on
  Vulkan `gpu`; Hi10P -> software on Vulkan `gpu`.
- **Renderer setting**: Auto (default) / Vulkan (experimental) / OpenGL ES; the Vulkan renderer is offered only
  when a runtime probe succeeds and libmpv lists `vulkan`.
- **Fallback chain**: Vulkan -> OpenGL ES -> software decoding at runtime, keeping the playback position, with an
  on-screen notice and `VULKAN-FAIL` / `GLES-FAIL` log lines; a Vulkan failure is remembered per format for the
  driver build.
- **Quality mode**: settings and in-player toggle between Efficient and Quality (`gpu-next`, MediaCodec
  copy-back) (beta: the mid-file toggle is not yet checked on the device).
- **Shader presets** in Quality mode: Anime4K v4.0.1 fast modes A, B, C and Snapdragon Game Super Resolution v1
  (beta: Anime4K compiles on Vulkan only for now, see Known issues).
- **Benchmark runner** (debug builds): one adb broadcast plays a clip and writes a summary CSV plus 1 Hz samples
  on the device; `tools/bench/run_matrix.py` runs matrices from the host.

#### Playback service and background
- **PlaybackService**: the engine lives in a foreground service; reopening the player re-attaches without
  reloading (beta).
- **MediaSession and notification**: play/pause, seek, previous/next from the notification and media buttons
  (beta: lock screen and a real headset button not yet checked).
- **Background audio**: audio keeps playing with the screen off or the player left, video decoding stops while
  in the background; audio-focus ducking and becoming-noisy pause (beta: call and unplug not yet checked).
- **Picture-in-picture mini player** with aspect-ratio clamping, auto-enter on home, auto-advance inside the
  mini player.
- **Auto-play next file** in the folder; previous / next buttons.
- **Hold for fast playback**: press and hold on the right half for the hold speed (1.5x, 2x, 3x, 4x) (beta).

#### Subtitles and audio
- **External subtitle loading via SAF (P4-14)**: "Load subtitle file…" in the subtitle sheet loads external subtitles (`.srt`, `.ass`, etc.) via the system document picker with persistent track memory and automatic re-attachment on reopen.
- **Subtitle and audio delay** in 50 ms steps, saved per file (Room schema 3 -> 4).
- **Subtitle size, position and ASS style override** settings (override off by default).
- **Default languages and per-folder track memory** (Room schema 2 -> 3).

#### Platform integration and diagnostics
- **Display refresh rate adaptation (P10-01)**: `Surface.setFrameRate` integration providing seamless display refresh rate voting matching video container framerate (e.g. 23.976/24 fps).
- **Thermal throttling adaptation (P10-02)**: `PowerManager` thermal status monitoring with stats overlay row and automatic quality step-down under thermal pressure.
- **Display cutout / edge-to-edge layout (P10-03)**: Edge-to-edge playback with `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` extending video under the camera punch-hole in crop/zoom mode with cutout-safe padding for controls.
- **Predictive back navigation (P10-04)**: Full back handling audit with `enableOnBackInvokedCallback="true"`, ensuring smooth predictive back transitions across player, settings, and sheets.
- **Exit diagnostics (P10-05)**: Historical process exit reason analysis via `ActivityManager.getHistoricalProcessExitReasons`, logging `VibeExit` to logcat on startup and displaying recent termination reasons in Settings About.

#### Browser
- **Continue Watching row** with progress bars.
- **Software thumbnails** (libmpv) for 10-bit HEVC, AV1 and clips Android's MediaMetadataRetriever cannot read,
  with dark-frame detection.

#### Performance
- **Tuned native libraries**: ships tuned native libraries compiled with `-O2 -mcpu=cortex-a78 -flto=thin` optimized specifically for Snapdragon 778G Cortex-A78 cores, reducing frame drops in heavy software decoding (AV1 4K).
- **Start time**: about 0.9 s from the open intent to the first frame (release build, median 882 ms for 1080p
  H.264, 798 ms for `ichiban.mp4`).
- **Memory budget**: mpv demuxer cache 32 MiB forward / 16 MiB back for local files, smaller thumbnail cache,
  `onTrimMemory`; 1080p H.264 playback 216 MB PSS (was 428 MB), browser after closing the player 110 MB.
- **Browser smoothness**: 0 to 0.5 % janky frames on fast scrolls of a 925-video folder (release build).
- **Release build**: R8 and resource shrinking with keep rules for the JNI callbacks; shared local signing allows in-place updates preserving user watch history. Automated devcheck verified: 23 PASS, 0 FAIL, 2 SKIP.
- **Baseline Profile module** (`:baselineprofile`): prepared; the profile has not been generated on the device yet.

### Changed
- Storage access limited to video files: `MANAGE_EXTERNAL_STORAGE` removed, only `READ_MEDIA_VIDEO`
  (`READ_EXTERNAL_STORAGE` up to Android 12).
- Player sheets (tracks, subtitles, speed, sync) open fully expanded in landscape.

### Fixed
- **B-08 start stall recovery**: a watchdog detects a decoder that never delivers the first frame, abandons the
  stuck handle and reopens the file (with software decoding for that open), with no ANR.
- **HEVC / H.264 frame drops (P6-08)**: MediaCodec operating-rate hint (`vd-lavc-o=operating_rate`) eliminates frame drops on 4K 10-bit clips while keeping hardware decoding (`mediacodec-copy`).
- Bounded main-thread surface detach (1.5 s) so a stuck mpv core cannot hang the UI.
- Saved resume positions no longer go stale while the controls are hidden.
- Closing the mini player with its X now ends the session (no stale notification).
- Benchmark mode always answers `startForegroundService` with `startForeground` (fix for an ANR; unit-tested,
  device re-check still open).
- Double Tap Skip Interval setting is applied (it was always 10 s before).

### Known issues
- **B-08**: MediaCodec can still stall at the start of an H.264 file (1 in 20 and 1 in 10 cold opens in two runs on
  the default copy-back row, 4 in 20 on zero-copy); the watchdog recovers it in 6 to 10 s.
- **Anime4K on OpenGL ES**: presets A, B and C fail to compile one pass (Clamp_Highlights) on OpenGL ES; a fix
  is in progress. They work on Vulkan; Snapdragon GSR works on both.
- **External subtitles in shared storage**: `.srt` / `.ass` files next to a video in shared storage cannot be auto-discovered on Android 13+ due to storage permissions; users can load them via the "Load subtitle file…" SAF picker (P4-14).
- **Vulkan is experimental**: it depends on the owner's unfinished driver port; the stock driver (Vulkan 1.1)
  cannot run it and the app uses OpenGL ES.

---

## [0.4.0] - 2026-10-12

Initial release state establishing core media player capabilities.

### Added
- **Core Engine**: Embedded libmpv runtime with custom JNI bindings, arm64-v8a native compilation, and hardware decoding via Android MediaCodec (H.264, HEVC, VP9) and software decoding via dav1d (AV1).
- **Touch Gestures**: MX Player-inspired gesture controls including vertical swipe for brightness (left) and volume (right), horizontal swipe to seek, double-tap to skip (+/-10s), pinch to zoom and pan, screen lock toggle, and haptic feedback.
- **Subtitles & Audio**: High-fidelity styled ASS subtitle rendering with embedded fonts (libass), external SRT/PGS subtitle loading, and interactive audio and subtitle track selection sheets.
- **Playback Controls**: Playback speed control (0.25x to 4x) with pitch correction (scaletempo2), and aspect ratio modes (fit, crop, stretch, 16:9, 4:3).
- **State Persistence**: Room database integration saving playback position, track choices, speed, and aspect ratio per file.
- **File Browser**: MediaStore-backed folder and video browsing with thumbnail generation and disk caching.
- **UI & System**: Fullscreen immersive controls with 3-second auto-hide, debug overlay for live playback statistics, open-with intent support (`file://` and `content://` URIs), and application branding and launcher icons.
