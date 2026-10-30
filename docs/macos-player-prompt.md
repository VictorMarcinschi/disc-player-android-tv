# Prompt: Disc Player for macOS

Paste everything below the line into a new Claude Code session, started in an empty folder (e.g. `~/projects/disc-player-mac`).

---

Build a native macOS app that plays my disc backups the way a disc player would, as a Mac counterpart to my Android TV app at `<path to disc-player-android-tv>` (https://github.com/<you>/disc-player-android-tv). Read that repo's `README.md` and `.claude/skills/disc-player-dev/references/pitfalls.md` first. They record what the TV app does and the problems already solved, and much of it carries over.

## What I have

My backups are on an exFAT drive mounted at `/Volumes/<drive>`. **Treat it as read-only: never write, rename or delete anything on it.** It holds:
- `.iso` images of DVDs, many with menus, trailers and decoy titles.
- Blu-ray backup folders (`BDMV/`, MakeMKV "Backup" mode), mostly with Java (BD-J) menus, including TV series discs.
- 4K UHD HDR10 folders (Dolby TrueHD plus more audio tracks, seamless branching).
- TV DVDs as images, e.g. `TV Shows/<Show>S<n>/Disc<k>.iso`.
- MakeMKV MKV folders, e.g. `TV Shows/<Show>S<n>/Disc1/title_t00.mkv …`, one file per episode.
- macOS `._*` sidecar files everywhere, which every listing has to skip.

## What the app should do

1. **Library**: scan mounted volumes (and folders I add) for disc backups: `BDMV` folders, `VIDEO_TS` folders, `.iso` images and MakeMKV `*_tNN.mkv` folders. Identify each by its own structure, never by size: `BDMV/index.bdmv` and its version (0300 = UHD), `BDMV/JAR`/`BDJO` for Java menus, `VIDEO_TS/VIDEO_TS.IFO` for DVDs. Read inside images without mounting them (UDF including the 2.50 metadata partition, falling back to ISO9660). Port the readers from the TV app's `library/` package (`DiscFs`, `Udf`, `Iso9660`, `Mpls`, `DiscScanner`) and keep their unit tests. Show the disc's own title and artwork (`BDMV/META/DL`), with `poster.jpg`/`fanart.jpg` or `<name>.jpg` overriding. Name TV discs consistently ("Season 4 Disc 1") and sort naturally. Rows: Continue watching, 4K Ultra HD, Blu-ray, DVD, Video files. Rescan when a volume mounts or unmounts.
2. **Playback with libVLC** (VLCKit for macOS, or libvlc directly). Pin an exact version and tell me which:
   - DVDs with their full menus (`dvd://`), and "Main video" jumping to the longest title.
   - Blu-rays with HDMV menus and pop-up menu. For BD-J discs, first find out whether libbluray's Java (BD-J) support can work on macOS with a JRE. If it can, offer menus behind a setting and tell me what's needed; otherwise play the main video, as the TV app does.
   - Titles, chapters, audio and subtitles in the app's own panels. Audio tracks labelled with format and layout ("English · Dolby TrueHD · Surround"); for Blu-rays read this from the playlist's stream table, as `Mpls.audioStreams` does.
   - Resume per disc (and per episode), saved every 10 s, only for titles of 8+ minutes after the first minute.
   - A clear "damaged or incomplete" message when a disc can't be opened or stops well before the end of its title, then back to the library.
3. **TV discs**: detect episodes (port `Episodes.detect` and its tests), offer Play all episodes and Select episode, and start the next episode when one ends. Blu-ray title order from libVLC follows the file system, so map titles to playlists by length (ms, closest first, each playlist once) and sort episodes by playlist number.
4. **4K HDR**: play UHD discs in HDR/EDR on displays that support it (check `NSScreen` EDR headroom), and tone-map otherwise. Use hardware decoding (VideoToolbox) where it works. Note that on the TV, DVD menus needed software decoding because the hardware decoder dropped still frames, so check menus explicitly. If libVLC 3 can't show HDR10 properly on macOS, tell me what the options are (e.g. libVLC 4, or AVFoundation for the main video) before choosing.
5. **Mac experience**: a full-screen "10-foot" mode that works with only the keyboard (arrows, Return, Escape, Space), media keys, and an Apple TV/Siri remote or game controller. Also a normal windowed mode with mouse support. Optional: match the display refresh rate to the film (23.976/24/25/50 Hz) on external displays that offer those modes; restore the mode on exit.
6. **Packaging**: a SwiftUI app (macOS 14+, Apple silicon) with an Xcode project or Swift package that builds from the command line. It's for my own use, so no App Store, but if it's sandboxed, use security-scoped bookmarks for my drive.

## How to work

- Set up the toolchain yourself (Xcode command-line build, any Homebrew packages) and tell me before installing anything big. Ask before accepting licences.
- Make a dev loop like the TV app's `tools/dev.sh`: `build`, `run`, `logs` (the app's unified-log subsystem plus libVLC output), `screenshot` (of the app window), and `key` (send keys to the app via AppleScript/System Events; tell me if it needs Accessibility permission). Only send keys while the app is frontmost. My Mac is my real workspace.
- Test against real discs from the drive (ask me which), covering: DVD menus with animated transitions and "Main video" skipping trailers; a DVD TV disc (ideally NTSC menus with PAL episodes); an MKV episode folder; Blu-ray TV discs (episode order, episodes of the same length); and a UHD HDR disc (4K HDR, audio labels, same-length playlists). Look at screenshots yourself rather than asking me; ask me only for what you can't see, like whether HDR looks right on the panel.
- Keep notes of platform pitfalls as you find them, and at the end write a project skill (`.claude/skills/`) like the TV app's `disc-player-dev`.
- Commit in small steps on a branch with messages that explain the cause of each fix. Don't push.

Start by reading the TV app's README and pitfalls, then propose the architecture: libVLC vs AVFoundation per disc type, how you'll port the Kotlin readers (Swift port, or a shared Kotlin Multiplatform module, with your recommendation), the HDR approach, and the dev loop. Wait for my OK before building.
