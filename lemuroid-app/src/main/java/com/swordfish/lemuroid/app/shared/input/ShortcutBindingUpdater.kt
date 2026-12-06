package com.swordfish.lemuroid.app.shared.input

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.settings.GameShortcutType
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.runBlocking

/**
 * Records a shortcut for a game action (menu, quick save, quick load, fast forward).
 *
 * The user can either press a single key, or two different keys one after the other to bind a
 * combo. After the first key is released we wait [SECOND_KEY_TIMEOUT_MS]: if no second key comes,
 * the shortcut is bound to that single key. Single key shortcuts are stored as a pair of the same
 * key, so the stored format stays compatible with older versions.
 */
@OptIn(DelicateCoroutinesApi::class)
class ShortcutBindingUpdater(
    private val inputDeviceManager: InputDeviceManager,
    intent: Intent,
    private val onBindingCompleted: () -> Unit = {},
) {
    val extras = parseExtras(intent)

    private var firstKeyCodeInCombo: Int? = null
    private var device: InputDevice? = null
    private var completed = false

    private val handler = Handler(Looper.getMainLooper())

    private val singleKeyTimeout =
        Runnable {
            val keyCode = firstKeyCodeInCombo ?: return@Runnable
            val targetDevice = device ?: return@Runnable
            bind(targetDevice, Pair(InputKey(keyCode), InputKey(keyCode)))
            onBindingCompleted()
        }

    fun getTitle(context: Context): String {
        return context.getString(R.string.shortcut_binding_update_title, extras.shortcutType.displayName())
    }

    fun getMessage(context: Context): String {
        return context.getString(R.string.shortcut_binding_update_description_single_or_combo, extras.device.name)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> onKeyDown(event)
            KeyEvent.ACTION_UP -> onKeyUp(event)
            else -> false
        }
    }

    /** Must be called when the binding screen goes away, so no late binding happens. */
    fun cancel() {
        handler.removeCallbacks(singleKeyTimeout)
    }

    private fun onKeyDown(event: KeyEvent): Boolean {
        if (!isTargetedDevice(event.device)) return false
        // A second key is coming: do not bind the first one alone.
        if (firstKeyCodeInCombo != null && firstKeyCodeInCombo != event.keyCode) {
            handler.removeCallbacks(singleKeyTimeout)
        }
        return true
    }

    private fun onKeyUp(event: KeyEvent): Boolean {
        if (completed || !isTargetedDevice(event.device)) return false

        val firstKeyCode = firstKeyCodeInCombo
        if (firstKeyCode == null) {
            firstKeyCodeInCombo = event.keyCode
            device = event.device
            handler.postDelayed(singleKeyTimeout, SECOND_KEY_TIMEOUT_MS)
            return false // wait for an optional second key
        }

        if (firstKeyCode == event.keyCode) {
            // Same key pressed again: confirm it as a single key shortcut right away.
            handler.removeCallbacks(singleKeyTimeout)
            bind(event.device, Pair(InputKey(firstKeyCode), InputKey(firstKeyCode)))
            return true
        }

        handler.removeCallbacks(singleKeyTimeout)
        bind(event.device, Pair(InputKey(firstKeyCode), InputKey(event.keyCode)))
        return true
    }

    private fun bind(
        targetDevice: InputDevice,
        keys: Pair<InputKey, InputKey>,
    ) {
        if (completed) return
        completed = true
        // TODO runBlocking here should go away.
        runBlocking {
            inputDeviceManager.updateShortcutBinding(targetDevice, extras.shortcutType, keys)
        }
    }

    private fun isTargetedDevice(device: InputDevice?): Boolean {
        return device != null && extras.device.name == device.name
    }

    private fun parseExtras(intent: Intent): IntentExtras {
        val device =
            intent.extras?.getParcelable<InputDevice>(REQUEST_DEVICE)
                ?: throw IllegalArgumentException("REQUEST_DEVICE has not been passed")

        val shortcutType =
            intent.extras?.getString(REQUEST_SHORTCUT_TYPE)
                ?: throw IllegalArgumentException("REQUEST_SHORTCUT_TYPE has not been passed")

        return IntentExtras(device, GameShortcutType.valueOf(shortcutType))
    }

    data class IntentExtras(val device: InputDevice, val shortcutType: GameShortcutType)

    companion object {
        const val REQUEST_DEVICE = "REQUEST_DEVICE"
        const val REQUEST_SHORTCUT_TYPE = "REQUEST_SHORTCUT_TYPE"
        private const val SECOND_KEY_TIMEOUT_MS = 1_500L
    }
}
