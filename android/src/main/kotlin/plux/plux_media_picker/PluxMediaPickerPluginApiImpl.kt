package plux.plux_media_picker

import android.content.Context
import android.util.Log
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import java.io.File

/** PluxMediaPickerPlugin */
class PluxMediaPickerPluginApiImpl : FlutterPlugin, ActivityAware, PluxMediaPickerApi {
  private companion object {
    const val TAG = "PluxMediaPicker"
  }

  private var context: Context? = null

  private var cache: PluxMediaPickerCache? = null
  private var grants: PluxDocumentGrants? = null
  private var worker: PluxWorker? = null
  private var filePicker: FilePicker? = null
  private var cameraPicker: CameraPicker? = null
  private var galleryPicker: GalleryPicker? = null
  private var fileStreams: FileStreamManager? = null

  override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(flutterPluginBinding.binaryMessenger, this)

    val appContext = flutterPluginBinding.applicationContext
    val mediaCache = PluxMediaPickerCache(appContext)
    val documentGrants = PluxDocumentGrants(appContext)
    val pluxWorker = PluxWorker()

    context = appContext
    cache = mediaCache
    grants = documentGrants
    worker = pluxWorker
    filePicker = FilePicker(appContext, documentGrants, pluxWorker)
    cameraPicker = CameraPicker(appContext, mediaCache, pluxWorker)
    galleryPicker = GalleryPicker(appContext, mediaCache, pluxWorker)
    fileStreams = FileStreamManager(appContext, flutterPluginBinding.binaryMessenger)
  }

  override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    PluxMediaPickerApi.setUp(binding.binaryMessenger, null)

    // Every open stream belongs to the engine that is going away.
    fileStreams?.closeAll()
    worker?.shutdown()

    context = null
    cache = null
    grants = null
    worker = null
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
    mediaType: PluxMediaType,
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
    mediaType: PluxMediaType?,
    asFile: Boolean,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    val picker = galleryPicker ?: run {
      callback.invoke(Result.success(notAttached()))
      return
    }
    picker.pickGallery(maxLimit, quality, mediaType, asFile, callback)
  }

  override fun pickFiles(
    allowedExtensions: List<String>,
    maxLimit: Long,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    val picker = filePicker ?: run {
      callback.invoke(Result.success(notAttached()))
      return
    }
    picker.pickFiles(allowedExtensions, maxLimit, callback)
  }

  override fun copyToFile(
    uri: String,
    destinationPath: String,
    source: PluxMediaSource,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    val ctx = context
    val pluxWorker = worker
    if (ctx == null || pluxWorker == null) {
      callback.invoke(Result.success(notAttached()))
      return
    }

    val sourceUri = try {
      android.net.Uri.parse(uri)
    } catch (err: Exception) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(emptyList(), PluxMediaPickerResultCode.INVALID_FILE, "Malformed uri $uri")
        )
      )
      return
    }

    pluxWorker.execute {
      val destination = File(destinationPath)
      val result = try {
        PluxMediaPickerUtils.copyToFile(ctx, sourceUri, destination)

        val info = PluxMediaPickerUtils.getFileInfo(ctx, sourceUri)
        val name = info?.name ?: destination.name
        val mimeType = PluxMediaPickerUtils.mimeTypeOf(ctx, sourceUri, name)

        PluxMediaPickerResult(
          listOf(
            PluxFile(
              uri = android.net.Uri.fromFile(destination).toString(),
              path = destination.absolutePath,
              name = name,
              size = destination.length(),
              mimeType = mimeType,
              type = PluxMediaPickerUtils.mediaTypeOf(mimeType),
              source = source,
            )
          ),
          PluxMediaPickerResultCode.SUCCESS
        )
      } catch (err: Exception) {
        Log.w(TAG, "Cannot copy $sourceUri to $destinationPath", err)
        destination.delete()
        PluxMediaPickerResult(
          emptyList(),
          PluxMediaPickerResultCode.SAVE_FAILED,
          err.message ?: err.javaClass.simpleName
        )
      }

      pluxWorker.onMain { callback.invoke(Result.success(result)) }
    }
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
   * Drops what the plugin owns: its own cache directory, the handles it handed out and the
   * document grants it took. Nothing that belongs to the host app is touched.
   */
  override fun clearCache(): Boolean {
    val ctx = context ?: return false

    cache?.clearLostFiles()
    grants?.releaseAll()

    return try {
      PluxMediaPickerUtils.cacheDir(ctx).deleteRecursively()
    } catch (err: Exception) {
      Log.w(TAG, "Cannot clear the cache directory", err)
      false
    }
  }

  private fun notAttached() = PluxMediaPickerResult(
    emptyList(),
    PluxMediaPickerResultCode.LOAD_FILE_FAILED,
    "The plugin is not attached to an engine"
  )
}
