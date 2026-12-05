package io.github.louis1618.nosoundcamera.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Runtime permissions the app asks for.
 *
 * Saving photos and videos needs no permission on Android 10+ (MediaStore accepts new items
 * from any app). Reading the library (the in-app Photos browser, the thumbnail of the newest
 * item, editing and deleting other apps' items) needs the media permissions below; without
 * them the app only sees what it captured itself.
 */
object AppPermissions {
    val camera: Array<String> = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    val media: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** Location of photos in the library (EXIF GPS of other apps' photos). */
    val mediaLocation: Array<String> = arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION)

    val location: Array<String> = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Everything asked on first launch, in one system prompt sequence. */
    val launch: Array<String> = camera + media + mediaLocation

    fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasCamera(context: Context) = granted(context, Manifest.permission.CAMERA)

    fun hasFullMediaAccess(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 33 -> granted(context, Manifest.permission.READ_MEDIA_IMAGES) && granted(context, Manifest.permission.READ_MEDIA_VIDEO)
        else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** Android 14+: the user picked "Select photos and videos" only. */
    fun hasPartialMediaAccess(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 34 && !hasFullMediaAccess(context) &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
}
