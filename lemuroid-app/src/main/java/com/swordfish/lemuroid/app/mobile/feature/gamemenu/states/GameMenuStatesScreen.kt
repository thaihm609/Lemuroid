package com.swordfish.lemuroid.app.mobile.feature.gamemenu.states

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsMenuLink

@Composable
fun GameMenuStatesScreen(
    viewModel: GameMenuStatesViewModel,
    onStateClicked: (Int) -> Unit,
) {
    val state = viewModel.uiStates.collectAsState(initial = GameMenuStatesViewModel.State())

    val pendingDelete = remember { mutableStateOf<Int?>(null) }

    pendingDelete.value?.let { index ->
        AlertDialog(
            onDismissRequest = { pendingDelete.value = null },
            title = { Text(text = stringResource(R.string.game_menu_state_delete_title)) },
            text = { Text(text = stringResource(R.string.game_menu_state_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSlot(index)
                        pendingDelete.value = null
                    },
                ) { Text(text = stringResource(R.string.game_menu_state_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete.value = null }) {
                    Text(text = stringResource(android.R.string.cancel))
                }
            },
        )
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        state.value.entries.forEachIndexed { index, entry ->
            Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
            LemuroidSettingsMenuLink(
                title = { Text(text = entry.title) },
                subtitle = { Text(text = entry.description) },
                enabled = entry.enabled,
                icon = {
                    if (entry.preview != null) {
                        Image(
                            modifier = Modifier.size(48.dp),
                            bitmap = entry.preview.asImageBitmap(),
                            contentScale = ContentScale.Crop,
                            contentDescription = null,
                        )
                    }
                },
                onClick = { onStateClicked(index) },
            )
            }
            if (entry.exists) {
                IconButton(onClick = { pendingDelete.value = index }) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.game_menu_state_delete),
                    )
                }
            }
            }
        }
    }
}
