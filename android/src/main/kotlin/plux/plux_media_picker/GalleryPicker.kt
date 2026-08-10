package plux.plux_media_picker

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import java.io.File
import java.util.UUID

/**
 * Wraps the Android photo picker.
 *
 * The picker runs in a separate system process and grants access to exactly the items the user
 * chose, so no storage permission is involved
 */
class GalleryPicker(
  private val context: Context,
  private val cache: PluxMediaPickerCache,
  private val worker: PluxWorker,
) {
  private companion object {
    const val TAG = "PluxGalleryPicker"
  }

  private var activity: ComponentActivity? = null
  private var pickSingleLauncher: ActivityResultLauncher<PickVisualMediaRequest>? = null
  private var pickMultipleLauncher: ActivityResultLauncher<PickVisualMediaRequest>? = null

  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null
  private var maxItems = 10
  private var currentQuality: Double = 0.8
  private var currentAsFile = false

  fun onAttachedToActivity(binding: ActivityPluginBinding) {
    activity = binding.activity as? ComponentActivity
      ?: throw IllegalStateException("Activity must extend ComponentActivity to use registerForActivityResult")

    // The multi-item contract rejects a limit of one, so single selection has its own launcher.
    pickSingleLauncher = activity?.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      handlePickedUris(listOfNotNull(uri))
    }

    pickMultipleLauncher =
      activity?.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        handlePickedUris(uris)
      }
  }

  fun onDetachedFromActivity() {
    pickSingleLauncher?.unregister()
    pickSingleLauncher = null

    pickMultipleLauncher?.unregister()
    pickMultipleLauncher = null
    activity = null

    complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "The picker was detached from the activity")
  }

  fun pickGallery(
    maxLimit: Long,
    quality: Double,
    mediaType: PluxMediaType?,
    asFile: Boolean,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    if (pendingResult != null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Another pickGallery call is already in progress"
          )
        )
      )
      return
    }

    maxItems = maxLimit.coerceAtLeast(1L).toInt()
    currentQuality = quality.coerceIn(0.0, 1.0)
    currentAsFile = asFile

    val launcher = if (maxItems == 1) pickSingleLauncher else pickMultipleLauncher
    if (launcher == null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Picker launcher not ready"
          )
        )
      )
      return
    }

    pendingResult = callback

    val visualType = when (mediaType) {
      PluxMediaType.IMAGE -> ActivityResultContracts.PickVisualMedia.ImageOnly
      PluxMediaType.VIDEO -> ActivityResultContracts.PickVisualMedia.VideoOnly
      else -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
    }

    val request = if (maxItems == 1) {
      PickVisualMediaRequest(mediaType = visualType)
    } else {
      PickVisualMediaRequest(mediaType = visualType, maxItems = maxItems)
    }
    launcher.launch(request)
  }

  private fun handlePickedUris(uris: List<Uri>?) {
    if (uris.isNullOrEmpty()) {
      // Nothing selected: a cancellation, not a failure.
      complete(PluxMediaPickerResultCode.SUCCESS, null)
      return
    }

    // Captured before the work starts: a detach in the meantime must not answer this call twice.
    val callback = pendingResult
    pendingResult = null
    val quality = currentQuality
    val asFile = currentAsFile

    worker.execute {
      val files = uris.map { uri -> toPluxFile(uri, quality, asFile) }

      if (callback == null) {
        // The activity was recreated while the picker was open, so keep the result for
        // getLostFiles. A photo picker grant dies with the process, so the bytes have to be
        // taken now or the recovered file would be unreadable.
        cache.saveLostFiles(files.map { adoptToCache(it) })
        return@execute
      }

      worker.onMain {
        callback.invoke(Result.success(PluxMediaPickerResult(files, PluxMediaPickerResultCode.SUCCESS)))
      }
    }
  }

  private fun toPluxFile(uri: Uri, quality: Double, asFile: Boolean): PluxFile {
    // Only images picked below full quality are re-encoded; everything else keeps its own uri.
    val processed = PluxMediaPickerUtils.processUri(context, uri, quality)
    val info = PluxMediaPickerUtils.getFileInfo(context, processed.uri)
    val name = info?.name ?: processed.uri.lastPathSegment.orEmpty()
    val mimeType = PluxMediaPickerUtils.mimeTypeOf(context, processed.uri, name)

    val file = PluxFile(
      uri = processed.uri.toString(),
      path = processed.path,
      name = name,
      size = info?.size,
      mimeType = mimeType,
      type = PluxMediaPickerUtils.mediaTypeOf(mimeType),
      source = PluxMediaSource.GALLERY,
    )

    return if (asFile) adoptToCache(file) else file
  }

  /**
   * Copies [file] into the plugin's cache when it is not a file yet, so that it has a [PluxFile.path].
   *
   * Also used for a recovered pick: a photo picker grant does not outlive the process.
   */
  private fun adoptToCache(file: PluxFile): PluxFile {
    if (file.path != null) return file

    val destination = File(PluxMediaPickerUtils.cacheDir(context), "gallery_${UUID.randomUUID()}_${file.name}")

    return try {
      PluxMediaPickerUtils.copyToFile(context, Uri.parse(file.uri), destination)
      file.copy(uri = Uri.fromFile(destination).toString(), path = destination.absolutePath)
    } catch (err: Exception) {
      Log.w(TAG, "Cannot copy ${file.name} into the cache", err)
      destination.delete()
      file
    }
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}
