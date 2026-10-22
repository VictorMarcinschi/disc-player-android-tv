# Disc Player for Android TV

Plays MakeMKV **Backup**-mode folders (`BDMV/` for Blu-ray/UHD, `VIDEO_TS/` for DVD) from a USB drive on a Sony Bravia (Android 10), with disc menus wherever Android can run them.

## What works
- **Library**: scans every USB volume (4 folder levels deep) for disc folders and `.iso` disc images. It reads the disc title and artwork from `BDMV/META`. You can add your own `poster.jpg` / `fanart.jpg` next to `BDMV`/`VIDEO_TS`, or `<name>.jpg` / `<name>-fanart.jpg` next to `<name>.iso`. Rows: *Continue watching*, *4K Ultra HD*, *Blu-ray*, *DVD*.
- **ISO images**: DVD images play exactly like `VIDEO_TS` folders (menus included). The type comes from the image's ISO9660 directory. Images without one that are too big for a DVD count as Blu-ray, assumed to have Java menus (they play the main feature).
- **DVD**: full menus through libdvdnav (`dvd://`). *Main feature* jumps straight to the longest title and skips the menus and trailers.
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
