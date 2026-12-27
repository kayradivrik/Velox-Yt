package com.velox.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.data.AudioMoodPreset
import com.velox.studio.data.EqPresetId
import com.velox.studio.player.VeloxAudioEffects
import kotlin.math.roundToInt

/**
 * Native 5-Band Equalizer + Bass Boost bottom sheet backed by Android AudioEffect.
 */
@Composable
fun EqualizerSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val fxState by VeloxAudioEffects.state.collectAsState()
    val isEnglish = settings.language == "en"

    val minMb = fxState.minLevelMb.toFloat()
    val maxMb = fxState.maxLevelMb.toFloat()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.eqTitle,
                    color = pal.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (fxState.supported) "5-Band DSP" else strings.eqStartPlaybackHint,
                    color = pal.textMuted,
                    fontSize = 11.sp
                )
            }
            if (settings.eqEnabled) {
                Text(
                    text = if (isEnglish) "Reset" else "Sıfırla",
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(pal.bgSurfaceElevated)
                        .clickable {
                            VeloxHaptics.tick(view)
                            viewModel.selectEqPreset(EqPresetId.FLAT)
                            viewModel.updateBassBoost(0)
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                )
                Spacer(Modifier.width(10.dp))
            }
            Switch(
                checked = settings.eqEnabled,
                onCheckedChange = {
                    VeloxHaptics.tick(view)
                    viewModel.setEqEnabled(it)
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = pal.accentFg,
                    checkedTrackColor = pal.accentBg
                )
            )
        }

        // Preset Pills (clean borderless tonal chips)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(EqPresetId.entries) { preset ->
                val active = settings.eqPreset == preset && settings.eqEnabled
                Text(
                    text = preset.displayName,
                    color = if (active) pal.accentFg else pal.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                        .clickable {
                            VeloxHaptics.tick(view)
                            viewModel.selectEqPreset(preset)
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        // 5-Band Frequency Sliders (soft borderless surface)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(pal.bgSurfaceElevated)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (i in 0 until 5) {
                val levelMb = settings.eqBandLevelsMb.getOrElse(i) { 0 }
                val label = fxState.bandLabels.getOrElse(i) { "B${i + 1}" }
                val dbText = "%+.1f dB".format(levelMb / 100f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        color = pal.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.width(50.dp)
                    )
                    Slider(
                        value = levelMb.toFloat().coerceIn(minMb, maxMb),
                        onValueChange = { viewModel.updateEqBand(i, it.roundToInt()) },
                        valueRange = minMb..maxMb,
                        enabled = settings.eqEnabled,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = pal.accentBg,
                            activeTrackColor = pal.accentBg,
                            inactiveTrackColor = pal.border
                        )
                    )
                    Text(
                        text = dbText,
                        color = pal.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.width(54.dp)
                    )
                }
            }
        }

        // Bass Boost Slider (soft borderless surface)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(pal.bgSurfaceElevated)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.bassBoostLabel,
                    color = pal.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Text(
                    text = "${(settings.bassBoostStrength / 10)}%",
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Slider(
                value = settings.bassBoostStrength.toFloat().coerceIn(0f, 1000f),
                onValueChange = { viewModel.updateBassBoost(it.roundToInt()) },
                valueRange = 0f..1000f,
                enabled = settings.eqEnabled,
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = pal.accentBg,
                    activeTrackColor = pal.accentBg,
                    inactiveTrackColor = pal.border
                )
            )
        }

        // Loudness Normalization + Night / Slowed Pitch-Speed Moods
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(pal.bgSurfaceElevated)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEnglish) "Normalize Volume" else "Ses Dengele",
                        color = pal.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (isEnglish) "Smooth loudness leveling across tracks" else "Şarkılar arası ses seviyesi farkını dengeler",
                        color = pal.textMuted,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = settings.loudnessNormalizationEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setLoudnessNormalization(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isEnglish) "Atmosphere · Pitch & Tempo" else "Atmosfer · Ton & Hız",
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AudioMoodPreset.entries) { mood ->
                        val active = playback.audioMoodPreset == mood
                        Text(
                            text = if (isEnglish) mood.labelEn else mood.labelTr,
                            color = if (active) pal.accentFg else pal.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) pal.accentBg else pal.bgSurface)
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    viewModel.setAudioMoodPreset(mood)
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}
