package com.swordfish.lemuroid.lib.core

import com.swordfish.lemuroid.lib.library.CoreID

/**
 * Geolith (Neo Geo .neo games), which LemuroidCores does not have, built by the "Build cores"
 * workflow of LemuroidiOS and published in its release [TAG]. Every other core comes from
 * LemuroidCores 1.17.0, as in the original app: those builds start and run faster, and the iOS
 * app uses cores built from the same commits, so save states still move between the two apps.
 */
object SharedCores {
    const val TAG = "cores-2026.12.08"

    /** Folder name of the downloaded cores: changing it replaces the cores already downloaded. */
    const val VERSION = "1.17.0-shared-2026.12.08e"

    private const val BASE_URL = "https://github.com/thaihm609/LemuroidiOS/releases/download/$TAG/"

    private val CORES_BY_ABI =
        mapOf(
            "arm64-v8a" to setOf("geolith"),
            "armeabi-v7a" to setOf("geolith"),
        )

    fun downloadUrl(
        coreID: CoreID,
        abi: String,
    ): String? {
        if (coreID.coreName !in CORES_BY_ABI[abi].orEmpty()) return null
        return "${BASE_URL}android-$abi-${coreID.libretroFileName}"
    }
}
