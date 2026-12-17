package com.swordfish.lemuroid.app.mobile.feature.game

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.app.shared.translate.TranslatedItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Edits one translated line: the game's own text (maybe misread) and/or the translation. */
@Composable
fun TranslationEditDialog(
    viewModel: BaseGameScreenViewModel,
    item: TranslatedItem,
    onDismiss: () -> Unit,
) {
    var original by remember { mutableStateOf(item.original) }
    var translated by remember { mutableStateOf(item.translated) }
    var editedByHand by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.translate_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = original,
                    onValueChange = { original = it },
                    label = { Text(text = stringResource(R.string.translate_edit_original)) },
                )
                TextButton(
                    enabled = !busy && original.isNotBlank(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                translated = viewModel.retranslate(original)
                                editedByHand = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message ?: e.javaClass.simpleName
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(text = stringResource(R.string.translate_edit_retranslate))
                }
                error?.let { Text(text = it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = translated,
                    onValueChange = {
                        translated = it
                        if (!busy) editedByHand = true
                    },
                    label = { Text(text = stringResource(R.string.translate_edit_translation)) },
                )
                Text(
                    text = stringResource(R.string.translate_edit_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && original.isNotBlank() && translated.isNotBlank(),
                onClick = {
                    viewModel.correctTranslation(item, original, translated, editedByHand)
                    onDismiss()
                },
            ) { Text(text = stringResource(R.string.translate_edit_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.translate_edit_cancel)) }
        },
    )
}
