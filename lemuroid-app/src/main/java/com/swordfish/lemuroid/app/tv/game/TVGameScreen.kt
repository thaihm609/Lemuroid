package com.swordfish.lemuroid.app.tv.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.app.shared.translate.TranslationOverlay

@Composable
fun TVGameScreen(viewModel: BaseGameScreenViewModel) {
    val localContext = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            viewModel.createRetroView(localContext, lifecycle)
        },
    )

    // The "Translate screen" switch of the game menu turns the live translation on and off.
    LaunchedEffect(viewModel) {
        viewModel.isTvTranslateEnabled().collect { viewModel.setAutoTranslate(it) }
    }

    val translationState = viewModel.getTranslationState().collectAsState().value
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        TranslationOverlay(
            state = translationState,
            largeText = true,
            maxHeight = 200.dp,
            modifier =
                Modifier
                    .padding(horizontal = 64.dp, vertical = 32.dp)
                    .fillMaxWidth(),
        )
    }

    val isLoading =
        viewModel.loadingState
            .collectAsState(true)
            .value

    if (isLoading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    }
}
