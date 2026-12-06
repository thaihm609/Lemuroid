package com.swordfish.lemuroid.app.shared.game

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import timber.log.Timber
import java.io.File
import java.util.Properties

/**
 * Small cross process record of the game currently shown by the ":game" process.
 *
 * The game process writes it when the game activity is created and clears it as soon as the
 * activity starts finishing. The main process reads it when the game process lock is still held,
 * to tell apart a game that is merely saving and shutting down from a game left running in the
 * background that the user may want to resume.
 */
object RunningGameRegistry {
    private const val FILE_NAME = "running_game.properties"
    private const val KEY_GAME_ID = "gameId"
    private const val KEY_TITLE = "title"
    private const val KEY_PID = "pid"
    private const val KEY_LEANBACK = "leanback"

    data class RunningGame(
        val gameId: Int,
        val title: String,
        val pid: Int,
        val leanback: Boolean,
    )

    fun markRunning(
        context: Context,
        gameId: Int,
        title: String,
        leanback: Boolean,
    ) {
        runCatching {
            val properties =
                Properties().apply {
                    setProperty(KEY_GAME_ID, gameId.toString())
                    setProperty(KEY_TITLE, title)
                    setProperty(KEY_PID, Process.myPid().toString())
                    setProperty(KEY_LEANBACK, leanback.toString())
                }
            val target = file(context)
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            tmp.outputStream().use { properties.store(it, null) }
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }.onFailure { Timber.e(it, "Unable to write running game registry") }
    }

    /** Clears the record, but only if it was written by the calling process. */
    fun clear(context: Context) {
        runCatching {
            val current = readRaw(context)
            if (current == null || current.pid == Process.myPid()) {
                file(context).delete()
            }
        }
    }

    /** Returns the game whose activity is still alive in a running game process, if any. */
    fun read(context: Context): RunningGame? {
        val record = readRaw(context) ?: return null
        val gamePid = findGameProcessPid(context)
        return if (gamePid != null && gamePid == record.pid) record else null
    }

    fun findGameProcessPid(context: Context): Int? {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val gameProcessName = "${context.packageName}:game"
        return runCatching {
            activityManager.runningAppProcesses
                ?.firstOrNull { it.processName == gameProcessName }
                ?.pid
        }.getOrNull()
    }

    private fun readRaw(context: Context): RunningGame? {
        val source = file(context)
        if (!source.exists()) return null
        return runCatching {
            val properties = Properties().apply { source.inputStream().use { load(it) } }
            RunningGame(
                gameId = properties.getProperty(KEY_GAME_ID).toInt(),
                title = properties.getProperty(KEY_TITLE, ""),
                pid = properties.getProperty(KEY_PID).toInt(),
                leanback = properties.getProperty(KEY_LEANBACK, "false").toBoolean(),
            )
        }.getOrNull()
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE_NAME)
}
