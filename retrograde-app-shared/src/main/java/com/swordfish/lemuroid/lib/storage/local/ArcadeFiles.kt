package com.swordfish.lemuroid.lib.storage.local

import java.util.Locale

/**
 * Arcade (FBNeo) zips, recognised like in the iOS app: a zip in a folder whose path contains
 * "fbneo", "arcade", "neogeo", "fba", "mame" or "cps1/2/3" is an arcade game.
 * BIOS sets (neogeo.zip…) are not games: they are copied to system/fbneo, where FBNeo looks for them.
 */
object ArcadeFiles {
    private val FOLDER_HINTS = listOf("fbneo", "arcade", "neogeo", "fba", "mame", "cps1", "cps2", "cps3")

    private val BIOS_SETS =
        setOf(
            "neogeo", "aes", "pgm", "skns", "decocass", "isgsm", "nmk004", "ym2608", "cchip", "bubsys",
            "namcoc69", "namcoc70", "namcoc75", "midssio", "qsound", "hiscore",
        )

    fun isArcadeFolder(path: String?): Boolean {
        val lower = path?.lowercase(Locale.ROOT) ?: return false
        return FOLDER_HINTS.any { lower.contains(it) }
    }

    /** Neo Geo BIOS sets that Geolith (.neo games) reads from the root of the system folder. */
    fun isNeoGeoBios(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        return lower == "neogeo.zip" || lower == "aes.zip"
    }

    fun isBios(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        return lower.endsWith(".zip") && lower.removeSuffix(".zip") in BIOS_SETS
    }
}
