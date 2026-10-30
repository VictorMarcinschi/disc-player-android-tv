# Pitfalls already found (and why)

Each entry: the symptom, the cause, and what the code does about it. Check here before "fixing" something in these areas in a way that undoes the fix.

## Platform: Sony Bravia (Android 10, MTK)

**Nothing drawn over the video, though the view is VISIBLE and on screen.**
Over a SurfaceView, Android records which parts of the window draw something (`gatherTransparentRegion`), and recomputes that only on layout, not when a view moves (translation). A panel made visible off screen and then slid in stays recorded as transparent, and this TV's compositor then skips it, or the whole app window. `tools/dev.sh layers` listing only `SurfaceView - …PlayerActivity` (no app window) is the sign. Fix: fade overlays in at their final position (`PlayerActivity.showPanel`). The same stale record once made the paused picture black behind the controls. The emulator composites more loosely, so it never shows this; check overlays on the TV.

**DVD menu: new buttons appear over the old menu picture.**
The TV's MediaCodec drops the single still frame a DVD menu is ("AMediaCodec.dequeueOutputBuffer failed"). DVDs decode in software (`setHWDecoderEnabled(disc.type != DVD, …)`), which takes about a third of one core and also lets libVLC deinterlace. Blu-ray, UHD and files stay on hardware (HEVC 4K HDR10 through `OMX.MTK.VIDEO.DECODER.HEVC`, opaque output to the SurfaceView, and the TV switches to HDR by itself).

**36 s of black before the first frame (first play after launch).**
libVLC's freetype renderer built a font database from the TV's system fonts. Disc subtitles (DVD, PGS) are bitmaps, so the player passes `--text-renderer=none`. Text subtitles (SRT/ASS in MKV) therefore won't render; re-enabling them needs another way to avoid the scan.

**Refresh-rate switching does nothing.**
Android exposes one display mode (1920×1080@60) for the built-in panel; the TV handles 24p in its own video path. `DisplayModeMatcher` correctly finds no mode. It never matches on menu titles (NTSC menus, PAL episodes would switch twice).

**32-bit userspace** (`armeabi-v7a` only), little free RAM (~80 MB, swap full). libVLC TrueHD decoding in software is about 16% of one core.

**Install/launch:** Projectivy takes over home after an install; `dev.sh` relaunches. Sony shows a "USB drive connected" dialog over the app when the drive is plugged in (dismiss with BACK).

## libVLC 3.7.6 (Android)

- Needs compileSdk 36 (AGP 8.11, Kotlin 2.1).
- `MediaPlayer.Navigate` has no Popup constant: use `5` (`libvlc_navigate_popup`).
- `Media` caches its track list on first read (before the decoder knows size or fps). The player clears the private `mNativeTracks` field before reading tracks (`refreshMediaTracks`). `mp.media` adds a reference: always `release()` it, or a finalizer assertion fires.
- `dvdsimple://` never reports title lengths. DVDs always use `dvd://` and jump to the main title.
- Libvlc reports DVD frame rates late or never: per-title rates come from the IFOs (`DiscScanner.dvdFrameRates`).
- "End reached" also happens when a damaged or incomplete disc can't be read further. Only an end close to the title's end counts as finished; otherwise the player shows the "damaged or incomplete" dialog (`onEnded`).
- Blu-ray title order is the playlist directory's file-system order and differs between ext4 and exFAT. Titles are matched to playlists by length (to the millisecond, closest pairs first, each playlist used once) and episodes sorted by playlist number (`DiscTitles.kt`).
- Blu-ray audio: the track list carries PIDs as ids while `Media` tracks are numbered 0…n in the same order (match by position). Channels are unknown until a track is decoded, so format and layout come from the playlist's stream table (`Mpls.audioStreams`, longest play item). Same-length playlists can differ (a UHD film had a one-track variant beside the real ones), so the one whose track count matches is used.
- libudfread (inside libVLC) can't read macOS `newfs_udf` 2.50 images, though our own `Udf` reader can. Real Blu-ray ISOs haven't been tried yet.

## Discs and library

- Disc type comes from the disc's own structure, for folders and images alike (`DiscFs`: `FolderFs`, `Udf` incl. the 2.50 metadata partition, `Iso9660`). Test the readers on real images with `BDP_TEST_DISCS="path:path" ./gradlew testDebugUnitTest`.
- macOS leaves `._*` files everywhere on the drive (including inside `BDMV/META/DL`); every listing must skip dot files.
- Episode detection (`Episodes.detect`): titles over 8 min with a median under 70 min; similar lengths (0.6–1.6× median); drop exact-length duplicates and a "play all" title; a long non-"play all" title means a film with extras. Disney DVDs have many decoy titles of film length; menus mode follows the disc's own program, while "Main video" picks the longest title.
- Names: generic folder or file names (`Disc1`, `D2`) take the parent folder's name; "S4 D1" is spelled "Season 4 Disc 1"; rows sort naturally.
- Resume points are only kept for titles of 8 minutes or more, after the first minute; when an episode ends, the next episode is saved at 0:00 ("Next up: episode N").
