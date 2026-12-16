package com.swordfish.lemuroid.app.mobile.feature.settings.general

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.translate.GeminiTranslator
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidCardSettingsGroup
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsList
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsSwitch
import com.swordfish.lemuroid.app.utils.android.settings.booleanPreferenceState
import com.swordfish.lemuroid.app.utils.android.settings.indexPreferenceState
import com.swordfish.lemuroid.app.utils.android.stringListResource
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper

@Composable
fun TranslationSettings() {
    LemuroidCardSettingsGroup(
        title = { Text(text = stringResource(id = R.string.settings_category_translate)) },
    ) {
        LemuroidSettingsSwitch(
            state = booleanPreferenceState(R.string.pref_key_translate_show_button, true),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_show_button)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_translate_show_button)) },
        )
        LemuroidSettingsSwitch(
            state = booleanPreferenceState(R.string.pref_key_translate_show_fast_forward_button, true),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_show_fast_forward_button)) },
            subtitle = {
                Text(text = stringResource(id = R.string.settings_description_translate_show_fast_forward_button))
            },
        )
        LemuroidSettingsList(
            state =
                indexPreferenceState(
                    R.string.pref_key_translate_provider,
                    "google",
                    stringListResource(R.array.pref_key_translate_provider_values).toList(),
                ),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_provider)) },
            items = stringListResource(R.array.pref_key_translate_provider_display_names),
        )
        ApiKeyField()
        TextPreferenceField(
            key = stringResource(id = R.string.pref_key_translate_gemini_model),
            label = stringResource(id = R.string.settings_title_translate_gemini_model),
            hint = stringResource(id = R.string.settings_description_translate_gemini_model),
            default = GeminiTranslator.DEFAULT_MODEL,
        )
        LemuroidSettingsSwitch(
            state = booleanPreferenceState(R.string.pref_key_translate_ai_vision, true),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_ai_vision)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_translate_ai_vision)) },
        )
        LemuroidSettingsList(
            state =
                indexPreferenceState(
                    R.string.pref_key_translate_target,
                    "vi",
                    stringListResource(R.array.pref_key_translate_target_values).toList(),
                ),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_target)) },
            items = stringListResource(R.array.pref_key_translate_target_display_names),
        )
        LemuroidSettingsList(
            state =
                indexPreferenceState(
                    R.string.pref_key_translate_source,
                    "latin",
                    stringListResource(R.array.pref_key_translate_source_values).toList(),
                ),
            title = { Text(text = stringResource(id = R.string.settings_title_translate_source)) },
            items = stringListResource(R.array.pref_key_translate_source_display_names),
        )
        Text(
            text = stringResource(id = R.string.settings_description_translate_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
}

@Composable
private fun ApiKeyField() {
    val context = LocalContext.current
    val key = stringResource(id = R.string.pref_key_translate_api_key)
    val preferences = remember { SharedPreferencesHelper.getSharedPreferences(context) }
    var value by remember { mutableStateOf(preferences.getString(key, "").orEmpty()) }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = {
                value = it
                preferences.edit().putString(key, it.trim()).apply()
            },
            singleLine = true,
            label = { Text(text = stringResource(id = R.string.settings_title_translate_api_key)) },
            supportingText = { Text(text = stringResource(id = R.string.settings_description_translate_api_key)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
    }
}

@Composable
private fun TextPreferenceField(
    key: String,
    label: String,
    hint: String,
    default: String,
) {
    val context = LocalContext.current
    val preferences = remember { SharedPreferencesHelper.getSharedPreferences(context) }
    var value by remember { mutableStateOf(preferences.getString(key, "").orEmpty().ifBlank { default }) }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = {
                value = it
                preferences.edit().putString(key, it.trim()).apply()
            },
            singleLine = true,
            label = { Text(text = label) },
            supportingText = { Text(text = hint) },
        )
    }
}
