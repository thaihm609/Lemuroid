package com.swordfish.lemuroid.app.shared.translate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swordfish.lemuroid.R

/**
 * Card with the translation, drawn over the game.
 * [onDismiss] adds a close button (phones); without it the card is display only (TV).
 */
@Composable
fun TranslationOverlay(
    state: TranslationUiState,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onEdit: ((TranslatedItem) -> Unit)? = null,
    largeText: Boolean = false,
    maxHeight: androidx.compose.ui.unit.Dp = 220.dp,
) {
    if (state is TranslationUiState.Idle) return

    val textSize = if (largeText) 22.sp else 16.sp
    val originalSize = if (largeText) 14.sp else 12.sp

    Column(
        modifier =
            modifier
                .background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(16.dp))
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.translate_title),
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = if (onDismiss == null) 4.dp else 0.dp),
            )
            if (onDismiss != null) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.translate_close),
                        tint = Color.White,
                    )
                }
            }
        }

        when (state) {
            is TranslationUiState.Working -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    Text(text = stringResource(state.message), color = Color.White, fontSize = textSize)
                }
            }
            is TranslationUiState.Failed -> {
                Text(
                    text = state.message,
                    color = Color(0xFFFF8A80),
                    fontSize = textSize,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            is TranslationUiState.Result -> {
                Column(
                    modifier =
                        Modifier
                            .heightIn(max = maxHeight)
                            .verticalScroll(rememberScrollState())
                            .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    state.items.forEach { item ->
                        Row(verticalAlignment = Alignment.Top) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.translated,
                                    color = Color.White,
                                    fontSize = textSize,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = item.original,
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = originalSize,
                                )
                            }
                            if (onEdit != null) {
                                IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.translate_edit),
                                        tint = Color.White.copy(alpha = 0.7f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            TranslationUiState.Idle -> Unit
        }
    }
}
