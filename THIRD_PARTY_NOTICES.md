# Third-party software

The app's own code is under the MIT License (see `LICENSE`). The APK built from it also contains the libraries below, which keep their own licenses.

| Library | Used for | License |
|---|---|---|
| [LibVLC for Android](https://code.videolan.org/videolan/vlc-android) (`org.videolan.android:libvlc-all` 3.7.6), including libbluray, libdvdnav/libdvdread, libudfread and FFmpeg | Playback, disc menus | LGPL-2.1-or-later (some bundled components have their own LGPL/GPL-compatible terms; see the VideoLAN sources) |
| AndroidX AppCompat, RecyclerView, Core KTX, Lifecycle | UI | Apache-2.0 |
| kotlinx.coroutines | Background work | Apache-2.0 |
| JUnit 4 (tests only) | Unit tests | EPL-1.0 |

LibVLC is linked dynamically (shared libraries inside the AAR), so it can be replaced with another build of the same version. The sources are available from VideoLAN at the link above.

This app doesn't decrypt discs. It plays backups that tools such as MakeMKV have already made.
