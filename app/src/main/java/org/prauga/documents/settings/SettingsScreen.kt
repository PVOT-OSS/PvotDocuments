// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prauga.pvot.coreui.PvotSectionHeader
import com.prauga.pvot.coreui.UiState
import com.prauga.pvot.designsystem.components.PvotScreen
import com.prauga.pvot.designsystem.components.PvotScreenDefaults
import com.prauga.pvot.designsystem.components.list.PvotListGroup
import com.prauga.pvot.designsystem.components.list.PvotPreferenceRow
import com.prauga.pvot.designsystem.components.list.PvotSwitchRow
import com.prauga.pvot.designsystem.components.slider.PvotSlider
import com.prauga.pvot.designsystem.effects.PvotGlassDefaults
import com.prauga.pvot.designsystem.effects.PvotGlassIntensity
import com.prauga.pvot.designsystem.motion.pvotReveal
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.BuildConfig
import org.prauga.documents.R
import org.prauga.documents.settings.data.AppSettings

@Composable
fun SettingsScreen(
    state: LazyListState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val settings = (uiState as? UiState.Success)?.data ?: return
    SettingsContent(settings, viewModel::onEvent, state, topPadding, modifier)
}

private const val APPEARANCE_HEADER_REVEAL_INDEX = 0
private const val APPEARANCE_GROUP_REVEAL_INDEX = 1
private const val GLASS_CARD_REVEAL_INDEX = 2
private const val OPEN_WITH_HEADER_REVEAL_INDEX = 3
private const val OPEN_WITH_GROUP_REVEAL_INDEX = 4
private const val ABOUT_HEADER_REVEAL_INDEX = 5
private const val ABOUT_GROUP_REVEAL_INDEX = 6

private const val FROSTED_INTENSITY_TOLERANCE = 0.02f
private const val LIGHT_GLASS_MAX_INTENSITY = 0.34f
private const val MEDIUM_GLASS_MAX_INTENSITY = 0.67f

@Composable
private fun SettingsContent(
    settings: AppSettings,
    onEvent: (SettingsEvent) -> Unit,
    state: LazyListState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    PvotScreen(
        modifier = modifier,
        state = state,
        contentPadding = PvotScreenDefaults.contentPadding(top = topPadding),
    ) {
        item {
            PvotSectionHeader(
                title = stringResource(R.string.settings_section_appearance),
                modifier = Modifier.fillMaxWidth().pvotReveal(APPEARANCE_HEADER_REVEAL_INDEX),
            )
        }
        item {
            AppearanceGroup(
                settings = settings,
                onEvent = onEvent,
                modifier = Modifier.fillMaxWidth().pvotReveal(APPEARANCE_GROUP_REVEAL_INDEX),
            )
        }
        item {
            GlassIntensityCard(
                intensity = settings.glassIntensity,
                onIntensityChange = { onEvent(SettingsEvent.GlassIntensity(it)) },
                modifier = Modifier.fillMaxWidth().pvotReveal(GLASS_CARD_REVEAL_INDEX),
            )
        }
        item {
            PvotSectionHeader(
                title = stringResource(R.string.settings_section_open_with),
                modifier = Modifier.fillMaxWidth().pvotReveal(OPEN_WITH_HEADER_REVEAL_INDEX),
            )
        }
        item {
            OpenWithGroup(
                settings = settings,
                onEvent = onEvent,
                modifier = Modifier.fillMaxWidth().pvotReveal(OPEN_WITH_GROUP_REVEAL_INDEX),
            )
        }
        item {
            PvotSectionHeader(
                title = stringResource(R.string.settings_section_about),
                modifier = Modifier.fillMaxWidth().pvotReveal(ABOUT_HEADER_REVEAL_INDEX),
            )
        }
        item {
            AboutGroup(modifier = Modifier.fillMaxWidth().pvotReveal(ABOUT_GROUP_REVEAL_INDEX))
        }
    }
}

@Composable
private fun AppearanceGroup(
    settings: AppSettings,
    onEvent: (SettingsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotListGroup(modifier = modifier) {
        item {
            PvotSwitchRow(
                title = stringResource(R.string.settings_grid_title),
                summary = stringResource(R.string.settings_grid_summary),
                checked = settings.gridView,
                onCheckedChange = { onEvent(SettingsEvent.GridView(it)) },
            )
        }
        item {
            PvotSwitchRow(
                title = stringResource(R.string.settings_dynamic_color_title),
                summary = stringResource(R.string.settings_dynamic_color_summary),
                checked = settings.dynamicColor,
                onCheckedChange = { onEvent(SettingsEvent.DynamicColor(it)) },
            )
        }
    }
}

@Composable
private fun OpenWithGroup(
    settings: AppSettings,
    onEvent: (SettingsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotListGroup(modifier = modifier) {
        item {
            PvotSwitchRow(
                title = stringResource(R.string.settings_autosave_title),
                summary = stringResource(R.string.settings_autosave_summary),
                // Unset still means asking, so the switch only reads on once copies are chosen.
                checked = settings.autosaveOpenedDocuments == true,
                onCheckedChange = { onEvent(SettingsEvent.AutosaveOpenedDocuments(it)) },
            )
        }
    }
}

@Composable
private fun AboutGroup(modifier: Modifier = Modifier) {
    PvotListGroup(modifier = modifier) {
        item {
            PvotPreferenceRow(
                title = stringResource(R.string.settings_version_title),
                value = BuildConfig.VERSION_NAME,
                showChevron = false,
                onClick = {},
            )
        }
    }
}

/** [PvotGlassDefaults.maxIntensity] is the device's own cap, 0 wherever it cannot blur. */
@Composable
private fun GlassIntensityCard(
    intensity: Float,
    onIntensityChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val max = PvotGlassDefaults.maxIntensity()
    PvotListGroup(
        modifier = modifier,
        title = stringResource(R.string.settings_glass_title),
    ) {
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(PvotSpacing.L)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(glassSubtitleRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(glassLabelRes(intensity.coerceAtMost(max))),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (max > 0f) {
                    PvotSlider(
                        value = intensity.coerceAtMost(max),
                        onValueChange = onIntensityChange,
                        valueRange = 0f..max,
                        modifier = Modifier.padding(top = PvotSpacing.S),
                    )
                }
                if (PvotGlassIntensity.isReduced()) {
                    Text(
                        text = stringResource(R.string.settings_glass_reduced),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = PvotSpacing.XS),
                    )
                }
            }
        }
    }
}

@Composable
private fun glassSubtitleRes(): Int =
    when {
        PvotGlassDefaults.isLensSupported -> R.string.settings_glass_subtitle
        PvotGlassDefaults.isBlurSupported -> R.string.settings_glass_subtitle_blur
        else -> R.string.settings_glass_subtitle_flat
    }

@StringRes
private fun glassLabelRes(intensity: Float): Int =
    when {
        intensity <= PvotGlassDefaults.SolidIntensity -> R.string.settings_glass_solid
        intensity <= PvotGlassDefaults.FrostedIntensity + FROSTED_INTENSITY_TOLERANCE ->
            R.string.settings_glass_frosted
        intensity <= LIGHT_GLASS_MAX_INTENSITY -> R.string.settings_glass_light
        intensity <= MEDIUM_GLASS_MAX_INTENSITY -> R.string.settings_glass_medium
        intensity < 1f -> R.string.settings_glass_rich
        else -> R.string.settings_glass_full
    }
