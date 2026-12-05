package io.github.louis1618.nosoundcamera.gallery

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.MediaSaver
import io.github.louis1618.nosoundcamera.util.AppPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The in-app Photos. Opened from the camera's thumbnail (showing that item), from the
 * launcher's share/view intents, or — as [SecureGalleryActivity] — over the lock screen, where
 * only this camera session's captures are shown.
 */
open class GalleryActivity : ComponentActivity(), GalleryHost {
    private val vm: GalleryViewModel by viewModels()
    protected open val secureMode: Boolean = false

    private var afterSender: (() -> Unit)? = null
    private val senderLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == RESULT_OK) afterSender?.invoke()
        afterSender = null
        vm.reload()
    }
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        accessState = currentAccess()
        vm.reload()
    }
    private var accessState by mutableStateOf(MediaAccess.NONE)

    override fun onCreate(savedInstanceState: Bundle?) {
        if (secureMode) {
            setShowWhenLocked(true)
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        accessState = currentAccess()
        if (secureMode) {
            val session = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_SESSION, Uri::class.java) ?: arrayListOf()
            vm.configure(session)
        }
        val data = intent.data
        val fromCamera = intent.getBooleanExtra(EXTRA_FROM_CAMERA, false)
        val start: ViewerRequest? = when {
            data == null -> null
            data.mediaId() != null -> ViewerRequest(null, data.mediaId()!!, fromCamera = fromCamera, info = intent.getStringExtra("ui") == "info")
            else -> ViewerRequest(null, -1L, fromCamera = fromCamera, external = externalItem(data, intent.type))
        }
        setContent {
            // Test hook: `--ei tab 1` opens Collections.
            GalleryRoot(vm, this, start, initialTab = intent.getIntExtra("tab", 0))
        }
        // Test hook: `--es ui edit` opens the editor on the item (extras such as `tool` pass through).
        if (data != null && savedInstanceState == null && intent.getStringExtra("ui") == "edit") {
            startActivity(
                Intent(ACTION_EDIT).setPackage(packageName)
                    .setDataAndType(data, intent.type ?: contentResolver.getType(data))
                    .putExtras(intent)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        accessState = currentAccess()
        vm.start()
    }

    private fun currentAccess(): MediaAccess = when {
        AppPermissions.hasFullMediaAccess(this) -> MediaAccess.FULL
        AppPermissions.hasPartialMediaAccess(this) -> MediaAccess.PARTIAL
        else -> MediaAccess.NONE
    }

    /** An item another app asked us to show (not in MediaStore, or not visible to us). */
    private fun externalItem(uri: Uri, type: String?): MediaItem {
        val mime = type ?: contentResolver.getType(uri) ?: "image/*"
        return MediaItem(
            id = -1L, uri = uri, isVideo = mime.startsWith("video"), mime = mime, date = System.currentTimeMillis(),
            modified = 0, width = 0, height = 0, orientation = 0, durationMs = 0, size = 0,
            name = uri.lastPathSegment ?: "", bucketId = 0, bucket = "", relativePath = "", favorite = false,
        )
    }

    // MARK: GalleryHost

    override val access: MediaAccess get() = accessState

    override fun launch(sender: IntentSender, after: (() -> Unit)?) {
        afterSender = after
        senderLauncher.launch(IntentSenderRequest.Builder(sender).build())
    }

    override fun share(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val intent = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = items[0].mime
                putExtra(Intent.EXTRA_STREAM, items[0].uri)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (items.all { it.isVideo }) "video/*" else if (items.none { it.isVideo }) "image/*" else "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }

    override fun edit(item: MediaItem) {
        val intent = Intent(ACTION_EDIT)
            .setPackage(packageName)
            .setDataAndType(item.uri, item.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            vm.toast = getString(R.string.edit_unavailable)
        }
    }

    override fun requestAccess() {
        val prefs = getSharedPreferences("permissions", MODE_PRIVATE)
        val asked = prefs.getBoolean("askedMedia", false)
        if (asked && accessState == MediaAccess.NONE && AppPermissions.media.none { shouldShowRequestPermissionRationale(it) }) {
            // Denied for good: the system no longer shows the dialog, so open the app's settings.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            // On Android 14 with "Select photos", asking again shows the picker of allowed items.
            prefs.edit().putBoolean("askedMedia", true).apply()
            permissionLauncher.launch(AppPermissions.media)
        }
    }

    override fun unlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    startActivity(Intent(this@GalleryActivity, GalleryActivity::class.java))
                    finish()
                }
            })
        } else {
            startActivity(Intent(this, GalleryActivity::class.java))
            finish()
        }
    }

    override fun finishGallery() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun openWith(item: MediaItem) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.open_in)))
        } catch (_: ActivityNotFoundException) {
            vm.toast = getString(R.string.no_viewer)
        }
    }

    override fun useAs(item: MediaItem) {
        val intent = Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(item.uri, item.mime)
            .putExtra("mimeType", item.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.use_as)))
        } catch (_: ActivityNotFoundException) {
            vm.toast = getString(R.string.action_failed)
        }
    }

    override fun copy(item: MediaItem) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newUri(contentResolver, item.name, item.uri))
        // Android 13+ shows its own clipboard confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) vm.toast = getString(R.string.copied)
    }

    override fun openMap(lat: Double, lon: Double) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_viewer, Toast.LENGTH_SHORT).show()
        }
    }

    override fun saveLiveAsVideo(item: MediaItem) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val file = MotionPhotoReader.extract(this@GalleryActivity, item.uri, item.id) ?: error("no motion")
                    val copy = java.io.File(cacheDir, "live_${item.id}_${System.currentTimeMillis()}.mp4")
                    file.copyTo(copy, overwrite = true)
                    MediaSaver(this@GalleryActivity).saveVideoFile(copy, item.date)
                }.isSuccess
            }
            vm.toast = getString(if (ok) R.string.saved_video else R.string.action_failed)
        }
    }

    companion object {
        const val ACTION_EDIT = "io.github.louis1618.nosoundcamera.action.EDIT"
        const val EXTRA_FROM_CAMERA = "fromCamera"
        const val EXTRA_SESSION = "session"

        /** Opens the viewer at [uri] (the camera thumbnail). */
        fun intent(context: android.content.Context, uri: Uri?, secure: Boolean, session: List<Uri>): Intent {
            val cls = if (secure) SecureGalleryActivity::class.java else GalleryActivity::class.java
            return Intent(context, cls).apply {
                data = uri
                putExtra(EXTRA_FROM_CAMERA, true)
                if (secure) putParcelableArrayListExtra(EXTRA_SESSION, ArrayList(session))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}

/** Shown over the lock screen from the secure camera: only this session's captures. */
class SecureGalleryActivity : GalleryActivity() {
    override val secureMode: Boolean = true
}
