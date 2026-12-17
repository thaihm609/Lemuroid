package com.swordfish.lemuroid.app.mobile.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.app.shared.translate.TranslatedItem
import com.swordfish.lemuroid.app.shared.translate.TranslationOverlay
import com.swordfish.lemuroid.app.shared.translate.TranslationUiState

private val ButtonSize = 44.dp
private val ButtonSpacing = 8.dp
private val EdgeGap = 6.dp

/**
 * Optional shortcut buttons on the phone game screen: translate, fast-forward, quick save and quick load.
 * They start in the free space around the game picture and can be moved: hold a button and drag.
 * Each one is switched on or off from the game menu.
 */
@Composable
fun GameQuickActions(
    viewModel: BaseGameScreenViewModel,
    viewport: Rect?,
    isLandscape: Boolean,
) {
    val showTranslate = viewModel.isTranslateButtonVisible().collectAsState(true).value
    val showFastForward = viewModel.isFastForwardButtonVisible().collectAsState(true).value
    val showSave = viewModel.isQuickSaveButtonVisible().collectAsState(false).value
    val showLoad = viewModel.isQuickLoadButtonVisible().collectAsState(false).value
    val fastForwardActive = viewModel.isFastForwardActive().collectAsState(false).value
    val translationState = viewModel.getTranslationState().collectAsState().value

    val count = listOf(showTranslate, showFastForward, showSave, showLoad).count { it }
    val density = LocalDensity.current
    val topStartInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)

    val savedPosition = viewModel.getShortcutPosition(isLandscape).collectAsState("").value
    var dragging by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val groupLength = ButtonSize * count + ButtonSpacing * (count - 1).coerceAtLeast(0)
        val groupWidth = if (isLandscape) ButtonSize else groupLength
        val groupHeight = if (isLandscape) groupLength else ButtonSize
        val maxX = (screenWidth - groupWidth).coerceAtLeast(0.dp)
        val maxY = (screenHeight - groupHeight).coerceAtLeast(0.dp)

        // Default place: the bottom edge of the game area (portrait) or the free side of the picture
        // (landscape), clear of the game picture in most cases. Hold and drag the buttons to move them.
        val default: Pair<Dp, Dp> =
            with(density) {
                val bottom = viewport?.bottom?.toDp()
                val left = viewport?.left?.toDp() ?: 0.dp
                val right = viewport?.right?.toDp() ?: screenWidth
                if (!isLandscape) {
                    Pair((screenWidth - groupWidth) / 2, (bottom ?: (screenHeight / 2)) - groupHeight - EdgeGap)
                } else {
                    val leftGutter = left
                    val rightGutter = screenWidth - right
                    val gutterX = if (rightGutter >= leftGutter) right + rightGutter / 2 else leftGutter / 2
                    Pair(gutterX - ButtonSize / 2, 56.dp)
                }
            }
        val saved =
            savedPosition.split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 }
                ?.let { Pair(screenWidth * it[0], screenHeight * it[1]) }
        val base = saved ?: default
        val baseFraction =
            rememberUpdatedState(
                Pair(base.first.coerceIn(0.dp, maxX) / screenWidth, base.second.coerceIn(0.dp, maxY) / screenHeight),
            )
        val current = dragging?.let { Pair(screenWidth * it.first, screenHeight * it.second) } ?: base
        val x = current.first.coerceIn(0.dp, maxX)
        val y = current.second.coerceIn(0.dp, maxY)

        if (count > 0) {
            val modifier =
                Modifier
                    .offset(x = x, y = y)
                    .pointerInput(isLandscape, screenWidth, screenHeight) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragging = baseFraction.value },
                            onDragEnd = {
                                dragging?.let { viewModel.saveShortcutPosition(isLandscape, it.first, it.second) }
                                dragging = null
                            },
                            onDragCancel = { dragging = null },
                            onDrag = { change, amount ->
                                change.consume()
                                val from = dragging ?: baseFraction.value
                                val dx = amount.x.toDp() / screenWidth
                                val dy = amount.y.toDp() / screenHeight
                                dragging =
                                    Pair(
                                        (from.first + dx).coerceIn(0f, maxX / screenWidth),
                                        (from.second + dy).coerceIn(0f, maxY / screenHeight),
                                    )
                            },
                        )
                    }
            val content: @Composable () -> Unit = {
                ShortcutButtons(
                    showTranslate,
                    showFastForward,
                    showSave,
                    showLoad,
                    viewModel,
                    translationState,
                    fastForwardActive,
                )
            }
            if (isLandscape) {
                Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ButtonSpacing)) { content() }
            } else {
                Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(ButtonSpacing)) { content() }
            }
        }

        // The translation card sits just above the buttons in portrait, over the top in landscape.
        val cardModifier =
            if (!isLandscape) {
                Modifier
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = 220.dp)
                    .align(Alignment.TopCenter)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val bottomPx = (y - EdgeGap).roundToPx()
                        layout(placeable.width, 0) {
                            placeable.place(0, (bottomPx - placeable.height).coerceAtLeast(0))
                        }
                    }
            } else {
                Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(topStartInsets)
                    .padding(start = 12.dp, end = 64.dp, top = 8.dp)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
            }
        var editing by remember { mutableStateOf<TranslatedItem?>(null) }
        TranslationOverlay(
            state = translationState,
            onDismiss = { viewModel.dismissTranslation() },
            onEdit = { editing = it },
            modifier = cardModifier,
        )
        editing?.let { TranslationEditDialog(viewModel, it) { editing = null } }
    }
}

@Composable
private fun ShortcutButtons(
    showTranslate: Boolean,
    showFastForward: Boolean,
    showSave: Boolean,
    showLoad: Boolean,
    viewModel: BaseGameScreenViewModel,
    translationState: TranslationUiState,
    fastForwardActive: Boolean,
) {
    if (showTranslate) {
        QuickActionButton(
            icon = Icons.Default.Translate,
            contentDescription = stringResource(R.string.translate_button_description),
            active = translationState !is TranslationUiState.Idle,
            onClick = { viewModel.toggleTranslation() },
        )
    }
    if (showFastForward) {
        QuickActionButton(
            icon = Icons.Default.FastForward,
            contentDescription = stringResource(R.string.fast_forward_button_description),
            active = fastForwardActive,
            onClick = { viewModel.toggleFastForward() },
        )
    }
    if (showSave) {
        QuickActionButton(
            icon = Icons.Default.Save,
            contentDescription = stringResource(R.string.game_shortcut_save_description),
            active = false,
            onClick = { viewModel.saveQuickSave() },
        )
    }
    if (showLoad) {
        QuickActionButton(
            icon = Icons.Default.Restore,
            contentDescription = stringResource(R.string.game_shortcut_load_description),
            active = false,
            onClick = { viewModel.loadQuickSave() },
        )
    }
}

@Composable
private fun QuickActionButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val background = if (active) Color(0xFF1E88E5).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.45f)
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(44.dp).background(background, CircleShape),
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = Color.White)
    }
}
