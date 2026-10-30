# Disc Player for Android TV

Plays MakeMKV **Backup**-mode folders (`BDMV/` for Blu-ray/UHD, `VIDEO_TS/` for DVD) from a USB drive on a Sony Bravia (Android 10), with disc menus wherever Android can run them.

## What works
- **Library**: scans every USB volume (4 folder levels deep) for disc folders and `.iso` disc images. It reads the disc title and artwork from `BDMV/META`. You can add your own `poster.jpg` / `fanart.jpg` next to `BDMV`/`VIDEO_TS`, or `<name>.jpg` / `<name>-fanart.jpg` next to `<name>.iso`. Rows: *Continue watching*, *4K Ultra HD*, *Blu-ray*, *DVD*.
- **ISO images**: identified exactly like folders, by looking inside them (UDF, including the UDF 2.50 metadata partition Blu-rays use, or ISO9660): `BDMV/index.bdmv` and its version (Blu-ray or UHD), `BDMV/JAR`/`BDJO` for Java menus, the disc title and artwork from `BDMV/META`, or `VIDEO_TS/VIDEO_TS.IFO` for DVDs. DVD images play with their menus like `VIDEO_TS` folders. libVLC hasn't been tried on a real Blu-ray image yet.
- **Video-file folders**: a folder of MakeMKV "MKV mode" files (`<name>_tNN.mkv`, e.g. `title_t00.mkv`) shows up in a *Video files* row. Each file is one title, so episodes work as on discs (Play all, Select episode, next one starts by itself). No disc menus, of course.
- **TV discs**: the first time a disc page opens, the app reads the disc's titles (about a second, then cached). Several titles of similar length are episodes: the page offers *Play all episodes* and *Select episode*, and the next episode starts when one ends. Blu-ray episodes are put in playlist order, because libVLC's title order is just the file system's.
- **Audio tracks** show their format and layout, e.g. *English · Dolby TrueHD · Surround*. For Blu-rays this comes from the playlist (so it's there before a track has played, down to DTS-HD Master Audio); for DVDs and video files from the streams (*Dolby Digital · 5.1*).
- **TV disc names** are spelled one way whatever each disc calls itself (*S4 D1* becomes *Season 4 Disc 1*), and rows sort numbers by value, so seasons and discs list in order.
- **Damaged or incomplete discs**: if a disc can't be opened, or playback stops well before the end of the title, a message says so and OK goes back to the library.
- **DVD**: full menus through libdvdnav (`dvd://`). *Main video* jumps straight to the longest title and skips the menus and trailers.
- **Blu-ray with HDMV menus**: full menus and pop-up menus through libbluray.
- **Blu-ray with Java (BD-J) menus**: Android has no BD-J runtime, so these discs play the longest title. Titles, chapters, audio and subtitles are in the player's own menu. The app detects these discs (`BDMV/JAR`, `BDMV/BDJO`) and labels them `JAVA MENUS`.
- **4K/HDR**: hardware HEVC decoding through MediaCodec straight to a SurfaceView, so the TV gets the HDR10 signal. Refresh-rate matching (23.976/24/25/50 Hz) is on by default.
- **Resume**: per disc. It saves the title and position every 10 seconds.

## Remote
| Key | Playing | Disc menu shown |
|---|---|---|
| ◀ ▶ | seek ±10 s (hold to speed up) | move in menu |
| ▲ ▼ | show controls | move in menu |
| OK | play/pause + controls | select |
| MENU / Guide / Blue | DVD menu or BD pop-up menu | |
| Red / Green / Yellow | audio / subtitles / chapters | |
| ⏭ ⏮ (CH+/−) | next/previous chapter | |
| ⏩ ⏪ | +30 s / −10 s | |
| BACK | close panel → hide controls → close pop-up → exit | |

## Build
```
tools/setup.sh                 # once: JDK 17, Android SDK, Gradle wrapper, Android Studio
tools/dev.sh connect <TV-IP>   # TV: Developer options → USB debugging on
tools/dev.sh deploy            # build, install, launch
tools/dev.sh logs              # app + libVLC log
```

For Claude Code there's a project skill, `.claude/skills/disc-player-dev`: how to build, deploy and debug on the emulator and the TV, the test discs, and the platform pitfalls found so far. `docs/macos-player-prompt.md` is a starting prompt for a macOS version of the app.

Unit tests: `./gradlew testDebugUnitTest`. To also check the disc readers against real backups, name them: `BDP_TEST_DISCS="/Volumes/MOVIES/Movies/TANGLED.iso:/path/to/BD.iso" ./gradlew testDebugUnitTest`.

### Emulator
`tools/setup.sh` also creates an Android TV emulator (`bdp_tv`, Android 12 arm64, 64 GB storage):
```
tools/dev.sh emulator
BDP_SERIAL=emulator-5554 tools/dev.sh deploy
adb -s emulator-5554 push /Volumes/MOVIES/Movies/TANGLED.iso /sdcard/Movies/
```
Internal storage (`/sdcard`) is scanned like a USB drive. The emulator only offers 60 Hz and decodes HEVC in software, so refresh-rate switching and HDR still need the TV.
You can also open the folder in Android Studio.

`tools/devloop.sh` lets Claude run allow-listed `dev.sh` commands through `tools/queue/`. Stop it with Ctrl-C.

## Notes
- Format the drive as exFAT or NTFS. FAT32 can't hold the >4 GB `.m2ts` files.
- The app targets SDK 29 on purpose. That keeps direct file access to USB drives on Android 10, which libVLC's native disc modules need. Install it by sideloading; it isn't meant for the Play Store.
