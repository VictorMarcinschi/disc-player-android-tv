# Disc Player for Android TV

**Play your DVD and Blu-ray backups on an Android TV the way a disc player would: with their menus, in 4K HDR, and with TV series that play episode after episode.**

![Library](docs/screenshots/library.png)

Disc Player scans a USB drive for disc backups (MakeMKV "Backup" folders, `.iso` images and MakeMKV MKV folders) and shows them as a library with their artwork. Playback is built on [libVLC](https://www.videolan.org/vlc/libvlc.html), so DVDs keep their full menus, Blu-rays with simple (HDMV) menus get those menus, and 4K discs play with hardware decoding and HDR.

It was built for, and tested on, a Sony BRAVIA (Android 10). It should run on any Android TV device from Android 7 up.

## Features

- **Library from a USB drive**: finds discs up to four folders deep and sorts them into *Continue watching*, *4K Ultra HD*, *Blu-ray*, *DVD* and *Video files*. Each category is split into a row per first letter (*DVD · A*, *DVD · B*…), ignoring a leading "The". Titles and artwork come from the disc itself (`BDMV/META`), or from your own `poster.jpg`/`fanart.jpg`. TV discs are named consistently ("Season 4 Disc 1") and sorted in order.
- **Discs identified by what's inside them**, including inside `.iso` images (UDF 1.02–2.60 and ISO9660), never by file size: Blu-ray, 4K UHD or DVD, and whether a Blu-ray uses Java menus.
- **DVD menus**, complete with animated menus and transitions. *Main video* skips the menus and trailers and goes straight to the film.
- **Blu-ray menus** for discs with HDMV menus, including pop-up menus. Discs with Java (BD-J) menus, which no Android player can run, play the main video, and titles, chapters, audio and subtitles are in the player's own menu.
- **TV series**: the app recognises discs (and MakeMKV MKV folders) that hold episodes and offers *Play all episodes* and *Select episode*. The next episode starts by itself, and resume remembers which episode you were on. On Blu-rays, episodes follow the disc's playlist order, not libVLC's file-system order.
- **4K HDR**: hardware HEVC decoding straight to the screen, so the TV switches into HDR10 for UHD discs. DVDs decode in software, which keeps menu stills reliable and gives them proper deinterlacing.
- **Audio tracks you can tell apart**: "English · Dolby TrueHD · Surround", "English · Dolby Digital · Stereo" (a commentary). For Blu-rays the details come from the disc's playlist, down to DTS-HD Master Audio.
- **Resume** for every disc, plus a clear message when a backup is damaged or incomplete instead of the player just closing.
- **Made for the remote**: coloured buttons for audio, subtitles, chapters and the disc menu; left/right to seek, faster when held.

## Screenshots

| | |
|---|---|
| ![A TV disc](docs/screenshots/disc-episodes.png) | ![Select an episode](docs/screenshots/episode-picker.png) |
| A TV disc: play all episodes or pick one | The episode list |
| ![Playing, with controls](docs/screenshots/player.png) | ![Audio tracks](docs/screenshots/audio.png) |
| Playback controls, chapters and end time | Audio tracks with their format |
| ![DVD menu](docs/screenshots/dvd-menu.png) | ![DVD disc page](docs/screenshots/disc-dvd.png) |
| A DVD's own menu | A DVD: play with menus, or go straight to the film |

The screenshots use a demo library of made-up discs (`tools/demo/`), so they show no third-party artwork.

## Supported backups

| On the drive | Shown as | Notes |
|---|---|---|
| A folder with `BDMV/` | Blu-ray or 4K Ultra HD | MakeMKV "Backup" mode. HDMV menus work; BD-J discs play the main video. |
| A folder with `VIDEO_TS/` | DVD | Full menus. |
| `<name>.iso` | DVD (or Blu-ray) | Read in place, no mounting. DVD images are well tested; Blu-ray images are recognised, but playing them hasn't been tried on real discs yet. |
| A folder of `<name>_tNN.mkv` | Video files | MakeMKV "MKV" mode; each file is a title (and an episode, on TV discs). |

The app doesn't decrypt anything: it plays backups you've already made.

### Organising your drive

```
Movies/
  THE_CLOCKMAKER/            ← BDMV/ inside; poster.jpg and fanart.jpg optional
  PAPER_PLANES.iso
  PAPER_PLANES.jpg           ← poster for the .iso (PAPER_PLANES-fanart.jpg for the background)
TV Shows/
  HARBOR_LANE_S1_D1/         ← shown as "Harbor Lane Season 1 Disc 1"
  Coastline S2/Disc1/        ← generic names like "Disc1" get the parent's name
      title_t00.mkv …
```

Format the drive as exFAT or NTFS: FAT32 can't hold files over 4 GB.

## Remote

| Key | While playing | In a disc menu |
|---|---|---|
| ◀ ▶ | seek −/+10 s (hold to go faster) | move |
| ▲ ▼ | show the controls | move |
| OK | pause/play and show the controls | select |
| MENU / Guide / Blue | DVD menu or Blu-ray pop-up menu | |
| Red / Green / Yellow | audio / subtitles / chapters | |
| ⏭ ⏮ (CH+/−) | next / previous chapter | |
| ⏩ ⏪ | +30 s / −10 s | |
| BACK | close panel → hide controls → close pop-up → leave | |

## Install

The app is sideloaded (it targets SDK 29 on purpose, which keeps the direct USB file access that libVLC's disc modules need on Android 10).

1. On the TV: *Settings → Device Preferences → About*, press *Build* seven times, then turn on *Developer options → USB debugging* (and *network debugging*, if your TV lists it).
2. On a Mac (the scripts use Homebrew):
   ```bash
   tools/setup.sh
   ```
   It installs JDK 17, the Android SDK and an Android TV emulator, and does a first build. It asks you to accept the Android SDK licences.
3. Connect to the TV and install:
   ```bash
   tools/dev.sh connect <TV-IP>
   tools/dev.sh deploy
   ```
   Accept the "Allow USB debugging?" prompt on the TV the first time.

You can also open the project in Android Studio, or build an APK with `./gradlew assembleDebug` and install it with `adb install`.

## Limitations

- **Java (BD-J) Blu-ray menus** can't run on Android; those discs play their main video instead.
- **Text subtitles** (SRT/ASS inside MKV files) aren't shown. Disc subtitles (DVD, PGS) are. libVLC's text renderer is off because its font scan delayed the first frame by half a minute on the TV.
- **Refresh-rate matching** (23.976/24/25/50 Hz) only works on devices that expose those display modes to Android. Many TVs' built-in panels don't, and handle film cadence themselves.
- Tested on one TV (Sony BRAVIA 4K UR3, Android 10) and the Android TV emulator.

## Development

```bash
tools/dev.sh deploy        # build, install, start (waits until the app is in front)
tools/dev.sh logs          # app + libVLC log
tools/dev.sh screenshot    # tools/queue/screen.png
tools/dev.sh key DPAD_DOWN # remote keys, only while the app is in front
tools/dev.sh focus         # which disc card is selected
tools/dev.sh emulator      # boot the Android TV emulator; then BDP_SERIAL=emulator-5554 tools/dev.sh …
./gradlew testDebugUnitTest
```

- The emulator scans its internal storage like a USB drive: `adb -s emulator-5554 push <disc> /sdcard/Movies/`. It decodes HEVC in software and only offers 60 Hz, so HDR needs a real TV.
- `tools/demo/make_discs.sh <dir>` builds the demo library used for the screenshots: a playable DVD image with a menu, an MKV episode folder with three audio tracks, and artwork-only Blu-ray and 4K entries. It needs ffmpeg, dvdauthor and Pillow.
- To test the disc readers against your own backups: `BDP_TEST_DISCS="/path/one.iso:/path/BDMV-folder" ./gradlew testDebugUnitTest`.
- For [Claude Code](https://claude.com/claude-code) there's a project skill, `.claude/skills/disc-player-dev`, covering the build/debug loop and the platform pitfalls found so far (`references/pitfalls.md` is worth reading by hand too). `docs/macos-player-prompt.md` is a starting prompt for a macOS version.

Code layout: `library/` finds and reads discs (file systems, playlists, episode detection), `player/` is the playback screen, `ui/` the library and disc pages.

## License

MIT, see [LICENSE](LICENSE). The app bundles libVLC (LGPL-2.1-or-later) and other libraries under their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
