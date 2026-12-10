package com.swordfish.lemuroid.lib.core

import com.swordfish.lemuroid.lib.library.CoreID

/**
 * Cores shared with the iOS app (LemuroidiOS): both apps use libretro cores built from the same
 * commits, so save states move between them in both directions. They are built by the
 * "Build cores" workflow of LemuroidiOS and published in its release [TAG].
 * Other cores, and devices that are not arm64, keep using LemuroidCores.
 */
object SharedCores {
    const val TAG = "cores-2026.12.08"

    /** Folder name of the downloaded cores: changing it replaces the cores already downloaded. */
    const val VERSION = "1.17.0-shared-2026.12.08"

    private const val BASE_URL = "https://github.com/thaihm609/LemuroidiOS/releases/download/$TAG/"
    private const val ABI = "arm64-v8a"

    private val CORES = setOf("mgba", "snes9x", "fceumm", "gambatte", "genesis_plus_gx", "melonds", "fbneo", "geolith")

    fun downloadUrl(
        coreID: CoreID,
        abi: String,
    ): String? {
        if (abi != ABI || coreID.coreName !in CORES) return null
        return "${BASE_URL}android-$ABI-${coreID.libretroFileName}"
    }
}
