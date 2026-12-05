package io.github.louis1618.nosoundcamera

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.louis1618.nosoundcamera.camera.SavedMedia
import io.github.louis1618.nosoundcamera.camera.StillEnginePreference
import io.github.louis1618.nosoundcamera.ui.CameraScreen
import io.github.louis1618.nosoundcamera.ui.CameraYellow

/**
 * The camera. Launch extras (for tests and screenshots): `mode` (photo, video, portrait, pano,
 * slomo, timelapse) and `ui` (controls, styles, pro, exposure, settings).
 */
open class MainActivity : ComponentActivity() {
    private val vm: CameraViewModel by viewModels()
    protected open val secure: Boolean = false
    private var cameraStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        vm.isSecure = secure
        if (savedInstanceState == null) {
            val mode = intent.getStringExtra("mode") ?: when (intent.action) {
                MediaStore.INTENT_ACTION_VIDEO_CAMERA -> "video"
                else -> null
            }
            vm.applyLaunchMode(mode)
            // Test hook: force a still engine (e.g. `--es engine frame` to exercise the
            // silent frame engine on a device whose region allows system capture).
            intent.getStringExtra("engine")?.let { name ->
                StillEnginePreference.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                    ?.let { vm.settings.enginePreference = it }
            }
        }
        val uiArg = intent.getStringExtra("ui")

        setContent {
            var granted by remember { mutableStateOf(hasCameraPermission()) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
                granted = result[Manifest.permission.CAMERA] == true || hasCameraPermission()
            }
            LaunchedEffect(Unit) {
                if (!granted) launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            }
            if (granted) {
                LaunchedEffect(Unit) { startCamera() }
                CameraScreen(vm, uiArg, onOpenMedia = ::openMedia)
            } else {
                PermissionScreen { launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
            }
        }
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        if (cameraStarted) return
        cameraStarted = true
        vm.start(this)
    }

    override fun onStart() {
        super.onStart()
        if (cameraStarted) vm.motion.start()
    }

    override fun onStop() {
        super.onStop()
        vm.stop()
    }

    private fun openMedia(media: SavedMedia?) {
        val m = media ?: return
        val open = {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(m.uri, if (m.isVideo) "video/*" else "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                vm.showToast(getString(R.string.no_viewer))
            }
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (secure && keyguard?.isKeyguardLocked == true) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = open()
            })
        } else {
            open()
        }
    }

    // Volume buttons (and a hardware camera key) work as the shutter, like on iPhone.
    private fun isShutterKey(keyCode: Int) = keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_CAMERA

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isShutterKey(keyCode) || !cameraStarted) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) vm.hardwareShutter(down = true, volumeUp = keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isShutterKey(keyCode) || !cameraStarted) return super.onKeyUp(keyCode, event)
        vm.hardwareShutter(down = false, volumeUp = keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        return true
    }
}

/** Launched from the lock screen (double-press power, Quick Settings while locked). */
class SecureCameraActivity : MainActivity() {
    override val secure: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        super.onCreate(savedInstanceState)
    }
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(96.dp).background(Color.White.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(44.dp))
            }
            Text(stringResource(R.string.camera_access_needed), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.camera_access_body),
                color = Color.White.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            Text(
                stringResource(R.string.allow_access),
                color = Color.Black,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .background(CameraYellow, CircleShape)
                    .clickable { onRequest() }
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}
