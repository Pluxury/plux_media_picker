package plux.plux_media_picker

import CameraMediaType
import PluxMediaPickerApi
import PluxMediaPickerResult
import PluxMediaPickerResultCode
import android.content.Context
import android.content.Intent
import android.util.Log
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding

/** PluxMediaPickerPlugin */
class PluxMediaPickerPluginApiImpl : FlutterPlugin, ActivityAware, PluxMediaPickerApi {
  private companion object {
    const val TAG = "PluxMediaPicker"
  }

  private var context: Context? = null

  private var cache: ImageMediaCache? = null
  private var filePicker: FilePicker? = null
  private var cameraPicker: CameraPicker? = null
  private var galleryPicker: GalleryPicker? = null
  private var fileStreams: FileStreamManager? = null

  override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(flutterPluginBinding.binaryMessenger, this)

    val appContext = flutterPluginBinding.applicationContext
    val mediaCache = ImageMediaCache(appContext)

    context = appContext
    cache = mediaCache
    filePicker = FilePicker(appContext)
    cameraPicker = CameraPicker(appContext, mediaCache)
    galleryPicker = GalleryPicker(appContext, mediaCache)
    fileStreams = FileStreamManager(appContext, flutterPluginBinding.binaryMessenger)
  }

  override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(binding.binaryMessenger, null)

    // Every open stream belongs to the engine that is going away.
    fileStreams?.closeAll()

    context = null
    cache = null
    filePicker = null
    cameraPicker = null
    galleryPicker = null
    fileStreams = null
  }

  override fun onAttachedToActivity(binding: ActivityPluginBinding) {
    filePicker?.onAttachedToActivity(binding)
    cameraPicker?.onAttachedToActivity(binding)
    galleryPicker?.onAttachedToActivity(binding)
  }

  override fun onDetachedFromActivity() {
    cameraPicker?.onDetachedFromActivity()
    filePicker?.onDetachedFromActivity()
    galleryPicker?.onDetachedFromActivity()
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
    val picker = cameraPicker ?: run {
      callback.invoke(Result.success(notAttached()))
      return
    }
    picker.pickCamera(mediaType, quality, callback)
  }

  override fun pickGallery(
    maxLimit: Long,
    quality: Double,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    val picker = galleryPicker ?: run {
      callback.invoke(Result.success(notAttached()))
      return
    }
    picker.pickGallery(maxLimit, quality, callback)
  }

  override fun pickFile(
    allowedExtensions: List<String>,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    val picker = filePicker ?: run {
      callback.invoke(Result.success(notAttached()))
      return
    }
    picker.pickFile(allowedExtensions, callback)
  }

  override fun readFileStream(uri: String, sessionId: String, bufferSize: Long): String? {
    val size = bufferSize.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    return fileStreams?.open(uri, sessionId, size)
  }

  override fun getLostFiles(): PluxMediaPickerResult {
    val files = cache?.takeLostFiles() ?: emptyList()
    return PluxMediaPickerResult(files, PluxMediaPickerResultCode.SUCCESS)
  }

  /**
   * Drops what the plugin owns: its own cache directory and the document grants taken by
   * `pickFile`.
   */
  override fun clearCache(): Boolean {
    val ctx = context ?: return false

    cache?.clear()
    releaseDocumentPermissions(ctx)

    return try {
      PluxMediaPickerUtils.cacheDir(ctx).deleteRecursively()
    } catch (err: Exception) {
      Log.w(TAG, "Cannot clear the cache directory", err)
      false
    }
  }

  private fun releaseDocumentPermissions(ctx: Context) {
    for (permission in ctx.contentResolver.persistedUriPermissions) {
      try {
        ctx.contentResolver.releasePersistableUriPermission(
          permission.uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
      } catch (err: SecurityException) {
        Log.w(TAG, "Cannot release access to ${permission.uri}", err)
      }
    }
  }

  private fun notAttached() = PluxMediaPickerResult(
    emptyList(),
    PluxMediaPickerResultCode.LOAD_FILE_FAILED,
    "The plugin is not attached to an engine"
  )
}