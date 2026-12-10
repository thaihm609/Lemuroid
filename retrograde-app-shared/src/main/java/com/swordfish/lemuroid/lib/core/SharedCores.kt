package com.swordfish.lemuroid.lib.core

import com.swordfish.lemuroid.lib.library.CoreID

/**
 * Cores shared with the iOS app (LemuroidiOS): both apps use libretro cores built from the same
 * commits, so save states move between them in both directions. They are built by the
 * "Build cores" workflow of LemuroidiOS and published in its release [TAG].
 * 32-bit devices (TV boxes such as the Mi Box) get the armeabi-v7a builds; a core without one,
 * and the other cores, keep using LemuroidCores.
 */
object SharedCores {
    const val TAG = "cores-2026.12.08"

    /** Folder name of the downloaded cores: changing it replaces the cores already downloaded. */
    const val VERSION = "1.17.0-shared-2026.12.08b"

    private const val BASE_URL = "https://github.com/thaihm609/LemuroidiOS/releases/download/$TAG/"

    private val CORES_BY_ABI =
        mapOf(
            "arm64-v8a" to
                setOf("mgba", "snes9x", "fceumm", "gambatte", "genesis_plus_gx", "melonds", "fbneo", "geolith"),
            // melonDS DS has no 32-bit build.
            "armeabi-v7a" to
                setOf("mgba", "snes9x", "fceumm", "gambatte", "genesis_plus_gx", "fbneo", "geolith"),
        )

    fun downloadUrl(
        coreID: CoreID,
        abi: String,
    ): String? {
        if (coreID.coreName !in CORES_BY_ABI[abi].orEmpty()) return null
        return "${BASE_URL}android-$abi-${coreID.libretroFileName}"
    }
}
