package io.github.louis1618.nosoundcamera.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.louis1618.nosoundcamera.BuildConfig
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.StillEnginePreference
import io.github.louis1618.nosoundcamera.camera.VideoQuality
import io.github.louis1618.nosoundcamera.util.AppPermissions

/**
 * Camera settings (iOS Settings › Camera) as a thick Liquid Glass sheet over the viewfinder,
 * built from the shared glass list components.
 */
@Composable
fun SettingsSheet(vm: CameraViewModel, visible: Boolean, onClose: () -> Unit) {
    val s = vm.settings
    val context = LocalContext.current
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        s.locationTags = result.values.any { it }
    }
    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val on = stringResource(R.string.on)
    val off = stringResource(R.string.off)

    GlassSheet(
        visible = visible,
        onDismiss = onClose,
        title = stringResource(R.string.camera_settings),
        fullHeight = true,
        trailing = { GlassButton(stringResource(R.string.done), onClick = onClose, prominent = true, accent = CameraYellow) },
    ) {
        GlassSection(
            title = stringResource(R.string.silent_capture),
            footer = stringResource(if (vm.systemEngineAllowed) R.string.silent_footer_system else R.string.silent_footer_frame),
        ) {
            row { GlassValueRow(stringResource(R.string.shutter_sound), stringResource(R.string.off_always), icon = Icons.Rounded.VolumeOff, iconColor = IosRed) }
            row { GlassValueRow(stringResource(R.string.still_engine), stringResource(vm.engine.title), icon = Icons.Rounded.CameraAlt, iconColor = IosOrange) }
            row {
                    GlassChoiceRow(
                        stringResource(R.string.engine),
                        StillEnginePreference.entries.map { stringResource(it.title) },
                        s.enginePreference.ordinal,
                        onSelect = { s.enginePreference = StillEnginePreference.entries[it] },
                        icon = Icons.Rounded.Apps,
                        iconColor = IosGreen,
                    )
                }
        }
        GlassSection(
            title = stringResource(R.string.photo_capture),
        ) {
            row {
                    GlassChoiceRow(
                        stringResource(R.string.photo_resolution),
                        listOf(stringResource(R.string.resolution_standard), stringResource(R.string.resolution_max)),
                        if (s.maxResolution) 1 else 0,
                        onSelect = { s.maxResolution = it == 1 },
                        icon = Icons.Rounded.HighQuality,
                        iconColor = IosBlue,
                        subtitle = vm.facts.stillSize?.let { "${it.width}×${it.height}" },
                    )
                }
            row { GlassSwitchRow(stringResource(R.string.faster_shooting), s.prioritizeFasterShooting, { s.prioritizeFasterShooting = it }, icon = Icons.Rounded.Speed, iconColor = IosOrange) }
            row { GlassSwitchRow(stringResource(R.string.volume_burst), s.volumeForBurst, { s.volumeForBurst = it }, icon = Icons.Rounded.VolumeUp, iconColor = IosBlue) }
            row { GlassSwitchRow(stringResource(R.string.scan_codes), s.scanCodes, { s.scanCodes = it }, icon = Icons.Rounded.QrCodeScanner, iconColor = IosGreen) }
            row { GlassSwitchRow(stringResource(R.string.show_detected_text), s.showDetectedText, { s.showDetectedText = it }, icon = Icons.Rounded.TextFields, iconColor = IosBlue) }
            row {
                    GlassSwitchRow(stringResource(R.string.location), s.locationTags, { enable ->
                        if (enable) locationPermission.launch(AppPermissions.location) else s.locationTags = false
                    }, icon = Icons.Rounded.LocationOn, iconColor = IosBlue)
                }
            row { GlassSwitchRow(stringResource(R.string.haptics), s.haptics, { s.haptics = it }, icon = Icons.Rounded.Vibration, iconColor = IosRed) }
        }
        val qualities = vm.facts.videoQualities.ifEmpty { VideoQuality.entries }
        val rates = vm.facts.frameRates.ifEmpty { listOf(30) }
        GlassSection(
            title = stringResource(R.string.record_video),
        ) {
            row {
                    GlassChoiceRow(stringResource(R.string.resolution), qualities.map { it.label }, qualities.indexOf(vm.effectiveVideoQuality).coerceAtLeast(0),
                        onSelect = { s.videoQuality = qualities[it] }, icon = Icons.Rounded.Videocam, iconColor = IosOrange)
                }
            row {
                    GlassChoiceRow(stringResource(R.string.frame_rate), rates.map { "$it fps" }, rates.indexOf(vm.effectiveVideoFps).coerceAtLeast(0),
                        onSelect = { s.videoFps = rates[it] })
                }
            row { GlassSwitchRow(stringResource(R.string.hdr_video), s.hdrVideo, { s.hdrVideo = it }, enabled = vm.facts.hdrVideo || vm.facts.videoQualities.isEmpty()) }
            row { GlassSwitchRow(stringResource(R.string.enhanced_stabilization), s.enhancedStabilization, { s.enhancedStabilization = it }) }
            row {
                    GlassChoiceRow(stringResource(R.string.record_slomo), listOf("120 fps", "240 fps"), if (s.slomoFps == 120) 0 else 1,
                        onSelect = { s.slomoFps = if (it == 0) 120 else 240 }, icon = Icons.Rounded.SlowMotionVideo, iconColor = IosBlue)
                }
        }
        GlassSection(
            title = stringResource(R.string.composition),
        ) {
            row { GlassSwitchRow(stringResource(R.string.control_grid), s.showGrid, { s.showGrid = it }, icon = Icons.Rounded.GridOn, iconColor = Color8) }
            row { GlassSwitchRow(stringResource(R.string.control_level), s.showLevel, { s.showLevel = it }, icon = Icons.Rounded.Straighten, iconColor = Color8) }
            row { GlassSwitchRow(stringResource(R.string.mirror_front), s.mirrorFrontCamera, { s.mirrorFrontCamera = it }, icon = Icons.Rounded.Flip, iconColor = Color8) }
        }
        GlassSection(
            title = stringResource(R.string.preserve_settings),
            footer = stringResource(R.string.preserve_footer),
        ) {
            row { GlassSwitchRow(stringResource(R.string.preserve_mode), s.preserveMode, { s.preserveMode = it }) }
            row { GlassSwitchRow(stringResource(R.string.preserve_creative), s.preserveCreativeControls, { s.preserveCreativeControls = it }) }
            row { GlassSwitchRow(stringResource(R.string.preserve_exposure), s.preserveExposure, { s.preserveExposure = it }) }
            row { GlassSwitchRow(stringResource(R.string.control_live), s.preserveLivePhoto, { s.preserveLivePhoto = it }, icon = Icons.Rounded.MotionPhotosOn, iconColor = IosOrange) }
        }
        GlassSection(
            title = stringResource(R.string.permissions),
            footer = stringResource(R.string.permissions_footer),
        ) {
            row {
                    val full = AppPermissions.hasFullMediaAccess(context)
                    GlassValueRow(
                        stringResource(R.string.photo_access),
                        stringResource(if (full) R.string.access_full else if (AppPermissions.hasPartialMediaAccess(context)) R.string.access_limited else R.string.access_none),
                        onClick = {
                            if (full) {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                            } else {
                                mediaPermission.launch(AppPermissions.media)
                            }
                        },
                        icon = Icons.Rounded.PhotoLibrary,
                        iconColor = IosOrange,
                    )
                }
            row {
                    GlassValueRow(
                        stringResource(R.string.system_settings),
                        onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))) },
                    )
                }
        }
        GlassSection(
            title = stringResource(R.string.about),
        ) {
            row { GlassValueRow(stringResource(R.string.device), "${Build.MANUFACTURER} ${Build.MODEL}", icon = Icons.Rounded.Info, iconColor = Color8) }
            row { GlassValueRow(stringResource(R.string.version), BuildConfig.VERSION_NAME) }
            row { GlassValueRow(stringResource(R.string.lenses), vm.lenses.joinToString(" · ") { zoomLabel(it.ratio, active = true) }.ifEmpty { "1×" }) }
            row { GlassValueRow(stringResource(R.string.live_photo_state), if (vm.liveSupported) on else off) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private val Color8 = androidx.compose.ui.graphics.Color(0xFF8E8E93)
