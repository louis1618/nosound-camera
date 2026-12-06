package io.github.louis1618.nosoundcamera.editor

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.ui.GlassToastHost
import io.github.louis1618.nosoundcamera.ui.GlassToasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Photos' Edit: opened from the viewer for a photo or a video (or by an `EDIT` intent from
 * this app). Saves a new item next to the original and returns its uri.
 */
class EditorActivity : ComponentActivity() {
    private var photo by mutableStateOf<Bitmap?>(null)
    private var video by mutableStateOf<VideoSource?>(null)
    private var saving by mutableStateOf(false)
    private var savedPhoto: Uri? = null
    private var demoPhoto by mutableStateOf<PhotoEdit?>(null)
    private var demoMode = false
    private var exportProgress by mutableStateOf<Int?>(null)
    private var exportJob: Job? = null

    private data class Info(val name: String, val relativePath: String?, val dateTaken: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        val mime = intent.type ?: contentResolver.getType(uri) ?: ""
        val isVideo = mime.startsWith("video")
        // Test hooks: `tool` opens a tab; `demo` applies a sample edit and saves it.
        val tool = intent.getStringExtra(EXTRA_TOOL)
        val demo = intent.getBooleanExtra(EXTRA_DEMO, false)
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { info(uri) }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (isVideo) {
                        video = VideoSource.load(this@EditorActivity, uri, info.dateTaken)
                    } else {
                        // A preview-sized copy keeps every slider live; export re-reads the full image.
                        photo = PhotoRenderer.decode(this@EditorActivity, uri, 2_400_000L)
                    }
                }.onFailure { Log.w(TAG, "load failed", it) }.isSuccess
            }
            if (!ok) {
                GlassToasts.show(getString(R.string.edit_load_failed))
                finish()
            } else if (demo) {
                val text = TextLayer(id = 1L, text = "Silent Camera", y = 0.82f, style = TextStyle.BACKGROUND)
                val v = video
                if (v != null) {
                    val half = v.durationMs / 2
                    saveVideo(
                        v,
                        VideoEdit(
                            clips = listOf(Clip(1L, 0L, half), Clip(2L, half, v.durationMs, speed = 2f)),
                            filter = PhotoFilter.VIVID_WARM,
                            aspect = 1f,
                            texts = listOf(text),
                        ),
                    )
                } else {
                    // Pressed through the Save button, so its pending and success show.
                    demoMode = true
                    demoPhoto = PhotoEdit(adjust = Adjustments(exposure = 0.2f), filter = PhotoFilter.DRAMATIC, texts = listOf(text))
                }
            }
        }
        setContent {
          Box(Modifier.fillMaxSize()) {
            val p = photo
            val v = video
            when {
                p != null -> PhotoEditorScreen(
                    source = p,
                    saving = saving,
                    onCancel = ::close,
                    onSave = { edit -> savePhoto(uri, edit) },
                    onSaved = {
                        lifecycleScope.launch {
                            // (The test hook keeps the success on screen for its screenshot.)
                            if (demoMode) delay(3000)
                            savedPhoto?.let { finishWith(it) }
                        }
                    },
                    initialTool = PhotoTool.entries.firstOrNull { it.name == tool } ?: PhotoTool.ADJUST,
                    demo = demoPhoto,
                )
                v != null -> VideoEditorScreen(
                    source = v,
                    exportProgress = exportProgress,
                    onCancel = ::close,
                    onSave = { edit -> saveVideo(v, edit) },
                    onCancelExport = { exportJob?.cancel() },
                    initialTool = VideoTool.entries.firstOrNull { it.name == tool } ?: VideoTool.TRIM,
                )
                else -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }
            GlassToastHost()
          }
        }
    }

    private fun info(uri: Uri): Info {
        var name = uri.lastPathSegment ?: "IMG"
        var path: String? = null
        var date = System.currentTimeMillis()
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    path = c.getString(1)
                    date = when {
                        !c.isNull(2) && c.getLong(2) > 0 -> c.getLong(2)
                        !c.isNull(3) -> c.getLong(3) * 1000
                        else -> date
                    }
                }
            }
        }
        return Info(name, path, date)
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun finishWith(result: Uri) {
        GlassToasts.show(getString(R.string.saved))
        setResult(RESULT_OK, Intent().setData(result))
        close()
    }

    /**
     * Exports the edited photo next to the original (the Save button's action: it shows Saving,
     * then Saved, and [finishWith] runs once that has shown). Throws when the export fails.
     */
    private suspend fun savePhoto(uri: Uri, edit: PhotoEdit) {
        saving = true
        try {
            val info = withContext(Dispatchers.IO) { info(uri) }
            savedPhoto = PhotoRenderer.export(this@EditorActivity, uri, info.name, info.relativePath ?: DEFAULT_PATH, info.dateTaken, edit)
        } catch (e: CancellationException) {
            saving = false
            throw e
        } catch (e: Exception) {
            saving = false
            Log.w(TAG, "photo export failed", e)
            GlassToasts.show(getString(R.string.action_failed))
            throw e
        }
    }

    private fun saveVideo(source: VideoSource, edit: VideoEdit) {
        if (exportJob?.isActive == true) return
        exportProgress = 0
        exportJob = lifecycleScope.launch {
            try {
                val out = VideoPipeline.export(this@EditorActivity, source, edit) { exportProgress = it }
                exportProgress = null
                finishWith(out)
            } catch (e: CancellationException) {
                exportProgress = null
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "video export failed", e)
                exportProgress = null
                GlassToasts.show(getString(R.string.export_failed))
            }
        }
    }

    companion object {
        private const val TAG = "Editor"
        const val EXTRA_TOOL = "tool"
        const val EXTRA_DEMO = "demo"
        private const val DEFAULT_PATH = "DCIM/Camera"
    }
}
