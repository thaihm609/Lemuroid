package com.swordfish.lemuroid.app.mobile.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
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

/**
 * Optional floating buttons on the phone game screen: translate the screen and fast-forward.
 * Each one can be hidden from Settings → Translation.
 */
@Composable
fun BoxScope.GameQuickActions(viewModel: BaseGameScreenViewModel) {
    val showTranslate = viewModel.isTranslateButtonVisible().collectAsState(true).value
    val showFastForward = viewModel.isFastForwardButtonVisible().collectAsState(true).value
    val fastForwardActive = viewModel.isFastForwardActive().collectAsState(false).value
    val translationState = viewModel.getTranslationState().collectAsState().value

    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)

    if (showTranslate || showFastForward) {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(insets)
                    .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
        }
    }

    TranslationOverlay(
        state = translationState,
        onDismiss = { viewModel.dismissTranslation() },
        modifier =
            Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
                .padding(start = 12.dp, end = 64.dp, top = 8.dp)
                .fillMaxWidth()
                .widthIn(max = 560.dp),
    )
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
