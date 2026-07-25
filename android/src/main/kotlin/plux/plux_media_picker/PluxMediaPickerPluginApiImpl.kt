package plux.plux_media_picker

import CameraMediaType
import PluxMediaPickerApi
import PluxMediaPickerResult
import PluxMediaPickerResultCode
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import java.io.File

/** PluxMediaPickerPlugin */
class PluxMediaPickerPluginApiImpl : FlutterPlugin, ActivityAware, PluxMediaPickerApi {
  enum class SourceType {
    CAMERA, GALLERY
  }

  private var context: Context? = null
  private var activity: ComponentActivity? = null
  private var pickGalleryLauncher: ActivityResultLauncher<PickVisualMediaRequest>? = null
  private var pickCameraPhotoLauncher: ActivityResultLauncher<Uri>? = null
  private var pickCameraVideoLauncher: ActivityResultLauncher<Uri>? = null
  private var pickFileLauncher: ActivityResultLauncher<Array<String>>? = null
  private var permissionLauncher: ActivityResultLauncher<String>? = null

  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null
  private var maxItems = 10
  private var currentQuality: Double = 0.8
  private var selectedSource: SourceType? = null
  private var cameraMediaType: CameraMediaType? = null

  private lateinit var cache: ImageMediaCache

  override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(flutterPluginBinding.binaryMessenger, this)
    context = flutterPluginBinding.applicationContext
    cache = ImageMediaCache(context!!)
  }

  override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(binding.binaryMessenger, null)
    context = null
  }

  override fun onAttachedToActivity(binding: ActivityPluginBinding) {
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

    pickGalleryLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        handlePickedUris(uris)
      }

    pickFileLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
          handlePickedUris(if (uri == null) null else listOf(uri))
      }

    permissionLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
          when (selectedSource) {
            SourceType.CAMERA -> openCamera()
            SourceType.GALLERY -> openPicker()

            else -> {
              return@registerForActivityResult
            }
          }
        } else {
          pendingResult?.invoke(
            Result.success(
              PluxMediaPickerResult(
                emptyList(),
                PluxMediaPickerResultCode.PERMISSION_ACCESS_DENIED,
                "${if (selectedSource == SourceType.CAMERA) "Camera" else "Gallery"} permission required"
              )
            )
          )
        }
      }
  }

  override fun onDetachedFromActivity() {
    permissionLauncher?.unregister()
    permissionLauncher = null
    pickGalleryLauncher?.unregister()
    pickGalleryLauncher = null
    activity = null
  }

  override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
    onAttachedToActivity(binding)
  }

  override fun onDetachedFromActivityForConfigChanges() {
    onDetachedFromActivity()
  }

  override fun pickCamera(
    mediaType: CameraMediaType,
    quality: Double,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    pendingResult = callback
    currentQuality = quality.coerceIn(0.0, 1.0)
    selectedSource = SourceType.CAMERA
    cameraMediaType = mediaType
    cache.clear()
    checkCameraPermissionAndPick()
  }

  override fun pickGallery(
    maxLimit: Long,
    quality: Double,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    pendingResult = callback
    maxItems = maxLimit.toInt()
    currentQuality = quality.coerceIn(0.0, 1.0)
    selectedSource = SourceType.GALLERY
    cache.clear()
    checkGalleryPermissionAndPick()
  }

  override fun pickFile(
    multipleSelection: Boolean,
    allowedExtensions: List<String>,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    pendingResult = callback
    cache.clear()

    val launcher = pickFileLauncher
    if (launcher == null || activity == null) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "File launcher not ready"
          )
        )
      )
      pendingResult = null
      return
    }
    val mimeTypes = PluxMediaPickerUtils.getMimeTypes(allowedExtensions)
    pickFileLauncher?.launch(mimeTypes.toTypedArray())
  }

  override fun getLostFiles(): PluxMediaPickerResult {
    val map = cache.getCacheMap()
    val paths = map[ImageMediaCache.MAP_KEY_PATH_LIST] as? ArrayList<String> ?: emptyList()

    cache.clear()

    return PluxMediaPickerResult(paths, PluxMediaPickerResultCode.SUCCESS)
  }

  override fun clearCache(): Boolean {
    cache.clear()

    val cacheDir = context?.cacheDir
    return if (cacheDir != null && cacheDir.exists()) {
      try {
        cacheDir.deleteRecursively()
        true
      } catch (e: Exception) {
        e.printStackTrace()
        false
      }
    } else {
      true
    }
  }

  private fun checkCameraPermissionAndPick() {
    val ctx = context ?: run {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Context not available"
          )
        )
      )
      pendingResult = null
      return
    }

    val permission = Manifest.permission.CAMERA
    if (ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED) {
      openCamera()
    } else {
      permissionLauncher?.launch(permission) ?: run {
        pendingResult?.invoke(
          Result.success(
            PluxMediaPickerResult(
              emptyList(),
              PluxMediaPickerResultCode.LOAD_FILE_FAILED,
              "Permission launcher not ready"
            )
          )
        )
        pendingResult = null
      }
    }
  }

  private fun checkGalleryPermissionAndPick() {
    val ctx = context ?: run {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Context no available"
          )
        )
      )
      pendingResult = null
      return
    }

    val permission = when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
        // For Android 13+ request READ_MEDIA_IMAGES
        Manifest.permission.READ_MEDIA_IMAGES
      }

      else -> Manifest.permission.READ_EXTERNAL_STORAGE
    }

    if (ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_DENIED) {
      openPicker()
    } else {
      permissionLauncher?.launch(permission) ?: run {
        pendingResult?.invoke(
          Result.success(
            PluxMediaPickerResult(
              emptyList(),
              PluxMediaPickerResultCode.LOAD_FILE_FAILED,
              "Permission launcher not ready"
            )
          )
        )
        pendingResult = null
      }
    }
  }

  private fun openCamera() {
    val launcher = when (cameraMediaType) {
      CameraMediaType.IMAGE -> pickCameraPhotoLauncher
      CameraMediaType.VIDEO -> pickCameraVideoLauncher
      CameraMediaType.ANY -> return
      else -> return
    }

    if (launcher == null || activity == null) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Camera launcher not ready"
          )
        )
      )
      pendingResult = null
      return
    }
    val ctx = context ?: return
    val cacheDir = ctx.cacheDir
    val fileName = when (cameraMediaType) {
      CameraMediaType.IMAGE -> "camera_photo_${System.currentTimeMillis()}.jpg"
      CameraMediaType.VIDEO -> "camera_video_${System.currentTimeMillis()}.mp4"
      CameraMediaType.ANY -> return
      else -> return
    }
    val file = File(cacheDir, fileName)
    val authority = "${ctx.packageName}.flutter.image_provider"
    val uri = FileProvider.getUriForFile(ctx, authority, file)

    cache.savePendingCameraMediaUriPath(uri)
    launcher.launch(uri)
  }

  private fun openPicker() {
    val launcher = pickGalleryLauncher
    if (launcher == null || activity == null) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Picker launcher not ready"
          )
        )
      )
      pendingResult = null
      return
    }

    launcher.launch(PickVisualMediaRequest(maxItems = maxItems))
  }

  private fun handleCameraResult(success: Boolean) {
    if (!success) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.SUCCESS,
          )
        )
      )
      pendingResult = null
      cache.clear()
      return
    }

    val ctx = context ?: run {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Context not available"
          )
        )
      )
      pendingResult = null
      return
    }

    val uriString = cache.getPendingCameraMediaUriPath()
    if (uriString.isNullOrEmpty()) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.SAVE_FAILED,
            "No camera URI"
          )
        )
      )
      pendingResult = null
      return
    }

    val paths = mutableListOf<String>()
    val uri = uriString.toUri()
    val path = PluxMediaPickerUtils.getPathFromUri(ctx, uri, currentQuality)
    if (path != null) {
      paths.add(path)
    }

    if (paths.isEmpty()) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.SAVE_FAILED,
            "Couldn't save the file"
          )
        )
      )
    } else {
      // The activity has been recreated, and we will save the result to the cache.
      if (pendingResult == null) {
        cache.saveResult(
          paths,
          errorCode = null,
          errorMessage = null
        )
      }

      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            paths,
            PluxMediaPickerResultCode.SUCCESS
          )
        )
      )
    }
  }

  private fun handlePickedUris(uris: List<Uri>?) {
    if (uris.isNullOrEmpty()) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.SUCCESS
          )
        )
      )
      pendingResult = null
      return
    }

    val paths = mutableListOf<String>()
    val ctx = context ?: run {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Context no available"
          )
        )
      )
      pendingResult = null
      return
    }

    for (uri in uris) {
      val path = PluxMediaPickerUtils.getPathFromUri(ctx, uri, currentQuality)
      if (path != null) {
        paths.add(path)
      }
    }

    if (paths.isEmpty()) {
      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.SAVE_FAILED,
            "Couldn't save the file"
          )
        )
      )
    } else {
      // The activity has been recreated, and we will save the result to the cache.
      if (pendingResult == null) {
        cache.saveResult(
          paths,
          errorCode = null,
          errorMessage = null
        )
      }

      pendingResult?.invoke(
        Result.success(
          PluxMediaPickerResult(
            paths,
            PluxMediaPickerResultCode.SUCCESS
          )
        )
      )
    }
    pendingResult = null
  }
}
