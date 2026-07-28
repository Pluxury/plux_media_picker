package plux.plux_media_picker

import PluxFile
import PluxMediaPickerResult
import PluxMediaPickerResultCode
import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding

/**
 * Wraps the Android photo picker.
 *
 * The picker runs in a separate system process and grants access to exactly the items the user
 * chose, so no storage permission is involved
 */
class GalleryPicker(val context: Context, val cache: ImageMediaCache) {
  private var activity: ComponentActivity? = null
  private var pickSingleLauncher: ActivityResultLauncher<PickVisualMediaRequest>? = null
  private var pickMultipleLauncher: ActivityResultLauncher<PickVisualMediaRequest>? = null

  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null
  private var maxItems = 10
  private var currentQuality: Double = 0.8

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
    val request = if (maxItems == 1) {
      PickVisualMediaRequest()
    } else {
      PickVisualMediaRequest(maxItems = maxItems)
    }
    launcher.launch(request)
  }

  private fun handlePickedUris(uris: List<Uri>?) {
    if (uris.isNullOrEmpty()) {
      // Nothing selected: a cancellation, not a failure.
      complete(PluxMediaPickerResultCode.SUCCESS, null)
      return
    }

    val files = uris.map { uri -> toPluxFile(uri) }

    // The activity was recreated while the picker was open, so keep the result for getLostFiles.
    if (pendingResult == null) {
      cache.saveLostFiles(files)
      return
    }

    pendingResult?.invoke(Result.success(PluxMediaPickerResult(files, PluxMediaPickerResultCode.SUCCESS)))
    pendingResult = null
  }

  private fun toPluxFile(uri: Uri): PluxFile {
    // Only images picked below full quality are re-encoded; everything else keeps its own uri.
    val processed = PluxMediaPickerUtils.processUri(context, uri, currentQuality)
    val info = PluxMediaPickerUtils.getFileInfo(context, processed.uri)

    return PluxFile(
      processed.uri.toString(),
      processed.path ?: "",
      info?.name ?: processed.uri.lastPathSegment.orEmpty(),
      info?.size ?: 0L
    )
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}