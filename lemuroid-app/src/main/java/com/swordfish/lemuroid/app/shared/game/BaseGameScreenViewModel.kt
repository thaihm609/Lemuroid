package com.swordfish.lemuroid.app.shared.game

import android.content.Context
import android.content.SharedPreferences
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fredporciuncula.flow.preferences.FlowSharedPreferences
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.game.GameService
import com.swordfish.lemuroid.app.mobile.feature.settings.SettingsManager
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelInput
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelRetroGameView
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelSaves
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelSideEffects
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelTilt
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelTouchControls
import com.swordfish.lemuroid.app.shared.input.InputDeviceManager
import com.swordfish.lemuroid.app.shared.rumble.RumbleManager
import com.swordfish.lemuroid.app.shared.settings.ControllerConfigsManager
import com.swordfish.lemuroid.app.shared.settings.HapticFeedbackMode
import com.swordfish.lemuroid.app.shared.translate.ScreenTranslator
import com.swordfish.lemuroid.app.shared.translate.TranslatedItem
import com.swordfish.lemuroid.app.shared.translate.TranslationUiState
import com.swordfish.lemuroid.common.longAnimationDuration
import com.swordfish.lemuroid.lib.controller.ControllerConfig
import com.swordfish.lemuroid.lib.core.CoreVariablesManager
import com.swordfish.lemuroid.lib.game.GameLoader
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemCoreConfig
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.saves.SavesManager
import com.swordfish.lemuroid.lib.saves.StatesManager
import com.swordfish.lemuroid.lib.saves.StatesPreviewManager
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.touchinput.radial.sensors.TiltConfiguration
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager
import gg.padkit.inputevents.InputEvent
import gg.padkit.inputstate.InputState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import timber.log.Timber

class BaseGameScreenViewModel(
    private val appContext: Context,
    game: Game,
    settingsManager: SettingsManager,
    inputDeviceManager: InputDeviceManager,
    controllerConfigsManager: ControllerConfigsManager,
    private val system: GameSystem,
    systemCoreConfig: SystemCoreConfig,
    sharedPreferences: SharedPreferences,
    savesManager: SavesManager,
    statesManager: StatesManager,
    statesPreviewManager: StatesPreviewManager,
    coreVariablesManager: CoreVariablesManager,
    rumbleManager: RumbleManager,
) : ViewModel(), DefaultLifecycleObserver {
    class Factory(
        private val appContext: Context,
        private val game: Game,
        private val settingsManager: SettingsManager,
        private val inputDeviceManager: InputDeviceManager,
        private val controllerConfigsManager: ControllerConfigsManager,
        private val system: GameSystem,
        private val systemCoreConfig: SystemCoreConfig,
        private val sharedPreferences: SharedPreferences,
        private val savesManager: SavesManager,
        private val statesManager: StatesManager,
        private val statesPreviewManager: StatesPreviewManager,
        private val coreVariablesManager: CoreVariablesManager,
        private val rumbleManager: RumbleManager,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BaseGameScreenViewModel(
                appContext,
                game,
                settingsManager,
                inputDeviceManager,
                controllerConfigsManager,
                system,
                systemCoreConfig,
                sharedPreferences,
                savesManager,
                statesManager,
                statesPreviewManager,
                coreVariablesManager,
                rumbleManager,
            ) as T
        }
    }

    private val sideEffects = GameViewModelSideEffects(viewModelScope)
    val retroGameView =
        GameViewModelRetroGameView(
            appContext,
            system,
            systemCoreConfig,
            settingsManager,
            coreVariablesManager,
            sideEffects,
            rumbleManager,
            viewModelScope,
        )
    private val tilt = GameViewModelTilt(appContext, settingsManager)
    private val inputs =
        GameViewModelInput(
            appContext,
            system,
            systemCoreConfig,
            inputDeviceManager,
            controllerConfigsManager,
            retroGameView,
            tilt,
            sideEffects,
            viewModelScope,
        )
    private val touchControls =
        GameViewModelTouchControls(
            settingsManager,
            TouchControllerSettingsManager(sharedPreferences),
            retroGameView,
            inputs,
            tilt,
            sideEffects,
            viewModelScope,
        )
    private val saves =
        GameViewModelSaves(
            appContext,
            system,
            game,
            systemCoreConfig,
            retroGameView,
            settingsManager,
            savesManager,
            statesManager,
            statesPreviewManager,
            sideEffects,
        )

    val loadingState = MutableStateFlow(false)

    private val flowPreferences = FlowSharedPreferences(sharedPreferences)
    private val translator = ScreenTranslator(appContext, viewModelScope)
    private var autoTranslateJob: Job? = null
    private val translateSettingsRefresh = MutableStateFlow(0)
    private val fastForwardActive = MutableStateFlow(false)

    private inline fun withLoading(block: () -> Unit) {
        loadingState.value = true
        block()
        loadingState.value = false
    }

    fun getGameState(): Flow<GameViewModelRetroGameView.GameState> {
        return retroGameView.getGameState()
    }

    fun getSideEffects(): Flow<GameViewModelSideEffects.UiEffect> {
        return sideEffects.getUiEffects()
    }

    fun getTiltConfiguration(): Flow<TiltConfiguration> {
        return tilt.getTiltConfiguration()
    }

    fun getSimulatedTiltEvents(): Flow<InputState> {
        return tilt.getSimulatedTiltEvents()
    }

    fun getTouchControlsSettings(
        density: Density,
        insets: WindowInsets,
    ): Flow<TouchControllerSettingsManager.Settings?> {
        return touchControls.getTouchControlsSettings(density, insets)
    }

    fun getTouchHapticFeedbackMode(): Flow<HapticFeedbackMode> {
        return touchControls.getTouchHapticFeedbackMode()
    }

    fun createRetroView(
        context: Context,
        lifecycle: LifecycleOwner,
    ): GLRetroView {
        val (gameData, result) = retroGameView.createRetroView(context, lifecycle)
        viewModelScope.launch {
            gameData.quickSaveData?.let {
                saves.restoreAutoSaveAsync(it)
            }
        }
        return result
    }

    suspend fun loadGame(
        applicationContext: Context,
        game: Game,
        systemCoreConfig: SystemCoreConfig,
        gameLoader: GameLoader,
        requestLoadSave: Boolean,
    ) {
        Timber.i("Calling load game: $game")
        retroGameView.initialize(applicationContext, game, systemCoreConfig, gameLoader, requestLoadSave)
    }

    fun showEditControls(show: Boolean) {
        touchControls.showEditControls(show)
    }

    fun isEditControlShown(): Flow<Boolean> {
        return touchControls.isEditControlsShown()
    }

    fun updateTouchControllerSettings(touchControllerSettings: TouchControllerSettingsManager.Settings) {
        touchControls.updateTouchControllerSettings(touchControllerSettings)
    }

    fun resetTouchControls() {
        touchControls.resetTouchControls()
        resetShortcutPositions()
    }

    private fun shortcutPositionKey(landscape: Boolean) =
        if (landscape) "shortcut_position_landscape" else "shortcut_position_portrait"

    /** Saved place of the shortcut buttons as "x,y" in fractions of the screen, or empty for the default place. */
    fun getShortcutPosition(landscape: Boolean): Flow<String> {
        return flowPreferences.getString(shortcutPositionKey(landscape), "").asFlow()
    }

    fun saveShortcutPosition(
        landscape: Boolean,
        x: Float,
        y: Float,
    ) {
        flowPreferences.getString(shortcutPositionKey(landscape), "").set("$x,$y")
    }

    private fun resetShortcutPositions() {
        flowPreferences.getString(shortcutPositionKey(true), "").set("")
        flowPreferences.getString(shortcutPositionKey(false), "").set("")
    }

    fun onScreenOrientationChanged(orientation: TouchControllerSettingsManager.Orientation) {
        touchControls.updateScreenOrientation(orientation)
    }

    fun isTouchControllerVisible(): Flow<Boolean> {
        return touchControls.isTouchControllerVisible()
    }

    fun getTouchControllerConfig(): Flow<ControllerConfig> {
        return touchControls.getTouchControllerConfig()
    }

    fun changeTiltConfiguration(tiltConfig: TiltConfiguration) {
        tilt.changeTiltConfiguration(tiltConfig)
    }

    fun isMenuPressed(): Flow<Boolean> {
        return touchControls.isMenuPressed()
    }

    suspend fun saveSlot(index: Int) {
        if (loadingState.value) return
        withLoading {
            saves.saveSlot(index)
        }
    }

    suspend fun loadSlot(index: Int) {
        if (loadingState.value) return
        withLoading {
            saves.loadSlot(index)
        }
    }

    fun saveQuickSave() {
        Timber.d("Saving quick save")
        if (loadingState.value) return
        withLoading {
            saves.saveQuickSave()
        }
    }

    fun loadQuickSave() {
        Timber.d("Loading quick save")
        if (loadingState.value) return
        withLoading {
            saves.loadQuickSave()
        }
    }

    fun toggleFastForward() {
        val current = (retroGameView.retroGameView?.frameSpeed ?: 1) > 1
        setFastForward(!current)
    }

    fun setFastForward(enabled: Boolean) {
        retroGameView.retroGameView?.frameSpeed = if (enabled) 2 else 1
        fastForwardActive.value = enabled
    }

    fun isFastForwardActive(): Flow<Boolean> = fastForwardActive

    fun isFastForwardButtonVisible(): Flow<Boolean> {
        if (!system.fastForwardSupport) return MutableStateFlow(false)
        return booleanPreference(R.string.pref_key_translate_show_fast_forward_button, true)
    }

    fun isTranslateButtonVisible(): Flow<Boolean> {
        return booleanPreference(R.string.pref_key_translate_show_button, true)
    }

    fun isQuickSaveButtonVisible(): Flow<Boolean> {
        return booleanPreference(R.string.pref_key_shortcut_save_button, false)
    }

    fun isQuickLoadButtonVisible(): Flow<Boolean> {
        return booleanPreference(R.string.pref_key_shortcut_load_button, false)
    }

    suspend fun retranslate(text: String): String = translator.retranslate(text)

    fun correctTranslation(
        item: TranslatedItem,
        original: String,
        translated: String,
        pinTranslation: Boolean,
    ) = translator.correct(item, original, translated, pinTranslation)

    fun getTranslationState(): StateFlow<TranslationUiState> = translator.state

    /** Phone button: translates the current screen, or closes the translation when it is shown. */
    fun toggleTranslation() {
        if (translator.state.value !is TranslationUiState.Idle) {
            translator.dismiss()
            return
        }
        val view = retroGameView.retroGameView ?: return
        translator.translateOnce(view)
    }

    private var autoPausedByKey = false

    /**
     * Keyboard / pad shortcut. With the TV live translation on it pauses and resumes it; otherwise it
     * translates the screen once, or closes the translation when it is shown.
     */
    fun translateShortcut() {
        when {
            autoTranslateJob != null -> {
                autoPausedByKey = true
                setAutoTranslate(false)
            }
            autoPausedByKey -> {
                autoPausedByKey = false
                setAutoTranslate(true)
            }
            else -> toggleTranslation()
        }
    }

    /** The player went back to the game (button, touch): hide a translation that was shown once. */
    fun dismissTranslationOnPlay() {
        if (autoTranslateJob != null) return
        val state = translator.state.value
        if (state is TranslationUiState.Result || state is TranslationUiState.Failed) translator.dismiss()
    }

    fun dismissTranslation() {
        translator.dismiss()
    }

    /** TV: translation switched on in the game menu. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun isTvTranslateEnabled(): Flow<Boolean> {
        return translateSettingsRefresh
            .flatMapLatest { booleanPreference(R.string.pref_key_translate_tv_enabled, false) }
            .distinctUntilChanged()
    }

    /** Called when the game menu closes, in case its settings changed. */
    fun refreshTranslateSettings() {
        translateSettingsRefresh.value += 1
    }

    fun setAutoTranslate(enabled: Boolean) {
        autoTranslateJob?.cancel()
        autoTranslateJob = null
        if (!enabled) {
            translator.dismiss()
            return
        }
        autoTranslateJob =
            viewModelScope.launch {
                translator.runAuto { retroGameView.retroGameView }
            }
    }

    private fun booleanPreference(
        keyId: Int,
        default: Boolean,
    ): Flow<Boolean> {
        return flowPreferences.getBoolean(appContext.getString(keyId), default).asFlow()
    }

    suspend fun reset() =
        withLoading {
            try {
                delay(appContext.longAnimationDuration().toLong())
                retroGameView.retroGameViewFlow().reset()
            } catch (e: Throwable) {
                Timber.e(e, "Error in reset")
            }
        }

    fun requestFinish() {
        if (loadingState.value) return
        viewModelScope.launch {
            withLoading {
                val snapshot = saves.captureSaveSnapshot(true) ?: return@launch
                saves.writeSaveSnapshot(snapshot)
                sideEffects.requestSuccessfulFinish()
            }
        }
    }

    fun requestBackgroundSave() {
        if (loadingState.value) return
        GameService.schedule {
            val snapshot = saves.captureSaveSnapshot(false)
            saves.writeSaveSnapshot(snapshot)
        }
    }

    fun handleVirtualInputEvent(events: List<InputEvent>) {
        touchControls.handleVirtualInputEvent(events)
    }

    override fun onCreate(owner: LifecycleOwner) {
        super.onCreate(owner)

        owner.lifecycle.addObserver(tilt)
        owner.lifecycle.addObserver(inputs)
        owner.lifecycle.addObserver(retroGameView)
        owner.lifecycle.addObserver(touchControls)
    }

    fun sendKeyEvent(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        val handled = inputs.sendKeyEvent(keyCode, event)
        if (handled && event.action == KeyEvent.ACTION_DOWN && !inputs.isShortcutKey(keyCode)) {
            dismissTranslationOnPlay()
        }
        return handled
    }

    fun sendMotionEvent(event: MotionEvent): Boolean {
        return inputs.sendMotionEvent(event)
    }
}
