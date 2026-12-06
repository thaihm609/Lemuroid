package com.swordfish.lemuroid.app.shared.game

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.game.GameActivity
import com.swordfish.lemuroid.app.mobile.feature.gamemenu.GameMenuActivity
import com.swordfish.lemuroid.app.shared.main.GameLaunchTaskHandler
import com.swordfish.lemuroid.app.tv.game.TVGameActivity
import com.swordfish.lemuroid.app.tv.gamemenu.TVGameMenuActivity
import com.swordfish.lemuroid.app.tv.input.TVGamePadShortcutBindingActivity
import com.swordfish.lemuroid.common.displayToast
import com.swordfish.lemuroid.lib.core.CoresSelection
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Starts games in the dedicated ":game" process.
 *
 * Only one game process can exist at a time. When the user leaves a game and immediately picks
 * another one (or the same one again), the previous process is usually still writing its save
 * files before exiting. Instead of refusing to start ("close the current game first"), we:
 *  - wait for the previous game to finish saving and exit, then start the requested game;
 *  - if the previous game is still alive in background, resume it (same game) or ask whether to
 *    resume it or save, close it and start the new one;
 *  - kill a game process that refuses to exit, so the app can never stay stuck.
 */
@OptIn(DelicateCoroutinesApi::class)
class GameLauncher(
    private val coresSelection: CoresSelection,
    private val gameLaunchTaskHandler: GameLaunchTaskHandler,
) {
    fun launchGameAsync(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onAbort: () -> Unit = {},
    ): Boolean {
        if (!GameProcessLock.isHeldByAnotherProcess(activity.applicationContext)) {
            startGame(activity, game, loadSave, leanback)
            return true
        }

        GlobalScope.launch(Dispatchers.Main) {
            handleBusyGameProcess(activity, game, loadSave, leanback, onAbort)
        }
        return true
    }

    private fun startGame(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
    ) {
        GlobalScope.launch {
            val system = GameSystem.findById(game.systemId)
            val coreConfig = coresSelection.getCoreConfigForSystem(system)
            gameLaunchTaskHandler.handleGameStart(activity.applicationContext)
            BaseGameActivity.launchGame(activity, coreConfig, game, loadSave, leanback)
        }
    }

    private suspend fun handleBusyGameProcess(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onAbort: () -> Unit,
    ) {
        val appContext = activity.applicationContext
        val running = withContext(Dispatchers.IO) { RunningGameRegistry.read(appContext) }

        when {
            // The previous game is closing: it is only saving before its process exits.
            running == null -> waitAndStart(activity, game, loadSave, leanback, onAbort, NORMAL_EXIT_TIMEOUT_MS)
            running.gameId == game.id -> resumeRunningGame(activity, running)
            else -> askAboutRunningGame(activity, running, game, loadSave, leanback, onAbort)
        }
    }

    private fun askAboutRunningGame(
        activity: Activity,
        running: RunningGameRegistry.RunningGame,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onAbort: () -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val options =
            arrayOf(
                activity.getString(R.string.game_running_resume, running.title),
                activity.getString(R.string.game_running_close_and_start, displayName(game)),
                activity.getString(android.R.string.cancel),
            )

        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.game_running_title, running.title))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> resumeRunningGame(activity, running)
                    1 -> closeRunningGameAndStart(activity, game, loadSave, leanback, onAbort)
                    else -> onAbort()
                }
            }
            .setOnCancelListener { onAbort() }
            .show()
    }

    private fun closeRunningGameAndStart(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onAbort: () -> Unit,
    ) {
        BaseGameActivity.requestQuitRunningGame(activity.applicationContext)
        GlobalScope.launch(Dispatchers.Main) {
            waitAndStart(activity, game, loadSave, leanback, onAbort, QUIT_TIMEOUT_MS)
        }
    }

    private suspend fun waitAndStart(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onAbort: () -> Unit,
        timeoutMs: Long,
    ) {
        val appContext = activity.applicationContext
        activity.displayToast(R.string.game_running_saving_previous)

        var exited = waitForGameProcessExit(appContext, timeoutMs)
        if (!exited) {
            Timber.w("Previous game process did not exit in %d ms. Killing it.", timeoutMs)
            killGameProcess(appContext)
            exited = waitForGameProcessExit(appContext, KILL_TIMEOUT_MS)
        }

        if (!exited) {
            activity.displayToast(R.string.game_process_another_game_running)
            onAbort()
            return
        }

        if (activity.isFinishing || activity.isDestroyed) return
        startGame(activity, game, loadSave, leanback)
    }

    private fun resumeRunningGame(
        activity: Activity,
        running: RunningGameRegistry.RunningGame,
    ) {
        val gameTask =
            runCatching {
                val activityManager = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                activityManager.appTasks.firstOrNull { task ->
                    task.taskInfo.topActivity?.className in GAME_PROCESS_ACTIVITIES
                }
            }.getOrNull()

        if (gameTask != null) {
            gameTask.moveToFront()
            return
        }

        // The game activity is in this same task, behind the current screen: bring it back.
        val gameActivity = if (running.leanback) TVGameActivity::class.java else GameActivity::class.java
        activity.startActivity(
            Intent(activity, gameActivity).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra(BaseGameActivity.EXTRA_RESUME_ONLY, true)
            },
        )
        activity.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private suspend fun waitForGameProcessExit(
        appContext: Context,
        timeoutMs: Long,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                val lockFree = !GameProcessLock.isHeldByAnotherProcess(appContext)
                if (lockFree && RunningGameRegistry.findGameProcessPid(appContext) == null) {
                    // Give the system a moment to clean up the dead process before reusing ":game".
                    delay(SETTLE_DELAY_MS)
                    return@withContext true
                }
                delay(POLL_INTERVAL_MS)
            }
            false
        }

    private fun killGameProcess(appContext: Context) {
        val pid = RunningGameRegistry.findGameProcessPid(appContext) ?: return
        Timber.w("Killing stuck game process %d", pid)
        Process.killProcess(pid)
    }

    private fun displayName(game: Game): String = game.customName?.takeIf { it.isNotBlank() } ?: game.title

    companion object {
        private const val POLL_INTERVAL_MS = 100L
        private const val SETTLE_DELAY_MS = 300L
        private const val NORMAL_EXIT_TIMEOUT_MS = 8_000L
        private const val QUIT_TIMEOUT_MS = 15_000L
        private const val KILL_TIMEOUT_MS = 3_000L

        private val GAME_PROCESS_ACTIVITIES =
            setOf(
                TVGameActivity::class.java.name,
                GameActivity::class.java.name,
                TVGameMenuActivity::class.java.name,
                GameMenuActivity::class.java.name,
                TVGamePadShortcutBindingActivity::class.java.name,
            )
    }
}
