package plux.plux_media_picker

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
 * The camera app writes that file itself. A still is re-encoded in place when compression is
 * asked for; a recording is handed over as the camera produced it.
 */
class CameraPicker(
  private val context: Context,
  private val cache: PluxMediaPickerCache,
  private val worker: PluxWorker,
) {
  private companion object {
    const val TAG = "PluxCameraPicker"
  }

  private var activity: ComponentActivity? = null
  private var pickCameraPhotoLauncher: ActivityResultLauncher<Uri>? = null
  private var pickCameraVideoLauncher: ActivityResultLauncher<Uri>? = null
  private var permissionLauncher: ActivityResultLauncher<String>? = null

  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null

  private var currentQuality: Double = 0.8
  private var cameraMediaType: PluxMediaType? = null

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
    mediaType: PluxMediaType,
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
      PluxMediaType.IMAGE -> pickCameraPhotoLauncher
      PluxMediaType.VIDEO -> pickCameraVideoLauncher
      else -> {
        complete(PluxMediaPickerResultCode.MEDIA_TYPE_GET_FAILED, "The camera records an image or a video")
        return
      }
    }

    if (launcher == null) {
      complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "Camera launcher not ready")
      return
    }

    val isImage = type == PluxMediaType.IMAGE
    val extension = if (isImage) "jpg" else "mp4"
    val file = File(PluxMediaPickerUtils.cacheDir(context), "camera_${UUID.randomUUID()}.$extension")
    val uri = FileProvider.getUriForFile(context, PluxMediaPickerUtils.fileProviderAuthority(context), file)

    cache.savePendingCameraCapture(
      uri = uri,
      path = file.absolutePath,
      type = if (isImage) PluxMediaType.IMAGE else PluxMediaType.VIDEO,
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

    // The contract reports the same failure for a cancelled and for an unsaved capture; both are
    // reported as a cancellation.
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

    val callback = pendingResult
    pendingResult = null

    worker.execute {
      // Videos are handed over untouched; only stills are re-encoded, and only when asked.
      if (type == PluxMediaType.IMAGE && quality < 1.0) {
        if (!PluxMediaPickerUtils.compressImageFileInPlace(file, quality)) {
          Log.w(TAG, "Keeping the original capture, compression failed")
        }
      }

      val parsedUri = uri.toUri()
      val info = PluxMediaPickerUtils.getFileInfo(context, parsedUri)
      val name = info?.name ?: file.name
      val mimeType = PluxMediaPickerUtils.mimeTypeOf(context, parsedUri, name)
      val pluxFile = PluxFile(
        uri = uri,
        path = path,
        name = name,
        size = info?.size ?: file.length(),
        mimeType = mimeType,
        type = PluxMediaPickerUtils.mediaTypeOf(mimeType),
        source = PluxMediaSource.CAMERA,
      )

      // The activity was recreated while the camera was open: the capture is the plugin's own
      // file, so it is kept for getLostFiles as is.
      if (callback == null) {
        cache.saveLostFiles(listOf(pluxFile))
        return@execute
      }

      worker.onMain {
        callback.invoke(
          Result.success(PluxMediaPickerResult(listOf(pluxFile), PluxMediaPickerResultCode.SUCCESS))
        )
      }
    }
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}
