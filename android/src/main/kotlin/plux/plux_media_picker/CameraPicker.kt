package plux.plux_media_picker

import CameraMediaType
import PluxFile
import PluxMediaPickerResult
import PluxMediaPickerResultCode
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import java.io.File
import java.util.UUID

/**
 * Captures a photo or a video straight into the plugin's cache directory.
 *
 * The camera app writes to that file itself, so there is nothing to copy afterwards. When
 * compression is requested the file is re-encoded in place, which keeps the uri handed to the
 * camera valid and leaves a single file behind instead of two. Videos are never re-encoded.
 */
class CameraPicker(val context: Context, val cache: ImageMediaCache) {
  private companion object {
    const val TAG = "PluxCameraPicker"
  }

  private var activity: ComponentActivity? = null
  private var pickCameraPhotoLauncher: ActivityResultLauncher<Uri>? = null
  private var pickCameraVideoLauncher: ActivityResultLauncher<Uri>? = null
  private var permissionLauncher: ActivityResultLauncher<String>? = null

  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null

  private var currentQuality: Double = 0.8
  private var cameraMediaType: CameraMediaType? = null

  fun onAttachedToActivity(binding: ActivityPluginBinding) {
    activity = binding.activity as? ComponentActivity
      ?: throw IllegalStateException("Activity must extend ComponentActivity to use registerForActivityResult")

    pickCameraPhotoLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        handleCameraResult(success)
      }

    pickCameraVideoLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.CaptureVideo()) { success ->
        handleCameraResult(success)
      }

    permissionLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
          openCamera()
        } else {
          complete(PluxMediaPickerResultCode.PERMISSION_ACCESS_DENIED, "Camera permission required")
        }
      }
  }

  fun onDetachedFromActivity() {
    pickCameraPhotoLauncher?.unregister()
    pickCameraPhotoLauncher = null

    pickCameraVideoLauncher?.unregister()
    pickCameraVideoLauncher = null

    permissionLauncher?.unregister()
    permissionLauncher = null
    activity = null

    complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "The camera was detached from the activity")
  }

  fun pickCamera(
    mediaType: CameraMediaType,
    quality: Double,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    if (pendingResult != null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Another pickCamera call is already in progress"
          )
        )
      )
      return
    }

    pendingResult = callback
    currentQuality = quality.coerceIn(0.0, 1.0)
    cameraMediaType = mediaType
    checkCameraPermissionAndPick()
  }

  private fun checkCameraPermissionAndPick() {
    val permission = Manifest.permission.CAMERA
    if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
      openCamera()
      return
    }

    permissionLauncher?.launch(permission)
      ?: complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "Permission launcher not ready")
  }

  private fun openCamera() {
    val type = cameraMediaType
    val launcher = when (type) {
      CameraMediaType.IMAGE -> pickCameraPhotoLauncher
      CameraMediaType.VIDEO -> pickCameraVideoLauncher
      else -> {
        complete(PluxMediaPickerResultCode.MEDIA_TYPE_GET_FAILED, "You must specify cameraMediaType")
        return
      }
    }

    if (launcher == null) {
      complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "Camera launcher not ready")
      return
    }

    val isImage = type == CameraMediaType.IMAGE
    val extension = if (isImage) "jpg" else "mp4"
    val file = File(PluxMediaPickerUtils.cacheDir(context), "camera_${UUID.randomUUID()}.$extension")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.flutter.image_provider", file)

    cache.savePendingCameraCapture(
      uri = uri,
      path = file.absolutePath,
      type = if (isImage) ImageMediaCache.CacheType.IMAGE else ImageMediaCache.CacheType.VIDEO,
      quality = currentQuality
    )

    launcher.launch(uri)
  }

  private fun handleCameraResult(success: Boolean) {
    val path = cache.pendingCameraPath()
    val uri = cache.pendingCameraUri()
    val type = cache.pendingCameraType()
    // Read from disk, not from the field: the activity may have been recreated since the
    // request, which resets everything held in memory.
    val quality = cache.pendingCameraQuality()
    cache.clearPendingCameraCapture()

    // The contract reports the same failure for a user who backed out and for a capture that
    // could not be saved, so it is treated as a cancellation - the common case by far.
    if (!success) {
      path?.let { File(it).delete() }
      complete(PluxMediaPickerResultCode.SUCCESS, null)
      return
    }

    if (path == null || uri == null) {
      complete(PluxMediaPickerResultCode.SAVE_FAILED, "No camera URI")
      return
    }

    val file = File(path)
    if (!file.exists()) {
      complete(PluxMediaPickerResultCode.SAVE_FAILED, "The camera did not write ${file.name}")
      return
    }

    // Videos are handed over untouched; only stills are re-encoded, and only when asked.
    if (type == ImageMediaCache.CacheType.IMAGE && quality < 1.0) {
      if (!PluxMediaPickerUtils.compressImageFileInPlace(file, quality)) {
        Log.w(TAG, "Keeping the original capture, compression failed")
      }
    }

    val parsedUri = uri.toUri()
    val info = PluxMediaPickerUtils.getFileInfo(context, parsedUri)
    val pluxFile = PluxFile(uri, path, info?.name ?: file.name, info?.size ?: file.length())

    // The activity was recreated while the camera was open, so keep the result for getLostFiles.
    if (pendingResult == null) {
      cache.saveLostFiles(listOf(pluxFile))
      return
    }

    pendingResult?.invoke(
      Result.success(PluxMediaPickerResult(listOf(pluxFile), PluxMediaPickerResultCode.SUCCESS))
    )
    pendingResult = null
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}