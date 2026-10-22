package dev.discplayer.library

import android.net.Uri
import java.io.File

enum class DiscType(val label: String) {
    DVD("DVD"),
    BLURAY("BLU-RAY"),
    UHD("4K ULTRA HD"),
    /** A folder of MakeMKV video files (title_t00.mkv, ...): each file is one title. */
    MKV("VIDEO FILES"),
}

/**
 * One backed-up disc: a folder containing BDMV/ (Blu-ray) or VIDEO_TS/ (DVD),
 * exactly as written by MakeMKV's "Backup" mode.
 */
data class Disc(
    val path: String,
    val title: String,
    val type: DiscType,
    /** Blu-ray uses BD-J (Java) menus. libVLC can't run them -> play titles directly. */
    val hasJavaMenus: Boolean,
    val coverPath: String?,
    val backdropPath: String?,
    val volumeName: String,
) {
    val id: String get() = path

    /**
     * libVLC MRL. bluray:// and dvd:// open the disc structure (folder or .iso) with menu support.
     * DVDs always go through dvdnav: dvdsimple:// never reports title lengths. The path is
     * percent-encoded (spaces, '#', '?' in names); VLC decodes it again.
     */
    val mrl: String
        get() = when (type) {
            DiscType.DVD -> "dvd://"
            DiscType.MKV -> "file://"   // the folder; the player opens its files one by one
            else -> "bluray://"
        } + Uri.encode(File(path).absolutePath, "/")

    val isBluRay: Boolean get() = type == DiscType.BLURAY || type == DiscType.UHD

    val supportsMenus: Boolean get() = type == DiscType.DVD || (isBluRay && !hasJavaMenus)
}
