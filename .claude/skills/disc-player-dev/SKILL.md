---
name: disc-player-dev
description: Build, deploy, test and debug the Disc Player Android TV app (dev.discplayer, this repo) on the Android TV emulator and on the real Sony Bravia over adb. Use it for any work on this app that needs running it, even when the request doesn't say "emulator" or "TV". That includes "try it on the TV", "does the DVD menu work", "check the episodes on disc X", a playback, HDR, audio-track, subtitle, menu, resume or library-scan bug, a screenshot of the app, or testing with real disc backups. It covers the tooling (tools/dev.sh), the test discs, how to drive the remote safely on a shared TV, and the platform pitfalls already found (compositing over video, MediaCodec, libVLC quirks).
---

# Disc Player: build, deploy, debug

The app plays disc backups (Blu-ray/UHD `BDMV` folders, DVD `VIDEO_TS` folders, `.iso` images, MakeMKV `*_tNN.mkv` folders) from USB on a Sony Bravia, with libVLC 3.7.6. Code is in `app/src/main/java/dev/discplayer/` (`library/` = scanning and disc file systems, `player/` = PlayerActivity, `ui/` = library and disc pages). Read `README.md` for features.

## Tooling

Everything goes through `tools/dev.sh`. It sources `tools/env.sh` (JDK 17, Android SDK paths), which `tools/setup.sh` wrote.

| Command | What it does |
|---|---|
| `tools/dev.sh deploy` | build, install, force-stop, start; waits until the app is really in front |
| `tools/dev.sh build` / `install` / `launch` / `stop` | the single steps |
| `tools/dev.sh logs [n]` | app + libVLC log since the last launch (filtered) |
| `tools/dev.sh screenshot` | `tools/queue/screen.png`; then Read the PNG to see it |
| `tools/dev.sh key DPAD_DOWN OK…` | remote keys. **Refuses unless the app is in front** (exit 3) |
| `tools/dev.sh focus` | focused window, and the focused card/view (`desc=` is the disc title) |
| `tools/dev.sh ui` | all texts on screen, read from the UI tree |
| `tools/dev.sh layers` | what the compositor shows (TV only; see "Nothing drawn over video" in the pitfalls) |
| `tools/dev.sh info` | TV model, Android version, display modes, HDR support |
| `tools/dev.sh emulator` | boot the `bdp_tv` emulator (run it in the background, then use the emulator) |
| `./gradlew testDebugUnitTest` | JVM unit tests (episode detection, names, disc readers) |

Target selection: the TV is the default (its address is in `.tv-ip`, written by `tools/dev.sh connect <ip>`). Prefix any command with `BDP_SERIAL=emulator-5554` for the emulator. macOS has no `timeout` command, so run long waits with the Bash tool's background mode instead.

## Which device

- **Emulator** (`bdp_tv`, Android 12 TV, arm64): for UI, library, scanning and logic, and whenever the TV isn't free. Push test content to `/sdcard` with `adb -s emulator-5554 push` (internal storage is scanned like USB). Blu-ray folders don't fit whole: copy them to the scratchpad with each `.m2ts` cut to its first ~150 MB (`head -c`). Playback then ends early with the "damaged or incomplete" dialog, which is expected. The emulator decodes HEVC in software and offers only 60 Hz.
- **Sony Bravia** (BRAVIA 4K UR3, Android 10, 32-bit userspace, MTK decoders, HDR10/DV/HLG): the only place to judge hardware decoding, HDR, compositing over video, the real USB drive and the remote. It's usually a shared TV, so ask before using it, keep sessions short, and leave the app on its library screen (or what was playing) when done. If adb says `unauthorized`, someone has to accept the "Allow USB debugging?" prompt on the TV. Don't keep retrying.

## Driving the remote safely

Keys go to whatever is in front, and custom launchers (Projectivy on the test TV) can take over a few seconds after an install or a force-stop. A blind OK has opened YouTube before. So:

1. Act only after `tools/dev.sh deploy`/`launch` reports `in front:`. `key` refuses otherwise. Only override with `BDP_FORCE_KEYS=1` when you mean to (e.g. dismissing Sony's "USB drive connected" dialog with BACK).
2. Before OK on a library card, run `tools/dev.sh focus` and check the `desc=` title. Rows are long (49 DVDs), and focus may come back to the last disc used or to a Continue watching row.
3. The player's controls hide after 5 s. A BACK sent when they're already hidden leaves the player. Send the key that opens what you want (e.g. `PROG_RED` for audio) instead of chaining BACK/UP.
4. `tools/dev.sh ui` makes the TV show an "Accessibility service" toast. It's harmless, but prefer screenshots while people are watching.

Remote keys used by the app: `DPAD_*`, `DPAD_CENTER`, `BACK`, `MENU` (disc menu), `PROG_RED` (audio), `PROG_GREEN` (subtitles), `PROG_YELLOW` (chapters), `PROG_BLUE` (disc menu), `INFO`, `MEDIA_PLAY_PAUSE`/`MEDIA_PLAY`/`MEDIA_PAUSE`, `MEDIA_FAST_FORWARD` (+30 s, the quick way to reach the end of an episode), `MEDIA_NEXT`/`MEDIA_PREVIOUS` (chapters).

## Test library

Real backups live on a USB drive (exFAT; FAT32 can't hold the >4 GB files). **Treat it as read-only: never write, rename or delete there.** It's either on the Mac (`/Volumes/<drive>`) or plugged into the TV (`/storage/<id>`; see `tools/dev.sh ls /storage`). Ask the user where it is and which discs to use if unsure. Keep a mix that covers:
- DVD images (`.iso`) with menus, trailers and decoy titles (Disney discs are good), including one with animated menu transitions.
- A DVD TV disc with episodes, ideally with NTSC menus and PAL episodes, and a MakeMKV MKV folder (`title_t00.mkv`…) of episodes.
- Blu-ray TV discs with Java menus (libVLC's title order isn't the episode order; a disc with several episodes of the same length is a good test).
- A UHD HDR10 disc with several audio tracks (TrueHD plus others) and seamless branching.
- On the emulator, cut-down copies of these (see "Which device").

## Debug loop

1. Reproduce with keys, `screenshot`, and `focus`/`ui`. On the TV, screenshots match what people see, including the video layer, but only while the TV is on (a blank white image means it's off).
2. Read `tools/dev.sh logs`. `BDP.*` lines are the app (`BDP.Player`, `BDP.Scanner`, `BDP.Titles`, `BDP.Display`); `VLC` lines are libVLC, verbose in debug builds. Look at timestamps around the key press. libVLC prints how long each step took, which is how a 36-second start-up was traced to the font scan.
3. For layout or "not visible" problems, compare `tools/dev.sh layers` with the view tree (`adb shell dumpsys activity top`).
4. Fix, `deploy`, re-check the same way, and add a unit test when the logic is testable on the JVM (`app/src/test/`).
5. Commit with a message that states the cause, not only the symptom.

Before debugging playback, compositing, decoding, episode order, disc detection or audio-track labels, read `references/pitfalls.md`. These are problems already solved here, with their causes, and the same mistakes are easy to make again.
