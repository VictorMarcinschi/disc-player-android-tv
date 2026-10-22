package dev.discplayer.library

import java.io.File

enum class DiscType(val label: String) {
    DVD("DVD"),
    BLURAY("BLU-RAY"),
    UHD("4K ULTRA HD"),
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

    /** libVLC MRL. bluray:// and dvd:// open the disc structure with menu support. */
    val mrl: String
        get() = when (type) {
            DiscType.DVD -> "dvd://" + File(path).absolutePath
            else -> "bluray://" + File(path).absolutePath
        }

    val supportsMenus: Boolean get() = type == DiscType.DVD || !hasJavaMenus
}
