package com.swordfish.lemuroid.app.tv.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel

@Composable
fun TVGameScreen(viewModel: BaseGameScreenViewModel) {
    val localContext = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            viewModel.createRetroView(localContext, lifecycle).apply {
                // Compose's AndroidViewHolder does not punch a transparent hole in the window for
                // SurfaceViews, so the (translucent, full screen) activity window stays visible above
                // the game. On Amlogic boxes (e.g. Xiaomi Mi Box) the hardware composer then falls back
                // to GPU composition of two 1080p layers every frame, stealing the GPU from the emulator
                // and dropping to ~40 fps. Placing the opaque game surface on top hides the window layer
                // entirely, leaving a single layer that the hardware composer handles on its own.
                // The TV game menu is a separate activity, so nothing needs to be drawn above the game.
                setZOrderOnTop(true)
            }
        },
    )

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
