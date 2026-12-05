package io.github.louis1618.nosoundcamera.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.BuildConfig
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.StillEnginePreference
import io.github.louis1618.nosoundcamera.camera.VideoQuality

/** Equivalent of Settings › Camera, plus the silent-capture engine status. */
@Composable
fun SettingsScreen(vm: CameraViewModel, onClose: () -> Unit) {
    val s = vm.settings
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        s.locationTags = result.values.any { it }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = CameraYellow, onPrimary = Color.Black, background = Color.Black, surface = Color(0xFF1C1C1E))) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(enabled = false) {}
                .windowInsetsPadding(WindowInsets.systemBars),
        ) {
            Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp)) {
                Text(
                    stringResource(R.string.camera_settings),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    stringResource(R.string.done),
                    color = CameraYellow,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clickable { onClose() }.padding(8.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                item {
                    Section(stringResource(R.string.silent_capture), footer = stringResource(
                        if (vm.systemEngineAllowed) R.string.silent_footer_system else R.string.silent_footer_frame
                    )) {
                        ValueRow(stringResource(R.string.shutter_sound), stringResource(R.string.off_always))
                        ValueRow(stringResource(R.string.still_engine), stringResource(vm.engine.title))
                        ChoiceRow(
                            stringResource(R.string.engine),
                            StillEnginePreference.entries.map { stringResource(it.title) },
                            s.enginePreference.ordinal,
                        ) { s.enginePreference = StillEnginePreference.entries[it] }
                    }
                }
                item {
                    Section(stringResource(R.string.record_video)) {
                        val qualities = vm.facts.videoQualities.ifEmpty { VideoQuality.entries }
                        ChoiceRow(stringResource(R.string.resolution), qualities.map { it.label }, qualities.indexOf(vm.effectiveVideoQuality).coerceAtLeast(0)) {
                            s.videoQuality = qualities[it]
                        }
                        val rates = vm.facts.frameRates.ifEmpty { listOf(30) }
                        ChoiceRow(stringResource(R.string.frame_rate), rates.map { "$it fps" }, rates.indexOf(vm.effectiveVideoFps).coerceAtLeast(0)) {
                            s.videoFps = rates[it]
                        }
                        SwitchRow(stringResource(R.string.hdr_video), s.hdrVideo) { s.hdrVideo = it }
                        SwitchRow(stringResource(R.string.enhanced_stabilization), s.enhancedStabilization) { s.enhancedStabilization = it }
                    }
                }
                item {
                    Section(stringResource(R.string.record_slomo)) {
                        ChoiceRow(stringResource(R.string.mode_slomo), listOf("120 fps", "240 fps"), if (s.slomoFps == 120) 0 else 1) {
                            s.slomoFps = if (it == 0) 120 else 240
                        }
                    }
                }
                item {
                    Section(stringResource(R.string.composition)) {
                        SwitchRow(stringResource(R.string.control_grid), s.showGrid) { s.showGrid = it }
                        SwitchRow(stringResource(R.string.control_level), s.showLevel) { s.showLevel = it }
                        SwitchRow(stringResource(R.string.mirror_front), s.mirrorFrontCamera) { s.mirrorFrontCamera = it }
                    }
                }
                item {
                    Section(stringResource(R.string.photo_capture)) {
                        SwitchRow(stringResource(R.string.faster_shooting), s.prioritizeFasterShooting) { s.prioritizeFasterShooting = it }
                        SwitchRow(stringResource(R.string.volume_burst), s.volumeForBurst) { s.volumeForBurst = it }
                        SwitchRow(stringResource(R.string.location), s.locationTags) {
                            if (it) {
                                locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            } else {
                                s.locationTags = false
                            }
                        }
                        SwitchRow(stringResource(R.string.haptics), s.haptics) { s.haptics = it }
                    }
                }
                item {
                    Section(stringResource(R.string.preserve_settings)) {
                        SwitchRow(stringResource(R.string.preserve_mode), s.preserveMode) { s.preserveMode = it }
                        SwitchRow(stringResource(R.string.preserve_creative), s.preserveCreativeControls) { s.preserveCreativeControls = it }
                        SwitchRow(stringResource(R.string.preserve_exposure), s.preserveExposure) { s.preserveExposure = it }
                        SwitchRow(stringResource(R.string.control_live), s.preserveLivePhoto) { s.preserveLivePhoto = it }
                    }
                }
                item {
                    Section(stringResource(R.string.about)) {
                        ValueRow(stringResource(R.string.device), "${Build.MANUFACTURER} ${Build.MODEL}")
                        ValueRow(stringResource(R.string.version), BuildConfig.VERSION_NAME)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, footer: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 22.dp)) {
        Text(title.uppercase(), color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1C1C1E)),
        ) { content() }
        if (footer != null) {
            Text(footer, color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp))
        }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White),
        )
    }
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), modifier = Modifier.padding(start = 14.dp))
}

@Composable
private fun ValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text(value, color = Color.White.copy(alpha = 0.55f), fontSize = 16.sp)
    }
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), modifier = Modifier.padding(start = 14.dp))
}

/** Tapping cycles through the options (compact stand-in for an iOS menu picker). */
@Composable
private fun ChoiceRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { if (options.isNotEmpty()) onSelect((selected + 1) % options.size) }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text((options.getOrNull(selected) ?: "") + "  ›", color = CameraYellow, fontSize = 16.sp)
    }
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), modifier = Modifier.padding(start = 14.dp))
}
