// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.ai.AiProvider
import helium314.keyboard.clipboard.manager.TextExpansionCoordinator
import helium314.keyboard.clipboard.root.RootClipboardPreferences
import androidx.compose.ui.tooling.preview.Preview
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils.displayName
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.latin.utils.Theme
import helium314.keyboard.settings.initPreview
import helium314.keyboard.settings.preferences.Preference
import helium314.keyboard.latin.utils.previewDark
import helium314.keyboard.settings.screens.gesturedata.END_DATE_EPOCH_MILLIS
import helium314.keyboard.settings.screens.gesturedata.TWO_WEEKS_IN_MILLIS
import helium314.keyboard.latin.utils.prefs

@Composable
fun MainSettingsScreen(
    onClickAbout: () -> Unit,
    onClickAi: () -> Unit,
    onClickClipboard: () -> Unit,
    onClickFeatureSetup: () -> Unit,
    onClickTextCorrection: () -> Unit,
    onClickPreferences: () -> Unit,
    onClickToolbar: () -> Unit,
    onClickGestureTyping: () -> Unit,
    onClickDataGathering: () -> Unit,
    onClickAdvanced: () -> Unit,
    onClickAppearance: () -> Unit,
    onClickLanguage: () -> Unit,
    onClickLayouts: () -> Unit,
    onClickDictionaries: () -> Unit,
    onClickBack: () -> Unit,
) {
    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.heliboard_plus_settings_name),
        settings = emptyList(),
    ) {
        val context = LocalContext.current
        val prefs = context.prefs()
        val showSetup = FeatureSetupState.shouldShow(
            prefs.getBoolean(FeatureSetupState.PREF_COMPLETE, false),
            prefs.getBoolean(FeatureSetupState.PREF_DISMISSED, false),
        )
        val provider = runCatching { AiProvider.valueOf(prefs.getString("ai_provider", AiProvider.LOCAL.name)!!) }
            .getOrDefault(AiProvider.LOCAL)
        val aiEnabled = prefs.getBoolean("ai_remote_enabled", false)
        val expansionEnabled = prefs.getBoolean(TextExpansionCoordinator.PREF_ENABLED, true)
        val captureEnabled = prefs.getBoolean(RootClipboardPreferences.ENABLED, false)
        val enabledSubtypes = SubtypeSettings.getEnabledSubtypes(true)
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                Modifier.verticalScroll(rememberScrollState()).then(Modifier.padding(innerPadding))
            ) {
                if (showSetup) ElevatedCard(Modifier.padding(12.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.feature_setup_card_title))
                        Text(stringResource(R.string.feature_setup_card_summary), Modifier.padding(top = 4.dp))
                        Row {
                            TextButton(onClick = onClickFeatureSetup) { Text(stringResource(R.string.feature_setup_start)) }
                            TextButton(onClick = { prefs.edit { putBoolean(FeatureSetupState.PREF_DISMISSED, true) } }) {
                                Text(stringResource(R.string.feature_setup_skip))
                            }
                        }
                    }
                }
                Preference(
                    name = stringResource(R.string.ai_assistant_title),
                    description = if (!aiEnabled) stringResource(R.string.ai_status_off)
                        else stringResource(R.string.ai_main_status, provider.name.lowercase().replaceFirstChar(Char::uppercase)),
                    onClick = onClickAi,
                    icon = R.drawable.ic_settings_correction) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.clipboard_hub_title),
                    description = stringResource(
                        R.string.clipboard_main_status,
                        if (expansionEnabled) stringResource(R.string.status_on) else stringResource(R.string.status_off),
                        if (captureEnabled) stringResource(R.string.status_on) else stringResource(R.string.status_off),
                    ),
                    onClick = onClickClipboard,
                    icon = R.drawable.sym_keyboard_clipboard_rounded,
                ) { NextScreenIcon() }
                if (!showSetup) Preference(
                    name = stringResource(R.string.feature_setup_title),
                    description = stringResource(R.string.feature_setup_persistent_summary),
                    onClick = onClickFeatureSetup,
                    icon = R.drawable.ic_settings_about,
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.language_and_layouts_title),
                    description = enabledSubtypes.joinToString(", ") { it.displayName() },
                    onClick = onClickLanguage,
                    icon = R.drawable.ic_settings_languages
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_preferences),
                    onClick = onClickPreferences,
                    icon = R.drawable.ic_settings_preferences
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_appearance),
                    onClick = onClickAppearance,
                    icon = R.drawable.ic_settings_appearance
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_toolbar),
                    onClick = onClickToolbar,
                    icon = R.drawable.ic_settings_toolbar
                ) { NextScreenIcon() }
                if (JniUtils.sHaveGestureLib)
                    Preference(
                        name = stringResource(R.string.settings_screen_gesture),
                        onClick = onClickGestureTyping,
                        icon = R.drawable.ic_settings_gesture
                    ) { NextScreenIcon() }
                // we don't even show the menu if data gathering phase ended more than 2 weeks ago
                if (JniUtils.sHaveGestureLib && System.currentTimeMillis() < END_DATE_EPOCH_MILLIS + TWO_WEEKS_IN_MILLIS)
                    Preference(
                        name = stringResource(R.string.gesture_data_screen),
                        onClick = onClickDataGathering,
                        icon = R.drawable.ic_settings_gesture
                    ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_correction),
                    onClick = onClickTextCorrection,
                    icon = R.drawable.ic_settings_correction
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_secondary_layouts),
                    onClick = onClickLayouts,
                    icon = R.drawable.ic_ime_switcher
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.dictionary_settings_category),
                    onClick = onClickDictionaries,
                    icon = R.drawable.ic_dictionary
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.settings_screen_advanced),
                    onClick = onClickAdvanced,
                    icon = R.drawable.ic_settings_advanced
                ) { NextScreenIcon() }
                Preference(
                    name = stringResource(R.string.heliboard_plus_about_name),
                    onClick = onClickAbout,
                    icon = R.drawable.ic_settings_about
                ) { NextScreenIcon() }
            }
        }
    }
}

@Preview
@Composable
private fun PreviewScreen() {
    initPreview(LocalContext.current)
    Theme(previewDark) {
        Surface {
            MainSettingsScreen({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}
