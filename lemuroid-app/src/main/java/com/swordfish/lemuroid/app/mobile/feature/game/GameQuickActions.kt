package com.swordfish.lemuroid.app.mobile.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.app.shared.translate.TranslationOverlay
import com.swordfish.lemuroid.app.shared.translate.TranslationUiState

private val ButtonSize = 44.dp
private val ButtonSpacing = 8.dp
private val EdgeGap = 6.dp

/**
 * Optional shortcut buttons on the phone game screen: translate, fast-forward, quick save and quick load.
 * They sit next to the game picture (below it in portrait, in the free side in landscape) so they do
 * not cover it. Each one is switched on or off from the game menu.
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
    val topEndInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val groupLength = ButtonSize * count + ButtonSpacing * (count - 1).coerceAtLeast(0)

        // Where the buttons go: a free strip beside the game picture, or the corner as a fallback.
        var rowBelow: Pair<Dp, Dp>? = null // x, y of a horizontal row
        var columnSide: Pair<Dp, Dp>? = null // x, y of a vertical column
        if (viewport != null && count > 0) {
            with(density) {
                val left = viewport.left.toDp()
                val right = viewport.right.toDp()
                val bottom = viewport.bottom.toDp()
                if (!isLandscape) {
                    if (screenHeight - bottom >= 160.dp) {
                        rowBelow = Pair((screenWidth - groupLength) / 2, bottom + EdgeGap)
                    }
                } else {
                    val leftGutter = left
                    val rightGutter = screenWidth - right
                    if (maxOf(leftGutter, rightGutter) >= ButtonSize + 16.dp) {
                        val x =
                            if (rightGutter >= leftGutter) {
                                right + (rightGutter - ButtonSize) / 2
                            } else {
                                (leftGutter - ButtonSize) / 2
                            }
                        columnSide = Pair(x, 56.dp)
                    }
                }
            }
        }

        val buttons: @Composable () -> Unit = {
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

        val row = rowBelow
        val column = columnSide
        when {
            count == 0 -> Unit
            row != null ->
                Row(
                    modifier = Modifier.offset(x = row.first, y = row.second),
                    horizontalArrangement = Arrangement.spacedBy(ButtonSpacing),
                ) { buttons() }
            column != null ->
                Column(
                    modifier = Modifier.offset(x = column.first, y = column.second),
                    verticalArrangement = Arrangement.spacedBy(ButtonSpacing),
                ) { buttons() }
            else ->
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .windowInsetsPadding(topEndInsets)
                            .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(ButtonSpacing),
                ) { buttons() }
        }

        // The translation card goes below the picture in portrait (free space), over the top in landscape.
        val cardModifier =
            if (row != null) {
                Modifier
                    .offset(y = row.second + ButtonSize + ButtonSpacing)
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = 200.dp)
                    .align(Alignment.TopCenter)
            } else {
                Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(topStartInsets)
                    .padding(start = 12.dp, end = 64.dp, top = 8.dp)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
            }
        TranslationOverlay(
            state = translationState,
            onDismiss = { viewModel.dismissTranslation() },
            modifier = cardModifier,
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
