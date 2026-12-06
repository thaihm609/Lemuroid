package com.swordfish.lemuroid.lib.savesync

/**
 * How conflicts are resolved when a file exists both on the device and in the cloud with a
 * different content. Files that exist on only one side are always copied to the other side,
 * nothing is ever deleted.
 */
enum class SaveSyncDirection {
    /** The most recently modified copy wins (default, used by automatic syncs). */
    NEWEST,

    /** The copy on this device wins: it overwrites the cloud copy. */
    PREFER_LOCAL,

    /** The cloud copy wins: it overwrites the copy on this device. */
    PREFER_REMOTE,
    ;

    /** True when the local copy must be uploaded over the remote one. */
    fun shouldUpload(
        localModifiedMillis: Long,
        remoteModifiedMillis: Long,
    ): Boolean {
        return when (this) {
            NEWEST -> localModifiedMillis > remoteModifiedMillis
            PREFER_LOCAL -> true
            PREFER_REMOTE -> false
        }
    }
}
